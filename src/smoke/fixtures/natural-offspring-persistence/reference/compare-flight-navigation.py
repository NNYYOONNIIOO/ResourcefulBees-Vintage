"""Compare Forge's live waypoint choices with replay of the pinned 26.3 path follower."""

import argparse
import json
from pathlib import Path

from flight_reference_runtime import BUNDLE, INNER, require, run_reference, sha

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[4]
RB = ('rb_wall', 'rb_open')
NATIVE = 'ffd_wall'
PORT = 'resourcefulbees-port.jar'
PROBE = 'rb-natural-offspring-persistence-probe.jar'
DETOUR_FAILED = 'Resourceful bee dropped the wall detour'
TYPE = {'DANGER_FIRE': 'FIRE_IN_NEIGHBOR', 'DANGER_CACTUS': 'DAMAGING_IN_NEIGHBOR',
        'DANGER_OTHER': 'DAMAGING_IN_NEIGHBOR'}


def trip_rows(dataset, results):
    for name in RB:
        run = results[name]
        nodes = ';'.join(f"{n['x']},{n['y']},{n['z']},{TYPE.get(n['type'], n['type'])}" for n in run['path'])
        for start, following in zip(run['samples'], run['samples'][1:]):
            if following['tick'] != start['tick'] + 1 or not 0 <= start['index'] < len(run['path']):
                continue
            if following['index'] < 0:
                # Legacy wall-clock/stuck cancellation is not a waypoint decision.
                continue
            key = f"{dataset}_{name}_{start['tick']}"
            fields = (key, str(run['hasWall']).lower(), run['width'], run['height'],
                      start['index'], start['x'], start['y'], start['z'], nodes)
            yield key, '\t'.join(map(str, fields)), following['index']


def trip_summary(results):
    keys = ('path', 'firstChosen', 'reachedAt', 'crossZ', 'largestAdvance', 'horizontalHits', 'finishedTick')
    return {name: {key: row[key] for key in keys} for name, row in results.items()}


def read_trips(receipt):
    phases = receipt['phases']
    write = phases['write']
    result = write['result']
    require(receipt['flight_navigation'] and write['child_exit_confirmed'] and write['jvm_exit'] == 0
            and result['flightNavigation'] and result['integratedServerStopped']
            and result['ffdVersion'] == receipt['ffd_version'], 'Expected a completed flight writer')
    if receipt['passed']:
        require(result['passed'] and set(phases) == {'write', 'reopen'}
                and phases['reopen']['jvm_exit'] == 0 and phases['reopen']['child_exit_confirmed']
                and phases['reopen']['result']['passed'], 'Expected a passing writer and reopener')
    else:
        require(set(phases) == {'write'} and not result['passed'] and DETOUR_FAILED in (result['error'] or ''),
                'Expected the recorded live detour failure, not an interrupted or incomplete probe')
    rows = result['flightNavigationResults']
    require(set(rows) == {*RB, NATIVE} and all(row['finishedTick'] == 160 for row in rows.values()),
            'Flight fixture did not finish all scenes')
    return rows, result['error']


