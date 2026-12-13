#!/usr/bin/env python3
"""Run or independently verify a pre-registered Forge 2859 Normal Overworld/Plains nest census."""
import argparse
from collections import deque
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

import contract as c

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
STOCK, SLOT, FILE_SHA = (HEADLESS[name] for name in ('STOCK', 'SLOT', 'sha'))
ROOT = HERE.parents[1]
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldbee'
PREFIX = PACKAGE.replace('.', '/') + '/'
RB = 'com/teamresourceful/resourcefulbees/'
PORT = 'resourcefulbees-port.jar'
FFD = STOCK['FFD_FILE']
AGENT = PACKAGE + '.launch.NativeNestAgent'
TWEAKER = PACKAGE + '.launch.OpenWorldBeeTweaker'
WORLD = 'open-world-plains'
TIMEOUT = 900
WORLD_INVENTORY_LIMIT = 64  # Includes the world root; breadth first to retain other shallow findings.
WORLD_INVENTORY_DEPTH = 4
WORLD_INVENTORY_NAME_LIMIT = 240
PINNED_ENGINE = {key: HEADLESS[name] for key, name in
                 (('forge', 'FORGE_SHA'), ('vanilla_server', 'SERVER_SHA'), ('ffd', 'FFD_SHA'))}
RECEIPT_FIELDS = ('schema', 'run_id', 'status', 'jvm_exit', 'child_exit_confirmed', 'inputs_sha256', 'input_abi_sha256',
                  'runtime', 'files', 'world_files', 'counts', 'error')
SUFFIXES = {'protocol': '.protocol.json', 'plan': '.plan.json', 'witness': '.witness.json',
            'log': '.forge.log', 'manifest': '.manifest.json'}


def require(ok, message):
    c.require(ok, message)


def outputs(receipt):
    return {name: receipt.with_suffix(suffix) for name, suffix in SUFFIXES.items()}


def check_port_entries(release, expected_port_sha):
    names = release.namelist()
    require(not any(n.startswith(('xy177/', PREFIX)) for n in names), 'Production bundled FFD or this probe')
    abi = {}
    for filename, expected in c.release_abi(expected_port_sha).items():
        entry = filename if filename == c.VILLAGE_TEMPLATE else RB + filename
        require(names.count(entry) == 1, f'Expected exactly one release entry: {entry}')
        actual = c.sha(release.read(entry))
        require(actual == expected, f'Unreviewed release {filename}: {actual}; expected {expected}')
        abi[filename] = actual
    return abi


def check_jars(port_jar, probe_jar, expected_port_sha=None):
    c.release_abi(expected_port_sha)
    with port_jar.open('rb') as stream:
        digest = sha256()
        for block in iter(lambda: stream.read(1 << 20), b''):
            digest.update(block)
        port_sha = digest.hexdigest()
        c.validate_release(port_sha, expected_port_sha)
        stream.seek(0)
        with ZipFile(stream) as release:
            abi = check_port_entries(release, expected_port_sha)
    with ZipFile(probe_jar) as probe:
        require(probe.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '').replace('\n ', '')
                .splitlines().count('Premain-Class: ' + AGENT) == 1, 'Missing passive agent entrypoint')
        probe.getinfo(TWEAKER.replace('.', '/') + '.class')
        agent = probe.read(AGENT.replace('.', '/') + '.class')
        require(all(n.endswith('/') or n.startswith(('META-INF/', PREFIX)) for n in probe.namelist())
                and not any(n.startswith(('META-INF/services/', 'META-INF/versions/')) for n in probe.namelist()),
                'Expected a standalone probe, not an extra mod or shaded engine')
        main = probe.read(PREFIX + 'OpenWorldBeeProbe.class')
        trace = probe.read(PREFIX + 'NestTrace.class')
        require(b'func_186025_d' in main and b'func_177419_t' in trace and b'func_186035_j' in trace,
                'Use openWorldBeeSrgProbeJar, not the mapped development probe')
        if expected_port_sha is not None:
            require(all(symbol in main for symbol in (b'write_provenance', b'rb.openWorldBee.expectedRbClassSha',
                                                      b'rb.openWorldBee.expectedTerrainClassSha', b'rb$plainsNestTrace$'))
                    and b'verifyTerrain' in agent and b'func_180501_a' in agent,
                    'Rebuild openWorldBeeSrgProbeJar with the R56 native write provenance')
    return port_sha, abi


