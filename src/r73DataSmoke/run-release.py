"""Run or verify the two-JVM R73 data witness on stock Forge 2859 / FFD 1.7.1."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
BASE = runpy.run_path(str(HERE.parent / 'r67DataClient/run-release.py'))
STOCK, SLOT, CONTRACT, INPUTS, SCRATCH = (BASE[k] for k in ('STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
require, read, strict, pin = (BASE[k] for k in ('require', 'read', 'strict_json', 'pinned'))
EXPECTED = BASE['EXPECTED'] + (ImportError, RecursionError, SyntaxError)
LIVE_ERRORS = EXPECTED + (KeyboardInterrupt,)
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': 'rb-r73-data.jar'}
PACKAGE = 'local/rb112/r73/'
MAIN = PACKAGE + 'R73DataProbe'
CLASSES = (MAIN, PACKAGE + 'R73WorldgenLane', PACKAGE + 'R73CraftingLane')
WORLD, MARKER = 'rb112-r73-data', '.rb-r73-data'
SCHEMA, RECEIPT = 'rb-r73-data/v1', 'rb-r73-data-receipt/v1'
PHASES, LANES = ('write', 'read'), ('worldgen', 'crafting')
PROOF_FILES = {phase: f'r73-data-{phase}.json' for phase in PHASES}
PROPERTY = '-Drb.r73Data.'
LIMIT, SPEC_LIMIT, CLASS_LIMIT = BASE['LIMIT'], 128 * 1024, 2 * 1024 * 1024
REGION = re.compile(r'region/r\.-?[0-9]+\.-?[0-9]+\.mca')
HEX = re.compile(r'[0-9a-f]{64}')
NONCE = re.compile(r'[0-9a-f]{32}')
PLAYER = re.compile(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}')
JAVA_8_CLASS = bytes.fromhex('cafebabe00000034')
JAVA_VERSION = 'java version "1.8.0_202"'


def hashes(port, probe):
    return {'installer': CONTRACT['FORGE_SHA'], 'port': port, 'ffd': STOCK['FFD_SHA256'], 'probe': probe}


def matches(pattern, value):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def class_bytes(jar, name):
    info = jar.getinfo(name)
    require(8 < info.file_size <= CLASS_LIMIT, f'Invalid class size: {name}')
    data = jar.read(info)
    require(data.startswith(JAVA_8_CLASS), f'Not a Java 8 class: {name}')
    return data


def verify_archives(port, probe):
    production, entries = port.namelist(), probe.namelist()
    classes = [name for name in entries if name.endswith('.class')]
    require(len(production) == len(set(production)) and len(entries) == len(set(entries))
            and not any(name.startswith(PACKAGE) for name in production)
            and 0 < len(classes) <= 256 and all(name.startswith(PACKAGE) for name in classes),
            'Expected an isolated R73 witness archive and a separate production archive')
    missing = [name + '.class' for name in CLASSES if name + '.class' not in entries]
    require(not missing, f'Missing R73 witness classes: {missing}')
    require(CONTRACT['PORT'] in production and b'func_180639_a' in class_bytes(port, CONTRACT['PORT']),
            'Expected the stock SRG production release')
    srg = False
    for name in classes:
        data = class_bytes(probe, name)
        if name == MAIN + '.class' or name.startswith(MAIN + '$'):
            srg |= b'func_71410_x' in data or b'func_71371_a' in data
    require(srg, 'Expected the SRG R73 sidecar, not the MCP build')


def inputs(args, scratch, pins):
    require(STOCK['FORGE'] == '1.12.2-14.23.5.2859' and
            (STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID']) == ('1.7.1', 9983436),
            'Use stock Forge 2859 and official FFD 1.7.1 (9983436)')
    cache = args.gradle_home.resolve(strict=True)
    artifacts = {'installer': INPUTS / 'forge-installer.jar', 'port': args.port_jar,
                 'ffd': BASE['FFD'], 'probe': args.probe_jar}
    paths = {key: path.resolve(strict=True) for key, path in artifacts.items()}
    require(cache.is_dir() and not any(p.is_relative_to(scratch) for p in (cache, *paths.values())),
            'Keep input archives and the existing Gradle cache outside the runtime')
    for key, path in paths.items():
        pin(path, pins[key])
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        verify_archives(port, probe)
    return cache, paths


def json_bytes(value):
    return (json.dumps(value, indent=2, allow_nan=False) + '\n').encode('utf-8')


def object_json(raw, maximum=LIMIT):
    require(type(raw) is bytes and 0 < len(raw) <= maximum and raw.endswith(b'\n'), 'Invalid JSON evidence size or terminator')
    result = strict(raw.decode('utf-8'))
    require(type(result) is dict, 'JSON evidence must be an object')
    # Also reject floating point overflow (e.g. 1e999), not just JSON NaN/Infinity tokens.
    json.dumps(result, allow_nan=False)
    return result


def describe(problem):
    return f'{type(problem).__name__}: {problem}'[:4096]


def validate_trace(raw, nonce, phase):
    proof = object_json(raw)
    require(phase in PHASES and matches(NONCE, nonce) and proof.get('schema') == SCHEMA
            and proof.get('run') == nonce and proof.get('phase') == phase, 'Wrong proof schema, nonce or phase')
    if proof.get('status') == 'FAIL':
        error = proof.get('error')
        require(isinstance(error, str) and error.strip(), f'{phase}: missing sidecar error')
        raise ValueError(f'{phase}: sidecar failed: {error[:4096]}')
    require(proof.get('status') == 'COMPLETE' and 'error' not in proof, f'{phase}: wrong completion status')
    tick, player = proof.get('world_tick'), proof.get('player')
    require(proof.get('world') == WORLD and matches(PLAYER, player) and player != '00000000-0000-0000-0000-000000000000'
            and type(tick) is int and 0 < tick < 2**63, f'{phase}: wrong world, player UUID or native clock')
    rows = proof.get('lanes')
    require(type(rows) is dict and set(rows) == set(LANES), f'{phase}: wrong lane set')
    failures, malformed = {}, []
    for name in LANES:
        row = rows[name]
        if (type(row) is dict and set(row) == {'status', 'error'} and row['status'] == 'FAIL'
                and isinstance(row['error'], str) and row['error'].strip()):
            failures[f'{phase}/{name}'] = row['error'][:4096]
        elif not (type(row) is dict and set(row) == {'status', 'evidence'} and row['status'] == 'PASS'
                  and type(row['evidence']) is dict and row['evidence']):
            failures[f'{phase}/{name}'] = 'Invalid lane row: expected PASS with evidence or FAIL with an error'
            malformed.append(name)
    return proof, failures, malformed


def validate_pair(writer, reader, contracts, failures):
    require(reader['world'] == writer['world'] and reader['player'] == writer['player']
            and reader['world_tick'] > writer['world_tick'], 'Reader did not reopen the same player/world at a later native tick')
    write_meta, read_meta = ({key: value for key, value in p.items() if key != 'lanes'} for p in (writer, reader))
    for lane in LANES:
        if any(f'{phase}/{lane}' in failures for phase in PHASES):
            continue
        try:
            result = contracts[lane]['validate_pair'](writer['lanes'][lane]['evidence'], reader['lanes'][lane]['evidence'],
                                                       write_meta.copy(), read_meta.copy())
            require(result is not False, 'Checker returned false')
        except EXPECTED as problem:
            failures[f'pair/{lane}'] = describe(problem)


def read_contract(lane):
    return runpy.run_path(str(HERE / f'check_{lane}.py'))


def load_contracts(*, provision):
    contracts = {}
    for lane in LANES:
        try:
            contract = read_contract(lane)
        except (ImportError, OSError, SyntaxError) as problem:
            raise ValueError(f'{lane}: cannot load lane contract: {problem}') from problem
        for hook in ('prepare', 'validate_pair') if provision else ('validate_pair',):
            require(callable(contract.get(hook)), f'{lane}: missing lane hook {hook}')
        contracts[lane] = contract
    return contracts


def exists(path):
    return os.path.lexists(path)


def plain(path, *, directory=False):
    info = path.lstat()
    kind = stat.S_ISDIR if directory else stat.S_ISREG
    require(kind(info.st_mode) and not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)
            and path.resolve(strict=True) == path.absolute(), f'Not a private regular path: {path}')
    return info.st_size


def read_plain(path, maximum=LIMIT):
    plain(path)
    return read(path, maximum)


def marker_bytes(nonce):
    return (nonce + '\n').encode('ascii')


def configure(profile, nonce, contracts):
    plain(profile, directory=True)
    for lane in LANES:
        contracts[lane]['prepare'](profile)
    world = profile / 'saves' / WORLD
    if exists(world):
        plain(world, directory=True)  # A fixture data pack may exist before the first world creation.
    require(not any(exists(world / name) for name in ('level.dat', 'level.dat_old', 'region')),
            'Writer fixture has pre-existing native world data')
    require(not any(exists(profile / name) for name in PROOF_FILES.values()), 'Unexpected pre-existing phase proof')
    with (profile / MARKER).open('xb') as marker:
        marker.write(marker_bytes(nonce))


def switches(profile, nonce, phase):
    return [f'{PROPERTY}enabled=true', f'{PROPERTY}run={nonce}', f'{PROPERTY}profile={profile}', f'{PROPERTY}phase={phase}']


def read_spec(raw, profile, nonce):
    spec = object_json(raw, SPEC_LIMIT)
    args = spec.get('args')
    require(type(args) is list and all(type(arg) is str for arg in args) and '-cp' in args
            and spec.get('cwd') == str(profile), 'Unexpected private writer launch spec')
    require([arg for arg in args if arg.startswith(PROPERTY)] == switches(profile, nonce, 'write')
            and all(arg in args[:args.index('-cp')] for arg in switches(profile, nonce, 'write')),
            'Wrong private writer phase switches')
    args[args.index(f'{PROPERTY}phase=write')] = f'{PROPERTY}phase=read'
    return json_bytes(spec)


def check_staged(profile, pins, nonce):
    mods = profile / 'mods'
    plain(mods, directory=True)
    # Forge can also discover zipped mods and version-specific subdirectories.
    actual = set()
    for path in mods.rglob('*'):
        if path.is_dir():
            plain(path, directory=True)
        if path.suffix.lower() in ('.jar', '.zip'):
            actual.add(path.relative_to(mods).as_posix())
    require(actual == set(STAGED.values()), 'Unexpected staged mods in the no-JEI profile')
    for key, name in STAGED.items():
        plain(mods / name)
        pin(mods / name, pins[key])
    require(read_plain(profile / MARKER, 33) == marker_bytes(nonce), 'Wrong private profile marker')


def check_inputs(profile, pins, paths, nonce):
    check_staged(profile, pins, nonce)
    for key, path in paths.items():
        pin(path, pins[key])


def valid_save(value):
    return (type(value) is dict and 1 < len(value) <= 257 and 'level.dat' in value
            and all((name == 'level.dat' or matches(REGION, name)) and matches(HEX, digest)
                    for name, digest in value.items()))


def native_save(profile):
    world = profile / 'saves' / WORLD
    region = world / 'region'
    plain(world, directory=True)
    plain(region, directory=True)
    level = world / 'level.dat'
    require(0 < plain(level) <= 8 * 1024 * 1024, 'Missing or oversized level.dat')
    regions = sorted(region.glob('*.mca'))
    require(len(regions) <= 256, 'Too many region files for the owned world')
    result = {'level.dat': STOCK['sha'](level, 'sha256')}
    for path in regions:
        relative = path.relative_to(world).as_posix()
        size = plain(path)
        require(matches(REGION, relative) and 8192 <= size <= 128 * 1024 * 1024, 'Invalid Anvil region path or size')
        if size > 8192:  # An empty region header is not evidence of a saved chunk.
            result[relative] = STOCK['sha'](path, 'sha256')
    require(valid_save(result), 'Missing native Anvil save hashes')
    return result


def state():
    return {'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False}


def desktop_path(root, phase):
    return root / ('desktop.txt' if phase == 'write' else 'desktop-read.txt')


def log_path(root, phase):
    return root / ('client.log' if phase == 'write' else 'client-read.log')


def confirmed_exit(phase):
    code, witness = phase.get('exit_code'), phase.get('desktop_witness')
    return (phase.get('launch_attempted') is True and type(code) is int and isinstance(witness, str)
            and CONTRACT['exit_witness'](code, witness))


def phase_pid(phase):
    require(phase.get('child_exit_confirmed') is True and confirmed_exit(phase) and phase['exit_code'] == 0,
            'Private JVM did not exit normally with a confirmed child status')
    return int(re.search(r'^Private child PID: ([1-9][0-9]*)$', '\n'.join(phase['desktop_witness'].splitlines()), re.M)[1])


def launch_read(root, spec, phase):
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(root / 'tmp')) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(root / 'home'))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | isolated
    log = log_path(root, 'read')
    require(not exists(log), 'Read JVM log already exists')
    with desktop_path(root, 'read').open('xb') as output:
        phase['launch_attempted'] = True
        phase['exit_code'] = subprocess.run([sys.executable, '-B', str(BASE['LAUNCHER']), str(spec), str(log)],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=output,
                                            stderr=subprocess.STDOUT, timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def trace_path(archive, phase):
    return archive.with_name(f'{archive.stem}-{phase}-trace.json')


def trace_record(path, raw):
    return {'file': path.name, 'sha256': sha256(raw).hexdigest()}


def collect(root, profile, archive, receipt, phase, launch):
    info, launch_error = receipt['phases'][phase], None
    try:
        launch(info)
    except LIVE_ERRORS as problem:
        launch_error = problem
    finally:
        info['desktop_witness'] = SLOT['log_tail'](desktop_path(root, phase), 4096)
        info['child_exit_confirmed'] = confirmed_exit(info)
    if not info['child_exit_confirmed'] and launch_error is not None:
        raise launch_error
    require(info['child_exit_confirmed'], f'{phase}: private JVM exit not confirmed')
    source, target = profile / PROOF_FILES[phase], trace_path(archive, phase)
    raw = None
    if exists(source):
        try:
            raw = read_plain(source)
            CONTRACT['publish'](root, target, raw)
            info['trace'] = trace_record(target, raw)
        except LIVE_ERRORS as problem:
            receipt['publication_failures'][target.name] = describe(problem)
            raise
    if launch_error is not None:
        raise launch_error
    info['pid'] = phase_pid(info)
    require(raw is not None, f'{phase}: missing native proof')
    proof, failures, malformed = validate_trace(raw, receipt['run'], phase)
    receipt['lane_failures'].update(failures)
    if phase == 'write':
        # A reported lane FAIL is legitimate evidence; malformed writer input must not be reopened.
        require(not malformed, f'Malformed writer rows: {malformed}')
    info['save_sha256'] = native_save(profile)
    return proof


def original_writer(profile, archive, writer):
    digest = writer['trace']['sha256']
    require(sha256(read_plain(profile / PROOF_FILES['write'])).hexdigest() == digest
            and sha256(read_plain(trace_path(archive, 'write'))).hexdigest() == digest,
            'Original writer proof differs from the archived write trace')
    return digest


def exercise(root, cache, paths, archive, receipt, contracts):
    profile, nonce, pins = root / 'client', receipt['run'], receipt['sha256']
    def provision(owned, _, info):
        configure(owned, info['run'], contracts)
        check_staged(owned, pins, nonce)

    writer = collect(root, profile, archive, receipt, 'write', lambda info: BASE['launch'](
        root, cache, pins, paths, info, staged=STAGED, configure=provision,
        switches=lambda owned, run: switches(owned, run, 'write')))
    write, reader = (receipt['phases'][name] for name in PHASES)
    receipt['java_version'] = write['java_version']
    require(receipt['java_version'] == JAVA_VERSION, 'Wrong private JVM version')
    first_spec, second_spec = root / 'spec.json', root / 'spec-read.json'
    original = read_plain(first_spec, SPEC_LIMIT)
    second = read_spec(original, profile, nonce)
    with second_spec.open('xb') as stream:
        stream.write(second)
    check_inputs(profile, pins, paths, nonce)
    pre_open = native_save(profile)
    require(pre_open == write['save_sha256'], 'Native writer save changed before read')
    require(not exists(profile / PROOF_FILES['read']), 'Read proof exists before the second JVM')
    receipt['before_read'] = {'save_sha256': pre_open, 'write_trace_sha256': original_writer(profile, archive, write)}

    seen = collect(root, profile, archive, receipt, 'read', lambda info: launch_read(root, second_spec, info))
    require(reader['pid'] != write['pid'], 'Read is not a distinct private JVM')
    require(read_plain(first_spec, SPEC_LIMIT) == original and read_plain(second_spec, SPEC_LIMIT) == second,
            'Private launch specs changed during read')
    original_writer(profile, archive, write)
    check_inputs(profile, pins, paths, nonce)
    receipt['inputs_unchanged'] = True
    validate_pair(writer, seen, contracts, receipt['lane_failures'])
    require(not receipt['lane_failures'], 'One or more R73 lane measurements failed')


def may_discard(receipt, published):
    return (published and not receipt['publication_failures']
            and all(CONTRACT['may_discard'](info, published) for info in receipt['phases'].values()))


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private desktop launcher')
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH and scratch.is_dir(), 'Validation run directory was redirected or missing')
    directory = SLOT['receipt_directory'](scratch, None)
    require(directory == scratch.with_name('receipts') and directory.is_dir(), 'Use the existing sibling receipts directory')
    archive = directory / CONTRACT['receipt_name'](args.receipt_name)
    for path in (archive, *(trace_path(archive, phase) for phase in PHASES)):
        require(not exists(path), f'Receipt output already exists: {path.name}')
    expected = hashes(args.port_sha256, args.probe_sha256)
    cache, paths = inputs(args, scratch, expected)
    contracts = load_contracts(provision=True)
    nonce = uuid4().hex
    receipt = {'schema': RECEIPT, 'run': nonce, 'status': 'FAIL', 'error': None, 'sha256': expected,
               'phases': {phase: state() for phase in PHASES}, 'inputs_unchanged': False,
               'lane_failures': {}, 'publication_failures': {}}
    receipt['phases']['write']['run'] = nonce  # Shared BASE transport receives a per-phase launch state.
    root, identity = SLOT['reserve_runtime'](scratch)
    published = False
    try:
        try:
            exercise(root, cache, paths, archive, receipt, contracts)
            receipt['status'] = 'PASS'
        except LIVE_ERRORS as problem:
            receipt['error'] = describe(problem)
            for phase, info in receipt['phases'].items():
                if info['launch_attempted']:
                    info['client_log_tail'] = SLOT['log_tail'](log_path(root, phase), 16000)
        receipt['disposition'] = 'discard_after_receipt' if may_discard(receipt, True) else 'retain'
        CONTRACT['publish'](root, archive, json_bytes(receipt))
        published = True
    finally:
        if may_discard(receipt, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{receipt['status']}: {archive}")
    if receipt['error']:
        print(receipt['error'], file=sys.stderr)
        for lane, error in receipt['lane_failures'].items():
            print(f'{lane}: {error}', file=sys.stderr)
    return 0 if receipt['status'] == 'PASS' else 1


def replay(args):
    archive = args.receipt.parent.resolve(strict=True) / args.receipt.name
    receipt = object_json(read_plain(archive))
    require(receipt.get('schema') == RECEIPT and receipt.get('status') == 'PASS' and receipt.get('error') is None
            and receipt.get('sha256') == hashes(args.port_sha256, args.probe_sha256)
            and receipt.get('java_version') == JAVA_VERSION and receipt.get('inputs_unchanged') is True
            and receipt.get('lane_failures') == {} and receipt.get('publication_failures') == {}
            and receipt.get('disposition') == 'discard_after_receipt', 'Not a pinned successful R73 receipt')
    phases = receipt.get('phases')
    require(type(phases) is dict and set(phases) == set(PHASES), 'Missing write/read JVM states')
    proofs, pids, failures = {}, [], {}
    for phase in PHASES:
        info = phases[phase]
        require(type(info) is dict and type(info.get('pid')) is int and info['pid'] == phase_pid(info),
                f'{phase}: wrong private JVM witness')
        pids.append(info['pid'])
        require(valid_save(info.get('save_sha256')), f'{phase}: invalid native save hashes')
        trace = trace_path(archive, phase)
        raw = read_plain(trace)
        require(info.get('trace') == trace_record(trace, raw), f'{phase}: archived trace checksum changed')
        proofs[phase], errors, _ = validate_trace(raw, receipt.get('run'), phase)
        failures.update(errors)
    write = phases['write']
    require(pids[0] != pids[1] and receipt.get('before_read') == {
        'save_sha256': write['save_sha256'], 'write_trace_sha256': write['trace']['sha256']},
        'No distinct reader or unchanged writer save/trace at reopen')
    validate_pair(proofs['write'], proofs['read'], load_contracts(provision=False), failures)
    require(not failures, f'R73 native evidence did not replay: {failures}')
    print(f'PASS_REPLAY: {archive}')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    live = sub.add_parser('run', help='Launch both phases serially in the existing slot')
    verify = sub.add_parser('verify', help='Replay the two archived traces without starting a client')
    for command in (live, verify):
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
        print(describe(problem), file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
