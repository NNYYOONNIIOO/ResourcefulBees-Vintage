"""Compare a Forge Anvil restart with the pinned 26.3 Bee NBT and donor goal."""

import argparse
import json
from pathlib import Path
import re
from uuid import UUID

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha
from manual_mode_regressions import matched_block_and_hive_regressions


MODES = ('default', 'manual')
FFD = {9963505: '1.7.0', 9983436: '1.7.1'}
BASELINE = '1e0d88f315483062ada226ca5a14d1b0bf36051e35e50dfec4c6c51d85570c24'  # 4a2db9f
STAGES = {
    'initial-gated': (False, 'old', 'none', None),
    'stale-start': (True, 'old', 'none', 0),
    'stale-rejected': (True, 'none', 'none', 0),
    'formal-stop': (False, 'none', 'none', 200),
    'retry-gated': (False, 'none', 'none', 200),
    'research': (True, 'moved', 'pig', 0),
}


def expected_frames(initial):
    return {name: dict(started=active, address=address, target=target, nectar=False,
                       cooldown=initial if ticks is None else ticks)
            for name, (active, address, target, ticks) in STAGES.items()}


def read_reference(rows):
    result = {row['mode']: row for row in rows}
    require(len(rows) == 2 and set(result) == set(MODES), 'Expected two pinned reference modes')
    for mode, row in result.items():
        cooldown = row['savedCooldown']
        require(row['savedCoordinate'] and row['runtimeIdReset'] and 20 <= cooldown <= 60
                and row['stages'] == expected_frames(cooldown), f'{mode}: unexpected reference trace')
    return result


def child_witness(child, label):
    require(child['child_exit_confirmed'] and child['jvm_exit'] == 0 and child['pid'] > 0,
            f'{label}: expected a confirmed successful JVM')
    prefix = f'entity-flower-{label} '
    rows = [json.loads(row[len(prefix):]) for row in child['checks'] if row.startswith(prefix)]
    require(len(rows) == 1, f'{label}: expected exactly one matching trace')
    return rows[0]


def forge_row(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['passed'] and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a finished, disposable Forge run')
    mode, file, version = receipt['phase'], receipt['ffd_curse_file'], receipt['ffd_version']
    require(mode in MODES and FFD.get(file) == version, 'Unexpected phase or FFD release')
    save = receipt['entity_flower_save']
    writer, reopen = (save['children'][step] for step in ('write', 'reopen'))
    wrote, opened = child_witness(writer, 'write'), child_witness(reopen, 'reopen')
    checkpoint = wrote['checkpoint']
    require(writer['pid'] != reopen['pid'] and checkpoint == opened['checkpoint']
            and UUID(checkpoint['beeUuid']) != UUID(checkpoint['pigUuid']) and checkpoint['old'] != checkpoint['moved'],
            'Expected the same moved pig and bee across distinct JVMs')
    world = save['world_at_write_exit']
    require('level.dat' in world and any(re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', key) for key in world)
            and all(re.fullmatch('[0-9a-f]{64}', value) for value in world.values()), 'Missing Anvil save fingerprints')
    states = opened['stages']
    require(set(states) == set(STAGES), 'Expected all reload and retry stages')
    cooldown = opened['savedCooldown']
    expected = expected_frames(cooldown)
    differences = [f'{name}:{field}' for name in STAGES for field in expected[name]
                   if states[name][field] != expected[name][field]]
    for label, equal in (
        ('saved-flower-position', wrote['savedFlowerTag'] and opened['savedCoordinate'] == reference[mode]['savedCoordinate']),
        ('runtime-id-reset', opened['runtimeIdReset'] == reference[mode]['runtimeIdReset']),
        ('search-cooldown-serialized', not wrote['searchCooldownTag']),
        ('fresh-constructor-cooldown', 20 <= wrote['constructorCooldown'] <= 60),
        ('reloaded-cooldown', 20 <= cooldown <= 60),
        ('retry-wait', opened['retryTicks'] == 200),
    ):
        if not equal:
            differences.append(label)
    return dict(mode=mode, ffd=version, ffd_curse_file=file, artifacts=receipt['artifacts'],
                receipt_sha256=sha(path), child_pids=[writer['pid'], reopen['pid']], world_at_write_exit=world,
                writer=wrote, reopen=opened, differences=differences)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'reuse-reference'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--baseline', action='append', type=Path, default=[])
    parser.add_argument('--candidate', action='append', type=Path, default=[])
    parser.add_argument('--regression', action='append', type=Path, default=[],
                        help='ordinary block, nest, and native-bee witness from the same package and profile')
    args = parser.parse_args()
    prior = None
    if args.reuse_reference:
        prior = json.loads(args.reuse_reference.read_text(encoding='utf-8'))
        provenance = prior['reference_26_3']
        require(prior['schema'] == 1 and provenance['version'] == '2.0.1-alpha.1'
                and 'EntityFlowerSaveReference.java' in provenance['probe_sha256'], 'Wrong cached reference')
        reference = read_reference(list(prior['reference'].values()))
    else:
        if not all((args.donor_root, args.annotations, args.java, args.bundle, args.scratch)):
            parser.error('Pass all pinned upstream runner inputs, or reuse the committed reference')
        lines, provenance = run_navigation_reference('EntityFlowerSaveReference.java', args.donor_root, args.annotations,
                                                     args.java, args.bundle, args.scratch)
        reference = read_reference([json.loads(line) for line in lines])
    baseline = [forge_row(path, reference) for path in args.baseline] or (prior['baseline'] if prior else [])
    require(len(baseline) == 2 and {row['mode'] for row in baseline} == set(MODES)
            and all(row['ffd'] == '1.7.0' and row['artifacts']['port'] == BASELINE and row['differences']
                    for row in baseline), 'Expected both 4a2db9f baseline modes to show differences')
    candidate = [forge_row(path, reference) for path in args.candidate]
    if candidate:
        require(len(candidate) == 4 and {(r['mode'], r['ffd']) for r in candidate}
                == {(mode, version) for mode in MODES for version in FFD.values()}
                and len({r['artifacts']['port'] for r in candidate}) == 1
                and all(r['artifacts']['port'] != BASELINE for r in candidate), 'Expected one new release in both modes and FFD versions')
        require(len({r['artifacts']['probe'] for r in (*baseline, *candidate)}) == 1,
                'Use the same Forge probe for baseline and candidate')
    passed = all(not row['differences'] for row in candidate) if candidate else None
    report = dict(schema=1, scope='Forge: two private integrated clients with one Anvil world per write/reopen pair. '
                  'Pinned 26.3: vanilla Bee compressed NBT into a fresh adapter and the unchanged donor goal. '
                  'The upstream cooldown is stepped by the harness. No full NeoForge restart or natural-scheduling measurement.',
                  reference_26_3=provenance, reference=reference, baseline=baseline, candidates=candidate, passed=passed)
    if args.regression:
        report['block_and_hive_regressions'] = matched_block_and_hive_regressions(candidate, args.regression)
    if args.reuse_reference:
        report['reused_reference_sha256'] = sha(args.reuse_reference)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')
    for label, rows in (('old', baseline), ('candidate', candidate)):
        for row in rows:
            print(f"{label} FFD {row['ffd']} {row['mode']}: {row['differences'] or 'no differences'}", flush=True)
    print(f'Recorded entity flower save/reopen: {args.report}', flush=True)
    return int(passed is False)


if __name__ == '__main__':
    raise SystemExit(main())
