"""Exercise Step 4c against a running backend using a temporary account.

Usage: python databases/tests/account_smoke.py
Requires a loaded catalogue. Only this test account and its ratings are removed.
This checks HTTP behavior; it does not prove graph convergence or failover.
"""
import argparse
import json
import secrets
import sys
import uuid
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def require(condition, message):
    if not condition:
        raise AssertionError(message)


class Api:
    def __init__(self, base):
        self.base = base.rstrip('/')
        self.token = None

    def call(self, method, path, body=None, expected=200, authenticated=True):
        headers = {'Accept': 'application/json'}
        if authenticated and self.token:
            headers['Authorization'] = 'Bearer ' + self.token
        encoded = None
        if body is not None:
            encoded = json.dumps(body).encode('utf-8')
            headers['Content-Type'] = 'application/json'
        request = Request(self.base + '/api' + path, encoded, headers, method=method)
        try:
            with urlopen(request, timeout=60) as response:
                status, raw = response.status, response.read()
        except HTTPError as error:
            status, raw = error.code, error.read()
        if status != expected:
            raise AssertionError(f'{method} {path}: expected {expected}, got {status}: '
                                 + raw.decode('utf-8', errors='replace')[:400])
        return json.loads(raw) if raw else None


def run(base, movie_id=None):
    api = Api(base)
    require(api.call('GET', '/health').get('status') == 'ok', 'Backend health failed')
    movies = api.call('GET', '/movies?page=0&size=1')
    require(bool(movies), 'Catalogue is empty. Load the fixture or select your loaded database.')
    movie_id = movie_id if movie_id is not None else movies[0]['id']
    name = 'smoke_' + uuid.uuid4().hex[:16]
    password = secrets.token_urlsafe(18)
    new_password = secrets.token_urlsafe(18)
    created = False
    try:
        registered = api.call('POST', '/auth/register', {'username': name, 'password': password},
                              authenticated=False)
        api.token = registered['token']
        created = True
        require(registered['account']['role'] == 'USER', 'New account must be USER')
        require('passwordHash' not in registered['account'], 'Password hash exposed')
        account_id = registered['account']['id']
        require(api.call('GET', '/users/me')['id'] == account_id, 'Own account mismatch')
        print('PASS registration and authenticated account read')

        api.call('POST', '/auth/register', {'username': name, 'password': password},
                 expected=409, authenticated=False)
        api.call('POST', '/auth/login', {'username': name, 'password': 'wrong-password'},
                 expected=401, authenticated=False)
        login = api.call('POST', '/auth/login', {'username': name, 'password': password},
                         authenticated=False)
        api.token = login['token']
        print('PASS duplicate username rejection and login checks')

        path = f'/users/me/ratings/{movie_id}'
        first = api.call('PUT', path, {'rating': 4.5})
        updated = api.call('PUT', path, {'rating': 5.0})
        require(first['rating']['id'] == updated['rating']['id'], 'Rating ID changed on edit')
        require(api.call('GET', path)['rating'] == 5.0, 'Own rating did not update')
        require(len(api.call('GET', '/users/me/ratings?page=0&size=20')) == 1,
                'Repeated update created duplicate ratings')
        api.call('PUT', path, {'rating': 4.3}, expected=400)
        print('PASS rating insert, edit, unique ID, history and half-star validation')
        api.call('DELETE', path)
        require(api.call('GET', path) is None, 'Removed rating still returned')
        print('PASS rating removal')

        api.call('PUT', '/users/me', {'username': name, 'currentPassword': 'wrong-password'},
                 expected=403)
        name += '_edit'
        changed = api.call('PUT', '/users/me', {'username': name, 'currentPassword': password,
                                               'password': new_password})
        require(changed['username'] == name, 'Username change missing')
        api.call('POST', '/auth/login', {'username': name, 'password': password},
                 expected=401, authenticated=False)
        login = api.call('POST', '/auth/login', {'username': name, 'password': new_password},
                         authenticated=False)
        api.token = login['token']
        print('PASS profile update and old/new password checks')

        api.call('DELETE', '/users/me')
        created = False
        api.call('POST', '/auth/login', {'username': name, 'password': new_password},
                 expected=401, authenticated=False)
        print('PASS account deletion and login rejection')
        print('HTTP smoke checks passed. Graph recovery/concurrency checks remain separate.')
    finally:
        if created:
            try:
                api.call('DELETE', '/users/me')
                print('Cleaned up the temporary smoke-test account.')
            except Exception as error:
                print(f'Cleanup failed for temporary user {name}: {error}', file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://localhost:8080')
    parser.add_argument('--movie-id', type=int)
    args = parser.parse_args()
    try:
        run(args.base_url, args.movie_id)
    except (AssertionError, KeyError, TypeError, URLError, TimeoutError) as error:
        parser.exit(1, f'FAIL: {error}\n')


if __name__ == '__main__':
    main()