def native_drift(before, after):
    # Native FFD retains its behavior; minor position jitter between separately
    # spawned entities is not a difference in path, cursor or outcome.
    require(trip_summary({NATIVE: before}) == trip_summary({NATIVE: after}), 'Native FFD outcome changed')
    a, b = before['samples'], after['samples']
    require([(row['tick'], row['index']) for row in a] == [(row['tick'], row['index']) for row in b],
            'Native FFD cursor trace changed')
    drift = max(abs(left[axis] - right[axis]) for left, right in zip(a, b) for axis in ('x', 'y', 'z'))
    require(drift < 0.005, f'Native FFD trajectory changed by {drift} blocks')
    return drift


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('before', 'after', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    old, new = [json.loads(p.read_text(encoding='utf-8')) for p in (args.before, args.after)]
    require(not old['passed'], 'Expected the known failing baseline as the first receipt')
    require(all(old[key] == new[key] for key in ('forge', 'ffd_curse_file', 'ffd_version', 'fixture_config_sha256')),
            'Use the same Forge, FFD runtime and fixture for both comparisons')
    old_hashes, new_hashes = old['artifact_sha256'], new['artifact_sha256']
    require(old['port_commit'] != new['port_commit'] and old_hashes[PORT] != new_hashes[PORT]
            and set(old_hashes) == set(new_hashes)
            and all(old_hashes[key] == new_hashes[key] for key in old_hashes if key != PORT),
            'Expected distinct port releases and identical FFD/probe bytes')
    for run in (old, new):
        require(run['runtime']['policy'] == 'discard_after_receipt' and not Path(run['runtime']['path']).exists(),
                'Unexpected retained Forge runtime')
    before, _ = read_trips(old)
    after, candidate_error = read_trips(new)
    trips = {'old': before, 'new': after}
    for name in RB:
        require(before[name]['path'] == after[name]['path'], f'Planner changed unexpectedly: {name}')
    drift = native_drift(before[NATIVE], after[NATIVE])
    rows = [row for key, view in trips.items() for row in trip_rows(key, view)]
    scratch = args.scratch.resolve(strict=True)
    require(not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch), 'Use an external scratch directory')
    data, reference_log = run_reference(args.bundle, args.java, HERE / 'FlightNavigationReference.java',
                                        '\n'.join(line for _, line, _ in rows) + '\n', scratch)
    expect = {k: (int(index), clip) for k, index, clip in (row.split('\t') for row in data)}
    require(len(data) == len(rows) and len(expect) == len(rows), 'Unexpected reference rows')
    choices = {k: {'observed': actual, 'donor': expect[k][0], 'donor_clip': expect[k][1]} for k, _, actual in rows}
    require(choices['old_rb_wall_0']['observed'] == 8 and choices['old_rb_wall_0']['donor'] == 1,
            'The historical shortcut did not reproduce')
    require(choices['old_rb_open_0']['observed'] == 7 and choices['old_rb_open_0']['donor'] == 1,
            'The open-lane early shortcut did not reproduce')
    candidate = {k: row for k, row in choices.items() if k.startswith('new_')}
    require(sum(k.startswith('new_rb_wall_') for k in choices) >= 12
            and sum(k.startswith('new_rb_open_') for k in choices) >= 12, 'Missing candidate waypoint choices')
    mismatches = [key for key, row in candidate.items() if row['observed'] != row['donor']]
    passed = new['passed'] and not mismatches
    report = {'passed': passed, 'forge': new['forge'], 'ffd_version': new['ffd_version'],
              'candidate_forge_passed': new['passed'], 'candidate_error': candidate_error,
              'probe_sha256': new_hashes[PROBE], 'native_max_coordinate_drift': drift,
              'reference': {'scope': 'Pinned vanilla followThePath with real block clip on the Forge maze; no modern world or path search',
                            'bundle_sha256': BUNDLE, 'inner_sha256': INNER, 'log_sha256': reference_log},
              'forge_runs': {key: {'commit': record['port_commit'], 'release_sha256': record['artifact_sha256'][PORT],
                                   'receipt_sha256': sha(path)}
                             for key, record, path in [('old', old, args.before), ('new', new, args.after)]},
              'trips': {key: trip_summary(view) for key, view in trips.items()},
              'matched_candidate_choices': len(candidate) - len(mismatches),
              'candidate_cursor_mismatches': mismatches, 'waypoint_choices': choices}
    with args.report.open('x', encoding='utf-8', newline='\n') as handle:
        json.dump(report, handle, indent=2)
        handle.write('\n')
    print(f"{'PASS' if passed else 'FAIL'}: {report['matched_candidate_choices']}/{len(candidate)} candidate cursor "
          f"decisions matched the pinned 26.3 follower; Forge detour {'passed' if new['passed'] else 'failed'}; {args.report}")
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
