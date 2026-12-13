"""Compile this isolated probe from the existing pinned Java 8/Forge cache; no launch."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
F = runpy.run_path(str(HERE / 'fixture.py'))
# Reuse the fixed Forge 2859 API, mapping, SpecialSource and cache pins, not the R89 build/runner.
API = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'build-probe.py'))


def build(args):
    require = F['require']
    validation = F['VALIDATION']
    tmp = validation / 'tmp'
    out = args.out_dir.absolute()
    require(tmp.resolve(strict=True) == tmp and out.resolve() == out and out.is_relative_to(tmp) and out != tmp
            and out.parent.is_dir() and not os.path.lexists(out), 'use a fresh directory under the fixed validation tmp')
    pinned = API['pinned']
    pinned(F['PORT'], F['PORT_SHA'])
    pinned(F['FFD'], F['FFD_SHA'])  # Stock original; not a mapped/stub/alternate FFD, not a compile dependency.
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    mapped_version = API['MAPPED']
    mapped = pinned(cache / 'forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / mapped_version
                    / f'forge-{mapped_version}.jar', API['MAPPED_SHA'])
    mapping = pinned(validation / 'port-build/build/createMcpToSrg/output.tsrg', API['MAPPING_SHA'])
    special, *libs = (API['cached_jar'](cache, *row) for row in API['LIBS'])
    cp = (mapped, *libs)

    out.mkdir()
    temp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for folder in (temp, home, classes):
        folder.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in discard} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    jdk = args.java_home.resolve(strict=True) / 'bin'
    run = {'env': env, 'cwd': out, 'check': True, 'timeout': 90}
    info = subprocess.run([str(jdk / 'java.exe'), *flags, '-version'], capture_output=True, **run)
    require(b'version "1.8.0_202"' in info.stderr and b'64-Bit' in info.stderr, 'use the existing Java 8u202 x64 JDK')
    classpath = os.pathsep.join(map(str, cp))
    sources = sorted((HERE / 'java' / F['PACKAGE']).glob('*.java'))
    subprocess.run([str(jdk / 'javac.exe'), *[f'-J{flag}' for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-source', '8', '-target', '8', '-sourcepath', str(classes), '-cp', classpath, '-d', str(classes),
                    *map(str, sources)], **run)
    mcp, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', F['ARTIFACT']))
    archive = F['archive']
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(jdk / 'java.exe'), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], **run)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    archive(artifact, entries | F['embedded']() | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    with ZipFile(artifact) as jar:
        F['verify_probe'](jar)
    print(f"OFFLINE_SRG_OK {API['digest'](artifact)} {artifact}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java-home', 'gradle-home', 'out-dir'):
        parser.add_argument('--' + name, type=Path, required=True)
    try:
        build(parser.parse_args())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
