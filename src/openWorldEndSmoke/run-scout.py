#!/usr/bin/env python3
"""Launch the Forge End blind scout only with the main window's shared-slot lease."""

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

import scout_contract as c

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
STOCK, SLOT, SHA = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
LOG_CONFIG = (HERE / '../naturalNestSmoke/log4j2-headless.xml').resolve()
WORLD = 'open-world-end-scout'
PORT = 'resourcefulbees-port.jar'
FFD = STOCK['FFD_FILE']
LIMITS = {'protocol': 8192, 'witness': 32768, 'raw': 4 * 1024 * 1024, 'log': 16 * 1024 * 1024}


def reparse(info):
    return bool(getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def regular(path):
    info = path.lstat()
    c.require(stat.S_ISREG(info.st_mode) and not reparse(info), f'Expected a regular evidence file: {path}')


def read(path, limit):
    regular(path)
    with path.open('rb') as stream:
        data = stream.read(limit + 1)
    c.require(len(data) <= limit, f'Evidence exceeds its size cap: {path}')
    return data


def pins(protocol):
    forge = protocol['inputs']['forge']
    return {'forge_installer': forge['installer_sha256'], 'forge_universal': HEADLESS['FORGE_SHA'],
            'vanilla_server': HEADLESS['SERVER_SHA'], 'ffd': forge['ffd_sha256']}


def preflight(args, protocol):
    expected = VALIDATION / 'run'
    scratch = args.scratch.resolve(strict=True)
    c.require(expected.resolve(strict=True) == expected and scratch == expected and scratch.is_dir(),
              f'Use exactly the existing shared slot parent {expected}')
    for field in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, field).resolve(strict=True)
        c.require(not path.is_relative_to(scratch) and (path.is_dir() if field == 'gradle_home' else path.is_file()),
                  f'Invalid {field} input: {path}')
        setattr(args, field, path)
    c.require(len({args.port_jar, args.probe_jar, args.ffd_jar}) == 3, 'Use separate port, probe and FFD JARs')
    c.check_probe(args.probe_jar, seeded=args.protocol is not None)
    with ZipFile(args.port_jar) as port:
        c.require(not any(path.startswith(('xy177/', c.PREFIX)) for path in port.namelist()), 'Production bundles FFD or the sidecar')
        bee = port.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        c.require(b'func_70636_d' in bee, 'Expected the reobfuscated production port JAR')
    cp = HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)
    inputs = {'port': args.port_jar, 'probe': args.probe_jar, 'ffd': args.ffd_jar, 'forge_universal': cp[1],
              'vanilla_server': cp[2], 'forge_installer': VALIDATION / 'inputs/forge-installer.jar'}
    hashes = {name: SHA(path) for name, path in inputs.items()}
    c.require(all(hashes.get(name) == digest for name, digest in pins(protocol).items()), 'Wrong pinned Forge, vanilla server, installer or FFD')
    return scratch, cp, inputs, hashes


def outputs_for(receipt):
    return {key: receipt.with_suffix(suffix) for key, suffix in (
        ('protocol', '.protocol.json'), ('witness', '.witness.json'), ('raw', '.raw.json'), ('log', '.forge.log'))}


def verify_footprint(audit, census=False):
    c.require(set(audit) == {'directories', 'session_lock_hex'} | ({'empty_region_headers'} if census else set())
              and type(audit['directories']) is list,
              'Missing fresh world footprint')
    directories = audit['directories']
    allowed = {'DIM1', 'DIM1/data', 'data', 'data/advancements', 'data/functions', 'playerdata'}
    if census:
        allowed.add('DIM1/region')
        regions = audit['empty_region_headers']
        allowed_regions = {f'DIM1/region/r.{x}.{z}.mca' for x in (-1, 0) for z in (-1, 0)}
        c.require(type(regions) is list and regions == sorted(set(regions)) and set(regions) <= allowed_regions,
                  'Unexpected End region cache headers')
    c.require(directories == sorted(set(directories)) and {'DIM1', 'data', 'playerdata'} <= set(directories)
              and set(directories) <= allowed, f'Unexpected native world directories: {directories}')
    lock = audit['session_lock_hex']
    c.require(type(lock) is str and re.fullmatch(r'[0-9a-f]{16}', lock) and int(lock, 16) > 0, 'Invalid native session.lock bytes')


def audit_world(root, census=False):
    directories, stack, files = [], [root], []
    while stack:
        directory = stack.pop()
        info = directory.lstat()
        c.require(stat.S_ISDIR(info.st_mode) and not reparse(info), f'Unexpected world directory: {directory}')
        for path in directory.iterdir():
            info = path.lstat()
            c.require(not reparse(info) and not path.is_symlink(), f'Redirected world path: {path}')
            if stat.S_ISDIR(info.st_mode):
                directories.append(path.relative_to(root).as_posix())
                stack.append(path)
            else:
                regular(path)
                files.append(path.relative_to(root).as_posix())
    c.require('session.lock' in files, 'Missing native session.lock')
    files.remove('session.lock')
    audit = {'directories': sorted(directories), 'session_lock_hex': read(root / 'session.lock', 8).hex()}
    if census:
        c.require(all(re.fullmatch(r'DIM1/region/r\.(?:-1|0)\.(?:-1|0)\.mca', name) for name in files),
                  f'Unexpected saved world data: {files}')
        c.require(all(read(root / name, 8192) == bytes(8192) for name in files), 'Nonempty End region file')
        audit['empty_region_headers'] = sorted(files)
    else:
        c.require(not files, f'Unexpected saved world data: {files}')
    verify_footprint(audit, census)
    return audit


