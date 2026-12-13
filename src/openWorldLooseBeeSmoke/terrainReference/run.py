"""Check, build, or run the fixed 26.3 blind Overworld terrain sidecar in the shared validation slot."""

import argparse
from contextlib import contextmanager
from datetime import UTC, datetime
from io import BytesIO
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
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[1]
V = runpy.run_path(str(HERE.parent / 'reference/verify.py'))
P = runpy.run_path(str(SRC / 'colonyGuiSmoke/reference/preflight.py'))
S = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
WORK, SLOT = P['WORK'], P['SLOT']
need, decode, digest = V['need'], V['decode'], P['digest']
NAME = 'rb26-open-world-loose-bee-terrain.jar'
MOD = 'rb26_loose_bee_terrain'
PACKAGE = 'rb26/terrainreference/'
KEYS = {'rb': 'RB_JAR', 'patched': 'PATCHED', 'neoforge': 'UNIVERSAL', 'olympus': 'OLYMPUS'}
PROTOCOL = V['PROTOCOL_SHA']
BASELINE = P['REBUILD']
STATUS = ('ANCHOR_READY', 'UNAVAILABLE')
BOUNDARY = dict(server_tick=0, game_time=0, chunk_holders=0, initialized=False)
RECEIPT_SCHEMA = 'rb26-open-world-loose-bee-terrain-receipt/v1'
SOURCE_SCHEMA = 'rb26-open-world-loose-bee-terrain-source/v1'
FILES = {'game/terrain.json': ('terrain.json', V['MAX_SCOUT_BYTES']), 'game/terrain-source.json': ('terrain-source.json', 8192),
         'client.log': ('client.log', 16 * 1024 * 1024), 'desktop.txt': ('desktop.txt', 8192),
         'java.args': ('java.args', 128 * 1024), 'spec.json': ('spec.json', 64 * 1024)}
ERRORS = (OSError, ValueError, KeyError, TypeError, RecursionError, BadZipFile, subprocess.SubprocessError)


def checked_path(path, is_dir):
    info = path.lstat()
    need(path == path.resolve(strict=True) and (stat.S_ISDIR if is_dir else stat.S_ISREG)(info.st_mode)
         and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
         f'Expected a real validation {"directory" if is_dir else "file"}: {path}')
    return info


def raw_file(path, limit):
    checked_path(path, False)
    data = V['read'](path, limit)
    need(len(data) <= limit, f'Archive exceeds its byte limit: {path}')
    return data


def write_new(path, raw):
    with path.open('xb') as file:
        file.write(raw)
        file.flush()
        os.fsync(file.fileno())


def json_file(path, value):
    write_new(path, V['encode'](value))


def now():
    return datetime.now(UTC).isoformat(timespec='seconds')


def audit(args):
    V['check_protocol']()
    report = P['audit'](P['default_build'](BASELINE), WORK / 'inputs/mc-26.3.json', args.client_jar,
                        args.java_home, 'compact', baseline=BASELINE)
    need(report['status'] == 'inputs_verified_not_launched' and not report['blockers'], str(report['blockers']))
    fixed_sources(report)
    return report


def fixed_sources(report):
    pins = report['required_pins']['fixed_jars_sha256']
    need({key: pins[P[name]] for key, name in KEYS.items()} == V['PINS26'], 'Inputs differ from frozen reference pins')
    build = P['default_build'](BASELINE)
    cp = [Path(value) for value in report['verified']['client_classpath_paths']]
    sources = {key: next((str(path) for path in cp if path.name == P[KEYS[key]]), None)
               for key in ('patched', 'neoforge', 'olympus')}
    need(all(sources.values()) and build / 'classes/java/main' in cp and build / 'resources/main' in cp,
         'Audited launch does not use the fixed source rebuild')
    return dict(sources, rb_classes=str(build / 'classes/java/main'), probe=str(SLOT / 'game/mods' / NAME))


def launch_inputs(report, run_id, probe_hash):
    plan = report['plan']
    args = [json.loads(line) for line in plan['files']['java.args'].splitlines()]
    remove = [token for token in args if token.startswith('-Drb26.controller.')]
    need(len(remove) == 3 and {token.split('=', 1)[0] for token in remove} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}
        and args.count(P['DEV_MAIN']) == args.count('--gameDir') == args.count('--username') == 1
        and args[args.index('--gameDir') + 1] == (SLOT / 'game').as_posix(), 'Unexpected audited launch template')
    args = [token for token in args if token not in remove]
    main = args.index(P['DEV_MAIN'])
    args[main:main] = [f'-Drb26.blindTerrain.game={(SLOT / "game").as_posix()}',
                       f'-Drb26.blindTerrain.run={run_id}', f'-Drb26.blindTerrain.probeSha={probe_hash}']
    args[args.index('--username') + 1] = 'RB26_Terrain'
    return P['argfile'](args).encode('utf-8')


