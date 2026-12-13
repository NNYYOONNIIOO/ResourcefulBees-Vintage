"""Compare the installed Forge entity-flower goal with the pinned 26.3 goal."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha
from manual_mode_regressions import matched_block_and_hive_regressions


PREFIX = 'entity-flower '
MODES = ('default', 'manual')
FFD = {9963505: '1.7.0', 9983436: '1.7.1'}
STEPS = ('search', 'before-order', 'order', 'off-cadence', 'on-cadence', 'update-600', 'update-601', 'after-stop',
         'dead-before-check', 'dead-after-check')
FIELDS = ('elapsed', 'dwell', 'active', 'nectar', 'cooldown', 'saved', 'target', 'movement')
OLD_PORT = '7316a95f0f2133efed1bab7ba30684d974db9be72d452f1f518132be377b18ab'


def validate(witness):
    mode, frames = witness['mode'], witness['frames']
    require(mode in MODES and set(frames) == set(STEPS), 'Expected a complete entity-flower trace')
    for label, row in frames.items():
        require(all(type(row[key]) is int and row[key] >= 0 for key in ('elapsed', 'dwell', 'cooldown'))
                and all(type(row[key]) is bool for key in ('active', 'nectar', 'movement'))
                and row['saved'] in ('first', 'second', 'moved', 'none')
                and row['target'] in ('first', 'second', 'none'), f'{mode}/{label}: malformed state')
    require(frames['search']['active'] and frames['search']['target'] == 'first'
            and frames['order']['target'] == 'second' and frames['dead-before-check']['target'] == 'first'
            and [frames[f'update-{n}']['elapsed'] for n in (600, 601)] == [600, 601],
            f'{mode}: did not exercise lookup, assignment, or the timeout boundary')
    return frames


def reference_rows(rows):
    result = {row['mode']: validate(row) for row in rows}
    require(len(rows) == 2 and set(result) == set(MODES), 'Expected both pinned goal modes')
    for mode, frames in result.items():
        default = mode == 'default'
        choices = (
            (0, 'first', 'first'), (6, 'first', 'first'), (6, 'second', 'second'),
            (7, 'second', 'second'), (8, 'moved', 'second'), (600, 'moved', 'second'),
            (601, 'none' if default else 'moved', 'none' if default else 'second'),
            (601, 'none' if default else 'moved', 'none' if default else 'second'),
            (0, 'first', 'first'), (0, 'none', 'first'),
        )
        for label, (elapsed, saved, target) in zip(STEPS, choices):
            ended = default and label == 'after-stop'
            expected = dict(elapsed=elapsed, saved=saved, target=target, dwell=0, active=not ended,
                            nectar=False, cooldown=200 if ended else 0, movement=False)
            require(frames[label] == expected, f'{mode}/{label}: unexpected 26.3 witness {frames[label]}')
    return result


def forge_row(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and receipt['entity_flower'] and receipt['child_exit_confirmed']
            and receipt['jvm_exit'] == 0 and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a clean Forge entity-flower receipt')
    rows = [json.loads(row[len(PREFIX):]) for row in receipt['checks'] if row.startswith(PREFIX)]
    mode, file, version = receipt['phase'], receipt['ffd_curse_file'], receipt['ffd_version']
    require(len(rows) == 1 and rows[0]['mode'] == mode and FFD.get(file) == version, 'Wrong phase or FFD release')
    actual = validate(rows[0])
    differences = [f'{name}:{field}' for name in STEPS for field in FIELDS
                   if actual[name][field] != reference[mode][name][field]]
    return dict(mode=mode, ffd=version, ffd_curse_file=file, artifacts=receipt['artifacts'],
                receipt_sha256=sha(path), frames=actual, differences=differences)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--baseline', action='append', type=Path, default=[])
    parser.add_argument('--candidate', action='append', type=Path, default=[])
    parser.add_argument('--regression', action='append', type=Path, default=[])
    args = parser.parse_args()
    prior = None
    if args.reuse_reference:
        prior = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        require(prior['schema'] == 1 and prior['reference_26_3']['version'] == '2.0.1-alpha.1',
                'Expected this comparator\'s pinned 26.3 result')
        provenance = prior['reference_26_3']
        witnesses = [dict(mode=mode, frames=frames) for mode, frames in prior['reference'].items()]
    else:
        if not all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)):
            parser.error('Pass the five upstream runner inputs, or reuse a recorded reference')
        lines, provenance = run_navigation_reference('EntityFlowerReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        witnesses = [json.loads(line) for line in lines]
    reference = reference_rows(witnesses)
    baseline = [forge_row(path, reference) for path in args.baseline]
    if not baseline and prior is not None:
        baseline = prior['baseline']
    if baseline:
        require(len(baseline) == 2 and {row['mode'] for row in baseline} == set(MODES)
                and all(row['ffd'] == '1.7.0' and row['artifacts']['port'] == OLD_PORT and row['differences']
                        for row in baseline), 'Expected both old-port modes to differ')
    candidates = [forge_row(path, reference) for path in args.candidate]
    if candidates:
        require(len(candidates) == 4 and {(r['mode'], r['ffd']) for r in candidates}
                == {(mode, version) for mode in MODES for version in FFD.values()}
                and len({r['artifacts']['port'] for r in candidates}) == 1
                and all(r['artifacts']['port'] != OLD_PORT for r in candidates), 'Expected a single candidate on both FFD releases/modes')
        require(baseline and len({r['artifacts']['probe'] for r in (*baseline, *candidates)}) == 1,
                'Use the same Forge probe for the baseline and all candidate runs')
    passed = all(not row['differences'] for row in candidates) if candidates else None
    report = dict(schema=1, scope='Controlled updates of the installed goal with real loaded pigs. Forge uses the Honey Dipper; '
                  '26.3 runs the unchanged goal and replays only the two bee writes from the pinned item. No test of full '
                  'goal-selector timing, live movement trajectory, or save/reopen.',
                  reference_26_3=provenance, reference=reference, baseline=baseline, candidates=candidates, passed=passed)
    if args.regression:
        report['block_and_hive_regressions'] = matched_block_and_hive_regressions(candidates, args.regression)
    if args.reuse_reference:
        report['reused_reference_sha256'] = sha(args.reuse_reference)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')
    for label, rows in (('old', baseline), ('candidate', candidates)):
        for row in rows:
            print(f"{label} FFD {row['ffd']} {row['mode']}: {len(row['differences'])} mismatches", flush=True)
    print(f'Recorded entity flower: {args.report}', flush=True)
    return int(passed is False)


if __name__ == '__main__':
    raise SystemExit(main())
