"""Black-box checks for a running local instance, with fresh data on each run."""
import atexit
import json
import os
import unittest
import uuid
from http.client import HTTPConnection
from threading import local

connections = local()


def call(path, token=None, data=None, *, admin=False, method=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if admin:
        headers['X-Admin-Token'] = os.environ['ADMIN_TOKEN']
    body = None if data is None else json.dumps(data).encode()
    if not hasattr(connections, 'http'):
        connections.http = HTTPConnection('127.0.0.1', 18080, timeout=10)
        atexit.register(connections.http.close)
    http = connections.http
    http.request(method or ('GET' if body is None else 'POST'), path, body, headers)
    with http.getresponse() as response:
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

    def test_concurrent_claims_converge(self):
        from concurrent.futures import ThreadPoolExecutor
        import time
        code, offer = call('/ops/offers', data={'stock': 9, 'mode': 'ASYNC'}, admin=True)
        self.assertEqual(code, 201)
        path = '/api/offers/' + offer['id']
        with ThreadPoolExecutor(16) as pool:
            tokens = list(pool.map(lambda _: account(), range(24)))
            results = list(pool.map(lambda t: call(path + '/claim', t, {}), tokens * 3))
        self.assertEqual({code for code, _ in results} - {200, 202, 409}, set())
        winners = {t: r['orderId'] for t, (code, r) in zip(tokens * 3, results) if code != 409}
        self.assertEqual(len(winners), 9)
        self.assertEqual(len(set(winners.values())), 9)
        for t, (code, result) in zip(tokens * 3, results):
            if t in winners:
                self.assertEqual(result['orderId'], winners[t])
            else:
                self.assertEqual(result['error'], 'SOLD_OUT')
        for _ in range(100):
            report = call('/ops/offers/' + offer['id'], admin=True)[1]
            if report['pending'] == 0:
                break
            time.sleep(.1)
        self.assertEqual((report['confirmed'], report['buyers'], report['pending']), (9, 9, 0))
        self.assertEqual((report['remaining'], report['available']), (0, 0))
        for t, order in winners.items():
            self.assertEqual(call(path + '/mine', t)[1], {'orderId': order, 'status': 'CONFIRMED'})

        # An operator racing a successful commit cannot refund a confirmed coupon.
        t, order = next(iter(winners.items()))
        user = call('/api/me', t)[1]['userId']
        cancel = f"/ops/offers/{offer['id']}/reservations/{user}/{order}/cancel"
        self.assertEqual(call(cancel, data={}, admin=True), (200, {'orderId': order, 'status': 'CONFIRMED'}))
        self.assertEqual(call('/ops/offers/' + offer['id'], admin=True)[1]['available'], 0)

    def test_shops_and_social(self):
        token = account()
        self.assertEqual(call('/api/shops/1', token)[1]['name'], 'Maple Coffee')
        self.assertEqual(call('/api/shops/1', token)[0], 200)
        self.assertEqual(call('/api/shops/999', token)[0], 404)
        peer = account()
        user = call('/api/me', peer)[1]['userId']
        for _ in range(2):
            self.assertEqual(call('/api/shops/1/like', token, {})[0], 200)
            self.assertEqual(call('/api/check-in', token, {})[1]['daysThisMonth'], 1)
            self.assertEqual(call(f'/api/follow/{user}', token, {})[0], 200)
        self.assertIn(user, call('/api/follow', token)[1])
        self.assertEqual(call('/api/shops/top', token)[1][0]['shopId'], 1)

    def test_time_window_and_access_control(self):
        import time
        buyer = account()
        now = int(time.time() * 1000)
        for mode in ['SYNC', 'ASYNC']:
            for start, end in [(1, 2), (now + 60000, now + 120000)]:
                data = dict(mode=mode, stock=1, startsAt=start, endsAt=end)
                code, offer = call('/ops/offers', data=data, admin=True)
                self.assertEqual(code, 201)
                path = '/api/offers/' + offer['id']
                self.assertEqual(call(path + '/claim', data={})[0], 401)
                self.assertEqual(call(path + '/claim', buyer, {}), (409, {'error': 'CLOSED'}))
                self.assertEqual(call(path + '/mine', buyer)[0], 404)
