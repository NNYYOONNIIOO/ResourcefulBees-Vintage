"""Compile, run, or cold-replay the isolated stock Forge honey-eye witness."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SUPPORT = runpy.run_path(str(HERE.parent / 'waxedToolMiningSmoke/fixture.py'))
VALIDATION, STOCK, SLOT, require, sha, digest = (SUPPORT[key] for key in ('VALIDATION', 'STOCK', 'SLOT', 'require', 'sha', 'digest'))
CONTROL = '537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
BLOCK = 'com/teamresourceful/resourcefulbees/honey/BlockHoneyLiquid.class'
PROBE = 'local/rb112/honeyhead/HoneyHeadContactProbe'
JAR = 'rb-honey-head-contact-v1-probe.jar'
MARKER, PROPERTY = '.rb-honey-head-contact', 'resourcefulbees.smoke.honeyHeadContact'
WORLD, RESULT = 'RBHoneyHeadContact', 'honey-head-contact.tsv'
SCHEMA, OBSERVED = 'rb-honey-head-contact-v1', 'PASS WITNESS native-survival-air'
RAINBOW, AIR, WATER = 'resourcefulbees:rainbow_honey_fluid_block', 'minecraft:air', 'minecraft:water'
CASES = ('exposed', 'submerged', 'rise', 'stacked', 'water')


def parse_witness(raw, nonce, mode):
    rows = raw.decode('utf-8').split('\n')
    require(mode in ('control', 'fixed') and re.fullmatch(r'[a-f0-9]{32}', nonce) and len(rows) == 9
            and rows[:2] == [SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}']
            and rows[-2:] == [OBSERVED, ''], 'Incomplete, failed or stale survival air witness')
    fixed = mode == 'fixed'
    air_end = (300, 299, 300, 299, 299) if fixed else (299, 299, 298, 299, 299)
    samples = {}
    last_tick = None
    for i, (case, row) in enumerate(zip(CASES, rows[2:-2])):
        f = row.split('\t')
        expected_block = WATER if case == 'water' else RAINBOW
        above = RAINBOW if case == 'stacked' else AIR
        require(len(f) == 10 and f[:5] == ['sample', case, expected_block, '0', above], f'Wrong native source cell: {row}')
        height = float(f[5])
        require(math.isclose(height, .80 if case == 'submerged' else .95, rel_tol=0, abs_tol=1e-12),
                f'Wrong measured eye height for {case}: {height}')
        require(re.fullmatch(r'[1-9][0-9]{0,11}', f[6]), f'Missing world tick: {row}')
        tick = int(f[6])
        require(last_tick is None or tick == last_tick + 1, f'Non-contiguous player ticks: {row}')
        last_tick = tick
        air_before = 299 if case == 'rise' else 300
        wet = not (fixed and case in ('exposed', 'rise'))
        require(f[7:] == [str(air_before), str(wet).lower(), str(air_end[i])], f'Wrong native air lifecycle for {mode}/{case}: {row}')
        samples[case] = dict(block=expected_block, above=above, eye_offset=height, world_tick=tick,
                             air_before=air_before, head_in_water_material=wet, air_after=air_end[i])
    return samples


def verify_probe(path, rooted_dirt=True):
    require(rooted_dirt, 'Expected private stock witness compilation')
    pins = {'': (b'func_71371_a', b'func_110124_au', b'func_150731_c', PROPERTY.encode()),
            '$Trial': (b'func_70055_a', b'func_70086_ai', b'func_70050_g', b'func_176201_c', b'func_82737_E')}
    with ZipFile(path) as jar:
        names = {PROBE + suffix + '.class' for suffix in pins}
        require(set(jar.namelist()) == names | {'META-INF/MANIFEST.MF'} and jar.testzip() is None, 'Expected only the private sidecar classes')
        for suffix, tokens in pins.items():
            code = jar.read(PROBE + suffix + '.class')
            require(code[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' and all(word in code for word in tokens),
                    f'Missing Java 8 SRG survival witness symbols: {PROBE}{suffix}')


# Use the already-shipped compiler and launcher in their own in-memory namespace only.
SUPPORT['build'].__globals__.update(HERE=HERE, SHOVEL_PROBE=PROBE, SHOVEL_JAR=JAR,
                                    SHOVEL_MARKER=MARKER, SHOVEL_PROPERTY=PROPERTY, verify_probe=verify_probe)


def build(args):
    require(sha(args.mapping) == MAPPING_SHA, 'Expected the pinned Forge 2859 MCP -> SRG mapping')
    args.rooted_dirt = True
    return SUPPORT['build'](args)


def port_digest(args):
    pin = args.port_sha256
    if args.mode == 'control':
        require(pin in (None, CONTROL), 'Control must be the archived R63 production JAR')
        return CONTROL
    require(pin and pin != CONTROL, 'Fixed run/replay needs a distinct, explicit --port-sha256')
    return pin


def preflight(args):
    expected = port_digest(args)
    paths = {name: getattr(args, name).resolve(strict=True) for name in ('installer', 'ffd_jar', 'port_jar', 'probe_jar', 'gradle_home')}
    paths['java'] = (args.java_home / 'bin/java.exe').resolve(strict=True)
    shared = (VALIDATION / 'run').resolve(strict=True)
    require(shared == VALIDATION.resolve(strict=True) / 'run' and all(not p.is_relative_to(shared) for p in paths.values()),
            'Use the single validation slot and immutable inputs outside it')
    pins = {key: sha(path) for key, path in paths.items() if path.is_file()}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    require((pins['installer'], pins['ffd_jar'], pins['port_jar'], pins['probe_jar']) ==
            (SUPPORT['INSTALLER_SHA'], STOCK['FFD_SHA256'], expected, args.probe_sha256),
            'Forge installer, original FFD 1.7.1, production JAR or sidecar SHA-256 differs from its pin')
    verify_probe(paths['probe_jar'])
    with ZipFile(paths['port_jar']) as jar:
        code = jar.read(BLOCK)
        require(not any(name.startswith(PROBE) for name in jar.namelist())
                and b'FMLCorePluginContainsFMLMod: true' in jar.read('META-INF/MANIFEST.MF')
                and all(word in code for word in (b'isEntityInsideMaterial', b'surfaceHeight', b'func_177984_a', b'getFilledPercentage'))
                and (b'isSideSolid' in code) == (args.mode == 'fixed'), 'Production SRG honey bytecode disagrees with the intended role')
    return paths, shared, pins


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join(desktop.splitlines()), re.MULTILINE)
    return type(code) is int and code != 259 and exits == [str(code)]


def run(args):
    paths, shared, pins = preflight(args)
    if args.preflight_only:
        print(f'INPUTS_READY_NOT_LAUNCHED ({args.mode}): ' + json.dumps(pins, sort_keys=True))
        return 0
    require(os.name == 'nt' and args.receipt_name and re.fullmatch(r'honey-head-[a-z0-9-]{2,80}\.json', args.receipt_name),
            'Use Windows and a fresh --receipt-name honey-head-*.json')
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    require(not output.exists() and not output.is_symlink(), f'Receipt already exists: {output}')
    root, identity = SLOT['reserve_runtime'](shared)
    receipt = dict(probe='honey-head-contact', mode=args.mode, nonce=uuid4().hex, sha256=pins, runtime=str(root),
                   forge=STOCK['FORGE'], ffd_file=STOCK['FFD_FILE_ID'], passed=False, error=None,
                   launch_attempted=False, exit_code=None, child_exit_confirmed=False)
    published = removable = False
    try:
        try:
            SUPPORT['launch'](paths, root, pins, receipt['nonce'], receipt, True)
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            receipt['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt', limit=10000) or ''
        receipt['desktop_witness'] = desktop
        receipt['child_exit_confirmed'] = child_exited(receipt['exit_code'], desktop)
        removable = not receipt['launch_attempted'] or receipt['child_exit_confirmed']
        if receipt['error'] is None:
            try:
                require(receipt['child_exit_confirmed'] and receipt['exit_code'] == 0, 'Private JVM did not cleanly exit')
                client = root / 'client'
                raw = (client / RESULT).read_bytes()
                receipt['witness_text'] = raw.decode('utf-8')
                receipt['witness_sha256'] = hashlib.sha256(raw).hexdigest()
                receipt['save_verified'] = (client / 'saves' / WORLD / 'level.dat').is_file()
                require(receipt['save_verified'], 'Missing real integrated save')
                receipt['witness'] = parse_witness(raw, receipt['nonce'], args.mode)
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
    print(f'{"PASS" if receipt["passed"] else "FAIL"} ({args.mode}): {output}')
    return 0 if receipt['passed'] else 1


def verify_receipt(receipt, mode, port_sha, probe_sha):
    raw = receipt['witness_text'].encode('utf-8')
    pins = receipt['sha256']
    require(receipt['probe'] == 'honey-head-contact' and receipt['mode'] == mode and receipt['passed'] is True
            and receipt['error'] is None and receipt['save_verified'] is True and receipt['launch_attempted'] is True
            and receipt['child_exit_confirmed'] is True and child_exited(receipt['exit_code'], receipt['desktop_witness'])
            and receipt['exit_code'] == 0 and receipt['runtime_policy'] == 'discard_after_receipt'
            and receipt['forge'] == STOCK['FORGE'] and receipt['ffd_file'] == STOCK['FFD_FILE_ID']
            and (pins['installer'], pins['ffd_jar'], pins['port_jar'], pins['probe_jar']) ==
            (SUPPORT['INSTALLER_SHA'], STOCK['FFD_SHA256'], port_sha, probe_sha)
            and receipt['witness_sha256'] == hashlib.sha256(raw).hexdigest(), 'Unverified exit, save, inputs or sample hash')
    observed = parse_witness(raw, receipt['nonce'], mode)
    require(receipt['witness'] == observed, 'Receipt summary disagrees with raw TSV')
    return observed


def replay(args):
    path = args.receipt.resolve(strict=True)
    require(not path.is_relative_to((VALIDATION / 'run').resolve()), 'Use an archived cold receipt outside the runtime tree')
    result = verify_receipt(json.loads(path.read_text(encoding='utf-8')), args.mode, port_digest(args), args.probe_sha256)
    print(f'COLD_REPLAY_PASS ({args.mode}): ' + json.dumps(result, sort_keys=True))
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest='command', required=True)
    builder, runner, reader = (commands.add_parser(name) for name in ('build', 'run', 'replay'))
    for cmd in (builder, runner):
        cmd.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
        cmd.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    builder.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    builder.add_argument('--out-dir', type=Path, required=True)
    runner.add_argument('--installer', type=Path, default=VALIDATION / 'inputs/forge-installer.jar')
    runner.add_argument('--ffd-jar', type=Path, default=VALIDATION / 'inputs/farmers-future-delight-9983436.download')
    runner.add_argument('--port-jar', type=Path, default=VALIDATION / 'inputs/resourcefulbees-1.12.2-r63-537094b9.jar')
    runner.add_argument('--probe-jar', type=Path, required=True)
    runner.add_argument('--receipt-name')
    runner.add_argument('--preflight-only', action='store_true')
    reader.add_argument('--receipt', type=Path, required=True)
    for cmd in (runner, reader):
        cmd.add_argument('--mode', choices=('control', 'fixed'), required=True)
        cmd.add_argument('--port-sha256', type=digest)
        cmd.add_argument('--probe-sha256', type=digest, required=True)
    args = cli.parse_args()
    try:
        return {'build': build, 'run': run, 'replay': replay}[args.command](args)
    except (AssertionError, BadZipFile, KeyError, OSError, TypeError, ValueError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
