"""Black-box checks for a running local instance, with fresh data on each run."""
import json
import os
import unittest
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE = 'http://127.0.0.1:18080'


def call(path, token=None, data=None, *, admin=False, method=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if admin:
        headers['X-Admin-Token'] = os.environ['ADMIN_TOKEN']
    body = None if data is None else json.dumps(data).encode()
    req = Request(BASE + path, body, headers, method=method)
    try:
        response = urlopen(req, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        return response.status, json.loads(response.read() or b'{}')


def account():
    credentials = dict(username='u' + uuid.uuid4().hex[:16], password=uuid.uuid4().hex)
    code, _ = call('/api/auth/register', data=credentials)
    assert code == 201, code
    code, session = call('/api/auth/login', data=credentials)
    assert code == 200, code
    return session['token']


class ApiTest(unittest.TestCase):
    def test_session_revocation(self):
        token = account()
        self.assertEqual(call('/api/me', token)[0], 200)
        self.assertEqual(call('/api/auth/logout', token, {})[0], 204)
        self.assertEqual(call('/api/me', token)[0], 401)
        self.assertEqual(call('/api/me', 'malformed')[0], 401)
