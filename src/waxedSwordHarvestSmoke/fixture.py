"""Build, run or cold-replay only the stock Forge waxed sword mining-wear witness."""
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
sha, require, digest = (R58[key] for key in ('sha', 'require', 'digest'))
CONTROL_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
PROBE = 'local/rb112/waxedsword/WaxedSwordHarvestProbe'
JAR = 'rb-waxed-sword-harvest-v2-probe.jar'
MARKER, PROPERTY = '.rb-waxed-sword-harvest', 'resourcefulbees.smoke.waxedSwordHarvest'
WORLD, RESULT = 'RBWaxedSwordHarvest', 'waxed-sword-harvest.tsv'
SCHEMA, OBSERVED = 'rb-waxed-sword-harvest-v2', 'PASS WITNESS native-sword-break-and-veto'
V1_SCHEMA = 'rb-waxed-sword-harvest-v1'
V1_SHA = '10dba13e035024a8746966f07fa05400b7f11c638ce0a484ab27e3b08fcdbf50'
BAMBOO, AIR, SWORD = 'farmers_future_delight:bamboo', 'minecraft:air', 'resourcefulbees:waxed_sword'
UUID = r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}'
ERRORS = (AssertionError, BadZipFile, KeyError, OSError, TypeError, ValueError, subprocess.SubprocessError)


def checked_offset(csv, min_xz, max_xz, min_y, max_y):
    offset = [float(v) for v in csv.split(',')]
    require(len(offset) == 3 and min_xz <= offset[0] < max_xz and min_y <= offset[1] < max_y
            and min_xz <= offset[2] < max_xz, f'Invalid drop evidence offset: {csv}')
    return offset


def parse_witness(raw, nonce, mode, *, allow_v1_archive=False):
    rows = raw.decode('utf-8').split('\n')
    v1 = allow_v1_archive and rows[0] == V1_SCHEMA
    require(mode in ('control', 'fixed') and re.fullmatch(r'[a-f0-9]{32}', nonce) and len(rows) == 6
            and rows[:2] == [V1_SCHEMA if v1 else SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}']
            and rows[-2:] == [OBSERVED, ''], 'Incomplete, failed or stale sword witness')
    immediate, final = [], []
    spawn = spawn_offset = end_offset = None
    for before, stage, row in zip((0, 2), ('accepted', 'forge-veto'), rows[2:4]):
        fields = row.split('\t')
        veto = stage == 'forge-veto'
        end_block = BAMBOO if veto else AIR
        expected_prediction = before + (2 if mode == 'control' else 0)
        click = ['action', stage, SWORD, 'MAIN_HAND', 'SOUTH', BAMBOO, str(before), AIR, str(expected_prediction), '1']
        server = ['1', '1', str(int(veto)), end_block, '2', str(int(not veto))]
        require(len(fields) == (23 if v1 else 25) and fields[:10] == click and fields[10:16] == server and fields[-2] == end_block,
                f'Wrong real click, client prediction or authoritative Forge break for {stage}: {row}')
        ticks = fields[20]
        in_window = re.fullmatch(r'[0-9]{2,4}', ticks) and int(ticks) >= 40 if v1 else ticks == '40'
        require(in_window, f'Wrong server observation window for {stage}: {ticks}')
        if veto:
            require(fields[16:20] == ['none', '0', '-', '-'], 'Canceled break spawned or retained an EntityItem')
        else:
            spawn = fields[18]
            require(fields[16:18] == [BAMBOO, '1'] and re.fullmatch(UUID, spawn) and fields[19] == spawn,
                    'Expected the exact surviving EntityItem from the genuine FFD bamboo drop')
        if not v1:
            if veto:
                require(fields[21:23] == ['-', '-'], 'Canceled break has unexpected drop coordinates')
            else:
                spawn_offset = checked_offset(fields[21], .25, .75, .25, .75)
                end_offset = checked_offset(fields[22], -1.5, 2.5, -1, 2)
        end_wear = fields[-1]
        allowed = ('2', '4') if veto and mode == 'control' else ('2',)
        require(end_wear in allowed, f'Wrong actual end-of-window client wear for {stage}: {end_wear}')
        immediate.append(int(fields[8]))
        final.append(int(end_wear))
    result = {'damage_before': [0, 2], 'client_damage_immediate': immediate, 'server_damage_final': [2, 2],
              'client_damage_final': final, 'server_break_canceled': 'forge-veto', 'accepted_bamboo_drop': spawn,
              'veto_client_matches_server_after_window': final[1] == 2}
    if not v1:
        result.update(bamboo_spawn_offset=spawn_offset, bamboo_end_offset=end_offset, server_observation_ticks=[40, 40])
    return result


