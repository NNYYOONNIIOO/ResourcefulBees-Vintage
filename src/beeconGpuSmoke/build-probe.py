"""Build just the pinned Beecon probe with local javac and SpecialSource, with no Gradle or slot."""
import argparse
from hashlib import sha256
import os
from pathlib import Path
import runpy
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPING_HASH = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
MAPPED_HASH = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
ARTIFACT = 'rb-beecon-gpu-west-probe.jar'
CLASS = 'local.rb112.beecongpu.BeeconGpuProbe'
ENTRY = CLASS.replace('.', '/') + '.class'
MANIFEST = 'META-INF/MANIFEST.MF'


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, data in sorted(entries.items()):
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            jar.writestr(info, data)


def build(java_home, cache, validation):
    root = validation.resolve(strict=True)
    if root != VALIDATION.resolve(strict=True):
        raise ValueError('Use the existing validation root')
    mapping = (root / 'port-build/build/createMcpToSrg/output.tsrg').resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    for path, expected in ((mapping, MAPPING_HASH), (mapped, MAPPED_HASH)):
        if STOCK['sha'](path, 'sha256') != expected:
            raise ValueError(f'Unpinned cached input: {path}')
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, *(lookup(cache, coord, name) for coord, name in (
        ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'),
        ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'),
        ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
        ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar'),
    ))]
    tmp, inputs = ((root / name).resolve(strict=True) for name in ('tmp', 'inputs'))
    if any(path.parent != root for path in (tmp, inputs)):
        raise ValueError('Use the validation root’s own inputs and tmp')
    output = inputs / ARTIFACT
    if output.exists() or output.is_symlink():
        raise FileExistsError(f'Existing sidecar must not be overwritten: {output}')
    java, javac, javap = ((java_home / 'bin' / f'{tool}.exe').resolve(strict=True) for tool in ('java', 'javac', 'javap'))
    with TemporaryDirectory(prefix='rb-beecon-gpu-build-', dir=tmp) as slot:
        path = Path(slot).resolve(strict=True)
        home, classes = (path / name for name in ('home', 'classes'))
        home.mkdir()
        classes.mkdir()
        local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(path))
        local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'CLASSPATH', '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', *local}}
        env.update(local)

        def run(*command):
            process = subprocess.run(list(map(str, command)), capture_output=True, timeout=45, cwd=path, env=env)
            text = (process.stdout + process.stderr).decode('utf-8', errors='replace')
            if process.returncode != 0:
                raise ValueError(f'{command[0]} exit {process.returncode}:\n{text}')
            return text

        def classpath(paths):
            return os.pathsep.join(map(str, paths))

        jvm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={path}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
        if 'version "1.8.' not in run(java, *jvm, '-version'):
            raise ValueError('Use Java 8')
        run(javac, *['-J' + flag for flag in jvm], '-encoding', 'UTF-8', '-proc:none', '-cp', classpath(cp),
            '-d', classes, HERE / 'java/BeeconGpuProbe.java')
        raw, remapped, durable = (path / name for name in ('mcp.jar', 'mapped.jar', ARTIFACT))
        archive(raw, {ENTRY: (classes / ENTRY).read_bytes()})
        run(java, *jvm, '-cp', classpath([special, *cp]), 'net.md_5.specialsource.SpecialSource', '--live',
            '-i', raw, '-o', remapped, '-m', mapping)
        with ZipFile(remapped) as jar:
            code = jar.read(ENTRY)
        archive(durable, {ENTRY: code, MANIFEST: b'Manifest-Version: 1.0\r\n\r\n'})
        dump = run(javap, *['-J' + flag for flag in jvm], '-p', '-c', '-cp', durable, CLASS)
        for required in ('func_71371_a', 'func_176203_a', 'func_176201_c', 'func_180501_a', 'func_152344_a',
                         'TileEntityRendererDispatcher.func_192854_a:',
                         'OpenGlHelper.func_', 'GL11.glReadPixels:', 'IFluidHandler.fill:'):
            if required not in dump:
                raise ValueError(f'SRG probe missing expected site: {required}')
        os.link(durable, output)  # same volume, publish the complete file without overwriting
    print(f'{sha256(output.read_bytes()).hexdigest()}  {output}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--java-home', type=Path, default=Path('D:/java8'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    args = parser.parse_args()
    try:
        build(args.java_home, args.gradle_home.resolve(strict=True), args.validation_root)
    except (ValueError, OSError, subprocess.SubprocessError) as e:
        parser.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    main()
