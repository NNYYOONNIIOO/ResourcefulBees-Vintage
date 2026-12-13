#!/usr/bin/env python3
"""Authorized main-window runner or offline replay for the fixed Forge/FFD Nether census."""

import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

import census_contract as c
import verify as v


SCOUT = runpy.run_path(str(c.SCOUT_ROOT / 'run-scout.py'))
HEADLESS, SLOT, STOCK, SHA = (SCOUT[k] for k in ('HEADLESS', 'SLOT', 'STOCK', 'SHA'))
VALIDATION = SCOUT['VALIDATION']
READ, REGULAR = SCOUT['read'], SCOUT['regular']
WORLD = 'open-world-nether-census'
TIMEOUT = 900
RECEIPT = c.PREFIX + 'receipt-v1'
PROFILE_FILES = {k: f'nether-census.{k}.json' for k in ('protocol', 'plan', 'witness', 'rows')}
SUFFIXES = {**{k: f'.{k}.json' for k in PROFILE_FILES}, 'log': '.forge.log'}
PORT = SCOUT['PORT']
PINNED_ENGINE = {'forge': HEADLESS['FORGE_SHA'], 'vanilla_server': HEADLESS['SERVER_SHA'], 'ffd': HEADLESS['FFD_SHA']}
ERRORS = (OSError, ValueError, KeyError, IndexError, AttributeError, TypeError, BadZipFile, subprocess.SubprocessError)
RUN_ERRORS = ERRORS + (KeyboardInterrupt,)


def check_probe(path):
    prefix = c.PACKAGE.replace('.', '/') + '/'
    with ZipFile(path) as jar:
        files = jar.namelist()
        v.require(len(files) == len(set(files)) and all(name.endswith('/') or name == 'META-INF/MANIFEST.MF'
                  or name.startswith(prefix) and name.endswith('.class') for name in files), 'Not the standalone census sidecar')
        manifest = jar.read('META-INF/MANIFEST.MF').decode('ascii').replace('\r\n ', '').replace('\n ', '')
        v.require('Premain-Class: ' + c.AGENT in manifest.splitlines(), 'Missing native observation agent')
        for entry in (c.AGENT, c.TWEAKER):
            jar.getinfo(entry.replace('.', '/') + '.class')
        trace = jar.read(prefix + 'NetherCensusTrace.class')
        v.require(all(symbol in trace for symbol in (b'func_186025_d', b'func_177419_t', b'func_186035_j')),
                  'Use openWorldNetherCensusSrgProbeJar, not the development jar')
        v.require(b'native_in_plan' in trace and b'resident_hits' in trace,
                  'Rebuild openWorldNetherCensusSrgProbeJar with the split native provider budget')
        probe = jar.read(prefix + 'NetherCensusProbe.class')
        v.require(b'rb_jar_entry_sha256' in probe and b'rb$netherCensusTrace$' in probe,
                  'Rebuild openWorldNetherCensusSrgProbeJar with separate RB entry and transform evidence')
        v.require(b'rb.netherCensus.expectedProtocolSha' in probe,
                  'Rebuild openWorldNetherCensusSrgProbeJar with the frozen seed input binding')


def preflight(args):
    scratch = v.checked_root(args.scratch.absolute())
    v.require(scratch == VALIDATION / 'run', f'Use the existing shared slot parent: {VALIDATION / "run"}')
    for key in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, key).resolve(strict=True)
        v.require(not path.is_relative_to(scratch) and (path.is_dir() if key == 'gradle_home' else path.is_file()),
                  f'Invalid run input {key}: {path}')
        setattr(args, key, path)
    raw = c.protocol_bytes(args.world_seed)
    protocol = c.parse_protocol(raw, args.expected_protocol_sha256)
    STOCK['pinned_ffd'](args.ffd_jar)
    check_probe(args.probe_jar)
    cp = HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)
    inputs = dict(rb=args.port_jar, probe=args.probe_jar, ffd=args.ffd_jar, forge=cp[1], vanilla_server=cp[2])
    hashes = {key: SHA(path) for key, path in inputs.items()}
    v.require(all(hashes[k] == digest for k, digest in PINNED_ENGINE.items()) and hashes['rb'] == args.expected_port_sha256,
              'Wrong official FFD/Forge/vanilla or pinned production RB digest')
    with ZipFile(args.port_jar) as rb:
        names = rb.namelist()
        v.require(not any(n.startswith(('xy177/', c.PACKAGE.replace('.', '/') + '/')) for n in names)
                  and names.count(c.NATURAL_CLASS) == 1, 'Expected one RB generator entry and no embedded FFD or sidecar')
        rb_class_sha = v.sha(rb.read(c.NATURAL_CLASS))
    return scratch, cp, inputs, hashes, rb_class_sha, protocol, raw


