"""Measure live 26.3 bee travel with the donor navigator and compare completed Forge receipts."""

import argparse
import json
import math
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha

TICKS = 160
POSITION_TOLERANCE = 5.0e-5  # Allow small float/trig differences between engine versions.
VELOCITY_TOLERANCE = 2.5e-5
INPUT_TOLERANCE = 1.0e-7
GOALS = {'rb_wall': (7, 1, 0), 'rb_open': (7, 1, 0), 'rb_gap': (7, 1, 3), 'ffd_wall': (7, 1, 0)}
MODERN = tuple(name for name in GOALS if name != 'ffd_wall')


def boolean(field):
    require(field in ('true', 'false'), f'Invalid reference boolean: {field}')
    return field == 'true'


def vec(fields):
    result = [float(n) for n in fields]
    require(len(result) == 3 and all(map(math.isfinite, result)), f'Invalid trace vector: {fields}')
    return result


def read_reference(lines):
    require(lines and lines[0] == 'mode\t26.3\tGameTestServer\tfalse\tfalse', 'Expected a private GameTest observation')
    trials = {}
    for line in lines[1:]:
        kind, name, *fields = line.split('\t')
        require(name in MODERN, f'Unknown reference arena: {name}')
        if kind == 'path':
            width, height, route = fields
            require(name not in trials and (float(width), float(height)) == (0.7, 0.6), f'Bad reference path: {line}')
            nodes = []
            for node in route.split(';'):
                x, y, z, cell = node.split(',')
                nodes.append((int(x), int(y), int(z), cell))
            trials[name] = {'nodes': nodes, 'trace': []}
        elif kind == 'tick':
            require(len(fields) == 27, f'Malformed tick: {line}')
            tick, index = map(int, fields[:2])
            trace = trials[name]['trace']
            require(tick == len(trace) and boolean(fields[22]) == (index >= 0), f'Invalid live path at {name} tick {tick}')
            trace.append({'tick': tick, 'index': index, 'pos': vec(fields[2:5]), 'yaw': float(fields[5]),
                          'pitch': float(fields[6]), 'ground': boolean(fields[7]), 'wall': boolean(fields[8]),
                          'vertical': boolean(fields[9]), 'target': vec(fields[10:13]), 'requested': vec(fields[13:16]),
                          'moved': vec(fields[16:19]), 'velocity': vec(fields[19:22]), 'speed': float(fields[23]),
                          'input': vec(fields[24:27])})
        else:
            raise ValueError(f'Unknown reference row: {kind}')
    require(set(trials) == set(MODERN), 'Missing 26.3 test arenas')
    for n, trial in trials.items():
        check_trial(n, trial)
    return trials


def read_forge(path):
    data = json.loads(path.read_bytes())
    phase = data['phases']['write']
    result = phase['result']
    require(data['flight_navigation'] and phase['jvm_exit'] == 0 and phase['child_exit_confirmed']
            and result['flightNavigation'] and result['integratedServerStopped']
            and result['ffdVersion'] == data['ffd_version'], 'Expected a completed Forge navigation writer')
    if data['passed']:
        reopen = data['phases']['reopen']
        require(result['passed'] and reopen['jvm_exit'] == 0 and reopen['child_exit_confirmed']
                and reopen['result']['passed'], 'Expected a completed Forge writer and reopener')
    rows = result['flightNavigationResults']
    require(set(rows) == set(GOALS), 'Expected all four Forge travel arenas')
    trials = {}
    for name, row in rows.items():
        species = 'farmers_future_delight:bee' if name == 'ffd_wall' else 'resourcefulbees:diamond_bee'
        require(row['species'] == species and (row['width'], row['height']) == (0.7, 0.6)
                and tuple(row['goal']) == GOALS[name] and row['hasWall'] == (name != 'rb_open')
                and row['finishedTick'] == TICKS, f'Wrong Forge fixture for {name}')
        nodes = [tuple(n[k] for k in ('x', 'y', 'z', 'type')) for n in row['path']]
        trace = []
        for sample in row['trace']:
            c = sample['cursor']
            trace.append({'tick': c['tick'], 'index': c['index'], 'pos': [c[k] for k in ('x', 'y', 'z')],
                          'yaw': sample['yaw'], 'pitch': sample['pitch'], 'ground': sample['onGround'],
                          'wall': sample['horizontal'], 'vertical': sample['vertical'], 'target': sample['target'],
                          'velocity': sample['velocity'], 'speed': sample['speed'], 'post_tick_input': sample['input']})
            require(sample['active'] == (0 <= c['index'] < len(nodes)), f'Inconsistent Forge path: {name}, tick {c["tick"]}')
        trial = trials[name] = {'nodes': nodes, 'trace': trace}
        check_trial(name, trial)
        stats = summarize(name, trial)
        require((stats['arrived'], stats['wall_hits'], stats['crossing_z'])
                == (row['reachedAt'], row['horizontalHits'], row['crossZ']), f'Forge trace counters disagree for {name}')
    return {'forge': data['forge'], 'ffd': data['ffd_version'], 'ffd_curse_file': data['ffd_curse_file'],
            'port_commit': data['port_commit'], 'artifact_sha256': data['artifact_sha256'],
            'receipt_sha256': sha(path), 'receipt_passed': data['passed']}, trials


