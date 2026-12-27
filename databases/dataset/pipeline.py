#!/usr/bin/env python3
"""Offline MovieLens/IMDb preparation. Standard library only; no application database needed."""
import argparse
import csv
import gzip
import hashlib
import importlib
import json
import re
import uuid
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

VERSION = '2.0.0'
HEADERS = {
    'movies.csv': {'movieId', 'title', 'genres'},
    'links.csv': {'movieId', 'imdbId', 'tmdbId'},
    'ratings.csv': {'userId', 'movieId', 'rating', 'timestamp'},
    'title.basics.tsv': {'tconst', 'titleType', 'primaryTitle', 'startYear', 'runtimeMinutes'},
    'title.ratings.tsv': {'tconst', 'averageRating', 'numVotes'},
    'title.principals.tsv': {'tconst', 'ordering', 'nconst', 'category'},
    'name.basics.tsv': {'nconst', 'primaryName', 'birthYear', 'deathYear'},
}


def encoded(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'), allow_nan=False)


# dbm backends to try, fastest first. dbm.ndbm (the macOS default) is left out on purpose:
# it fails with "HASH: Out of overflow pages" once it holds millions of ratings.
DBM_BACKENDS = ('dbm.gnu', 'dbm.sqlite3', 'dbm.dumb')


def open_dbm(path):
    """Create a new dbm file with the first backend this Python has."""
    for name in DBM_BACKENDS:
        try:
            module = importlib.import_module(name)
        except ImportError:
            continue
        return module.open(str(path), 'n')
    raise RuntimeError('No usable dbm backend found')


class DiskMap:
    """Disk-backed key/value staging for ratings, not an SQL application store."""
    def __init__(self, path):
        self.store = open_dbm(path)

    def get(self, key, default=None):
        value = self.store.get(str(key).encode())
        return json.loads(value) if value is not None else default

    def put(self, key, value):
        self.store[str(key).encode()] = encoded(value).encode()

    def items(self):
        # gdbm supports firstkey/nextkey: avoid materialising millions of keys.
        if hasattr(self.store, 'firstkey'):
            key = self.store.firstkey()
            while key is not None:
                yield key.decode(), json.loads(self.store[key])
                key = self.store.nextkey(key)
        else:
            for key in self.store.keys():
                yield key.decode(), json.loads(self.store[key])

    def close(self):
        self.store.close()


def rows(path, required):
    opener = gzip.open if path.suffix == '.gz' else open
    # IMDb characters contains JSON quotes. TSV fields have NO CSV quoting semantics.
    is_tsv = '.tsv' in path.name
    with opener(path, 'rt', encoding='utf-8-sig', newline='') as stream:
        reader = csv.DictReader(stream, delimiter='\t' if is_tsv else ',',
                                quoting=csv.QUOTE_NONE if is_tsv else csv.QUOTE_MINIMAL)
        missing = required - set(reader.fieldnames or [])
        if missing:
            raise ValueError(f'{path.name}: missing columns {sorted(missing)}')
        for number, row in enumerate(reader, 2):
            yield number, row


def text(value):
    return None if value in (None, '', '\\N') else value.strip()


def positive(value):
    number = int(value)
    if number <= 0:
        raise ValueError('identifier must be positive')
    return number


def optional_int(value, minimum=0):
    if text(value) is None:
        return None
    number = int(value)
    if number < minimum:
        raise ValueError('integer below allowed minimum')
    return number


def imdb_id(value):
    value = text(value)
    if value is None:
        return None
    if not value.isdecimal() or int(value) <= 0:
        raise ValueError('invalid IMDb link ID')
    return 'tt' + value.zfill(7)  # minimum width; never truncate modern longer IDs


def epoch(value, upper):
    number = int(value)
    if number < 0 or number > upper:
        raise ValueError('invalid or future timestamp')
    datetime.fromtimestamp(number, timezone.utc)
    return number


def iso(value):
    return datetime.fromtimestamp(value, timezone.utc).isoformat().replace('+00:00', 'Z')


def digest(path):
    result = hashlib.sha256()
    with open(path, 'rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            result.update(block)
    return result.hexdigest()


def run(raw, out, dataset, max_users=0, seed='cinegraph-1', require_imdb=False, max_reject_rate=0):
    raw, out = Path(raw), Path(out)
    if out.exists():
        raise ValueError('Output exists; choose a NEW directory. Past runs are never overwritten.')
    if not re.fullmatch(r'[A-Za-z0-9._-]+', dataset):
        raise ValueError('Invalid source dataset namespace')
    if max_users < 0 or not 0 <= max_reject_rate <= 1:
        raise ValueError('Invalid sampling/reject threshold')
    paths = {name: raw / name if (raw / name).is_file() else raw / (name + '.gz') for name in HEADERS}
    for name in HEADERS:
        if not paths[name].is_file():
            if name.endswith('.csv') or require_imdb:
                raise ValueError('Missing source: ' + name)
        else:
            next(rows(paths[name], HEADERS[name]), None)  # preflight headers before creating output
    out.mkdir(parents=True)
    for group in ('cleaned', 'mongo', 'neo4j', 'staging'):
        (out / group).mkdir()
    started = datetime.now(timezone.utc)
    upper = int(started.timestamp()) + 86400
    counters, warnings = Counter(), []
    movies, imdb_to_movie, people, roles, users = {}, {}, {}, {}, {}
    ratings = DiskMap(out / 'staging/ratings')
    files = {}
    quarantine = open(out / 'quarantine.jsonl', 'w', encoding='utf-8')

    def reject(name, line, row, reason):
        counters['rejectedRows'] += 1
        counters['reject:' + name] += 1
        quarantine.write(encoded({'source': name, 'line': line, 'reason': str(reason), 'row': row}) + '\n')

    def source(name):
        if paths[name].is_file():
            for line, row in rows(paths[name], HEADERS[name]):
                counters['read:' + name] += 1
                yield line, row

    def emit(group, name, obj):
        key = group + '/' + name
        if key not in files:
            files[key] = open(out / (key + '.jsonl'), 'w', encoding='utf-8')
        files[key].write(encoded(obj) + '\n')
        counters['export:' + key] += 1

    try:
        for line, row in source('movies.csv'):
            try:
                mid = positive(row['movieId'])
                if mid in movies or not text(row['title']):
                    raise ValueError('duplicate movie ID or empty title')
                year = re.search(r'\((\d{4})\)\s*$', row['title'])
                movies[mid] = {'_id': mid, 'title': row['title'],
                    'genres': sorted({g for g in row['genres'].split('|') if g and g != '(no genres listed)'}),
                    'releaseYear': int(year[1]) if year else None, 'runtimeMinutes': None,
                    'imdbId': None, 'imdbRating': None, 'imdbVotes': None,
                    'ratingStats': {'count': 0, 'sum': 0, 'avg': None}, 'movieRoles': []}
            except (ValueError, TypeError) as error:
                reject('movies.csv', line, row, error)
        seen_links = set()
        for line, row in source('links.csv'):
            try:
                mid, iid = positive(row['movieId']), imdb_id(row['imdbId'])
                if mid not in movies or mid in seen_links:
                    raise ValueError('unknown movie or duplicate link row')
                if iid and iid in imdb_to_movie:
                    raise ValueError('IMDb title linked to multiple MovieLens IDs; review ambiguity')
                seen_links.add(mid)
                movies[mid]['imdbId'] = iid
                if iid:
                    imdb_to_movie[iid] = mid
            except (ValueError, TypeError) as error:
                reject('links.csv', line, row, error)
        selected = None
        if max_users:
            valid_ids = set()
            for _, row in rows(paths['ratings.csv'], HEADERS['ratings.csv']):
                try:
                    valid_ids.add(positive(row['userId']))
                except (ValueError, TypeError):
                    pass
            selected = set(sorted(valid_ids, key=lambda uid: (hashlib.sha256(f'{seed}:{uid}'.encode()).digest(), uid))[:max_users])
        for line, row in source('ratings.csv'):
            try:
                uid, mid, score = positive(row['userId']), positive(row['movieId']), float(row['rating'])
                if not (0.5 <= score <= 5 and score * 2 == int(score * 2)):
                    raise ValueError('rating must be finite 0.5..5 in half-star steps')
                when = epoch(row['timestamp'], upper)
                if mid not in movies:
                    raise ValueError('rating references unknown movie')
                if selected is not None and uid not in selected:
                    counters['sampledOutRatings'] += 1
                    continue
                users[uid] = min(users.get(uid, when), when)
                key = f'{uid}:{mid}'
                previous = ratings.get(key)
                if previous:
                    counters['duplicateRatingRows'] += 1
                    if when == previous[3] and score != previous[2]:
                        raise ValueError('same timestamp, conflicting score; first retained')
                    if when <= previous[3]:
                        continue
                    counters['newerRatingReplacements'] += 1
                ratings.put(key, [uid, mid, score, when])
            except (ValueError, TypeError, OverflowError) as error:
                reject('ratings.csv', line, row, error)
        seen_basics, seen_imdb_ratings = set(), set()
        for line, row in source('title.basics.tsv'):
            mid = imdb_to_movie.get(row['tconst'])
            if mid is None:
                counters['outsideCatalogue:title.basics.tsv'] += 1
                continue
            try:
                year, runtime = optional_int(row['startYear']), optional_int(row['runtimeMinutes'], 1)
                if mid in seen_basics:
                    raise ValueError('duplicate title basics')
                seen_basics.add(mid)
                movies[mid].update(releaseYear=year if year is not None else movies[mid]['releaseYear'],
                                   runtimeMinutes=runtime)
            except (ValueError, TypeError) as error:
                reject('title.basics.tsv', line, row, error)
        for line, row in source('title.ratings.tsv'):
            mid = imdb_to_movie.get(row['tconst'])
            if mid is None:
                counters['outsideCatalogue:title.ratings.tsv'] += 1
                continue
            try:
                score, votes = float(row['averageRating']), optional_int(row['numVotes'])
                if mid in seen_imdb_ratings or not 1 <= score <= 10 or votes is None:
                    raise ValueError('duplicate or invalid IMDb score/votes')
                seen_imdb_ratings.add(mid)
                movies[mid].update(imdbRating=score, imdbVotes=votes)
            except (ValueError, TypeError) as error:
                reject('title.ratings.tsv', line, row, error)
        # Retain catalogue principal-credit rows until names resolve. No silent cap before missing-person checks.
        needed_people = set()
        seen_role_keys, seen_billing = {}, set()
        for line, row in source('title.principals.tsv'):
            mid = imdb_to_movie.get(row['tconst'])
            if mid is None:
                counters['outsideCatalogue:title.principals.tsv'] += 1
                continue
            if row['category'] not in ('actor', 'actress', 'director'):
                counters['outOfScopeMovieRoles'] += 1
                continue
            try:
                pid, billing = row['nconst'], positive(row['ordering'])
                kind = 'DIRECTOR' if row['category'] == 'director' else 'ACTOR'
                if not re.fullmatch(r'nm\d{7,}', pid):
                    raise ValueError('invalid person ID')
                if (mid, billing) in seen_billing:
                    raise ValueError('duplicate principal billing within a title')
                seen_billing.add((mid, billing))
                key = (mid, pid, kind)
                if key in seen_role_keys:
                    # IMDb can credit the same actor more than once for different characters.
                    existing = seen_role_keys[key]
                    existing['billingOrder'] = min(existing['billingOrder'], billing)
                    counters['principalRowsMerged'] += 1
                    continue
                needed_people.add(pid)
                role = {'personId': pid, 'roleType': kind, 'billingOrder': billing}
                seen_role_keys[key] = role
                roles.setdefault(mid, []).append(role)
            except (ValueError, TypeError) as error:
                reject('title.principals.tsv', line, row, error)
        for line, row in source('name.basics.tsv'):
            pid = row['nconst']
            if pid not in needed_people:
                counters['outsideCatalogue:name.basics.tsv'] += 1
                continue
            try:
                name, birth, death = text(row['primaryName']), optional_int(row['birthYear']), optional_int(row['deathYear'])
                if pid in people or not name or (birth and death and death < birth):
                    raise ValueError('duplicate or invalid person')
                people[pid] = {'_id': pid, 'name': name, 'birthYear': birth, 'deathYear': death,
                               'knownFor': []}
            except (ValueError, TypeError) as error:
                reject('name.basics.tsv', line, row, error)
        known_for, used_people = {}, set()
        for mid, raw_roles in roles.items():
            for role in sorted(raw_roles, key=lambda role: (role['billingOrder'], role['personId'])):
                pid, kind = role['personId'], role['roleType']
                if pid not in people:
                    counters['movieRolesDroppedMissingPerson'] += 1
                    continue
                role['name'] = people[pid]['name']
                movies[mid]['movieRoles'].append({k: role[k] for k in ('personId', 'name', 'roleType')})
                used_people.add(pid)
                known_for.setdefault(pid, set()).add(mid)
        for pid in list(people):
            if pid not in used_people:
                del people[pid]
                continue
            best = sorted(known_for[pid], key=lambda mid: (-(movies[mid]['imdbVotes'] or 0), mid))[:5]
            people[pid]['knownFor'] = [{'movieId': movies[mid]['_id'], 'title': movies[mid]['title']} for mid in best]
        rating_count, rating_sum = 0, 0
        for _, (uid, mid, score, when) in ratings.items():
            rating_count += 1
            rating_sum += score
            stats = movies[mid]['ratingStats']
            stats['count'] += 1
            stats['sum'] += score
            user_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f'cinegraph:{dataset}:{uid}'))
            rating = {'_id': f'{user_id}:{movies[mid]["_id"]}', 'userId': user_id, 'movieId': movies[mid]['_id'],
                      'rating': score, 'ratedAt': iso(when), 'title': movies[mid]['title'], 'genres': movies[mid]['genres']}
            emit('cleaned', 'ratings', rating)
            emit('mongo', 'ratings', {**rating, 'ratedAt': {'$date': rating['ratedAt']}})
            emit('neo4j', 'ratings', {'userId': user_id, 'movieId': rating['movieId'], 'rating': score})
        for uid in sorted(users):
            user_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f'cinegraph:{dataset}:{uid}'))
            user = {'_id': user_id, 'username': 'viewer_' + user_id,
                    'passwordHash': '!', 'role': 'USER', 'registrationDate': iso(users[uid])}
            emit('cleaned', 'users', user)
            emit('mongo', 'users', {**user, 'registrationDate': {'$date': user['registrationDate']}})
            emit('neo4j', 'users', {'id': user_id})
        for mid, movie in sorted(movies.items()):
            stats = movie['ratingStats']
            stats['avg'] = stats['sum'] / stats['count'] if stats['count'] else None
            emit('cleaned', 'movies', movie)
            emit('mongo', 'movies', movie)
            emit('neo4j', 'movies', {'id': movie['_id'], 'title': movie['title'], 'year': movie['releaseYear']})
            for role in movie['movieRoles']:
                emit('neo4j', 'movieRoles', {'personId': role['personId'], 'movieId': movie['_id'],
                     'type': 'ACTED_IN' if role['roleType'] == 'ACTOR' else 'DIRECTED'})
        for pid, person in sorted(people.items()):
            emit('cleaned', 'people', person)
            emit('mongo', 'people', person)
            emit('neo4j', 'people', {'id': pid, 'name': person['name'], 'deathYear': person['deathYear']})
    finally:
        ratings.close()
        quarantine.close()
        for stream in files.values():
            stream.close()
    for group, names in {'cleaned': ['users', 'movies', 'ratings', 'people'],
                         'mongo': ['users', 'movies', 'ratings', 'people'],
                         'neo4j': ['users', 'movies', 'ratings', 'people', 'movieRoles']}.items():
        for name in names:
            (out / group / (name + '.jsonl')).touch(exist_ok=True)
    counts = {'movies': len(movies), 'users': len(users), 'ratings': rating_count, 'people': len(people),
              'movieRoles': sum(len(m['movieRoles']) for m in movies.values())}
    coverage = {'linkedMovies': len(imdb_to_movie), 'matchedIMDbBasics': len(seen_basics),
                'withIMDbVotes': len(seen_imdb_ratings), 'moviesWithMovieRoles': sum(bool(m['movieRoles']) for m in movies.values())}
    if coverage['matchedIMDbBasics'] < counts['movies']:
        warnings.append('Incomplete IMDb enrichment; missing fields remain null. Full integration is not proven.')
    if counters['movieRolesDroppedMissingPerson']:
        warnings.append('Unresolved person references excluded from BOTH database outputs; see counters.')
    if not counts['movieRoles']:
        warnings.append('No retained credits: talent analytics/casting are not ready.')
    rate = counters['rejectedRows'] / max(1, sum(n for k, n in counters.items() if k.startswith('read:')))
    checks = {'nonemptyCore': bool(counts['movies'] and counts['ratings']),
              'ratingCountMatchesStats': rating_count == sum(m['ratingStats']['count'] for m in movies.values()),
              'ratingSumMatchesStats': rating_sum == sum(m['ratingStats']['sum'] for m in movies.values()),
              'rejectRateWithinThreshold': rate <= max_reject_rate}
    for name in ('users', 'movies', 'people', 'ratings'):
        checks[name + 'ExportCountsMatch'] = counters['export:mongo/' + name] == counters['export:neo4j/' + name] == counts[name]
    checks['movieRoleExportCountsMatch'] = counters['export:neo4j/movieRoles'] == counts['movieRoles']
    provenance = raw / 'imdb_pilot_provenance.json'
    report = {'pipelineVersion': VERSION, 'schemaVersion': 'revised-uml-2.0', 'dataset': dataset,
              'startedAt': started.isoformat(), 'finishedAt': datetime.now(timezone.utc).isoformat(),
              'status': 'PASS' if all(checks.values()) else 'FAIL',
              'scope': 'OFFLINE export validation, not live database synchronisation or final UML approval',
              'sampling': {'maxUsers': max_users, 'seed': seed, 'method': 'stable SHA-256 user ranking; all valid ratings retained for chosen users'},
              'counts': counts, 'imdbCoverage': coverage, 'checks': checks, 'counters': dict(sorted(counters.items())),
              'rejectedFraction': rate, 'warnings': warnings,
              'sourceProvenance': json.loads(provenance.read_text()) if provenance.exists() else None,
              'inputs': [{'name': p.name, 'bytes': p.stat().st_size, 'sha256': digest(p)} for p in paths.values() if p.is_file()],
              'exports': {p.relative_to(out).as_posix(): {'bytes': p.stat().st_size, 'sha256': digest(p)}
                          for group in ('mongo', 'neo4j', 'cleaned') for p in sorted((out / group).glob('*.jsonl'))}}
    (out / 'validation_report.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--raw', required=True)
    parser.add_argument('--out', required=True)
    parser.add_argument('--dataset', required=True)
    parser.add_argument('--max-users', type=int, default=0)
    parser.add_argument('--seed', default='cinegraph-1')
    parser.add_argument('--require-imdb', action='store_true')
    parser.add_argument('--max-reject-rate', type=float, default=0)
    args = parser.parse_args()
    try:
        report = run(args.raw, args.out, args.dataset, args.max_users, args.seed, args.require_imdb, args.max_reject_rate)
    except (ValueError, OSError, csv.Error) as error:
        parser.exit(2, f'Pipeline stopped: {error}\n')
    print(json.dumps({key: report[key] for key in ('status', 'counts', 'imdbCoverage', 'warnings')}, indent=2))
    raise SystemExit(report['status'] != 'PASS')


if __name__ == '__main__':
    main()
