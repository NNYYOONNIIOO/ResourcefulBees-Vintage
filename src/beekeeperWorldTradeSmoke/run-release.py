#!/usr/bin/env python3
"""Inspect inputs, run one authorized Forge JVM, or cold-verify its receipt and full log."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

from contract import (FFD, FFD_SHA, FORGE_SHA, JAVA_VERSION, PACKAGE, PORT, R60_SHA, SERVER_SHA,
                      TWEAKER, WITNESS, check_witness, is_digest, require, sha, verify_sidecar)

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
SLOT, STOCK = (HEADLESS[k] for k in ('SLOT', 'STOCK'))
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe')
RECEIPT_KIND = 'beekeeper-world-trade-stock-srg'
LOG_CONFIG = HERE.parent / 'beekeeperSaveSmoke/log4j2-headless.xml'
LOG_CONFIG_SHA = '468672796baff31b727bfd5f9968b40bbe0c74525ffcf1bd1e8e0cde3fca2435'
ERRORS = (OSError, ValueError, TypeError, KeyError, AttributeError, BadZipFile, subprocess.SubprocessError)


def plan(args):
    scratch = args.scratch.resolve(strict=True)
    require(scratch == VALIDATION / 'run' and scratch.is_dir(), f'Use only {VALIDATION / "run"}')
    java, cache, port, probe, ffd = (p.resolve(strict=True) for p in
                                    (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    require(not any(p.is_relative_to(scratch) for p in (java, cache, port, probe, ffd)), 'Keep all inputs outside the slot tree')
    require(java.name.lower() == 'java.exe' and f'JAVA_VERSION="{JAVA_VERSION}"' in
            (java.parent.parent / 'release').read_text(encoding='ascii').splitlines(), 'Expected Java 8u202 JDK')
    hashes = {PORT: sha(port), FFD: sha(ffd), 'probe': sha(probe), 'forge': FORGE_SHA, 'minecraft_server': SERVER_SHA,
              'log_config': sha(LOG_CONFIG)}
    require(hashes[PORT] == args.expected_port_sha256 and hashes['probe'] == args.expected_probe_sha256,
            'Production or sidecar SHA does not match the explicit pin')
    require(hashes[FFD] == FFD_SHA, 'Expected official FFD 1.7.1 file 9983436')
    require(hashes['log_config'] == LOG_CONFIG_SHA, 'Expected the known plain headless logger')
    require(args.action != 'run' or hashes[PORT] != R60_SHA, 'R60 is for signature/inspect only, not the live candidate')
    verify_sidecar(probe)
    with ZipFile(port) as jar:
        require(not any(name.startswith(('xy177/', PACKAGE)) for name in jar.namelist()), 'Release bundles FFD or the sidecar')
        require(b'func_77395_g' in jar.read('com/teamresourceful/resourcefulbees/trade/LegacyTradeOffers.class'),
                'Expected stock SRG production trade code')
    return scratch, java, port, probe, ffd, HEADLESS['server_classpath'](cache, probe), hashes


def run(args, inputs):
    scratch, java, port, probe, ffd, classpath, hashes = inputs
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    archived_log = receipt.with_suffix('.forge.log')
    require(not any(os.path.lexists(path) for path in (receipt, archived_log)), 'Receipt/log already exists; never overwrite evidence')
    receipts.mkdir(exist_ok=True)
    run_id = str(uuid4())
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    published = False
    log = slot / 'forge.log'
    profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
    outcome, witness, error = None, None, None
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            for staged in (STOCK['stage'](port, mods, PORT), STOCK['stage'](ffd, mods, FFD, reuse_input=True)):
                require(sha(staged) == hashes[staged.name], f'Staged {staged.name} changed')
            require(sha(probe) == hashes['probe'], 'Sidecar changed before launch')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            logging = slot / 'beekeeper-log4j2.xml'
            with logging.open('xb') as output:
                output.write(LOG_CONFIG.read_bytes())
            require(sha(logging) == hashes['log_config'], 'Headless logger changed before launch')
            cmd = [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                   '-Djava.net.useSystemProxies=false', f'-Dlog4j.configurationFile={logging.as_uri()}',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.beekeeperWorldTrade.runId={run_id}',
                   '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
                   '--tweakClass', TWEAKER.replace('/', '.'), '--gameDir', str(profile)]
            outcome = HEADLESS['launch'](java, cmd, profile, env, log, state)
            result = profile / WITNESS
            if result.is_file():
                witness = json.loads(result.read_text(encoding='utf-8'))
            require(outcome == 0 and all(state.values()), f'Unclean JVM exit {outcome}: {witness and witness.get("error")}')
            require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')), 'Normal dedicated startup ran')
            check_witness(witness, run_id, log.read_text(encoding='utf-8', errors='replace').splitlines(),
                          fixed_defaults=args.fixed_defaults)
        except (*ERRORS, KeyboardInterrupt) as failure:
            error = f'{type(failure).__name__}: {failure}'
        log_ref = None
        if log.is_file() and state['child_exit_confirmed']:
            archived_log.hardlink_to(log)
            log_ref = {'path': str(archived_log), 'bytes': archived_log.stat().st_size, 'sha256': sha(archived_log)}
        if error is None and (log_ref is None or log_ref['bytes'] == 0):
            error = 'Missing full Forge log'
        passed = error is None
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        HEADLESS['publish_receipt'](slot, receipt, {
            'probe': RECEIPT_KIND, 'run_id': run_id, 'passed': passed, 'exit_code': outcome,
            'error': error, 'fixed_defaults': args.fixed_defaults, 'hashes': hashes,
            'inputs': {'release': str(port), 'probe': str(probe), 'ffd': str(ffd)},
            'witness': witness, 'forge_log': log_ref, 'log_tail': SLOT['log_tail'](log, 16384), **state,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept slot for unpublished or unconfirmed JVM diagnostics: {slot}')
    print(f'{"PASS" if passed else "FAIL"}: {receipt}')
    if error is not None:
        print(error)
    return 0 if passed else 1


def verify(path, fixed_defaults=False):
    path = path.resolve(strict=True)
    receipt = json.loads(path.read_text(encoding='utf-8'))
    require(receipt['probe'] == RECEIPT_KIND and receipt['passed'] is True and receipt['error'] is None
            and type(receipt['exit_code']) is int and receipt['exit_code'] == 0
            and receipt['launch_attempted'] is True and receipt['child_exit_confirmed'] is True,
            'Receipt did not confirm a passing, actually exited JVM')
    hashes = receipt['hashes']
    require(hashes[FFD] == FFD_SHA and hashes['forge'] == FORGE_SHA and hashes['minecraft_server'] == SERVER_SHA
            and hashes['log_config'] == LOG_CONFIG_SHA and is_digest(hashes[PORT]) and hashes[PORT] != R60_SHA
            and is_digest(hashes['probe']), 'Wrong receipt input pins')
    log, ref = path.with_suffix('.forge.log'), receipt['forge_log']
    require(log.is_file() and log.stat().st_size == ref['bytes'] > 0 and sha(log) == ref['sha256'], 'Missing/changed full log')
    captured_fixed_defaults = receipt.get('fixed_defaults', False)
    require(type(captured_fixed_defaults) is bool, 'Invalid default-count policy in receipt')
    check_witness(receipt['witness'], receipt['run_id'], log.read_text(encoding='utf-8', errors='replace').splitlines(),
                  fixed_defaults=fixed_defaults or captured_fixed_defaults)
    print(f'VERIFIED stock-SRG five-stage trade witness {sha(path)}  {path}')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='action', required=True)
    for action in ('inspect', 'run'):
        p = sub.add_parser(action)
        p.add_argument('--scratch', type=Path, default=VALIDATION / 'run')
        p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
        p.add_argument('--java', type=Path, default=JAVA)
        for name in ('port', 'probe', 'ffd'):
            p.add_argument(f'--{name}-jar', type=Path, required=True)
        for name in ('port', 'probe'):
            p.add_argument(f'--expected-{name}-sha256', required=True)
        if action == 'run':
            p.add_argument('--receipt-name', type=HEADLESS['receipt_name'], required=True)
            p.add_argument('--fixed-defaults', action='store_true', help='require exactly one wax and one empty jar')
    verify_p = sub.add_parser('verify')
    verify_p.add_argument('receipt', type=Path)
    verify_p.add_argument('--fixed-defaults', action='store_true', help='force the fixed 26.3 bundled result counts')
    args = parser.parse_args()
    try:
        if args.action == 'verify':
            return verify(args.receipt, args.fixed_defaults)
        require(is_digest(args.expected_port_sha256) and is_digest(args.expected_probe_sha256), 'Use lowercase pinned SHA-256 values')
        inputs = plan(args)
        if args.action == 'inspect':
            status = 'SIGNATURE_REFERENCE_ONLY_NO_LAUNCH' if inputs[-1][PORT] == R60_SHA else 'INPUTS_OK_NO_LAUNCH'
            print(json.dumps({'status': status, 'hashes': inputs[-1]}, indent=2))
            return 0
        return run(args, inputs)
    except ERRORS as failure:
        parser.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
