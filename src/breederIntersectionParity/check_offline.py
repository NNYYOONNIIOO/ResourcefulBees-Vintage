"""Fixed 26.3 codec, archived R63 red, and isolated Forge source-overlay green; no Gradle/game."""
import argparse
from contextlib import contextmanager
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
PREVIOUS = HERE.parent / 'breederDifferenceParity'
PRIOR = runpy.run_path(str(PREVIOUS / 'check_offline.py'))
Tools, cp, pin, library, lines, argfile, invert_tsrg, raw = (
    PRIOR[key] for key in ('Tools', 'cp', 'pin', 'library', 'lines', 'argfile', 'invert_tsrg', 'raw'))
ROOT, TOOLS, PACKAGE = (PRIOR[key] for key in ('ROOT', 'TOOLS', 'PACKAGE'))
FIXTURE = REPO / 'src/test/resources/breeder/intersection-packs/apiary-feed'
PREFIX = 'breeder-intersection-'
TEST = 'com.teamresourceful.resourcefulbees.data.BreederIntersectionTest'
REFERENCE_LINE = ('REFERENCE_26_3 intersection=all-three orchid=match each-two-of-three=reject count=2 singleton=valid '
                  'disjoint=no-match empty=invalid preview=orchid')


@contextmanager
def workspace():
    base = ROOT.resolve(strict=True) / 'tmp'
    if base.resolve(strict=True) != base or not base.is_dir() or any((p / '.git').exists() for p in (base, *base.parents)):
        raise ValueError('Use the existing external validation tmp directory')
    directory = Path(mkdtemp(prefix=PREFIX, dir=base))
    identity = directory.stat()
    try:
        yield Tools(directory)
    finally:
        if (directory.parent != base or directory.resolve(strict=True) != directory or not directory.name.startswith(PREFIX)
                or not os.path.samestat(identity, directory.stat())):
            raise ValueError(f'Refusing to remove replaced scratch: {directory}')
        shutil.rmtree(directory)