def check_trial(name, trial):
    nodes, trace = trial['nodes'], trial['trace']
    require(len(nodes) > 5 and nodes[0][:3] == (0, 1, 0) and nodes[-1][:3] == GOALS[name], f'Wrong path endpoints: {name}')
    require(name == 'rb_open' or any(n[0] == 3 and n[1] == 1 and n[2] >= 3 for n in nodes), f'Path skips wall: {name}')
    require([r['tick'] for r in trace] == list(range(TICKS + 1))
            and all(-1 <= r['index'] <= len(nodes) for r in trace), f'Incomplete entity tick coverage: {name}')
    start = trace[0]
    require(start['index'] == 0 and start['pos'] == [0.5, 1., 0.5] and start['yaw'] == start['pitch'] == 0
            and not start['ground'] and start['velocity'] == [0., 0., 0.], f'Wrong initial travel state: {name}')


def next_tick(ticks, predicate):
    return next((t['tick'] for t in ticks if predicate(t)), -1)


def summarize(name, trial):
    nodes, ticks = trial['nodes'], trial['trace']
    x, _, z = GOALS[name]
    crossing = next_tick(ticks, lambda t: t['pos'][0] >= 3.5)
    arrival = next_tick(ticks, lambda t: abs(t['pos'][0] - x - .5) < .45 and abs(t['pos'][2] - z - .5) < .45)
    return {'nodes': nodes, 'arrived': arrival,
            'crossed_x': crossing, 'crossing_z': ticks[crossing]['pos'][2] if crossing >= 0 else None,
            'wall_hits': sum(t['wall'] for t in ticks[1:]), 'first_wall_hit': next_tick(ticks[1:], lambda t: t['wall']),
            'finished_path': next_tick(ticks, lambda t: t['index'] == len(nodes)),
            'cleared_path': next_tick(ticks, lambda t: t['index'] < 0),
            'cursor_changes': [[a['tick'], a['index']] for i, a in enumerate(ticks) if i == 0 or a['index'] != ticks[i-1]['index']]}


def witness(name, trial):
    result = summarize(name, trial)
    sample_at = {0, 1, 2, 22, TICKS, result['first_wall_hit'], result['crossed_x'], result['arrived'], result['finished_path']}
    result['samples'] = [s for s in trial['trace'] if s['tick'] in sample_at]
    return result


def compare(forge, modern):
    result = {}
    for name in MODERN:
        left, right = forge[name], modern[name]
        pairs = list(zip(left['trace'], right['trace']))
        delta = [math.dist(a['pos'], b['pos']) for a, b in pairs]
        result[name] = {'same_path_nodes': left['nodes'] == right['nodes'], 'first_position_error_over_1e_5':
                        next((i for i, d in enumerate(delta) if d > 1e-5), None),
                        'max_position_error': max(delta), 'position_error_through_2': max(delta[:3]),
                        'first_cursor_mismatch': next((a['tick'] for a, b in pairs if a['index'] != b['index']), None),
                        'cursor_mismatches': sum(a['index'] != b['index'] for a, b in pairs),
                        'ground_mismatches': sum(a['ground'] != b['ground'] for a, b in pairs),
                        'horizontal_collision_mismatches': sum(a['wall'] != b['wall'] for a, b in pairs),
                        'vertical_collision_mismatches': sum(a['vertical'] != b['vertical'] for a, b in pairs),
                        'target_mismatches': sum(a['target'] != b['target'] for a, b in pairs),
                        'max_velocity_error': max(math.dist(a['velocity'], b['velocity']) for a, b in pairs),
                        'max_input_field_error': max(math.dist(a['post_tick_input'], b['input']) for a, b in pairs)}
    return result


