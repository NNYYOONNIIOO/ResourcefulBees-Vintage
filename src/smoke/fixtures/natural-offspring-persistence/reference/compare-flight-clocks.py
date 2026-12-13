"""Compare the shared navigation clock scenarios using the pinned 26.3 navigator in a private GameTest."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


KEYS = {'wall_before', 'wall_after', 'resume_15', 'resume_16', 'handoff_8', 'handoff_9', 'handoff_31', 'handoff_32',
        'slow_100', 'slow_101', 'slow_end', 'fast_100', 'fast_101', 'fast_fresh_plan', 'exact_100', 'exact_101',
        'exact_end', 'zero_100', 'zero_101', 'zero_end', 'replan_initial', 'replan_20', 'replan_21', 'replan_dismounted'}
FIELDS = ('active', 'index', 'delayed', 'stuck', 'samePath')
# The unchanged legacy wall clock may vary with host load on the two multi-tick timelines.
NATIVE_STABLE = KEYS - {key for key in KEYS if key.startswith(('resume_', 'handoff_'))}


def boolean(text):
    return {'false': False, 'true': True, 'null': None}[text]


def read_reference(lines):
    rows = {}
    for row in lines:
        name, active, index, delayed, stuck, same = row.split('\t')
        require(name not in rows, f'Duplicate reference sample: {name}')
        rows[name] = {'active': boolean(active), 'index': int(index), 'delayed': boolean(delayed),
                      'stuck': boolean(stuck), 'samePath': boolean(same)}
    require(set(rows) == KEYS, 'Missing reference clock cases')
    for name in ('wall_before', 'wall_after', 'resume_15', 'handoff_31', 'slow_101', 'slow_end', 'fast_100',
                 'exact_101', 'exact_end', 'zero_end', 'fast_fresh_plan', 'replan_initial', 'replan_dismounted'):
        require(rows[name]['active'], f'Reference did not keep {name} active')
    for name in ('resume_16', 'handoff_32', 'fast_101'):
        require(not rows[name]['active'] and rows[name]['stuck'] is (name == 'fast_101'),
                f'Reference did not show the expected stop cause: {name}')
    for name in ('replan_20', 'replan_21'):
        require(all(rows[name][key] for key in ('active', 'delayed', 'samePath')), f'Reference did not defer {name}')
    require(not any(rows['replan_dismounted'][key] for key in ('delayed', 'samePath'))
            and not rows['fast_fresh_plan']['stuck'], 'Reference did not replace the deferred path or clear the stuck flag')
    return rows


def read_forge(path, modern):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    phase = receipt['phases']['write']
    data = phase['result']
    require(receipt['passed'] and receipt['flight_clocks'] and data['flightClocks'] and phase['child_exit_confirmed']
            and phase['jvm_exit'] == 0 and data['integratedServerStopped'], 'Expected a completed Forge flight-clock run')
    samples = data['flightClockResults']
    require(set(samples) == {'rb', 'ffd'} and all(set(rows) == KEYS for rows in samples.values()), 'Missing Forge clock cases')
    rb = samples['rb']
    return {'port_commit': receipt['port_commit'], 'ffd': receipt['ffd_version'], 'forge': receipt['forge'],
            'jar_sha256': receipt['artifact_sha256']['resourcefulbees-port.jar'],
            'probe_sha256': receipt['artifact_sha256']['rb-natural-offspring-persistence-probe.jar'],
            'receipt_sha256': sha(path), 'samples': samples,
            'different_from_26_3': {name: [key for key in FIELDS if rb[name].get(key) != modern[name][key]
                                          and (key != 'stuck' or rb[name].get(key) is not None)]
                                    for name in sorted(KEYS)}}


def verification(report, baseline, commit):
    require(baseline['donor'] == report['donor'], 'Baseline and candidate did not use the same 26.3 observations')
    candidates = [row for row in report['forge'] if row['port_commit'] == commit]
    require(len(candidates) == 2 and {row['ffd'] for row in candidates} == {'1.7.0', '1.7.1'}
            and len({(row['jar_sha256'], row['probe_sha256']) for row in candidates}) == 1,
            'Expected identical candidate jars with both FFD versions')
    old = {row['ffd']: row['samples']['ffd'] for row in baseline['forge']}
    errors = []
    for row in candidates:
        for name in sorted(KEYS):
            diff = row['different_from_26_3'][name]
            if diff or not isinstance(row['samples']['rb'][name].get('stuck'), bool):
                errors.append(f"FFD {row['ffd']} {name}: differing fields {diff} or missing stuck state")
        for name in sorted(NATIVE_STABLE):
            if old[row['ffd']][name] != row['samples']['ffd'][name]:
                errors.append(f"FFD {row['ffd']} {name}: the native control changed")
    return {'commit': commit, 'passed': not errors, 'failures': errors,
            'stable_native_cases': sorted(NATIVE_STABLE)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--forge', type=Path, required=True, action='append')
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--verify-commit')
    parser.add_argument('--baseline', type=Path)
    args = parser.parse_args()
    if bool(args.verify_commit) != bool(args.baseline):
        parser.error('--verify-commit and --baseline must be passed together')
    lines, provenance = run_navigation_reference('FlightClockReference.java', args.donor_root, args.annotations,
                                                  args.java, args.bundle, args.scratch)
    modern = read_reference(lines)
    rows = [read_forge(path, modern) for path in args.forge]
    report = {'schema': 1, 'scope': 'Controlled navigator calls in real worlds; real A* for the explicit path requests, not autonomous movement',
              'reference_26_3': provenance, 'donor': modern, 'forge': rows}
    for row in rows:
        changes = [name for name, diff in row['different_from_26_3'].items() if diff]
        print(f"{row['port_commit'][:7]} FFD {row['ffd']}: {len(changes)}/{len(KEYS)} different; {', '.join(changes) or 'none'}")
    if args.verify_commit:
        baseline = json.loads(args.baseline.read_text(encoding='utf-8'))
        report['verification'] = verification(report, baseline, args.verify_commit)
        report['verification']['baseline_sha256'] = sha(args.baseline)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, ensure_ascii=False)
        out.write('\n')
    print(f'Recorded navigation clock comparison: {args.report}')
    if args.verify_commit:
        for error in report['verification']['failures']:
            print(error)
        return 0 if report['verification']['passed'] else 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
