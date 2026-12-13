#!/usr/bin/env python3
"""Compile and remap just the probe using already-built/offline inputs; never launch Forge."""
import argparse
from contextlib import contextmanager
from io import BytesIO
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
import run as runner

FORGE_MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'
CHECK = runner.PACKAGE + '.launch.CheckNativeNestWeave'
CHECK_PROTOCOL = runner.PACKAGE + '.CheckPlainsProtocol'
VALIDATION_TMP = runner.ROOT.parent.parent / 'work/forge-validation/tmp'


@contextmanager
def owned_scratch():
    """Unique scratch under the existing validation tmp; not in the checkout or a slot."""
    parent = VALIDATION_TMP.resolve(strict=True)
    if parent != VALIDATION_TMP or not parent.is_dir():
        raise ValueError(f'Use the existing non-redirected validation tmp: {VALIDATION_TMP}')
    root = Path(tempfile.mkdtemp(prefix='open-world-bee-offline-', dir=parent))
    identity = root.lstat()
    try:
        yield root
    finally:
        current = root.lstat()
        if (root.parent != parent or root.resolve(strict=True) != root or not stat.S_ISDIR(current.st_mode)
                or getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or not os.path.samestat(current, identity)):
            raise ValueError(f'Refusing to remove replaced offline scratch {root}')
        shutil.rmtree(root)


def expect_rejected(check, reason):
    try:
        check()
    except ValueError as expected:
        if reason not in str(expected):
            raise
    else:
        raise AssertionError(f'Expected rejection: {reason}')


def check_neighbor_class_entries(port, expected_port_sha):
    c = runner.c
    paths = [runner.RB + c.GENERATOR_CLASS, runner.RB + c.TERRAIN_CLASS]
    with ZipFile(port) as original:
        entries = {key: original.read(key) for key in (*paths, c.VILLAGE_TEMPLATE)}
    for wanted, neighbor in (paths, paths[::-1]):
        # Deliberately exercise the inner ABI gate separately from the outer release hash.
        with BytesIO() as data:
            with ZipFile(data, 'w') as swapped:
                for key, raw in entries.items():
                    swapped.writestr(key, entries[neighbor] if key == wanted else raw)
            data.seek(0)
            with ZipFile(data) as swapped:
                expect_rejected(lambda: runner.check_port_entries(swapped, expected_port_sha),
                                'Unreviewed release ' + wanted.removeprefix(runner.RB))
    print('PASS: replacing either pinned R56 class with its actual sibling class fails the entry gate', flush=True)


