#!/usr/bin/env python3
"""Check, run, or reverify the standalone Forge blind terrain scout."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
VALIDATION = REPO.parent.parent / 'work/forge-validation'
PROTOCOL = HERE.parent / 'reference/protocol.json'
REF = runpy.run_path(str(PROTOCOL.with_name('verify.py')))
F = REF['F']
HEADLESS = runpy.run_path(str(REPO / 'src/sculkSmoke/run-release.py'))
STOCK, SLOT = HEADLESS['STOCK'], HEADLESS['SLOT']
sha, need, read = HEADLESS['sha'], F['need'], REF['read']

PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.terrainforge'
PREFIX = PACKAGE.replace('.', '/') + '/'
PORT = 'resourcefulbees-port.jar'
FFD = STOCK['FFD_FILE']
WORLD = 'blind-plains-scout'
TIMEOUT = 900
LOG_LIMIT = 32 * 1024 * 1024
RECEIPT_SCHEMA = 'rb-forge-open-world-loose-bee-terrain-receipt/v1'
SUFFIXES = {'protocol': '.protocol.json', 'terrain': '.terrain.json', 'log': '.forge.log'}
PINS = dict(forge=REF['FORGE_SHA'], ffd=F['FFD_SHA'], vanilla_server=HEADLESS['SERVER_SHA'], protocol=REF['PROTOCOL_SHA'])
EMPTY_HEADER = bytes(8192)


def outputs(receipt):
    return {name: receipt.with_suffix(suffix) for name, suffix in SUFFIXES.items()}


def regular(path):
    info = path.lstat()
    need(stat.S_ISREG(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
         f'Expected a regular non-reparse file: {path}')
    return info


def check_jars(port, probe):
    with ZipFile(port) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '').replace('\n ', '')
        need('FMLCorePlugin: com.teamresourceful.resourcefulbees.core.HoneyBoatCorePlugin' in manifest.splitlines()
             and not any(n.startswith((PREFIX, 'xy177/', 'net/minecraft/')) for n in jar.namelist()),
             'Expected the standalone production Port JAR')
    with ZipFile(probe) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').lower()
        need(not any(k in manifest for k in ('premain-class:', 'agent-class:', 'fmlcoreplugin:', 'tweakclass:', 'class-path:'))
             and all(n.endswith('/') or n == 'META-INF/MANIFEST.MF' or (n.startswith(PREFIX) and n.endswith('.class'))
                     for n in jar.namelist()), 'Expected only the terrain scout classes, with no agent or embedded mod')
        jar.getinfo(PREFIX + 'launch/TerrainTweaker.class')
        native = jar.read(PREFIX + 'NativeSurface.class')
        boot = jar.read(PREFIX + 'ForgeTerrainScout.class')
        need(all(token in native for token in (b'func_186025_d', b'func_186026_b', b'func_177419_t', b'func_177435_g'))
             and b'func_72835_b' not in boot and b'exitJava' in boot,
             'Expected the SRG sidecar from openWorldLooseBeeTerrainForgeSrgJar')


def preflight(args):
    for key in ('port_sha256', 'probe_sha256'):
        F['digest'](getattr(args, key))
    REF['check_protocol']()
    for key in ('port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, key)
        regular(path)
        path = path.resolve(strict=True)
        need(not path.is_relative_to(VALIDATION / 'run'), 'Use stable inputs outside the slot')
        setattr(args, key, path)
    check_jars(args.port_jar, args.probe_jar)
    classpath = HEADLESS['server_classpath'](args.gradle_home.resolve(strict=True), args.probe_jar)
    paths = dict(rb=args.port_jar, ffd=args.ffd_jar, probe=args.probe_jar, forge=classpath[1],
                 vanilla_server=classpath[2], protocol=PROTOCOL)
    inputs = dict(PINS, rb=args.port_sha256, probe=args.probe_sha256)
    check_inputs(paths, inputs)
    return classpath, paths, inputs


def check_inputs(paths, inputs):
    for key, path in paths.items():
        need(sha(path) == inputs[key], f'{key} input digest mismatch: {path}')


def capture(raw, log, run_id, inputs):
    result = REF['select_anchor'](raw, 'forge')
    need(result['artifacts'] == {key: inputs[key] for key in ('rb', 'forge', 'ffd')}, 'Actual terrain artifacts do not match the launch')
    terrain = REF['decode'](raw, REF['MAX_SCOUT_BYTES'], 'Forge terrain')
    requested = set()
    for row in terrain['candidates']:
        for column in (row['center'], *row['cells']):
            x, _, z = column['pos']
            requested.add((x >> 4, z >> 4))
    expected = [f'BEGIN {run_id} {inputs["protocol"]} {inputs["rb"]} {inputs["probe"]}',
                f'COMPLETE {run_id} {result["scout_sha256"]} {result["candidate_count"]} {len(requested)}']
    events = re.findall(rb'RB12_BLIND_TERRAIN ([^\r\n]*)', log)
    need(events == [event.encode('ascii') for event in expected], 'Absent or inconsistent native terrain completion / footprint')
    regions = {f'region/r.{cx >> 5}.{cz >> 5}.mca' for cx, cz in requested}
    return result, regions


def audit_world(profile, regions):
    for name in ('server.properties', 'eula.txt', 'saves'):
        path = profile / name
        need(not path.exists() and not path.is_symlink(), f'Unexpected normal server startup or save: {name}')
    world = profile / WORLD
    seen = {}
    pending = [world]
    while pending:
        path = pending.pop()
        info = path.lstat()
        name = path.relative_to(world).as_posix()
        need(not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
             f'Unexpected reparse point in scout world: {name}')
        if stat.S_ISDIR(info.st_mode):
            need(name in ('.', 'data', 'data/functions', 'data/advancements', 'region', 'playerdata', 'structures'),
                 f'Unexpected scout world directory: {name}')
            if name in ('data/functions', 'data/advancements', 'playerdata', 'structures'):
                need(next(path.iterdir(), None) is None, f'Unexpected contents in {name}')
            else:
                pending.extend(path.iterdir())
        elif stat.S_ISREG(info.st_mode) and name == 'session.lock':
            raw = read(path, 8)
            need(len(raw) == 8 and int.from_bytes(raw, 'big', signed=True) > 0, 'Invalid new-world session lock')
            seen[name] = REF['sha'](raw)
        elif stat.S_ISREG(info.st_mode) and name in regions:
            # Stock Anvil may create an empty two-sector lookup header while checking for disk input.
            raw = read(path, len(EMPTY_HEADER))
            need(raw == EMPTY_HEADER, f'{name}: expected the empty Anvil lookup header')
            seen[name] = REF['sha'](raw)
        else:
            raise ValueError(f'Unexpected scout world entry: {name}')
    need('session.lock' in seen, 'Missing new-world session lock')
    return seen


def launch(java, profile, slot, classpath, run_id, inputs, state):
    tmp, home = slot / 'tmp', slot / 'home'
    for directory in (tmp, home, home / 'appdata', home / 'localappdata'):
        directory.mkdir()
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home / 'appdata'), LOCALAPPDATA=str(home / 'localappdata'))
    basics = [str(java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([*basics, '-version'], cwd=profile, env=env, capture_output=True, timeout=20)
    need(version.returncode == 0 and b'version "1.8.' in version.stderr, 'Use Java 8')
    logging = (REPO / 'src/openWorldBeeSmoke/log4j2.xml').as_uri()
    cmd = [*basics, '-Xmx2048m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
           '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
           '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Dlog4j.configurationFile={logging}',
           f'-Drb.forgeTerrain.id={run_id}', f'-Drb.forgeTerrain.portSha={inputs["rb"]}',
           f'-Drb.forgeTerrain.probeSha={inputs["probe"]}', '-cp', os.pathsep.join(map(str, classpath)),
           'net.minecraft.launchwrapper.Launch', '--tweakClass', PACKAGE + '.launch.TerrainTweaker', '--gameDir', str(profile)]
    with (slot / 'forge.log').open('xb') as log:
        state['attempted'] = True
        child = subprocess.Popen(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        try:
            child.wait(timeout=TIMEOUT)
        finally:
            try:
                if child.poll() is None:
                    child.kill()
                    child.wait(timeout=30)
            finally:
                state['exit'] = child.poll()
                state['confirmed'] = state['exit'] is not None


def write_new(path, data):
    with path.open('xb') as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())


def evidence(source, published):
    return dict(name=published.name, bytes=regular(source).st_size, sha256=sha(source))


def run(args, classpath, paths, inputs):
    java = args.java.resolve(strict=True)
    regular(java)
    scratch = VALIDATION / 'run'
    receipts = SLOT['receipt_directory'](scratch, None)
    need(scratch.resolve(strict=True) == scratch and receipts == VALIDATION / 'receipts' and receipts.is_dir()
         and not java.is_relative_to(scratch), 'Use the existing validation root and Java outside the shared slot')
    receipt = receipts / args.receipt_name
    durable = outputs(receipt)
    for path in (receipt, *durable.values()):
        need(not path.exists() and not path.is_symlink(), f'Output already exists: {path}')
    slot, identity = SLOT['reserve_runtime'](scratch)
    profile = slot / 'profile'
    files = dict(protocol=profile / 'blind-terrain.protocol.json', terrain=profile / 'blind-terrain.terrain.json', log=slot / 'forge.log')
    run_id = str(uuid4())
    proof = dict(schema=RECEIPT_SCHEMA, run_id=run_id, status='FAIL', inputs_sha256=inputs,
                 files={}, world_files=None, selection=None, error=None)
    state = dict(attempted=False, confirmed=False, exit=None)
    published = False
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            write_new(files['protocol'], read(PROTOCOL, 8192))
            staged = dict(rb=STOCK['stage'](args.port_jar, mods, PORT), ffd=STOCK['stage'](args.ffd_jar, mods, FFD),
                          protocol=files['protocol'])
            check_inputs(staged, inputs)
            print(f'Forge blind terrain scout {run_id} | {files["log"]}', flush=True)
            launch(java, profile, slot, classpath, run_id, inputs, state)
            need(state['confirmed'] and state['exit'] == 0, f'Scout JVM exit {state["exit"]}')
            check_inputs(paths, inputs)
            check_inputs(staged, inputs)
            for name in ('terrain', 'log'):
                regular(files[name])
            log = read(files['log'], LOG_LIMIT)
            need(len(log) <= LOG_LIMIT, 'Scout log exceeded the evidence budget')
            result, regions = capture(read(files['terrain'], REF['MAX_SCOUT_BYTES']), log, run_id, inputs)
            world = audit_world(profile, regions)
            proof.update(status=result['status'], world_files=world, selection=result)
        except (OSError, KeyError, ValueError, BadZipFile, RecursionError, subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        safe = not state['attempted'] or state['confirmed']
        proof.update(jvm_exit=state['exit'], child_exit_confirmed=state['confirmed'],
                     runtime=dict(path=str(slot), policy='discard_after_receipt' if safe else 'retain_unconfirmed_jvm'))
        if safe:
            for name, source in files.items():
                if (name != 'terrain' or proof['status'] != 'FAIL') and source.exists():
                    proof['files'][name] = evidence(source, durable[name])
            draft = slot / 'receipt.json'
            write_new(draft, REF['encode'](proof))
            for name in proof['files']:
                durable[name].hardlink_to(files[name])
            receipt.hardlink_to(draft)
            published = True
        else:
            write_new(receipt, REF['encode'](proof))
    finally:
        if published:
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unconfirmed or unpublished slot: {slot}', flush=True)
    print(f'{proof["status"]}: {receipt}', flush=True)
    if proof['error']:
        print(proof['error'], flush=True)
    return int(proof['status'] == 'FAIL')


def verify(receipt):
    regular(receipt)
    p = REF['decode'](read(receipt, 8192), 8192, 'receipt')
    F['fields'](p, 'schema run_id status inputs_sha256 files world_files selection error jvm_exit child_exit_confirmed runtime'.split(), 'receipt')
    need(p['schema'] == RECEIPT_SCHEMA and p['error'] is None and p['child_exit_confirmed'] is True
         and type(p['jvm_exit']) is int and p['jvm_exit'] == 0, 'Expected a completed and audited terrain receipt')
    F['canonical_uuid'](p['run_id'])
    need(p['runtime'] == dict(path=str(VALIDATION / 'run' / SLOT['SLOT']), policy='discard_after_receipt'), 'Unexpected slot provenance')
    inputs = p['inputs_sha256']
    F['fields'](inputs, (*PINS, 'rb', 'probe'), 'inputs')
    need(all(inputs[k] == expected for k, expected in PINS.items()), 'Terrain receipt input pins differ')
    F['digest'](inputs['probe'])
    paths = outputs(receipt)
    F['fields'](p['files'], tuple(paths), 'published sidecars')
    for name, path in paths.items():
        need(evidence(path, path) == p['files'][name], f'Changed archived {name}')
    need(sha(paths['protocol']) == PINS['protocol'], 'Archived protocol bytes changed')
    log = read(paths['log'], LOG_LIMIT)
    need(len(log) <= LOG_LIMIT, 'Scout log exceeded the evidence budget')
    result, regions = capture(read(paths['terrain'], REF['MAX_SCOUT_BYTES']), log, p['run_id'], inputs)
    files = p['world_files']
    need(isinstance(files, dict) and 'session.lock' in files and set(files) <= regions | {'session.lock'}, 'Invalid world audit')
    F['digest'](files['session.lock'])
    need(all(digest == REF['sha'](EMPTY_HEADER) for name, digest in files.items() if name != 'session.lock'), 'Invalid region audit')
    need(result == p['selection'] and result['status'] == p['status'], 'Archived selection mismatch')
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    children = parser.add_subparsers(dest='mode', required=True)
    for mode in ('check', 'run'):
        cmd = children.add_parser(mode)
        for key in ('gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
            cmd.add_argument('--' + key, type=Path, required=True)
        for key in ('port-sha256', 'probe-sha256'):
            cmd.add_argument('--' + key, required=True)
        if mode == 'run':
            cmd.add_argument('--java', type=Path, required=True)
            cmd.add_argument('--receipt-name', type=HEADLESS['receipt_name'], required=True)
    children.add_parser('verify').add_argument('--receipt', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        if args.mode == 'verify':
            result = verify(args.receipt)
        else:
            classpath, paths, inputs = preflight(args)
            if args.mode == 'run':
                return run(args, classpath, paths, inputs)
            result = dict(status='INPUTS_CHECKED_NOT_OBSERVED', inputs=inputs, paths={k: str(v) for k, v in paths.items()})
        print(json.dumps(result, indent=2))
        return 0
    except (OSError, KeyError, ValueError, BadZipFile, RecursionError) as error:
        parser.exit(2, f'Forge terrain rejected: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
