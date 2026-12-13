"""Compile a separate Java 8/SRG probe from existing Forge caches; never invokes Gradle."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from contract import verify_sidecar

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'


def archive(out, entries):
    with ZipFile(out, 'x') as jar:
        for name, raw in sorted(entries.items()):
            entry = ZipInfo(name)  # fixed time, stable package digest for the same toolchain
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, raw)


def build(args):
    java_home = args.java_home.resolve(strict=True)
    cache = args.gradle_home.resolve(strict=True)
    mapping = args.mapping.resolve(strict=True)
    out = args.out_dir.resolve()
    if out.exists() or any((p / '.git').exists() for p in out.parents):
        raise ValueError('Use a fresh dedicated offline --out-dir outside the checkout')
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    classpath = [mapped, *(lookup(cache, coord, name) for coord, name in (
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
    ))]
    out.mkdir(parents=True)
    temp, classes, home = (out / name for name in ('tmp', 'classes', 'home'))
    for path in (temp, classes, home):
        path.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}}
    env.update(local)
    java, javac = (java_home / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, env=env, cwd=out, check=True)
    if b'version "1.8.' not in version.stderr:
        raise ValueError('Use a Java 8 JDK')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{x}' for x in flags], '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, classpath)), '-d', str(classes), *map(str, sources)],
                   env=env, cwd=out, check=True)
    raw, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', 'rb-recipe-book-probe.jar'))
    entries = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}
    archive(raw, entries)
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *classpath))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(raw), '-o', str(srg), '-m', str(mapping)],
                   env=env, cwd=out, check=True)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(artifact, entries)
    verify_sidecar(artifact)
    print(f'{STOCK["sha"](artifact, "sha256")}  {artifact}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java-home', 'gradle-home', 'mapping', 'out-dir'):
        parser.add_argument('--' + name, type=Path, required=True)
    try:
        build(parser.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
