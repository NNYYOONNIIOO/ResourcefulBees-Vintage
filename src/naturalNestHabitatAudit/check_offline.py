#!/usr/bin/env python3
"""Compile and compare the fixed Forge nest generator offline; never start Minecraft or Gradle."""
import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parent.parent / 'work/forge-validation'
DONOR = Path('D:/GitHub/ResourcefulBees-26.3/src/main')
DONOR_GEN = DONOR / 'java/com/teamresourceful/resourcefulbees/common/world/gen'
DONOR_MODIFIERS = DONOR / 'resources/data/resourcefulbees/neoforge/biome_modifier'
MODERN_SOURCES = VALIDATION / ('colony-controller-ui/source-rebuild-26.3/build/moddev/artifacts/'
                               'minecraft-patched-26.3.0.46-beta-sources.jar')
PORT = Path('src/main/java/com/teamresourceful/resourcefulbees/worldgen')
FILES = ('NaturalBeeNests.java', 'LegacyBeeBiomes.java', 'NestTerrain.java', 'DefaultBeeSpawns.java')
BASELINE = '62a8c7e75326a93ed62a5002ee98a725b43c4f94'
FFD_COORD = 'curse/maven/farmers-future-delight-1637097'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FFD_MAPPED_SHA = 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'
FORGE_MAPPED_SHA = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
MODERN_SOURCES_SHA = 'cc0d8c6d0fe091ae62b9be96ac0a4b9bb826f65c4b879590c6c1859af42ef004'
DONOR_FEATURE_SHA = '97d32dfbec0d3baed7bdf2ba3e82ec0ee34c9da50999c3ac6a5388402425de84'
LIBS = '''
    com.google.code.findbugs/jsr305/3.0.2 com.google.guava/guava/21.0 com.google.code.gson/gson/2.8.0
    com.mojang/authlib/1.5.25 io.netty/netty-all/4.1.9.Final it.unimi.dsi/fastutil/7.1.0
    commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5 commons-codec/commons-codec/1.10
    org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209 org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209
'''.split()
LEGACY = 'resourcefulbees:nest/netherrack/1 resourcefulbees:nether_quartz_bee 24'
SEED_ONLY = 'resourcefulbees:nest/warped/1 resourcefulbees:nether_quartz_bee 24'
NEW = 'resourcefulbees:nest/crimson/1 resourcefulbees:warped_fungus_bee 32'

# Share only the existing cache resolution and identity-checked, self-cleaning validation tmp.
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO / 'src/openWorldBeeSmoke'))
from offline.check_java import FORGE_MAPPED, owned_scratch, runner


def require(condition, message):
    if not condition:
        raise ValueError(message)


def pin(path, expected):
    with path.open('rb') as stream:
        digest = file_digest(stream, 'sha256').hexdigest()
    require(digest == expected, f'Wrong pinned input {path}: {digest}')


def reference():
    feature = DONOR_GEN / 'BeeNestFeature.java'
    types = DONOR_GEN / 'WorldGenData.java'
    warped = DONOR_MODIFIERS / 'warped_mushroom.json'
    pin(feature, DONOR_FEATURE_SHA)
    pin(types, 'bb7f096b17e748fd8637d9b03c635e7f0c0963b297e600ae24b46a4c575f109b')
    pin(warped, '99342a831f15a63184422db84e00f9464244926733dd5fcf5b284d3e858646ce')
    spawn = json.loads(warped.read_bytes())
    require(spawn['whitelist'] == 'minecraft:warped_forest' and spawn['spawn']['type'] == 'resourcefulbees:warped_fungus_bee',
            'Re-review donor Warped Fungus spawn membership')
    pin(MODERN_SOURCES, MODERN_SOURCES_SHA)
    code = feature.read_text(encoding='utf-8')
    require('level.getBiome(origin)' in code and 'WorldGenData.getNestType(biome, random)' in code
            and 'getValue(EnvironmentAttributes.NATURAL_MOB_SPAWNS, pos)' in code,
            'Re-review donor origin vs occupant reads')
    with ZipFile(MODERN_SOURCES) as z:
        def contents(entry):
            return z.read('net/minecraft/' + entry).decode('utf-8')
        region = contents('server/level/WorldGenRegion.java')
        level = contents('world/level/LevelReader.java')
        attributes = contents('world/attribute/EnvironmentAttributeSystem.java')
        require('new BiomeManager(this,' in region and '.addStaticLayers(this)' in region
                and 'ChunkStatus.BIOMES, false' in level and 'chunk.getNoiseBiome(quartX, quartY, quartZ)' in level
                and 'biomeManager.getBiome(Mth.floor(pos.x)' in attributes
                and '.fullResolutionBiomes()' in contents('world/attribute/EnvironmentAttributes.java').split('NATURAL_MOB_SPAWNS')[1],
                'Re-review the modern loaded-biome source and full-resolution environment lookup')


