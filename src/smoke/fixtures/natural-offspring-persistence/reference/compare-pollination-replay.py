"""Compare in-world travel and hover from matched cached block-flower starts."""

import argparse
from hashlib import sha256
import json
import math
import runpy
from pathlib import Path

from flight_navigation_inputs import HERE, REPO, PINNED_SOURCES, POLLINATION_SOURCES, WANDER_ACCESS, run_navigation_reference
from flight_reference_runtime import require, sha

PREFIX = 'POLLINATION_REPLAY '
CASES = {'late': (12.7606822409546, 1.96146298227379, 5.31017050288966),
         'near': (4.25, 1.95, 0.5), 'anchor': (0.5, 1.5, 0.5)}
MODES = {'default', 'manual'}
FFD = runpy.run_path(str(HERE.parent.parent / 'honey-boating/stage-release.py'))
HOME = (0.5, 1.5, 0.5)
LIMIT = 1220
FIELDS = ('tick', 'running', 'flower', 'nectar', 'elapsed', 'dwell', 'cooldown', 'start_rolls', 'active_rolls',
          'position', 'velocity', 'yaw', 'pitch', 'head_yaw', 'ground', 'horizontal_hit', 'vertical_hit', 'gravity_off',
          'hover', 'wanted', 'speed')
INDEX = {k: i for i, k in enumerate(FIELDS)}
TOLERANCE = {'position': 1e-6, 'velocity': 1e-7, 'hover': 1e-6, 'wanted': 1e-6, 'speed': 1e-7}
ANGLES = {'yaw', 'pitch', 'head_yaw'}


def get(row, key):
    return row[INDEX[key]]


def validate(cases):
    require(cases.keys() == CASES.keys(), 'Missing matched cached-flower trials')
    for name, trace in cases.items():
        frames = trace['frames']
        require(trace['entityId'] % 2 == 0 and 1 < len(frames) <= LIMIT + 1
                and all(len(frame) == len(FIELDS) and frame[0] == index for index, frame in enumerate(frames)),
                f'{name}: wrong entity phase, malformed samples or missing real ticks')
        before, start, end = frames[0], frames[1], frames[-1]
        require(math.dist(get(before, 'position'), CASES[name]) < 1e-9 and get(before, 'velocity') == [0, 0, 0]
                and not get(before, 'running') and get(before, 'flower') and get(before, 'yaw') == get(before, 'pitch') == 0
                and get(before, 'head_yaw') == 0 and get(before, 'wanted') is None
                and get(start, 'running') and get(start, 'elapsed') == get(start, 'start_rolls') == 1,
                f'{name}: missing matched initial data or real first-world-tick start')
        require(get(end, 'tick') == LIMIT or not get(end, 'running'), f'{name}: replay ended before stop/limit')
    return cases


def digest(frames):
    return sha256(json.dumps(frames, separators=(',', ':'), allow_nan=False).encode()).hexdigest()


def summarize(trace):
    frames = trace['frames']
    end = frames[-1]
    first_near = next((f[0] for f in frames if math.dist(get(f, 'position'), HOME) <= 1), None)
    first_dwell = next((f[0] for f in frames if get(f, 'dwell') > 0), None)
    offset = next((f for f in frames if (p := get(f, 'hover')) is not None and p[1] == 1), None)
    first_ground = next((f[0] for f in frames if get(f, 'ground')), None)
    frame_ticks = sorted({0, 1, 2, 3, 10, 60, 200, 400, end[0], *[v for v in (first_near, first_dwell, first_ground) if v is not None],
                          *([offset[0]] if offset else [])})
    return dict(entity_id=trace['entityId'], frame_count=len(frames), frame_sha256=digest(frames),
                first_within_one=first_near, first_dwell=first_dwell, first_ground=first_ground,
                first_hover_offset=None if offset is None else offset[0], max_dwell=max(get(f, 'dwell') for f in frames),
                outcome='nectar' if get(end, 'nectar') else 'still_running' if get(end, 'running') else 'stopped_without_nectar',
                samples=[frames[i] for i in frame_ticks if i <= end[0]])


def same(key, a, b):
    if key in ANGLES:
        return abs((a - b + 180) % 360 - 180) <= 1e-4
    if key in TOLERANCE:
        if a is None or b is None:
            return a is b
        return (math.dist(a, b) if isinstance(a, list) else abs(a - b)) <= TOLERANCE[key]
    return a == b


def differences(donor, forge):
    expected, actual = donor['frames'], forge['frames']
    first, counts = {}, {}
    for a, b in zip(expected, actual):
        for key, left, right in zip(FIELDS, a, b):
            # Forge resets its private accumulator at stop; only active dwell is observable.
            if key == 'dwell' and not get(a, 'running') and not get(b, 'running'):
                continue
            if not same(key, left, right):
                if key not in first:
                    first[key] = dict(tick=a[0], reference=left, forge=right)
                counts[key] = counts.get(key, 0) + 1
    ends = [expected[-1][0], actual[-1][0]]
    return dict(last_ticks=ends, first=first, mismatched_common_frames_by_field=counts)


