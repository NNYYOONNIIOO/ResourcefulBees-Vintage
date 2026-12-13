"""Compile/package the sidecar with existing pinned Java 8/Forge artifacts. No Gradle or game."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
F = runpy.run_path(str(HERE / 'fixture.py'))
API = F['API']


def build(args):
    tmp = F['VALIDATION'] / 'tmp'
    out = args.out_dir.absolute()
    F['require'](tmp.resolve(strict=True) == tmp and out.resolve() == out and out.is_relative_to(tmp)
                 and out != tmp and out.parent.is_dir() and not os.path.lexists(out),
                 'Use a fresh output directory within validation tmp')
    pin = API['pinned']
    for name, sha in F['FROZEN'].items():
        pin(F['port_path'](name), sha)
    pin(F['FFD'], F['FFD_SHA'])  # Original official SRG jar; no FFD classes on compile classpath.
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    mapped = API['MAPPED']
    forge = pin(cache / 'forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / mapped
                / f'forge-{mapped}.jar', API['MAPPED_SHA'])
    mapping = pin(F['VALIDATION'] / 'port-build/build/createMcpToSrg/output.tsrg', API['MAPPING_SHA'])
    special, *libs = (API['cached_jar'](cache, *row) for row in API['LIBS'])
    cp = [forge, *libs]
    out.mkdir()
    temp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for directory in (temp, home, classes):
        directory.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    jdk = args.java_home.resolve(strict=True) / 'bin'
    run = {'env': env, 'cwd': out, 'check': True, 'timeout': 90}
    version = subprocess.run([str(jdk / 'java.exe'), *flags, '-version'], capture_output=True, **run)
    F['require'](b'version "1.8.0_202"' in version.stderr and b'64-Bit' in version.stderr, 'Use Java 8u202 x64')
    sources = sorted((HERE / 'java' / F['PACKAGE']).glob('*.java'))
    subprocess.run([str(jdk / 'javac.exe'), *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-source', '8', '-target', '8', '-sourcepath', str(classes), '-cp', os.pathsep.join(map(str, cp)),
                    '-d', str(classes), *map(str, sources)], **run)
    mcp, srg, output = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', F['ARTIFACT']))
    archive = API['archive']
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(jdk / 'java.exe'), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], **run)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    archive(output, entries | F['embedded']() | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    with ZipFile(output) as jar:
        F['verify_probe'](jar)
    print(f"OFFLINE_SRG_OK {API['digest'](output)} {output}")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ('java-home', 'gradle-home', 'out-dir'):
        parser.add_argument('--' + option, type=Path, required=True)
    try:
        build(parser.parse_args())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')
