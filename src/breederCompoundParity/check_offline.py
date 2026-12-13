"""Pinned 26.3 compound codec, archived R65 rejection and a breeder-only Forge source overlay."""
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
PRIOR_DIR = HERE.parent / 'breederDifferenceParity'
# Import frozen toolchain helpers; never run the older scenarios.
PRIOR = runpy.run_path(str(PRIOR_DIR / 'check_offline.py'))
Tools, cp, pin, library, lines, argfile, invert_tsrg, raw = (
    PRIOR[name] for name in ('Tools', 'cp', 'pin', 'library', 'lines', 'argfile', 'invert_tsrg', 'raw'))
ROOT, TOOLS, PACKAGE = (PRIOR[name] for name in ('ROOT', 'TOOLS', 'PACKAGE'))
FIXTURE = REPO / 'src/test/resources/breeder/compound-packs/feed-union'
R65 = 'resourcefulbees-1.12.2-r65-ee10577e.jar'
R65_SHA = 'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d'
NEO_SHA = 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
TEST = 'com.teamresourceful.resourcefulbees.data.BreederCompoundTest'
PREFIX = 'breeder-compound-'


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
    source = args.reference / f'src/main/java/{PACKAGE}/common/recipes/breeder'
    pin(source / 'ParentInput.java', '60c9563bb20eb90070fb9cf1ebcb4653b447cb391f9c7df76120988968294348')
    pin(source / 'BreederRecipe.java', 'be3d6595512775e368ee6de215ce90c598402380f092efd2ad8a1b8ba98e8b64')
    rebuilt = ROOT / 'colony-controller-ui/source-rebuild-26.3'
    rb = pin(rebuilt / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
             'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7')
    manifest = json.loads(pin(rebuilt / 'controller-client-ready.json',
                              '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c').read_bytes())
    deps = [rb, *(pin(Path(name), manifest['classpath_audit']['jar_sha256'][name])
                  for name in manifest['classpath'] if Path(name).suffix == '.jar')]
    neo, = (path for path in deps if path.name == 'neoforge-26.3.0.46-beta-universal.jar')
    pin(neo, NEO_SHA)
    bootstrap = PRIOR_DIR / 'ReferenceCases.java'
    if sha256(bootstrap.read_bytes().replace(b'\r\n', b'\n')).hexdigest() != '89af199a9ce4073f5aa605f5c64113b65475784a9f181fd205a7a127bb7ff59a':
        raise ValueError('The signed loader bootstrap changed')
    if 'version "25' not in tools.java(args.jdk25, '-version'):
        raise ValueError('Use cached JDK 25')
    out = tools.wd / 'reference'
    out.mkdir()
    tools.javac(args.jdk25, argfile(tools, 'reference-javac', '--release', '25', '-cp', cp(deps), '-d', out,
                                   bootstrap, HERE / 'CompoundReferenceCases.java'))
    result = tools.java(args.jdk25, argfile(tools, 'reference-java', '-cp', cp([out, *deps]),
                                          'local.rb.audit.breeder.CompoundReferenceCases', FIXTURE))
    raw(args, 'REFERENCE_26_3', result)
    lines(result, 'REFERENCE_26_3 ', [
        'REFERENCE_26_3 compound=or tag/list/id/overlap=match outside=reject count=2 alias=valid both-valid=children malformed-shape=alias-fallback nested-primary=not-alias empty=invalid',
    ])


def forge(args, tools):
    gh = args.gradle_home
    engine = gh / 'caches/forge_gradle'
    port = pin(ROOT / 'inputs' / R65, R65_SHA)
    pin(ROOT / TOOLS['FFD'], TOOLS['FFD_SHA'])
    ffd_id = '9983436_mapped_snapshot_20171003-1.12'
    ffd = pin(engine / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / ffd_id
              / f'farmers-future-delight-1637097-{ffd_id}.jar', 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    mapped_id = PRIOR['MAPPED']
    mapped = pin(engine / f'minecraft_user_repo/net/minecraftforge/forge/{mapped_id}/forge-{mapped_id}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    special = pin(library(gh, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'),
                  '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd')
    deps = [mapped, ffd, engine / 'minecraft_repo/versions/1.12.2/client-extra.jar',
            *(library(gh, coord) for coord in (*TOOLS['FORGE_LIBS'], 'junit/junit/4.13.2', 'org.hamcrest/hamcrest-core/1.3'))]
    if 'version "1.8.0_202"' not in tools.java(args.jdk8, '-version'):
        raise ValueError('Use cached Java 8u202')
    inverse = tools.wd / 'srg-to-mcp.tsrg'
    inverse.write_text(invert_tsrg(pin(args.mapping, MAPPING_SHA)), encoding='ascii')
    remapped, tests, overlay = (tools.wd / name for name in ('r65-mcp.jar', 'test-classes', 'production-overlay'))
    tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
               '--live', '-i', port, '-o', remapped, '-m', inverse)
    tests.mkdir()
    sources = REPO / f'src/test/java/{PACKAGE}'
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', tests,
                sources / 'breeder/BreederRecipesTest.java', sources / 'data/BreederCompoundTest.java')
    base = [tests, REPO / 'src/test/resources', remapped, *deps]
    red = tools.java(args.jdk8, '-cp', cp(base), TEST + '$Checks', remapped)
    raw(args, 'BASELINE_R65', red)
    observed = [row for row in red.splitlines() if row.startswith('BASELINE_R65 ')]
    if (len(observed) != 2 or not observed[0].startswith('BASELINE_R65 Cannot decode breeder recipe rbcompound:feed_union: '
                                                          'Unsupported breeder ingredient:')
            or 'neoforge:compound' not in observed[0] or observed[1] != 'BASELINE_R65 active=unchanged recipes=20'):
        raise ValueError(f'R65 red witness differs: {observed!r}')
    print('\n'.join(observed))
    if args.only == 'baseline':
        return
    overlay.mkdir()
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', overlay,
                REPO / f'src/main/java/{PACKAGE}/breeder/BreederRecipeData.java')
    result = tools.java(args.jdk8, '-cp', cp([overlay, *base]), 'org.junit.runner.JUnitCore', TEST,
                        'com.teamresourceful.resourcefulbees.breeder.BreederRecipesTest')
    raw(args, 'CANDIDATE_FORGE', result)
    lines(result, 'OK (', ['OK (18 tests)'])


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
