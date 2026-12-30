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

    def test_last_coupon_and_duplicate_requests(self):
        from concurrent.futures import ThreadPoolExecutor
        code, offer = call('/ops/offers', data={'stock': 1, 'mode': 'SYNC'}, admin=True)
        self.assertEqual(code, 201)
        path = '/api/offers/' + offer['id']
        buyer, other = account(), account()
        with ThreadPoolExecutor(12) as pool:
            results = list(pool.map(lambda _: call(path + '/claim', buyer, {}), range(24)))
        self.assertEqual({code for code, _ in results}, {200})
        self.assertEqual(len({r['orderId'] for _, r in results}), 1)
        self.assertEqual(call(path + '/mine', buyer)[1]['status'], 'CONFIRMED')
        self.assertEqual(call(path + '/mine', other)[0], 404)
        self.assertEqual(call(path + '/claim', other, {})[0], 409)
        self.assertEqual(call('/ops/offers/' + offer['id'])[0], 403)
        stats = call('/ops/offers/' + offer['id'], admin=True)[1]
        self.assertEqual((stats['remaining'], stats['confirmed']), (0, 1))
