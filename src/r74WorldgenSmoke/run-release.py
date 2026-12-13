"""Single-slot stock Forge witness for R74 locations or the R76 world-data counterexamples."""
import argparse
from hashlib import sha256
import os
from pathlib import Path
import runpy
import sys
from uuid import uuid4
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
R73 = runpy.run_path(str(HERE.parent / 'r73DataSmoke/run-release.py'))
BASE, STOCK, SLOT, CONTRACT, INPUTS, SCRATCH = (R73[key] for key in ('BASE', 'STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
require, pin, matches, class_bytes, plain, read_plain, object_json, json_bytes = (R73[key] for key in (
    'require', 'pin', 'matches', 'class_bytes', 'plain', 'read_plain', 'object_json', 'json_bytes'))
EXPECTED = R73['EXPECTED']
WORLD, MARKER, PROOF = 'rb112-r74-worldgen', '.rb-r74-worldgen', 'r74-worldgen.json'
SCHEMA, RECEIPT = 'rb-r74-location-smoke/v1', 'rb-r74-location-receipt/v1'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': 'rb-r74-worldgen.jar'}
PACKAGE = 'local/rb112/r74/'
MAIN = PACKAGE + 'R74WorldgenProbe'
LANE = PACKAGE + 'R74WorldgenLane'
DATA_LANE = PACKAGE + 'R76WorldgenDataLane'


def contract(r76=False):
    api = runpy.run_path(str(HERE / ('check_r76_data.py' if r76 else 'check_location.py')))
    require(callable(api.get('prepare')) and callable(api.get('validate')), 'Missing independent worldgen contract')
    return api


def verify_archives(port, probe, *, r76=False):
    prod, entries = port.namelist(), probe.namelist()
    classes = [name for name in entries if name.endswith('.class')]
    require(len(prod) == len(set(prod)) and len(entries) == len(set(entries))
            and not any(name.startswith(PACKAGE) for name in prod)
            and 0 < len(classes) <= 256 and all(name.startswith(PACKAGE) for name in classes),
            'Expected isolated R74 witness and production archives')
    require(all(name + '.class' in classes for name in (MAIN, LANE)), 'Missing witness classes')
    require(CONTRACT['PORT'] in prod and b'func_180639_a' in class_bytes(port, CONTRACT['PORT']), 'Expected stock SRG production archive')
    data = {name: class_bytes(probe, name) for name in classes}
    require(b'func_71410_x' in data[MAIN + '.class'] and b'func_71371_a' in data[MAIN + '.class'], 'Expected stock SRG sidecar')
    if r76:
        require(DATA_LANE.encode('ascii') in data[MAIN + '.class']
                and b'func_175625_s' in data.get(DATA_LANE + '.class', b''), 'Expected the R76 SRG data lane in the sidecar')


def inputs(args, scratch, pins):
    require(STOCK['FORGE'] == '1.12.2-14.23.5.2859' and (STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID']) == ('1.7.1', 9983436),
            'Use official FFD 1.7.1 and Forge 2859')
    cache = args.gradle_home.resolve(strict=True)
    paths = {k: p.resolve(strict=True) for k, p in {'installer': INPUTS / 'forge-installer.jar',
             'ffd': BASE['FFD'], 'port': args.port_jar, 'probe': args.probe_jar}.items()}
    require(cache.is_dir() and not any(p.is_relative_to(scratch) for p in (cache, *paths.values())), 'Input must stay outside the runtime')
    for k, p in paths.items():
        pin(p, pins[k])
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        verify_archives(port, probe, r76=getattr(args, 'lane', 'r74') == 'r76')
    return cache, paths


def configure(profile, nonce, api):
    plain(profile, directory=True)
    api['prepare'](profile)
    world = profile / 'saves' / WORLD
    if os.path.lexists(world):
        plain(world, directory=True)
    require(not any(os.path.lexists(world / name) for name in ('level.dat', 'level.dat_old', 'region')),
            'Cannot run against an existing native world')
    require(not os.path.lexists(profile / PROOF), 'Unexpected prior native proof')
    with (profile / MARKER).open('xb') as marker:
        marker.write(R73['marker_bytes'](nonce))


def checked_inputs(profile, pins, paths, nonce):
    mods = profile / 'mods'
    plain(mods, directory=True)
    actual = set()
    for path in mods.rglob('*'):
        if path.is_dir():
            plain(path, directory=True)
        elif path.suffix.lower() in ('.jar', '.zip'):
            plain(path)
            actual.add(path.relative_to(mods).as_posix())
    require(actual == set(STAGED.values()), 'Unexpected staged mod')
    for k, name in STAGED.items():
        pin(mods / name, pins[k])
    for k, path in paths.items():
        pin(path, pins[k])
    require(read_plain(profile / MARKER, 33) == R73['marker_bytes'](nonce), 'Wrong run marker')


def validate_trace(raw, nonce, api):
    proof = object_json(raw)
    section = api.get('TRACE_SECTION', 'location')
    require(matches(R73['NONCE'], nonce) and proof.get('schema') == api.get('TRACE_SCHEMA', SCHEMA)
            and proof.get('run') == nonce, 'Wrong trace identity')
    require(proof.get('status') == 'MEASURED', 'Native witness failed: ' + str(proof.get('error'))[:4096])
    require(set(proof) == {'schema', 'run', 'status', 'world', 'player', 'world_tick', section}
            and proof['world'] == WORLD and matches(R73['PLAYER'], proof['player'])
            and type(proof['world_tick']) is int and proof['world_tick'] > 0 and type(proof[section]) is dict,
            'Wrong native world or incomplete trace')
    require(api['validate'](proof[section]) is not False,
            'Independent R76 data contract failed' if section == 'data' else 'Independent location contract failed')
    if section == 'data':
        require(proof[section]['steps'][0]['world_tick'] == proof['world_tick'], 'R76 envelope tick disagrees with its samples')
    return proof


def trace_path(archive):
    return archive.with_name(archive.stem + '-trace.json')


def can_discard(receipt, published):
    return not receipt['publication_failures'] and CONTRACT['may_discard'](receipt, published)


def runtime_switches(profile, run, r76):
    switches = ['-Drb.r74Worldgen.enabled=true', f'-Drb.r74Worldgen.run={run}', f'-Drb.r74Worldgen.profile={profile}']
    if r76:
        switches.append('-Drb.r74Worldgen.r76Data=true')
    return switches


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private desktop launcher')
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH and scratch.is_dir(), 'Validation run directory was redirected or missing')
    directory = SLOT['receipt_directory'](scratch, None)
    require(directory == scratch.with_name('receipts') and directory.is_dir(), 'Use the existing sibling receipts directory')
    archive = directory / args.receipt_name
    trace = trace_path(archive)
    require(not any(os.path.lexists(path) for path in (archive, trace)), 'Evidence name already used')
    pins = R73['hashes'](args.port_sha256, args.probe_sha256)
    cache, paths = inputs(args, scratch, pins)
    r76 = getattr(args, 'lane', 'r74') == 'r76'
    api = contract(True) if r76 else contract()
    nonce = uuid4().hex
    receipt = {'schema': api.get('RECEIPT_SCHEMA', RECEIPT), 'run': nonce, 'sha256': pins, 'status': 'FAIL', 'error': None,
               'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False,
               'inputs_unchanged': False, 'publication_failures': {}}
    root, identity = SLOT['reserve_runtime'](scratch)
    published = False
    try:
        try:
            BASE['launch'](root, cache, pins, paths, receipt, staged=STAGED,
                           configure=lambda profile, _, info: configure(profile, info['run'], api),
                           switches=lambda profile, run: runtime_switches(profile, run, r76))
        except EXPECTED + (KeyboardInterrupt,) as problem:
            receipt['error'] = R73['describe'](problem)
        receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt', 4096)
        receipt['child_exit_confirmed'] = R73['confirmed_exit'](receipt)
        if receipt['child_exit_confirmed']:
            try:
                profile = root / 'client'
                if os.path.lexists(profile / PROOF):
                    raw = read_plain(profile / PROOF)
                    try:
                        CONTRACT['publish'](root, trace, raw)
                    except EXPECTED as problem:
                        receipt['publication_failures'][trace.name] = R73['describe'](problem)
                        raise
                    receipt['trace'] = R73['trace_record'](trace, raw)
                else:
                    raise ValueError('Missing native proof')
                receipt['pid'] = R73['phase_pid'](receipt)
                require(receipt.get('java_version') == R73['JAVA_VERSION'], 'Wrong private JVM version')
                validate_trace(raw, nonce, api)
                checked_inputs(profile, pins, paths, nonce)
                receipt['inputs_unchanged'] = True
                receipt['save_sha256'] = BASE['saved_world'](profile, WORLD)
                require(R73['valid_save'](receipt['save_sha256']), 'Wrong native saved-world evidence')
                if receipt['error'] is None:
                    receipt['status'] = 'PASS'
            except EXPECTED as problem:
                receipt['error'] = receipt['error'] or R73['describe'](problem)
        if receipt['status'] != 'PASS':
            receipt['error'] = receipt['error'] or 'Private JVM exit was not confirmed'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 16000)
        receipt['disposition'] = 'discard_after_receipt' if can_discard(receipt, True) else 'retain'
        CONTRACT['publish'](root, archive, json_bytes(receipt))
        published = True
    finally:
        if can_discard(receipt, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{receipt["status"]}: {archive}')
    if receipt['error'] is not None:
        print(receipt['error'], file=sys.stderr)
    return 0 if receipt['status'] == 'PASS' else 1


def replay(args):
    archive = args.receipt.parent.resolve(strict=True) / args.receipt.name
    receipt = object_json(read_plain(archive))
    api = contract(True) if getattr(args, 'lane', 'r74') == 'r76' else contract()
    require(receipt.get('schema') == api.get('RECEIPT_SCHEMA', RECEIPT) and receipt.get('status') == 'PASS' and receipt.get('error') is None
            and receipt.get('publication_failures') == {} and receipt.get('inputs_unchanged') is True
            and receipt.get('java_version') == R73['JAVA_VERSION'] and receipt.get('disposition') == 'discard_after_receipt'
            and receipt.get('sha256') == R73['hashes'](args.port_sha256, args.probe_sha256)
            and R73['valid_save'](receipt.get('save_sha256')) and type(receipt.get('pid')) is int
            and receipt['pid'] == R73['phase_pid'](receipt), 'Not a successful pinned receipt for this lane')
    trace = trace_path(archive)
    raw = read_plain(trace)
    require(receipt.get('trace') == R73['trace_record'](trace, raw), 'Native trace checksum changed')
    validate_trace(raw, receipt.get('run'), api)
    print(f'PASS_REPLAY: {archive}')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    live, verify = (sub.add_parser(name) for name in ('run', 'verify'))
    for command in (live, verify):
        command.add_argument('--lane', choices=('r74', 'r76'), default='r74')
        command.add_argument('--port-sha256', type=CONTRACT['digest'], required=True)
        command.add_argument('--probe-sha256', type=CONTRACT['digest'], required=True)
    live.add_argument('--port-jar', type=Path, required=True)
    live.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    live.add_argument('--receipt-name', type=CONTRACT['receipt_name'], required=True)
    verify.add_argument('receipt', type=Path)
    args = parser.parse_args()
    try:
        return run(args) if args.command == 'run' else replay(args)
    except EXPECTED as problem:
        print(R73['describe'](problem), file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