def check_multiseed_probe(probe, world_seed):
    """Reject the old pilot-only SRG before any non-pilot launch or slot reservation."""
    if world_seed == c.WORLD_SEED:
        return
    with ZipFile(probe) as jar:
        main = jar.read(PREFIX + 'OpenWorldBeeProbe.class')
        plan = jar.read(PREFIX + 'SurveyPlan.class')
        require(b'rb.openWorldBee.seed' in main and b'bindProtocol' in main and c.protocol_pin(world_seed).encode('ascii') in plan,
                'This SRG probe predates the requested Plains seed pin; rebuild openWorldBeeSrgProbeJar')


def require_port_selection(world_seed, expected_port_sha):
    c.release_abi(expected_port_sha)
    require(world_seed == c.WORLD_SEED or expected_port_sha is not None,
            'A non-pilot Plains census requires the frozen R56 --expected-port-sha256')


def preflight(args):
    require_port_selection(args.world_seed, args.expected_port_sha256)
    scratch = args.scratch.resolve(strict=True)
    canonical = (ROOT.parent.parent / 'work/forge-validation/run').resolve(strict=True)
    require(scratch == canonical and scratch.is_dir(), f'Use the existing shared slot parent: {canonical}')
    for attr in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, attr).resolve(strict=True)
        require(not path.is_relative_to(scratch) and (path.is_dir() if attr == 'gradle_home' else path.is_file()),
                f'Invalid {attr}; inputs must be outside the slot: {path}')
        setattr(args, attr, path)
    protocol = c.protocol_bytes(args.world_seed)
    STOCK['pinned_ffd'](args.ffd_jar)
    port_sha, abi = check_jars(args.port_jar, args.probe_jar, args.expected_port_sha256)
    check_multiseed_probe(args.probe_jar, args.world_seed)
    classpath = HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)
    artifacts = {'rb': port_sha, 'forge': FILE_SHA(classpath[1]), 'vanilla_server': FILE_SHA(classpath[2]),
                 'ffd': FILE_SHA(args.ffd_jar)}
    paths = {'rb': args.port_jar, 'forge': classpath[1], 'vanilla_server': classpath[2], 'ffd': args.ffd_jar, 'probe': args.probe_jar}
    return scratch, protocol, abi, classpath, paths, artifacts


def audit_world(profile, observed):
    require(not any((profile / name).exists() or (profile / name).is_symlink()
                    for name in ('eula.txt', 'server.properties', 'saves')), 'Unexpected normal server startup or save')
    world = profile / WORLD
    seen = {}
    pending = [world]
    while pending:
        path = pending.pop()
        info = path.lstat()
        name = path.relative_to(world).as_posix()
        require(not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
                f'Unexpected reparse point in world: {name}')
        if stat.S_ISDIR(info.st_mode):
            if name in ('data/functions', 'data/advancements'):
                # Both stock managers mkdir their lookup directories on reload. LootTableManager does not.
                require(next(path.iterdir(), None) is None, f'Unexpected content in world directory: {name}')
                continue
            require(name in ('.', 'data', 'playerdata', 'structures', 'region'), f'Unexpected world directory: {name}')
            pending.extend(path.iterdir())
        elif stat.S_ISREG(info.st_mode) and name == 'session.lock':
            with path.open('rb') as lock:
                raw = lock.read(9)
            require(len(raw) == 8 and int.from_bytes(raw, 'big', signed=True) > 0, 'Invalid Anvil session lock')
            seen[name] = c.sha(raw)
        elif stat.S_ISREG(info.st_mode) and observed and name.startswith('region/'):
            with path.open('rb') as source:
                header = source.read(len(c.EMPTY_REGION_HEADER) + 1)
            require(c.valid_empty_region(name.removeprefix('region/'), header),
                    f'{name}: expected the canonical two-sector zero lookup header (no saved world/chunk data)')
            seen[name] = c.sha(header)
        else:
            raise ValueError(f'Unexpected world file: {name}')
    require('session.lock' in seen, 'Missing fresh Anvil session lock')
    return seen


