#!/usr/bin/env python3
"""Offline next-frame Forge adapter build/check. Never starts Minecraft, Gradle, or a slot."""

import argparse
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import stat
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
TEMP_ROOT = VALIDATION / 'tmp'
PROBE_NAME = 'rb-r75-next-forge.jar'
FFD = VALIDATION / ('inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/'
                    'farmers-future-delight-1637097-9983436.jar')
MAPPING = VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.nextforge'
ENTRY = PACKAGE.replace('.', '/') + '/'
RUN = 'e89ab66a-3fc2-4cef-a044-681fe34d8bfe'
MANIFEST = 'META-INF/MANIFEST.MF'
REPARSE = getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400)
sys.path.insert(0, str(HERE.parent))
import next_frame as contract

TOOLS = {'next': VALIDATION / 'tools' / PROBE_NAME,
         'bootstrap-followup': VALIDATION / 'inputs/r75-bootstrap-followup' / PROBE_NAME,
         contract.R85_FRAME: VALIDATION / 'inputs/r85-natural-spread' / PROBE_NAME}


def require(condition, text):
    if not condition:
        raise ValueError(text)


def stable(path, kind):
    require(path.is_absolute(), f'Expected absolute local path: {path}')
    for current in (path, *path.parents):
        info = current.lstat()
        check = kind if current == path else stat.S_ISDIR
        require(check(info.st_mode) and not (getattr(info, 'st_file_attributes', 0) & REPARSE),
                f'Expected ordinary path without reparse points: {current}')
    require(path.resolve(strict=True) == path, f'Expected canonical path: {path}')
    return path


@contextmanager
def scratch(frame_id):
    parent = stable(TEMP_ROOT, stat.S_ISDIR) / ('r85-naturals' if frame_id == contract.R85_FRAME else 'r75-bootstrap-forge')
    parent.mkdir(exist_ok=True)
    stable(parent, stat.S_ISDIR)
    root = Path(tempfile.mkdtemp(prefix='rb-r75-next-forge-', dir=parent))
    identity = stable(root, stat.S_ISDIR).lstat()
    try:
        yield root
    finally:
        stable(root, stat.S_ISDIR)
        require(root.parent == parent and root.name.startswith('rb-r75-next-forge-')
                and os.path.samestat(identity, root.lstat()),
                'Refusing cleanup outside the owned validation scratch directory')
        shutil.rmtree(root)


def pack(classes):
    stream = io.BytesIO()
    with ZipFile(stream, 'w') as jar:
        for name, content in [(MANIFEST, b'Manifest-Version: 1.0\r\n\r\n'), *sorted(classes.items())]:
            jar.writestr(ZipInfo(name), content, ZIP_DEFLATED)
    return stream.getvalue()


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def check_fixtures(raw, pid, requests):
    lines = raw.splitlines()
    require(lines[0] == f'PARENT_PID_CHECK\t{pid}'.encode('ascii'), 'Java HotSpot PID does not match its child')
    counts = {}
    for line in lines[1:]:
        tag, lane, case, chunks, terrain, source, log = line.split(b'\t')
        lane, case = lane.decode('ascii'), case.decode('ascii')
        require(tag == b'FIXTURE' and lane in requests and lane + '/' + case not in counts, 'Unexpected offline fixture')
        req_raw = requests[lane]
        req, req_sha = json.loads(req_raw), digest(req_raw)
        terrain, source, log = (base64.b64decode(piece, validate=True) for piece in (terrain, source, log))
        result = contract.select(terrain, req, req_sha, RUN)
        expected = {'first': 1, 'boundary': 4, 'exhausted': 24}[case]
        require(result['candidate_count'] == expected and result['survey_columns'] == expected * 52,
                'Wrong full/first-qualifying fixture prefix')
        expected_status = 'UNAVAILABLE' if case == 'exhausted' else 'ANCHOR_READY'
        require(result['status'] == expected_status and result.get('plains_columns') == (None if expected == 24 else 39),
                'Wrong exact Plains threshold in fixture')
        require(int(chunks) == contract.boundary(req, expected)[1]['loaded_chunks'], 'Wrong unique fixture chunk count')
        contract.check_source(source, req, req_sha, RUN, result)
        contract.check_log(log, contract.markers(req, req_sha, {'run_id': RUN, 'pid': pid}, digest(terrain), digest(source)))
        counts[lane + '/' + case] = int(chunks)
    require(len(counts) == 6, 'Missing offline fixture coverage')
    return counts


