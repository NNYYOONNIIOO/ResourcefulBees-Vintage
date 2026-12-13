#!/usr/bin/env python3
"""Compare waxed-log nest support using cached mapped production classes, without starting Forge."""
import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parent.parent / 'work/forge-validation'
DONOR = Path('D:/GitHub/ResourcefulBees-26.3/src')
SOURCE = Path('src/main/java/com/teamresourceful/resourcefulbees/worldgen')
JAVA = ('NaturalBeeNests.java', 'NestTerrain.java', 'LegacyBeeBiomes.java', 'DefaultBeeSpawns.java')
BASELINE = '489c17efe0942b628da268f28d5dcb292ca852d6'
FFD_COORD = 'curse/maven/farmers-future-delight-1637097'
FEATURE = 'com/teamresourceful/resourcefulbees/common/world/gen/BeeNestFeature.java'
LIBS = '''
    com.google.code.findbugs/jsr305/3.0.2 com.google.guava/guava/21.0 com.google.code.gson/gson/2.8.0
    com.mojang/authlib/1.5.25 io.netty/netty-all/4.1.9.Final it.unimi.dsi/fastutil/7.1.0
    commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5 commons-codec/commons-codec/1.10
    org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209 org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209
'''.split()
LOGS = ('waxed_log', 'stripped_waxed_log')
PLACED = 'resourcefulbees:nest/birch/1 east resourcefulbees:coal_bee exits=4'
JAVA_CLASS = 'com.teamresourceful.resourcefulbees.worldgen.CheckWaxedNestSupport'

# Existing cache discovery and self-cleaning validation tmp only; none of the linked runner's game actions.
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO / 'src/openWorldBeeSmoke'))
from offline.check_java import FFD_MAPPED, FORGE_MAPPED, owned_scratch, runner


def pin(path, expected):
    with path.open('rb') as f:
        digest = file_digest(f, 'sha256').hexdigest()
    if digest != expected:
        raise ValueError(f'Unreviewed pinned file {path}: {digest}')
    return path


def check_reference():
    tags = DONOR / 'generated/resources/data'
    archive = REPO / 'upstream/26.3/generated/data'
    leaves = (
        ('minecraft/tags/block/logs.json', '513e4d8d93c9afce1368b55f977b432453e9a91f05c2d802316cb03d74a75815'),
        ('resourcefulbees/tags/block/nest_placeable_on.json', 'b0bb47ff42df8c9c11fdbdb48df63125f0b39d5e9a203ef4ede593ebdbe8fa08'),
    )
    for path, digest in leaves:
        pin(tags / path, digest)
        pin(archive / path, digest)
    pin(DONOR / 'main/java' / FEATURE, '97d32dfbec0d3baed7bdf2ba3e82ec0ee34c9da50999c3ac6a5388402425de84')
    logs, support = [json.loads((tags / name).read_bytes())['values'] for name, _ in leaves]
    if logs != [f'resourcefulbees:{name}' for name in LOGS] or '#minecraft:logs' not in support:
        raise ValueError('Upstream tag implication changed')
    print('REFERENCE: nest_placeable_on -> minecraft:logs -> exactly two RB waxed-log IDs', flush=True)


def matrix(patched):
    rows = [(f'{name}_{axis}', PLACED if patched else 'none exits=0') for name in LOGS for axis in 'xyz']
    rows += [(name, PLACED) for name in ('oak', 'ffd_rooted_dirt')]
    rows += [(name, 'none exits=0') for name in ('waxed_planks', 'trimmed_waxed_planks', 'waxed_stairs', 'foreign_waxed_log')]
    rows += [('blocked_wax', 'none exits=4' if patched else 'none exits=0'), ('blocked_oak', 'none exits=4')]
    return tuple(f'WAX_NEST {label} {state}' for label, state in rows)


