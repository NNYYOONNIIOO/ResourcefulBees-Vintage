"""Compile/reobfuscate only the R80 QA sidecar (Java 8u202, offline, no launch)."""
import argparse
import os
from pathlib import Path
import subprocess
from zipfile import ZipFile

import fixtures
from run_release import BASE, STOCK, VALIDATION, verify_port, verify_probe

HERE = Path(__file__).resolve().parent
JOB = VALIDATION / 'tmp/r80-recipe-consume'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'


def build(args):
    port = args.port_jar.resolve(strict=True)
    BASE['pinned'](port, args.port_sha256)
    with ZipFile(port) as jar:
        verify_port(jar)
    cache, mapping = args.gradle_home.resolve(strict=True), args.mapping.resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    # Use the official archive only; no mapped FFD or fake mod is needed at compile time.
    # The sidecar calls only FFD-declared methods, not inherited MCP methods on its class.
    ffd = STOCK['pinned_ffd'](BASE['FFD'])
    cp = [mapped, port, ffd, *(lookup(cache, coord, name) for coord, name in (
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
        ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
    ))]
    if JOB.resolve() != JOB or JOB.parent.resolve(strict=True) != JOB.parent:
        raise ValueError('Use the existing validation tmp, without redirection')
    out = args.out_dir.resolve()
    if out.exists() or not out.is_relative_to(JOB) or out == JOB:
        raise ValueError(f'Use a fresh output subdirectory of {JOB}')
    out.mkdir(parents=True)
    temp, classes, home = (out / name for name in ('tmp', 'classes', 'home'))
    for folder in (temp, classes, home):
        folder.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | local
    java, javac = (args.java_home.resolve(strict=True) / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    kw = {'env': env, 'cwd': out, 'check': True, 'timeout': 60}
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, **kw)
    if b'version "1.8.0_202"' not in version.stderr or b'64-Bit' not in version.stderr:
        raise ValueError('Use the existing Java 8u202 x64 JDK')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), *map(str, sources)], **kw)
    raw, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', fixtures.ARTIFACT))
    fixtures.archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}, 'x')
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(raw), '-o', str(srg), '-m', str(mapping)], **kw)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    fixtures.archive(artifact, entries | fixtures.embedded(), 'x')
    with ZipFile(artifact) as jar:
        verify_probe(jar)
    return artifact


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for option in ('java-home', 'mapping', 'out-dir', 'port-jar'):
        cli.add_argument('--' + option, type=Path, required=True)
    cli.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    cli.add_argument('--port-sha256', type=BASE['CONTRACT']['digest'], required=True)
    result = build(cli.parse_args())
    print(f"OFFLINE_SRG_OK {STOCK['sha'](result, 'sha256')} {result}")


if __name__ == '__main__':
    main()
