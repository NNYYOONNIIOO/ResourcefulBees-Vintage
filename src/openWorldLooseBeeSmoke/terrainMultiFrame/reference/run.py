"""Fixed 26.3 multiframe terrain adapter: offline build/check/verify only, never stage or launch."""

import argparse
import base64
from io import BytesIO
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from types import SimpleNamespace
from zipfile import BadZipFile, ZIP_STORED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
SHARED = HERE.parent
BASE = SHARED.parent / 'terrainReference'
C = SimpleNamespace(**runpy.run_path(str(SHARED / 'contract.py')))
NAME = 'rb26-open-world-loose-bee-multiframe-terrain.jar'
MOD = 'rb26_loose_bee_multiframe'
PACKAGE = 'rb26/terrainreference/'
FRAME_CLASS = 'rb/openworldloose/multiframe/FrameRequest'
RESOURCE = 'META-INF/rb-loose-bee-multiframe.json'
META = 'META-INF/neoforge.mods.toml'
MANIFEST = 'META-INF/MANIFEST.MF'
MANIFEST_BYTES = b'Manifest-Version: 1.0\r\n\r\n'
BASE_RUNNER_SHA = 'e01913a724a58781390eabb599f70c358a4c1b96b41659c44484773c452be987'
BASE_PROBE_SHA = '1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8'
NATIVE = {PACKAGE + name + '.class' for name in ('NativeTerrain', 'NativeTerrain$ColumnView')}
MODERN_CLASSES = NATIVE | {PACKAGE + name + '.class' for name in (
    'BlindTerrain', 'BlindTerrain$Surface', 'BlindTerrain$Center', 'BlindTerrain$Column',
    'MultiFrameScout', 'MultiFrameScout$NativeReader')}
SHARED_CLASSES = {FRAME_CLASS + suffix + '.class' for suffix in ('', '$1', '$Reader', '$Center', '$Column', '$Capture')}
JAR_LIMIT = 1024 * 1024
PLATFORM_SCHEMA = 'rb26-loose-multiframe-platform/v1'
RUNTIME_SCHEMA = 'rb26-loose-multiframe-runtime/v1'
RUNTIME_MARK = b'RB26_MULTI_TERRAIN_RUNTIME'
RUNTIME_ERROR = b'RB26_MULTI_TERRAIN_ERROR'
PLATFORM = 'platform-receipt.json'
GUARD = '.rb26-loose-multiframe'
OPTIONS = b'renderDistance:10\nsimulationDistance:10\npauseOnLostFocus:true\n'
EXTRAS = {'terrain-runtime.json': 8192, 'preflight.json': 1024 * 1024, 'java.args': 128 * 1024,
          'spec.json': 64 * 1024, 'desktop.txt': 8192, 'frame.json': C.FRAME_LIMIT, 'protocol.json': 8192,
          GUARD: 512, 'options.txt': 1024}
