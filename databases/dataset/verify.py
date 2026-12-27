#!/usr/bin/env python3
"""Independent comparison of Mongo and Neo4j exports, including values and endpoints."""
import argparse
import json
import tempfile
from collections import Counter
from datetime import datetime
from pathlib import Path
from pipeline import DiskMap, digest, encoded


def records(root, group, name):
    with open(root / group / (name + '.jsonl'), encoding='utf-8') as stream:
        for line in stream:
            if line.strip():
                yield json.loads(line)


def check_imported_user(record, identity, staging):
    """Imported MovieLens users: role USER, unusable password, Mongo date, unique username."""
    errors = []
    if (record.get('role') != 'USER'
            or record.get('passwordHash') != '!'
            or '$date' not in record.get('registrationDate', {})):
        errors.append('invalid imported account: ' + str(identity))
    username_key = 'username:' + record.get('username', '')
    if staging.get(username_key):
        errors.append('duplicate username: ' + record.get('username', ''))
    staging.put(username_key, True)
    return errors


def check_rating_copies(record, identity, staging):
    """A rating copies its movie's title and genres, and its _id is '<userId>:<movieId>'."""
    errors = []
    movie = staging.get('movies:' + str(record['movieId']))  # movies are staged before ratings
    if (not movie
            or record.get('title') != movie.get('title')
            or record.get('genres') != movie.get('genres')):
        errors.append('rating catalogue copies differ: ' + str(identity))
    if record.get('_id') != record['userId'] + ':' + str(record['movieId']):
        errors.append('rating identity mismatch: ' + str(identity))
    return errors


def verify(root):
    root = Path(root)
    report = json.loads((root / 'validation_report.json').read_text())
    errors = []
    if report['status'] != 'PASS':
        errors.append('pipeline quality gate failed')
    for relative, expected in report['exports'].items():
        if digest(root / relative) != expected['sha256']:
            errors.append('changed file: ' + relative)
    if errors:
        return {'status': 'FAIL', 'errors': errors}
    with tempfile.TemporaryDirectory() as temporary:
        staging = DiskMap(Path(temporary) / 'verify')
        counts = Counter()
        totals = {}
        try:
            for name in ('users', 'movies', 'people', 'ratings'):
                for record in records(root, 'mongo', name):
                    identity = record['_id']
                    if name == 'ratings':
                        identity = record['userId'] + '|' + str(record['movieId'])
                        if '$date' not in record['ratedAt']:
                            errors.append('rating date is not Mongo Extended JSON')
                        total = totals.setdefault(record['movieId'], [0, 0])
                        total[0] += 1
                        total[1] += record['rating']
                    if name == 'users':
                        errors.extend(check_imported_user(record, identity, staging))
                    if name == 'ratings':
                        errors.extend(check_rating_copies(record, identity, staging))
                    key = name + ':' + str(identity)
                    if staging.get(key) is not None:
                        errors.append('duplicate Mongo identity: ' + key)
                    staging.put(key, record)
                    counts['mongo/' + name] += 1
            for name in ('users', 'movies', 'people', 'ratings', 'movieRoles'):
                for record in records(root, 'neo4j', name):
                    counts['neo4j/' + name] += 1
                    if name in ('users', 'movies', 'people'):
                        key = name + ':' + str(record['id'])
                        owner = staging.get(key)
                        if owner is None:
                            errors.append('graph node without Mongo owner: ' + key)
                            continue
                        expected = {'users': {'id': owner['_id']},
                                    'movies': {'id': owner['_id'], 'title': owner.get('title'), 'year': owner.get('releaseYear')},
                                    'people': {'id': owner['_id'], 'name': owner.get('name'), 'deathYear': owner.get('deathYear')}}[name]
                        if expected != record:
                            errors.append('node values differ: ' + key)
                    elif name == 'ratings':
                        key = 'ratings:' + record['userId'] + '|' + str(record['movieId'])
                        owner = staging.get(key)
                        if owner is None or owner['rating'] != record['rating']:
                            errors.append('rating values differ: ' + key)
                        if staging.get('users:' + record['userId']) is None or staging.get('movies:' + str(record['movieId'])) is None:
                            errors.append('dangling rating endpoint')
                    else:
                        if record['type'] not in ('ACTED_IN', 'DIRECTED'):
                            errors.append('invalid graph role type')
                        kind = 'ACTOR' if record['type'] == 'ACTED_IN' else 'DIRECTOR'
                        key = 'movieRoles:' + encoded([record['personId'], record['movieId'], kind])
                        owner = staging.get('movies:' + str(record['movieId']))
                        people = staging.get('people:' + record['personId'])
                        matches = [r for r in owner['movieRoles'] if r['personId'] == record['personId'] and r['roleType'] == kind] if owner else []
                        if len(matches) != 1 or people is None:
                            errors.append('dangling/different movie role')
                        elif matches[0]['name'] != people['name']:
                            errors.append('movie role values differ')
                    if staging.get('graph:' + key) is not None:
                        errors.append('duplicate graph identity: ' + key)
                    staging.put('graph:' + key, True)
            n_roles = 0
            for movie in records(root, 'mongo', 'movies'):
                n_roles += len(movie['movieRoles'])
                number, total = totals.get(movie['_id'], [0, 0])
                if movie['ratingStats'] != {'count': number, 'sum': total, 'avg': total / number if number else None}:
                    errors.append('incorrect movie statistics: ' + str(movie['_id']))
            if n_roles != counts['neo4j/movieRoles']:
                errors.append('embedded/graph movie role count differs')
            for group, names in [('mongo', ('users', 'movies', 'people', 'ratings')), ('neo4j', ('users', 'movies', 'people', 'ratings', 'movieRoles'))]:
                for name in names:
                    if counts[group + '/' + name] != report['counts'][name]:
                        errors.append('count differs: ' + group + '/' + name)
        finally:
            staging.close()
    return {'status': 'PASS' if not errors else 'FAIL', 'errors': errors, 'counts': dict(counts),
            'scope': 'Independent export verification. No database server contacted.'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run', required=True)
    args = parser.parse_args()
    result = verify(args.run)
    print(json.dumps(result, indent=2))
    raise SystemExit(result['status'] != 'PASS')
