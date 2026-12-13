"""Offline compile/replay, or one authorized fixed 26.3 Nether session in the canonical slot."""
from __future__ import annotations

import argparse
from contextlib import contextmanager
from datetime import UTC, datetime
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import stat
import subprocess
import sys
import time
from uuid import uuid4
from zipfile import BadZipFile

if __name__ == '__main__':
    sys.dont_write_bytecode = True

import contract as c

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[1]
P = runpy.run_path(str(SRC / 'colonyGuiSmoke/reference/preflight.py'))
RUNTIME = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
WORK, SLOT, REBUILD = (P[key] for key in ('WORK', 'SLOT', 'REBUILD'))
BUILD = P['default_build'](REBUILD)
SIDECAR = 'rb26-nether-census.jar'
RECEIPT = 'rb26-nether-wastes/receipt-v1'
OFFLINE = 'rb26-nether-wastes/offline-v1'
MAX_EVIDENCE = 16 * 1024 * 1024
REPLAY_FILES = frozenset(('protocol.json', 'preflight.json', 'build.log', 'java.args', 'spec.json', 'desktop.txt',
                          'client.log', 'nether-source.json'))


def timestamp():
    return datetime.now(UTC).isoformat(timespec='seconds')


def encoded(value):
    return (json.dumps(value, indent=2, ensure_ascii=False, allow_nan=False) + '\n').encode('utf-8')


def write(path, raw):
    with path.open('xb') as output:
        output.write(raw)
        output.flush()
        os.fsync(output.fileno())


def read(path):
    info = path.lstat()
    c.need(stat.S_ISREG(info.st_mode) and not reparse(info) and info.st_size <= MAX_EVIDENCE, f'invalid evidence file: {path}')
    return path.read_bytes()


