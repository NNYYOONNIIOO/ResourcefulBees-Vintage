"""Run or replay R72 in the existing private stock Forge / FFD 1.7.1 client slot."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import struct
import sys
from uuid import uuid4
from zipfile import ZipFile
import zlib


HERE = Path(__file__).resolve().parent
BASE = runpy.run_path(str(HERE.parent / 'r67DataClient/run-release.py'))
STOCK, SLOT, CONTRACT, INPUTS, SCRATCH = (BASE[k] for k in ('STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
EXPECTED = BASE['EXPECTED'] + (IndexError,)
require, read, strict, pin = (BASE[k] for k in ('require', 'read', 'strict_json', 'pinned'))
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'jei': BASE['JEI_FILE'], 'probe': 'rb-r72-parity.jar'}
LANES = ('courier', 'centrifuge', 'beebox', 'apiary', 'honeypot', 'beepedia', 'locator', 'hivebreak')
CLIENT_SCREENS = {'centrifuge': 'mezz.jei.gui.recipes.RecipesGui',
                  'beepedia': 'com.teamresourceful.resourcefulbees.client.GuiBeepedia'}
CLIENT_LANES = tuple(CLIENT_SCREENS)
PACKAGE = 'local/rb112/r72/'
WORLD = 'rb112-r72-parity'
SCHEMA = 'rb-r72-parity/v1'
RECEIPT = 'rb-r72-parity-receipt/v1'
PROOF_FILE = 'r72-parity-proof.json'
MARKER = '.rb-r72-parity'
TRACE_LIMIT, FRAME_LIMIT = 512 * 1024, 4 * 1024 * 1024
FRAME_WIDTH, FRAME_HEIGHT = 1024, 768


def lane_list(value):
    names = value.split(',')
    if len(names) != len(set(names)) or not all(n in LANES for n in names):
        raise argparse.ArgumentTypeError(f'Use distinct names from {", ".join(LANES)}')
    return [n for n in LANES if n in names]


def client_lanes(lanes):
    return [name for name in CLIENT_LANES if name in lanes]


def server_lanes(lanes):
    # Both visual lanes also run a server witness in R72Probe.Run.
    return [name for name in LANES if name in lanes]


def witness_classes(lanes):
    return ['R72Probe', 'R72Probe$Run', 'R72Probe$Lane',
            *(f'R72{name.capitalize()}Lane' for name in server_lanes(lanes)),
            *(f'R72{name.capitalize()}Client' for name in client_lanes(lanes))]


def verify_witness_archives(probe, port, lanes):
    entries = probe.namelist()
    prefix = bytes.fromhex('cafebabe00000034')
    classes = witness_classes(lanes)
    missing = [PACKAGE + name + '.class' for name in classes if PACKAGE + name + '.class' not in entries]
    require(len(entries) == len(set(entries)) and all(n.startswith(PACKAGE) for n in entries if n.endswith('.class'))
            and not any(n.startswith(PACKAGE) for n in port.namelist()), 'Expected a separate R72 sidecar')
    require(not missing, f'Missing selected R72 witnesses: {missing}')
    require(all(probe.read(PACKAGE + name + '.class').startswith(prefix) for name in classes)
            and b'func_71410_x' in probe.read(PACKAGE + 'R72Probe.class'), 'Expected all Java 8 SRG witnesses')


def pins(port, probe):
    return {'installer': CONTRACT['FORGE_SHA'], 'port': port, 'ffd': STOCK['FFD_SHA256'], 'jei': BASE['JEI_SHA'], 'probe': probe}


def inputs(args, cache, expected):
    paths = {'installer': INPUTS / 'forge-installer.jar', 'port': args.port_jar, 'ffd': BASE['FFD'], 'probe': args.probe_jar,
             'jei': STOCK['cached_jar'](cache, BASE['JEI_COORD'], BASE['JEI_FILE'])}
    paths = {key: path.resolve(strict=True) for key, path in paths.items()}
    for key, path in paths.items():
        pin(path, expected[key])
    with ZipFile(paths['probe']) as probe, ZipFile(paths['port']) as port:
        verify_witness_archives(probe, port, args.lanes)
    return paths


def check_row(row, name, client=False):
    require(type(row) is dict and row.get('status') == 'PASS', f'{name}: {row}')
    expected_keys = {'status', 'evidence'} | ({'screen', 'screenshot', 'client_ticks'} if client else set())
    require(set(row) == expected_keys and type(row['evidence']) is dict and bool(row['evidence']), f'{name}: no native measurements')
    if client:
        require(type(row['client_ticks']) is int and 0 < row['client_ticks'] <= 240
                and row['screen'] == CLIENT_SCREENS[name] and row['screenshot'] == f'r72-{name}.png',
                f'{name}: expected a captured native client screen')
    return row['evidence']


def read_contract(name):
    return runpy.run_path(str(HERE / f'check_{name}.py'))


def load_contracts(lanes):
    contracts = {}
    for name in server_lanes(lanes):
        try:
            contract = read_contract(name)
        except (ImportError, OSError, SyntaxError) as problem:
            raise ValueError(f'{name}: cannot load evidence checker: {problem}') from problem
        entries = ('validate', 'validate_client') if name in CLIENT_LANES else ('validate',)
        for entry in entries:
            require(callable(contract.get(entry)), f'{name}: missing evidence checker entry point {entry}')
        contracts[name] = contract
    return contracts


def validate_trace(raw, nonce, lanes, contract_loader=read_contract):
    proof = strict(raw)
    require(type(proof) is dict and isinstance(nonce, str) and re.fullmatch(r'[0-9a-f]{32}', nonce)
            and proof.get('schema') == SCHEMA and proof.get('run') == nonce, 'Wrong trace schema or nonce')
    require(proof.get('status') == 'COMPLETE' and 'error' not in proof, f"Sidecar failed: {proof.get('error')}")
    world = proof.get('server')
    require(type(world) is dict, 'Missing native world evidence')
    player = world.get('player')
    require(world.get('world') == WORLD and type(world.get('seed')) is int and world['seed'] == 9983436
            and world.get('transport') == 'integrated_local_channel' and world.get('terrain') == 'prepared_stone_platforms'
            and isinstance(player, str) and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', player),
            'Wrong world, owner or fixture terrain')
    start, end, reload_at = (world[key] for key in ('start_tick', 'end_tick', 'native_reload_tick'))
    require(all(type(t) is int for t in (start, end, reload_at)) and start > 0 and end - start == 400 and reload_at == start
            and world.get('vanilla_loot_refreshed') is True, 'Missing native clock or /reload evidence')
    server, client = world.get('lanes'), proof.get('client')
    require(type(server) is dict and type(client) is dict, 'Server and client lane evidence must be objects')
    require(list(server) == server_lanes(lanes) and list(client) == client_lanes(lanes),
            f'Wrong lane sets: {list(server)}, {list(client)}')
    failures, contracts = {}, {}
    for rows, validator in ((server, 'validate'), (client, 'validate_client')):
        for name, row in rows.items():
            phase = 'client' if validator == 'validate_client' else 'server'
            try:
                evidence = check_row(row, name, phase == 'client')
                if name not in contracts:
                    contracts[name] = contract_loader(name)
                require(contracts[name][validator](evidence, world) is not False, 'Validator returned false')
            except EXPECTED as problem:
                failures[f'{name}/{phase}'] = f'{type(problem).__name__}: {problem}'
    return proof, failures


def png(path):
    raw = read(path, FRAME_LIMIT)
    error = f'Incomplete or corrupt native framebuffer: {path.name}'
    require(len(raw) > 4096 and raw.startswith(bytes.fromhex('89504e470d0a1a0a')), error)
    # ScreenShotHelper / ImageIO writes non-interlaced RGB: IHDR, one or more IDATs, then IEND.
    offset, compressed = 8, bytearray()
    while offset + 12 <= len(raw):
        size, kind = struct.unpack_from('>I4s', raw, offset)
        end = offset + 12 + size
        require(end <= len(raw) and zlib.crc32(raw[offset + 4:end - 4]) == struct.unpack_from('>I', raw, end - 4)[0], error)
        data = raw[offset + 8:end - 4]
        if offset == 8:
            require(kind == b'IHDR' and data == struct.pack('>IIBBBBB', FRAME_WIDTH, FRAME_HEIGHT, 8, 2, 0, 0, 0), error)
        elif kind == b'IDAT':
            compressed.extend(data)
        else:
            require(kind == b'IEND' and size == 0 and end == len(raw), error)
            break
        offset = end
    else:
        raise ValueError(error)
    stride = 1 + FRAME_WIDTH * 3
    pixel_bytes = FRAME_HEIGHT * stride
    inflate = zlib.decompressobj()
    try:
        scanlines = inflate.decompress(compressed, pixel_bytes + 1)
    except zlib.error as problem:
        raise ValueError(error) from problem
    require(len(scanlines) == pixel_bytes and inflate.eof and not inflate.unused_data
            and all(filter_byte <= 4 for filter_byte in scanlines[::stride]), error)
    return raw


def valid_save(hashes):
    return (type(hashes) is dict and 'level.dat' in hashes and len(hashes) >= 2
            and all(isinstance(k, str) and (k == 'level.dat' or re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', k))
                    and isinstance(v, str) and re.fullmatch(r'[0-9a-f]{64}', v) for k, v in hashes.items()))


def frame_path(archive, name):
    return archive.with_name(f'{archive.stem}-{name}.png')


def frame_record(path, raw):
    return {'file': path.name, 'sha256': sha256(raw).hexdigest(), 'width': FRAME_WIDTH, 'height': FRAME_HEIGHT}


def configure(profile, _, receipt):
    with (profile / MARKER).open('xb') as marker:
        marker.write((receipt['run'] + '\n').encode('ascii'))


def publish_artifact(root, path, raw, receipt):
    try:
        CONTRACT['publish'](root, path, raw)
    except OSError as problem:
        error = f'{type(problem).__name__}: {problem}'
        receipt['publication_failures'][path.name] = error
        receipt['error'] = receipt['error'] or f'Could not publish {path.name}: {error}'
        return False
    return True


def may_discard(receipt, published):
    # The receipt alone is not enough if we could not preserve a collected trace or frame.
    return not receipt['publication_failures'] and CONTRACT['may_discard'](receipt, published)


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private-desktop launcher')
    expected = pins(args.port_sha256, args.probe_sha256)
    cache = args.gradle_home.resolve(strict=True)
    paths = inputs(args, cache, expected)
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH, 'Validation run directory was redirected')
    directory = SLOT['receipt_directory'](scratch, None)
    require(directory.is_dir(), 'Use the existing sibling receipts directory')
    archive = directory / args.receipt_name
    trace = archive.with_name(archive.stem + '-trace.json')
    for path in (archive, trace, *(frame_path(archive, name) for name in client_lanes(args.lanes))):
        require(not path.exists() and not path.is_symlink(), f'Receipt output already exists: {path.name}')
    contracts = load_contracts(args.lanes)
    root, identity = SLOT['reserve_runtime'](scratch)
    receipt = {'schema': RECEIPT, 'run': uuid4().hex, 'status': 'FAIL', 'sha256': expected, 'lanes': args.lanes,
               'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'inputs_unchanged': False,
               'error': None, 'frames': {}, 'lane_failures': {}, 'publication_failures': {}}
    published = False
    try:
        try:
            BASE['launch'](root, cache, expected, paths, receipt, staged=STAGED, configure=configure,
                           switches=lambda profile, nonce: ['-Drb.r72Parity.enabled=true', f'-Drb.r72Parity.run={nonce}',
                                                            f'-Drb.r72Parity.profile={profile}', f"-Drb.r72Parity.lanes={','.join(args.lanes)}"])
        except EXPECTED + (KeyboardInterrupt,) as problem:
            receipt['error'] = f'{type(problem).__name__}: {problem}'
        receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt', 4096)
        receipt['child_exit_confirmed'] = (receipt['launch_attempted']
                                           and CONTRACT['exit_witness'](receipt['exit_code'], receipt['desktop_witness']))
        if receipt['child_exit_confirmed']:
            try:
                profile = root / 'client'
                raw = read(profile / PROOF_FILE, TRACE_LIMIT)
                if publish_artifact(root, trace, raw, receipt):
                    receipt['trace'] = {'file': trace.name, 'sha256': sha256(raw).hexdigest()}
                require(receipt['exit_code'] == 0, f"Client exited {receipt['exit_code']}")
                proof, receipt['lane_failures'] = validate_trace(raw, receipt['run'], args.lanes, contracts.__getitem__)
                for name in client_lanes(args.lanes):
                    row = proof['client'][name]
                    if type(row) is not dict or row.get('status') != 'PASS':
                        continue
                    location = frame_path(archive, name)
                    try:
                        image = png(profile / f'r72-{name}.png')
                    except (OSError, ValueError) as problem:
                        key = f'{name}/client'
                        error = f'{type(problem).__name__}: {problem}'
                        if key in receipt['lane_failures']:
                            error = f"{receipt['lane_failures'][key]}; {error}"
                        receipt['lane_failures'][key] = error
                        continue
                    if publish_artifact(root, location, image, receipt):
                        receipt['frames'][name] = frame_record(location, image)
                receipt['save_sha256'] = BASE['saved_world'](profile, WORLD)
                require(valid_save(receipt['save_sha256']), 'Missing native Anvil world hashes')
                mods = profile / 'mods'
                require({p.relative_to(mods).as_posix() for p in mods.rglob('*.jar')} == set(STAGED.values()), 'Unexpected staged mod')
                for key, path in paths.items():
                    pin(path, expected[key])
                for key, name in STAGED.items():
                    pin(mods / name, expected[key])
                receipt['inputs_unchanged'] = True
                require(not receipt['lane_failures'], 'One or more independent native/client measurements failed')
                if receipt['error'] is None:
                    receipt['status'] = 'PASS'
            except EXPECTED as problem:
                receipt['error'] = receipt['error'] or f'{type(problem).__name__}: {problem}'
        if receipt['status'] != 'PASS':
            receipt['error'] = receipt['error'] or 'Private JVM exit was not confirmed'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 34000)
        receipt['disposition'] = 'discard_after_receipt' if may_discard(receipt, True) else 'retain'
        CONTRACT['publish'](root, archive, (json.dumps(receipt, indent=2, ensure_ascii=False) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(receipt, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{receipt['status']}: {archive}")
    for name, error in receipt['lane_failures'].items():
        print(f'{name}: {error}', file=sys.stderr)
    return 0 if receipt['status'] == 'PASS' else 1


def replay(args):
    receipt = strict(read(args.receipt, TRACE_LIMIT))
    require(type(receipt) is dict and receipt.get('schema') == RECEIPT
            and receipt.get('status') == 'PASS' and receipt.get('error') is None
            and receipt.get('sha256') == pins(args.port_sha256, args.probe_sha256) and receipt.get('lanes') == args.lanes
            and receipt.get('lane_failures') == {} and receipt.get('publication_failures', {}) == {}
            and type(receipt.get('exit_code')) is int and receipt['exit_code'] == 0
            and isinstance(receipt.get('desktop_witness'), str) and CONTRACT['exit_witness'](0, receipt['desktop_witness'])
            and receipt.get('disposition') == 'discard_after_receipt'
            and all(receipt.get(k) is True for k in ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
            and valid_save(receipt['save_sha256']), 'Not a successful receipt for exactly these pins and lanes')
    trace = args.receipt.with_name(args.receipt.stem + '-trace.json')
    raw = read(trace, TRACE_LIMIT)
    require(receipt['trace'] == {'file': trace.name, 'sha256': sha256(raw).hexdigest()}, 'Native trace checksum changed')
    contracts = load_contracts(args.lanes)
    _, failures = validate_trace(raw, receipt['run'], args.lanes, contracts.__getitem__)
    require(not failures, f'Native evidence did not replay: {failures}')
    frames = receipt.get('frames')
    require(type(frames) is dict and list(frames) == client_lanes(args.lanes), 'Wrong framebuffer set')
    for name, frame in frames.items():
        path = frame_path(args.receipt, name)
        require(frame == frame_record(path, png(path)), f'Framebuffer checksum changed: {name}')
    print(f'PASS_REPLAY: {args.receipt}')
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    sub = cli.add_subparsers(dest='command', required=True)
    live, verify = (sub.add_parser(name) for name in ('run', 'verify'))
    for cmd in (live, verify):
        cmd.add_argument('--lanes', type=lane_list, default=list(LANES))
        cmd.add_argument('--port-sha256', type=CONTRACT['digest'], required=True)
        cmd.add_argument('--probe-sha256', type=CONTRACT['digest'], required=True)
    live.add_argument('--port-jar', type=Path, required=True)
    live.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    live.add_argument('--receipt-name', type=CONTRACT['receipt_name'], required=True)
    verify.add_argument('receipt', type=Path)
    args = cli.parse_args()
    try:
        return run(args) if args.command == 'run' else replay(args)
    except EXPECTED as problem:
        print(f'{type(problem).__name__}: {problem}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
