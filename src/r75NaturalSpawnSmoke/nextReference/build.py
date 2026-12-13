"""Build the R75 reference diagnostic from the existing audited 26.3 cache. No game launch."""

import argparse
import base64
from contextlib import contextmanager
from io import BytesIO
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
import tomllib
from types import SimpleNamespace
from uuid import uuid4
from zipfile import ZIP_STORED, ZipFile

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE.parent))
import next_frame as N

C = N.C
LEGACY = HERE.parents[1] / 'openWorldLooseBeeSmoke/terrainMultiFrame/reference'
A = SimpleNamespace(**runpy.run_path(str(LEGACY / 'run.py')))
ARTIFACTS = {
    'next': A.WORK / 'tools/rb-r75-next-reference.jar',
    'bootstrap-followup': A.WORK / 'inputs/r75-bootstrap-followup/rb-r75-next-reference.jar',
    N.R85_FRAME: A.WORK / 'inputs/r85-natural-spread/rb-r75-next-reference.jar',
}
PACKAGE = 'rb26/terrainreference/'
FRAME = 'META-INF/rb-r75-next-frame.json'
META = 'META-INF/neoforge.mods.toml'
MOD_ID = 'rb_r75_next_reference'
ENTRY = {PACKAGE + name + '.class' for name in (
    'BlindTerrain', 'BlindTerrain$Surface', 'BlindTerrain$Center', 'BlindTerrain$Column', 'LoadedInputs',
    'NextFrameRequest', 'NextFrameRequest$Xz', 'NextFrameRequest$Center', 'NextFrameRequest$Column',
    'NextFrameRequest$Capture', 'NextFrameRequest$Reader',
    'NextReferenceScout', 'NextReferenceScout$Armed', 'NextReferenceScout$NativeReader',
)}
FIXTURE_RUN = '00000000-0000-0000-0000-00000000000a'


@contextmanager
def scratch(frame_id):
    base = A.WORK / 'tmp'
    A.OLD.checked_path(base, True)
    root = base / ('r85-naturals' if frame_id == N.R85_FRAME else 'r75-bootstrap-reference')
    root.mkdir(exist_ok=True)
    A.OLD.checked_path(root, True)
    path = root / ('build-' + uuid4().hex)
    path.mkdir()
    identity = A.OLD.checked_path(path, True)
    try:
        yield path
    finally:
        A.OLD.checked_path(root, True)
        C.need(path.parent == root and path.resolve(strict=True).parent == root
               and os.path.samestat(identity, A.OLD.checked_path(path, True)), 'Replaced private offline scratch; do not remove')
        shutil.rmtree(path)


def check_wire(invoke, java, compiler, vm, fixture_cp, classes, probe, temp, frame, frame_id):
    # This deliberately invalid-for-live registration never touches the archive or the canonical slot.
    pins = dict(forge_port='a' * 64, forge_probe='b' * 64, reference_probe='c' * 64)
    registration = C.encode(N.registration(pins, frame_id))
    pin_path = temp / 'fixture-only-registration.json'
    A.OLD.write_new(pin_path, registration)
    reg_sha = C.sha(registration)
    items = []
    for lane, count, status in (('s01-reference', 4, 'ANCHOR_READY'), ('s02-reference', 24, 'UNAVAILABLE')):
        raw = invoke(sys.executable, '-B', HERE.parent / 'next_frame.py', 'request', '--frame', frame_id,
                     '--registration', pin_path, '--registration-sha256', reg_sha, '--lane', lane)
        req = N.request(frame, reg_sha, pins, lane)
        C.need(raw == C.encode(req), 'Fixture CLI differed from the frozen request writer')
        location = temp / ('fixture-only-' + lane + '.json')
        A.OLD.write_new(location, raw)
        items.append((req, C.sha(raw), location, count, status))
    cp = os.pathsep.join(map(str, (classes, probe, fixture_cp)))
    invoke(*compiler, '-classpath', cp, '-d', classes, HERE / 'offline/RequestWireCheck.java')
    other_id = 'next' if frame_id == 'bootstrap-followup' else 'bootstrap-followup'
    other = N.frozen_frame(other_id)
    other_reg_sha = C.sha(C.encode(N.registration(pins, other_id)))
    other_frame, other_request = temp / 'other-frame.json', temp / 'other-request.json'
    A.OLD.write_new(other_frame, C.encode(other))
    A.OLD.write_new(other_request, C.encode(N.request(other, other_reg_sha, pins, 's01-reference')))
    data = invoke(java, *vm, '-classpath', cp, 'rb26.terrainreference.RequestWireCheck',
                  *(item[2] for item in items), other_frame, other_request,
                  *(cohort['seed'] for cohort in frame['cohorts'])).splitlines()
    C.need(len(data) == 3 and data[2] == b'FIXTURE_ONLY invalid wire forms rejected', 'Missing isolated JVM wire checks')
    for line, (req, req_sha, _, count, status) in zip(data, items):
        tag, tb, sb, lb = line.split()
        C.need(tag == b'FIXTURE_ONLY', 'Expected synthetic fixture output, never native evidence')
        terrain, source, log = [base64.b64decode(value, validate=True) for value in (tb, sb, lb)]
        selected = N.select(terrain, req, req_sha, FIXTURE_RUN)
        C.need(selected['status'] == status and selected['candidate_count'] == count, 'Packaged wire reader differs from Python replay')
        N.check_source(source, req, req_sha, FIXTURE_RUN, selected)
        N.check_log(log, N.markers(req, req_sha, dict(run_id=FIXTURE_RUN, pid=101), C.sha(terrain), C.sha(source)))


