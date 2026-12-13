#!/usr/bin/env python3
"""Inspect, run, or compare the stock SRG sculk world-tag release witness (one leg per launch)."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
from uuid import uuid4
from zipfile import ZipFile

from contract import (FFD, FFD_SHA, FORGE_SHA, JAVA_VERSION, PORT, PORT_SHA, PROBE, SERVER_SHA, TWEAKER,
                      WITNESS, check_witness, compare, is_digest, require, sha, verify_sidecar)

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
SLOT, STOCK = (HEADLESS[k] for k in ('SLOT', 'STOCK'))
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe')


def plan(a):
    scratch = a.scratch.resolve(strict=True)
    require(scratch.is_dir() and scratch == VALIDATION / 'run', f'Use the existing {VALIDATION / "run"}')
    java, cache, port, probe, ffd = (p.resolve(strict=True) for p in (a.java, a.gradle_home, a.port_jar, a.probe_jar, a.ffd_jar))
    require(not any(p.is_relative_to(scratch) for p in (java, cache, port, probe, ffd)), 'Keep inputs outside the runtime tree')
    release_meta = (java.parent.parent / 'release').read_text(encoding='ascii').splitlines()
    require('JAVA_VERSION="1.8.0_202"' in release_meta and java.name.lower() == 'java.exe', 'Expect the Java 8u202 JDK')
    hashes = {PORT: sha(port), FFD: sha(ffd), 'probe': sha(probe), 'forge': FORGE_SHA, 'minecraft_server': SERVER_SHA}
    require(hashes[PORT] == PORT_SHA[a.mode], 'Expected the frozen port release for this lane')
    require(hashes[FFD] == FFD_SHA, 'Expected the unmodified FFD 1.7.1 file 9983436')
    require(hashes['probe'] == a.expected_probe_sha256, 'Sidecar SHA does not match pinned input')
    verify_sidecar(probe, stair_collision=a.mode == 'collision')
    with ZipFile(port) as jar:
        require(not any(name.startswith(('xy177/', PROBE, TWEAKER)) for name in jar.namelist()), 'Production bundled FFD or the sidecar')
        require(b'func_175656_a' in jar.read('com/teamresourceful/resourcefulbees/entity/BeeSculkCursor.class')
                or b'func_180501_a' in jar.read('com/teamresourceful/resourcefulbees/entity/BeeSculkCursor.class'), 'Expected SRG bee cursor')
    classpath = HEADLESS['server_classpath'](cache, probe)
    return scratch, java, port, probe, ffd, classpath, hashes


def release(a, inputs):
    scratch, java, port, probe, ffd, classpath, hashes = inputs
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / a.receipt_name
    forge_log = receipt.with_suffix('.forge.log')
    for path in (receipt, forge_log):
        require(not path.exists() and not path.is_symlink(), f'Refusing to overwrite {path}')
    receipts.mkdir(exist_ok=True)
    run_id = str(uuid4())
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    published = False
    log = slot / 'forge.log'
    profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
    try:
        status, witness, error = None, None, None
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            for staged in (STOCK['stage'](port, mods, PORT), STOCK['stage'](ffd, mods, FFD, reuse_input=True)):
                require(sha(staged) == hashes[staged.name], f'Staged input mismatch: {staged.name}')
            require(sha(probe) == hashes['probe'], 'Sidecar changed before launch')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            cmd = [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.sculkWorldTags.runId={run_id}',
                   f'-Drb.sculkWorldTags.stairCollision={str(a.mode == "collision").lower()}',
                   '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
                   '--tweakClass', TWEAKER.replace('/', '.'), '--gameDir', str(profile)]
            status = HEADLESS['launch'](java, cmd, profile, env, log, state)
            result = profile / WITNESS
            if result.is_file():
                witness = json.loads(result.read_text(encoding='utf-8'))
            require(status == 0 and all(state.values()), f'Unclean JVM exit {status}: {witness and witness.get("error")}')
            require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')), 'Normal dedicated files appeared')
            check_witness(witness, a.mode, run_id)
        except (OSError, ValueError, TypeError, KeyError, AttributeError, subprocess.TimeoutExpired, KeyboardInterrupt) as failure:
            error = f'{type(failure).__name__}: {failure}'
        log_ref = None
        if log.is_file() and state['child_exit_confirmed']:
            forge_log.hardlink_to(log)  # Exact full stdout/stderr even on FAIL; no shared-slot lookup during replay.
            log_ref = {'path': str(forge_log), 'bytes': forge_log.stat().st_size, 'sha256': sha(forge_log)}
        if error is None and (log_ref is None or log_ref['bytes'] == 0):
            error = 'Missing launched JVM output'
        passed = error is None
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        HEADLESS['publish_receipt'](slot, receipt, {
            'probe': 'sculk-world-tags-stock-srg', 'mode': a.mode, 'run_id': run_id,
            'passed': passed, 'exit_code': status, 'error': error, 'java_version': JAVA_VERSION,
            'hashes': hashes, 'inputs': {'release': str(port), 'probe': str(probe), 'ffd': str(ffd)},
            'witness': witness, 'forge_log': log_ref, 'log_tail': SLOT['log_tail'](log, 16384), **state,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f'{"PASS" if passed else "FAIL"} ({a.mode}): {receipt}')
    return 0 if passed else 1


def replay(paths):
    rows = []
    for path in paths:
        path = path.resolve(strict=True)
        row = json.loads(path.read_text(encoding='utf-8'))
        ref = row.get('forge_log')
        log = path.with_suffix('.forge.log')
        require(ref and log.is_file() and ref['bytes'] == log.stat().st_size > 0 and ref['sha256'] == sha(log),
                f'Missing or changed full Forge log beside {path}')
        rows.append(row)
    print(compare(*rows))
    for path in paths:
        print(f'{sha(path)}  {path}')
    return 0


def main():
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest='action', required=True)
    for action in ('inspect', 'run'):
        q = sub.add_parser(action, help='never reserve a slot; only check inputs' if action == 'inspect' else 'run one authorized JVM in the shared slot')
        q.add_argument('--scratch', type=Path, default=VALIDATION / 'run')
        q.add_argument('--java', type=Path, default=JAVA)
        q.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
        for name in ('port-jar', 'probe-jar', 'ffd-jar'):
            q.add_argument('--' + name, type=Path, required=True)
        q.add_argument('--mode', choices=PORT_SHA, required=True)
        q.add_argument('--expected-probe-sha256', required=True)
        if action == 'run':
            q.add_argument('--receipt-name', type=HEADLESS['receipt_name'], required=True)
    q = sub.add_parser('verify-collision', help='recheck one real archived collision run without launching')
    q.add_argument('receipt', type=Path)
    q = sub.add_parser('compare', help='offline replay of two actual archived receipts and full logs')
    q.add_argument('baseline', type=Path)
    q.add_argument('parity', type=Path)
    a = p.parse_args()
    try:
        if a.action == 'verify-collision':
            row = json.loads(a.receipt.read_text(encoding='utf-8'))
            log = a.receipt.with_suffix('.forge.log')
            ref = row['forge_log']
            require(row['mode'] == 'collision' and row['passed'] is True and row['error'] is None
                    and row['exit_code'] == 0 and row['launch_attempted'] is True and row['child_exit_confirmed'] is True,
                    'Require a successful real collision run')
            require(ref['bytes'] == log.stat().st_size > 0 and ref['sha256'] == sha(log), 'Changed full Forge log')
            hashes = row['hashes']
            require(hashes[PORT] == PORT_SHA['collision'] and hashes[FFD] == FFD_SHA and hashes['forge'] == FORGE_SHA
                    and hashes['minecraft_server'] == SERVER_SHA and is_digest(hashes['probe']), 'Wrong pinned inputs')
            check_witness(row['witness'], 'collision', row['run_id'])
            print(f'PASS_REPLAY: {sha(a.receipt)} {a.receipt}')
            return 0
        if a.action == 'compare':
            return replay((a.baseline, a.parity))
        require(is_digest(a.expected_probe_sha256), 'Need a lowercase SHA-256 for the shared sidecar')
        inputs = plan(a)
        if a.action == 'inspect':
            print(json.dumps({'status': 'INPUTS_OK_NO_LAUNCH', 'mode': a.mode, 'hashes': inputs[-1]}, indent=2))
            return 0
        return release(a, inputs)
    except (OSError, ValueError, TypeError, KeyError, AttributeError, subprocess.SubprocessError) as failure:
        p.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
