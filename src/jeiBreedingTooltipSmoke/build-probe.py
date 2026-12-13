"""Compile the independent JEI observer to SRG from existing caches; never runs Gradle or Minecraft."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'jeiWorldSmoke/run-client-release.py'))['STOCK']
VALIDATION = HERE.parents[3] / 'work/forge-validation'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    out = args.out_dir.resolve()
    tmp_root = (VALIDATION / 'tmp').resolve(strict=True)
    if out.parent != tmp_root or out.exists():
        raise ValueError(f'Use a fresh direct child of {tmp_root}')
    cache, mapping, java_home = (p.resolve(strict=True) for p in (args.gradle_home, args.mapping, args.java_home))
    if STOCK['sha'](mapping, 'sha256') != MAPPING_SHA:
        raise ValueError('Expected the fixed 1.12.2 MCP-to-SRG mapping')
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, *(lookup(cache, coord, artifact) for coord, artifact in (
        ('mezz.jei/jei_1.12.2/4.16.1.1013', 'jei_1.12.2-4.16.1.1013.jar'),
        ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar'),
        ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
    ))]
    runner = runpy.run_path(str(HERE / 'run-release.py'))
    if STOCK['sha'](cp[1], 'sha256') != runner['JEI_SHA']:
        raise ValueError('Compile requires the pinned stock JEI')
    out.mkdir()
    temp, user, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for path in (temp, user, classes):
        path.mkdir()
    env, opts = runner['isolation'](temp, user)
    java, javac = (java_home / 'bin' / (name + '.exe') for name in ('java', 'javac'))
    version = subprocess.run([str(java), *opts, '-version'], capture_output=True, check=True, cwd=out, env=env, timeout=20)
    if b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing Java 8u202 JDK')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{arg}' for arg in opts], '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)),
                    '-d', str(classes), *map(str, sources)], check=True, cwd=out, env=env, timeout=90)
    mcp, srg, output = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', 'rb-jei-breeding-tooltip-probe.jar'))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *opts, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], check=True, cwd=out, env=env, timeout=120)
    if STOCK['sha'](mapping, 'sha256') != MAPPING_SHA:
        raise ValueError('MCP/SRG mapping changed during build')
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(output, entries)
    runner['verify_probe'](output)
    print(f'{STOCK["sha"](output, "sha256")}  {output} ({output.stat().st_size} B; mapping {MAPPING_SHA})')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java-home', 'gradle-home', 'mapping', 'out-dir'):
        cli.add_argument('--' + name, type=Path, required=True)
    try:
        build(cli.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