def world_entry_type(info):
    if stat.S_ISLNK(info.st_mode):
        return 'symlink'
    if getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        return 'reparse_point'
    if stat.S_ISDIR(info.st_mode):
        return 'directory'
    return 'file' if stat.S_ISREG(info.st_mode) else 'other'


def world_failure_inventory(profile):
    """Bounded names and types only, after confirmed exit; never follow links or read file contents."""
    world = profile / WORLD
    inventory = {'entries': [], 'truncated': False}
    try:
        if world_entry_type(profile.lstat()) != 'directory':
            return dict(inventory, root='profile_not_a_plain_directory')
        kind = world_entry_type(world.lstat())
    except FileNotFoundError:
        return dict(inventory, root='missing')
    except OSError:
        return dict(inventory, root='unreadable')
    entries = inventory['entries']
    root = {'path': '.', 'type': kind}
    entries.append(root)
    pending = deque([(world, 0, root)]) if kind == 'directory' else deque()
    while pending:
        directory, depth, row = pending.popleft()
        if depth >= WORLD_INVENTORY_DEPTH:
            inventory['truncated'] = True
            continue
        try:
            with os.scandir(directory) as children:
                for child in children:
                    if len(entries) == WORLD_INVENTORY_LIMIT:
                        inventory['truncated'] = True
                        return inventory
                    path = Path(child.path)
                    name = path.relative_to(world).as_posix()
                    if len(name) > WORLD_INVENTORY_NAME_LIMIT:
                        name = name[:WORLD_INVENTORY_NAME_LIMIT - 3] + '...'
                        inventory['truncated'] = True
                    try:
                        kind = world_entry_type(child.stat(follow_symlinks=False))
                    except OSError:
                        kind = 'unreadable'
                    entry = {'path': name, 'type': kind}
                    entries.append(entry)
                    if kind == 'directory':
                        pending.append((path, depth + 1, entry))
        except OSError:
            row['listing'] = 'unreadable'
    return inventory


