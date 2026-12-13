#!/usr/bin/env python3
"""Check loose RB bee pack continuation or R64 fire placement in the existing Forge slot."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from hashlib import sha256
from uuid import UUID, uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
STOCK, SLOT, SHA = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.loosebeespawn'
PREFIX = PACKAGE.replace('.', '/') + '/'
TWEAKER = PACKAGE + '.launch.LooseBeeSpawnTweaker'
PORT_NAME = 'resourcefulbees-port.jar'
WORLD = 'loose-bee-spawn-fixture'
# NetherGeneration.create saves this FFD mode marker before constructing a new modern generator.
WORLD_INIT_FILES = {'session.lock', 'data/ffd_nether_generation.dat'}
REPORT = 'loose-bee-spawn.json'
SEED = 0x4e455354
FIRE_MODE = 'fire-placement'
R64_SHA = 'c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622'
FIRE_CASES = (  # id, substrate, feet, head, east, real CheckSpawn verdict
    ('dry', 'netherrack', 'air', 'air', 'air', 'ALLOW'),
    ('fire-feet', 'netherrack', 'fire', 'air', 'air', 'DENY'),
    ('fire-head', 'netherrack', 'air', 'fire', 'air', 'DENY'),
    ('soul-fire-feet', 'soul_sand', 'farmers_future_delight:soul_fire', 'air', 'air', 'DENY'),
    ('fire-east', 'netherrack', 'air', 'air', 'fire', 'ALLOW'),
    ('torch-feet', 'netherrack', 'torch', 'air', 'air', 'ALLOW'),
)
NATIVE = {'MONSTER', 'CREATURE', 'AMBIENT', 'WATER_CREATURE'}
WARPED = 'farmers_future_delight:warped_forest'
NEIGHBORS = tuple('farmers_future_delight:' + b for b in ('nether_wastes', 'crimson_forest', 'soul_sand_valley', 'basalt_deltas'))
PINS = {'ffd_1.7.1_9983436': STOCK['FFD_SHA256'], 'forge': HEADLESS['FORGE_SHA'],
        'minecraft_server': HEADLESS['SERVER_SHA']}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def preflight(args):
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing external Forge validation run directory')
    for attr in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, attr).resolve(strict=True)
        require(not path.is_relative_to(scratch), f'{attr} must be outside the slot tree')
        setattr(args, attr, path)
    require(args.java.is_file() and args.gradle_home.is_dir(), 'Expected a Java 8 executable and a local Gradle cache')
    STOCK['pinned_ffd'](args.ffd_jar)
    with ZipFile(args.port_jar) as port, ZipFile(args.probe_jar) as probe:
        require(not any(n.startswith(('xy177/', PREFIX)) for n in port.namelist()), 'Release bundles FFD or this probe')
        port.getinfo('com/teamresourceful/resourcefulbees/worldgen/BeeNaturalSpawns.class')
        entity = port.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        gate = probe.read(PREFIX + 'LooseBeeSpawnProbe.class')
        require(b'func_70636_d' in entity and b'func_175732_a' in gate,
                'Use the reobfuscated release and looseBeeSpawnSrgProbeJar, not development artifacts')
        if args.mode == FIRE_MODE:
            require(all(marker in gate for marker in (b'firePlacement', b'canEntitySpawn', b'func_180495_p')),
                    'Use the newly reobfuscated fire-placement probe, not the R15 archive or a mapped JAR')
        probe.getinfo(PREFIX + 'LooseBeeSpawnMain.class')
        probe.getinfo(TWEAKER.replace('.', '/') + '.class')
        require(all(n.startswith(('META-INF/', PREFIX)) or n.endswith('/') for n in probe.namelist()),
                'Probe JAR must contain only this launcher/witness')
    return scratch, HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)


def validate_witness(report, mode, run_id):
    require(isinstance(report, dict), 'Missing fresh JVM witness')
    require(report.get('status') == 'PASS' and report.get('run_id') == run_id and report.get('mode') == mode,
            f'{mode}: missing fresh matching PASS: {report.get("error", "no error in witness")}')
    require(report.get('forge') == '14.23.5.2859' and report.get('ffd') == '1.7.1:9983436'
            and report.get('port') == PORT_NAME and isinstance(report.get('jvm'), str) and '@' in report['jvm'],
            'Wrong runtime identity')
    require(all(type(report.get(k)) is int and report[k] == v for k, v in
                (('seed', SEED), ('dimension', -1), ('world_time', 0)))
            and report.get('map_features') is False and report.get('no_entities') is True, 'Wrong fixture world or mode')
    if mode == FIRE_MODE:
        validate_fire_rows(report)
        return
    require(report.get('warped_biome') == WARPED and report.get('neighbor_biome') in NEIGHBORS,
            'Expected a real warped/non-warped FFD biome edge')
    a, b = (report.get(k) for k in ('warped_pos', 'neighbor_pos'))
    for pos in (a, b):
        require(isinstance(pos, list) and len(pos) == 3 and all(type(v) is int for v in pos)
                and abs(pos[0]) <= 512 and pos[1] in (32, 64, 96) and abs(pos[2]) <= 512 and pos[2] % 8 == 0,
                'Missing or invalid fixed scan coordinates')
    require(a[1:] == b[1:] and abs(a[0] - b[0]) == 1, 'Witness positions must be horizontally adjacent')
    for control in ('same_biome', 'distinct_gold_rows', 'identity_copies_rejected', 'warped_fungus_blocked_in_neighbor',
                    'native_lists_unchanged', 'loaded_chunks_unchanged'):
        require(report.get(control) is True, f'Failed or absent {control}')
    for direction in ('gold_warped_to_neighbor', 'gold_neighbor_to_warped'):
        require(report.get(direction) is (mode == 'candidate'), f'{mode}: wrong or absent {direction}')
    for key in ('native_warped', 'native_neighbor'):
        table = report.get(key)
        require(isinstance(table, dict) and table.keys() == NATIVE and table['MONSTER'], f'Missing native rows: {key}')
        require(all(isinstance(rows, list) and all(isinstance(row, str) and
                    re.fullmatch(r'[\w.$]+:-?\d+:-?\d+:-?\d+', row) for row in rows) for rows in table.values()),
                f'Malformed ordered native rows: {key}')


def validate_fire_rows(report):
    require(report.get('fixture') == 'single-loaded-simulated-nether-chunk'
            and report.get('generator') == 'xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether'
            and report.get('species') == 'resourcefulbees:gold_bee'
            and report.get('simulated_chunk_removed') is True and report.get('spawner_control') == 'DEFAULT',
            'Wrong fire fixture, registered bee, chunk cleanup or spawner control')
    rows = report.get('fire_placement')
    require(isinstance(rows, list) and len(rows) == len(FIRE_CASES), 'Expected all six ordered placement cases')
    for i, (row, case) in enumerate(zip(rows, FIRE_CASES)):
        name, *cells, verdict = case
        blocks = [cell if ':' in cell else 'minecraft:' + cell for cell in cells]
        require(isinstance(row, dict) and row.get('case') == name and row.get('biome') in (WARPED, *NEIGHBORS)
                and row.get('pos') == [4 + 4 * (i % 3), 65, 4 + 4 * (i // 3)]
                and all(type(coord) is int for coord in row['pos'])
                and [row.get(k) for k in ('substrate', 'feet', 'head', 'east')] == blocks
                and all(row.get(k) is True for k in ('loaded', 'supported', 'on_ground', 'collision_free'))
                and row.get('event') == verdict, f'Invalid geometry, native precheck or CheckSpawn verdict: {name}')


def validate_fire_receipt(proof, probe_sha):
    require(isinstance(proof, dict) and type(proof.get('schema')) is int and proof['schema'] == 1
            and proof.get('status') == 'PASS' and proof.get('mode') == FIRE_MODE
            and proof.get('launch_attempted') is True and proof.get('child_exit_confirmed') is True
            and type(proof.get('jvm_exit')) is int and proof['jvm_exit'] == 0 and proof.get('no_saved_world') is True
            and 'error' not in proof and 'against_baseline' not in proof, 'Expected a completed R64 fire-placement run')
    require(proof.get('inputs_sha256') == dict(PINS, release=R64_SHA, srg_probe=probe_sha), 'Wrong R64 artifacts')
    require(proof.get('fixture_initialization_files') == sorted(WORLD_INIT_FILES), 'Unexpected fixture world files')
    runtime = proof.get('runtime')
    require(isinstance(runtime, dict) and runtime.get('policy') == 'discard_after_receipt'
            and isinstance(runtime.get('path'), str)
            and runtime['path'].replace('\\', '/').endswith('/' + SLOT['SLOT']), 'Wrong shared runtime slot or exit policy')
    run_id = proof.get('run_id')
    require(isinstance(run_id, str) and str(UUID(run_id)) == run_id, 'Missing or invalid run UUID')
    witness = proof.get('witness')
    validate_witness(witness, FIRE_MODE, run_id)
    require('error' not in witness and re.fullmatch(r'[1-9][0-9]*@[^@\r\n]+@[1-9][0-9]*', witness['jvm']),
            'Missing Java PID/start time or unexpected failure marker')


def read_fire_receipt(path, receipt_sha, probe_sha):
    data = path.read_bytes()
    require(sha256(data).hexdigest() == receipt_sha, 'Wrong recorded fire receipt SHA-256')
    validate_fire_receipt(json.loads(data), probe_sha)


def read_baseline(path, hashes):
    baseline = json.loads(path.read_text(encoding='utf-8'))
    require(isinstance(baseline, dict) and baseline.get('schema') == 1 and baseline.get('status') == 'PASS'
            and baseline.get('mode') == 'baseline' and baseline.get('launch_attempted') is True
            and baseline.get('child_exit_confirmed') is True and type(baseline.get('jvm_exit')) is int
            and baseline['jvm_exit'] == 0 and baseline.get('no_saved_world') is True, 'Expected a completed baseline receipt')
    run_id = baseline.get('run_id')
    require(isinstance(run_id, str) and str(UUID(run_id)) == run_id, 'Missing or invalid baseline run id')
    actual = baseline.get('inputs_sha256')
    require(isinstance(actual, dict) and actual.keys() == hashes.keys() and
            all(actual.get(key) == digest for key, digest in hashes.items() if key != 'release'),
            'Baseline must use this exact probe, Forge, Minecraft server and FFD')
    require(isinstance(actual.get('release'), str) and re.fullmatch(r'[0-9a-f]{64}', actual['release'])
            and actual['release'] != hashes['release'], 'Baseline must use a different release JAR')
    validate_witness(baseline.get('witness'), 'baseline', run_id)
    return baseline


def validate_world_files(files):
    unexpected = set(files) - WORLD_INIT_FILES
    require(not unexpected, f'Fixture unexpectedly wrote world data: {sorted(unexpected)}')


def compare_pair(baseline, witness):
    before = baseline['witness']
    require(before['run_id'] != witness['run_id'] and before['jvm'] != witness['jvm'], 'Expected independent JVMs')
    for key in ('seed', 'warped_pos', 'neighbor_pos', 'warped_biome', 'neighbor_biome', 'native_warped', 'native_neighbor'):
        require(before[key] == witness[key], f'A/B mismatch: {key} (native row order is significant)')


def run(args):
    scratch, classpath = preflight(args)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    failed_log = receipt.with_suffix('.failed.log')
    for path in (receipt, failed_log):
        require(not path.exists() and not path.is_symlink(), f'Output already exists: {path}; use a new --receipt-name')
    hashes = dict(PINS, release=SHA(args.port_jar), srg_probe=SHA(args.probe_jar))
    if args.mode == FIRE_MODE:
        require(hashes['release'] == R64_SHA and hashes['srg_probe'] == args.probe_sha256,
                'Fire placement is pinned to the R64 release and the supplied SRG probe SHA-256')
    baseline = read_baseline(args.baseline_receipt, hashes) if args.baseline_receipt else None
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    run_id = str(uuid4())
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    proof = {'schema': 1, 'status': 'FAIL', 'mode': args.mode, 'run_id': run_id, 'inputs_sha256': hashes,
             'jvm_exit': None, 'witness': None}
    if baseline:
        proof['against_baseline'] = {'path': str(args.baseline_receipt.resolve()), 'run_id': baseline['run_id'],
                                      'release_sha256': baseline['inputs_sha256']['release']}
    published = False
    log = slot / 'forge.log'
    try:
        try:
            profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            port = STOCK['stage'](args.port_jar, mods, PORT_NAME)
            ffd = STOCK['stage'](args.ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True)
            staged = {port: hashes['release'], ffd: PINS['ffd_1.7.1_9983436'], args.probe_jar: hashes['srg_probe']}
            require(all(SHA(path) == digest for path, digest in staged.items()), 'Staged runtime JAR changed')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home), HOME=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            config = HERE / 'log4j2-headless.xml'
            cmd = [str(args.java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                   '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
                   '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
                   f'-Dlog4j.configurationFile={config.as_uri()}', f'-Drb.looseBeeSpawn.id={run_id}',
                   f'-Drb.looseBeeSpawn.mode={args.mode}', '-cp', os.pathsep.join(map(str, classpath)),
                   'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
            print(f'{args.mode}: {log}', flush=True)
            try:
                proof['jvm_exit'] = HEADLESS['launch'](args.java, cmd, profile, env, log, state)
            finally:
                path = profile / REPORT
                if path.is_file():
                    proof['witness'] = json.loads(path.read_text(encoding='utf-8'))
            report = proof['witness']
            require(state['child_exit_confirmed'] and proof['jvm_exit'] == 0,
                    f'JVM failed or exit unconfirmed ({proof["jvm_exit"]}); see witness and log')
            require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')),
                    'Unexpected standard dedicated server files')
            world = profile / WORLD
            proof['fixture_initialization_files'] = sorted(p.relative_to(world).as_posix()
                                                           for p in world.rglob('*') if p.is_file())
            validate_world_files(proof['fixture_initialization_files'])
            proof['no_saved_world'] = True
            require(all(SHA(path) == digest for path, digest in staged.items()), 'A runtime JAR changed during the run')
            validate_witness(report, args.mode, run_id)
            if baseline:
                compare_pair(baseline, report)
                proof['native_lists_match_baseline'] = True
            proof['status'] = 'PASS'
        except (OSError, ValueError, BadZipFile, KeyError, TypeError, subprocess.TimeoutExpired, KeyboardInterrupt) as exc:
            proof['error'] = f'{type(exc).__name__}: {exc}'
        proof.update(state, log_tail=SLOT['log_tail'](log, 12000))
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
        if args.mode == FIRE_MODE and proof['status'] == 'PASS':
            try:
                validate_fire_receipt(proof, args.probe_sha256)
            except ValueError as exc:
                proof.update(status='FAIL', error=str(exc))
        if safe and proof['status'] == 'FAIL' and log.is_file():
            failed_log.hardlink_to(log)
            proof['failure_log'] = failed_log.name
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'{proof["status"]}: {receipt}', flush=True)
    if args.mode == FIRE_MODE and proof['status'] == 'PASS':
        print(f'R64 placement 6/6; receipt SHA-256 {SHA(receipt)}', flush=True)
    return 0 if proof['status'] == 'PASS' else 1


def sha_pin(value):
    if not re.fullmatch(r'[0-9a-f]{64}', value):
        raise argparse.ArgumentTypeError('Expected a lowercase SHA-256 pin')
    return value


def check_fire_cli(argv):
    parser = argparse.ArgumentParser(prog='run-release.py check-fire', description='Cold-check an R64 fire-placement receipt.')
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--receipt-sha256', type=sha_pin, required=True)
    parser.add_argument('--probe-sha256', type=sha_pin, required=True)
    args = parser.parse_args(argv)
    try:
        read_fire_receipt(args.receipt, args.receipt_sha256, args.probe_sha256)
    except (OSError, ValueError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')
    print(f'PASS R64 fire placement, 6/6: {args.receipt}')
    return 0


def main():
    if sys.argv[1:2] == ['check-fire']:
        return check_fire_cli(sys.argv[2:])
    parser = argparse.ArgumentParser(description=__doc__, epilog='Use check-fire --help for the no-launch cold check.')
    for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--mode', required=True, choices=('baseline', 'candidate', FIRE_MODE),
                        help='Expected Gold crossing behavior or R64 fire-placement only')
    parser.add_argument('--probe-sha256', type=sha_pin, help='Required previously recorded SRG probe hash in fire-placement mode')
    parser.add_argument('--baseline-receipt', type=Path, help='Candidate only: compare the exact FFD edge and ordered native rows')
    parser.add_argument('--receipt-name', required=True, type=HEADLESS['receipt_name'],
                        help='New .json basename in the existing sibling receipts directory')
    args = parser.parse_args()
    if args.mode == FIRE_MODE and not args.probe_sha256:
        parser.error('--mode fire-placement requires --probe-sha256')
    if args.baseline_receipt and args.mode != 'candidate':
        parser.error('--baseline-receipt requires --mode candidate')
    try:
        return run(args)
    except (OSError, ValueError, BadZipFile, KeyError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    raise SystemExit(main())