@contextmanager
def scratch():
    parent = WORK / 'tmp'
    checked_path(parent, True)
    path = parent / ('rb26-blind-terrain-offline-' + uuid4().hex)
    path.mkdir()
    identity = checked_path(path, True)
    try:
        yield path
    finally:
        checked_path(parent, True)
        need(path.parent == parent and os.path.samestat(identity, checked_path(path, True)), f'Offline path replaced: {path}')
        shutil.rmtree(path)


def environment(overrides):
    return {key: value for key, value in os.environ.items() if key.upper() not in overrides} | overrides


def jar_metadata(jar):
    classes = {'TerrainScout', 'NativeTerrain', 'NativeTerrain$ColumnView', 'BlindTerrain', 'BlindTerrain$Center',
               'BlindTerrain$Column', 'BlindTerrain$Xz', 'BlindTerrain$Surface', 'BlindTerrain$CenterRow',
               'BlindTerrain$CellRow', 'BlindTerrain$Candidate', 'BlindTerrain$Survey'}
    meta = 'META-INF/neoforge.mods.toml'
    with ZipFile(jar) as zip_file:
        files = [entry.filename for entry in zip_file.infolist() if not entry.is_dir()]
        expected = {meta, 'META-INF/MANIFEST.MF'} | {PACKAGE + entry + '.class' for entry in classes}
        need(len(files) == len(expected) and set(files) == expected, 'Unexpected scout JAR payload')
        need(zip_file.read(meta) == (HERE / 'resources' / meta).read_bytes(), 'Unexpected scout mod metadata')


def build(report, jar_out):
    if jar_out is not None:
        checked_path(WORK / 'tools', True)
        need(jar_out == WORK / 'tools' / NAME and not os.path.lexists(jar_out), 'Use a new canonical JAR export in validation tools')
    verified = report['verified']
    cp = [Path(value) for value in verified['client_classpath_paths']]
    asm, = [path for path in cp if path.name == 'asm-9.10.1.jar']
    gson, = [path for path in cp if re.fullmatch(r'gson-[0-9.]+\.jar', path.name)]
    with scratch() as tmp:
        classes, tests, home = (tmp / name for name in ('classes', 'tests', 'home'))
        for directory in (classes, tests, home):
            directory.mkdir()
        override = {key: '' for key in ('CLASSPATH', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS')}
        override.update(dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)))
        override.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
        env = environment(override)
        java_bin = Path(verified['java_25']['home']) / 'bin'
        vm = ['-XX:-UsePerfData', '-Djava.io.tmpdir=' + str(tmp), '-Duser.home=' + str(home)]
        javm = ['-J' + value for value in vm]

        def java(tool, *tokens):
            result = subprocess.run([str(java_bin / (tool + '.exe')), *map(str, tokens)], cwd=tmp, env=env,
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, encoding='utf-8', errors='replace', timeout=120)
            need(result.returncode == 0, f'{tool} exited {result.returncode}:\n{result.stdout[-12000:]}')
            return '\n'.join(line for line in result.stdout.splitlines() if 'Picked up ' not in line).strip()

        flags = ['--release', '25', '-proc:none', '-encoding', 'UTF-8']
        argfile = tmp / 'javac.args'
        sources = sorted((HERE / 'java').rglob('*.java'))
        write_new(argfile, P['argfile'](['-classpath', os.pathsep.join(map(str, cp)), *flags, '-d', str(classes),
                                        *map(str, sources)]).encode('utf-8'))
        java('javac', *javm, '@' + str(argfile))
        jar = tmp / NAME
        java('jar', *javm, '--create', '--date=2000-01-01T00:00:00Z', '--file', jar,
             '-C', classes, '.', '-C', HERE / 'resources', '.')
        jar_metadata(jar)
        test_cp = os.pathsep.join(map(str, (tests, jar, gson, asm)))
        java('javac', *javm, '-classpath', test_cp, *flags, '-d', tests, *sorted((HERE / 'offline').glob('*.java')))
        checked = java('java', *vm, '-classpath', test_cp, 'rb26.terrainreference.NativePath', jar, verified['patched_dev_jar']['path'])
        fixtures = java('java', *vm, '-classpath', test_cp, 'rb26.terrainreference.SurveyCases', tmp,
                        *(V['PINS26'][key] for key in KEYS))
        first, exhausted = (V['select_anchor'](raw_file(tmp / f'fixture-{name}.json', V['MAX_SCOUT_BYTES']), 'reference')
                            for name in ('first', 'exhausted'))
        need(first['status'] == STATUS[0] and first['candidate_count'] == 4 and first['survey'] == {'cells': 52, 'focal_cells': 39}
             and exhausted['status'] == STATUS[1] and exhausted['candidate_count'] == 81, 'Frozen protocol rejected producer expectations')
        data = jar.read_bytes()
        if jar_out is not None:
            checked_path(WORK / 'tools', True)
            write_new(jar_out, data)
    return dict(status='COMPILED_AND_CHECKED_NOT_LAUNCHED', probe_sha256=V['sha'](data),
                exported_jar=str(jar_out) if jar_out is not None else None, checks=[checked, fixtures, 'Frozen select_anchor passed both Java fixtures'])


