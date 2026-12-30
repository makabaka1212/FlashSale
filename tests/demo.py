"""Create one local activity and follow a reservation to its final outcome."""
import os
import time
from http.client import HTTPException
from test_api import account, call


def main():
    if not os.getenv('ADMIN_TOKEN'):
        raise SystemExit('Set ADMIN_TOKEN in the same shell used to launch the service.')
    for _ in range(90):
        try:
            if call('/actuator/health')[1].get('status') == 'UP':
                break
        except (OSError, HTTPException):
            pass
        time.sleep(1)
    else:
        raise SystemExit('Service unavailable. Inspect docker compose logs app.')
    code, offer = call('/ops/offers', admin=True, data={'mode': 'ASYNC', 'stock': 1, 'title': 'Coffee voucher'})
    if code != 201:
        raise SystemExit(f'Cannot create activity: {code} {offer}')
    first, second = account(), account()
    path = '/api/offers/' + offer['id']
    print('Activity:', offer['id'])
    code, ack = call(path + '/claim', first, {})
    print('Original:', code, ack)
    assert code == 202
    retry = call(path + '/claim', first, {})[1]
    print('Retry:', retry)
    assert retry['orderId'] == ack['orderId']
    status, error = call(path + '/claim', second, {})
    print('Other user:', status, error)
    assert status == 409 and error['error'] == 'SOLD_OUT'
    for _ in range(100):
        result = call(path + '/mine', first)[1]
        if result.get('status') == 'CONFIRMED':
            break
        time.sleep(.2)
    print('Result:', result)
    audit = call('/ops/offers/' + offer['id'], admin=True)[1]
    print('Final inventory:', audit)
    assert result == dict(orderId=ack['orderId'], status='CONFIRMED')
    assert audit == dict(initial=1, remaining=0, confirmed=1, buyers=1, available=0, pending=0)


if __name__ == '__main__':
    main()