DEFAULT_CLIENT = Path(r'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
DEFAULT_JAVA = Path(r'D:\java25')


def load_base():
    path = BASE / 'run.py'
    C.need(C.sha(C.read_file(path, 65536).replace(b'\r\n', b'\n')) == BASE_RUNNER_SHA, 'Frozen 26.3 terrain runner changed')
    return SimpleNamespace(**runpy.run_path(str(path)))


OLD = load_base()
P = SimpleNamespace(**OLD.P)
WORK, SLOT = OLD.WORK, OLD.SLOT
PROBE = WORK / 'tools' / NAME
BASE_PROBE = WORK / 'tools' / OLD.NAME
MODS = {key: version for key, version in OLD.V['MODS26'].items() if key != 'rb26_open_world_loose_bee_smoke'} | {MOD: '1.0.0'}


def frozen_inputs():
    raw_frame = C.read_file(SHARED / 'frame.json', C.FRAME_LIMIT)
    frame = C.parse_frame(raw_frame)
    protocol = C.read_file(OLD.V['PROTOCOL'], 8192)
    C.need(C.sha(protocol) == C.BASE_PROTOCOL_SHA, 'Frozen parent protocol changed')
    return frame, raw_frame, protocol


def expected_sources(report, frame):
    pinned = report['required_pins']['fixed_jars_sha256']
    C.need({key: pinned[getattr(P, field)] for key, field in OLD.KEYS.items()} == frame['inputs_sha256']['reference'],
           'Audited 26.3 JARs differ from the approved frame')
    return OLD.fixed_sources(report) | {'probe': str(SLOT / 'game/mods' / NAME)}


def audit(args, frame):
    C.need(os.name == 'nt' and args.java_home.is_absolute() and args.client_jar.is_absolute(),
           'Expected the cached Windows Java 25 inputs at absolute paths')
    report = OLD.audit(args)
    expected_sources(report, frame)
    return report


def metadata():
    # Git may check out CRLF; the diagnostic JAR always embeds canonical LF TOML.
    return C.read_file(HERE / 'resources' / META, 8192).replace(b'\r\n', b'\n')


def native_payload():
    raw = OLD.raw_file(BASE_PROBE, JAR_LIMIT)
    C.need(C.sha(raw) == BASE_PROBE_SHA, 'Original proved 26.3 terrain JAR differs')
    with ZipFile(BytesIO(raw)) as jar:
        return {name: jar.read(name) for name in NATIVE}


def pack(entries):
    buffer = BytesIO()
    with ZipFile(buffer, 'w') as jar:
        for name, content in sorted(entries.items()):
            info = ZipInfo(name, date_time=(2000, 1, 1, 0, 0, 0))
            info.create_system = 0
            jar.writestr(info, content)  # Stored; stable across deflate implementations.
    return buffer.getvalue()


def check_package(raw, frame_raw, native):
    expected = {RESOURCE, META, MANIFEST} | MODERN_CLASSES | SHARED_CLASSES
    with ZipFile(BytesIO(raw)) as jar:
        entries = jar.infolist()
        C.need(len(entries) == len(expected) and {e.filename for e in entries} == expected
               and all(e.compress_type == ZIP_STORED and 0 < e.file_size <= JAR_LIMIT for e in entries)
               and sum(e.file_size for e in entries) <= JAR_LIMIT, 'Unexpected modern adapter JAR payload')
        files = {e.filename: jar.read(e) for e in entries}
    C.need(files[RESOURCE] == frame_raw and C.sha(frame_raw) == C.FRAME_SHA and files[META] == metadata()
           and files[MANIFEST] == MANIFEST_BYTES, 'Wrong embedded frame or mod metadata')
    C.need(all(files[name] == native[name] for name in NATIVE), 'Native column/zoom bytes changed')
    for expected_version, names in ((b'\x00\x45', MODERN_CLASSES), (b'\x00\x34', SHARED_CLASSES)):
        C.need(all(files[name][:8] == b'\xca\xfe\xba\xbe\x00\x00' + expected_version for name in names), 'Wrong class ABI')
    C.need(pack(files) == raw, 'Noncanonical adapter JAR container')


def probe_bytes(path, expected_sha, frame_raw):
    C.need(path.is_absolute(), 'Expected an absolute path to the pinned probe')
    raw = OLD.raw_file(path, JAR_LIMIT)
    C.need(C.sha(raw) == expected_sha, 'Probe bytes do not match the external reference pin')
    check_package(raw, frame_raw, native_payload())
    return raw


def check_compiled_fixture(raw, frame):
    # The shared Java test class runs from a separate scratch test classpath, with the actual packaged FrameRequest.
    lines = raw.splitlines()
    C.need(len(lines) == 6, 'Expected two labeled, purely synthetic packaged protocol fixtures')
    run_id = '00000000-0000-0000-0000-00000000000a'
    for offset, side, i, band, count, status in ((0, 'forge', 1, 'N', 4, C.READY), (3, 'reference', 4, 'F', 12, C.UNAVAILABLE)):
        tag, data = lines[offset].split(b' ', 1)
        C.need(tag == b'FIXTURE_ONLY', 'Refusing unlabeled fixture bytes')
        lane = C.lane(frame, side, i, band)
        result = C.check_terrain(base64.b64decode(data, validate=True), lane, run_id)
        C.need(result['status'] == status and result['candidate_count'] == count, 'Packaged FrameRequest differs from shared Python')
        expected = C.markers(lane, run_id, {'probe': 'a' * 64}, result, C.sha(b'synthetic-only\n'))
        C.check_markers(b'\n'.join(lines[offset+1:offset+3]), expected)


def build(report, frame, frame_raw, jar_out):
    if jar_out is not None:
        OLD.checked_path(WORK / 'tools', True)
        C.need(jar_out == PROBE and not os.path.lexists(jar_out), 'Export only a new canonical multiframe JAR in validation tools')
    verified = report['verified']
    cp = [Path(path) for path in verified['client_classpath_paths']]
    asm, = [path for path in cp if path.name == 'asm-9.10.1.jar']
    gson, = [path for path in cp if path.name == 'gson-2.14.0.jar']
    native = native_payload()
    with OLD.scratch() as tmp:
        classes, tests, home = (tmp / name for name in ('classes', 'tests', 'home'))
        for directory in (classes, tests, home):
            directory.mkdir()
        override = dict.fromkeys(('CLASSPATH', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS'), '')
        override.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)))
        override.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
        env = OLD.environment(override)
        bin_dir = Path(verified['java_25']['home']) / 'bin'
        vm = ['-XX:-UsePerfData', '-Djava.io.tmpdir=' + str(tmp), '-Duser.home=' + str(home)]
        javm = ['-J' + flag for flag in vm]
        flags = ['-proc:none', '-encoding', 'UTF-8']

        def java(tool, *tokens):
            done = subprocess.run([str(bin_dir / (tool + '.exe')), *map(str, tokens)], cwd=tmp, env=env,
                                  stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120)
            C.need(done.returncode == 0, f'{tool} exit {done.returncode}: {(done.stderr + done.stdout)[-12000:].decode(errors="replace")}')
            return done.stdout

        java('javac', *javm, '--release', '8', *flags, '-classpath', gson, '-d', classes, SHARED / 'java' / (FRAME_CLASS + '.java'))
        source = HERE / 'java' / PACKAGE
        argv = tmp / 'javac.args'
        launch_cp = os.pathsep.join(map(str, (classes, *cp, BASE_PROBE)))
        OLD.write_new(argv, P.argfile(['--release', '25', *flags, '-classpath', launch_cp, '-d', str(classes),
                                      str(source / 'BlindTerrain.java'), str(source / 'MultiFrameScout.java')]).encode('utf-8'))
        java('javac', *javm, '@' + str(argv))
        compiled = {path.relative_to(classes).as_posix(): path.read_bytes() for path in classes.rglob('*.class')}
        C.need(not compiled.keys() & NATIVE, 'Do not recompile or shadow the pinned native reader')
        entries = compiled | native | {RESOURCE: frame_raw, META: metadata(), MANIFEST: MANIFEST_BYTES}
        data = pack(entries)
        check_package(data, frame_raw, native)
        jar = tmp / NAME
        OLD.write_new(jar, data)
        test_cp = os.pathsep.join(map(str, (tests, jar, gson, asm)))
        java('javac', *javm, '--release', '25', *flags, '-classpath', test_cp, '-d', tests,
             HERE / 'offline/MultiFramePath.java', SHARED / 'offline/FrameRequestCheck.java')
        edges = java('java', *vm, '-classpath', test_cp, 'rb26.terrainreference.MultiFramePath', jar,
                     verified['patched_dev_jar']['path']).decode('ascii').strip()
        check_compiled_fixture(java('java', *vm, '-classpath', test_cp, 'FrameRequestCheck'), frame)
    if jar_out is not None:
        OLD.checked_path(WORK / 'tools', True)
        OLD.write_new(jar_out, data)
    return dict(status='REFERENCE_COMPILED_AND_CHECKED_NOT_LAUNCHED', run_authorized=False,
                frame_sha256=C.FRAME_SHA, probe_sha256=C.sha(data), base_probe_sha256=BASE_PROBE_SHA,
                native_classes_sha256={key: C.sha(raw) for key, raw in sorted(native.items())},
                exported_jar=str(jar_out) if jar_out else None,
                checks=[edges, 'Packaged FrameRequest: synthetic first-qualified and exhaustive byte replay PASS'])


