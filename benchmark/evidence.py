"""Export timing data without credentials or URLs, then reproduce the published figures."""
import argparse
import csv
import json
import math
from collections import Counter
from pathlib import Path
from statistics import median

RESULTS = Path(__file__).resolve().parent / 'results'


def export(run):
    OUT.mkdir(parents=True, exist_ok=True)
    summary = json.loads((run / 'summary.json').read_text(encoding='utf8'))
    with (OUT / 'samples.csv').open('w', newline='', encoding='utf8') as dest:
        writer = csv.writer(dest, lineterminator='\n')
        writer.writerow(['trial', 'start_ms', 'elapsed_ms', 'code'])
        for i, item in enumerate(summary):
            path = run / f"{i // 2 + 1}-{item['mode']}.jtl"
            with path.open(encoding='utf-8-sig') as src:
                rows = list(csv.DictReader(src))
            zero = min(int(row['timeStamp']) for row in rows)
            for row in rows:
                assert row['success'] == 'true'
                writer.writerow([i + 1, int(row['timeStamp']) - zero, row['elapsed'], row['responseCode']])
    (OUT / 'summary.json').write_text(json.dumps(summary, indent=2) + '\n', encoding='utf8')


def verify():
    summary = json.loads((OUT / 'summary.json').read_text(encoding='utf8'))
    with (OUT / 'samples.csv').open(encoding='utf8') as src:
        rows = list(csv.DictReader(src))
    assert len(rows) == sum(r['samples'] for r in summary)
    for i, item in enumerate(summary, 1):
        samples = [r for r in rows if int(r['trial']) == i]
        elapsed = sorted(int(r['elapsed_ms']) for r in samples)
        window = max(int(r['start_ms']) + int(r['elapsed_ms']) for r in samples)
        counts = Counter(r['code'] for r in samples)
        assert counts == item['codes']
        assert len(samples) == item['samples'] and window == item['window_ms']
        assert round(1000 * len(samples) / window, 1) == item['qps']
        for p in [50, 99]:
            assert elapsed[math.ceil(len(samples) * p / 100) - 1] == item[f'p{p}_ms']
        audit = item['audit']
        assert audit['initial'] == audit['confirmed'] == audit['buyers']
        assert counts['200' if item['mode'] == 'SYNC' else '202'] == audit['confirmed']
        assert audit['remaining'] == audit['pending'] == audit['available'] == 0
        print(i, item['mode'], item['qps'], item['p50_ms'], item['p99_ms'], item['observed_full_sale_ms'])
    for mode in ('SYNC', 'ASYNC'):
        group = [r for r in summary if r['mode'] == mode]
        print(mode, {k: round(median(r[k] for r in group), 2)
                     for k in ('qps', 'p50_ms', 'p99_ms', 'observed_full_sale_ms')})


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--export', type=Path, help='Replace the example data with a completed run')
    parser.add_argument('--profile', choices=['host', 'compose'], default='compose')
    args = parser.parse_args()
    OUT = RESULTS / args.profile
    if args.export:
        export(args.export)
    verify()
