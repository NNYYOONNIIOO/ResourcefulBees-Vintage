"""Offline Java 8 compile, synthetic producer contract, SRG remap/bytecode checks. No world or slot."""

import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parents[1]
RUN = runpy.run_path(str(HERE / 'run.py'))
REF, need = (RUN[key] for key in ('REF', 'need'))
HEADLESS, STOCK, PACKAGE = (RUN[key] for key in ('HEADLESS', 'STOCK', 'PACKAGE'))
SCRATCH = runpy.run_path(str(HERE.parent / 'offline/check_java.py'))['owned_scratch']
FORGE = HEADLESS['FORGE']
MAPPED = FORGE + '_mapped_snapshot_20171003-1.12'
FFD_COORD = 'farmers-future-delight-1637097'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'


def method(java_dump, signature):
    start = java_dump.index(signature)
    end = java_dump.find('\n\n', start)
    need(end > start, f'Cannot locate complete bytecode for {signature}')
    return java_dump[start:end]


def check_engine(dump):
    provide = method(dump, 'Chunk func_186025_d(int, int);')
    need(provide.index('IChunkGenerator.func_185932_a:') < provide.index('Chunk.func_76631_c:')
         < provide.index('Chunk.func_186030_a:'), 'Provider no longer owns generate, load event, neighbor population in that order')
    neighbors = method(dump, 'void func_186030_a(net.minecraft.world.chunk.IChunkProvider,')
    need(neighbors.count('IChunkProvider.func_186026_b:') == 8 and neighbors.count('func_186034_a:') == 4,
         'Changed stock population neighbor gate')
    native_chunk = method(dump, 'Chunk func_185932_a(int, int);')
    need('Chunk.func_76605_m:' in native_chunk and 'Biome.func_185362_a:' in native_chunk
         and 'WorldEntitySpawner.' not in native_chunk and '.generateWorld:' not in native_chunk,
         'Changed stock native column biome or terrain generation phase')
    need('WorldEntitySpawner.func_77191_a:' in method(dump, 'void func_185931_b(int, int);')
         and 'GameRegistry.generateWorld:' in method(dump, 'void func_186034_a(net.minecraft.world.gen.IChunkGenerator);'),
         'World-gen spawning or mod population dispatch is no longer behind the native gate')


def check_probe(dump):
    for symbol in ('ChunkProviderServer.func_186025_d:', 'ChunkProviderServer.func_186026_b:',
                   'Chunk.func_177419_t:', 'Chunk.func_76625_h:', 'Chunk.func_76605_m:', 'Chunk.func_177435_g:',
                   'IBlockState.func_185890_d:', 'IBlockState.func_185896_q:', 'AxisAlignedBB.equals:', 'FMLCommonHandler.exitJava:'):
        need(symbol in dump, f'Missing reviewed SRG terrain call: {symbol}')
    for symbol in ('func_185932_a:', 'func_186030_a:', 'func_186034_a:', 'func_185931_b:', 'GameRegistry.generateWorld:',
                   'WorldEntitySpawner.', 'func_77192_a:', 'func_77191_a:', 'func_72838_d:', 'func_72835_b:',
                   'World.func_180495_p:', 'WorldServer.func_180495_p:', 'func_175625_s:', 'func_177424_a:', 'func_175656_a:', 'func_180501_a:',
                   'func_73044_a:', 'java/lang/System.setSecurityManager:',
                   'func_186035_j:', '.getTileEntity:', '.setCanceled:', '.setResult:', 'java/lang/System.exit:'):
        need(symbol not in dump, f'Unexpected terrain scout call: {symbol}')


def check_fixtures(lines):
    fixtures = {}
    for line in lines.splitlines():
        name, raw = line.split(b'\t', 1)
        need(name not in fixtures, f'Duplicate synthetic scenario {name!r}')
        fixtures[name] = raw
    need(set(fixtures) == {b'first', b'boundary', b'exhausted'}, 'Missing synthetic terrain cases')
    for name, raw in fixtures.items():
        result = REF['select_anchor'](raw, 'forge')
        if name == b'exhausted':
            need(result['status'] == 'UNAVAILABLE' and result['candidate_count'] == 81, 'Incomplete exhaustion')
        else:
            idx = 1 if name == b'first' else 4
            x, z = REF['terrain_grid'](idx)['center_xz']
            need(result['status'] == 'ANCHOR_READY' and result['candidate_count'] == idx
                 and result['survey'] == {'cells': 52, 'focal_cells': 39} and result['anchor'] == [x, 64, z],
                 f'Unexpected synthetic anchor result: {result}')


