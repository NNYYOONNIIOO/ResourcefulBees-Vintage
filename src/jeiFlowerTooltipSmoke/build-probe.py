"""Cold-compile the standalone JEI Flowers observer to SRG; never run Gradle or Minecraft."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
RUNNER = runpy.run_path(str(HERE / 'run-release.py'))
R58 = runpy.run_path(str(HERE.parent / 'jeiBreedingTooltipSmoke/build-probe.py'))
MAPPING_SHA, MAPPED, archive = (R58[n] for n in ('MAPPING_SHA', 'MAPPED', 'archive'))
sha = RUNNER['sha']


def build(args):
    out = args.out_dir.resolve()
    tmp_root = (RUNNER['VALIDATION'] / 'tmp').resolve(strict=True)
    if out.parent != tmp_root or out.exists():
        raise ValueError(f'Use a fresh direct child of {tmp_root}')
    cache, mapping, jdk = (path.resolve(strict=True) for path in (args.gradle_home, args.mapping, args.java_home))
    if sha(mapping, 'sha256') != MAPPING_SHA:
        raise ValueError('Requires the pinned 1.12.2 MCP-to-SRG mapping')
    lookup = RUNNER['STOCK']['cached_jar']
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, *(lookup(cache, coordinates, jar) for coordinates, jar in (
        ('mezz.jei/jei_1.12.2/4.16.1.1013', 'jei_1.12.2-4.16.1.1013.jar'),
        ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar'),
        ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
    ))]
    if sha(cp[1], 'sha256') != RUNNER['PINS']['jei']:
        raise ValueError('Compile requires the pinned JEI')
    out.mkdir()
    tmp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for path in (tmp, home, classes):
        path.mkdir()
    env, opts = RUNNER['isolation'](tmp, home)
    java, javac = (jdk / 'bin' / f'{name}.exe' for name in ('java', 'javac'))
    version = subprocess.run([str(java), *opts, '-version'], capture_output=True, check=True, cwd=out, env=env, timeout=20)
    if b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use Java 8u202')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{option}' for option in opts], '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)),
                    '-d', str(classes), *map(str, sources)], cwd=out, env=env, check=True, timeout=90)
    mcp, srg, output = (out / n for n in ('probe-mcp.jar', 'probe-srg-raw.jar', RUNNER['PROBE_JAR']))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *opts, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], check=True, cwd=out, env=env, timeout=120)
    if sha(mapping, 'sha256') != MAPPING_SHA:
        raise ValueError('MCP/SRG mapping changed during compile')
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(output, entries)
    RUNNER['verify_probe'](output)
    print(f'{sha(output, "sha256")}  {output} ({output.stat().st_size} bytes; Java 8u202 SRG)')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    for arg in ('java-home', 'gradle-home', 'mapping', 'out-dir'):
        cli.add_argument('--' + arg, required=True, type=Path)
    try:
        build(cli.parse_args())
    except RUNNER['ERRORS'] as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')
