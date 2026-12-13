#!/usr/bin/env python3
"""Authorized use only: run the Forge Nether scout, not a census, in the single shared slot."""

import argparse
import json
import os
from pathlib import Path
import runpy
import stat
import subprocess
from uuid import uuid4
from zipfile import BadZipFile

import scout_contract as c
import verify as v


HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
STOCK, SLOT, SHA = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
PORT = 'resourcefulbees-port.jar'
WORLD = 'open-world-nether-scout'
LOG_CONFIG = (HERE / '../naturalNestSmoke/log4j2-headless.xml').resolve()


def preflight(args):
    scratch = args.scratch.resolve(strict=True)
    v.require(scratch == (VALIDATION / 'run').resolve(strict=True) and scratch.is_dir(),
              f'Use the existing shared slot parent at {VALIDATION / "run"}')
    for key in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, key).resolve(strict=True)
        v.require(not path.is_relative_to(scratch) and (path.is_dir() if key == 'gradle_home' else path.is_file()),
                  f'Invalid input {key}: {path}')
        setattr(args, key, path)
    protocol = v.load_protocol()
    protocol_raw = v.PROTOCOL.read_bytes()
    v.require(v.sha(protocol_raw) == v.PROTOCOL_SHA256, 'Frozen protocol changed during preflight')
    STOCK['pinned_ffd'](args.ffd_jar)
    c.check_jar(args.probe_jar)
    cp = HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)
    inputs = dict(rb=args.port_jar, probe=args.probe_jar, ffd=args.ffd_jar, forge=cp[1], vanilla_server=cp[2])
    hashes = {key: SHA(path) for key, path in inputs.items()}
    v.require(hashes['ffd'] == protocol['forge']['ffd_sha256'], 'Fixed FFD input changed')
    return scratch, cp, inputs, hashes, protocol, protocol_raw