def verify_probe(path, rooted_dirt=True):
    require(rooted_dirt, 'Expected isolated private transport profile')
    with ZipFile(path) as jar:
        pins = {
            '': (b'func_71371_a', b'func_180511_b', b'func_174822_a', b'field_72995_K', b'BlockBamboo',
                 b'PlayerInteractEvent$LeftClickBlock', b'BlockEvent$BreakEvent', b'EntityJoinWorldEvent',
                 b'field_70165_t', b'field_70163_u', b'field_70161_v', SCHEMA.encode(), PROPERTY.encode()),
            '$Trial': (b'func_180495_p', b'func_175623_d'),
        }
        for suffix, words in pins.items():
            code = jar.read(PROBE + suffix + '.class')
            require(code[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' and all(word in code for word in words),
                    f'Missing Java 8 SRG sword witness symbols in {PROBE}{suffix}')
        require(set(jar.namelist()) == {'META-INF/MANIFEST.MF', *(PROBE + s + '.class' for s in pins)}
                and jar.testzip() is None, 'Expected a clean sidecar-only JAR')


# Rebind the compiler/private launcher in an isolated runpy namespace only. No mining or shovel
# parser/preflight is called; no signed file or shared Gradle/cache location is written.
R58['build'].__globals__.update(HERE=HERE, SHOVEL_PROBE=PROBE, SHOVEL_JAR=JAR,
                                SHOVEL_MARKER=MARKER, SHOVEL_PROPERTY=PROPERTY, verify_probe=verify_probe)


def build(args):
    require(sha(args.mapping) == MAPPING_SHA, 'Expected the pinned Forge 2859 MCP -> SRG mapping')
    args.rooted_dirt = True
    return R58['build'](args)


def port_digest(args):
    pin = args.port_sha256
    if args.mode == 'control':
        require(pin in (None, CONTROL_SHA), 'Control must be the exact archived R60 release')
        return CONTROL_SHA
    require(pin and pin != CONTROL_SHA, 'Fixed run/replay needs its own explicit --port-sha256')
    return pin


def preflight(args):
    expected = port_digest(args)
    paths = {key: getattr(args, key).resolve(strict=True) for key in ('installer', 'ffd_jar', 'port_jar', 'probe_jar', 'gradle_home')}
    paths['java'] = (args.java_home / 'bin/java.exe').resolve(strict=True)
    shared = (VALIDATION / 'run').resolve(strict=True)
    require(shared == VALIDATION.resolve(strict=True) / 'run' and all(not path.is_relative_to(shared) for path in paths.values()),
            'Use the existing validation run parent and inputs outside its tree')
    pins = {key: sha(path) for key, path in paths.items() if path.is_file()}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    require((pins['installer'], pins['ffd_jar'], pins['port_jar'], pins['probe_jar']) ==
            (R58['INSTALLER_SHA'], STOCK['FFD_SHA256'], expected, args.probe_sha256),
            'Forge installer, original FFD 1.7.1, production JAR or sidecar SHA-256 disagrees with the pin')
    verify_probe(paths['probe_jar'])
    with ZipFile(paths['port_jar']) as jar:
        require(not any(name.startswith((PROBE, R58['PROBE'], R58['SHOVEL_PROBE'])) for name in jar.namelist()),
                'Expected a separate production JAR without a mining sidecar')
        sword = jar.read(R58['REGISTRY'] + '$WaxedSword.class')
        has_override = b'func_179218_a' in sword
        require(b'func_150893_a' in sword and has_override == (args.mode == 'fixed')
                and (not has_override or b'field_72995_K' in sword), 'SRG waxed sword bytecode disagrees with intended role')
    return paths, shared, pins


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join(desktop.splitlines()), re.MULTILINE)
    return type(code) is int and code != 259 and exits == [str(code)]