def launch(java, slot, profile, cp, run_id, log_path, state, census=False, *, protocol_sha=None):
    tmp, home = slot / 'tmp', slot / 'home'
    tmp.mkdir()
    home.mkdir()
    env = {k: value for k, value in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TEMP=str(tmp), TMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home), LOCALAPPDATA=str(home))
    vm = [str(java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([*vm, '-version'], cwd=profile, env=env, capture_output=True, timeout=20)
    c.require(version.returncode == 0 and b'version "1.8.' in version.stderr, 'Use the cached JDK 8')
    command = [*vm, '-Xmx1536m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Dlog4j.configurationFile={LOG_CONFIG.as_uri()}',
               f'-Drb.endScout.id={run_id}', *(['-Drb.endScout.census=true'] if census else []),
               *([f'-Drb.endScout.protocolSha={protocol_sha}'] if protocol_sha is not None else []),
               f'-javaagent:{cp[0]}', '-cp', os.pathsep.join(map(str, cp)),
               'net.minecraft.launchwrapper.Launch', '--tweakClass', c.TWEAKER, '--gameDir', str(profile)]
    with log_path.open('xb') as log:
        child = subprocess.Popen(command, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        state.update(launch_attempted=True, jvm_pid=child.pid)
        try:
            print(f'End scout JVM PID {child.pid}', flush=True)
            child.wait(timeout=240)
        finally:
            try:
                if child.poll() is None:
                    child.kill()
                    child.wait(timeout=30)
            finally:
                state.update(jvm_exit=child.returncode, child_exit_confirmed=child.returncode is not None)


def verify_receipt(receipt, *, protocol_sha=c.PROTOCOL_SHA):
    data = read(receipt, 65536)
    proof = c.parse(data)
    census = proof['scope'] == 'central_end_census'
    c.require(proof['schema'] == c.RECEIPT_SCHEMA and (census or proof['scope'] == 'scout_only_no_census')
              and proof['status'] in {'SCOUTED', 'OBSERVED', 'UNAVAILABLE'}
              and proof['launch_attempted'] is True and proof['child_exit_confirmed'] is True and c.same(proof['jvm_exit'], 0)
              and type(proof['jvm_pid']) is int and proof['jvm_pid'] > 0 and proof['error'] is None
              and proof['runtime']['policy'] == 'discard_after_receipt'
              and Path(proof['runtime']['path']).name == 'rb-active-instance', 'Not a completed End scout receipt')
    c.require(proof['protocol_sha256'] == protocol_sha, 'Receipt protocol SHA-256 does not match the expected pin')
    outputs = outputs_for(receipt)
    c.require(set(proof['files']) == set(outputs), 'Incomplete End archive')
    inputs = {}
    for name, path in outputs.items():
        inputs[name] = read(path, LIMITS[name])
        c.require(proof['files'][name] == {'file': path.name, 'sha256': c.sha(inputs[name])}, f'Archived {name} differs')
    protocol = c.validate_protocol(inputs['protocol'], protocol_sha)
    fixed = pins(protocol)
    artifacts = proof['inputs_sha256']
    c.require(set(artifacts) == set(fixed) | {'probe', 'port'}
              and all(artifacts[k] == digest for k, digest in fixed.items())
              and all(re.fullmatch(r'[0-9a-f]{64}', value) for value in artifacts.values()), 'Wrong archived input pins')
    witness = c.parse(inputs['witness'])
    status, summary = c.validate_capture(protocol, proof['run_id'], witness, inputs['raw'], inputs['log'], census,
                                         protocol_sha=protocol_sha)
    verify_footprint(proof['world_footprint'], status == 'OBSERVED')
    c.require((status, summary, witness.get('reason')) == (proof['status'], proof['scout'], proof.get('reason')),
              'Receipt disagrees with the archived End scout')
    print(json.dumps({'status': status, 'scope': proof['scope'], 'scout': summary, 'receipt_sha256': c.sha(data)}, indent=2))
    return 0


def run(args):
    protocol_sha = args.expected_protocol_sha256 or c.PROTOCOL_SHA
    protocol_raw = c.protocol_bytes() if args.protocol is None else read(args.protocol, LIMITS['protocol'])
    protocol = c.validate_protocol(protocol_raw, protocol_sha)
    scratch, cp, inputs, hashes = preflight(args, protocol)
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    c.require(receipts == VALIDATION / 'receipts' and receipts.is_dir() and not reparse(receipts.lstat()), 'Use the canonical receipts directory')
    receipt = receipts / args.receipt_name
    outputs = outputs_for(receipt)
    for path in (receipt, *outputs.values()):
        c.require(not path.exists() and not path.is_symlink(), f'Evidence already exists, use a new receipt name: {path}')
    slot, identity = SLOT['reserve_runtime'](scratch)
    run_id = str(uuid4())
    profile = slot / 'profile'
    files = {'protocol': profile / 'end-scout.protocol.json', 'witness': profile / 'end-scout.witness.json',
             'raw': profile / 'end-scout.raw.json', 'log': slot / 'forge.log'}
    state = dict(launch_attempted=False, child_exit_confirmed=False, jvm_pid=None, jvm_exit=None)
    scope = 'central_end_census' if args.census else 'scout_only_no_census'
    proof = {'schema': c.RECEIPT_SCHEMA, 'scope': scope, 'status': 'FAIL', 'run_id': run_id,
             'protocol_sha256': protocol_sha, 'inputs_sha256': hashes, 'scout': None, 'world_footprint': None,
             'files': {}, 'error': None}
    published = False
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            with files['protocol'].open('xb') as output:
                output.write(protocol_raw)
            staged = {STOCK['stage'](args.port_jar, mods, PORT): hashes['port'],
                      STOCK['stage'](args.ffd_jar, mods, FFD, reuse_input=True): hashes['ffd']}
            c.require(all(SHA(path) == digest for path, digest in staged.items()), 'Wrong staged mod bytes')
            print(f'START End scout {run_id} at {slot}', flush=True)
            launch(args.java, slot, profile, cp, run_id, files['log'], state, args.census,
                   protocol_sha=args.expected_protocol_sha256)
            c.require(state['child_exit_confirmed'] and state['jvm_exit'] == 0, f'End scout JVM exit {state["jvm_exit"]}')
            c.require(all(SHA(path) == hashes[key] for key, path in inputs.items())
                      and all(SHA(path) == digest for path, digest in staged.items())
                      and read(files['protocol'], LIMITS['protocol']) == protocol_raw, 'Inputs changed during the run')
            c.require(not any((profile / name).exists() or (profile / name).is_symlink()
                              for name in ('saves', 'eula.txt', 'server.properties')), 'Unexpected normal server startup')
            witness = c.parse(read(files['witness'], LIMITS['witness']))
            status, summary = c.validate_capture(protocol, run_id, witness, read(files['raw'], LIMITS['raw']),
                                                 read(files['log'], LIMITS['log']), args.census, protocol_sha=protocol_sha)
            proof.update(world_footprint=audit_world(profile / WORLD, status == 'OBSERVED'), status=status, scout=summary)
            if 'reason' in witness:
                proof['reason'] = witness['reason']
        except (OSError, ValueError, KeyError, TypeError, AttributeError, BadZipFile, subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof.update(state, runtime={'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'})
        if safe:
            for key, path in files.items():
                if path.exists() or path.is_symlink():
                    regular(path)
                    outputs[key].hardlink_to(path)
                    proof['files'][key] = {'file': outputs[key].name, 'sha256': SHA(outputs[key])}
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'END {proof["status"]} JVM exit {state["jvm_exit"]}: {receipt}', flush=True)
    return 1 if proof['status'] == 'FAIL' else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    flags = ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch')
    for flag in flags:
        parser.add_argument('--' + flag, type=Path)
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'])
    parser.add_argument('--census', action='store_true', help='populate and read every target in the fresh central frame')
    parser.add_argument('--verify-receipt', type=Path, help='Replay an archived scout without accessing the runtime slot')
    parser.add_argument('--protocol', type=Path, help='pre-frozen protocol file for a launch (only world_seed may differ)')
    parser.add_argument('--expected-protocol-sha256', help='external lowercase SHA-256 pin for an optional launch or archived protocol')
    args = parser.parse_args()
    provided = [getattr(args, flag.replace('-', '_')) is not None for flag in (*flags, 'receipt-name')]
    expected_sha = args.expected_protocol_sha256
    if expected_sha is not None and not re.fullmatch(r'[0-9a-f]{64}', expected_sha):
        parser.error('--expected-protocol-sha256 must be 64 lowercase hexadecimal characters')
    if args.verify_receipt is not None and (args.census or any(provided) or args.protocol is not None):
        parser.error('--verify-receipt uses the archived protocol and accepts only an optional expected SHA')
    if args.verify_receipt is None and ((args.protocol is None) != (expected_sha is None)):
        parser.error('A launch requires --protocol and --expected-protocol-sha256 together')
    if args.verify_receipt is None and not all(provided):
        parser.error('A launch requires ' + ' '.join('--' + flag for flag in (*flags, 'receipt-name')))
    try:
        if args.verify_receipt is not None:
            return verify_receipt(args.verify_receipt, protocol_sha=expected_sha or c.PROTOCOL_SHA)
        return run(args)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, BadZipFile) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