def template_args(report):
    template = report['plan']['files']['java.args']
    args = [json.loads(line) for line in template.splitlines()]
    properties = [token for token in args if token.startswith('-Drb26.')]
    C.need(len(properties) == 3 and {token.split('=', 1)[0] for token in properties} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}
        and args.count(P.DEV_MAIN) == args.count('--gameDir') == args.count('--username') == args.count('--offlineDeveloperMode') == 1
        and args[args.index('--gameDir') + 1] == (SLOT / 'game').as_posix()
        and args[args.index('--username') + 1] == 'RB26_Controller', 'Unexpected audited startup template')
    return [token for token in args if token not in properties]


def staged_files(report, lane, run_id, probe_sha, frame_raw, protocol):
    """Pure descriptions of bytes/main-owned paths; this adapter cannot stage or launch them."""
    C.need(lane['side'] == 'reference', 'Wrong staged platform')
    C.uuid(run_id)
    C.digest(probe_sha)
    i, band, seed = lane['seed_index'], lane['band'], lane['seed']
    args = template_args(report)
    main = args.index(P.DEV_MAIN)
    args[main:main] = [f'-Drb26.multiTerrain.game={(SLOT / "game").as_posix()}', f'-Drb26.multiTerrain.run={run_id}',
                      f'-Drb26.multiTerrain.probeSha={probe_sha}', f'-Drb26.multiTerrain.seedIndex={i}',
                      f'-Drb26.multiTerrain.band={band}']
    args[args.index('--username') + 1] = 'RB26_Terrain'
    guard = f'{run_id}\n{C.FRAME_SHA}\n{i} {band} {seed}\n{probe_sha}\n'.encode('ascii')
    return {'frame.json': frame_raw, 'protocol.json': protocol, GUARD: guard, 'options.txt': OPTIONS,
            'java.args': P.argfile(args).encode('utf-8'), 'spec.json': report['plan']['files']['spec.json'].encode('utf-8')}


