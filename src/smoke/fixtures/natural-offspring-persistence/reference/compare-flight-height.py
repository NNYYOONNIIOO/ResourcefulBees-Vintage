"""Compare signed-height flight in 26.3 and two real FFD Overworlds."""

import argparse
import json
from math import dist, isfinite
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


PREFIX = 'FLIGHT_HEIGHT '
LEVELS = ('8', '0', '-8')
RB = tuple('rb:' + y for y in LEVELS)
FFD = tuple('ffd:' + y for y in LEVELS)
BOUNDS = {'below-min-start', 'min-to-void', 'ceiling-to-sky'}
TICKS = {'1', '10', '20', '30', '40', '50', '60'}
TOLERANCE = 5e-5


def validate(trace, kinds):
    require((trace['minY'], trace['maxY']) == (-64, 320) and set(trace['bounds']) == BOUNDS
            and set(trace['lanes']) == set(kinds), 'Missing extended world, build-limit probes or lanes')
    for name, row in trace['lanes'].items():
        require(row['observedTicks'] == 60 and set(row['samples']) == TICKS
                and all(len(sample) == 4 and all(map(isfinite, sample)) for sample in row['samples'].values()),
                f'Missing live tick observations for {name}: {row["observedTicks"]}, {list(row["samples"])}')


def compare(left, right):
    fields = ('floor', 'magma', 'nodes', 'installed', 'replanned', 'replaced', 'arrivedAt')
    mismatches = [key for key in fields if left[key] != right[key]]
    if any(left['samples'][tick][3] != right['samples'][tick][3] for tick in TICKS):
        mismatches.append('pathIndex')
    error = max(dist(left['samples'][t][:3], right['samples'][t][:3]) for t in TICKS)
    if error > TOLERANCE:
        mismatches.append('position')
    return {'mismatches': mismatches, 'max_position_error': error}


def read_forge(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['flight_height'] and receipt['phase'] == 'default' and receipt['passed']
            and receipt['child_exit_confirmed'] and receipt['jvm_exit'] == 0 and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a clean Forge signed-flight receipt')
    lines = [json.loads(line[len(PREFIX):]) for line in receipt['checks'] if line.startswith(PREFIX)]
    require(len(lines) == 1, 'Expected a single signed-flight witness')
    trace = lines[0]
    validate(trace, RB + FFD)
    require(all(trace['lanes'][name]['installed'] and trace['lanes'][name]['replaced']
                and trace['lanes'][name]['arrivedAt'] > 0 for name in FFD), 'Native FFD did not exercise all three lanes')
    return dict(ffd=receipt['ffd_version'], ffd_curse_file=receipt['ffd_curse_file'], artifacts=receipt['artifacts'],
                receipt_sha256=sha(path), actual=trace,
                bounds_mismatches=[name for name in reference['bounds'] if trace['bounds'][name] != reference['bounds'][name]],
                lanes={name: compare(trace['lanes'][name], reference['lanes'][name]) for name in RB})


def dual(rows):
    require(len(rows) == 2 and {row['ffd'] for row in rows} == {'1.7.0', '1.7.1'}
            and len({(row['artifacts']['port'], row['artifacts']['probe']) for row in rows}) == 1,
            'Expected the same port and probe on both FFD releases')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference', 'verify-against-baseline'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--forge', type=Path, action='append', default=[])
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    if args.reuse_reference:
        saved = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        reference, provenance = saved['reference'], saved['reference_26_3']
    else:
        if not all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)):
            parser.error('Pass the five upstream runner inputs, or reuse a previously recorded reference')
        lines, provenance = run_navigation_reference('FlightHeightReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        require(len(lines) == 1, 'Expected one GameTest witness')
        reference = json.loads(lines[0])
    validate(reference, RB)
    require(reference['bounds'] == {'below-min-start': [], 'min-to-void': [[0, 0, 0], [0, -1, 0]],
                                    'ceiling-to-sky': [[0, 0, 0], [0, 1, 0]]}, 'Unexpected 26.3 build-limit result')
    require(all(row['floor'] == 'WALKABLE' and row['magma'] == 'FIRE' and row['arrivedAt'] > 0
                and row['installed'] and row['replaced'] and row['nodes'] == row['replanned']
                for row in reference['lanes'].values()), f'Degenerate signed-flight reference: {reference}')
    rows = [read_forge(path, reference) for path in args.forge]
    if rows:
        dual(rows)
    report = dict(schema=1, scope='Real dry open corridors at three heights, stable world bounds and a forced replan. '
                  'The 26.3 GameTest ticks the pinned navigator with a Diamond-sized bee; the Forge integrated '
                  'world ticks installed Resourceful and native FFD bees. Goal selection and wet starts are not under test.',
                  position_tolerance=TOLERANCE, reference_26_3=provenance, reference=reference, forge=rows)
    if args.reuse_reference:
        report['reused_reference_sha256'] = sha(args.reuse_reference)
    if args.verify_against_baseline:
        old = json.loads(args.verify_against_baseline.read_text(encoding='utf-8'))
        require(old['reference'] == reference, 'Reference changed since the baseline')
        dual(old['forge'])
        dual(rows)
        controls = {row['ffd']: row['actual']['lanes'] for row in old['forge']}
        for row in rows:
            row['native_controls'] = {name: compare(row['actual']['lanes'][name], controls[row['ffd']][name]) for name in FFD}
        report['baseline_sha256'] = sha(args.verify_against_baseline)
        report['passed'] = all(not row['bounds_mismatches'] and all(not result['mismatches']
                               for result in (*row['lanes'].values(), *row['native_controls'].values())) for row in rows)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')
    print(f"26.3 build-bound behavior: {reference['bounds']}")
    for row in rows:
        print(f"FFD {row['ffd']}: {row['lanes']}; build bounds differ: {row['bounds_mismatches']}")
    return int(not report.get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
