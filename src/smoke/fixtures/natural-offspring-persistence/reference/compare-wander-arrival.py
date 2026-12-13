"""Measure one-block wander arrival in the real 26.3 and Forge navigators."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


PREFIX = 'WANDER_ARRIVAL '
SCENARIOS = ('start-adjacent', 'open-and-recompute', 'supported-open', 'blocked-goal', 'diagonal', 'stranded', 'exact-control')
FIELDS = ('reach', 'nodes', 'installed', 'sameTargetCache', 'differentReachCache', 'recomputed', 'deferred')


def index(rows):
    result = {row['scenario']: row for row in rows}
    require(len(rows) == len(result) and set(result) == set(SCENARIOS), 'Expected all unique arrival cases')
    return result


def check_reference(reference):
    start, cache, supported, blocked, diagonal, stranded, exact = (reference[name] for name in SCENARIOS)
    require(start['nodes'] == [[0, 0, 0]] and start['installed'] and start['referenceReached']
            and cache['nodes'][-1] == [5, 0, 0] and cache['recomputed'] == [[5, 0, 0]]
            and cache['sameTargetCache'] and cache['differentReachCache'] and cache['deferred']
            and supported['nodes'][-1] == [6, 0, 0] and supported['referenceReached']
            and blocked['nodes'][-1] == [3, 0, 0] and blocked['referenceReached']
            and len(diagonal['nodes']) > 1 and diagonal['referenceReached']
            and stranded['nodes'] == [[0, 0, 0]] and stranded['installed'] and not stranded['referenceReached']
            and exact['nodes'][-1] == [6, 0, 0] and exact['referenceReached'],
            f'Reference did not exercise reached and partial routes, Manhattan distance and replan radius: {reference}')


def read_forge(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and receipt['wander_arrival'] and receipt['phase'] in {'default', 'manual'}
            and receipt['jvm_exit'] == 0 and receipt['child_exit_confirmed']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a verified arrival fixture run')
    rows = index([json.loads(row[len(PREFIX):]) for row in receipt['checks'] if row.startswith(PREFIX)])
    differences = {name: [key for key in FIELDS if rows[name].get(key) != reference[name].get(key)] for name in SCENARIOS}
    return dict(ffd=receipt['ffd_version'], ffd_curse_file=receipt['ffd_curse_file'], phase=receipt['phase'],
                artifacts=receipt['artifacts'], receipt_sha256=sha(path), cases=rows, differences=differences)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--forge', type=Path, action='append', default=[])
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--verify-dual-ffd', action='store_true')
    args = parser.parse_args()
    if args.reuse_reference:
        saved = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        reference, provenance = index(list(saved['reference'].values())), saved['reference_26_3']
    else:
        if not all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)):
            parser.error('Pass the five upstream runner inputs, or reuse a verified reference report')
        lines, provenance = run_navigation_reference('WanderArrivalReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        require(len(lines) == 1, 'Expected a single GameTest result')
        reference = index(json.loads(lines[0]))
    check_reference(reference)
    rows = [read_forge(path, reference) for path in args.forge]
    report = dict(schema=1, scope='Real 26.3 donor and Forge navigator requests in private worlds on the same stone '
                  'arenas. Records paths, installation, caching and explicit recomputation, not movement or goal scheduling. '
                  'The reference records its canReach bit; legacy Path has no such bit.', reference_26_3=provenance,
                  reference=reference, forge=rows)
    if args.reuse_reference:
        report['reused_reference_sha256'] = sha(args.reuse_reference)
    if args.verify_dual_ffd:
        require(len(rows) == 2 and {row['ffd'] for row in rows} == {'1.7.0', '1.7.1'}
                and len({(row['phase'], row['artifacts']['port'], row['artifacts']['probe']) for row in rows}) == 1,
                'Expected one phase, port and probe build with both FFD releases')
        report['passed'] = not any(any(row['differences'].values()) for row in rows)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2)
        out.write('\n')
    for row in rows:
        mismatches = {name: fields for name, fields in row['differences'].items() if fields}
        print(f"FFD {row['ffd']} {row['phase']}: {len(reference) - len(mismatches)}/{len(reference)} match; {mismatches}")
    return int(not report.get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