def reparse(info):
    return bool(getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def checked_directory(path):
    info = path.lstat()
    c.need(path.is_absolute() and path.resolve(strict=True) == path and stat.S_ISDIR(info.st_mode) and not reparse(info),
           f'expected a real validation directory: {path}')
    return info


@contextmanager
def offline_directory():
    parent = WORK / 'tmp'
    checked_directory(parent)
    path = parent / f'rb26-nether-offline-{uuid4()}'
    path.mkdir()
    identity = checked_directory(path)
    try:
        yield path
    finally:
        checked_directory(parent)
        c.need(path.parent == parent and os.path.samestat(checked_directory(path), identity), f'changed offline workspace: {path}')
        shutil.rmtree(path)


def environment(overrides):
    return {k: v for k, v in os.environ.items() if k.upper() not in overrides} | overrides


def check_artifacts(artifacts):
    pins = {key: P['PINS'][P[name]] for key, name in [('rb', 'RB_JAR'), ('neoforge', 'UNIVERSAL'), ('olympus', 'OLYMPUS')]}
    c.exact(artifacts, pins | {'patched': c.PATCHED_SHA}, 'pinned native artifacts')


def audit(args):
    fixed = BUILD.parent / 'controller-client-ready.json'
    c.need(P['digest'](fixed) == c.READY_SHA, 'wrong fixed source-rebuild ready receipt')
    report = P['audit'](BUILD, WORK / 'inputs/mc-26.3.json', args.client_jar, args.java_home, 'compact', baseline=REBUILD)
    c.need(not report['blockers'], f"pinned client audit blocked: {report['blockers']}")
    pins = report['required_pins']['fixed_jars_sha256']
    artifacts = {key: pins[P[name]] for key, name in [('rb', 'RB_JAR'), ('neoforge', 'UNIVERSAL'), ('olympus', 'OLYMPUS'), ('patched', 'PATCHED')]}
    check_artifacts(artifacts)
    verified = report['verified']
    paths = [Path(path) for path in verified['client_classpath_paths']]
    engine, = (path for path in paths if path.name == P['PATCHED'])
    neoforge, = (path for path in paths if path.name == P['UNIVERSAL'])
    c.need(engine == (BUILD / 'moddev/artifacts' / P['PATCHED']).resolve(strict=True), 'unexpected engine classpath origin')
    sources = dict(engine=str(engine), neoforge=str(neoforge), rb=str((BUILD / 'classes/java/main').resolve(strict=True)),
                   sidecar=str(SLOT / 'game/mods' / SIDECAR))
    return report, artifacts, sources


def launch_properties(world_seed):
    return {'-Drb26.nether.world_seed': str(world_seed), '-Drb26.nether.protocol_sha256': c.protocol_pin(world_seed)}


def check_launch_input(raw, world_seed, *, legacy_pilot):
    args = [json.loads(line) for line in raw.decode('utf-8').splitlines()]
    c.need(all(isinstance(arg, str) for arg in args) and args.count(P['DEV_MAIN']) == 1, 'malformed archived Java launch')
    expected = launch_properties(world_seed)
    indices = [i for i, arg in enumerate(args) if arg.split('=', 1)[0] in expected]
    if legacy_pilot:
        c.need(not indices, 'legacy pilot receipt has unexpected Java seed/SHA properties')
    else:
        c.need(len(indices) == len(expected) and max(indices) < args.index(P['DEV_MAIN'])
               and {args[i] for i in indices} == {f'{key}={value}' for key, value in expected.items()},
               'archived Java launch seed/SHA mismatch')


def render(plan, mode, run_id, sources, world_seed):
    args = [json.loads(line) for line in plan['files']['java.args'].splitlines()]
    remove = [v for v in args if v.startswith('-Drb26.controller.')]
    c.need(len(remove) == 3 and {v.split('=', 1)[0] for v in remove} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}
        and args.count(P['DEV_MAIN']) == 1 and args.count('--username') == 1 and args.count('--gameDir') == 1,
        'unexpected fixed client launch template')
    args = [v for v in args if v not in remove]
    game = (SLOT / 'game').as_posix()
    c.need(args[args.index('--gameDir') + 1] == game and not any(v.startswith('-Drb26.nether.') for v in args), 'unexpected fixed game path')
    main = args.index(P['DEV_MAIN'])
    args[main:main] = [f'-Drb26.nether.game={game}', f'-Drb26.nether.mode={mode}', f'-Drb26.nether.id={run_id}',
                      *(f'{k}={v}' for k, v in launch_properties(world_seed).items()),
                      *(f'-Drb26.nether.source.{k}={v}' for k, v in sources.items())]
    args[args.index('--username') + 1] = 'RB26_Nether'
    return P['argfile'](args).encode('utf-8')