def strict_json(value):
    return json.dumps(value, sort_keys=True, allow_nan=False)


def check_desktop(raw, pid):
    match = re.fullmatch(rb'Input desktop: ([^;\r\n]{1,127}); private child desktop: [^\\\r\n]{1,127}\\'
                         rb'(RBJeiSmoke-[0-9a-f]{32})\r?\nPrivate child PID: ([1-9][0-9]{0,9})\r?\nPrivate child exit: 0\r?\n', raw)
    C.need(match is not None and match[1].lower() != match[2].lower() and int(match[3]) == pid,
           'Expected original private-desktop banner, matching positive child PID and exit 0')


def check_runtime_markers(log, runtime_raw, run_id):
    expected = RUNTIME_MARK + b' ' + run_id.encode('ascii') + b' ' + C.sha(runtime_raw).encode('ascii')
    marks = []
    for line in log.splitlines():
        C.need(RUNTIME_ERROR not in line, 'Modern native scout reported an error')
        for token in (b'RB_LOOSE_MULTI_TERRAIN BEGIN', RUNTIME_MARK, b'RB_LOOSE_MULTI_TERRAIN COMPLETE'):
            prefix, hit, suffix = line.partition(token)
            if hit:
                C.need(not prefix or prefix.endswith(b' '), 'Invalid runtime marker prefix')
                marks.append(hit)
                C.need(len(marks) <= 3 and (hit != RUNTIME_MARK or hit + suffix == expected), 'Wrong runtime marker or raw-byte binding')
    C.need(marks == [b'RB_LOOSE_MULTI_TERRAIN BEGIN', RUNTIME_MARK, b'RB_LOOSE_MULTI_TERRAIN COMPLETE'],
           'Expected one runtime marker between the common BEGIN and COMPLETE')


