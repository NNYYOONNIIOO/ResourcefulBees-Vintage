"""Compile/remap the isolated R94 probe and resolve its links against cached stock SRG; never launches Minecraft."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

sys.dont_write_bytecode = True
import verify as v

MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
SRG = '1.12.2-14.23.5.2859'
SRG_SHA = 'c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91'
COORDINATES = (
    ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
    ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
    ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
    ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
    ('org.apache.logging.log4j/log4j-api/2.17.1', 'log4j-api-2.17.1.jar'),
    ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
    ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar'),
)


def archive(path, entries):
    with ZipFile(path, 'w') as jar:
        for name, data in sorted(entries.items()):
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            jar.writestr(info, data)


def build(args):
    tmp = v.VALIDATION / 'tmp'
    v.require(tmp.resolve(strict=True) == tmp, 'Existing validation tmp is redirected')
    job = tmp / 'r94-honey-overlay-visual-build'
    job.mkdir(exist_ok=True)
    v.require(job.resolve(strict=True) == job, 'Build scratch is redirected')
    local_home = job / 'home'
    local_home.mkdir(exist_ok=True)
    v.require(local_home.resolve(strict=True) == local_home, 'Build home is redirected')
    jar_path, raw, remapped, receipt = (job / name for name in (v.STAGED['probe'], 'mcp.jar', 'remapped.jar', 'build.json'))
    for path in (jar_path, raw, remapped, receipt):
        v.require(path.resolve() == path and not path.is_symlink(), 'Redirected build output')
    if jar_path.exists() or receipt.exists():
        v.require(args.rebuild, f'Use {receipt}, or pass --rebuild before freezing a new probe for a later run')
    cache = args.gradle_home.resolve(strict=True)
    forge = cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge'
    mapped = (forge / MAPPED / f'forge-{MAPPED}.jar').resolve(strict=True)
    stock = (forge / SRG / f'forge-{SRG}-srg.jar').resolve(strict=True)
    v.pin(stock, SRG_SHA)
    mapping = (v.VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg').resolve(strict=True)
    locator = runpy.run_path(str(v.REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))['cached_jar']
    deps = [locator(cache, coord, name) for coord, name in COORDINATES]
    special = locator(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    asm = locator(cache, 'org.ow2.asm/asm-debug-all/5.2', 'asm-debug-all-5.2.jar')
    images = v.resources('r94')
    v.require(images == v.resources('r93'), 'R93/R94 overlay assets differ')
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(job)) | dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(local_home))
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={job}', f'-Duser.home={local_home}', '-Djava.awt.headless=true']
    jdk = args.java_home.resolve(strict=True) / 'bin'
    java, javac = jdk / 'java.exe', jdk / 'javac.exe'

    def run(command):
        r = subprocess.run([str(part) for part in command], env=env, cwd=job, timeout=60, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        log = r.stdout.decode('utf-8', 'replace')
        v.require(r.returncode == 0, f'{Path(command[0]).name} exited {r.returncode}:\n{log}')
        return log

    def cp(*paths):
        return os.pathsep.join(map(str, paths))

    version = run([java, *flags, '-version'])
    v.require('version "1.8.0_202"' in version and '64-Bit' in version, 'Use Java 8u202 x64')
    classes = job / 'classes'
    classes.mkdir(exist_ok=True)
    v.require(classes.resolve(strict=True) == classes, 'Class output is redirected')
    src = v.HERE / 'java' / (v.PROBE_CLASS + '.java')
    audit = v.HERE / 'SrgLinkCheck.java'
    for existing in classes.rglob('*'):
        v.require(existing.resolve() == existing, f'Redirected compiler output: {existing}')
    compile_flags = [f'-J{flag}' for flag in flags] + ['-proc:none', '-encoding', 'UTF-8', '-d', classes]
    run([javac, *compile_flags, '-cp', cp(mapped, *deps, asm), src, audit])
    package = classes / v.PROBE_CLASS.rsplit('/', 1)[0]
    archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in package.glob('*.class')})
    run([java, *flags, '-cp', cp(special, mapped, *deps), 'net.md_5.specialsource.SpecialSource', '--live',
         '-i', raw, '-o', remapped, '-m', mapping])
    with ZipFile(remapped) as jar:
        entries = {n: jar.read(n) for n in jar.namelist() if n.endswith('.class')}
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    # Validate staged candidate before publishing the final, fixed digest.
    candidate = job / 'candidate.jar'
    v.require(candidate.resolve() == candidate and not candidate.is_symlink(), 'Redirected candidate')
    archive(candidate, entries)
    probe_sha = v.check_probe(candidate)
    link = run([java, *flags, '-cp', cp(classes, asm, stock, *deps), 'SrgLinkCheck', candidate, v.port_path('r94')])
    v.require('PASS_SRGLINK ' in link, 'Missing stock SRG linkage witness')
    for name, asset in (('honey', v.ORDINARY), ('custom_honey', v.CUSTOM)):
        rgba = v.digest(bytes(channel for pixel in images[asset] for channel in pixel))
        v.require(f'IMAGEIO_RGBA {name} {rgba}' in link.splitlines(), 'Verifier PNG codec differs from Java 8 ImageIO')
    with jar_path.open('wb' if args.rebuild else 'xb') as stream:
        stream.write(candidate.read_bytes())
    proof = {'status': 'BUILT_SRG_NOT_LAUNCHED', 'probe': str(jar_path), 'probe_sha256': probe_sha,
             'forge_srg_sha256': SRG_SHA, 'forge_mapped_sha256': v.file_hash(mapped), 'tsrg_sha256': v.file_hash(mapping),
             'source_sha256': {p.name: v.file_hash(p) for p in (src, audit)}, 'links': link.strip()}
    with receipt.open('w' if args.rebuild else 'x', encoding='utf-8') as out:
        json.dump(proof, out, indent=2)
        out.write('\n')
    print(json.dumps(proof, indent=2))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--rebuild', action='store_true', help='replace this offline build and receipt in the same scratch only')
    cli.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    cli.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    try:
        build(cli.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
