"""Compare observable block-pollination commands and cursor, not exact trajectories."""

import argparse
import json
import math
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


NAMES = ('open', 'pillar')
TICKS, APPROACH = 32, 12
ANCHOR = (4.5, 2.5, 0.5)


def read_reference(lines):
    require(lines and lines[0] == 'mode\t26.3\tGameTestServer\tfalse\tfalse', 'Expected a private 26.3 GameTest')
    results = {name: [] for name in NAMES}
    for line in lines[1:]:
        name, tick, entity, index, length, same, hit, x, y, z, tx, ty, tz, speed = line.split('\t')
        require(same in {'true', 'false'} and hit in {'true', 'false'}, 'Invalid GameTest sample flags')
        results[name].append(dict(tick=int(tick), entityTick=int(entity), index=int(index), length=int(length),
                                  samePath=same == 'true', hit=hit == 'true',
                                  position=[float(x), float(y), float(z)], target=[float(tx), float(ty), float(tz)],
                                  speed=float(speed)))
    return results


def summarize(results):
    require(set(results) == set(NAMES), 'Missing open or pillar trial')
    summaries = {}
    for name, frames in results.items():
        require([f['tick'] for f in frames] == list(range(1, TICKS + 1))
                and [f['entityTick'] for f in frames] == list(range(frames[0]['entityTick'], frames[0]['entityTick'] + TICKS)),
                f'{name}: missing consecutive living ticks')
        early = frames[:APPROACH]
        require(all(math.dist(f['position'], ANCHOR) > 1 for f in early), f'{name}: the early samples did not isolate the approach')
        first = frames[0]
        summaries[name] = dict(first_entity_tick=first['entityTick'], first_path_length=first['length'],
                               first_index=first['index'], first_target=first['target'], first_speed=first['speed'],
                               anchor_commands=sum(math.dist(f['target'], ANCHOR) < 1e-5 and f['speed'] == 0.5 for f in early),
                               initial_path_held=first['length'] > 0 and all(f['samePath'] and f['index'] == 0 for f in early),
                               first_within_one=next((f['tick'] for f in frames if math.dist(f['position'], ANCHOR) <= 1), None),
                               first_hit=next((f['tick'] for f in frames if f['hit']), None),
                               first_past_pillar=next((f['tick'] for f in frames if f['position'][0] > 3.0), None),
                               last_position=frames[-1]['position'])
    return summaries


def signals(summary):
    return {name: dict(direct=visit['anchor_commands'] == APPROACH, parked=visit['initial_path_held'])
            for name, visit in summary.items()}


def read_forge(path, modern):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    write, reopen = (receipt['phases'][p] for p in ('write', 'reopen'))
    data = write['result']
    require(receipt['passed'] and receipt['pollination_approach'] and data['pollinationApproach']
            and all(p['child_exit_confirmed'] and p['jvm_exit'] == 0 and p['result']['integratedServerStopped'] for p in (write, reopen))
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a completed and disposable Forge run')
    trials = summarize(data['pollinationApproachResults'])
    criteria = signals(trials)
    return dict(port_commit=receipt['port_commit'], ffd=receipt['ffd_version'], forge=receipt['forge'],
                jar_sha256=receipt['artifact_sha256']['resourcefulbees-port.jar'],
                probe_sha256=receipt['artifact_sha256']['rb-natural-offspring-persistence-probe.jar'],
                receipt_sha256=sha(path), trials=trials,
                differences={name: [key for key, expected in modern[name].items() if expected != criteria[name][key]]
                             for name in NAMES})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--forge', type=Path, required=True, action='append')
    parser.add_argument('--verify-commit')
    args = parser.parse_args()
    lines, provenance = run_navigation_reference('PollinationApproachReference.java', args.donor_root, args.annotations,
                                                 args.java, args.bundle, args.scratch)
    trials = summarize(read_reference(lines))
    modern = signals(trials)
    report = dict(schema=1, scope='Automatic block-flower approach; living 26.3 Bee with unchanged pinned goal and navigator '
                  'plus fixture adapters, not a full NeoForge mod run or a complete nectar visit.',
                  active_ticks=TICKS, approach_ticks=APPROACH, reference_26_3=provenance, reference_trials=trials,
                  reference_signals=modern, forge=[read_forge(path, modern) for path in args.forge])
    require(all(result == dict(direct=True, parked=True) for result in modern.values()),
            f'26.3 did not use its move controller with a parked route: {modern}')
    if args.verify_commit:
        candidates = [row for row in report['forge'] if row['port_commit'] == args.verify_commit]
        require(len(candidates) == 2 and {row['ffd'] for row in candidates} == {'1.7.0', '1.7.1'}
                and len({(row['jar_sha256'], row['probe_sha256']) for row in candidates}) == 1,
                'Expected the same candidate and probe with both FFD releases')
        require(any(row not in candidates and all('direct' in row['differences'][name] and 'parked' in row['differences'][name]
                                                for name in NAMES) for row in report['forge']), 'Missing failing old control')
        report['verification'] = dict(commit=args.verify_commit, passed=not any(
            any(row['differences'].values()) for row in candidates))
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, ensure_ascii=False)
        out.write('\n')
    for row in report['forge']:
        print(f"{row['port_commit'][:7]} FFD {row['ffd']}: {row['differences']}")
    print(f'Recorded pollination approach: {args.report}')
    return int(not report.get('verification', {}).get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
