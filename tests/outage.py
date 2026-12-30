"""Opt-in fault drill. Stops only the local FlashSale Compose broker, restarts in finally."""
import subprocess
import time
from test_api import account, call


def broker(*args):
    subprocess.run(['docker', 'compose', '-p', 'flashsale', *args, 'rabbit'], check=True)


def main():
    alice, bob, carol = account(), account(), account()
    code, offer = call('/ops/offers', data={'stock': 2, 'mode': 'ASYNC'}, admin=True)
    assert code == 201, offer
    ops = '/ops/offers/' + offer['id']
    path = '/api/offers/' + offer['id']
    try:
        broker('stop')
        status, first = call(path + '/claim', alice, {})
        assert status == 202 and first['status'] == 'PENDING'
        status, second = call(path + '/claim', bob, {})
        assert status == 202 and second['status'] == 'PENDING'
        time.sleep(1)
        assert call(path + '/claim', alice, {}) == (202, first)
        user = call('/api/me', bob)[1]['userId']
        cancel = f"{ops}/reservations/{user}/{second['orderId']}/cancel"
        for _ in range(2):
            assert call(cancel, data={}, admin=True)[1]['status'] == 'CANCELLED'
        report = call(ops, admin=True)[1]
        print('offline:', report)
        assert (report['available'], report['pending'], report['remaining']) == (1, 1, 2)
        assert call(path + '/claim', carol, {})[0] == 202
        assert call(path + '/claim', bob, {})[1]['status'] == 'CANCELLED'
    finally:
        broker('up', '-d', '--wait')
    for _ in range(90):
        report = call(ops, admin=True)[1]
        if report['pending'] == 0:
            break
        time.sleep(1)
    print('recovered:', report)
    assert report == dict(initial=2, available=0, remaining=0, confirmed=2, buyers=2, pending=0)
    assert call(path + '/mine', alice)[1] == dict(orderId=first['orderId'], status='CONFIRMED')
    assert call(path + '/mine', bob)[1]['status'] == 'CANCELLED'
    assert call(path + '/mine', carol)[1]['status'] == 'CONFIRMED'


if __name__ == '__main__':
    main()