def launch(args, slot, profile, classpath, run_id, state):
    tmp, home = slot / 'tmp', slot / 'home'
    tmp.mkdir()
    home.mkdir()
    (home / 'appdata').mkdir()
    (home / 'localappdata').mkdir()
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home / 'appdata'), LOCALAPPDATA=str(home / 'localappdata'))
    basics = [str(args.java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([*basics, '-version'], cwd=profile, env=env, capture_output=True, timeout=20)
    require(version.returncode == 0 and b'version "1.8.' in version.stderr, 'Use the offline JDK 8 executable')
    release_pins = c.release_abi(args.expected_port_sha256)
    trace_args = [] if args.expected_port_sha256 is None else [
        f'-Drb.openWorldBee.expectedRbClassSha={release_pins[c.GENERATOR_CLASS]}',
        f'-Drb.openWorldBee.expectedTerrainClassSha={release_pins[c.TERRAIN_CLASS]}',
    ]
    cmd = [*basics, '-Xmx2048m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
           '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
           '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
           f'-Dlog4j.configurationFile={(HERE / "log4j2.xml").as_uri()}', f'-Drb.openWorldBee.id={run_id}',
           f'-Drb.openWorldBee.protocolSha={c.protocol_pin(args.world_seed)}', f'-Drb.openWorldBee.seed={args.world_seed}',
           *trace_args, f'-javaagent:{args.probe_jar}',
           '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER,
           '--gameDir', str(profile)]
    with (slot / 'forge.log').open('xb') as log:
        state['launch_attempted'] = True
        # Popen as a context manager does an unbounded wait on __exit__. Never let that
        # defeat the timeout/recovery policy when termination itself cannot be confirmed.
        child = subprocess.Popen(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        try:
            return child.wait(timeout=TIMEOUT)
        finally:
            try:
                if child.poll() is None:
                    child.kill()
                    child.wait(timeout=30)
            finally:
                code = child.poll()
                state['child_exit_confirmed'] = code is not None
                state['jvm_exit'] = code


def encoded(value):
    return (json.dumps(value, indent=2, sort_keys=True, ensure_ascii=False) + '\n').encode('utf-8')


def write_new(path, data):
    with path.open('xb') as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())


def require_regular(path):
    info = path.lstat()
    require(stat.S_ISREG(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
            f'Evidence must be a regular non-reparse file: {path}')
    return info


def evidence(source, published):
    info = require_regular(source)
    return dict(name=published.name, sha256=FILE_SHA(source), bytes=info.st_size)


def read_capture(plan_path, witness_path, log_path, run_id, protocol_sha=c.PROTOCOL_SHA, *, current_release=False):
    for path in (plan_path, witness_path, log_path):
        require_regular(path)
    raw_plan, raw_witness = plan_path.read_bytes(), witness_path.read_bytes()
    plan, witness = c.load(raw_plan), c.load(raw_witness)
    log = log_path.read_text(encoding='utf-8', errors='replace')
    status, rows, counts = c.validate_capture(plan, witness, log, plan_sha=c.sha(raw_plan), run_id=run_id,
                                              protocol_sha=protocol_sha, current_release=current_release)
    return plan, witness, status, rows, counts


def run(args):
    world_seed = args.world_seed
    current_release = args.expected_port_sha256 is not None
    protocol_sha = c.protocol_pin(world_seed)
    scratch, protocol, abi, classpath, input_paths, artifacts = preflight(args)
    c.equal(c.sha(protocol), protocol_sha, 'staged Plains protocol pin')
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    require(receipts.is_dir(), 'Use the existing sibling receipts directory')
    receipt = receipts / args.receipt_name
    durable = outputs(receipt)
    for path in (receipt, *durable.values()):
        require(not path.exists() and not path.is_symlink(), f'Output already exists: {path}')

    run_id = str(uuid4())
    inputs = dict(artifacts, probe=FILE_SHA(args.probe_jar), protocol=protocol_sha)
    slot, identity = SLOT['reserve_runtime'](scratch)
    profile = slot / 'profile'
    files = {'protocol': profile / 'open-world.protocol.json', 'plan': profile / 'open-world.plan.json',
             'witness': profile / 'open-world.witness.json', 'log': slot / 'forge.log'}
    proof = dict(schema=c.R56_RECEIPT_SCHEMA if current_release else c.RECEIPT_SCHEMA,
                 run_id=run_id, world_seed=world_seed, status='FAIL', jvm_exit=None, child_exit_confirmed=False,
                 inputs_sha256=inputs, input_abi_sha256=abi, runtime=None, files={}, world_files=None, counts=None, error=None)
    state = dict(launch_attempted=False, child_exit_confirmed=False, jvm_exit=None)
    validated = None
    published = False
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            write_new(files['protocol'], protocol)
            staged = {'rb': STOCK['stage'](args.port_jar, mods, PORT),
                      'ffd': STOCK['stage'](args.ffd_jar, mods, FFD, reuse_input=True)}
            require({path.name for path in mods.iterdir()} == {PORT, FFD}, 'Only the pinned FFD and port are allowed')
            require(all(FILE_SHA(path) == inputs[key] for key, path in {**input_paths, **staged}.items()), 'Inputs changed during staging')
            print(f'Running Plains census for seed {world_seed}: {files["log"]}', flush=True)
            exit_code = launch(args, slot, profile, classpath, run_id, state)
            require(exit_code == 0 and state['child_exit_confirmed'], f'Pilot JVM failed or was not confirmed exited ({exit_code})')
            require(all(FILE_SHA(path) == inputs[key] for key, path in input_paths.items())
                    and all(FILE_SHA(path) == inputs[key] for key, path in staged.items())
                    and FILE_SHA(files['protocol']) == protocol_sha, 'Pinned inputs changed during the run')
            plan, witness, status, rows, counts = read_capture(files['plan'], files['witness'], files['log'], run_id, protocol_sha,
                                                               current_release=current_release)
            proof['world_files'] = audit_world(profile, status == 'OBSERVED')
            proof['counts'] = counts
            proof['status'] = status
            validated = (plan, witness, rows, artifacts)
        except (OSError, ValueError, BadZipFile, KeyError, TypeError, subprocess.SubprocessError, KeyboardInterrupt) as exc:
            proof['error'] = f'{type(exc).__name__}: {exc}'
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
        proof['jvm_exit'], proof['child_exit_confirmed'] = state['jvm_exit'], state['child_exit_confirmed']
        if safe:
            if proof['error']:
                try:
                    require_regular(files['witness'])
                    detail = c.load(files['witness'].read_bytes())
                    if isinstance(detail, dict) and isinstance(detail.get('error'), str):
                        proof['error'] += f'; JVM: {detail["error"]}'
                except (OSError, ValueError):
                    pass
            for name, source in files.items():
                if source.exists() or source.is_symlink():
                    proof['files'][name] = evidence(source, durable[name])
        else:
            # Keep the unconfirmed child's entire slot without reading/hashing/linking mutable files.
            # Publish only a newly written standalone failure receipt to the sibling directory.
            require(validated is None and proof['status'] == 'FAIL', 'Unconfirmed JVM cannot carry validated evidence')
            write_new(receipt, encoded(proof))
            print(f'FAIL: {receipt}\n{proof["error"]}', flush=True)
            return 1
        draft_manifest = slot / 'manifest.json'
        receipt_raw = encoded(proof)
        if validated:
            plan, witness, rows, artifacts = validated
            try:
                write_new(draft_manifest, encoded(c.manifest(plan, witness, rows, artifacts, c.sha(receipt_raw))))
            except (OSError, ValueError, KeyError, TypeError) as exc:
                proof.update(status='FAIL', error=f'Normalization rejected: {exc}')
                validated = None
                receipt_raw = encoded(proof)
        if proof['error'] is not None and state['child_exit_confirmed']:
            inventory = world_failure_inventory(profile)
            proof['error'] += '; world inventory (metadata only): ' + json.dumps(inventory, separators=(',', ':'))
            receipt_raw = encoded(proof)
        draft_receipt = slot / 'receipt.json'
        write_new(draft_receipt, receipt_raw)
        for name in proof['files']:
            durable[name].hardlink_to(files[name])
        receipt.hardlink_to(draft_receipt)
        if validated:
            durable['manifest'].hardlink_to(draft_manifest)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'{proof["status"]}: {receipt}', flush=True)
    if proof['error']:
        print(proof['error'], flush=True)
    return 1 if proof['status'] == 'FAIL' else 0


def verify(receipt, expected_pin=c.PROTOCOL_SHA, expected_port_sha=None):
    world_seed = c.seed_for_pin(expected_pin)
    require_port_selection(world_seed, expected_port_sha)
    current_release = expected_port_sha is not None
    require_regular(receipt)
    receipt = receipt.resolve(strict=True)
    raw = receipt.read_bytes()
    proof = c.load(raw)
    # Only the legacy pilot can omit the separate seed and R56 write-provenance contract.
    c.fields(proof, RECEIPT_FIELDS + (('world_seed',) if current_release or 'world_seed' in proof else ()), 'receipt')
    c.equal(proof.get('world_seed', c.WORLD_SEED), world_seed, 'receipt seed for the requested protocol')
    c.equal(proof['schema'], c.R56_RECEIPT_SCHEMA if current_release else c.RECEIPT_SCHEMA, 'receipt.schema')
    require(proof['error'] is None and proof['child_exit_confirmed'] is True and type(proof['jvm_exit']) is int
            and proof['jvm_exit'] == 0, 'No completed successful pilot to verify')
    paths = outputs(receipt)
    c.fields(proof['files'], ('protocol', 'plan', 'witness', 'log'), 'sidecar links')
    for name, linked in proof['files'].items():
        c.fields(linked, ('name', 'sha256', 'bytes'), f'{name} file link')
        require(linked == evidence(paths[name], paths[name]), f'Published {name} does not match receipt')
    c.fields(proof['inputs_sha256'], ('rb', 'forge', 'vanilla_server', 'ffd', 'probe', 'protocol'), 'inputs')
    require(proof['inputs_sha256']['protocol'] == expected_pin and paths['protocol'].read_bytes() == c.protocol_bytes(world_seed),
            'Wrong common protocol bytes for the requested seed/SHA')
    c.validate_release(proof['inputs_sha256']['rb'], expected_port_sha)
    c.equal(proof['input_abi_sha256'], c.release_abi(expected_port_sha), 'receipt attribution ABI')
    c.digest(proof['inputs_sha256']['probe'], 'SRG probe digest')
    c.fields(proof['runtime'], ('path', 'policy'), 'slot audit')
    slot = proof['runtime']['path']
    require(isinstance(slot, str) and Path(slot).is_absolute() and Path(slot).name == SLOT['SLOT']
            and proof['runtime']['policy'] == 'discard_after_receipt', 'Receipt did not use the managed disposable slot')
    for name, expected in PINNED_ENGINE.items():
        c.equal(proof['inputs_sha256'][name], expected, f'input {name} pin')
    artifacts = {k: v for k, v in proof['inputs_sha256'].items() if k not in ('probe', 'protocol')}
    plan, witness, status, rows, counts = read_capture(paths['plan'], paths['witness'], paths['log'], proof['run_id'], expected_pin,
                                                       current_release=current_release)
    c.equal(proof['status'], status, 'receipt status')
    c.equal(proof['counts'], counts, 'receipt totals')
    world_files = proof['world_files']
    require(isinstance(world_files, dict) and 'session.lock' in world_files, 'Missing no-save audit')
    c.digest(world_files['session.lock'], 'session.lock digest')
    for name in world_files.keys() - {'session.lock'}:
        require(status == 'OBSERVED' and name.startswith('region/')
                and c.valid_empty_region(name.removeprefix('region/'), c.EMPTY_REGION_HEADER)
                and world_files[name] == c.sha(c.EMPTY_REGION_HEADER), 'Unexpected recorded region/write footprint')
    # Exact reserialization also prevents bool/int coercion in the normalized manifest.
    require_regular(paths['manifest'])
    c.equal(paths['manifest'].read_bytes(), encoded(c.manifest(plan, witness, rows, artifacts, c.sha(raw))), 'normalized manifest bytes')
    print(f'Verified {status}, seed={world_seed}, protocol={expected_pin}: {paths["manifest"]} (not a parity verdict)', flush=True)
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    cli = sub.add_parser('run', help='Reserve the existing shared slot and run a single Java 8 census')
    for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
        cli.add_argument('--' + name, type=Path, required=True)
    cli.add_argument('--receipt-name', required=True, type=HEADLESS['receipt_name'])
    cli.add_argument('--world-seed', type=int, help='pre-registered seed; supply with --expected-protocol-sha256')
    audit = sub.add_parser('verify', help='Offline evidence/manifest revalidation; does not reserve the slot')
    audit.add_argument('--receipt', type=Path, required=True)
    for mode in (cli, audit):
        mode.add_argument('--expected-protocol-sha256', type=str.lower, help='pre-registered SHA-256; required for a non-pilot seed')
        mode.add_argument('--expected-port-sha256', type=str.lower, choices=(c.R56_PORT_SHA,),
                          help='frozen R56 production SHA-256; required for all R56 and non-pilot runs/replays')
    args = parser.parse_args(argv)
    expected = args.expected_protocol_sha256
    if expected is not None and expected not in c.INPUT['PROTOCOL_PINS'].values():
        parser.error('--expected-protocol-sha256 must be a pre-registered Plains SHA-256')
    if args.command == 'run':
        if (args.world_seed is None) != (expected is None):
            parser.error('--world-seed and --expected-protocol-sha256 must be supplied together')
        if args.world_seed is None:
            args.world_seed = c.WORLD_SEED
        elif c.INPUT['PROTOCOL_PINS'].get(args.world_seed) != expected:
            parser.error('--world-seed does not match --expected-protocol-sha256')
    try:
        pin = expected or c.PROTOCOL_SHA
        require_port_selection(args.world_seed if args.command == 'run' else c.seed_for_pin(pin), args.expected_port_sha256)
        return run(args) if args.command == 'run' else verify(args.receipt, pin, args.expected_port_sha256)
    except (OSError, ValueError, BadZipFile, KeyError, TypeError, StopIteration) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    raise SystemExit(main())
