"""One local JMeter process per offer. Credentials stay outside the saved results."""
import argparse
import csv
import json
import math
import os
import subprocess
import sys
import tempfile
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'tests'))
from test_api import account, call


def trial(args, target, tokens, name, mode, loops, stock):
    code, offer = call('/ops/offers', data={'stock': stock, 'mode': mode}, admin=True)
    if code != 201:
        raise RuntimeError(offer)
    output = target / (name + '.jtl')
    command = ['java', '-jar', str(Path(os.environ['JMETER_HOME']) / 'bin/ApacheJMeter.jar'),
               '-n', '-Jhttpclient.reset_state_on_thread_group_iteration=false',
               '-t', str(HERE / 'claim.jmx'), '-l', str(output), '-j', str(target / (name + '.log')),
               f'-Joffer={offer["id"]}', f'-Jtokens={tokens}', f'-Jthreads={args.threads}', f'-Jloops={loops}']
    # Poll during the run so JVM startup and shutdown do not inflate the order drain time.
    with subprocess.Popen(command, stdout=subprocess.DEVNULL) as proc:
        deadline = time.monotonic() + 150
        while True:
            code, audit = call('/ops/offers/' + offer['id'], admin=True)
            if code == 200 and audit['pending'] == 0 and audit['confirmed'] == stock:
                observed = time.time_ns() // 1_000_000
                break
            if proc.poll() not in (0, None) or time.monotonic() > deadline:
                proc.terminate()
                raise RuntimeError(f'No convergence: {audit}, see {target}')
            if proc.poll() == 0 and audit.get('pending') == 0:
                raise RuntimeError(f'Unexpected stock: {audit}, see {target}')
            time.sleep(.05)
        if proc.wait(timeout=120):
            raise RuntimeError(f'JMeter failed, see {target}')
    with output.open(encoding='utf-8-sig') as stream:
        rows = list(csv.DictReader(stream))
    accepted = '200' if mode == 'SYNC' else '202'
    counts = Counter(r['responseCode'] for r in rows)
    code, audit = call('/ops/offers/' + offer['id'], admin=True)
    total = args.threads * loops
    if (counts != Counter({accepted: stock, '409': total - stock})
            or any(r['success'] != 'true' for r in rows) or code != 200
            or audit != dict(initial=stock, remaining=0, confirmed=stock, buyers=stock, available=0, pending=0)):
        raise RuntimeError(f'Invalid run: {counts}, {audit}, see {output}')
    elapsed = sorted(int(r['elapsed']) for r in rows)
    start = min(int(r['timeStamp']) for r in rows)
    finish = max(int(r['timeStamp']) + int(r['elapsed']) for r in rows)
    result = dict(mode=mode, threads=args.threads, samples=total, codes=dict(counts),
                  window_ms=finish - start, qps=round(total * 1000 / (finish - start), 1),
                  p50_ms=elapsed[math.ceil(.50 * total) - 1], p99_ms=elapsed[math.ceil(.99 * total) - 1],
                  observed_full_sale_ms=observed - start, audit=audit)
    print(name, result, flush=True)
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--threads', type=int, default=32)
    parser.add_argument('--loops', type=int, default=32)
    parser.add_argument('--stock', type=int, default=128)
    parser.add_argument('--rounds', type=int, default=3)
    args = parser.parse_args()
    total = args.threads * args.loops
    if not (0 < args.threads <= 128 and 0 < args.stock <= total <= 10000 and args.rounds > 0):
        parser.error('Use 1–128 threads and stock <= requests <= 10000')
    if not os.getenv('ADMIN_TOKEN') or not os.getenv('JMETER_HOME'):
        parser.error('Set ADMIN_TOKEN and JMETER_HOME first')
    target = HERE / 'runs' / time.strftime('%Y%m%d-%H%M%S')
    target.mkdir(parents=True)
    print(f'Preparing {total} accounts outside the measured interval', flush=True)
    with tempfile.TemporaryDirectory(dir=target) as temp:
        tokens = Path(temp) / 'tokens.csv'
        with ThreadPoolExecutor(8) as pool:
            tokens.write_text(''.join(t + '\n' for t in pool.map(lambda _: account(), range(total))), encoding='utf8')
        modes = ['SYNC', 'ASYNC']
        for mode in modes:
            trial(args, target, tokens, 'warmup-' + mode, mode, min(args.loops, 4), min(args.stock, args.threads))
        results = []
        for i in range(args.rounds):
            for mode in modes:
                results.append(trial(args, target, tokens, f'{i+1}-{mode}', mode, args.loops, args.stock))
                (target / 'summary.json').write_text(json.dumps(results, indent=2) + '\n', encoding='utf8')
            modes.reverse()
    print(target)


if __name__ == '__main__':
    main()