def run(args):
    reference()
    cache = args.gradle_home / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE_MAPPED}/forge-{FORGE_MAPPED}.jar'
    ffd = cache / f'deobf_dependencies/{FFD_COORD}/{FFD_MAPPED}/farmers-future-delight-1637097-{FFD_MAPPED}.jar'
    original_ffd = VALIDATION / f'inputs/maven/{FFD_COORD}/9983436/farmers-future-delight-1637097-9983436.jar'
    for path, digest in ((forge, FORGE_MAPPED_SHA), (original_ffd, FFD_SHA), (ffd, FFD_MAPPED_SHA)):
        pin(path, digest)
    dependencies = runner.HEADLESS['server_classpath'](args.gradle_home, forge)[3:]
    libraries = []
    for coordinate in LIBS:
        _, library, version = coordinate.split('/')
        libraries.append(runner.STOCK['cached_jar'](args.gradle_home, coordinate, f'{library}-{version}.jar'))
    classes = args.build / 'classes/java/main'
    resources = args.build / 'resources/main'
    classpath = [forge, ffd, classes, resources, *libraries, *dependencies]
    port_classes = classes / 'com/teamresourceful/resourcefulbees'
    sentinel = (port_classes / 'registry/BeeContent.class', port_classes / 'hive/TileResourcefulNest.class',
                resources / 'mcmod.info')
    javac, java = (args.jdk / f'bin/{name}.exe' for name in ('javac', 'java'))
    for path in (java, javac, *classpath):
        path.resolve(strict=True)

    with owned_scratch() as scratch:
        env = {k: v for k, v in os.environ.items()
               if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}
               and not k.upper().startswith('GIT_')}
        env.update(TMP=str(scratch), TEMP=str(scratch), TMPDIR=str(scratch), GIT_OPTIONAL_LOCKS='0')
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={scratch}', f'-Duser.home={scratch}',
              '-Dfile.encoding=UTF-8', '-Djava.awt.headless=true']

        def compare(label, source, restored):
            require(all(path.is_file() for path in sentinel),
                    'Mapped port class/resource input is missing or being refreshed; use an existing completed build')
            print(f'Checking {label}', flush=True)
            out = scratch / label
            out.mkdir()
            subprocess.run([str(javac), *('-J' + opt for opt in vm), '-proc:none', '-encoding', 'UTF-8', '-d', str(out),
                            '-cp', os.pathsep.join(map(str, classpath)), str(HERE / 'CheckNestHabitat.java'),
                            *(str(source / PORT / file) for file in FILES)], cwd=scratch, env=env, timeout=90, check=True)
            result = subprocess.run([str(java), *vm, '-cp', os.pathsep.join(map(str, [out, *classpath])),
                                     'com.teamresourceful.resourcefulbees.worldgen.CheckNestHabitat', str(scratch)],
                                    cwd=scratch, env=env, timeout=60, capture_output=True, text=True, encoding='utf-8', errors='replace')
            actual = tuple(line for line in result.stdout.splitlines() if line.startswith('NEST '))
            expected = tuple(f'NEST {case} {value}' for case, value in
                             (('legacy', LEGACY), ('uncached', SEED_ONLY), ('restored', restored), ('unloaded', SEED_ONLY)))
            require(result.returncode == 0 and actual == expected,
                    f'{label}: expected {expected!r} with Java exit 0, got {actual!r}, exit {result.returncode}\n{result.stdout[-4000:]}\n{result.stderr[-4000:]}')
            print('\n'.join(actual), flush=True)

        if args.mode == 'applied':
            compare('applied', REPO, NEW)
        else:
            preview = scratch / 'sources'
            (preview / PORT).mkdir(parents=True)
            for file in FILES:
                path = (PORT / file).as_posix()
                source = subprocess.check_output(['git', 'show', f'{BASELINE}:{path}'], cwd=REPO, env=env, timeout=15)
                (preview / path).write_bytes(source)
            compare('baseline', preview, SEED_ONLY)
            print('RED CONFIRMED: FFD restored both biome layers, but the old generator used neither', flush=True)
            subprocess.run(['git', 'apply', '--no-index', '--whitespace=error', str(HERE / 'candidate.patch')],
                           cwd=preview, env=env, timeout=20, check=True)
            compare('candidate', preview, NEW)
    print('PASS: native FFD palette evidence, actual mapped Forge nest generation; no live world or slot', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--mode', choices=('preview', 'applied'), default='preview',
                        help='preview witnesses the known baseline defect then checks a scratch patch; applied checks checkout code')
    parser.add_argument('--jdk', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--build', type=Path, default=VALIDATION / 'port-build/build')
    run(parser.parse_args())