def check_lifecycle(probe_dump, forge_dump, method):
    about = method(forge_dump, 'boolean serverAboutToStart(java.lang.Object);')
    require(about.index('LoadController.distributeStateMessage:') < about.index('LoadController.transition:'),
            'Pinned FML no longer dispatches ABOUT_TO_START before its state transition')
    stopping = method(forge_dump, 'void serverStopping();')
    stopped = method(forge_dump, 'void serverStopped();')
    require('LoaderState.SERVER_STOPPING:' in stopping and 'iconst_0' in stopping and
            stopping.count('LoadController.transition:') == 1 and
            stopped.index('LoaderState.SERVER_STOPPED:') < stopped.index('LoaderState.AVAILABLE:') and
            stopped.count('LoadController.transition:') == 2 and stopped.count('iconst_1') == 2,
            'Changed pinned FML normal/forced shutdown path')
    collect = method(probe_dump, 'NextForgeScout$Evidence collect(')
    about_call = collect.index('FMLCommonHandler.handleServerAboutToStart:')
    require(collect.index('NextRequest.save:') < collect.index('func_71261_m:') < about_call,
            'Bind the actual scout save folder before FML or the pre-world datapack scan sees null')
    require(collect.index('Method verifyMods:') < about_call and
            collect.index('FMLCommonHandler.handleServerStarted:') < collect.index('ScoutLifecycle.fullyStarted:') <
            collect.index('ScoutEvidence.begin:') and 'Throwable.addSuppressed:' in collect,
            'Probe no longer arms cleanup only after normal startup or drops primary failure protection')
    require(all(token in probe_dump for token in ('LoaderState.SERVER_STARTED:', 'LoaderState.SERVER_STOPPING:', 'Loader.isInState:')),
            'Probe teardown is no longer bound to exact live FML states')


def write_new(path, raw):
    with path.open('xb') as out:
        out.write(raw)
        out.flush()
        os.fsync(out.fileno())


def java_frame(root, frame_sha, namespace, geometry):
    contract.C.digest(frame_sha, 'build frame')
    require(re.fullmatch(r'[a-z0-9/-]+', namespace), 'Invalid Java design namespace literal')
    source = root / 'ScoutFrame.java'
    write_new(source, (f'package {PACKAGE};\n'
                       'final class ScoutFrame {\n'
                       f'    static final String FRAME_SHA = "{frame_sha}";\n'
                       f'    static final String DESIGN_NAMESPACE = "{namespace}";\n'
                       f'    static final int OUTER = {geometry["chebyshev_max"]};\n'
                       f'    static final int MIN_CENTER_SEPARATION = {geometry.get("min_center_chebyshev_separation", 0)};\n'
                       '}\n').encode('ascii'))
    return source


def check_publication(output):
    if output != TOOLS['next']:
        stable(output.parent.parent, stat.S_ISDIR)
        output.parent.mkdir(exist_ok=True)
    stable(output.parent, stat.S_ISDIR)
    require(not os.path.lexists(output), f'Will not overwrite {output}')


