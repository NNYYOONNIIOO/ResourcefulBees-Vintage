"""Run or cold-verify the stationary and airborne honey witnesses in the single Forge slot."""
import argparse
import os
from pathlib import Path
import runpy
import sys
from uuid import uuid4
from zipfile import ZipFile

import check_ticks as ticks

HERE = Path(__file__).resolve().parent
SHARED = runpy.run_path(str(HERE.parent / 'r73DataSmoke/run-release.py'))
BASE, STOCK, SLOT, ARCHIVE, INPUTS, SCRATCH = (SHARED[k] for k in ('BASE', 'STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
require, pin, plain, read_plain, object_json = (SHARED[k] for k in ('require', 'pin', 'plain', 'read_plain', 'object_json'))
ERRORS = SHARED['EXPECTED']
RECEIPT = 'rb-r75-honey-fall-receipt/v1'
AIRBORNE_RECEIPT = 'rb-r75-honey-fall-receipt/v2'
MARKER, PROOF = '.rb-r75-honey-fall', 'r75-honey-fall.json'
KEY = '-Drb.r75HoneyFall.'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': 'rb-r75-honey-fall.jar'}
PACKAGE = 'local/rb112/r75honeyfall/'
PROBE, TRIAL = (PACKAGE + f'R75HoneyFall{name}.class' for name in ('Probe', 'Trial'))
CLASSES = {PROBE, TRIAL, TRIAL.replace('.class', '$Lane.class')}


def hashes(port, probe):
    pins = SHARED['hashes'](port, probe)
    require((STOCK['FORGE'], STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID'], STOCK['FFD_FILE'], pins['ffd']) ==
            (ticks.FORGE, ticks.FFD_VERSION, ticks.FFD_FILE, STAGED['ffd'], FFD_SHA),
            'Use only stock Forge 2859 and the official unmapped FFD 1.7.1 / 9983436')
    return pins


def verify_archives(port, probe):
    production = port.namelist()
    files = probe.namelist()
    data = SHARED['class_bytes']
    require(len(production) == len(set(production)) and not any(name.startswith(PACKAGE) for name in production)
            and len(files) == len(set(files)) and {n for n in files if not n.endswith('/')} == CLASSES | {'META-INF/MANIFEST.MF'},
            'Expected separate production and isolated QA-only sidecar archives')
    require(b'func_180639_a' in data(port, ARCHIVE['PORT']), 'Expected a stock SRG production JAR')
    classes = {name: data(probe, name) for name in CLASSES}
    require(b'func_71371_a' in classes[PROBE] and b'field_70143_R' in classes[TRIAL]
            and b'func_70091_d' in classes[TRIAL], 'Use the rebuilt SRG sidecar JAR with the airborne move witness')


def inputs(args, scratch, pins):
    cache = args.gradle_home.resolve(strict=True)
    sources = {'installer': INPUTS / 'forge-installer.jar', 'ffd': BASE['FFD'], 'port': args.port_jar, 'probe': args.probe_jar}
    paths = {name: path.resolve(strict=True) for name, path in sources.items()}
    require(cache.is_dir() and all(not p.is_relative_to(scratch) for p in (cache, *paths.values())),
            'Keep all input JARs and the existing Gradle cache outside the runtime')
    for name, path in paths.items():
        pin(path, pins[name])
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        verify_archives(port, probe)
    return cache, paths


def configure(profile, nonce):
    plain(profile, directory=True)
    require(not any(os.path.lexists(profile / name) for name in ('saves', PROOF, MARKER)), 'Unexpected existing world or proof')
    with (profile / MARKER).open('xb') as output:
        output.write(SHARED['marker_bytes'](nonce))


def switches(profile, nonce):
    return [f'{KEY}enabled=true', f'{KEY}run={nonce}', f'{KEY}profile={profile}']


def check_inputs(profile, pins, paths, nonce):
    mods = profile / 'mods'
    plain(mods, directory=True)
    actual = set()
    for path in mods.rglob('*'):
        if path.is_dir():
            plain(path, directory=True)
        elif path.suffix.lower() in ('.jar', '.zip'):
            plain(path)
            actual.add(path.relative_to(mods).as_posix())
    require(actual == set(STAGED.values()), 'Unexpected staged mod archive')
    for name, file in STAGED.items():
        plain(mods / file)
        pin(mods / file, pins[name])
    for name, path in paths.items():
        pin(path, pins[name])
    require(read_plain(profile / MARKER, 33) == SHARED['marker_bytes'](nonce), 'Wrong profile nonce')


def trace_path(receipt):
    return receipt.with_name(receipt.stem + '-trace.json')


def validate_raw(raw, nonce, *, require_airborne=False):
    return ticks.validate_trace(object_json(raw, maximum=96 * 1024), nonce, require_airborne=require_airborne)


def can_discard(receipt, published):
    return not receipt['publication_failed'] and ARCHIVE['may_discard'](receipt, published)


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private desktop launcher')
    plain(SCRATCH, directory=True)
    directory = SLOT['receipt_directory'](SCRATCH, None)
    require(directory == SCRATCH.with_name('receipts'), 'Use the established receipts directory')
    plain(directory, directory=True)
    archive = directory / args.receipt_name
    trace = trace_path(archive)
    require(not any(os.path.lexists(path) for path in (archive, trace)), 'Use a fresh receipt name')
    pins = hashes(args.port_sha256, args.probe_sha256)
    cache, paths = inputs(args, SCRATCH, pins)
    receipt = dict(schema=AIRBORNE_RECEIPT, run=uuid4().hex, sha256=pins, status='FAIL', error=None,
                   launch_attempted=False, exit_code=None, child_exit_confirmed=False,
                   inputs_unchanged=False, publication_failed=False)
    root, identity = SLOT['reserve_runtime'](SCRATCH)
    published = False
    try:
        try:
            BASE['launch'](root, cache, pins, paths, receipt, staged=STAGED,
                           configure=lambda profile, _, info: configure(profile, info['run']), switches=switches)
        except ERRORS + (KeyboardInterrupt,) as problem:
            receipt['error'] = SHARED['describe'](problem)
        receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt', 4096)
        receipt['child_exit_confirmed'] = SHARED['confirmed_exit'](receipt)
        if receipt['child_exit_confirmed']:
            try:
                profile = root / 'client'
                raw = read_plain(profile / PROOF, 96 * 1024)
                try:
                    ARCHIVE['publish'](root, trace, raw)
                except ERRORS:
                    receipt['publication_failed'] = True
                    raise
                receipt['trace'] = SHARED['trace_record'](trace, raw)
                receipt['pid'] = SHARED['phase_pid'](receipt)
                require(receipt.get('java_version') == SHARED['JAVA_VERSION'], 'Wrong private Java version')
                validate_raw(raw, receipt['run'], require_airborne=True)
                check_inputs(profile, pins, paths, receipt['run'])
                receipt['inputs_unchanged'] = True
                receipt['save_sha256'] = BASE['saved_world'](profile, ticks.WORLD)
                require(SHARED['valid_save'](receipt['save_sha256']), 'Wrong native save evidence')
                if receipt['error'] is None:
                    receipt['status'] = 'PASS'
            except ERRORS as problem:
                receipt['error'] = receipt['error'] or SHARED['describe'](problem)
        if receipt['status'] != 'PASS':
            receipt['error'] = receipt['error'] or 'Private JVM exit was not confirmed'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 16000)
        receipt['disposition'] = 'discard_after_receipt' if can_discard(receipt, True) else 'retain'
        ARCHIVE['publish'](root, archive, SHARED['json_bytes'](receipt))
        published = True
    finally:
        if can_discard(receipt, published):
            SLOT['discard_runtime'](SCRATCH, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{receipt["status"]}: {archive}')
    if receipt['error']:
        print(receipt['error'], file=sys.stderr)
    return 0 if receipt['status'] == 'PASS' else 1


def verify(receipt, raw, trace, port_sha, probe_sha, *, require_airborne=False):
    schema = receipt.get('schema')
    require(schema in (RECEIPT, AIRBORNE_RECEIPT) and receipt.get('status') == 'PASS' and receipt.get('error') is None
            and receipt.get('publication_failed') is False and receipt.get('inputs_unchanged') is True
            and receipt.get('java_version') == SHARED['JAVA_VERSION'] and receipt.get('disposition') == 'discard_after_receipt'
            and receipt.get('sha256') == hashes(port_sha, probe_sha) and SHARED['valid_save'](receipt.get('save_sha256'))
            and type(receipt.get('pid')) is int and receipt['pid'] == SHARED['phase_pid'](receipt), 'Not a successful pinned R75 receipt')
    require(receipt.get('trace') == SHARED['trace_record'](trace, raw), 'R75 trace file or checksum changed')
    require(not require_airborne or schema == AIRBORNE_RECEIPT, 'Expected a combined R76 airborne receipt')
    airborne = schema == AIRBORNE_RECEIPT
    proof = validate_raw(raw, receipt.get('run'), require_airborne=airborne)
    require((proof['schema'] == ticks.AIRBORNE_SCHEMA) == airborne, 'Receipt and trace disagree on witness scope')
    return proof


def replay(args):
    archive = args.receipt.parent.resolve(strict=True) / args.receipt.name
    receipt = object_json(read_plain(archive))
    trace = trace_path(archive)
    verify(receipt, read_plain(trace, 96 * 1024), trace, args.port_sha256, args.probe_sha256,
           require_airborne=args.require_airborne)
    print(f'PASS_REPLAY: {archive}')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    live, cold = sub.add_parser('run'), sub.add_parser('verify')
    for command in (live, cold):
        command.add_argument('--port-sha256', type=ARCHIVE['digest'], required=True)
        command.add_argument('--probe-sha256', type=ARCHIVE['digest'], required=True)
    live.add_argument('--port-jar', type=Path, required=True)
    live.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    live.add_argument('--receipt-name', type=ARCHIVE['receipt_name'], required=True)
    cold.add_argument('receipt', type=Path)
    cold.add_argument('--require-airborne', action='store_true', help='reject stationary-only v1 receipts')
    args = parser.parse_args()
    try:
        return run(args) if args.command == 'run' else replay(args)
    except ERRORS as problem:
        print(SHARED['describe'](problem), file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
