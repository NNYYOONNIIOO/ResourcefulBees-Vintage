"""Compare scheduled block-order changes to the pinned 26.3 running goal."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


MODES = ('default', 'manual')
SUFFIXES = ('early', 'ready')
PREFIX = 'block-retarget '
FIELDS = ('active', 'nectar', 'cooldown', 'newOrder')


def traces(rows, modes):
    result = {row['trial']: row['frames'] for row in rows}
    require(len(result) == len(rows) and set(result) == {f'{mode}-{case}' for mode in modes for case in SUFFIXES},
            'Missing or duplicate block-order trials')
    for name, frames in result.items():
        require([frame['offset'] for frame in frames] == [-1, 0, 1, 2, 3], f'{name}: incomplete frames')
        require(frames[0]['active'] and not frames[0]['nectar'] and frames[0]['cooldown'] == 0
                and not frames[0]['newOrder'] and all(frame['newOrder'] for frame in frames[1:]),
                f'{name}: did not observe an actual in-flight order change')
        require(not name.endswith('-early') or frames[0]['pathRetained'], f'{name}: missing first flight route')
    return result


def verify_reference(reference):
    for name, frames in reference.items():
        immediate = frames[1]
        require(not immediate['active'] and not immediate['nectar'] and immediate['cooldown'] == 0,
                f'{name}: immediate order must interrupt without normal stop side effects')
        require(not frames[-1]['active'] and frames[-1]['cooldown'] > 0
                and frames[-1]['nectar'] == name.endswith('-ready'), f'{name}: no deferred normal stop')
        require(not name.endswith('-early') or immediate['pathRetained'] and not frames[-1]['pathRetained'],
                f'{name}: expected path retention only until formal stop')


def read_forge(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and receipt['retarget_only'] and receipt['child_exit_confirmed']
            and receipt['jvm_exit'] == 0 and receipt['runtime']['policy'] == 'discard_after_receipt',
            'Expected a completed and disposable block-order Forge run')
    mode = receipt['phase']
    require(mode in MODES, 'Unknown Forge mode')
    observed = traces([json.loads(row[len(PREFIX):]) for row in receipt['checks'] if row.startswith(PREFIX)], (mode,))
    differences = []
    for name, frames in observed.items():
        for actual, expected in zip(frames, reference[name]):
            offset = actual['offset']
            fields = FIELDS
            if name.endswith('-early') and offset in (0, 3):
                fields += ('pathRetained',)
            differences.extend(f'{name}@{offset}:{field}' for field in fields if actual[field] != expected[field])
    return dict(mode=mode, artifacts=receipt['artifacts'], receipt_sha256=sha(path), cases=observed, differences=differences)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--baseline', type=Path, action='append', default=[])
    parser.add_argument('--candidate', type=Path, action='append', default=[])
    args = parser.parse_args()
    if args.reuse_reference:
        previous = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        require(previous['schema'] == 1 and previous['reference_26_3']['version'] == '2.0.1-alpha.1',
                'Expected this comparator\'s pinned reference record')
        provenance = previous['reference_26_3']
        reference = traces([dict(trial=name, frames=frames) for name, frames in previous['reference'].items()], MODES)
        previous_hash = sha(args.reuse_reference)
    else:
        require(all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)),
                'Supply the pinned inputs and scratch to run the reference')
        lines, provenance = run_navigation_reference('BlockRetargetReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        require(len(lines) == 1, 'Expected one block-order GameTest result')
        reference = traces(json.loads(lines[0]), MODES)
        previous_hash = None
    verify_reference(reference)
    old = [read_forge(path, reference) for path in args.baseline]
    candidates = [read_forge(path, reference) for path in args.candidate]
    if candidates:
        require(old and any(any(d.endswith('@0:cooldown') for d in row['differences']) for row in old),
                'Expected the early-cooldown baseline difference')
        require({row['mode'] for row in candidates} == set(MODES)
                and len({(row['artifacts']['port'], row['artifacts']['probe']) for row in candidates}) == 1
                and len(candidates) == len({(row['artifacts']['ffd'], row['mode']) for row in candidates}),
                'Expected both candidate modes, one port/probe pair and no duplicate runs')
    report = dict(schema=1, scope='Block assignment through the stock Forge item versus the same order operations with the '
                  'unchanged 26.3 pollination goal and scheduler. Other goals and complete routes are outside this fixture.',
                  reference_26_3=provenance, reused_reference_sha256=previous_hash, reference=reference,
                  baseline=old, candidate=candidates,
                  verified=None if not candidates else not any(row['differences'] for row in candidates))
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2)
        out.write('\n')
    for role, rows in (('baseline', old), ('candidate', candidates)):
        for row in rows:
            print(f"{role} {row['mode']}: {row['differences']}")
    print(f'Recorded block retarget: {args.report}')
    return int(report['verified'] is False)


if __name__ == '__main__':
    raise SystemExit(main())