def build(args):
    frame = args.frame
    output = TOOLS[frame]
    other_frame = 'next' if frame == 'bootstrap-followup' else 'bootstrap-followup'
    geometry = contract.frozen_frame(frame)['geometry']
    contract.frozen_frame(other_frame)
    frame_sha = contract.frame_sha(frame)
    namespace = contract.design_namespace(frame)
    if args.publish:
        check_publication(output)
    # Reuse only the existing offline cache locator and audited bytecode assertions. No runner calls.
    old = runpy.run_path(str(REPO / 'src/openWorldLooseBeeSmoke/terrainForge/offline/check_java.py'))
    gradle = stable(args.gradle_home, stat.S_ISDIR)
    jdk = stable(args.jdk, stat.S_ISDIR)
    java, javac, javap = (stable(jdk / 'bin' / (name + '.exe'), stat.S_ISREG) for name in ('java', 'javac', 'javap'))
    engine = old['HEADLESS']['server_classpath'](gradle, output)
    cache = gradle / 'caches/forge_gradle'
    minecraft_user = cache / 'minecraft_user_repo/net/minecraftforge/forge'
    forge, mapped = old['FORGE'], old['MAPPED']
    mapped_jar = minecraft_user / mapped / f'forge-{mapped}.jar'
    srg_forge = minecraft_user / forge / f'forge-{forge}-srg.jar'
    remapper = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    for item in (FFD, MAPPING, mapped_jar, srg_forge, remapper, *engine[1:]):
        stable(item, stat.S_ISREG)
    contract.check_jar(FFD, contract.PLATFORMS['forge']['fixed_sha256']['ffd'], 'official FFD 1.7.1 / 9983436')
    mapping = MAPPING.read_bytes().replace(b'\r\n', b'\n')
    require(digest(mapping) == MAPPING_SHA, 'Wrong MCP-to-SRG mapping bytes')
    gson = stable(old['STOCK']['cached_jar'](gradle, 'com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'), stat.S_ISREG)
    compile_cp = [mapped_jar, FFD, *engine[2:]]
    fixture_cp = [gson, *(entry for entry in engine if entry.name.startswith(('launchwrapper-', 'log4j-')))]

    with scratch(frame) as root:
        excluded = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH'}
        env = {key: value for key, value in os.environ.items() if key.upper() not in excluded}
        env.update(TMP=str(root), TEMP=str(root), TMPDIR=str(root))
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}', '-Dfile.encoding=UTF-8']
        jvm = ['-J' + value for value in vm]
        java_flags = ['-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8']

        def checked(*command):
            with subprocess.Popen(list(map(str, command)), cwd=root, env=env, stdin=subprocess.DEVNULL,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE) as child:
                try:
                    stdout, stderr = child.communicate(timeout=90)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.communicate()
                    raise
                require(child.returncode == 0, (stdout + stderr).decode('utf-8', errors='replace')[-6000:])
                return stdout, stderr, child.pid

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        version = b''.join(checked(java, *vm, '-version')[:2])
        require(b'version "1.8.0_202"' in version and b'HotSpot' in version, 'Use the pinned HotSpot 8u202 JDK')
        require(b'javac 1.8.0_202' in b''.join(checked(javac, *jvm, '-version')[:2]), 'Use javac 8u202')
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        fixed_frame = java_frame(root, frame_sha, namespace, geometry)
        checked(javac, *jvm, *java_flags, '-d', classes, '-cp', cp(compile_cp), fixed_frame,
                *sorted((HERE / 'java').rglob('*.java')))
        compiled = {path.relative_to(classes).as_posix(): path.read_bytes() for path in classes.rglob('*.class')}
        require(compiled and all(name.startswith(ENTRY) for name in compiled), 'Unexpected sidecar class namespace')
        map_path, mcp, raw_srg, artifact = (root / name for name in ('map.tsrg', 'mcp.jar', 'raw-srg.jar', PROBE_NAME))
        write_new(map_path, mapping)
        write_new(mcp, pack(compiled))
        checked(java, *vm, '-cp', cp([remapper, *compile_cp]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mcp, '--out-jar', raw_srg, '--srg-in', map_path, '--live')
        with ZipFile(raw_srg) as jar:
            names = [name for name in jar.namelist() if not name.endswith('/') and name != MANIFEST]
            require(len(names) == len(compiled) and set(names) == set(compiled), 'Remapping changed sidecar contents')
            packed = pack({name: jar.read(name) for name in names})
        write_new(artifact, packed)
        probe_sha = digest(packed)
        probe_dump = checked(javap, *jvm, '-classpath', artifact, '-c', '-p',
                             *(PACKAGE + '.' + klass for klass in ('NextForgeScout', 'NativeSurface',
                                 'NativeSurface$ColumnAccess', 'NativeSurface$ProviderAccess', 'launch.NextForgeTweaker')))[0].decode().replace('\r\n', '\n')
        old['check_probe'](probe_dump)
        require(all(token in probe_dump for token in ('NextForgeScout', 'NativeChunkGate.read:', 'NativeChunkGate.confirm:',
                                                       'ScoutFiles.codeSource:', 'FileDescriptor.out:')),
                'Missing wired prefix, code-source, or process stdout operations')
        engine_dump = checked(javap, *jvm, '-classpath', srg_forge, '-c', '-p', 'net.minecraft.world.gen.ChunkProviderServer',
                              'net.minecraft.world.chunk.Chunk', 'net.minecraft.world.gen.ChunkGeneratorOverworld')[0].decode()
        old['check_engine'](engine_dump.replace('\r\n', '\n'))
        fml_dump = checked(javap, *jvm, '-classpath', engine[1], '-c', '-p',
                           'net.minecraftforge.fml.common.Loader')[0].decode().replace('\r\n', '\n')
        check_lifecycle(probe_dump, fml_dump, old['method'])
        # Validate the same Java class constants that the write-free platform preflight requires.
        from nextForgeHost import platform_forge
        platform_forge.check_probe(artifact, frame)

        # This is not a frozen launch registration: only the probe pin is real. Invoke the real CLI on it
        # exclusively for byte-compatible, synthetic verification, in scratch; do not emit an archive.
        pins = {'forge_port': 'a' * 64, 'forge_probe': probe_sha, 'reference_probe': 'b' * 64}
        requests = {}
        for frame_id, suffix in ((frame, ''), (other_frame, '.other')):
            specimen = contract.C.encode(contract.registration(pins, frame_id))
            reg_file = root / ('offline-registration' + suffix + '.json')
            write_new(reg_file, specimen)
            for lane in ('s01-forge', 's02-forge'):
                raw = checked(sys.executable, '-B', HERE.parent / 'next_frame.py', 'request', '--frame', frame_id,
                              '--lane', lane, '--registration', reg_file, '--registration-sha256', digest(specimen))[0]
                write_new(root / (lane + suffix + '.request.json'), raw)
                if frame_id == frame:
                    requests[lane] = raw
        checked(javac, *jvm, *java_flags, '-d', tests, '-cp', cp([artifact, *fixture_cp]),
                *sorted((HERE / 'offline').glob('*.java')))
        lifecycle, _, _ = checked(java, *vm, '-cp', cp([tests, artifact, gson]), PACKAGE + '.LifecycleCases')
        require(lifecycle.strip() == b'FML_LIFECYCLE_OFFLINE_OK 10', 'Missing offline lifecycle regression coverage')
        stdout, _, pid = checked(java, *vm, '-cp', cp([tests, artifact, *fixture_cp]), PACKAGE + '.OfflineCases', root, artifact, probe_sha)
        counts = check_fixtures(stdout, pid, requests)
    if args.publish:
        stable(output.parent, stat.S_ISDIR)
        write_new(output, packed)
    return {'status': 'OFFLINE_SRG_CHECKED_NOT_LAUNCHED', 'probe_sha256': probe_sha,
            'frame': frame, 'frame_sha256': frame_sha, 'design_namespace': namespace,
            'synthetic_lane_prefixes': counts, 'lifecycle_cases': 10, 'cross_frame_cases': 2,
            'jar': str(output) if args.publish else None}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=Path(r'C:\Program Files\Java\jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--frame', choices=contract.FRAME_IDS, default='next')
    parser.add_argument('--publish', action='store_true', help='write only the fixed output for this frame, never overwrite')
    try:
        print(json.dumps(build(parser.parse_args()), indent=2))
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as failure:
        print(f'Next Forge offline build rejected: {failure}', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
