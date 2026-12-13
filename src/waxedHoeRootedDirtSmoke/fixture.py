"""Run only the R60 waxed hoe acceptance/rollback witness in the existing stock Forge slot."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
R58 = runpy.run_path(str(HERE.parent / 'waxedToolMiningSmoke/fixture.py'))
VALIDATION, STOCK, SLOT = (R58[key] for key in ('VALIDATION', 'STOCK', 'SLOT'))
sha, require = R58['sha'], R58['require']
R60_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
PROBE = 'local/rb112/waxedhoe/WaxedHoeRootedDirtProbe'
JAR = 'rb-waxed-hoe-rooted-dirt-probe.jar'
MARKER = '.rb-waxed-hoe-rooted-dirt'
PROPERTY = 'resourcefulbees.smoke.waxedHoeRootedDirt'
WORLD = 'RBWaxedHoeRootedDirt'
RESULT = 'waxed-hoe-rooted-dirt.tsv'
SCHEMA = 'rb-waxed-hoe-rooted-dirt-v1'
PASS = 'PASS WITNESS native-hoe-right-click-and-pickup'
SOIL = 'farmers_future_delight:rooted_dirt'
ROOTS = 'farmers_future_delight:hanging_roots'
UUID = r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}'
RECEIPT = r'waxed-hoe-[a-z0-9-]{2,80}\.json'
ERRORS = (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError)


def parse_witness(raw, nonce):
    rows = raw.decode('utf-8').split('\n')
    require(bool(re.fullmatch(r'[0-9a-f]{32}', nonce)) and len(rows) == 7
            and rows[:2] == [SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}'] and rows[-2:] == [PASS, ''],
            'Incomplete, failed or stale native hoe witness')
    cases = (('covered-side', 'SOUTH', 'stone', '0,0,1'), ('bottom', 'DOWN', 'air', '0,-1,0'),
             ('covered-veto', 'SOUTH', 'stone', '-'))
    drops = []
    for i, ((stage, face, cover, offset), row) in enumerate(zip(cases, rows[2:-2])):
        fields = row.split('\t')
        veto = i == 2
        after = str(i + (not veto))
        block = SOIL if veto else 'minecraft:dirt'
        prefix = ['action', stage, 'resourcefulbees:waxed_hoe', 'MAIN_HAND', face, 'minecraft:' + cover, SOIL, str(i),
                  'SUCCESS', SOIL, str(i), '1', '1', '1', str(int(veto)), block, after]
        suffix = [after, block, after, after]
        require(len(fields) == 26 and fields[:17] == prefix and fields[22:] == suffix,
                f'Wrong native click, placement/rollback or synced survival state for {stage}: {row}')
        if veto:
            require(fields[17:22] == ['none', '0', '-', '-', '-'], f'Canceled placement emitted or picked up a drop: {row}')
        else:
            spawned, picked = fields[20:22]
            require(fields[17:20] == [ROOTS, '1', offset] and re.fullmatch(UUID, spawned) and spawned == picked
                    and spawned not in drops, f'Missing unique same-entity FFD spawn/pickup from the {face} face: {row}')
            drops.append(spawned)
    return {'accepted_clicks': [cases[0][0], cases[1][0]], 'remaining_durability': [128, 127, 126, 126],
            'picked_drop_uuids': drops, 'final_inventory_hanging_roots': 2, 'server_placement_rollback': 'covered-veto'}


def verify_probe(path, rooted_dirt=True):
    require(rooted_dirt, 'Use only the isolated rooted dirt transport profile')
    with ZipFile(path) as jar:
        pins = {
            '': (b'func_71371_a', b'func_187099_a', b'func_174822_a', b'func_71120_a', b'func_92059_d',
                 b'PlayerInteractEvent$RightClickBlock', b'BlockEvent$PlaceEvent', b'EntityJoinWorldEvent',
                 b'PlayerEvent$ItemPickupEvent', b'getOriginalEntity', b'BlockRootedDirt', PROPERTY.encode()),
            '$Trial': (b'func_184586_b', b'func_77958_k', b'func_77952_i', b'func_190916_E', b'func_180495_p'),
        }
        for suffix, words in pins.items():
            code = jar.read(PROBE + suffix + '.class')
            require(code[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' and all(word in code for word in words),
                    f'Not the required Java 8 SRG hoe sidecar: {PROBE}{suffix}')
        require(set(jar.namelist()) == {'META-INF/MANIFEST.MF', *(PROBE + s + '.class' for s in pins)}
                and jar.testzip() is None, 'Expected a clean sidecar-only JAR')


# Adapt only the privately loaded R58 compiler/launcher namespace. Do not run its shovel
# assertions, preflight, or entry point, and do not edit the signed source file.
R58['build'].__globals__.update(HERE=HERE, SHOVEL_PROBE=PROBE, SHOVEL_JAR=JAR,
                                SHOVEL_MARKER=MARKER, SHOVEL_PROPERTY=PROPERTY, verify_probe=verify_probe)


def build(args):
    require(sha(args.mapping) == MAPPING_SHA, 'Expected the pinned Forge 2859 MCP -> SRG mapping')
    args.rooted_dirt = True
    return R58['build'](args)


def preflight(args):
    paths = {key: getattr(args, key).resolve(strict=True)
             for key in ('installer', 'ffd_jar', 'port_jar', 'probe_jar', 'gradle_home')}
    paths['java'] = (args.java_home / 'bin/java.exe').resolve(strict=True)
    shared = (VALIDATION / 'run').resolve(strict=True)
    require(shared == VALIDATION.resolve(strict=True) / 'run' and all(not p.is_relative_to(shared) for p in paths.values()),
            'Use the existing validation run directory and inputs outside it')
    pins = {key: sha(path) for key, path in paths.items() if key != 'gradle_home'}
    require((pins['installer'], pins['ffd_jar'], pins['port_jar'], pins['probe_jar']) ==
            (R58['INSTALLER_SHA'], STOCK['FFD_SHA256'], R60_SHA, args.probe_sha256),
            'Expected the exact Forge 2859 installer, original FFD 1.7.1, archived R60 and pinned sidecar')
    verify_probe(paths['probe_jar'])
    with ZipFile(paths['port_jar']) as jar:
        require(not any(name.startswith((PROBE, R58['PROBE'], R58['SHOVEL_PROBE'])) for name in jar.namelist()),
                'Expected a separate production JAR without any waxed-tool sidecar')
        hoe = jar.read(R58['REGISTRY'] + '$WaxedHoe.class')
        require(all(word in hoe for word in (b'onItemUseFirst', b'onPlayerBlockPlace', b'func_180614_a',
                                            b'func_180635_a', b'func_77972_a', b'ROOTED_DIRT', b'HANGING_ROOTS')),
                'Missing the SRG waxed hoe till/placement/drop path')
    return paths, shared, pins


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join(desktop.splitlines()), re.MULTILINE)
    return code not in (None, 259) and exits == [str(code)]


def run(args):
    paths, shared, pins = preflight(args)
    if args.preflight_only:
        print('INPUTS_READY_NOT_LAUNCHED: ' + json.dumps(pins, sort_keys=True))
        return 0
    require(os.name == 'nt' and args.receipt_name and re.fullmatch(RECEIPT, args.receipt_name),
            'Use Windows and a new --receipt-name waxed-hoe-*.json')
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    require(not output.exists() and not output.is_symlink(), f'Receipt already exists: {output}')
    root, identity = SLOT['reserve_runtime'](shared)
    receipt = dict(probe='waxed-hoe-rooted-dirt', release='r60', nonce=uuid4().hex, sha256=pins, runtime=str(root),
                   forge=STOCK['FORGE'], ffd_file=STOCK['FFD_FILE_ID'], passed=False, error=None,
                   launch_attempted=False, exit_code=None, child_exit_confirmed=False)
    published = removable = False
    try:
        try:
            R58['launch'](paths, root, pins, receipt['nonce'], receipt, True)
        except (KeyboardInterrupt, *ERRORS) as error:
            receipt['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt') or ''
        receipt['desktop_witness'] = desktop
        receipt['child_exit_confirmed'] = child_exited(receipt['exit_code'], desktop)
        removable = not receipt['launch_attempted'] or receipt['child_exit_confirmed']
        if receipt['error'] is None:
            try:
                require(receipt['child_exit_confirmed'] and receipt['exit_code'] == 0, 'Private JVM did not cleanly exit')
                client = root / 'client'
                raw = (client / RESULT).read_bytes()
                receipt['witness_text'] = raw.decode('utf-8', errors='replace')
                receipt['witness_sha256'] = hashlib.sha256(raw).hexdigest()
                receipt['save_verified'] = (client / 'saves' / WORLD / 'level.dat').is_file()
                require(receipt['save_verified'], 'Missing real integrated save')
                receipt['witness'] = parse_witness(raw, receipt['nonce'])
                receipt['passed'] = True
            except (OSError, ValueError) as error:
                receipt['error'] = f'{type(error).__name__}: {error}'
        if not receipt['passed']:
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=24000)
        receipt['runtime_policy'] = 'discard_after_receipt' if removable else 'retain_until_exit_confirmed'
        draft = root / 'receipt.json'
        STOCK['write_json'](draft, receipt)
        output.hardlink_to(draft)
        published = True
    finally:
        if published and removable:
            SLOT['discard_runtime'](shared, root, identity)
        else:
            print(f'Kept unpublished diagnostics or unresolved JVM at {root}', file=sys.stderr)
    print(f'{"PASS" if receipt["passed"] else "FAIL"}: {output}')
    return 0 if receipt['passed'] else 1


def replay(path):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    raw = receipt['witness_text'].encode('utf-8')
    require(receipt['probe'] == 'waxed-hoe-rooted-dirt' and receipt['release'] == 'r60' and receipt['passed'] is True
            and receipt['error'] is None and receipt['save_verified'] is True and receipt['launch_attempted'] is True
            and receipt['child_exit_confirmed'] is True and receipt['exit_code'] == 0 and child_exited(0, receipt['desktop_witness'])
            and receipt['forge'] == STOCK['FORGE'] and receipt['ffd_file'] == STOCK['FFD_FILE_ID']
            and receipt['sha256']['installer'] == R58['INSTALLER_SHA'] and receipt['sha256']['ffd_jar'] == STOCK['FFD_SHA256']
            and receipt['sha256']['port_jar'] == R60_SHA and receipt['witness_sha256'] == hashlib.sha256(raw).hexdigest(),
            'Receipt is not an archived passing R60 stock run')
    result = parse_witness(raw, receipt['nonce'])
    require(result == receipt['witness'], 'Recorded summary disagrees with raw witness')
    print(json.dumps(result, sort_keys=True))
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cmds = cli.add_subparsers(dest='command', required=True)
    builder, runner, reader = (cmds.add_parser(name) for name in ('build', 'run', 'replay'))
    for cmd in (builder, runner):
        cmd.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
        cmd.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    builder.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    builder.add_argument('--out-dir', type=Path, required=True)
    runner.add_argument('--installer', type=Path, default=VALIDATION / 'inputs/forge-installer.jar')
    runner.add_argument('--ffd-jar', type=Path, default=VALIDATION / 'inputs/farmers-future-delight-9983436.download')
    runner.add_argument('--port-jar', type=Path, default=VALIDATION / 'inputs/resourcefulbees-1.12.2-r60-48e333dd.jar')
    runner.add_argument('--probe-jar', type=Path, required=True)
    runner.add_argument('--probe-sha256', type=R58['digest'], required=True)
    runner.add_argument('--receipt-name')
    runner.add_argument('--preflight-only', action='store_true')
    reader.add_argument('receipt', type=Path)
    args = cli.parse_args()
    try:
        return {'build': lambda: build(args), 'run': lambda: run(args), 'replay': lambda: replay(args.receipt)}[args.command]()
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