def reference(args, tools):
    for name, expected in {
        'ParentInput': '60c9563bb20eb90070fb9cf1ebcb4653b447cb391f9c7df76120988968294348',
        'BreederRecipe': 'be3d6595512775e368ee6de215ce90c598402380f092efd2ad8a1b8ba98e8b64',
    }.items():
        pin(args.reference / f'src/main/java/{PACKAGE}/common/recipes/breeder/{name}.java', expected)
    rebuilt = ROOT / 'colony-controller-ui/source-rebuild-26.3'
    rb = pin(rebuilt / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
             'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7')
    manifest = json.loads(pin(rebuilt / 'controller-client-ready.json',
                              '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c').read_bytes())
    archives = [pin(Path(name), manifest['classpath_audit']['jar_sha256'][name])
                for name in manifest['classpath'] if Path(name).suffix == '.jar']
    neo, = (path for path in archives if path.name == 'neoforge-26.3.0.46-beta-universal.jar')
    pin(neo, 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b')
    bootstrap = PREVIOUS / 'ReferenceCases.java'
    if sha256(bootstrap.read_bytes().replace(b'\r\n', b'\n')).hexdigest() != '89af199a9ce4073f5aa605f5c64113b65475784a9f181fd205a7a127bb7ff59a':
        raise ValueError('The signed loader bootstrap changed')
    if 'version "25' not in tools.java(args.jdk25, '-version'):
        raise ValueError('Use cached JDK 25')
    output = tools.wd / 'reference'
    output.mkdir()
    deps = [rb, *archives]
    tools.javac(args.jdk25, argfile(tools, 'reference-javac', '--release', '25', '-cp', cp(deps), '-d', output,
                                    bootstrap, HERE / 'IntersectionReferenceCases.java'))
    result = tools.java(args.jdk25, argfile(tools, 'reference-java', '-cp', cp([output, *deps]),
                                          'local.rb.audit.breeder.IntersectionReferenceCases', FIXTURE))
    raw(args, 'REFERENCE_26_3', result)
    lines(result, 'REFERENCE_26_3 ', [REFERENCE_LINE])


def forge(args, tools):
    gh = args.gradle_home
    engine = gh / 'caches/forge_gradle'
    r63 = pin(ROOT / 'inputs' / PRIOR['R63'], PRIOR['R63_SHA'])
    pin(ROOT / TOOLS['FFD'], TOOLS['FFD_SHA'])
    ffd_id = '9983436_mapped_snapshot_20171003-1.12'
    ffd = pin(engine / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / ffd_id
              / f'farmers-future-delight-1637097-{ffd_id}.jar', 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    mapped_id = PRIOR['MAPPED']
    mapped = pin(engine / f'minecraft_user_repo/net/minecraftforge/forge/{mapped_id}/forge-{mapped_id}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    mapping = pin(args.mapping, 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    special = pin(library(gh, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'),
                  '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd')
    deps = [mapped, ffd, engine / 'minecraft_repo/versions/1.12.2/client-extra.jar',
            *(library(gh, coord) for coord in (*TOOLS['FORGE_LIBS'], 'junit/junit/4.13.2', 'org.hamcrest/hamcrest-core/1.3'))]
    if 'version "1.8.0_202"' not in tools.java(args.jdk8, '-version'):
        raise ValueError('Use cached Java 8u202')
    inverse = tools.wd / 'srg-to-mcp.tsrg'
    inverse.write_text(invert_tsrg(mapping), encoding='ascii')
    remapped, tests, candidate = (tools.wd / name for name in ('r63-mcp.jar', 'test-classes', 'production-overlay'))
    tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
               '--live', '-i', r63, '-o', remapped, '-m', inverse)
    tests.mkdir()
    sources = REPO / f'src/test/java/{PACKAGE}'
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', tests,
                sources / 'breeder/BreederRecipesTest.java', sources / 'data/BreederDifferenceTest.java',
                sources / 'data/BreederIntersectionTest.java')
    base = [tests, REPO / 'src/test/resources', remapped, *deps]
    red = tools.java(args.jdk8, '-cp', cp(base), TEST + '$Checks', remapped)
    raw(args, 'BASELINE_R63', red)
    observed = [row for row in red.splitlines() if row.startswith('BASELINE_R63 ')]
    if (len(observed) != 2 or not observed[0].startswith('BASELINE_R63 Cannot decode breeder recipe rbintersection:approved_feed: '
                                                          'Unsupported breeder ingredient:')
            or 'neoforge:intersection' not in observed[0] or observed[1] != 'BASELINE_R63 active=unchanged recipes=20'):
        raise ValueError(f'R63 red witness differs: {observed!r}')
    print('\n'.join(observed))
    if args.only == 'baseline':
        return
    candidate.mkdir()
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', candidate,
                REPO / f'src/main/java/{PACKAGE}/breeder/BreederRecipeData.java')
    green = tools.java(args.jdk8, '-cp', cp([candidate, *base]), 'org.junit.runner.JUnitCore', TEST,
                       f'{PACKAGE.replace("/", ".")}.data.BreederDifferenceTest',
                       f'{PACKAGE.replace("/", ".")}.breeder.BreederRecipesTest')
    raw(args, 'CANDIDATE_FORGE', green)
    if [row for row in green.splitlines() if row.startswith('OK (')] != ['OK (21 tests)']:
        raise ValueError(f'Expected all 21 candidate tests:\n{green[-4000:]}')
    print('CANDIDATE_FORGE OK (21 tests)')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--raw', action='store_true', help='show merged JVM stdout and stderr')
    parser.add_argument('--only', choices=('reference', 'baseline', 'forge'))
    parser.add_argument('--reference', type=Path, default=Path('D:/GitHub/ResourcefulBees-26.3'))
    parser.add_argument('--jdk25', type=Path, default=Path('D:/java25'))
    parser.add_argument('--jdk8', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    parser.add_argument('--mapping', type=Path, default=ROOT / 'port-build/build/createMcpToSrg/output.tsrg')
    args = parser.parse_args()
    try:
        if args.only in (None, 'reference'):
            with workspace() as tools:
                reference(args, tools)
        if args.only != 'reference':
            with workspace() as tools:
                forge(args, tools)
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f'FAIL: {error}\n')


if __name__ == '__main__':
    main()
