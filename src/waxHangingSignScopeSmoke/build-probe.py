"""Cold-compile only this client sidecar with Java 8/cache/SpecialSource; no Gradle."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from contract import ARTIFACT, verify_sidecar

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
V = REPO.parents[1] / 'work/forge-validation'
JOB = V / 'wax-hanging-sign-scope'
STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
FFD = V / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202')
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, body in sorted(entries.items()):
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            jar.writestr(info, body)


def build(a):
    out = a.out_dir.resolve()
    if JOB.resolve() != V.resolve(strict=True) / JOB.name or not out.is_relative_to(JOB) or out == JOB or out.exists():
        raise ValueError(f'Use a fresh output directory strictly under {JOB}')
    cache, mapping = a.gradle_home.resolve(strict=True), a.mapping.resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, STOCK['pinned_ffd'](FFD), *(lookup(cache, coord, filename) for coord, filename in (
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
        ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar'),
    ))]
    out.mkdir(parents=True)
    temp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for folder in (temp, home, classes):
        folder.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    java, javac = (a.java_home.resolve(strict=True) / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, cwd=out, env=env, check=True, timeout=20)
    if b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use Java 8u202')
    subprocess.run([str(javac), *[f'-J{flag}' for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes),
                    *map(str, sorted((HERE / 'java').glob('*.java')))], cwd=out, env=env, check=True, timeout=60)
    raw, remapped, artifact = (out / name for name in ('mcp.jar', 'remapped.jar', ARTIFACT))
    archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(raw), '-o', str(remapped), '-m', str(mapping)],
                   cwd=out, env=env, check=True, timeout=60)
    with ZipFile(remapped) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(artifact, entries)
    verify_sidecar(artifact)
    return artifact


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--java-home', type=Path, default=JAVA)
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    p.add_argument('--mapping', type=Path, default=V / 'port-build/build/createMcpToSrg/output.tsrg')
    p.add_argument('--out-dir', type=Path, required=True)
    try:
        jar = build(p.parse_args())
        print(f'{STOCK["sha"](jar, "sha256")}  {jar}')
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as e:
        p.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    main()