def build(args):
    artifact = ARTIFACTS[args.frame]
    if args.jar_out is not None:
        C.need(args.jar_out == artifact and not os.path.lexists(artifact),
               f'Export only to the new canonical {args.frame} JAR: {artifact}; no overwrite')
        A.OLD.checked_path(artifact.parent, True)
    C.need(os.name == 'nt' and args.java_home.is_absolute() and args.client_jar.is_absolute(), 'Use the absolute cached Windows JDK/client')
    frame = N.frozen_frame(args.frame)
    frame_raw = C.encode(frame)
    frame_sha = N.frame_sha(args.frame)
    C.need(C.sha(frame_raw) == frame_sha, 'Embedded frame bytes do not match the selected frozen SHA-256')
    report = A.OLD.audit(args)
    pins = report['required_pins']['fixed_jars_sha256']
    C.need({key: pins[getattr(A.P, field)] for key, field in A.OLD.KEYS.items()} == frame['platforms']['reference']['fixed_sha256'],
           'The audited modern closure does not match the new frozen frame')
    verified = report['verified']
    classpath = [Path(path) for path in verified['client_classpath_paths']]
    gson, = [path for path in classpath if path.name == 'gson-2.14.0.jar']
    native = A.native_payload()
    metadata = A.OLD.raw_file(HERE / 'resources' / META, 8192).replace(b'\r\n', b'\n')
    mod, = tomllib.loads(metadata.decode('utf-8'))['mods']
    C.need(mod['modId'] == MOD_ID and mod['version'] == '1.0.0', 'Unexpected diagnostic metadata')

    with scratch(args.frame) as temp:
        classes, tests, home = (temp / name for name in ('classes', 'tests', 'home'))
        for directory in (classes, tests, home):
            directory.mkdir()
        override = dict.fromkeys(('CLASSPATH', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS'), '')
        override |= dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
        override |= dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
        env = A.OLD.environment(override)
        bin_dir = Path(verified['java_25']['home']) / 'bin'
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
        javac = [bin_dir / 'javac.exe', *('-J' + flag for flag in vm)]
        flags = ['--release', '25', '-proc:none', '-encoding', 'UTF-8']

        def invoke(*tokens):
            task = subprocess.run(list(map(str, tokens)), cwd=temp, env=env, stdin=subprocess.DEVNULL,
                                  capture_output=True, timeout=120)
            C.need(task.returncode == 0, f'{Path(tokens[0]).name} exited {task.returncode}: '
                   + (task.stderr + task.stdout)[-12000:].decode(errors='replace'))
            return task.stdout

        # Use the old ABI shim source and only its two audited NativeTerrain class files; no old entry point.
        sources = [LEGACY / 'java' / PACKAGE / 'BlindTerrain.java']
        for source in sorted((HERE / 'java' / PACKAGE).glob('*.java')):
            if source.name == 'NextFrameRequest.java':
                # Resolve the single pin at compile time, never from the request or a runtime option.
                template = A.OLD.raw_file(source, 64 * 1024)
                marker = b'@FRAME_SHA256@'
                C.need(template.count(marker) == 1, 'Expected exactly one compile-time frame pin')
                source = temp / source.name
                A.OLD.write_new(source, template.replace(marker, frame_sha.encode('ascii')))
            sources.append(source)
        cp = os.pathsep.join(map(str, (*classpath, A.BASE_PROBE)))
        argv = temp / 'javac.args'
        A.OLD.write_new(argv, A.P.argfile([*flags, '-classpath', cp, '-d', str(classes), *map(str, sources)]).encode('utf-8'))
        invoke(*javac, '@' + str(argv))
        compiled = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*') if p.is_file()}
        C.need(compiled.keys() == ENTRY and not compiled.keys() & native.keys(), 'Unexpected compiled payload or recompiled native reader')
        files = compiled | native | {FRAME: frame_raw, META: metadata, A.MANIFEST: A.MANIFEST_BYTES}
        product = A.pack(files)
        with ZipFile(BytesIO(product)) as jar:
            C.need(len(product) <= A.JAR_LIMIT and jar.namelist() == sorted(files)
                   and all(entry.compress_type == ZIP_STORED and jar.read(entry) == files[entry.filename] for entry in jar.infolist()),
                   'Packaged native adapter entries changed')
        probe = temp / artifact.name
        A.OLD.write_new(probe, product)
        if args.wire_fixture:
            check_wire(invoke, bin_dir / 'java.exe', [*javac, *flags], vm, gson, tests, probe, temp, frame, args.frame)
    if args.jar_out is not None:
        A.OLD.checked_path(artifact.parent, True)
        A.OLD.write_new(artifact, product)
    return dict(status='REFERENCE_COMPILED_NOT_LAUNCHED', launch_attempted=False, frame_sha256=frame_sha,
                probe_sha256=C.sha(product), native_classes_sha256={key: C.sha(value) for key, value in sorted(native.items())},
                exported_jar=str(args.jar_out) if args.jar_out is not None else None, isolated_wire_fixture_pass=args.wire_fixture)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java-home', type=Path, default=A.DEFAULT_JAVA)
    parser.add_argument('--client-jar', type=Path, default=A.DEFAULT_CLIENT)
    parser.add_argument('--frame', choices=N.FRAME_IDS, default='next')
    parser.add_argument('--jar-out', type=Path, help='optional canonical JAR for the selected frame; exclusive create')
    parser.add_argument('--wire-fixture', action='store_true', help='also run only the wire fixture (no engine classes on its classpath)')
    try:
        print(json.dumps(build(parser.parse_args()), indent=2, sort_keys=True))
        return 0
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        print(f'R75 reference compile rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