def matching_paths(actual, expected):
    return type(actual) is dict and actual.keys() == expected.keys() and all(
        type(actual[key]) is str and Path(actual[key]).is_absolute() and Path(actual[key]) == Path(value)
        for key, value in expected.items())


def platform_replay(frame, frame_raw, protocol, lane, common, result, extras, report, pid):
    """Recheck the private launcher, pinned-source preflight and raw native evidence; no disk or slot writes."""
    run_id, probe_sha = result['run_id'], result['probe_sha256']
    source_paths = expected_sources(report, frame)
    archived = C.decode(extras['preflight.json'], EXTRAS['preflight.json'], 'archived 26.3 preflight')
    C.need(strict_json(archived) == strict_json(report), 'Archived preflight differs from the current pinned cache/launch audit')
    for key, sandbox_value in staged_files(report, lane, run_id, probe_sha, frame_raw, protocol).items():
        C.need(extras[key] == sandbox_value, f'Archived staging input differs: {key}')
    check_desktop(extras['desktop.txt'], pid)
    source = C.decode(common['terrain-source.json'], C.FILES['terrain-source.json'], 'raw 26.3 source')
    C.need(matching_paths({'rb_classes': source['rb_code_source']}, {'rb_classes': source_paths['rb_classes']}),
           'Common raw RB code source differs from the audited exploded RB directory')
    runtime_raw = extras['terrain-runtime.json']
    runtime = C.decode(runtime_raw, EXTRAS['terrain-runtime.json'], 'raw 26.3 runtime')
    C.fields(runtime, (*C.IDENTITY, 'schema', 'source_sha256', 'terrain_sha256', 'status',
                       'active_mods', 'code_sources', 'reader_counts', 'seed_readback'), 'raw 26.3 runtime')
    C.check_identity(runtime, lane, run_id)
    C.need(matching_paths(runtime['code_sources'], source_paths), 'Loaded JAR/classes paths differ from the audited cache and staged slot')
    C.need(strict_json(runtime) == strict_json(C.identity(lane, run_id) | dict(
        schema=RUNTIME_SCHEMA, source_sha256=result['source_sha256'], terrain_sha256=result['terrain_sha256'], status=result['status'],
        active_mods=MODS, code_sources=runtime['code_sources'],
        reader_counts={'centers': result['candidate_count'], 'columns': result['column_count']},
        seed_readback={'level': lane['seed'], 'options': lane['seed']})), 'Wrong 26.3 mods, world-seed readback, raw bytes, or reader counts')
    check_runtime_markers(common['jvm.log'], runtime_raw, run_id)


def replay_artifacts(frame, frame_raw, protocol, lane, receipt_raw, artifact, probe_sha, load_report):
    """Replay the shared envelope and exact platform evidence from one bounded snapshot per file."""
    C.need(lane['side'] == 'reference', 'Wrong replay platform')
    common = {}

    def common_input(name, limit):
        common[name] = artifact(name, limit)
        return common[name]

    outcome = C.replay(frame, lane, receipt_raw, common_input, probe_sha)
    if outcome['status'] == C.FAILED:
        return outcome | dict(platform_replayed=False, run_authorized=False)
    rec = C.decode(receipt_raw, C.RECEIPT_LIMIT, 'common receipt')
    platform = C.decode(common[PLATFORM], C.FILES[PLATFORM], '26.3 platform receipt')
    C.fields(platform, (*C.IDENTITY, 'schema', 'child_pid', 'jvm_exit', 'files'), '26.3 platform receipt')
    C.check_identity(platform, lane, outcome['run_id'])
    C.need(platform['schema'] == PLATFORM_SCHEMA and type(platform['child_pid']) is int and platform['child_pid'] == rec['child_pid']
           and type(platform['jvm_exit']) is int and platform['jvm_exit'] == rec['jvm_exit'], 'Platform process proof does not match the common receipt')
    C.fields(platform['files'], EXTRAS, '26.3 platform archive ledger')
    extras = {}
    for name, limit in EXTRAS.items():
        expected = platform['files'][name]
        C.digest(expected)
        raw = artifact(name, limit)
        C.need(type(raw) is bytes and 0 < len(raw) <= limit and C.sha(raw) == expected, f'Archived platform bytes differ: {name}')
        extras[name] = raw
    platform_replay(frame, frame_raw, protocol, lane, common, outcome, extras, load_report(), rec['child_pid'])
    return outcome | dict(platform_replayed=True, run_authorized=False)