def inspect(jdk, gradle, build, port, expected_port_sha=None, wrong_release=None):
    cache = gradle / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE_MAPPED}/forge-{FORGE_MAPPED}.jar'
    ffd = (cache / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / FFD_MAPPED
           / f'farmers-future-delight-1637097-{FFD_MAPPED}.jar')
    special_source = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    main = build / 'classes/java/main'
    mapping = build / 'createMcpToSrg/output.tsrg'
    dependencies = runner.HEADLESS['server_classpath'](gradle, forge)[2:]
    asm, = (p for p in dependencies if p.name == 'asm-debug-all-5.2.jar')
    classpath = [main, forge, ffd, *dependencies]
    exe = '.exe' if os.name == 'nt' else ''
    javac, java, javap = (jdk / f'bin/{name}{exe}' for name in ('javac', 'java', 'javap'))
    for path in (port, javac, java, javap, special_source, mapping, *classpath):
        path.resolve(strict=True)

    with owned_scratch() as root:
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
        opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']
        jopts = ['-J' + opt for opt in opts]

        def checked(*cmd):
            subprocess.run([str(arg) for arg in cmd], cwd=root, env=env, check=True, timeout=180)

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', classes,
                '-cp', cp(classpath), *sorted((HERE / 'java').rglob('*.java')))
        print('PASS: probe source compiled against cached Forge 2859 MCP/FFD and current port classes', flush=True)
        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', tests,
                '-cp', cp([classes, asm]), HERE / 'offline/CheckNativeNestWeave.java')
        checked(java, *opts, '-cp', cp([classes, tests, asm]), CHECK, port)
        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', tests,
                '-cp', cp([classes, *classpath]), HERE / 'offline/CheckPlainsProtocol.java')
        protocol_args = []
        for i, (seed, pin) in enumerate(runner.c.INPUT['PROTOCOL_PINS'].items()):
            (root / f'protocol-{i}.json').write_bytes(runner.c.protocol_bytes(seed))
            protocol_args += [str(seed), pin]
        checked(java, *opts, '-cp', cp([classes, tests, *classpath]), CHECK_PROTOCOL, *protocol_args)

        # Same cached SpecialSource, mappings and live inheritance resolution as ForgeGradle 3 RenameJar.
        # This JAR is test-only and deleted; the handoff artifact must come from the shared Gradle build.
        mapped_jar, srg_jar = root / 'mapped.jar', root / 'srg.jar'
        with ZipFile(mapped_jar, 'x', ZIP_DEFLATED) as jar:
            jar.writestr('META-INF/MANIFEST.MF', f'Manifest-Version: 1.0\r\nPremain-Class: {runner.AGENT}\r\n\r\n')
            for path in sorted(classes.rglob('*.class')):
                jar.write(path, path.relative_to(classes).as_posix())
        checked(java, *opts, '-cp', cp([special_source, *classpath]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mapped_jar, '--out-jar', srg_jar, '--srg-in', mapping, '--live')
        port_sha, abi = runner.check_jars(port, srg_jar, expected_port_sha)
        print(f'PASS: {port_sha} accepted with pins {abi}', flush=True)
        if expected_port_sha is not None:
            expect_rejected(lambda: runner.check_jars(port, srg_jar), 'R56 requires an explicit --expected-port-sha256')
            check_neighbor_class_entries(port, expected_port_sha)
            if wrong_release is not None:
                with ZipFile(wrong_release) as neighbor:
                    runner.require(runner.check_port_entries(neighbor, expected_port_sha) == abi,
                                   'The nearby release control must share R56 attribution classes/assets')
                expect_rejected(lambda: runner.check_jars(wrong_release, srg_jar, expected_port_sha), 'R56 release SHA-256')
                print(f'PASS: nearby release {runner.FILE_SHA(wrong_release)} has the same ABI but fails the R56 package pin', flush=True)
        for seed in runner.c.INPUT['PROTOCOL_PINS']:
            runner.check_multiseed_probe(srg_jar, seed)
        disassembly = subprocess.run([str(javap), *jopts, '-classpath', str(srg_jar), '-c', '-p',
                                      runner.PACKAGE + '.OpenWorldBeeProbe'], cwd=root, env=env, check=True,
                                     capture_output=True, timeout=30).stdout
        runner.require(disassembly.count(b'net/minecraft/world/World.func_72905_C:()J') == 2,
                       'Expected two stock SRG seed calls declared on World, not an inherited WorldServer call')
        expect_rejected(lambda: runner.check_jars(port, mapped_jar, expected_port_sha), 'not the mapped development probe')
        print('PASS: remapped probe accepted, mapped probe rejected; release placement/template pins matched', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('jdk', 'gradle-home', 'build', 'port-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--expected-port-sha256', choices=(runner.c.R56_PORT_SHA,))
    parser.add_argument('--reject-same-abi-port-jar', type=Path, help='nearby release with the same class ABI but a different full digest')
    args = parser.parse_args()
    if args.reject_same_abi_port_jar is not None and args.expected_port_sha256 is None:
        parser.error('--reject-same-abi-port-jar requires --expected-port-sha256')
    inspect(*(path.resolve(strict=True) for path in (args.jdk, args.gradle_home, args.build, args.port_jar)),
            args.expected_port_sha256, args.reject_same_abi_port_jar)


if __name__ == '__main__':
    main()