def verification(report, commit):
    candidates = [r for r in report['forge_runs'] if r['port_commit'] == commit]
    require(candidates, 'No Forge receipts for --verify-commit')
    outcomes = ('arrived', 'crossed_x', 'wall_hits', 'first_wall_hit', 'finished_path', 'cleared_path')
    mismatches = ('cursor_mismatches', 'ground_mismatches', 'horizontal_collision_mismatches',
                  'vertical_collision_mismatches', 'target_mismatches')
    failures = []
    for row in candidates:
        if not row['receipt_passed']:
            failures.append(f"FFD {row['ffd']}: failed writer/reopener receipt")
        for name, diff in row['against_reference'].items():
            modern, forge = report['reference_runs'][name], row['runs'][name]
            if not (diff['same_path_nodes'] and all(diff[k] == 0 for k in mismatches)
                    and all(modern[k] == forge[k] for k in outcomes)
                    and diff['max_position_error'] <= POSITION_TOLERANCE
                    and diff['max_velocity_error'] <= VELOCITY_TOLERANCE
                    and diff['max_input_field_error'] <= INPUT_TOLERANCE):
                failures.append(f"FFD {row['ffd']}: {name} differs from 26.3")
    return {'commit': commit, 'candidates': [r['ffd'] for r in candidates], 'passed': not failures,
            'position_tolerance': POSITION_TOLERANCE, 'velocity_tolerance': VELOCITY_TOLERANCE,
            'input_tolerance': INPUT_TOLERANCE, 'failures': failures}


def write_json(path, report):
    with path.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--forge', action='append', type=Path, default=[], help='completed Forge receipt (repeat for A/B)')
    parser.add_argument('--verify-commit', help='require travel parity for every supplied Forge receipt of this full commit')
    parser.add_argument('--reference-trace', type=Path, help='optional full private GameTest entity trace as TSV')
    args = parser.parse_args()
    forge_runs = [read_forge(p) for p in args.forge]
    raw, reference = run_navigation_reference('FlightTravelReference.java', args.donor_root, args.annotations,
                                              args.java, args.bundle, args.scratch)
    modern = read_reference(raw)
    reference_runs = {n: witness(n, t) for n, t in modern.items()}
    require(reference_runs['rb_wall']['arrived'] == -1 and reference_runs['rb_wall']['wall_hits'] > 0
            and reference_runs['rb_open']['arrived'] > 0 and reference_runs['rb_open']['wall_hits'] == 0
            and reference_runs['rb_gap']['arrived'] > 0 and reference_runs['rb_gap']['crossing_z'] >= 3.35,
            'The live reference arenas no longer distinguish the open, blocked and passable paths')
    report = {'schema': 1, 'scope': 'Live dry stone arenas, vanilla 26.3 Bee plus unchanged donor navigator, not full NeoForge or goal selection',
              'ticks': TICKS, 'reference_26_3': reference, 'reference_runs': reference_runs,
              'forge_runs': [{**metadata, 'runs': {n: witness(n, t) for n, t in trials.items()},
                              'against_reference': compare(trials, modern)} for metadata, trials in forge_runs]}
    if args.reference_trace:
        with args.reference_trace.open('x', encoding='utf-8', newline='\n') as out:
            out.writelines(line + '\n' for line in raw)
    if args.verify_commit:
        report['verification'] = verification(report, args.verify_commit)
    write_json(args.report, report)
    for label, rows in [('26.3', report['reference_runs']),
                        *((r['port_commit'][:7] + ' FFD ' + r['ffd'], r['runs']) for r in report['forge_runs'])]:
        print(label + ': ' + '; '.join(f'{name}: arrival {r["arrived"]}, wall hits {r["wall_hits"]}' for name, r in rows.items()))
    print(f'Recorded live travel evidence: {args.report}')
    if args.verify_commit:
        for failure in report['verification']['failures']:
            print(failure)
        return 0 if report['verification']['passed'] else 1
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
