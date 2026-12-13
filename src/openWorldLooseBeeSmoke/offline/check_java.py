"""Compile and inspect the observer with local Java 8 and cached Forge inputs. Never launches Minecraft."""

import argparse
from contextlib import contextmanager
import hashlib
import os
from pathlib import Path
import runpy
import shutil
import stat
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parents[1]
REPO = HERE.parents[1]
TMP = REPO.parent.parent / 'work/forge-validation/tmp'
FORGE = '1.12.2-14.23.5.2859'
MAPPED = FORGE + '_mapped_snapshot_20171003-1.12'
FFD_COORD = 'farmers-future-delight-1637097'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldloosebee'
RECORDER = PACKAGE + '.LooseBeeRecorder'


@contextmanager
def owned_scratch():
    parent = TMP.resolve(strict=True)
    if parent != TMP or not parent.is_dir():
        raise ValueError(f'Use the existing non-redirected {TMP}')
    root = Path(tempfile.mkdtemp(dir=parent, prefix='open-world-loose-bee-offline-'))
    original = root.lstat()
    try:
        yield root
    finally:
        current = root.lstat()
        if (root.parent != parent or root.resolve(strict=True) != root or not stat.S_ISDIR(current.st_mode)
                or getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or not os.path.samestat(current, original)):
            raise ValueError(f'Refusing to remove replaced offline scratch {root}')
        shutil.rmtree(root)


def require(ok, description):
    if not ok:
        raise ValueError(description)


def verify_srg(body):
    # Prove the key runtime references actually reobfuscated. Strings in NativeJoinPath are already SRG.
    for token in ('WorldServer.func_175733_a:', 'ChunkProviderServer.func_189548_a:',
                  'PlayerChunkMap.func_72694_a:', 'Chunk.func_76605_m:',
                  'NetworkManager.func_150731_c:', 'IntegratedServer.func_71344_c:'):
        require(token in body, f'Remapped recorder is missing {token}')
    for token in ('func_77192_a:', 'func_77191_a:', 'func_72838_d:', 'func_186026_b:',
                  'func_186025_d:', 'func_180494_b:', '.setCanceled:', '.setResult:', 'java/lang/System.exit:'):
        require(token not in body, f'Unexpected engine-changing call or chunk-loading getter: {token}')


def inspect(jdk, gradle, build, port, official_ffd):
    cache = gradle / 'caches/forge_gradle'
    forge_path = cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE}'
    srg_forge = forge_path / f'forge-{FORGE}-srg.jar'
    forge = forge_path.parent / MAPPED / f'forge-{MAPPED}.jar'
    ffd = cache / f'deobf_dependencies/curse/maven/{FFD_COORD}/{FFD_MAPPED}/{FFD_COORD}-{FFD_MAPPED}.jar'
    special_source = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    main = build / 'classes/java/main'
    mapping = build / 'createMcpToSrg/output.tsrg'
    headless = runpy.run_path(str(REPO / 'src/sculkSmoke/run-release.py'))
    dependencies = headless['server_classpath'](gradle, forge)[2:]
    asm, = (p for p in dependencies if p.name == 'asm-debug-all-5.2.jar')
    classpath = [main, forge, ffd, *dependencies]
    exe = '.exe' if os.name == 'nt' else ''
    javac, java, javap = (jdk / f'bin/{name}{exe}' for name in ('javac', 'java', 'javap'))
    for path in (port, official_ffd, srg_forge, javac, java, javap, special_source, mapping, *classpath):
        path.resolve(strict=True)
    require(hashlib.sha256(official_ffd.read_bytes()).hexdigest() == FFD_SHA, 'Expected official FFD 9983436')

    with owned_scratch() as root:
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
        log_config = root / 'offline-log4j2.xml'
        log_config.write_text('<Configuration><Appenders><Console name="out"><PatternLayout pattern="%m%n"/>'
                              '</Console></Appenders><Loggers><Root level="warn"><AppenderRef ref="out"/>'
                              '</Root></Loggers></Configuration>', encoding='utf-8')
        opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}',
                '-Dlog4j.configurationFile=' + log_config.as_uri()]
        jopts = ['-J' + arg for arg in opts]

        def checked(*cmd, output=False):
            return subprocess.run([str(arg) for arg in cmd], cwd=root, env=env, check=True, timeout=120,
                                  stdout=subprocess.PIPE if output else None, text=True).stdout

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', classes,
                '-cp', cp(classpath), *sorted((HERE / 'java').rglob('*.java')))
        print('PASS: Java 8 observer compiled against cached Forge 2859 / FFD 1.7.1', flush=True)
        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', tests,
                '-cp', cp([classes, asm]), HERE / 'offline/CheckNativePath.java')
        checked(java, *opts, '-cp', cp([tests, classes, official_ffd, port, srg_forge, *dependencies]),
                PACKAGE + '.CheckNativePath', srg_forge)

        # Same cached SpecialSource remap as the independent ForgeGradle RenameJar task.
        mapped, srg = root / 'mapped.jar', root / 'srg.jar'
        with ZipFile(mapped, 'x', ZIP_DEFLATED) as jar:
            for entry in sorted(classes.rglob('*.class')):
                jar.write(entry, entry.relative_to(classes).as_posix())
        checked(java, *opts, '-cp', cp([special_source, *classpath]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mapped, '--out-jar', srg, '--srg-in', mapping, '--live')
        with ZipFile(srg) as jar:
            require(all(n.startswith(PACKAGE.replace('.', '/') + '/') or n.endswith('/') or n == 'META-INF/MANIFEST.MF'
                        for n in jar.namelist()), 'Non-observer content in diagnostic JAR')
        verify_srg('\n'.join(checked(javap, *jopts, '-classpath', srg, '-c', '-p', RECORDER + suffix, output=True)
                             for suffix in ('', '$Window', '$Candidate')))
        runpy.run_path(str(HERE / 'windowNavigation/window_plan.py'))['probe_shape'](srg, 'forge')
        print('PASS: remapped observer uses the loaded-only/local ABI, archive markers and no spawn/mutation calls', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('jdk', 'gradle-home', 'build', 'port-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    inspect(*(path.resolve(strict=True) for path in (args.jdk, args.gradle_home, args.build, args.port_jar, args.ffd_jar)))


if __name__ == '__main__':
    main()
