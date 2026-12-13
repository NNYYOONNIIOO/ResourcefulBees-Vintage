"""Build the independent Java 8 witness from the existing mapped Forge cache (no Gradle)."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
RUNNER = runpy.run_path(str(HERE / 'run-release.py'))
STOCK = RUNNER['STOCK']
VALIDATION = RUNNER['SCRATCH'].parent
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'


def archive(out, entries):
    with ZipFile(out, 'x') as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    out = args.out_dir.resolve()
    allowed = (VALIDATION / 'tmp').resolve(strict=True)
    if out.parent != allowed or out.exists():
        raise ValueError(f'Use a fresh subdirectory of {allowed}, not a client slot')
    home = args.java_home.resolve(strict=True)
    cache = args.gradle_home.resolve(strict=True)
    mapping = args.mapping.resolve(strict=True)
    mapping_sha = STOCK['sha'](mapping, 'sha256')
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, *(lookup(cache, coord, artifact) for coord, artifact in (
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
    ))]
    out.mkdir()
    temp, user, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for p in (temp, user, classes):
        p.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(user)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    java, javac = (home / 'bin' / (name + '.exe') for name in ('java', 'javac'))
    opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={user}']
    version = subprocess.run([str(java), *opts, '-version'], check=True, capture_output=True, env=env, cwd=out, timeout=20)
    if b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing Java 8u202 JDK')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{v}' for v in opts], '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)),
                    '-d', str(classes), *map(str, sources)], check=True, env=env, cwd=out, timeout=90)
    mcp, srg, output = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', 'rb-bee-death-loot-probe.jar'))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *opts, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], check=True, env=env, cwd=out, timeout=120)
    if mapping_sha != STOCK['sha'](mapping, 'sha256'):
        raise ValueError('MCP/SRG mapping changed during this compile')
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(output, entries)
    RUNNER['verify_probe'](output, 'r57')
    print(f'{STOCK["sha"](output, "sha256")}  {output} ({output.stat().st_size} B; mapping {mapping_sha})')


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
