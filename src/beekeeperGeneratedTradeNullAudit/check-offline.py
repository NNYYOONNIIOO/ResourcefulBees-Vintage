"""Replay the fixed 26.3 codec and archived R63 command red/current one-class green; no game or Gradle."""
import argparse
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
TOOLS = runpy.run_path(str(REPO / 'src/breederOutputCycleParity/check_offline.py'))
ROOT = TOOLS['VALIDATION']
Tools, cp, library, pin, invert_tsrg, windows_artifact = (
    TOOLS[k] for k in ('Tools', 'cp', 'library', 'pin', 'invert_tsrg', 'windows_artifact'))
R63 = '537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed'
RB26 = 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'
PACKAGE = 'com/teamresourceful/resourcefulbees/commands'
TEST = 'com.teamresourceful.resourcefulbees.commands.GenerateCommandTest'
FAIL_NAME = 'beekeeperExportDefaultsNullableAuthorFieldsWithoutSuppressingOtherTrades'
FIXTURES = REPO / 'src/test/resources'
REFERENCE = [
    'bucket_cost count=2 secondary=minecraft:bucket uses=6 xp=4 discount=0.125',
    'missing_fields count=1 secondary=minecraft:air uses=8 xp=3 discount=0.05',
    'no_trade tradable=false',
    'nullable_numbers count=1 secondary=minecraft:air uses=8 xp=3 discount=0.05',
    'nullable_secondary count=3 secondary=minecraft:air uses=8 xp=3 discount=0.05',
]


def reference(args, tools):
    version = args.minecraft_install / 'versions/26.3'
    client = pin(version / '26.3.jar', '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d')
    desc = pin(version / '26.3.json', 'fc2263b7b01e273f1beaeb0ab5a740bb7f4e2f2e76a0f7719060979208a845e0')
    rb = pin(ROOT / 'colony-controller-ui/source-rebuild-26.3/build/libs/resourcefulbees-2.0.1-alpha.1.jar', RB26)
    lib = pin(library(args.gradle_home, 'com.teamresourceful.resourcefullib/resourcefullib-neoforge-26.3/6.0.1'),
              'e9c0e27ecfe952fa7d8b8e41c3aa0ade429bbd3369d272489e6f2a38839e613d')
    bytecodecs = pin(library(args.gradle_home, 'com.teamresourceful/bytecodecs/1.1.3'),
                    'e891bf58ec19957f1bb64842819018c1c324e265fe7486f3880303cadabd919a')
    yabn = pin(library(args.gradle_home, 'com.teamresourceful/yabn/1.0.3'),
               'bdc5a03a9b577c48bc6d7c06118b2418afd2c537081511c24b3259c561c8355a')
    deps = [rb, client, lib, bytecodecs, yabn, *(pin(args.minecraft_install / 'libraries' / a['path'], a['sha1'])
                               for entry in json.loads(desc.read_bytes())['libraries'] if (a := windows_artifact(entry)))]
    if 'version "25' not in tools.java(args.jdk25, '-version'):
        raise ValueError('Use the cached JDK 25')
    result = tools.java(args.jdk25, '-cp', cp(deps), HERE / 'ReferenceCases.java', FIXTURES / 'beekeeper/generated-null')
    prefix = 'RB26_TRADE_NULL '
    rows = [line[line.index(prefix) + len(prefix):] for line in result.splitlines() if prefix in line]
    if rows != REFERENCE:
        raise ValueError(f'Unexpected reference frames:\n{result}')
    print('\n'.join(prefix + row for row in rows), flush=True)