def child_pid(desktop, code):
    if code is None or code == 259 or not desktop:
        return None
    text = desktop.decode('utf-8', errors='replace')
    pid = re.findall(r'^Private child PID: ([1-9][0-9]*)\s*$', text, re.M)
    exits = re.findall(r'^Private child exit: ([0-9]+)\s*$', text, re.M)
    return int(pid[0]) if len(pid) == 1 and exits == [str(code)] else None


def validate_capture(blobs, run_id, probe_hash, report):
    V['F']['canonical_uuid'](run_id)
    V['F']['digest'](probe_hash)
    terrain = V['select_anchor'](blobs['terrain.json'], 'reference')
    source = decode(blobs['terrain-source.json'], 8192, 'reference collector provenance')
    sources = fixed_sources(report)
    reported = source.get('code_sources') if type(source) is dict else None
    need(type(reported) is dict and reported.keys() == sources.keys()
         and all(type(reported[key]) is str and Path(reported[key]) == Path(path) for key, path in sources.items()),
         'Loaded code-source paths differ from the fixed launch')
    source['code_sources'] = sources
    expected_mods = dict(V['MODS26'])
    del expected_mods['rb26_open_world_loose_bee_smoke']
    expected_mods[MOD] = '1.0.0'
    expected = dict(schema=SOURCE_SCHEMA, run_id=run_id, world='rb26-loose-terrain-' + run_id,
                    seed=V['SEED'], dimension='minecraft:overworld', preset='normal', phase='pre_initialization_noise_column',
                    protocol_sha256=PROTOCOL, status=terrain['status'], candidate_count=terrain['candidate_count'],
                    terrain_sha256=terrain['scout_sha256'], before=BOUNDARY, after=BOUNDARY, active_mods=expected_mods,
                    loaded_sha256={key: V['PINS26'][key] for key in ('patched', 'olympus', 'neoforge')} | {'probe': probe_hash},
                    code_sources=sources)
    # Encode to distinguish booleans, integers and floats as well as field names and values.
    need(json.dumps(source, sort_keys=True) == json.dumps(expected, sort_keys=True), 'Runtime provenance differs from pinned launch or terrain')
    logs = blobs['client.log'].decode('utf-8', errors='replace')
    markers = re.findall(r'RB26_BLIND_TERRAIN ([^\r\n]*)', logs)
    need(markers == [f'BEGIN {run_id} {probe_hash}',
                     f'COMPLETE {run_id} {terrain["scout_sha256"]} {terrain["status"]} {terrain["candidate_count"]}'],
         'Missing, repeated or mismatched runtime completion markers')
    return terrain


def stage(runtime, report, run_id, probe_hash, probe_raw, protocol):
    plan = report['plan']
    for name in ('game/mods', 'home', 'tmp'):
        (runtime / name).mkdir(parents=True)
    write_new(runtime / 'game/mods' / NAME, probe_raw)
    write_new(runtime / 'game/.rb26-blind-terrain', (run_id + '\n').encode('ascii'))
    write_new(runtime / 'game/options.txt', b'renderDistance:10\nsimulationDistance:10\npauseOnLostFocus:true\n')
    write_new(runtime / 'protocol.json', protocol)
    write_new(runtime / 'java.args', launch_inputs(report, run_id, probe_hash))
    write_new(runtime / 'spec.json', plan['files']['spec.json'].encode('utf-8'))