def launch(args, slot, profile, cp, run_id, rb_class_sha, protocol_sha, log_path, state):
    tmp, home = slot / 'tmp', slot / 'home'
    tmp.mkdir()
    home.mkdir()
    (home / 'appdata').mkdir()
    (home / 'localappdata').mkdir()
    env = {k: val for k, val in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home / 'appdata'), LOCALAPPDATA=str(home / 'localappdata'))
    java = [str(args.java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([*java, '-version'], cwd=profile, env=env, capture_output=True, timeout=20)
    v.require(version.returncode == 0 and b'version "1.8.' in version.stderr, 'Use the offline Java 8 executable')
    command = [*java, '-Xmx3072m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dsun.net.client.defaultConnectTimeout=3000',
               '-Dsun.net.client.defaultReadTimeout=3000', f'-Dlog4j.configurationFile={SCOUT["LOG_CONFIG"].as_uri()}',
               f'-Drb.netherCensus.id={run_id}', f'-Drb.netherCensus.expectedRbClassSha={rb_class_sha}',
               f'-Drb.netherCensus.expectedProtocolSha={protocol_sha}', f'-javaagent:{args.probe_jar}',
               '-cp', os.pathsep.join(map(str, cp)), 'net.minecraft.launchwrapper.Launch',
               '--tweakClass', c.TWEAKER, '--gameDir', str(profile)]
    with log_path.open('xb') as log:
        state['launch_attempted'] = True
        child = subprocess.Popen(command, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        print(f'Forge census JVM PID {child.pid}; 900 second deadline', flush=True)
        try:
            child.wait(timeout=TIMEOUT)
        finally:
            try:
                if child.poll() is None:
                    child.kill()
                    child.wait(timeout=30)
            finally:
                state['jvm_exit'] = child.poll()
                state['child_exit_confirmed'] = state['jvm_exit'] is not None
            log.flush()
            os.fsync(log.fileno())


def path_for(receipt):
    return {key: receipt.with_suffix(suffix) for key, suffix in SUFFIXES.items()}


def encoded(value):
    return (json.dumps(value, indent=2, sort_keys=True) + '\n').encode('utf-8')


def write_new(path, raw):
    with path.open('xb') as out:
        out.write(raw)
        out.flush()
        os.fsync(out.fileno())


def optional(path, limit):
    return READ(path, limit) if path.exists() or path.is_symlink() else None


def capture(protocol, run_id, rb_class_sha, files):
    witness = json.loads(READ(files['witness'], 65536))
    plan = optional(files['plan'], 8 * 1024 * 1024)
    rows = optional(files['rows'], 4 * 1024 * 1024)
    status, counts = c.validate_capture(protocol, run_id, witness, plan, rows, rb_class_sha)
    terminal = f'[nether census] COMPLETE {run_id} {status}'.encode('ascii')
    frozen = f'[nether census] FROZEN {run_id} {witness.get("plan_sha256", "-")} '.encode('ascii')
    trace = (f'[nether census] RB_TRACE {run_id} input_sha256={witness["rb_trace_input_sha256"]} '
             f'jar_entry_sha256={witness["rb_jar_entry_sha256"]}').encode('ascii')
    seen_trace = seen_frozen = seen_terminal = False
    with files['log'].open('rb') as log:
        for line in log:
            if line.rstrip().endswith(trace):
                seen_trace = True
            if frozen in line:
                seen_frozen = seen_trace
            if terminal in line:
                seen_terminal = True
                break
    v.require(seen_trace and seen_terminal and (plan is None or seen_frozen), 'No corresponding live RB trace/freeze/terminal log markers')
    sample = c.observed_sample(witness, plan, rows) if status == 'OBSERVED' else None
    return status, counts, witness.get('reason'), sample


def footprint(world, phase):
    audit = v.audit_world(world, phase)
    boot = {name: READ(world / name, limit) for name, limit in ((v.LOCK, 8), (v.MARKER, v.MARKER_LIMIT))}
    v.require(all(v.sha(content) == audit['files_sha256'][name] for name, content in boot.items()),
              'Native bootstrap bytes changed after audit')
    return {**audit, 'native_bootstrap_hex': {name: raw.hex() for name, raw in boot.items()}}


def check_footprint(audit, phase, lookup_regions=()):
    v.require(audit['phase'] == phase and audit['engine_marker'] == v.ENGINE, 'Wrong native Nether footprint phase/engine')
    raw = {name: bytes.fromhex(value) for name, value in audit['native_bootstrap_hex'].items()}
    v.require(raw.keys() == v.REQUIRED, 'Missing raw native bootstrap evidence')
    v.verify_lock(raw[v.LOCK])
    v.verify_marker(raw[v.MARKER])
    expected = {name: v.sha(value) for name, value in raw.items()}
    headers = {name: digest for name, digest in audit['files_sha256'].items() if name not in expected}
    v.require(all(audit['files_sha256'].get(name) == digest for name, digest in expected.items())
              and all(v.region_path(name) and digest == v.sha(v.EMPTY_HEADER) for name, digest in headers.items())
              and len(headers) == audit['empty_region_headers'] and (phase == 'census' or not headers),
              'Invalid native lock/marker or non-empty/mislocated region lookup headers')
    v.require(headers.keys() <= set(lookup_regions), 'Region headers outside witnessed native lookup regions')


def run(args):
    scratch, cp, inputs, hashes, rb_class_sha, protocol, protocol_raw = preflight(args)
    receipts = v.checked_root(SLOT['receipt_directory'](scratch, None))
    receipt = receipts / args.receipt_name
    archive = path_for(receipt)
    manifest_path = receipt.with_suffix('.manifest.json')
    for file in (receipt, manifest_path, *archive.values()):
        v.require(not file.exists() and not file.is_symlink(), f'Evidence already exists: {file}')
    slot, owner = SLOT['reserve_runtime'](scratch)
    profile = slot / 'profile'
    files = {**{key: profile / name for key, name in PROFILE_FILES.items()}, 'log': slot / 'forge.log'}
    run_id = str(uuid4())
    protocol_sha = args.expected_protocol_sha256
    state = {'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
    proof = dict(schema=RECEIPT, run_id=run_id, protocol_sha256=protocol_sha, status='FAIL', counts=None, reason=None,
                 inputs_sha256=hashes, rb_generate_class_sha256=rb_class_sha, expected_port_sha256=args.expected_port_sha256,
                 footprint=None, files={}, error=None)
    sample = None
    published = False
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            write_new(files['protocol'], protocol_raw)
            staged = {STOCK['stage'](args.port_jar, mods, PORT): hashes['rb'],
                      STOCK['stage'](args.ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True): hashes['ffd']}
            v.require({p.name for p in mods.iterdir()} == {PORT, STOCK['FFD_FILE']}
                      and all(SHA(path) == digest for path, digest in staged.items()), 'Wrong staged inputs')
            print(f'START Forge Nether census {run_id}: seed={protocol["world_seed"]}, protocol={protocol_sha}: {receipt}', flush=True)
            launch(args, slot, profile, cp, run_id, rb_class_sha, protocol_sha, files['log'], state)
            v.require(state['child_exit_confirmed'] and state['jvm_exit'] == 0, f'Forge census JVM exit {state["jvm_exit"]}')
            v.require(all(SHA(path) == hashes[key] for key, path in inputs.items())
                      and all(SHA(path) == digest for path, digest in staged.items())
                      and READ(files['protocol'], 16384) == protocol_raw, 'Frozen inputs changed during JVM execution')
            status, counts, reason, sample = capture(protocol, run_id, rb_class_sha, files)
            if status == 'OBSERVED' or reason == 'short_frame':
                v.require(not any((profile / name).exists() or (profile / name).is_symlink()
                                  for name in ('eula.txt', 'server.properties', 'saves')), 'Unexpected regular server startup')
                phase = 'census' if status == 'OBSERVED' else 'scout'
                audit = footprint(profile / WORLD, phase)
                check_footprint(audit, phase, counts['native_lookup_regions'] if counts else ())
                proof['footprint'] = audit
            proof.update(status=status, counts=counts, reason=reason)
        except RUN_ERRORS as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        safe = not state['launch_attempted'] or state['child_exit_confirmed']
        proof.update(state, runtime={'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'})
        if safe:
            for key, source in files.items():
                if source.exists() or source.is_symlink():
                    REGULAR(source)
                    archive[key].hardlink_to(source)
                    proof['files'][key] = {'file': archive[key].name, 'sha256': SHA(archive[key])}
        receipt_raw = encoded(proof)
        draft_manifest = slot / 'manifest.json'
        if proof['status'] == 'OBSERVED':
            try:
                normalized = c.manifest(sample, protocol['world_seed'], hashes, v.sha(receipt_raw))
            except ERRORS as error:
                proof.update(status='FAIL', counts=None, footprint=None, error=f'Manifest normalization: {error}')
                receipt_raw = encoded(proof)
            else:
                write_new(draft_manifest, encoded(normalized))
        draft_receipt = slot / 'receipt.json'
        write_new(draft_receipt, receipt_raw)
        receipt.hardlink_to(draft_receipt)
        if proof['status'] == 'OBSERVED':
            manifest_path.hardlink_to(draft_manifest)
        published = True
    finally:
        if published and (not state['launch_attempted'] or state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, owner)
        else:
            print(f'Retained unpublished evidence or unconfirmed JVM at {slot}', flush=True)
    print(f'END {proof["status"]}: {receipt}', flush=True)
    return int(proof['status'] == 'FAIL')


def replay(receipt, expected_protocol_sha=c.PROTOCOL_SHA256):
    raw = READ(receipt, 524288)
    proof = json.loads(raw)
    run_id = proof['run_id']
    v.require(expected_protocol_sha in c.PROTOCOL_PINS.values(), 'Unknown frozen Nether protocol SHA-256')
    c.identity(proof, RECEIPT, run_id, expected_protocol_sha)
    v.require(proof['inputs_sha256']['rb'] == proof['expected_port_sha256']
              and all(proof['inputs_sha256'][key] == value for key, value in PINNED_ENGINE.items())
              and all(c.SHA.fullmatch(v) for v in (*proof['inputs_sha256'].values(), proof['rb_generate_class_sha256'])),
              'Wrong archived runtime pins')
    archive = path_for(receipt)
    v.require(proof['files'].keys() <= archive.keys(), 'Unexpected archived file')
    files = {key: file for key, file in archive.items() if key in proof['files']}
    for key, file in files.items():
        REGULAR(file)
        v.require({'file': file.name, 'sha256': SHA(file)} == proof['files'][key], f'Archived {key} changed')
    status = proof['status']
    sample = None
    if status == 'FAIL':
        v.require(proof['counts'] is None and proof['footprint'] is None, 'Failed run cannot carry census counts')
        result = None
    else:
        v.require(status in ('OBSERVED', 'UNAVAILABLE') and proof['error'] is None
                  and proof['child_exit_confirmed'] is True and proof['jvm_exit'] == 0
                  and {'protocol', 'witness', 'log'} <= files.keys(), 'Unconfirmed JVM exit or incomplete published evidence')
        protocol_raw = READ(files['protocol'], 16384)
        protocol = c.parse_protocol(protocol_raw, expected_protocol_sha)
        # Unlisted files must not participate in replay, even if someone later puts them next to the receipt.
        v.require(all(not archive[k].exists() and not archive[k].is_symlink() for k in archive.keys() - files.keys()),
                  'Unlisted evidence sibling')
        checked, result, reason, sample = capture(protocol, run_id, proof['rb_generate_class_sha256'], archive)
        v.require((checked, result, reason) == (status, proof['counts'], proof['reason']), 'Receipt does not reproduce archived result')
        if checked == 'OBSERVED' or reason == 'short_frame':
            check_footprint(proof['footprint'], 'census' if checked == 'OBSERVED' else 'scout',
                            result['native_lookup_regions'] if result else ())
        else:
            v.require(proof['footprint'] is None, 'Unverified footprint on unavailable census')
    manifest_path = receipt.with_suffix('.manifest.json')
    if status == 'OBSERVED':
        expected = c.manifest(sample, protocol['world_seed'], proof['inputs_sha256'], v.sha(raw))
        v.require(READ(manifest_path, 4 * 1024 * 1024) == encoded(expected), 'Normalized census manifest bytes changed')
    else:
        v.require(not manifest_path.exists() and not manifest_path.is_symlink(), 'Unexpected manifest for non-observed census')
    print(json.dumps(dict(status=status, reason=proof['reason'], counts=result, receipt_sha256=v.sha(raw)), indent=2))
    return int(status == 'FAIL')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    paths = ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch')
    for key in paths:
        parser.add_argument('--' + key, type=Path)
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'])
    parser.add_argument('--expected-port-sha256')
    parser.add_argument('--world-seed', type=int, choices=tuple(c.PROTOCOL_PINS),
                        help='Use a pre-frozen world seed (omitting this preserves the pilot)')
    parser.add_argument('--expected-protocol-sha256', type=str.lower,
                        help='Required with --world-seed or to replay a non-pilot receipt')
    parser.add_argument('--verify-receipt', type=Path, help='Replay a durable receipt, never open the slot')
    args = parser.parse_args(argv)
    fields = (*paths, 'receipt-name', 'expected-port-sha256')
    supplied = [k for k in fields if getattr(args, k.replace('-', '_')) is not None]
    if args.expected_protocol_sha256 is not None and args.expected_protocol_sha256 not in c.PROTOCOL_PINS.values():
        parser.error('--expected-protocol-sha256 must be a frozen Nether protocol SHA-256')
    if args.verify_receipt is not None and (supplied or args.world_seed is not None):
        parser.error('--verify-receipt accepts only an optional --expected-protocol-sha256')
    if args.verify_receipt is None:
        if (args.world_seed is None) != (args.expected_protocol_sha256 is None):
            parser.error('--world-seed and --expected-protocol-sha256 must be supplied together')
        if args.world_seed is None:
            args.world_seed = c.PILOT_SEED
        elif c.protocol_pin(args.world_seed) != args.expected_protocol_sha256:
            parser.error('--world-seed does not match --expected-protocol-sha256')
        if len(supplied) != len(fields):
            parser.error('A run requires ' + ' '.join('--' + key for key in fields))
        args.expected_port_sha256 = args.expected_port_sha256.lower()
        if c.SHA.fullmatch(args.expected_port_sha256) is None:
            parser.error('--expected-port-sha256 must be a 64-digit SHA-256')
    args.expected_protocol_sha256 = args.expected_protocol_sha256 or c.PROTOCOL_SHA256
    try:
        return replay(args.verify_receipt, args.expected_protocol_sha256) if args.verify_receipt else run(args)
    except ERRORS as failure:
        print(f'Forge Nether census: {type(failure).__name__}: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    raise SystemExit(main())