def validate(args):
    check_reference()
    cache = args.gradle_home / 'caches/forge_gradle'
    forge = pin(cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE_MAPPED}/forge-{FORGE_MAPPED}.jar',
                '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    pin(VALIDATION / f'inputs/maven/{FFD_COORD}/9983436/farmers-future-delight-1637097-9983436.jar',
        '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')
    ffd = pin(cache / f'deobf_dependencies/{FFD_COORD}/{FFD_MAPPED}/farmers-future-delight-1637097-{FFD_MAPPED}.jar',
              'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    dependencies = runner.HEADLESS['server_classpath'](args.gradle_home, forge)[3:]
    libraries = []
    for coordinate in LIBS:
        _, name, version = coordinate.split('/')
        libraries.append(runner.STOCK['cached_jar'](args.gradle_home, coordinate, f'{name}-{version}.jar'))
    classes, resources = args.build / 'classes/java/main', args.build / 'resources/main'
    cp = [forge, ffd, classes, resources, *libraries, *dependencies]
    java, javac = (args.jdk / f'bin/{name}.exe' for name in ('java', 'javac'))
    for path in (java, javac, *cp, classes / 'com/teamresourceful/resourcefulbees/registry/WaxContent.class', resources / 'mcmod.info'):
        path.resolve(strict=True)

    with owned_scratch() as scratch:
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'} and not key.upper().startswith('GIT_')}
        env.update(TEMP=str(scratch), TMP=str(scratch), TMPDIR=str(scratch), GIT_OPTIONAL_LOCKS='0')
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={scratch}', f'-Duser.home={scratch}', '-Dfile.encoding=UTF-8',
              '-Djava.awt.headless=true']

        def execute(command, cwd=scratch, timeout=90, **kwargs):
            return subprocess.run([str(part) for part in command], cwd=cwd, env=env, timeout=timeout, **kwargs)

        def compare(label, source, patched):
            out = scratch / label
            out.mkdir()
            execute([javac, *('-J' + opt for opt in vm), '-proc:none', '-encoding', 'UTF-8', '-d', out,
                     '-cp', os.pathsep.join(map(str, cp)), HERE / 'CheckWaxedNestSupport.java',
                     *(source / SOURCE / name for name in JAVA)], check=True)
            result = execute([java, *vm, '-cp', os.pathsep.join(map(str, [out, *cp])), JAVA_CLASS, scratch],
                             timeout=60, capture_output=True, text=True, encoding='utf-8', errors='replace')
            rows = tuple(line for line in result.stdout.splitlines() if line.startswith('WAX_NEST '))
            if result.returncode != 0 or rows != matrix(patched):
                raise ValueError(f'{label}: expected exit 0 and rows {matrix(patched)!r}\n'
                                 f'Got exit {result.returncode}\n{result.stdout[-5500:]}\n{result.stderr[-4500:]}')
            print(label + ':\n' + '\n'.join(rows), flush=True)

        if args.mode == 'applied':
            compare('applied', REPO, True)
            print('PASS: working tree has the fixed support and unchanged controls', flush=True)
            return

        snapshot = scratch / 'source'
        (snapshot / SOURCE).mkdir(parents=True)
        for name in JAVA:
            path = SOURCE / name
            source = execute(['git', 'show', f'{BASELINE}:{path.as_posix()}'], cwd=REPO, timeout=15,
                             capture_output=True, check=True).stdout
            (snapshot / path).write_bytes(source)
        compare('baseline', snapshot, False)
        print('RED CONFIRMED: both tagged logs were rejected before all four exit checks', flush=True)
        if args.mode == 'preview':
            execute(['git', 'apply', '--no-index', '--whitespace=error', HERE / 'candidate.patch'],
                    cwd=snapshot, timeout=15, check=True)
            compare('candidate', snapshot, True)
            print('GREEN: only the two tagged IDs entered normal generation; blocked and untagged controls still reject', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--mode', choices=('baseline', 'preview', 'applied'), default='preview')
    parser.add_argument('--jdk', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--build', type=Path, default=VALIDATION / 'port-build/build')
    validate(parser.parse_args())