def forge(args, tools):
    gh = args.gradle_home
    engine = gh / 'caches/forge_gradle'
    mapped = TOOLS['MAPPED']
    port = pin(ROOT / 'inputs/resourcefulbees-1.12.2-r63-537094b9.jar', R63)
    core = pin(engine / f'minecraft_user_repo/net/minecraftforge/forge/{mapped}/forge-{mapped}.jar',
               '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    pin(ROOT / TOOLS['FFD'], TOOLS['FFD_SHA'])
    ffd_version = '9983436_mapped_snapshot_20171003-1.12'
    ffd = pin(engine / f'deobf_dependencies/curse/maven/farmers-future-delight-1637097/{ffd_version}'
              / f'farmers-future-delight-1637097-{ffd_version}.jar',
              'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    special = pin(library(gh, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'),
                  '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd')
    mapping = pin(ROOT / 'port-build/build/createMcpToSrg/output.tsrg',
                  'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    deps = [core, ffd, engine / 'minecraft_repo/versions/1.12.2/client-extra.jar',
            *(library(gh, coord) for coord in [*TOOLS['FORGE_LIBS'], 'junit/junit/4.13.2', 'org.hamcrest/hamcrest-core/1.3'])]
    if 'version "1.8.0_202"' not in tools.java(args.jdk8, '-version'):
        raise ValueError('Use cached Java 8u202')
    inverse, mapped_port = tools.wd / 'inverse.tsrg', tools.wd / 'r63-mcp.jar'
    inverse.write_text(invert_tsrg(mapping), encoding='ascii')
    tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
               '--live', '-i', port, '-o', mapped_port, '-m', inverse)
    tests, patch = tools.wd / 'tests', tools.wd / 'patch'
    tests.mkdir()
    patch.mkdir()
    compile_cp = cp([mapped_port, *deps])
    tools.javac(args.jdk8, '-cp', compile_cp, '-d', tests, REPO / f'src/test/java/{PACKAGE}/GenerateCommandTest.java')
    base = [tests, FIXTURES, mapped_port, *deps]
    # Baseline is a genuine JUnit failure from historical production, not a suppressed Java exception.
    red = subprocess.run([str(args.jdk8 / 'bin/java.exe'), *tools.vm, '-Djava.awt.headless=true',
                          '-cp', cp(base), 'org.junit.runner.JUnitCore', TEST], cwd=tools.wd, env=tools.env,
                         stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         creationflags=subprocess.CREATE_NO_WINDOW, timeout=70, check=False)
    result = red.stdout.decode('utf-8', 'replace')
    if args.raw:
        print('--- R63 RED ---\n' + result, flush=True)
    if red.returncode != 1 or f'{FAIL_NAME}({TEST})' not in result or 'Tests run: 18,  Failures: 1' not in result \
            or 'Invalid trade number provider for secondaryItemCost: null' not in result \
            or 'trade beekeeper expected:<1> but was:<0>' not in result:
        raise ValueError(f'Wrong archived failure:\n{result}')
    print('ARCHIVED_R63_RED 18 tests / 1 expected failure: secondaryItemCost=null aborts generation', flush=True)
    tools.javac(args.jdk8, '-cp', compile_cp, '-d', patch, REPO / f'src/main/java/{PACKAGE}/GenerateTradeJson.java')
    result = tools.java(args.jdk8, '-cp', cp([patch, *base]), 'org.junit.runner.JUnitCore', TEST)
    if args.raw:
        print('--- CANDIDATE ---\n' + result, flush=True)
    if [line for line in result.splitlines() if line.startswith('OK (')] != ['OK (18 tests)']:
        raise ValueError(f'Unexpected candidate summary:\n{result}')
    print('CANDIDATE_OK 18 tests (only GenerateTradeJson overlaid on R63)', flush=True)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--raw', action='store_true')
    p.add_argument('--only', choices=('reference', 'forge'))
    p.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    p.add_argument('--minecraft-install', type=Path, default=Path('D:/curseforge/minecraft/Install'))
    p.add_argument('--jdk8', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    p.add_argument('--jdk25', type=Path, default=Path('D:/java25'))
    args = p.parse_args()
    base = ROOT.resolve(strict=True) / 'tmp'
    if base.resolve(strict=True) != base or not base.is_dir() or any((d / '.git').exists() for d in (base, *base.parents)):
        p.error('Use existing external validation tmp directory')
    work = Path(mkdtemp(dir=base, prefix='generated-trade-null-'))
    try:
        tools = Tools(work)
        if args.only != 'forge':
            reference(args, tools)
        if args.only != 'reference':
            forge(args, tools)
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as reason:
        p.exit(1, f'FAIL: {reason}\n')
    finally:
        if work.resolve(strict=True) != work or work.parent != base or not work.name.startswith('generated-trade-null-'):
            raise ValueError(f'Refusing to clean relocated temporary directory {work}')
        shutil.rmtree(work)


if __name__ == '__main__':
    main()
