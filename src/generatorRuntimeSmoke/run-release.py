#!/usr/bin/env python3
"""Check machine or hive output in the reusable headless stock Forge 2859 slot."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE.parent / 'sculkSmoke/run-release.py'))
SLOT, STOCK, sha = (HEADLESS[key] for key in ('SLOT', 'STOCK', 'sha'))
BASE = 'com.teamresourceful.resourcefulbees'
PACKAGE = BASE + '.smoke.generatorruntime'
TWEAKER = PACKAGE + '.launch.GeneratorRuntimeTweaker'
PORT_NAME = 'resourcefulbees-port.jar'
FFD_NAME = STOCK['FFD_FILE']
SCHEMA = 'generator-runtime/v1'
SOLIDIFICATION = ('solidification-write', 'solidification-read')
R67_RECIPES = ('r67-recipes-write', 'r67-recipes-read')
FIELDS = ('honey_mb', 'energy_rf', 'capacity_rf', 'transfer_rf', 'storage_upgrades', 'transfer_upgrades')
EXPECTED = {
    'write': {
        'over_limit': (40, 0, 325000, 100, 1, 0),
        'at_limit': (33, 100000, 325000, 100, 1, 0),
        'transfer_first': (0, 0, 10000, 10000, 0, 12),
        'storage_second': (0, 0, 32500, 10000, 1, 12),
        'save': (95, 20125, 32500, 10000, 1, 12),
        'nbt_rebuild': (95, 20125, 32500, 12974, 1, 12),
    },
    'read': {
        'anvil_before_tick': (95, 20125, 32500, 12974, 1, 12),
        'anvil_first_tick': (88, 20325, 32500, 12974, 1, 12),
        'transfer_refresh': (88, 20325, 32500, 8649, 1, 11),
    },
}
ERRORS = (OSError, ValueError, BadZipFile, KeyError, TypeError, subprocess.TimeoutExpired, KeyboardInterrupt)


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(value):
    if not re.fullmatch(r'[0-9a-fA-F]{64}', value):
        raise argparse.ArgumentTypeError('Expected the SHA-256 of the intended JAR')
    return value.lower()


def validate_archives(port, probe, accelerator=False, solidification=False, r67_recipes=False):
    base = BASE.replace('.', '/') + '/'
    witness = PACKAGE.replace('.', '/') + '/'
    with ZipFile(port) as release, ZipFile(probe) as fixtures:
        require(not any(name.startswith(('xy177/', witness)) for name in release.namelist()),
                'Release bundles FFD or the generator runtime probe')
        require(all(not name.endswith('.class') or name.startswith(witness) for name in fixtures.namelist()),
                'Probe bundles game or production classes')
        tile = release.read(base + 'generator/TileHoneyGenerator.class')
        entry = fixtures.read(witness + 'GeneratorRuntimeProbe.class')
        fixtures.getinfo(TWEAKER.replace('.', '/') + '.class')
        require(b'func_73660_a' in tile and all(symbol in entry for symbol in (b'func_175656_a', b'func_72939_s')),
                'Expected the SRG release and generatorRuntimeSrgProbeJar')
        if accelerator:
            require(b'func_73660_a' in release.read(base + 'creative/TileAccelerator.class')
                    and b'func_180495_p' in fixtures.read(witness + 'AcceleratorTickWitness.class'),
                    'Expected the SRG Accelerator and rebuilt sidecar')
        if solidification:
            require(b'func_73660_a' in release.read(base + 'solidification/TileSolidificationChamber.class')
                    and b'func_175625_s' in fixtures.read(witness + 'SolidificationTickWitness.class'),
                    'Expected the SRG chamber and rebuilt sidecar')
        if r67_recipes:
            hive_witness = fixtures.read(witness + 'HiveOutputWitness.class')
            require(b'projectItemComponents' in release.read(base + 'hive/HiveRecipeData.class')
                    and all(symbol in hive_witness for symbol in (b'func_177424_a', b'func_71556_a'))
                    and b'func_175656_a' in fixtures.read(witness + 'HoneyGeneratorUnionWitness.class'),
                    'Expected the hive component projection and both rebuilt SRG recipe witnesses')
            for name in ('nest_t2.json', 'apiary_t3.json'):
                expected = HERE.parent / 'hiveOutputComponentsAudit' / name
                require(fixtures.read(witness + 'fixtures/' + name) == expected.read_bytes(),
                        f'Pinned reference fixture differs: {name}')


def validate_accelerator(proof):
    start = proof['world_tick']
    require(type(proof.get('water_due_tick')) is int and proof['water_due_tick'] == start + 5,
            'Accelerator: missing the native +5 water schedule')
    rows = proof.get('rows')
    require(isinstance(rows, dict) and rows.keys() == {f'tick_{i}' for i in range(1, 6)},
            'Accelerator: expected five actual consecutive world ticks')
    for i in range(1, 6):
        block = 'minecraft:air@0' if i < 5 else 'minecraft:flowing_water@8'
        expected = dict(tick=start + i, near_furnace=5000 - 385 * i, control_furnace=5000 - i,
                        near_lid_tenths=10 - i, control_lid_tenths=10 - i,
                        near_before_tiles=block, control_before_tiles=block,
                        near_after_tiles=block, control_after_tiles=block)
        row = rows[f'tick_{i}']
        require(isinstance(row, dict) and row == expected and
                all(type(row[k]) is type(v) for k, v in expected.items()), f'Accelerator tick {i}: {row!r}')
    require(type(proof.get('first_unused_roll')) is int and proof['first_unused_roll'] == 0,
            'Accelerator: first eligible water roll was not left untouched')


def validate_solidification(proof, phase):
    end = proof['world_tick']

    def row(offset, short, mb, item=''):
        return dict(tick=end + offset, pos='9,96,8' if short else '7,96,8', mb=mb, item=item, damage=0,
                    count=int(bool(item)), fluid=('resourcefulbees_rainbow_honey' if short else 'resourcefulbees_honey')
                    if mb else '')

    ordinary_final = row(0, False, 0, 'farmers_future_delight:honey_block')
    short_final = row(0, True, 750, 'minecraft:iron_ingot')
    if phase == SOLIDIFICATION[0]:
        require(end >= 201, 'Solidification: must observe 201 world ticks')
        expected = dict(ordinary_loaded=row(-201, False, 1000), short_loaded=row(-2, True, 1000),
                        ordinary_200=row(-1, False, 1000), short_1=row(-1, True, 1000),
                        ordinary_201=ordinary_final, short_2=short_final)
    else:
        expected = dict(ordinary_saved=ordinary_final, short_saved=short_final)
    rows = proof.get('rows')
    require(isinstance(rows, dict) and rows.keys() == expected.keys(), 'Solidification: missing or extra rows')
    for name, values in expected.items():
        actual = rows[name]
        require(isinstance(actual, dict) and actual == values and all(type(actual[k]) is type(v) for k, v in values.items()),
                f'{phase}: wrong {name} state: {actual!r}')


def validate_r67_recipes(proof, phase):
    end = proof['world_tick']
    serial = 9007199254740993
    comb = dict(id='farmers_future_delight:honeycomb', count=1, damage=0, repair_cost=0, unbreakable=False)
    pick = dict(id='minecraft:iron_pickaxe', count=1, damage=7, repair_cost=3, unbreakable=True,
                custom_data=dict(batch='nest', serial=serial, Unbreakable=False, RepairCost=0))
    batch = dict(comb, count=4, custom_data=dict(batch='apiary', serial=serial))
    fixed_fluids = ('normal', 'rainbow', 'catnip', 'starry')
    generated = {name: dict(mb=18, rf=340) if name != 'starry' else dict(mb=5, rf=1500) for name in fixed_fluids}
    saved = dict(tick=end, nest_occupants=0, apiary_occupants=0, nest_outputs=[pick],
                 apiary_slots={'1': comb, '2': batch}, generators=generated)
    if phase == R67_RECIPES[0]:
        require(end >= 1 and type(proof.get('reload_applied')) is int and proof['reload_applied'] == 1
                and type(proof.get('reload_bad_command_result')) is int and proof['reload_bad_command_result'] == 1
                and proof.get('reload_rejected') is True
                and proof.get('rollback_identity') is True, 'Hive: expected applied /reload and an atomic rejected /reload')
        require(proof.get('hive_selector_bees') == ['farmers_future_delight:bee'],
                'Hive: entity tag did not resolve to only the FFD bee')
        releases = proof.get('releases')
        require(isinstance(releases, list) and len(releases) == 3
                and all(isinstance(row, dict) and row.keys() == {'species', 'uuid'}
                        and isinstance(row['uuid'], str)
                        and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', row['uuid']) for row in releases)
                and [row['species'] for row in releases] == ['farmers_future_delight:bee', 'resourcefulbees:coal_bee', 'resourcefulbees:coal_bee']
                and len({row['uuid'] for row in releases}) == 3, 'Hive: expected three live releases of distinct occupants')
        expected = dict(before=dict(tick=end - 1, nest_occupants=1, apiary_occupants=2,
                                    nest_outputs=[], apiary_slots={'1': comb},
                                    generators={name: dict(mb=25, rf=0) for name in fixed_fluids}), after=saved)
    else:
        require(not any(k in proof for k in ('releases', 'reload_applied', 'reload_bad_command_result',
                                                       'reload_rejected', 'rollback_identity', 'hive_selector_bees')),
                'Hive: cold reader must not perform the writer actions')
        expected = dict(saved=saved)
    rows = proof.get('rows')
    require(isinstance(rows, dict) and rows.keys() == expected.keys(), 'Hive: missing or extra state rows')
    for key, expected_row in expected.items():
        # Exact JSON avoids Python boolean/int equality and verifies a >53-bit integer without coercion.
        require(json.dumps(rows[key], sort_keys=True) == json.dumps(expected_row, sort_keys=True),
                f'{phase}: wrong {key} output: {rows[key]!r}')


def validate_proof(proof, phase, run_id):
    require(isinstance(proof, dict), f'{phase}: no current proof')
    status = 'OBSERVED' if phase in ('accelerator', *SOLIDIFICATION, *R67_RECIPES) else 'PASS'
    require(proof.get('status') == status, f'{phase}: {proof.get("error", f"missing {status}")}')
    identity = {'schema': SCHEMA, 'phase': phase, 'run_id': run_id, 'forge': '14.23.5.2859',
                'ffd': '1.7.1:9983436', 'port': PORT_NAME}
    require(all(proof.get(key) == value for key, value in identity.items()), f'{phase}: wrong runtime identity')
    require(isinstance(proof.get('jvm'), str) and re.fullmatch(r'[1-9]\d*@[^/]+/\d+', proof['jvm']),
            f'{phase}: missing JVM identity')
    require(type(proof.get('world_tick')) is int and proof['world_tick'] >= 0, f'{phase}: missing world time')
    if phase == 'accelerator':
        validate_accelerator(proof)
        return
    if phase in SOLIDIFICATION:
        validate_solidification(proof, phase)
        return
    if phase in R67_RECIPES:
        validate_r67_recipes(proof, phase)
        return
    expected, rows = EXPECTED[phase], proof.get('rows')
    require(isinstance(rows, dict) and rows.keys() == expected.keys(), f'{phase}: missing or extra generator rows')
    for name, values in expected.items():
        row = rows[name]
        require(isinstance(row, dict) and row == dict(zip(FIELDS, values)) and all(type(v) is int for v in row.values()),
                f'{phase}: wrong {name} values: {row!r}')
    if phase == 'read':
        require(type(proof.get('after_tick')) is int and proof['after_tick'] == proof['world_tick'] + 1,
                'read: expected exactly one new world tick')


def validate_pair(writer, reader):
    require(writer['jvm'] != reader['jvm'], 'Cold read reused the writer JVM')
    require(reader['world_tick'] == writer['world_tick'], 'Cold read did not start at the saved world tick')
    if writer['phase'] == SOLIDIFICATION[0]:
        require(reader['phase'] == SOLIDIFICATION[1] and all(
            reader['rows'][saved] == writer['rows'][final]
            for saved, final in (('ordinary_saved', 'ordinary_201'), ('short_saved', 'short_2'))),
            'Cold read did not preserve the two saved chambers')
    if writer['phase'] == R67_RECIPES[0]:
        require(reader['phase'] == R67_RECIPES[1] and reader['rows']['saved'] == writer['rows']['after'],
                'Cold read did not preserve the houses and generators')


def save_hashes(profile):
    world = profile / 'rb-generator-runtime'
    level, region = world / 'level.dat', world / 'region/r.0.0.mca'
    require(level.is_file() and level.stat().st_size > 0 and region.is_file() and region.stat().st_size > 8192,
            'Missing an actual level.dat and populated Anvil region')
    return {path.relative_to(world).as_posix(): sha(path) for path in (level, region)}


def check_inputs(args):
    java, cache, port, probe, ffd = (path.resolve(strict=True) for path in
                                     (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    require(not any(path.is_relative_to(args.scratch) for path in (java, cache, port, probe, ffd)),
            'Keep inputs outside the single runtime tree')
    require(sha(port) == args.expected_port_sha256, 'Wrong pinned release SHA-256')
    STOCK['pinned_ffd'](ffd)
    validate_archives(port, probe, args.accelerator_only, args.solidification_only, args.r67_recipe_data)
    probe_sha = sha(probe)
    require(args.expected_probe_sha256 is None or probe_sha == args.expected_probe_sha256, 'Wrong pinned probe SHA-256')
    classpath = HEADLESS['server_classpath'](cache, probe)
    hashes = {PORT_NAME: args.expected_port_sha256, FFD_NAME: STOCK['FFD_SHA256'], 'probe': probe_sha,
              'forge': HEADLESS['FORGE_SHA'], 'minecraft_server': HEADLESS['SERVER_SHA']}
    return java, port, probe, ffd, classpath, hashes


def run_phase(java, classpath, slot, profile, kind, run_id, row):
    tmp, home = slot / 'tmp', slot / 'home'
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))
    cmd = [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
           '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
           f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.generatorRuntime.phase={kind}',
           f'-Drb.generatorRuntime.id={run_id}', '-cp', os.pathsep.join(map(str, classpath)),
           'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
    log = slot / f'{kind}.log'
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    row.update(phase=kind, passed=False, exit_code=None, proof=None)
    try:
        row['exit_code'] = HEADLESS['launch'](java, cmd, profile, env, log, state)
        verdict = profile / f'generator-runtime-{kind}.json'
        if verdict.is_file():
            row['proof'] = json.loads(verdict.read_text(encoding='utf-8'))
        row['normal_server_files'] = [name for name in ('eula.txt', 'server.properties') if (profile / name).exists()]
        require(not row['normal_server_files'], 'Normal dedicated startup files appeared')
        validate_proof(row['proof'], kind, run_id)
        require(row['exit_code'] == 0 and all(state.values()), f'{kind}: unclean JVM exit ({row["exit_code"]})')
        row['passed'] = True
    finally:
        row.update(state)
        row['log_tail'] = SLOT['log_tail'](log, 16384)


def run(args):
    scratch = args.scratch = args.scratch.resolve(strict=True)
    require(scratch.name == 'run' and scratch.parent.name == 'forge-validation' and scratch.is_dir()
            and not any((path / '.git').exists() for path in (scratch, *scratch.parents)),
            'Use the existing work/forge-validation/run directory outside the checkout')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    require(not receipt.exists() and not receipt.is_symlink(), f'Receipt already exists: {receipt}')
    java, port, probe, ffd, classpath, hashes = check_inputs(args)
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    profile = slot / 'profile'
    run_id = str(uuid4())
    rows = []
    published, error, anvil = False, None, None
    if args.r67_recipe_data:
        scope, phases = 'r67-recipe-data', R67_RECIPES
    elif args.solidification_only:
        scope, phases = 'solidification-only', SOLIDIFICATION
    elif args.accelerator_only:
        scope, phases = 'accelerator-only', ('accelerator',)
    elif args.write_only:
        scope, phases = 'write-only', ('write',)
    else:
        scope, phases = 'write-and-read', ('write', 'read')
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            (slot / 'tmp').mkdir()
            (slot / 'home').mkdir()
            staged = (STOCK['stage'](port, mods, PORT_NAME), STOCK['stage'](ffd, mods, FFD_NAME, reuse_input=True))
            for kind in phases:
                require(all(sha(jar) == hashes[jar.name] for jar in staged) and sha(probe) == hashes['probe'],
                        'A staged release, FFD or sidecar changed before launch')
                if kind in ('read', SOLIDIFICATION[1], R67_RECIPES[1]):
                    require(save_hashes(profile) == anvil, 'Anvil changed between the writer and reader')
                row = {}
                rows.append(row)
                run_phase(java, classpath, slot, profile, kind, run_id, row)
                if kind in ('write', SOLIDIFICATION[0], R67_RECIPES[0]):
                    anvil = save_hashes(profile)
                elif kind in ('read', SOLIDIFICATION[1], R67_RECIPES[1]):
                    validate_pair(rows[0]['proof'], row['proof'])
            require(all(sha(jar) == hashes[jar.name] for jar in staged) and sha(probe) == hashes['probe']
                    and sha(port) == hashes[PORT_NAME] and sha(ffd) == hashes[FFD_NAME], 'A pinned input changed during the run')
        except ERRORS as failure:
            error = f'{type(failure).__name__}: {failure}'
        exited = all(not row.get('launch_attempted') or row.get('child_exit_confirmed') for row in rows)
        HEADLESS['publish_receipt'](slot, receipt, {
            'schema': SCHEMA, 'scope': scope, 'run_id': run_id, 'passed': error is None, 'error': error,
            'hashes': hashes, 'inputs': {'release': str(port), 'ffd': str(ffd), 'probe': str(probe)},
            'anvil_before_read': anvil, 'phases': rows,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if exited else 'retain'},
        })
        published = True
    finally:
        attempted = any(row.get('launch_attempted') for row in rows)
        exited = all(not row.get('launch_attempted') or row.get('child_exit_confirmed') for row in rows)
        if not attempted or (published and exited):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or an unconfirmed JVM at {slot}')
    print(f"{'PASS' if error is None else 'FAIL'} stock world witness {scope}: {receipt}")
    return 0 if error is None else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--expected-port-sha256', type=digest, required=True)
    parser.add_argument('--expected-probe-sha256', type=digest)
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'], required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--write-only', action='store_true', help='Check runtime and NBT in one JVM and save, without a cold reader')
    mode.add_argument('--accelerator-only', action='store_true', help='Observe only chest, furnace and water over five world ticks')
    mode.add_argument('--solidification-only', action='store_true', help='Check only the chamber boundaries and cold read')
    mode.add_argument('--r67-recipe-data', action='store_true', help='Check hive/apiary components, generator union, rollback and cold read')
    args = parser.parse_args()
    try:
        return run(args)
    except ERRORS as failure:
        parser.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