def archive(runtime, evidence, files):
    blobs = {}
    for src, (name, limit) in FILES.items():
        path = runtime / src
        if os.path.lexists(path):
            data = raw_file(path, limit)
            if data or name in ('client.log', 'desktop.txt'):
                write_new(evidence / name, data)
                files[name] = V['sha'](data)
                blobs[name] = data
    for path in sorted([*runtime.glob('game/crash-reports/*.txt'), *runtime.glob('hs_err_pid*.log')]):
        data = raw_file(path, 2 * 1024 * 1024)
        write_new(evidence / path.name, data)
        files[path.name] = V['sha'](data)
    return blobs


def receipt_name(value):
    if not re.fullmatch(r'rb26-loose-terrain-[a-z0-9][a-z0-9-]{0,43}', value):
        raise argparse.ArgumentTypeError('Expected a fresh rb26-loose-terrain-<name> receipt basename')
    return value


def run(args, report):
    checked_path(WORK / 'tools', True)
    probe = WORK / 'tools' / NAME
    need(args.probe_jar == probe, 'Use the canonical checked scout JAR under validation tools')
    data = raw_file(probe, 1024 * 1024)
    V['F']['digest'](args.probe_sha256)
    need(V['sha'](data) == args.probe_sha256, 'Scout JAR SHA-256 differs from input')
    jar_metadata(BytesIO(data))
    parent = S['receipt_directory'](SLOT.parent, None)
    need(parent == WORK / 'receipts', 'Unexpected validation receipt directory')
    checked_path(parent, True)
    checked_path(SLOT.parent, True)
    evidence = parent / args.receipt_name
    evidence.mkdir()
    receipt = evidence / 'receipt.json'
    run_id = str(uuid4())
    started = time.monotonic()
    protocol = raw_file(V['PROTOCOL'], 8192)
    proof = dict(schema=RECEIPT_SCHEMA, status='FAIL', run_id=run_id, started_utc=now(), launch_attempted=False,
                 exit_code=None, child_pid=None, probe_sha256=args.probe_sha256, files={})
    runtime = None
    archive_ok = False
    try:
        for name, raw in (('protocol.json', protocol), ('preflight.json', V['encode'](report))):
            write_new(evidence / name, raw)
            proof['files'][name] = V['sha'](raw)
        runtime, identity = S['reserve_runtime'](SLOT.parent)
        need(runtime == SLOT and os.path.samestat(checked_path(runtime, True), identity)
             and not any(runtime.iterdir()), 'Unexpected slot reservation')
        stage(runtime, report, run_id, args.probe_sha256, data, protocol)
        print(f'{now()} starting blind terrain scout in {SLOT}; receipt {receipt}', flush=True)
        plan = report['plan']
        with (runtime / 'desktop.txt').open('xb') as log:
            proof['launch_attempted'] = True
            proof['exit_code'] = subprocess.run(plan['private_desktop_argv'], cwd=runtime, env=environment(plan['environment']),
                                                stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                                creationflags=subprocess.CREATE_NO_WINDOW, timeout=480).returncode
    except (*ERRORS, KeyboardInterrupt) as error:
        proof['error'] = f'{type(error).__name__}: {error}'
    if runtime is not None:
        try:
            # The helper reports its JVM PID and exit. Reading the log also works for failures/timeouts.
            desktop = runtime / 'desktop.txt'
            if desktop.is_file():
                proof['child_pid'] = child_pid(raw_file(desktop, 8192), proof['exit_code'])
            need(not proof['launch_attempted'] or proof['child_pid'] is not None, 'Unconfirmed JVM exit; retain original slot and logs')
            blobs = archive(runtime, evidence, proof['files'])
            archive_ok = True
            need(proof['child_pid'] is not None and proof['exit_code'] == 0, 'No completed exit-zero scout process')
            need(not any(name.startswith(('crash-', 'hs_err_pid')) for name in proof['files']), 'Crash report in scout slot')
            need(blobs.get('java.args') == launch_inputs(report, run_id, args.probe_sha256)
                 and blobs.get('spec.json') == report['plan']['files']['spec.json'].encode('utf-8'), 'Actual launch inputs differ')
            need(fixed_sources(audit(args)) == fixed_sources(report) and digest(runtime / 'game/mods' / NAME) == args.probe_sha256,
                 'Audited launch inputs changed during the scout')
            outcome = validate_capture(blobs, run_id, args.probe_sha256, report)
            proof.update(status=outcome['status'], outcome=outcome)
        except ERRORS as error:
            proof.setdefault('error', f'{type(error).__name__}: {error}')
    safe = runtime is not None and archive_ok and (not proof['launch_attempted'] or proof['child_pid'] is not None)
    proof.update(ended_utc=now(), elapsed_seconds=round(time.monotonic() - started, 3),
                 slot_policy='discard_after_receipt' if safe else 'retain' if runtime is not None else 'not_reserved')
    json_file(receipt, proof)
    if safe:
        S['discard_runtime'](SLOT.parent, runtime, identity)
    elif runtime is not None:
        print(f'Retained {runtime}; inspect process and logs before clearing', file=sys.stderr, flush=True)
    print(f'{proof["status"]} {receipt}', flush=True)
    return 0 if proof['status'] in STATUS else 1