def inspect(jdk, gradle, build, port, official_ffd):
    cache = gradle / 'caches/forge_gradle'
    forge_path = cache / 'minecraft_user_repo/net/minecraftforge/forge'
    srg_forge = forge_path / FORGE / f'forge-{FORGE}-srg.jar'
    forge = forge_path / MAPPED / f'forge-{MAPPED}.jar'
    ffd = cache / f'deobf_dependencies/curse/maven/{FFD_COORD}/{FFD_MAPPED}/{FFD_COORD}-{FFD_MAPPED}.jar'
    remapper = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    mapping = build / 'createMcpToSrg/output.tsrg'
    gson = STOCK['cached_jar'](gradle, 'com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar')
    engine = HEADLESS['server_classpath'](gradle, forge)
    classpath = [forge, ffd, *engine[2:]]
    fixture_libraries = [gson, *(path for path in engine if path.name.startswith(('launchwrapper-', 'log4j-')))]
    exe = '.exe' if os.name == 'nt' else ''
    java, javac, javap = (jdk / f'bin/{name}{exe}' for name in ('java', 'javac', 'javap'))
    for path in (port, official_ffd, java, javac, javap, remapper, mapping, srg_forge, *classpath):
        path.resolve(strict=True)
    STOCK['pinned_ffd'](official_ffd)

    with SCRATCH() as root:
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
        opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']
        jopts = ['-J' + opt for opt in opts]

        def checked(*cmd, output=False):
            return subprocess.run([str(arg) for arg in cmd], cwd=root, env=env, check=True, timeout=120,
                                  stdout=subprocess.PIPE if output else None).stdout

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        version = subprocess.run([str(javac), *jopts, '-version'], cwd=root, env=env, check=True, timeout=20,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout.decode(errors='replace')
        need('javac 1.8.' in version, f'Expected JDK 8, got {version!r}')
        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', classes,
                '-cp', cp(classpath), *sorted((HERE / 'java').rglob('*.java')))
        mapped_jar, srg_jar = root / 'mapped.jar', root / 'scout srg.jar'
        with ZipFile(mapped_jar, 'x', ZIP_DEFLATED) as jar:
            jar.writestr('META-INF/MANIFEST.MF', b'Manifest-Version: 1.0\r\n\r\n')
            for entry in sorted(classes.rglob('*.class')):
                jar.write(entry, entry.relative_to(classes).as_posix())
        checked(java, *opts, '-cp', cp([remapper, *classpath]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mapped_jar, '--out-jar', srg_jar, '--srg-in', mapping, '--live')
        checked(javac, *jopts, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-d', tests,
                '-cp', cp([classes, *fixture_libraries]), HERE / 'offline/BlindTerrainCases.java')
        check_fixtures(checked(java, *opts, '-cp', cp([tests, classes, *fixture_libraries]),
                               PACKAGE + '.BlindTerrainCases', srg_jar, output=True))
        print('PASS: Java 8 compilation, real LaunchWrapper CodeSource, and three synthetic prefixes through verify.py', flush=True)
        sha = RUN['sha']
        preflight = json.loads(checked(sys.executable, '-B', HERE / 'run.py', 'check', '--gradle-home', gradle,
                                      '--port-jar', port, '--port-sha256', sha(port), '--probe-jar', srg_jar,
                                      '--probe-sha256', sha(srg_jar), '--ffd-jar', official_ffd, output=True))
        need(preflight['status'] == 'INPUTS_CHECKED_NOT_OBSERVED', 'Runner did not recognize the remapped scout inputs')
        dump = checked(javap, *jopts, '-classpath', srg_jar, '-c', '-p',
                       *(PACKAGE + '.' + name for name in ('ForgeTerrainScout', 'NativeSurface', 'NativeSurface$ColumnAccess')),
                       output=True).decode()
        check_probe(dump)
        dump = checked(javap, *jopts, '-classpath', srg_forge, '-c', '-p', 'net.minecraft.world.gen.ChunkProviderServer',
                       'net.minecraft.world.chunk.Chunk', 'net.minecraft.world.gen.ChunkGeneratorOverworld', output=True).decode()
        check_engine(dump.replace('\r\n', '\n'))
        print('PASS: isolated SRG ABI, native neighbor/population path, collision reads and supported FML exit', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('jdk', 'gradle-home', 'build', 'port-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    REF['check_protocol']()
    inspect(*(path.resolve(strict=True) for path in (args.jdk, args.gradle_home, args.build, args.port_jar, args.ffd_jar)))
