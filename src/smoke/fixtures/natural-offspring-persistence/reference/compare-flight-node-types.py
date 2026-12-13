"""Run the pinned 26.3 donor evaluator on the exact layouts from completed Forge receipts."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha

KEYS = ('cell', 'volume', 'priority', 'cost')
ALIASES = {'DAMAGE_FIRE': 'FIRE', 'DANGER_FIRE': 'FIRE_IN_NEIGHBOR',
           'DAMAGE_CACTUS': 'DAMAGING', 'DANGER_CACTUS': 'DAMAGING_IN_NEIGHBOR', 'DAMAGE_OTHER': 'DAMAGE_CAUTIOUS'}


def observed(row, key):
    value = row.get(key)
    return ALIASES.get(value, value) if key in ('cell', 'volume') else value


def read_forge(path):
    report = json.loads(path.read_text(encoding='utf-8'))
    phase = report['phases']['write']
    data = phase['result']
    require(report['passed'] and report['flight_node_types'] and data['flightNodeTypes']
            and phase['jvm_exit'] == 0 and phase['child_exit_confirmed'] and data['integratedServerStopped'],
            'Expected a completed Forge node classification run')
    samples = data['flightNodeTypeResults']
    specification = [(row['name'], row['beeY'], row['layout']) for row in samples]
    require(len({name for name, _, _ in specification}) == len(specification) >= 25, 'Incomplete Forge layouts')
    return report, samples, specification


def read_reference(lines, specification):
    modern = {}
    for line in lines:
        name, cell, volume, priority, cost, width, height = line.split('\t')
        require(name not in modern, f'Duplicate reference row: {name}')
        modern[name] = {'cell': cell, 'volume': volume, 'priority': float(priority),
                        'cost': None if cost == '-' else float(cost), 'width': float(width), 'height': float(height)}
    require(set(modern) == {name for name, _, _ in specification}, 'Reference and Forge did not observe the same layouts')
    return modern


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--forge', type=Path, required=True, action='append')
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--verify-commit', help='require this candidate to match the 26.3 observations on both FFD versions')
    parser.add_argument('--baseline', type=Path, help='baseline comparison used to gate unchanged native FFD behavior')
    args = parser.parse_args()
    if bool(args.verify_commit) != bool(args.baseline):
        parser.error('--verify-commit and --baseline must be supplied together')
    forge = [read_forge(path) for path in args.forge]
    specification = forge[0][2]
    require(all(spec == specification for _, _, spec in forge), 'Forge cases changed between runs')
    tsv = ''.join(f'{name}\t{bee_y}\t{layout}\n' for name, bee_y, layout in specification)
    lines, reference = run_navigation_reference('FlightPlannerReference.java', args.donor_root, args.annotations,
                                                args.java, args.bundle, args.scratch, tsv=tsv)
    modern = read_reference(lines, specification)
    comparisons = []
    for path, (receipt, samples, _) in zip(args.forge, forge):
        checks = {}
        for sample in samples:
            name, rb, native = sample['name'], sample['rb'], sample['ffd']
            donor = modern[name]
            require(tuple(rb[key] for key in ('width', 'height')) == tuple(donor[key] for key in ('width', 'height')),
                    f'{name}: Diamond dimensions do not match')
            differences = [key for key in KEYS if observed(rb, key) != donor[key]]
            checks[name] = {'rb': rb, 'ffd_native': native, 'different_from_26_3': differences}
        row = {'ffd': receipt['ffd_version'], 'port_commit': receipt['port_commit'],
               'jar_sha256': receipt['artifact_sha256']['resourcefulbees-port.jar'],
               'probe_jar_sha256': receipt['artifact_sha256']['rb-natural-offspring-persistence-probe.jar'],
               'receipt_sha256': sha(path), 'checks': checks}
        print(f"{row['port_commit'][:7]} FFD {row['ffd']}: "
              f"{sum(bool(value['different_from_26_3']) for value in checks.values())}/{len(checks)} layouts differ")
        comparisons.append(row)
    report = {'schema': 1, 'scope': 'Live-loaded Forge evaluators vs pinned 26.3 donor evaluator; fixed read-only grids',
              'sample_xyz': [0, 64, 0], 'layouts': {name: {'beeY': bee_y, 'cells': layout}
                                                    for name, bee_y, layout in specification},
              'reference_26_3': reference, 'normalized_forge_types': ALIASES, 'donor': modern, 'forge': comparisons}
    if args.verify_commit:
        baseline = json.loads(args.baseline.read_text(encoding='utf-8'))
        require(baseline['layouts'] == report['layouts'] and baseline['donor'] == modern,
                'Baseline did not observe the same 26.3 inputs and node costs')
        by_version = {row['ffd']: row['checks'] for row in baseline['forge']}
        checks = [row for row in comparisons if row['port_commit'] == args.verify_commit]
        require({row['ffd'] for row in checks} == {'1.7.0', '1.7.1'} and len(checks) == 2
                and len({row['jar_sha256'] for row in checks}) == 1, 'Expected the same candidate JAR on both FFD versions')
        failures = []
        for row in checks:
            for name, case in row['checks'].items():
                if case['different_from_26_3']:
                    failures.append(f"FFD {row['ffd']} {name}: differs from 26.3 on {case['different_from_26_3']}")
                if case['ffd_native'] != by_version[row['ffd']][name]['ffd_native']:
                    failures.append(f"FFD {row['ffd']} {name}: native FFD classification changed")
        report['verification'] = {'port_commit': args.verify_commit, 'baseline_sha256': sha(args.baseline),
                                  'passed': not failures, 'failures': failures}
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, ensure_ascii=False)
        out.write('\n')
    print(f'Recorded node classifications: {args.report}')
    if args.verify_commit:
        for failure in failures:
            print(failure)
        return 1 if failures else 0
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