def verify(receipt):
    parent = WORK / 'receipts'
    need(receipt.parent.parent == parent and receipt.name == 'receipt.json', 'Expected a canonical validation receipt path')
    receipt_name(receipt.parent.name)
    checked_path(parent, True)
    checked_path(receipt.parent, True)
    proof = decode(raw_file(receipt, 128 * 1024), 128 * 1024, 'scout receipt')
    need(proof['schema'] == RECEIPT_SCHEMA and proof['status'] in STATUS and proof['launch_attempted'] is True
         and type(proof['exit_code']) is int and proof['exit_code'] == 0 and 'error' not in proof,
         'Receipt did not record a completed scout')
    limits = {name: limit for name, limit in FILES.values()} | {'protocol.json': 8192, 'preflight.json': 1024 * 1024}
    need(type(proof['files']) is dict and limits.keys() == proof['files'].keys(), 'Receipt archives missing or unexpected')
    blobs = {}
    for name, hash_value in proof['files'].items():
        data = raw_file(receipt.parent / name, limits[name])
        need(V['sha'](data) == hash_value, f'Archive digest mismatch: {name}')
        blobs[name] = data
    V['check_protocol']()
    need(V['sha'](blobs['protocol.json']) == PROTOCOL and child_pid(blobs['desktop.txt'], proof['exit_code']) == proof['child_pid']
         and type(proof['child_pid']) is int, 'Protocol hash or process exit evidence differs')
    report = decode(blobs['preflight.json'], limits['preflight.json'], 'archived preflight')
    need(report['baseline'] == BASELINE and report['status'] == 'inputs_verified_not_launched' and not report['blockers'], 'Archived preflight failed')
    need(blobs['java.args'] == launch_inputs(report, proof['run_id'], proof['probe_sha256'])
         and blobs['spec.json'] == report['plan']['files']['spec.json'].encode('utf-8'), 'Archived launch inputs differ')
    outcome = validate_capture(blobs, proof['run_id'], proof['probe_sha256'], report)
    need(proof['outcome'] == outcome and proof['status'] == outcome['status'], 'Receipt outcome differs from raw survey')
    return outcome


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='mode', required=True)
    for mode in ('check', 'build', 'run'):
        cmd = sub.add_parser(mode)
        cmd.add_argument('--client-jar', type=Path, required=True)
        cmd.add_argument('--java-home', type=Path, default=Path('D:/java25'))
        if mode == 'build':
            cmd.add_argument('--jar-out', type=Path, help='optional new canonical export after offline checks')
        if mode == 'run':
            cmd.add_argument('--probe-jar', type=Path, required=True)
            cmd.add_argument('--probe-sha256', required=True)
            cmd.add_argument('--receipt-name', type=receipt_name, required=True)
    sub.add_parser('verify').add_argument('--receipt', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        if args.mode == 'verify':
            result = verify(args.receipt)
        else:
            need(os.name == 'nt', 'Expected the fixed Windows Java 25 inputs')
            report = audit(args)
            if args.mode == 'run':
                return run(args, report)
            result = (build(report, args.jar_out) if args.mode == 'build'
                      else dict(status='INPUTS_CHECKED_NOT_OBSERVED', artifacts=V['PINS26'], slot=str(SLOT)))
        sys.stdout.buffer.write(V['encode'](result))
        return 0
    except (argparse.ArgumentTypeError, *ERRORS) as error:
        print(f'26.3 blind terrain: {type(error).__name__}: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
