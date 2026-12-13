"""Compare default wander destinations before the pathfinder accepts or rejects them."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


PREFIX = 'WANDER_SELECTION '
SCENARIOS = ('no-support', 'air-tie', 'air-ranks-above-torch', 'ground-fallback', 'near-valid-hive',
             'far-valid-hive', 'far-missing-hive', 'navigation-busy', 'rise-through-glass')


def index(rows):
    result = {row['scenario']: row for row in rows}
    require(len(rows) == len(result) and set(result) == set(SCENARIOS), 'Expected all unique wander cases')
    return result


def read_forge(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and receipt['phase'] == 'default' and not receipt['retarget_only']
            and receipt['jvm_exit'] == 0 and receipt['child_exit_confirmed']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a clean default-mode Forge run')
    rows = index([json.loads(row[len(PREFIX):]) for row in receipt['checks'] if row.startswith(PREFIX)])
    differences = {name: [key for key in ('started', 'requests', 'nextRandom') if rows[name][key] != reference[name][key]]
                   for name in SCENARIOS}
    return dict(ffd=receipt['ffd_version'], ffd_curse_file=receipt['ffd_curse_file'],
                artifacts=receipt['artifacts'], receipt_sha256=sha(path), cases=rows, differences=differences)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--forge', type=Path, required=True, action='append')
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--verify-dual-ffd', action='store_true')
    args = parser.parse_args()
    if args.reuse_reference:
        saved = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        reference, provenance = saved['reference'], saved['reference_26_3']
        index(list(reference.values()))
    else:
        if not all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)):
            parser.error('Pass the five upstream runner inputs, or reuse a verified reference report')
        lines, provenance = run_navigation_reference('WanderSelectionReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        require(len(lines) == 1, 'Expected a single GameTest result')
        reference = index(json.loads(lines[0]))
    require(all(row['started'] == (name != 'navigation-busy') and len(row['requests']) <= 1 for name, row in reference.items())
            and not reference['no-support']['requests'] and not reference['navigation-busy']['requests']
            and all(reference[name]['requests'] for name in set(SCENARIOS) - {'no-support', 'navigation-busy'}),
            'Reference did not exercise default selection and its idle/busy gates')
    rows = [read_forge(path, reference) for path in args.forge]
    report = dict(schema=1, scope='Destination and random stream only. The unchanged 26.3 goal and sampler use the '
                 'donor navigator for stability and an adapter for hive validity. Both path stubs return null; '
                 'neither path following nor the full 26.3 mod or goal scheduler is exercised.', reference_26_3=provenance,
                 reference=reference, forge=rows)
    if args.reuse_reference:
        report['reused_reference_sha256'] = sha(args.reuse_reference)
    if args.verify_dual_ffd:
        require(len(rows) == 2 and {row['ffd'] for row in rows} == {'1.7.0', '1.7.1'}
                and len({(row['artifacts']['port'], row['artifacts']['probe']) for row in rows}) == 1,
                'Expected one port and probe build with both FFD releases')
        report['passed'] = not any(any(row['differences'].values()) for row in rows)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2)
        out.write('\n')
    for row in rows:
        mismatches = {name: fields for name, fields in row['differences'].items() if fields}
        print(f"FFD {row['ffd']}: {len(reference) - len(mismatches)}/{len(reference)} match; {mismatches}")
    return int(not report.get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