def run(args):
    paths, shared, pins = preflight(args)
    if args.preflight_only:
        print(f'INPUTS_READY_NOT_LAUNCHED ({args.mode}): ' + json.dumps(pins, sort_keys=True))
        return 0
    require(os.name == 'nt' and args.receipt_name and re.fullmatch(r'waxed-sword-[a-z0-9-]{2,80}\.json', args.receipt_name),
            'Use Windows and a fresh --receipt-name waxed-sword-*.json')
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    require(not output.exists() and not output.is_symlink(), f'Receipt already exists: {output}')
    root, identity = SLOT['reserve_runtime'](shared)
    receipt = dict(probe='waxed-sword-harvest', mode=args.mode, nonce=uuid4().hex, sha256=pins, runtime=str(root),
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
    require(receipt['probe'] == 'waxed-sword-harvest' and receipt['mode'] == mode and receipt['passed'] is True
            and receipt['error'] is None and receipt['save_verified'] is True and receipt['launch_attempted'] is True
            and receipt['child_exit_confirmed'] is True and child_exited(receipt['exit_code'], receipt['desktop_witness'])
            and receipt['exit_code'] == 0 and receipt['runtime_policy'] == 'discard_after_receipt'
            and receipt['forge'] == STOCK['FORGE'] and receipt['ffd_file'] == STOCK['FFD_FILE_ID']
            and (receipt['sha256']['installer'], receipt['sha256']['ffd_jar'], receipt['sha256']['port_jar'], receipt['sha256']['probe_jar']) ==
            (R58['INSTALLER_SHA'], STOCK['FFD_SHA256'], port_sha, probe_sha)
            and receipt['witness_sha256'] == hashlib.sha256(raw).hexdigest(), 'Unverified private exit, save, input or action hash')
    observed = parse_witness(raw, receipt['nonce'], mode, allow_v1_archive=mode == 'control' and probe_sha == V1_SHA)
    require(receipt['witness'] == observed, 'Receipt summary disagrees with raw TSV')
    return observed


def replay(args):
    path = args.receipt.resolve(strict=True)
    require(not path.is_relative_to((VALIDATION / 'run').resolve()), 'Use an archived cold receipt outside the runtime tree')
    port_sha = port_digest(args)
    observed = verify_receipt(json.loads(path.read_text(encoding='utf-8')), args.mode, port_sha, args.probe_sha256)
    print(f'COLD_REPLAY_PASS ({args.mode}): ' + json.dumps(observed, sort_keys=True))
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
    runner.add_argument('--port-jar', type=Path, default=VALIDATION / 'inputs/resourcefulbees-1.12.2-r60-48e333dd.jar')
    runner.add_argument('--probe-jar', type=Path, required=True)
    runner.add_argument('--receipt-name')
    runner.add_argument('--preflight-only', action='store_true')
    reader.add_argument('receipt', type=Path)
    for cmd in (runner, reader):
        cmd.add_argument('--mode', choices=('control', 'fixed'), required=True)
        cmd.add_argument('--port-sha256', type=digest)
        cmd.add_argument('--probe-sha256', type=digest, required=True)
    args = cli.parse_args()
    try:
        return {'build': build, 'run': run, 'replay': replay}[args.command](args)
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
