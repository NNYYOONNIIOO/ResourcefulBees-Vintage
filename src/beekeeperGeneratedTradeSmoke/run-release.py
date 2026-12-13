#!/usr/bin/env python3
"""Plan, run one authorized stock Forge process, or replay its generated-trade evidence offline."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

from contract import (COMB_PATH, COVER, DEFINITION, EXPORTS, FFD, FFD_SHA, FIXTURES, FORGE_SHA, JAVA_VERSION,
                      LOG_CONFIG_SHA, NULL_BUCKET, NULL_BUCKET_FIXTURES, PACK, PACKAGE, PORT, R62_SHA, R65_SHA,
                      SERVER_SHA, STEM, TWEAKER, WITNESS, check_witness, h, is_digest, require, sha, strict_json,
                      verify_sidecar)

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
SLOT, STOCK = (HEADLESS[k] for k in ('SLOT', 'STOCK'))
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe')
RECEIPT_KIND = 'beekeeper-generated-trade-stock-srg'
LOG_CONFIG = HERE.parent / 'beekeeperSaveSmoke/log4j2-headless.xml'
ERRORS = (OSError, ValueError, TypeError, KeyError, IndexError, AttributeError, BadZipFile, subprocess.SubprocessError)


def plan(args):
    scratch = args.scratch.resolve(strict=True)
    require(scratch == VALIDATION / 'run' and scratch.is_dir(), f'Use only {VALIDATION / "run"}')
    java, cache, port, probe, ffd = (p.resolve(strict=True) for p in
                                    (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    require(not any(p.is_relative_to(scratch) for p in (java, cache, port, probe, ffd)), 'Inputs must be outside the slot tree')
    require(java.name.lower() == 'java.exe' and f'JAVA_VERSION="{JAVA_VERSION}"' in
            (java.parent.parent / 'release').read_text(encoding='ascii').splitlines(), 'Expected Java 8u202 JDK')
    hashes = {PORT: sha(port), FFD: sha(ffd), 'probe': sha(probe), 'forge': FORGE_SHA, 'minecraft_server': SERVER_SHA,
              'log_config': sha(LOG_CONFIG)}
    require(hashes[PORT] == args.expected_port_sha256 and hashes['probe'] == args.expected_probe_sha256,
            'Production or sidecar SHA does not match the explicit pin')
    require(hashes[FFD] == FFD_SHA and hashes['log_config'] == LOG_CONFIG_SHA, 'Wrong FFD 1.7.1 9983436 or headless logger')
    require(args.action != 'run' or hashes[PORT] != R62_SHA, 'R62 is inspection only, not the config candidate')
    require(not args.null_bucket or hashes[PORT] == R65_SHA, 'The null-bucket witness requires the fixed R65 production JAR')
    verify_sidecar(probe, null_bucket=args.null_bucket)
    for archive in (port, ffd):
        with ZipFile(archive) as jar:
            require(not any(STEM in entry or (entry.endswith('.json') and STEM.encode() in jar.read(entry))
                            for entry in jar.namelist()), f'Target name already present in {archive}')
            if archive == port:
                require(not any(name.startswith(('xy177/', PACKAGE)) for name in jar.namelist()) and
                        b'func_77395_g' in jar.read('com/teamresourceful/resourcefulbees/trade/LegacyTradeOffers.class'),
                        'Expected only stock SRG production trade code (no bundled FFD/sidecar)')
    return scratch, java, port, probe, ffd, HEADLESS['server_classpath'](cache, probe), hashes


def capture_file(profile, path):
    file = profile / path
    if not os.path.lexists(file):
        return None
    require(file.is_file() and file.resolve(strict=True) == file, f'Evidence is not an ordinary profile file: {file}')
    data = file.read_bytes()
    return {'path': path, 'sha256': h(data), 'text': data.decode('utf-8')}


def run(args, inputs):
    scratch, java, port, probe, ffd, classpath, hashes = inputs
    fixtures = NULL_BUCKET_FIXTURES if args.null_bucket else FIXTURES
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
    captures, author_input = {}, None
    try:
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            for path, data in fixtures.items():
                file = profile / path
                file.parent.mkdir(parents=True, exist_ok=True)
                with file.open('xb') as out:
                    out.write(data)
            for staged in (STOCK['stage'](port, mods, PORT), STOCK['stage'](ffd, mods, FFD, reuse_input=True)):
                require(sha(staged) == hashes[staged.name], f'Staged {staged.name} changed')
            require(sha(probe) == hashes['probe'], 'Sidecar changed before launch')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', 'TMP', 'TEMP', 'TMPDIR',
                    'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            logging = slot / 'beekeeper-log4j2.xml'
            with logging.open('xb') as output:
                output.write(LOG_CONFIG.read_bytes())
            require(sha(logging) == hashes['log_config'], 'Headless logger changed before launch')
            cmd = [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                   '-Djava.net.useSystemProxies=false', f'-Dlog4j.configurationFile={logging.as_uri()}',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.beekeeperGeneratedTrade.runId={run_id}',
                   f'-Drb.beekeeperGeneratedTrade.cover={str(args.cover).lower()}',
                   *(['-Drb.beekeeperGeneratedTrade.nullBucket=true'] if args.null_bucket else []),
                   '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
                   '--tweakClass', TWEAKER.replace('/', '.'), '--gameDir', str(profile)]
            outcome = HEADLESS['launch'](java, cmd, profile, env, log, state)
        except (*ERRORS, KeyboardInterrupt) as failure:
            error = f'{type(failure).__name__}: {failure}'
        if state['child_exit_confirmed']:
            try:
                if args.null_bucket:
                    author_input = capture_file(profile, COMB_PATH)
                for key, path in EXPORTS.items():
                    if (capture := capture_file(profile, path)) is not None:
                        captures[key] = capture
                result = profile / WITNESS
                if result.is_file():
                    witness = strict_json(result.read_text(encoding='utf-8'))
                if error is None:
                    require(outcome == 0 and all(state.values()), f'Unclean JVM exit {outcome}: {witness and witness.get("error")}')
                    require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')), 'Normal dedicated startup ran')
                    require(all((profile / path).read_bytes() == raw for path, raw in fixtures.items()), 'A seeded fixture changed')
                    shadow = profile / (PACK + DEFINITION)
                    require(shadow.read_bytes() == COVER if args.cover else not os.path.lexists(shadow), 'Unexpected final shadow file')
                    check_witness(witness, captures, run_id, log.read_text(encoding='utf-8', errors='replace').splitlines(),
                                  cover=args.cover, null_bucket=args.null_bucket, author_input=author_input)
            except (*ERRORS, KeyboardInterrupt) as failure:
                error = error or f'{type(failure).__name__}: {failure}'
        log_ref = None
        if log.is_file() and state['child_exit_confirmed']:
            archived_log.hardlink_to(log)
            log_ref = {'path': str(archived_log), 'bytes': archived_log.stat().st_size, 'sha256': sha(archived_log)}
        if error is None and (log_ref is None or log_ref['bytes'] == 0):
            error = 'Missing full Forge log or unconfirmed process exit'
        passed = error is None
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        HEADLESS['publish_receipt'](slot, receipt, {
            'probe': RECEIPT_KIND, 'run_id': run_id, 'passed': passed, 'exit_code': outcome, 'error': error,
            'cover': args.cover, 'hashes': hashes, 'inputs': {'release': str(port), 'probe': str(probe), 'ffd': str(ffd)},
            'witness': witness, 'config_exports': captures, 'forge_log': log_ref,
            **({'variant': NULL_BUCKET, 'author_input': author_input} if args.null_bucket else {}),
            'log_tail': SLOT['log_tail'](log, 16384) if not passed else None, **state,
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


def verify(path):
    path = path.resolve(strict=True)
    receipt = strict_json(path.read_text(encoding='utf-8'))
    require(receipt['probe'] == RECEIPT_KIND and receipt['passed'] is True and receipt['error'] is None
            and type(receipt['exit_code']) is int and receipt['exit_code'] == 0
            and receipt['launch_attempted'] is True and receipt['child_exit_confirmed'] is True,
            'Receipt did not confirm a passing, actually exited JVM')
    cover, hashes = receipt['cover'], receipt['hashes']
    require(type(cover) is bool and hashes[FFD] == FFD_SHA and hashes['forge'] == FORGE_SHA
            and hashes['minecraft_server'] == SERVER_SHA and hashes['log_config'] == LOG_CONFIG_SHA
            and is_digest(hashes[PORT]) and hashes[PORT] != R62_SHA and is_digest(hashes['probe']), 'Wrong receipt input pins')
    variant = receipt.get('variant')
    require(variant is None or (variant == NULL_BUCKET and hashes[PORT] == R65_SHA), 'Unknown variant or wrong null-bucket R65 pin')
    log, ref = path.with_suffix('.forge.log'), receipt['forge_log']
    require(log.is_file() and log.stat().st_size == ref['bytes'] > 0 and sha(log) == ref['sha256'], 'Missing/changed full Forge log')
    check_witness(receipt['witness'], receipt['config_exports'], receipt['run_id'],
                  log.read_text(encoding='utf-8', errors='replace').splitlines(), cover=cover,
                  null_bucket=variant == NULL_BUCKET, author_input=receipt.get('author_input'))
    print(f'VERIFIED stock-SRG generated trade witness {sha(path)}  {path}')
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
        mode = p.add_mutually_exclusive_group()
        mode.add_argument('--null-bucket', action='store_true', help='fixed R65 nullable bucket cost; three frames only')
        if action == 'run':
            p.add_argument('--receipt-name', type=HEADLESS['receipt_name'], required=True)
            mode.add_argument('--cover', action='store_true', help='append one same-ID world definition shadow frame')
    sub.add_parser('verify').add_argument('receipt', type=Path)
    args = parser.parse_args()
    try:
        if args.action == 'verify':
            return verify(args.receipt)
        require(is_digest(args.expected_port_sha256) and is_digest(args.expected_probe_sha256), 'Use lowercase pinned SHA-256 values')
        inputs = plan(args)
        if args.action == 'inspect':
            status = 'R62_REFERENCE_ONLY_NO_LAUNCH' if inputs[-1][PORT] == R62_SHA else 'INPUTS_OK_NO_LAUNCH'
            print(json.dumps({'status': status, 'hashes': inputs[-1], 'unique_offer_absent_from_jars': True,
                              **({'variant': NULL_BUCKET} if args.null_bucket else {})}, indent=2))
            return 0
        return run(args, inputs)
    except ERRORS as failure:
        parser.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
