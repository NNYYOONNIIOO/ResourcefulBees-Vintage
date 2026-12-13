"""Cold 26.3 codec witness + R62 red/current Forge green; no Gradle, game, or save."""
import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
# Reuse the signed breeder toolchain and mapping helpers, not its scenarios or patch.
TOOLS = runpy.run_path(str(HERE.parent / 'breederOutputCycleParity/check_offline.py'))
ROOT = TOOLS['VALIDATION']
Tools, cp, library, pin, lines, invert_tsrg = (
    TOOLS[name] for name in ('Tools', 'cp', 'library', 'pin', 'lines', 'invert_tsrg'))
MAPPED = TOOLS['MAPPED']
R62 = 'resourcefulbees-1.12.2-r62-a7a1f8a8.jar'
R63 = 'resourcefulbees-1.12.2-r63-537094b9.jar'
R63_SHA = '537094b9fb89684bbcff436ef83b012c1b2ed35cbc25754e1e4a61b661f229ed'
PACKAGE = 'com/teamresourceful/resourcefulbees'
PREFIX = 'breeder-difference-'
TEST = f'{PACKAGE}/data/BreederDifferenceTest.java'
TEST_CLASS = 'com.teamresourceful.resourcefulbees.data.BreederDifferenceTest'
FIXTURE = REPO / 'src/test/resources/breeder/difference-packs/flower-exclusions'


@contextmanager
def workspace():
    base = ROOT.resolve(strict=True) / 'tmp'
    if base.resolve(strict=True) != base or not base.is_dir() or any((p / '.git').exists() for p in (base, *base.parents)):
        raise ValueError('Use the existing external validation tmp directory')
    directory = Path(mkdtemp(prefix=PREFIX, dir=base))
    try:
        yield Tools(directory)
    finally:
        if directory.resolve(strict=True) != directory or directory.parent != base or not directory.name.startswith(PREFIX):
            raise ValueError(f'Refusing to remove relocated scratch: {directory}')
        shutil.rmtree(directory)


def argfile(tools, name, *args):
    target = tools.wd / (name + '.args')
    target.write_text(''.join('"' + str(arg).replace('\\', '\\\\').replace('"', '\\"') + '"\n' for arg in args), encoding='utf-8')
    return '@' + str(target)


def raw(args, label, output):
    if args.raw:
        print(f'--- {label}: JVM stdout + stderr ---')
        print(output, end='' if output.endswith('\n') else '\n')
        print(f'--- end {label} ---', flush=True)


def reference(args, tools):
    for source, digest in {
        'ParentInput': '60c9563bb20eb90070fb9cf1ebcb4653b447cb391f9c7df76120988968294348',
        'BreederRecipe': 'be3d6595512775e368ee6de215ce90c598402380f092efd2ad8a1b8ba98e8b64',
    }.items():
        pin(args.reference / f'src/main/java/{PACKAGE}/common/recipes/breeder/{source}.java', digest)
    rebuilt = ROOT / 'colony-controller-ui/source-rebuild-26.3'
    rb = pin(rebuilt / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
             'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7')
    manifest = json.loads(pin(rebuilt / 'controller-client-ready.json',
                              '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c').read_bytes())
    # The exploded sources/resources are not on this plain JVM's classpath. Use the pinned RB JAR.
    deps = [rb, *(pin(Path(name), manifest['classpath_audit']['jar_sha256'][name])
                  for name in manifest['classpath'] if Path(name).suffix == '.jar')]
    if 'version "25' not in tools.java(args.jdk25, '-version'):
        raise ValueError('Use the cached JDK 25 toolchain')
    out = tools.wd / 'reference'
    out.mkdir()
    tools.javac(args.jdk25, argfile(tools, 'reference-javac', '--release', 25, '-cp', cp(deps), '-d', out, HERE / 'ReferenceCases.java'))
    output = tools.java(args.jdk25, argfile(tools, 'reference-java', '-cp', cp([out, *deps]),
                                          'local.rb.audit.breeder.ReferenceCases', FIXTURE))
    raw(args, 'REFERENCE_26_3', output)
    lines(output, 'REFERENCE_26_3 ', [
        'REFERENCE_26_3 neoforge:difference orchid=match poppy/daisy=excluded dandelion=outside feedAmount=2 preview=orchid',
    ])