def check_host(bin_dir, jvm, engine, opts):
    def javap(*classes, flags):
        return subprocess.run([str(bin_dir / 'javap.exe'), *jvm, *flags, '-p', '-classpath', engine, *classes],
                              **opts, stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding='utf-8', errors='replace').stdout

    level, cache, holders, region = ('net.minecraft.server.level.' + v for v in ('ServerLevel', 'ServerChunkCache', 'ChunkMap', 'WorldGenRegion'))
    members = javap(cache, holders, region, flags=['-s'])
    injectors = {'NetherCacheObserver': 7, 'NetherHolderObserver': 2, 'NetherRegionObserver': 2}
    for owner, count in injectors.items():
        target = (HERE / f'java/rb26/nether/mixin/{owner}.java').read_text(encoding='utf-8')
        signatures = re.findall(r'"([\w$]+)(\([^"\n]+)"', target)
        c.need(len(set(signatures)) == len(signatures) == count, f'unexpected observation hook set: {owner}')
        for name, descriptor in signatures:
            c.need(re.search(r'\s' + re.escape(name) + r'\([^\n]*\);\s+descriptor: ' + re.escape(descriptor) + r'\s', members) is not None,
                   f'host method ABI mismatch: {name}{descriptor}')
    for field in ('updatingChunkMap', 'visibleChunkMap', 'pendingUnloads', 'pendingGenerationTasks', 'ticketStorage'):
        c.need(re.search(r'\b' + field + r';\s+descriptor:', members) is not None, f'missing real holder field: {field}')
    bytecode = javap('net.minecraft.server.MinecraftServer', level, flags=['-c'])
    levels = bytecode.split('protected void createLevels();', 1)[1].split('private static void setInitialSpawn', 1)[0]
    c.need(levels.count('Method net/neoforged/neoforge/event/level/LevelEvent$Load."<init>"') == 2
           and levels.index('Method setInitialSpawn:') < levels.index('class net/minecraft/world/level/storage/DerivedLevelData')
           < levels.rindex('Method net/neoforged/neoforge/event/level/LevelEvent$Load."<init>"')
           and 'Method prepareLevels:' not in levels and bytecode.index('Method createLevels:') < bytecode.index('Method prepareLevels:'),
           'fixed native Nether Load order differs')
    bound = 'ServerChunkCache.getGenerator:()Lnet/minecraft/world/level/chunk/ChunkGenerator;'
    site = bytecode.index('BiomeSource.createUncachedResolver:')
    c.need(bound in bytecode[site-1024:site] and 'ServerChunkCache.randomState:' in bytecode[site-1024:site]
           and 'Field uncachedBiomeResolver:' in bytecode[site:site+500], 'uncached resolver is not bound to this cache and RandomState')
    chunkmap = javap(holders, flags=['-c', '-v'])
    scheduling = chunkmap.split(' updateChunkScheduling(', 1)[1].split('  private ', 1)[0]
    holder_map = 'it/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap'
    put = f'Method {holder_map}.put:(JLjava/lang/Object;)Ljava/lang/Object;'
    c.need(scheduling.count(put) == 1 and re.search(
        r'getfield\s+#\d+\s+// Field updatingChunkMap:L' + re.escape(holder_map) + r';\s+'
        r'\d+: lload_1\s+\d+: aload\s+4\s+\d+: invokevirtual\s+#\d+\s+// ' + re.escape(put), scheduling),
        'holder hook is not on the unique native updatingChunkMap insertion')
    schedule = chunkmap.split('> scheduleChunkLoad(', 1)[1].split('private ', 1)[0]
    read = chunkmap.split(' java.util.Optional lambda$scheduleChunkLoad$0(', 1)[1].split('private ', 1)[0]
    parse = chunkmap.split('.SerializableChunkData lambda$scheduleChunkLoad$1(', 1)[1].split('private ', 1)[0]
    c.need('Method readChunk:' in schedule and 'REF_invokeVirtual net/minecraft/server/level/ChunkMap.lambda$scheduleChunkLoad$0:' in chunkmap
           and 'Method java/util/Optional.map:' in read and 'Method net/minecraft/world/level/chunk/storage/SerializableChunkData.parse:' in parse
           and 'REF_invokeVirtual net/minecraft/server/level/ChunkMap.lambda$scheduleChunkLoad$1:' in chunkmap,
           'disk-data hook is not on the fixed nonempty native parse path')
    status_tasks = javap('net.minecraft.world.level.chunk.status.ChunkStatusTasks', flags=['-c'])
    promote = status_tasks.split(' lambda$full$0(', 1)[1].split('private ', 1)[0]
    c.need('class net/minecraft/world/level/chunk/ImposterProtoChunk' in promote
           and 'Method net/neoforged/neoforge/event/level/ChunkEvent$Load."<init>":(Lnet/minecraft/world/level/chunk/LevelChunk;Z)V' in promote,
           'fixed native FULL event path differs')