def validate_reference(pins):
    adapters = ('BeeConfig.java', 'GeneralConfig.java', 'BeeEntityAccessor.java',
                'BeeInvoker.java', 'ResourcefulBee.java')
    inputs = (HERE / 'PollinationReplayReference.java', HERE / 'PollinationReferenceAccess.java',
              HERE / 'FlightNavigationReference.java', HERE / 'LevelUtils.java', HERE / 'FlightTravelReference.java',
              *(HERE / 'pollination' / name for name in adapters),
              REPO / 'src/manualModeSmoke/shared/com/teamresourceful/resourcefulbees/smoke/pollination/PollinationReplayTrace.java')
    require(pins['probe_sha256'] == {source.name: sha(source) for source in inputs},
            'Replay reference probe or adapter has changed')
    compiled = {Path(name).name: digest for name, digest in (PINNED_SOURCES | POLLINATION_SOURCES).items()
                if '/pathfinding/' in name or '/entities/goals/' in name}
    require(pins['compiled_donor_sha256'] == compiled and pins['access_config_sha256'] == WANDER_ACCESS,
            'Replay reference does not use the pinned Resourceful Bees inputs')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--reference', type=Path, help='reuse a reference-only report from this program')
    parser.add_argument('--forge', type=Path, action='append', default=[])
    parser.add_argument('--expected-port-sha256')
    args = parser.parse_args()
    inputs = (args.donor_root, args.annotations, args.java, args.bundle, args.scratch)
    require(bool(args.reference) != any(inputs), 'Supply a reference-only receipt or all five runner inputs')
    if args.reference:
        previous = json.loads(args.reference.read_text(encoding='utf-8'))
        ref, pins = previous['cases'], previous['reference_26_3']
        validate_reference(pins)
    else:
        require(all(inputs), 'Missing reference runner inputs')
        lines, pins = run_navigation_reference('PollinationReplayReference.java', *inputs)
        require(len(lines) == 1, 'Expected the two-mode 26.3 replay')
        ref = json.loads(lines[0])
    require(ref.keys() == MODES, 'Both reference modes are required')
    for cases in ref.values():
        validate(cases)
    if not args.forge:
        report = dict(reference_26_3=pins, cases=ref)
    else:
        require(bool(args.expected_port_sha256), 'Pin the Forge release JAR')
        report = dict(schema=2, columns=FIELDS, numerical_tolerances=TOLERANCE, angle_tolerance_degrees=1e-4,
                      scope='Periodic post-world-tick samples from the same cached coal address and controlled goal RNG. '
                      'The late case uses position only from the observed failed redirection, with zero starting motion and pose. '
                      'Other goals and initial redirection/cooldown travel are not replayed. '
                      'Unissued movement commands are null; private dwell is compared only while active.', reference_26_3=pins,
                      reference={mode: {name: summarize(t) for name, t in cases.items()} for mode, cases in ref.items()}, forge=[])
        for path in args.forge:
            row = json.loads(path.read_text(encoding='utf-8'))
            mode = row['phase']
            require(row['passed'] and row['pollination_replay'] and mode in MODES and row['jvm_exit'] == 0
                    and row['ffd_curse_file'] == FFD['FFD_FILE_ID'] and row['ffd_version'] == FFD['FFD_VERSION']
                    and row['artifacts']['ffd'] == FFD['FFD_SHA256']
                    and row['child_exit_confirmed'] and row['no_eula_or_server_properties']
                    and row['runtime']['policy'] == 'discard_after_receipt' and row['artifacts']['port'] == args.expected_port_sha256,
                    f'{path}: expected the completed replay on the pinned release')
            lines = [line.removeprefix(PREFIX) for line in row['checks'] if line.startswith(PREFIX)]
            require(len(lines) == 1, f'{path}: missing replay samples')
            cases = validate(json.loads(lines[0]))
            report['forge'].append(dict(ffd=row['ffd_version'], ffd_file=row['ffd_curse_file'], mode=mode,
                                        artifacts=row['artifacts'], receipt_sha256=sha(path),
                                        cases={name: summarize(t) for name, t in cases.items()},
                                        differences={name: differences(ref[mode][name], t) for name, t in cases.items()}))
        require(len({r['artifacts']['probe'] for r in report['forge']}) == 1
                and len(report['forge']) == 2 and {r['mode'] for r in report['forge']} == MODES,
                'Use the same probe and release in both modes on FFD 1.7.1')
        report['passed'] = all(not c['first'] and c['last_ticks'][0] == c['last_ticks'][1]
                               for r in report['forge'] for c in r['differences'].values())
        if args.reference:
            report['reference_receipt_sha256'] = sha(args.reference)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, separators=(',', ':') if not args.forge else None, indent=2 if args.forge else None, allow_nan=False)
        out.write('\n')
    print(f'Wrote {args.report}')
    return int(not report.get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