def forge(args, tools, candidate):
    gh = args.gradle_home
    engine = gh / 'caches/forge_gradle'
    port = pin(ROOT / 'inputs' / R62, 'a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01')
    pin(ROOT / TOOLS['FFD'], TOOLS['FFD_SHA'])
    ffd_path = '9983436_mapped_snapshot_20171003-1.12'
    ffd = pin(engine / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / ffd_path
              / f'farmers-future-delight-1637097-{ffd_path}.jar',
              'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    mapped = pin(engine / f'minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    mapping = pin(args.mapping, 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    special = pin(library(gh, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'),
                  '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd')
    deps = [mapped, ffd, engine / 'minecraft_repo/versions/1.12.2/client-extra.jar',
            *(library(gh, coord) for coord in [*TOOLS['FORGE_LIBS'], 'junit/junit/4.13.2', 'org.hamcrest/hamcrest-core/1.3'])]
    if 'version "1.8.0_202"' not in tools.java(args.jdk8, '-version'):
        raise ValueError('Use the cached Java 8u202 toolchain')
    inverse = tools.wd / 'srg-to-mcp.tsrg'
    inverse.write_text(invert_tsrg(mapping), encoding='ascii')
    remapped = tools.wd / 'r62-mcp.jar'
    tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
               '--live', '-i', port, '-o', remapped, '-m', inverse)
    suite, overlay = tools.wd / 'test-classes', tools.wd / 'production-overlay'
    suite.mkdir()
    resources = REPO / 'src/test/resources'
    basetest = REPO / f'src/test/java/{PACKAGE}/breeder/BreederRecipesTest.java'
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', suite,
                basetest, REPO / 'src/test/java' / TEST)
    base = [suite, resources, remapped, *deps]
    result = tools.java(args.jdk8, '-cp', cp(base), TEST_CLASS + '$Checks', remapped)
    raw(args, 'BASELINE_R62', result)
    lines(result, 'BASELINE_R62 ', ['BASELINE_R62 bundle=20 pack=rbdifference:flower_exclusions rejected=unsupported-ingredient active=unchanged'])
    if args.only == 'baseline':
        return
    label = 'CANDIDATE_FORGE'
    if args.release_r63:
        release = pin(ROOT / 'inputs' / R63, R63_SHA)
        translated = tools.wd / 'r63-mcp.jar'
        tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
                   '--live', '-i', release, '-o', translated, '-m', inverse)
        # No production source overlay and no R62 classes in the candidate JVM.
        classpath = [suite, resources, translated, *deps]
        label = 'ARCHIVED_R63'
        print(f'{label}_INPUT_SHA256 {R63_SHA}', flush=True)
    else:
        overlay.mkdir()
        tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp([remapped, *deps]), '-d', overlay, candidate)
        classpath = [overlay, *base]
    result = tools.java(args.jdk8, '-cp', cp(classpath), 'org.junit.runner.JUnitCore', TEST_CLASS,
                        'com.teamresourceful.resourcefulbees.breeder.BreederRecipesTest')
    raw(args, label, result)
    summary = [line for line in result.splitlines() if line.startswith('OK (')]
    if summary != ['OK (18 tests)']:
        raise ValueError(f'Expected all 18 JUnit cases:\n{result[-4000:]}')
    print(f'{label} {summary[0]}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--raw', action='store_true', help='include unfiltered merged JVM stdout/stderr')
    parser.add_argument('--release-r63', action='store_true', help='run green cases on the archived R63 JAR, with no source overlay')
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
                forge(args, tools, REPO / f'src/main/java/{PACKAGE}/breeder/BreederRecipeData.java')
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f'FAIL: {error}\n')


if __name__ == '__main__':
    main()