def compile_probe(report, work, tmp, jar, log, env, engine):
    sources = sorted((HERE / 'java').rglob('*.java'))
    c.need(bool(sources), 'no Java sources')
    classes = work / 'classes'
    classes.mkdir()
    argfile = work / 'javac.args'
    verified = report['verified']
    write(argfile, P['argfile'](['-classpath', ';'.join(verified['client_classpath_paths']), '--release', '25',
                                 '-proc:none', '-encoding', 'UTF-8', '-d', str(classes), *map(str, sources)]).encode('utf-8'))
    bin_dir = Path(verified['java_25']['home']) / 'bin'
    jvm = ['-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp), '-J-Duser.home=' + str(tmp)]
    opts = dict(cwd=work, env=env, stdin=subprocess.DEVNULL, creationflags=subprocess.CREATE_NO_WINDOW, timeout=90, check=True)
    with log.open('xb') as output:
        subprocess.run([str(bin_dir / 'javac.exe'), *jvm, '@' + str(argfile)], **opts, stdout=output, stderr=subprocess.STDOUT)
        subprocess.run([str(bin_dir / 'jar.exe'), *jvm, '--create', '--date=2000-01-01T00:00:00Z', '--file', str(jar),
                        '-C', str(classes), '.', '-C', str(HERE / 'resources'), '.'], **opts, stdout=output, stderr=subprocess.STDOUT)
    check_host(bin_dir, jvm, engine, opts)
    return P['digest'](jar)


def compile_only(args):
    start = time.monotonic()
    protocol = c.protocol_bytes(args.world_seed)
    report, _, sources = audit(args)
    for mode in ('scout', 'census'):
        launch = render(report['plan'], mode, '00000000-0000-4000-8000-000000000000', sources, args.world_seed)
        check_launch_input(launch, args.world_seed, legacy_pilot=False)
    with offline_directory() as work:
        tmp = work / 'tmp'
        tmp.mkdir()
        env = environment(dict.fromkeys(report['plan']['environment'], '') | dict.fromkeys(
            ('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(tmp)))
        log = work / 'javac.log'
        try:
            sha = compile_probe(report, work, tmp, work / SIDECAR, log, env, sources['engine'])
        except (ValueError, OSError, subprocess.SubprocessError):
            print(RUNTIME['log_tail'](log), file=sys.stderr)
            raise
    print(json.dumps(dict(schema=OFFLINE, status='compiled_offline_not_launched', world_seed=args.world_seed, protocol_sha256=c.sha(protocol),
                          probe_sha256=sha, patched_sha256=c.PATCHED_SHA, ready_sha256=c.READY_SHA, elapsed_seconds=round(time.monotonic()-start, 3))))
    return 0


def receipt_name(value):
    if not re.fullmatch(r'rb26-nether-wastes-[a-z0-9][a-z0-9-]{0,42}', value):
        raise argparse.ArgumentTypeError('use a fresh rb26-nether-wastes-<name> directory basename')
    return value


def child_exit_record(raw, code):
    """Require one complete, ordered PID/exit pair from the private desktop helper."""
    if type(code) is not int or not 0 <= code <= 0xFFFFFFFF or code == 259 or not raw.endswith(b'\n'):
        return False
    # Match ASCII records on LF/CRLF boundaries while preserving the archived bytes and their hash.
    markers = [line.removesuffix(b'\r') for line in raw.split(b'\n')
               if line.startswith((b'Private child PID', b'Private child exit'))]
    if len(markers) != 2:
        return False
    pid = re.fullmatch(rb'Private child PID: ([1-9][0-9]{0,9})', markers[0])
    return pid is not None and int(pid[1]) <= 0xFFFFFFFF and markers[1] == f'Private child exit: {code}'.encode('ascii')


def child_exited(path, code):
    if code is None:
        return False
    try:
        return child_exit_record(read(path), code)
    except (OSError, ValueError):
        return False


def archive(runtime, evidence):
    files = {'build.log': 'build.log', 'desktop.txt': 'desktop.txt', 'client.log': 'client.log', 'java.args': 'java.args',
             'spec.json': 'spec.json', 'game/logs/latest.log': 'latest.log', 'game/nether-plan.json': 'nether-plan.json',
             'game/nether-source.json': 'nether-source.json'}
    for file in (*runtime.glob('game/crash-reports/*.txt'), *runtime.glob('hs_err_pid*.log')):
        files[file.relative_to(runtime).as_posix()] = file.name
    result = {}
    for src, name in files.items():
        path = runtime / src
        if not path.exists() and not path.is_symlink():
            continue
        info = path.lstat()
        c.need(stat.S_ISREG(info.st_mode) and not reparse(info), f'unsafe evidence file {path}')
        dest = evidence / name
        with path.open('rb') as source, dest.open('xb') as output:
            shutil.copyfileobj(source, output)
            output.flush()
            os.fsync(output.fileno())
        result[name] = P['digest'](dest)
    return result


def check_receipt_input(proof, world_seed):
    recorded = proof.get('world_seed', c.SEED)  # Only historical pilot receipts predate this field.
    c.need(type(recorded) is int and recorded == world_seed and proof['protocol_sha256'] == c.protocol_pin(world_seed),
           'receipt seed/SHA does not match the requested Nether protocol')


def replay(evidence, proof, *, world_seed=c.SEED):
    check_receipt_input(proof, world_seed)
    files = proof['files']
    c.need(isinstance(files, dict) and REPLAY_FILES <= files.keys(), 'missing bound archive members for native replay')

    def bound(name):
        raw = read(evidence / name)
        c.need(c.sha(raw) == files[name], f'changed bound evidence {name}')
        return raw

    c.need(bound('protocol.json') == c.protocol_bytes(world_seed), 'archived protocol does not match the requested Nether protocol')
    legacy_pilot = 'world_seed' not in proof
    check_launch_input(bound('java.args'), world_seed, legacy_pilot=legacy_pilot)
    plan = bound('nether-plan.json') if 'nether-plan.json' in files else None
    if plan is None:
        path = evidence / 'nether-plan.json'
        c.need(not path.exists() and not path.is_symlink(), 'unbound native plan')
    c.need(child_exit_record(bound('desktop.txt'), proof['exit_code']),
           'missing matching archived child-exit record')
    return c.runtime_result(plan, c.D['load'](bound('nether-source.json')), proof['run_id'], proof['mode'],
                            bound('client.log').decode('utf-8', errors='replace'), proof['code_sources'], world_seed=world_seed,
                            legacy_population=legacy_pilot and proof.get('probe_sha256') == c.LEGACY_POPULATION_PROBE)


def collect(args):
    start = time.monotonic()
    world_seed = args.world_seed
    protocol = c.protocol_bytes(world_seed)
    receipts = RUNTIME['receipt_directory'](SLOT.parent, None)
    c.need(receipts == WORK / 'receipts', 'wrong canonical receipts path')
    evidence = receipts / args.receipt_name
    evidence.mkdir()
    receipt = evidence / 'receipt.json'
    run_id = str(uuid4())
    proof = dict(schema=RECEIPT, mode=args.mode, run_id=run_id, baseline=REBUILD, started_utc=timestamp(), runtime=str(SLOT),
                 status='failed', launch_attempted=False, exit_code=None, files={}, world_seed=world_seed,
                 protocol_sha256=c.sha(protocol), ready_sha256=c.READY_SHA)
    runtime = identity = sample = None
    safe = False
    errors = (OSError, ValueError, KeyError, TypeError, AttributeError, IndexError, BadZipFile, subprocess.SubprocessError, KeyboardInterrupt)
    try:
        write(evidence / 'protocol.json', protocol)
        proof['files']['protocol.json'] = proof['protocol_sha256']
        audit_report, artifacts, sources = audit(args)
        write(evidence / 'preflight.json', encoded({k: v for k, v in audit_report.items() if k != 'plan'}))
        proof['files']['preflight.json'] = P['digest'](evidence / 'preflight.json')
        proof.update(artifacts=artifacts, code_sources=sources)
        plan = audit_report['plan']
        runtime, identity = RUNTIME['reserve_runtime'](SLOT.parent)
        c.need(runtime == SLOT and runtime.resolve(strict=True) == SLOT, 'unexpected canonical client slot')
        for sub in ('game/mods', 'tmp', 'home', 'compile'):
            (runtime / sub).mkdir(parents=True)
        write(runtime / 'java.args', render(plan, args.mode, run_id, sources, world_seed))
        write(runtime / 'spec.json', plan['files']['spec.json'].encode('utf-8'))
        write(runtime / 'game/options.txt', plan['files']['game/options.txt'].encode('utf-8'))
        write(runtime / 'game/.rb26-nether-run', (run_id + '\n').encode('ascii'))
        write(runtime / 'game/nether.protocol.json', protocol)
        env = environment(plan['environment'])
        proof['probe_sha256'] = compile_probe(audit_report, runtime / 'compile', runtime / 'tmp', runtime / 'game/mods' / SIDECAR,
                                              runtime / 'build.log', env, sources['engine'])
        print(f'{timestamp()} START Nether {args.mode}: {receipt}', flush=True)
        with (runtime / 'desktop.txt').open('xb') as log:
            proof['launch_attempted'] = True
            proof['exit_code'] = subprocess.run(plan['private_desktop_argv'], cwd=runtime, env=env, stdin=subprocess.DEVNULL,
                                                 stdout=log, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW,
                                                 timeout=480).returncode
    except errors as error:
        proof['error'] = f'{type(error).__name__}: {error}'
    confirmed = runtime is not None and child_exited(runtime / 'desktop.txt', proof['exit_code'])
    safe = runtime is not None and (not proof['launch_attempted'] or confirmed)
    proof.update(child_exit_confirmed=confirmed, runtime_policy='not_reserved' if runtime is None else
                 'discard_after_receipt' if safe else 'retain_unconfirmed')
    if safe:
        try:
            proof['files'].update(archive(runtime, evidence))
        except errors as error:
            safe = False
            proof.update(runtime_policy='retain_archive_failed', error=f'{type(error).__name__}: {error}')
    if confirmed and proof['exit_code'] == 0 and 'error' not in proof:
        try:
            outcome, sample = replay(evidence, proof, world_seed=world_seed)
            if sample is not None:
                c.manifest(sample, '0' * 64, proof['artifacts'], world_seed=world_seed)  # Validate before receipt publication.
            proof.update(status=outcome['status'], observation=outcome)
        except errors as error:
            proof['error'] = f'{type(error).__name__}: {error}'
            sample = None
    elif 'error' not in proof:
        proof['error'] = 'no confirmed exit-zero client; see desktop/client logs or retained slot'
    proof.update(ended_utc=timestamp(), elapsed_seconds=round(time.monotonic()-start, 3))
    write(receipt, encoded(proof))
    if sample is not None:
        write(evidence / 'manifest.json', encoded(c.manifest(sample, P['digest'](receipt), proof['artifacts'], world_seed=world_seed)))
    if safe:
        RUNTIME['discard_runtime'](SLOT.parent, runtime, identity)
    elif runtime is not None:
        print(f'Retaining {runtime}; do not start another JVM', file=sys.stderr, flush=True)
    print(f'{proof["ended_utc"]} END {proof["status"]}: {receipt}', flush=True)
    return 1 if proof['status'] == 'failed' else 0


def verify(receipt, expected_protocol_sha256=c.PROTOCOL_SHA):
    world_seed = next((seed for seed, pin in c.PROTOCOL_PINS.items() if pin == expected_protocol_sha256), None)
    c.need(world_seed is not None, 'not a pre-registered Nether protocol SHA-256')
    raw = read(receipt)
    proof = c.D['load'](raw)
    c.need(proof['schema'] == RECEIPT and proof['baseline'] == REBUILD and proof['ready_sha256'] == c.READY_SHA, 'wrong receipt pins')
    check_receipt_input(proof, world_seed)
    check_artifacts(proof['artifacts'])
    c.digest(proof['probe_sha256'], 'compiled probe SHA-256')
    c.need(proof['status'] != 'failed' and proof['launch_attempted'] is True and proof['child_exit_confirmed'] is True
           and type(proof['exit_code']) is int and proof['exit_code'] == 0, 'no successful native closure; inspect archived or retained logs')
    evidence = receipt.parent
    for name, digest in proof['files'].items():
        c.need(name == Path(name).name and ':' not in name and name not in ('.', '..'), 'nonlocal archive entry')
        path = evidence / name
        info = path.lstat()
        c.need(stat.S_ISREG(info.st_mode) and not reparse(info) and P['digest'](path) == digest, f'changed archive {name}')
    outcome, sample = replay(evidence, proof, world_seed=world_seed)
    c.need(outcome == proof['observation'] and outcome['status'] == proof['status'], 'receipt outcome mismatch')
    manifest = evidence / 'manifest.json'
    if sample is None:
        c.need(not manifest.exists() and not manifest.is_symlink(), 'scout or unavailable run has an unexpected manifest')
    else:
        archived_manifest = c.D['load'](read(manifest))
        c.D['parse_manifest'](archived_manifest, c.D['REFERENCE'])  # Reject e.g. false or 0.0 in place of exact integer seed 0.
        c.need(archived_manifest == c.manifest(sample, c.sha(raw), proof['artifacts'], world_seed=world_seed), 'changed normalized manifest')
    print(json.dumps(outcome | dict(receipt_sha256=c.sha(raw), world_seed=world_seed, protocol_sha256=expected_protocol_sha256), indent=2))
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client-jar', type=Path, help='official installed 26.3 JAR; identity only')
    parser.add_argument('--java-home', type=Path, help='cached Java 25 home (default: D:/java25)')
    parser.add_argument('--mode', choices=('scout', 'census'))
    parser.add_argument('--world-seed', type=int, help='pre-registered seed; supply with --expected-protocol-sha256')
    parser.add_argument('--expected-protocol-sha256', type=str.lower,
                        help='pre-registered protocol SHA-256; required to run or replay a non-pilot seed')
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument('--compile-only', action='store_true')
    modes.add_argument('--receipt-name', type=receipt_name)
    modes.add_argument('--verify-receipt', type=Path)
    args = parser.parse_args(argv)
    if args.verify_receipt is None and (args.client_jar is None or (args.receipt_name and args.mode is None)):
        parser.error('compile/run requires --client-jar, and a runtime receipt requires explicit --mode scout|census')
    expected = args.expected_protocol_sha256
    if expected is not None and expected not in c.PROTOCOL_PINS.values():
        parser.error('--expected-protocol-sha256 must be a pre-registered Nether protocol SHA-256')
    if args.verify_receipt is not None and any(v is not None for v in (args.client_jar, args.java_home, args.mode, args.world_seed)):
        parser.error('--verify-receipt accepts an optional --expected-protocol-sha256, not runtime inputs')
    if args.verify_receipt is None:
        if (args.world_seed is None) != (expected is None):
            parser.error('--world-seed and --expected-protocol-sha256 must be supplied together')
        if args.world_seed is None:
            args.world_seed = c.SEED
        elif c.PROTOCOL_PINS.get(args.world_seed) != expected:
            parser.error('--world-seed does not match --expected-protocol-sha256')
    try:
        if args.verify_receipt is not None:
            return verify(args.verify_receipt, expected or c.PROTOCOL_SHA)
        c.need(os.name == 'nt', 'fixed Windows Java 25 input required')
        args.java_home = args.java_home or Path('D:/java25')
        return compile_only(args) if args.compile_only else collect(args)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, IndexError, BadZipFile, subprocess.SubprocessError) as error:
        print(f'26.3 Nether: {type(error).__name__}: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