def launch(args, slot, profile, cp, run_id, log_path, state):
    tmp, home = slot / 'tmp', slot / 'home'
    tmp.mkdir()
    home.mkdir()
    (home / 'appdata').mkdir()
    (home / 'localappdata').mkdir()
    env = {k: value for k, value in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TEMP=str(tmp), TMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home / 'appdata'), LOCALAPPDATA=str(home / 'localappdata'))
    java = [str(args.java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([*java, '-version'], cwd=profile, env=env, capture_output=True, timeout=20)
    v.require(version.returncode == 0 and b'version "1.8.' in version.stderr, 'Use the offline JDK 8 executable')
    command = [*java, '-Xmx1536m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Dlog4j.configurationFile={LOG_CONFIG.as_uri()}',
               f'-Drb.netherScout.id={run_id}', f'-javaagent:{args.probe_jar}', '-cp', os.pathsep.join(map(str, cp)),
               'net.minecraft.launchwrapper.Launch', '--tweakClass', c.TWEAKER, '--gameDir', str(profile)]
    with log_path.open('xb') as log:
        child = subprocess.Popen(command, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        state['launch_attempted'] = True
        try:
            child.wait(timeout=360)
        finally:
            try:
                if child.poll() is None:
                    child.kill()
                    child.wait(timeout=30)
            finally:
                state['jvm_exit'] = child.returncode
                state['child_exit_confirmed'] = child.returncode is not None


def regular(path):
    info = path.lstat()
    v.require(stat.S_ISREG(info.st_mode) and not v.reparse(info), f'Unexpected scout evidence path: {path}')


def read(path, limit):
    regular(path)
    with path.open('rb') as source:
        raw = source.read(limit + 1)
    v.require(len(raw) <= limit, f'Scout evidence exceeds its bounded size: {path}')
    return raw


def outputs_for(receipt):
    return {key: receipt.with_suffix(suffix) for key, suffix in
            (('protocol', '.protocol.json'), ('witness', '.witness.json'), ('raw', '.raw.json'), ('log', '.forge.log'))}


def bootstrap_evidence(world):
    audit = v.audit_world(world, 'scout')
    saved = {name: read(world / name, limit) for name, limit in ((v.LOCK, 8), (v.MARKER, v.MARKER_LIMIT))}
    v.require({name: v.sha(data) for name, data in saved.items()} == audit['files_sha256'],
              'Bootstrap bytes changed after footprint audit')
    return {**audit, 'native_bootstrap_hex': {name: data.hex() for name, data in saved.items()}}


def verify_receipt(receipt):
    # Read only durable siblings; never inspect the slot, even on an unconfirmed failure.
    receipt_bytes = read(receipt, 65536)
    proof = json.loads(receipt_bytes)
    v.require(proof['schema'] == 'rb-open-world-forge/nether-scout-receipt-v1'
              and proof['scope'] == 'scout_only_no_census' and proof['protocol_sha256'] == v.PROTOCOL_SHA256,
              'Wrong scout receipt schema/scope/protocol')
    v.require(proof['status'] != 'FAIL', f'Scout failed: {proof.get("error")}')
    v.require(proof['launch_attempted'] is True and proof['child_exit_confirmed'] is True and proof['jvm_exit'] == 0,
              'No confirmed scout exit')
    protocol = v.load_protocol()
    inputs = proof['inputs_sha256']
    v.require(inputs['ffd'] == protocol['forge']['ffd_sha256'] and inputs['forge'] == HEADLESS['FORGE_SHA']
              and inputs['vanilla_server'] == HEADLESS['SERVER_SHA'], 'Wrong fixed runtime input digests')
    outputs = outputs_for(receipt)
    v.require({'protocol', 'witness', 'log'} <= proof['files'].keys() <= outputs.keys(), 'Missing or unexpected scout evidence')
    for key, details in proof['files'].items():
        path = outputs[key]
        regular(path)
        v.require(details == {'file': path.name, 'sha256': SHA(path)}, f'Archived {key} changed')
    v.require(v.sha(read(outputs['protocol'], 16384)) == v.PROTOCOL_SHA256, 'Archived protocol changed')
    witness = json.loads(read(outputs['witness'], 32768))
    raw = read(outputs['raw'], 8 * 1024 * 1024) if 'raw' in proof['files'] else None
    status, summary = c.validate_capture(protocol, proof['run_id'], witness, raw)
    v.require((status, summary) == (proof['status'], proof['scout']) and proof.get('reason') == witness.get('reason'),
              'Receipt does not reproduce its scout status and summary')
    audit = proof['world_footprint']
    if summary is not None:
        raw_boot = {name: bytes.fromhex(value) for name, value in audit['native_bootstrap_hex'].items()}
        v.require(set(raw_boot) == v.REQUIRED and audit['phase'] == 'scout'
                  and audit['engine_marker'] == v.ENGINE and audit['empty_region_headers'] == 0
                  and audit['files_sha256'] == {name: v.sha(raw_bytes) for name, raw_bytes in raw_boot.items()},
                  'Archived allowed footprint mismatch')
        v.verify_lock(raw_boot[v.LOCK])
        v.verify_marker(raw_boot[v.MARKER])
    else:
        v.require(audit is None, 'Unavailable bootstrap cannot carry a footprint attestation')
    print(json.dumps(dict(status=status, scope=proof['scope'], scout=summary, receipt_sha256=v.sha(receipt_bytes)), indent=2))
    return 0


def run(args):
    scratch, cp, inputs, hashes, protocol, protocol_raw = preflight(args)
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    receipt = receipts / args.receipt_name
    outputs = outputs_for(receipt)
    for path in (receipt, *outputs.values()):
        v.require(not path.exists() and not path.is_symlink(), f'Output already exists: {path}')
    slot, ownership = SLOT['reserve_runtime'](scratch)
    run_id = str(uuid4())
    profile = slot / 'profile'
    files = {'protocol': profile / 'nether-scout.protocol.json', 'witness': profile / 'nether-scout.witness.json',
             'raw': profile / 'nether-scout.raw.json', 'log': slot / 'forge.log'}
    state = {'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
    proof = {'schema': 'rb-open-world-forge/nether-scout-receipt-v1', 'scope': 'scout_only_no_census',
             'run_id': run_id, 'protocol_sha256': v.PROTOCOL_SHA256, 'inputs_sha256': hashes,
             'status': 'FAIL', 'scout': None, 'world_footprint': None, 'files': {}, 'error': None}
    published = False
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            with files['protocol'].open('xb') as out:
                out.write(protocol_raw)
                out.flush()
                os.fsync(out.fileno())
            staged = {STOCK['stage'](args.port_jar, mods, PORT): hashes['rb'],
                      STOCK['stage'](args.ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True): hashes['ffd']}
            v.require({p.name for p in mods.iterdir()} == {PORT, STOCK['FFD_FILE']}
                      and all(SHA(path) == digest for path, digest in staged.items()), 'Wrong staged inputs')
            print(f'START Nether scout {run_id}: {receipt}', flush=True)
            launch(args, slot, profile, cp, run_id, files['log'], state)
            v.require(state['child_exit_confirmed'] and state['jvm_exit'] == 0, f'Scout JVM exit {state["jvm_exit"]}')
            v.require(all(SHA(path) == hashes[key] for key, path in inputs.items())
                      and all(SHA(path) == digest for path, digest in staged.items())
                      and read(files['protocol'], 16384) == protocol_raw, 'Frozen inputs changed during the run')
            witness = json.loads(read(files['witness'], 32768))
            raw = read(files['raw'], 8 * 1024 * 1024) if files['raw'].exists() or files['raw'].is_symlink() else None
            status, summary = c.validate_capture(protocol, run_id, witness, raw)
            if summary is not None:
                v.require(not any((profile / name).exists() or (profile / name).is_symlink()
                                  for name in ('eula.txt', 'server.properties', 'saves')), 'Unexpected normal server startup')
                proof['world_footprint'] = bootstrap_evidence(profile / WORLD)
            proof['status'], proof['scout'] = status, summary
            if 'reason' in witness:
                proof['reason'] = witness['reason']
        except (OSError, ValueError, KeyError, TypeError, AttributeError, IndexError, BadZipFile,
                subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof.update(state, runtime={'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'})
        if safe:
            # Preserve the full stdout/stderr and completed evidence before reclaiming; never overwrite an earlier receipt.
            for key, src in files.items():
                if src.exists() or src.is_symlink():
                    regular(src)
                    outputs[key].hardlink_to(src)
                    proof['files'][key] = {'file': outputs[key].name, 'sha256': SHA(outputs[key])}
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, ownership)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'END {proof["status"]}: {receipt}', flush=True)
    return 1 if proof['status'] == 'FAIL' else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    required = ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch')
    for arg in required:
        parser.add_argument('--' + arg, type=Path)
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'])
    parser.add_argument('--verify-receipt', type=Path, help='Replay archived scout evidence without accessing the slot')
    args = parser.parse_args()
    run_fields = [arg for arg in (*required, 'receipt-name') if getattr(args, arg.replace('-', '_')) is not None]
    if args.verify_receipt is not None and run_fields:
        parser.error('--verify-receipt is standalone')
    if args.verify_receipt is None and len(run_fields) != len(required) + 1:
        parser.error('A run requires ' + ' '.join('--' + arg for arg in (*required, 'receipt-name')))
    try:
        return verify_receipt(args.verify_receipt) if args.verify_receipt is not None else run(args)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, IndexError, BadZipFile) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
