#!/usr/bin/env python3
"""Compile and inspect the Nether scout with existing caches; never launch FML/Minecraft."""

import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import runpy
import shutil
import stat
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

import scout_contract as c
from verify import FFD, load_protocol, pinned


HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
FORGE_MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'
PROVIDER = 'net/minecraft/world/gen/ChunkProviderServer.class'


@contextmanager
def owned_scratch():
    expected = VALIDATION / 'tmp'
    parent = expected.resolve(strict=True)
    if parent != expected or not parent.is_dir():
        raise ValueError(f'Use the existing non-redirected validation tmp: {expected}')
    root = Path(tempfile.mkdtemp(prefix='nether-scout-offline-', dir=parent))
    identity = root.lstat()
    try:
        yield root
    finally:
        current = root.lstat()
        if (root.parent != parent or root.resolve(strict=True) != root or not stat.S_ISDIR(current.st_mode)
                or getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or not os.path.samestat(current, identity)):
            raise ValueError(f'Refusing to remove a replaced offline scratch: {root}')
        shutil.rmtree(root)


def check(jdk, gradle, build):
    protocol = load_protocol()
    pinned(VALIDATION / FFD, protocol['forge']['ffd_sha256'])
    cache = gradle / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE_MAPPED}/forge-{FORGE_MAPPED}.jar'
    ffd = (cache / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / FFD_MAPPED
           / f'farmers-future-delight-1637097-{FFD_MAPPED}.jar')
    tool = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    mapping = build / 'createMcpToSrg/output.tsrg'
    dependencies = HEADLESS['server_classpath'](gradle, forge)[2:]
    asm, = (p for p in dependencies if p.name == 'asm-debug-all-5.2.jar')
    cp = [build / 'classes/java/main', forge, ffd, *dependencies]
    suffix = '.exe' if os.name == 'nt' else ''
    javac, java = (jdk / f'bin/{name}{suffix}' for name in ('javac', 'java'))
    for path in (javac, java, tool, mapping, *cp):
        path.resolve(strict=True)

    with owned_scratch() as root:
        classes = root / 'classes'
        classes.mkdir()
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update({key: str(root) for key in ('TEMP', 'TMP', 'TMPDIR', 'USERPROFILE', 'HOME', 'APPDATA', 'LOCALAPPDATA')})
        opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']

        def call(*cmd):
            subprocess.run([str(arg) for arg in cmd], cwd=root, env=env, check=True, timeout=180)

        def compile_to(out, classpath, sources):
            call(javac, *('-J' + opt for opt in opts), '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', out,
                 '-cp', os.pathsep.join(map(str, classpath)), *sources)

        def remap(src, dst):
            call(java, *opts, '-cp', os.pathsep.join(map(str, [tool, *cp])), 'net.md_5.specialsource.SpecialSource',
                 '--in-jar', src, '--out-jar', dst, '--srg-in', mapping, '--live')

        compile_to(classes, cp, sorted((HERE / 'java').rglob('*.java')))
        print('PASS: Nether scout compiled against the cached Forge 2859/FFD 9983436 MCP classpath', flush=True)
        mcp, srg = root / 'scout-mcp.jar', root / 'scout-srg.jar'
        with ZipFile(mcp, 'x', ZIP_DEFLATED) as jar:
            jar.writestr('META-INF/MANIFEST.MF', f'Manifest-Version: 1.0\r\nPremain-Class: {c.AGENT}\r\n\r\n')
            for cls in sorted(classes.rglob('*.class')):
                jar.write(cls, cls.relative_to(classes).as_posix())
        remap(mcp, srg)
        c.check_jar(srg)
        try:
            c.check_jar(mcp)
        except ValueError as error:
            if 'not the mapped scout' not in str(error):
                raise
        else:
            raise ValueError('MCP sidecar was accepted as SRG')

        host, host_srg = root / 'provider-mcp.jar', root / 'provider-srg.jar'
        with ZipFile(forge) as original, ZipFile(host, 'x', ZIP_DEFLATED) as single:
            single.writestr(PROVIDER, original.read(PROVIDER))
        remap(host, host_srg)
        tests = root / 'checks'
        tests.mkdir()
        compile_to(tests, [srg, asm], sorted((HERE / 'offline').glob('*.java')))
        check_cp = os.pathsep.join(map(str, [tests, srg, asm]))
        call(java, *opts, '-cp', check_cp, c.PACKAGE + '.launch.CheckProviderFence', host_srg)
        call(java, *opts, '-cp', check_cp, c.PACKAGE + '.CheckStagedJarOrigin')
        print('PASS: SRG sidecar/agent ABI checked; temporary outputs removed after this check', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('jdk', 'gradle-home', 'build'):
        parser.add_argument('--' + arg, type=Path, required=True)
    args = parser.parse_args()
    try:
        check(*(getattr(args, attr).resolve(strict=True) for attr in ('jdk', 'gradle_home', 'build')))
    except (OSError, ValueError, subprocess.SubprocessError, KeyError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
