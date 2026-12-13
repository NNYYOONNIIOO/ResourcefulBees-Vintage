#!/usr/bin/env python3
"""Opt-in javac-only End checks; no game, Gradle, system temp or runtime lease."""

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

import scout_contract as contract

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldend'


@contextmanager
def owned_scratch():
    parent = VALIDATION / 'tmp'
    if parent.resolve(strict=True) != parent or not parent.is_dir():
        raise ValueError(f'Require the existing, non-redirected scratch parent: {parent}')
    root = Path(tempfile.mkdtemp(prefix='end-scout-offline-', dir=parent))
    identity = root.lstat()
    try:
        yield root
    finally:
        if (root.parent != parent or root.resolve(strict=True) != root or not root.is_dir()
                or getattr(root.lstat(), 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or not os.path.samestat(root.lstat(), identity)):
            raise ValueError(f'Refusing to remove replaced offline output: {root}')
        shutil.rmtree(root)


def check(jdk, gradle):
    cache = gradle / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar'
    build = VALIDATION / 'port-build/build'
    port_classes = build / 'classes/java/main'
    if not port_classes.is_dir():
        raise ValueError(f'Use the existing mapped port classes (EndCensus links production types): {port_classes}')
    cp = [forge, port_classes, *HEADLESS['server_classpath'](gradle, forge)[2:]]
    suffix = '.exe' if os.name == 'nt' else ''
    javac, java = (jdk / f'bin/{name}{suffix}' for name in ('javac', 'java'))
    for path in (javac, java, *cp):
        path.resolve(strict=True)
    with owned_scratch() as root:
        env = {k: v for k, v in os.environ.items()
               if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update({key: str(root) for key in ('TEMP', 'TMP', 'TMPDIR', 'USERPROFILE', 'HOME', 'APPDATA', 'LOCALAPPDATA')})
        opts = ['-Duser.language=en', '-Duser.country=US', '-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']
        package = HERE / 'java' / PACKAGE.replace('.', '/')

        def call(*args):
            subprocess.run(list(map(str, args)), cwd=root, env=env, check=True, timeout=120)

        classes = root / 'classes'
        classes.mkdir()
        tests = root / 'checks'
        tests.mkdir()

        def compile_to(out, classpath, sources):
            call(javac, *('-J' + opt for opt in opts), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
                 '-cp', os.pathsep.join(map(str, classpath)), '-d', out, *sources)

        compile_to(classes, cp, sorted(package.rglob('*.java')))
        compile_to(tests, [classes], [HERE / 'offline/EndFrameCheck.java', HERE / 'offline/EndProtocolCheck.java'])
        offline_cp = os.pathsep.join(map(str, [tests, classes]))
        call(java, *opts, '-cp', offline_cp, PACKAGE + '.EndFrameCheck')
        call(java, *opts, '-cp', offline_cp, PACKAGE + '.EndProtocolCheck', HERE)
        print('PASS: End scout compiles against cached MCP Forge 2859; pure frame and protocol checks passed.', flush=True)

        mcp, srg = root / 'end-mcp.jar', root / 'end-srg.jar'
        with ZipFile(mcp, 'x', ZIP_DEFLATED) as archive:
            archive.writestr('META-INF/MANIFEST.MF', f'Manifest-Version: 1.0\r\nPremain-Class: {contract.AGENT}\r\n\r\n')
            for item in sorted(classes.rglob('*.class')):
                archive.write(item, item.relative_to(classes).as_posix())
        tool = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
        mapping = build / 'createMcpToSrg/output.tsrg'
        call(java, *opts, '-cp', os.pathsep.join(map(str, [tool, *cp])), 'net.md_5.specialsource.SpecialSource',
             '--in-jar', mcp, '--out-jar', srg, '--srg-in', mapping, '--live')
        contract.check_probe(srg, seeded=True)
        try:
            contract.check_probe(mcp)
        except ValueError as error:
            if 'Expected SRG' not in str(error):
                raise
        else:
            raise AssertionError('Launcher accepted the MCP probe')

        asm, = (item for item in cp if item.name == 'asm-debug-all-5.2.jar')
        compile_to(tests, [srg, asm], [HERE / 'offline/EndAgentCheck.java'])
        host_srg = cache / 'minecraft_user_repo/net/minecraftforge/forge/1.12.2-14.23.5.2859/forge-1.12.2-14.23.5.2859-srg.jar'
        call(java, *opts, '-cp', os.pathsep.join(map(str, [tests, srg, asm])), PACKAGE + '.launch.EndAgentCheck', host_srg, forge)
        print('PASS: SRG link names and passive provider/generator entry hooks checked; no Minecraft bootstrap.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, required=True)
    parser.add_argument('--gradle-home', type=Path, required=True)
    args = parser.parse_args()
    check(args.jdk.resolve(strict=True), args.gradle_home.resolve(strict=True))
