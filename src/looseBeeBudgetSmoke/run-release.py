#!/usr/bin/env python3
"""Run the standalone loose-bee live budget matrix in the existing, exclusively owned Forge slot."""
import argparse
import json
import os
from pathlib import Path
import runpy
import stat
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

from contract import MATRIX, PROBE_SCOPE, WORLD_FILES, equal, require, validate_witness
from production_contract import PRODUCTION_MATRIX, PRODUCTION_SCOPE, validate_production_witness
from native_cap_contract import NATIVE_CAP_MATRIX, NATIVE_CAP_SCOPE, validate_native_cap_witness

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
STOCK, SLOT, SHA = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.loosebeebudget'
PREFIX = PACKAGE.replace('.', '/') + '/'
AGENT = PACKAGE + '.launch.BudgetAgent'
TWEAKER = PACKAGE + '.launch.BudgetTweaker'
PORT = 'resourcefulbees-port.jar'
WORLD = 'loose-bee-budget-fixture'
LOOKUP_REGION = 'region/r.0.-1.mca'
EMPTY_REGION_HEADER = bytes(2 * 4096)
OBSERVATIONS = 'loose-bee-budget.json'
PINS = {'ffd_1.7.1_9983436': STOCK['FFD_SHA256'], 'forge': HEADLESS['FORGE_SHA'],
        'minecraft_server': HEADLESS['SERVER_SHA']}


def verify_jars(port, probe, *, production=False, native_cap=False):
    with ZipFile(port) as release, ZipFile(probe) as witness:
        require(not any(n.startswith(('xy177/', PREFIX)) for n in release.namelist()),
                'Release bundles FFD or the diagnostic')
        release.getinfo('com/teamresourceful/resourcefulbees/worldgen/BeeNaturalSpawns.class')
        if production or native_cap:
            require(all('com/teamresourceful/resourcefulbees/' + name + '.class' in release.namelist() for name in
                        ('core/LooseBeeSpawnerTransformer', 'worldgen/LooseBeeSpawnHooks')),
                    'Production mode requires the spawner transformer and hooks in the release')
            require(b'localGate' in witness.read(PREFIX + 'launch/BudgetAgent.class'),
                    'Production mode requires the rebuilt SRG probe')
        rb_class = release.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        fixture = witness.read(PREFIX + 'BudgetFixture.class')
        require(b'func_70636_d' in rb_class and b'func_77192_a' in fixture,
                'Use the SRG release and looseBeeBudgetSrgProbeJar, not MCP development artifacts')
        for name in (AGENT, TWEAKER, PACKAGE + '.BudgetMain', PACKAGE + '.BudgetTrace'):
            witness.getinfo(name.replace('.', '/') + '.class')
        if native_cap:
            require(all(PREFIX + name in witness.namelist() for name in
                        ('NativeCapFixture.class', 'NativeCapFixture$Capture.class'))
                    and b'func_77192_a' in witness.read(PREFIX + 'NativeCapFixture.class')
                    and b'rb.looseBeeBudget.nativeCap' in witness.read(PREFIX + 'BudgetTrace.class'),
                    'Native cap mode requires the rebuilt cap-only SRG probe')
        manifest = witness.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n', '\n').replace('\n ', '')
        require(f'Premain-Class: {AGENT}' in manifest.splitlines(), 'Missing probe-only Java agent manifest')
        require(all(n.startswith(('META-INF/', PREFIX)) or n.endswith('/') for n in witness.namelist()),
                'Probe JAR must contain only probe Java classes/metadata')


def preflight(args):
    run = args.scratch.resolve(strict=True)
    require(run.is_dir() and run.name == 'run' and not any((p / '.git').exists() for p in (run, *run.parents)),
            'Use the existing external Forge validation run directory')
    for attr in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, attr).resolve(strict=True)
        require(not path.is_relative_to(run), f'{attr} must not reside in the slot tree')
        require(path.is_dir() if attr == 'gradle_home' else path.is_file(), f'Invalid {attr} path: {path}')
        setattr(args, attr, path)
    STOCK['pinned_ffd'](args.ffd_jar)
    verify_jars(args.port_jar, args.probe_jar, production=args.production, native_cap=args.native_cap)
    return run, HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)


def java_command(java, probe, classpath, profile, home, tmp, run_id, *, production=False, native_cap=False):
    mode = ['-Drb.looseBeeBudget.production=true'] if production or native_cap else []
    if native_cap:
        mode.append('-Drb.looseBeeBudget.nativeCap=true')
    return [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
            '-Dfml.noVersionCheck=true', '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1',
            '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Duser.home={home}',
            f'-Djava.io.tmpdir={tmp}', f'-Dlog4j.configurationFile={(HERE / "log4j2.xml").as_uri()}',
            f'-Drb.looseBeeBudget.id={run_id}', *mode, f'-javaagent:{probe}', '-cp', os.pathsep.join(map(str, classpath)),
            'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]


def audit_profile(profile):
    require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties', 'saves')),
            'Unexpected standard server startup or save')
    world = profile / WORLD
    region = world / LOOKUP_REGION
    files = []
    pending = [world]
    while pending:
        path = pending.pop()
        info = path.lstat()
        name = path.relative_to(world).as_posix()
        require(not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
                f'Unexpected reparse point in fixture world: {name}')
        if stat.S_ISDIR(info.st_mode) and path != region:
            pending.extend(path.iterdir())
        else:
            require(stat.S_ISREG(info.st_mode), f'Expected a regular fixture file: {name}')
            files.append(name)
    files.sort()
    equal([name for name in files if name != LOOKUP_REGION], WORLD_FILES,
          'Unexpected fixture files other than the session lock, FFD marker and optional lookup region')
    if LOOKUP_REGION in files:
        # RegionFileCache's read path initializes two zero sectors before testing for a chunk.
        with region.open('rb') as source:
            require(source.read(len(EMPTY_REGION_HEADER) + 1) == EMPTY_REGION_HEADER,
                    f'{LOOKUP_REGION}: expected exactly 8192 zero bytes (empty Anvil header, no chunk sectors)')
    return files


