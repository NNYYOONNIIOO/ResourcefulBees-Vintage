"""Build only the sidecar with Java 8u202 and cached SpecialSource; no Gradle or game."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

import components_contract as R76
import contract as R58

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
JOB = REPO.parents[1] / 'work/forge-validation/centrifuge-crafting-audit'
STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'


def archive(out, entries):
    with ZipFile(out, 'x') as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    lane = R76 if args.lane == 'r76' else R58
    if (args.port_jar is not None) != (lane is R76):
        raise ValueError('Supply the frozen --port-jar for the r76 lane only')
    if args.wrapped_fixture and lane is not R76:
        raise ValueError('Only the component probe has a wrapped recipe fixture')
    out = args.out_dir.resolve()
    if out.exists() or not out.is_relative_to(JOB.resolve(strict=True)) or out == JOB.resolve(strict=True):
        raise ValueError(f'Use a fresh output directory underneath {JOB}')
    cache, mapping = args.gradle_home.resolve(strict=True), args.mapping.resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, *(lookup(cache, coord, name) for coord, name in (
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
    ))]
    if lane is R76:
        cp += [lookup(cache, 'com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'), args.port_jar.resolve(strict=True)]
    out.mkdir()
    temp, classes, home = (out / name for name in ('tmp', 'classes', 'home'))
    for folder in (temp, classes, home):
        folder.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    java, javac = (args.java_home.resolve(strict=True) / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, env=env, cwd=out, check=True, timeout=20)
    if b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing Java 8u202 JDK')
    source = HERE / 'java' / (lane.PROBE + '.java')
    subprocess.run([str(javac), *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), str(source)],
                   env=env, cwd=out, check=True, timeout=60)
    raw, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', lane.ARTIFACT))
    archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(raw), '-o', str(srg), '-m', str(mapping)],
                   env=env, cwd=out, check=True, timeout=60)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    if lane is R76:
        entries[lane.FIXTURE] = lane.fixture_bytes(args.wrapped_fixture)
    archive(artifact, entries)
    if lane is R76:
        lane.verify_sidecar(artifact, args.wrapped_fixture)
    else:
        lane.verify_sidecar(artifact)
    return artifact


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java-home', 'gradle-home', 'mapping', 'out-dir'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--lane', choices=('r58', 'r76'), default='r58')
    parser.add_argument('--port-jar', type=Path)
    parser.add_argument('--wrapped-fixture', action='store_true')
    try:
        result = build(parser.parse_args())
        print(f'{STOCK["sha"](result, "sha256")}  {result}')
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
