"""Compile, reobfuscate and inspect only the R75 sidecar from existing local caches."""

import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import runpy
import shutil
import stat
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

import contract as C
from provision import validate_probe_jar

HERE = Path(__file__).resolve().parent
BASE = HERE.parent / 'openWorldLooseBeeSmoke'
FORGE = '1.12.2-' + C.FORGE
SNAPSHOT = '_mapped_snapshot_20171003-1.12'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.r75'
PROBE = PACKAGE + '.R75NaturalSpawnProbe'


@contextmanager
def scratch():
    root = Path(tempfile.mkdtemp(dir=HERE, prefix='.offline-r75-'))
    original = root.lstat()
    try:
        yield root
    finally:
        current = root.lstat()
        if (root.parent != HERE or root.resolve(strict=True) != root or not stat.S_ISDIR(current.st_mode)
                or getattr(current, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0)
                or not os.path.samestat(original, current)):
            raise ValueError(f'Refusing to remove replaced offline scratch {root}')
        shutil.rmtree(root)


def build_probe(args):
    cache = args.gradle_home / 'caches/forge_gradle'
    forge_repo = cache / 'minecraft_user_repo/net/minecraftforge/forge'
    mapped_forge = forge_repo / (FORGE + SNAPSHOT) / f'forge-{FORGE}{SNAPSHOT}.jar'
    srg_forge = forge_repo / FORGE / f'forge-{FORGE}-srg.jar'
    ffd_coord = 'farmers-future-delight-1637097'
    mapped_ffd = (cache / f'deobf_dependencies/curse/maven/{ffd_coord}/{C.FFD_CURSE_FILE}{SNAPSHOT}'
                  / f'{ffd_coord}-{C.FFD_CURSE_FILE}{SNAPSHOT}.jar')
    remapper = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    libraries = runpy.run_path(str(HERE.parents[1] / 'src/sculkSmoke/run-release.py'))
    # Stock server JAR supplies bundled libraries (Gson, etc.); mapped Forge comes first.
    deps = libraries['server_classpath'](args.gradle_home, mapped_forge)[2:]
    asm, = (p for p in deps if p.name == 'asm-debug-all-5.2.jar')
    classpath = [args.port_jar, mapped_forge, mapped_ffd, *deps]
    exe = '.exe' if os.name == 'nt' else ''
    javac, java, javap = (args.jdk / f'bin/{name}{exe}' for name in ('javac', 'java', 'javap'))
    args_path = (args.mapping, args.ffd_jar)
    for path in (javac, java, javap, *classpath, srg_forge, remapper, *args_path):
        C.need(path.is_file(), f'Missing existing input: {path}')
    C.need(C.sha(args.ffd_jar.read_bytes()) == C.FFD_SHA, 'Expected official FFD 1.7.1 Curse 9983436')
    cp = lambda paths: os.pathsep.join(map(str, paths))

    with scratch() as root:
        classes, test_classes = root / 'classes', root / 'tests'
        classes.mkdir()
        test_classes.mkdir()
        env = {key: val for key, val in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
        log = root / 'log4j2.xml'
        log.write_text('<Configuration><Loggers><Root level="off"/></Loggers></Configuration>', encoding='ascii')
        opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}',
                '-Dlog4j.configurationFile=' + log.as_uri()]
        jopts = ['-J' + arg for arg in opts]

        def run(*cmd, capture=False):
            return subprocess.run(list(map(str, cmd)), cwd=root, env=env, check=True, timeout=120,
                                  stdout=subprocess.PIPE if capture else None, text=True).stdout

        javac_flags = [*jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-proc:none']
        run(javac, *javac_flags, '-d', classes, '-cp', cp(classpath), *sorted((HERE / 'probe').rglob('*.java')))
        print('Compiled R75 with Java 8 against cached Forge 2859 / FFD 1.7.1 and the release Port API.', flush=True)

        # Run the existing bytecode test against the R75 matcher by changing only its package in scratch.
        test_src = (BASE / 'offline/CheckNativePath.java').read_text(encoding='utf-8-sig')
        old_package = 'package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;'
        C.need(test_src.startswith(old_package), 'Existing native-path test package changed')
        test_java = root / 'CheckNativePath.java'
        test_java.write_text(f'package {PACKAGE};' + test_src[len(old_package):], encoding='utf-8')
        run(javac, *javac_flags, '-d', test_classes, '-cp', cp([classes, asm]), test_java)
        run(java, *opts, '-cp', cp([test_classes, classes, args.ffd_jar, args.port_jar, srg_forge, *deps]),
            PACKAGE + '.CheckNativePath', srg_forge)

        mapped, srg = root / 'mapped.jar', root / 'r75-natural-spawn-srg.jar'
        with ZipFile(mapped, 'x', ZIP_DEFLATED) as jar:
            for entry in sorted(classes.rglob('*.class')):
                jar.write(entry, entry.relative_to(classes).as_posix())
            jar.write(HERE / 'probe/mcmod.info', 'mcmod.info')
        run(java, *opts, '-cp', cp([remapper, *classpath]), 'net.md_5.specialsource.SpecialSource',
            '--in-jar', mapped, '--out-jar', srg, '--srg-in', args.mapping, '--live')
        body = '\n'.join(run(javap, *jopts, '-classpath', srg, '-c', '-p', PROBE + suffix, capture=True)
                         for suffix in ('', '$Window', '$Candidate'))
        baseline = runpy.run_path(str(BASE / 'offline/check_java.py'))
        baseline['verify_srg'](body)
        for token in ('Chunk.func_177435_g:', 'Chunk.func_177434_r:', 'Candidate.finish:',
                      'Entity.field_70175_ag:', 'Entity.func_70089_S:'):
            C.need(token in body, f'Remapped R75 observer is missing {token}')
        raw = srg.read_bytes()
        probe_sha = validate_probe_jar(raw)
        if args.jar_out:
            with args.jar_out.open('xb') as stream:
                stream.write(raw)
        print(f'Inspected isolated SRG sidecar; SHA-256 {probe_sha}', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('jdk', 'gradle-home', 'mapping', 'port-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=lambda p: Path(p).resolve(strict=True), required=True)
    parser.add_argument('--jar-out', type=lambda p: Path(p).resolve(), help='Optional new diagnostic JAR; never overwrite')
    args = parser.parse_args()
    try:
        build_probe(args)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        print(f'R75 Java offline check rejected: {error}', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
