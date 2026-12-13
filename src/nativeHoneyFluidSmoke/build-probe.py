"""Isolated Java 8 compile + SRG mapping. No Gradle task or shared build dir."""
import argparse
from pathlib import Path
from hashlib import sha256
import json
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
WORK = REPO.parents[1] / 'work'
BASE = WORK / 'rb-user-test-16b6b74-5ec6a27c'
BUILD = BASE / 'source/build'
DEOBF = BASE / 'port/build/classes/java/main'
BASE_JAR = BASE / 'port/build/libs/resourcefulbees-1.12.2-0.1.0-dev.jar'
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin')
UPSTREAM = Path('D:/GitHub/ResourcefulBees-26.3/src/main/resources/assets/resourcefulbees/textures/block/honey')
PROBE = HERE / 'NativeHoneyFluidProbe.java'
PRODUCTION = tuple(REPO / 'src/main/java/com/teamresourceful/resourcefulbees' / f for f in (
    'registry/HoneyContent.java', 'client/HoneyFluidModels.java', 'client/LegacyModels.java'))
DEFINITION = {
    'resourcefulbees:bottle/v1': {},
    'resourcefulbees:fluid/v1': {'rendering': {
        'color': '#63CE91',
        'still': 'rbfluidprobe:blocks/mint_still',
        'flowing': 'rbfluidprobe:blocks/mint_flow',
    }},
}


def compile_sources(sources, out, label, assets=False):
    classes = out / (label + '-classes')
    classes.mkdir()
    deps = [Path(l.removeprefix('Classpath: ').strip())
            for l in (BUILD / 'reobfJar/log.txt').read_text(encoding='utf-8').splitlines()
            if l.startswith('Classpath: ')]
    deps = [p for p in deps if p.suffix == '.jar' and p.is_file()]
    classpath = ';'.join(map(str, [DEOBF, *deps]))
    launcher = next(p for p in deps if 'SpecialSource' in p.name)
    mapping = BUILD / 'createMcpToSrg/output.tsrg'
    with (out / (label + '-javac.log')).open('wb') as log:
        subprocess.run([str(JAVA / 'javac.exe'), '-cp', classpath, '-encoding', 'UTF-8',
                        '-proc:none', '-source', '8', '-target', '8', '-d', str(classes), *map(str, sources)],
                       cwd=out, stdout=log, stderr=subprocess.STDOUT, check=True)
    mcp, srg = (out / f'{label}-{m}.jar' for m in ('mcp', 'srg'))
    with ZipFile(mcp, 'w', ZIP_DEFLATED) as jar:
        for f in sorted(classes.rglob('*.class')):
            jar.write(f, f.relative_to(classes).as_posix())
        if assets:
            jar.writestr('data/rbfluidprobe/resourcefulbees/honey/orchard/mint.json', json.dumps(DEFINITION))
            for key in ('still', 'flow'):
                for suffix in ('.png', '.png.mcmeta'):
                    jar.write(UPSTREAM / f'custom_honey_{key}{suffix}', f'assets/rbfluidprobe/textures/blocks/mint_{key}{suffix}')
    with (out / (label + '-srg.log')).open('wb') as log:
        subprocess.run([str(JAVA / 'java.exe'), '-cp', f'{launcher};{mcp};{classpath}',
                        'net.md_5.specialsource.SpecialSource', '--in-jar', str(mcp), '--out-jar', str(srg),
                        '--srg-in', str(mapping), '--live'], cwd=out, stdout=log, stderr=subprocess.STDOUT, check=True)
    return srg


def patch(base, delta, dest):
    with ZipFile(base) as base_jar, ZipFile(delta) as patch_jar, ZipFile(dest, 'w', ZIP_DEFLATED) as final:
        replacements = [name for name in patch_jar.namelist() if name.endswith('.class')]
        assert all('/client/HoneyFluidModels' in n or '/client/LegacyModels' in n or '/registry/HoneyContent' in n for n in replacements)
        for entry in base_jar.infolist():
            if entry.filename not in replacements:
                final.writestr(entry, base_jar.read(entry))
        for name in replacements:
            final.writestr(name, patch_jar.read(name))
    return replacements


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, required=True, help='New scratch directory')
    parser.add_argument('--patch-base', type=Path, nargs='?', const=BASE_JAR,
                        help='Also make an isolated three-file test JAR. Omit for full combined JAR acceptance.')
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    probe = compile_sources([PROBE], out, 'rb-native-honey-fluid-probe', assets=True)
    observed = [PROBE, probe]
    details = {'probe': str(probe)}
    if args.patch_base:
        base = args.patch_base.resolve()
        delta = compile_sources(PRODUCTION, out, 'production-delta')
        candidate = out / 'resourcefulbees-fluid-only-test.jar'
        details['replacements'] = patch(base, delta, candidate)
        observed += [*PRODUCTION, base, delta, candidate]
        details['candidate'] = str(candidate)
    details['sha256'] = {str(p): sha256(p.read_bytes()).hexdigest() for p in observed}
    (out / 'build-receipt.json').write_text(json.dumps(details, indent=2)+'\n', encoding='utf-8')
    print(json.dumps(details, indent=2))


if __name__ == '__main__':
    main()