def verify(args, frame, frame_raw, protocol, probes):
    receipt = args.receipt
    OLD.checked_path(WORK / 'receipts', True)
    C.need(receipt.is_absolute() and receipt.parents[2] == WORK / 'receipts' and receipt.name == 'receipt.json',
           'Expected an absolute validation receipts/<campaign>/<lane>/receipt.json path')
    OLD.checked_path(receipt.parent.parent, True)
    OLD.checked_path(receipt.parent, True)
    lane = next((item for item in C.schedule(frame) if item['side'] == 'reference' and item['lane_id'] == receipt.parent.name), None)
    C.need(lane is not None, 'Not a canonical reference lane')
    receipt_raw = OLD.raw_file(receipt, C.RECEIPT_LIMIT)

    def load_report():
        probe_bytes(args.probe_jar, probes['reference'], frame_raw)
        return audit(args, frame)

    outcome = replay_artifacts(frame, frame_raw, protocol, lane, receipt_raw,
                               lambda name, limit: OLD.raw_file(receipt.parent / name, limit), probes['reference'], load_report)
    C.need(OLD.raw_file(receipt, C.RECEIPT_LIMIT) == receipt_raw, 'Receipt changed during platform replay')
    return outcome


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='mode', required=True)
    for mode in ('build', 'check', 'verify'):
        cmd = sub.add_parser(mode)
        cmd.add_argument('--client-jar', type=Path, default=DEFAULT_CLIENT)
        cmd.add_argument('--java-home', type=Path, default=DEFAULT_JAVA)
        if mode == 'build':
            cmd.add_argument('--jar-out', type=Path, help='optional new canonical validation tools export (no overwrite)')
        else:
            cmd.add_argument('--pinset', type=Path, required=True)
            cmd.add_argument('--pinset-sha256', required=True)
            cmd.add_argument('--probe-jar', type=Path, required=mode == 'check', default=PROBE)
            if mode == 'check':
                cmd.add_argument('--seed-index', type=int, required=True)
                cmd.add_argument('--band', choices=('N', 'M', 'F'), required=True)
            else:
                cmd.add_argument('--receipt', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        frame, frame_raw, protocol = frozen_inputs()
        if args.mode == 'build':
            result = build(audit(args, frame), frame, frame_raw, args.jar_out)
        else:
            probes = C.read_pinset(args.pinset, args.pinset_sha256)
            if args.mode == 'check':
                lane = C.lane(frame, 'reference', args.seed_index, args.band)
                probe_bytes(args.probe_jar, probes['reference'], frame_raw)
                report = audit(args, frame)
                template_args(report)
                result = C.lane_ref(lane) | dict(status='REFERENCE_INPUTS_CHECKED_NOT_LAUNCHED', frame_sha256=C.FRAME_SHA,
                    probe_sha256=probes['reference'], pinset_sha256=args.pinset_sha256, code_sources=expected_sources(report, frame),
                    slot=str(SLOT), guard=GUARD, run_authorized=False)
            else:
                result = verify(args, frame, frame_raw, protocol, probes) | dict(pinset_sha256=args.pinset_sha256)
        sys.stdout.buffer.write(C.canonical(result))
        return 2 if result['status'] == C.FAILED else 0
    except (OSError, ValueError, IndexError, KeyError, TypeError, RuntimeError, BadZipFile, subprocess.SubprocessError) as error:
        print(f'26.3 multiframe terrain rejected: {type(error).__name__}: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