def run(args):
    scratch, classpath = preflight(args)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    permanent_log = receipt.with_suffix('.forge.log')
    for path in (receipt, permanent_log):
        require(not path.exists() and not path.is_symlink(), f'Output already exists: {path}')
    receipts.mkdir(exist_ok=True)
    run_id = str(uuid4())
    hashes = dict(PINS, release=SHA(args.port_jar), srg_probe=SHA(args.probe_jar))
    if args.expected_port_sha256 is not None:
        equal(hashes['release'], args.expected_port_sha256, 'Frozen SRG production JAR SHA-256')
    if args.native_cap:
        matrix, scope, validate = NATIVE_CAP_MATRIX, NATIVE_CAP_SCOPE, validate_native_cap_witness
    else:
        matrix, scope, validate = (PRODUCTION_MATRIX, PRODUCTION_SCOPE, validate_production_witness) if args.production else (
            MATRIX, PROBE_SCOPE, validate_witness)
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = dict(launch_attempted=False, child_exit_confirmed=False)
    proof = dict(schema=1, scope=scope, status='FAIL', run_id=run_id, inputs_sha256=hashes,
                 jvm_exit=None, witness=None)
    log = slot / 'forge.log'
    published = False
    try:
        try:
            profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            (profile / 'budget-matrix.json').write_text(json.dumps(matrix, indent=2), encoding='utf-8')
            port = STOCK['stage'](args.port_jar, mods, PORT)
            ffd = STOCK['stage'](args.ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True)
            staged = {port: hashes['release'], ffd: hashes['ffd_1.7.1_9983436'], args.probe_jar: hashes['srg_probe']}
            proof['ffd_input_linked'] = ffd.samefile(args.ffd_jar)
            require(all(SHA(path) == digest for path, digest in staged.items()), 'Staged runtime JAR changed')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home), HOME=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            cmd = java_command(args.java, args.probe_jar, classpath, profile, home, tmp, run_id,
                               production=args.production, native_cap=args.native_cap)
            print(f'Running controlled Forge/FFD budget witness ({scope}): {log}', flush=True)
            try:
                proof['jvm_exit'] = HEADLESS['launch'](args.java, cmd, profile, env, log, state)
            finally:
                observed = profile / OBSERVATIONS
                if observed.is_file():
                    proof['witness'] = json.loads(observed.read_text(encoding='utf-8'))
            require(state['child_exit_confirmed'] and proof['jvm_exit'] == 0,
                    f'JVM failed or exit is unconfirmed ({proof["jvm_exit"]})')
            proof['fixture_initialization_files'] = audit_profile(profile)
            require({p.name for p in mods.iterdir()} == {PORT, STOCK['FFD_FILE']}, 'Unexpected mods staged or generated')
            require(all(SHA(path) == digest for path, digest in staged.items()), 'A runtime JAR changed during the run')
            validate(proof['witness'], run_id)
            proof['status'] = 'PASS'
        except (OSError, ValueError, BadZipFile, KeyError, TypeError, IndexError, subprocess.TimeoutExpired, KeyboardInterrupt) as exc:
            proof['error'] = f'{type(exc).__name__}: {exc}'
        proof.update(state, log_tail=SLOT['log_tail'](log, 12000))
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
        if safe and log.is_file():
            permanent_log.hardlink_to(log)
            proof['log'] = permanent_log.name
            if args.native_cap:
                proof['log_sha256'] = SHA(permanent_log)
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'{proof["status"]}: {receipt}', flush=True)
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
        parser.add_argument('--' + name, type=Path, required=True)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument('--production', action='store_true', help='Run the historical production pack and cap matrix (R25)')
    modes.add_argument('--native-cap', action='store_true', help='Run only the native CREATURE cap comparison and controls (R59)')
    parser.add_argument('--expected-port-sha256', type=str.lower, help='Required release SHA-256 for --native-cap')
    parser.add_argument('--receipt-name', required=True, type=HEADLESS['receipt_name'],
                        help='Fresh .json basename in the existing sibling receipts directory')
    try:
        args = parser.parse_args()
        if args.native_cap and args.expected_port_sha256 is None:
            parser.error('--native-cap requires --expected-port-sha256')
        return run(args)
    except (OSError, ValueError, BadZipFile, KeyError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    raise SystemExit(main())
