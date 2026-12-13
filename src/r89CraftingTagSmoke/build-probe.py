"""Compile/reobfuscate only the R89 QA sidecar from pinned local Forge files. Never launch it."""
import argparse
from hashlib import sha256
import os
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
FIXTURE = runpy.run_path(str(HERE / 'fixture.py'))
PACKAGE, ARTIFACT = (FIXTURE[name] for name in ('PACKAGE', 'ARTIFACT'))
JOB = HERE.parents[3] / 'work/forge-validation/tmp/r89-crafting-runner'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPED_SHA = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
# Same pinned Forge base dependencies as the R88 cold-reopen sidecar; no Port or FFD needed to link.
LIBS = (
    ('net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar', '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'),
    ('com.google.guava/guava/21.0', 'guava-21.0.jar', '972139718abc8a4893fa78cba8cf7b2c903f35c97aaf44fa3031b0669948b480'),
    ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar', 'c6221763bd79c4f1c3dc7f750b5f29a0bb38b367b81314c4f71896e340c40825'),
    ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar', 'c8c33e7e8e05496dae69cf0caac8c3092cffd937a164526e92922d2d566d0a55'),
    ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar', 'fd5ad66cdd0a496d281b26c699f4511da7c3f95083659ebb7bae22dab876581a'),
    ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar', 'c8a095123be93c59d4ac29e4a0616495b3d479ac65913cb719a81ee583e9dfcd'),
    ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar', '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f'),
)


def digest(path):
    with path.open('rb') as data:
        return hashlib_digest(data)


def hashlib_digest(data):
    result = sha256()
    for chunk in iter(lambda: data.read(1 << 20), b''):
        result.update(chunk)
    return result.hexdigest()


def pinned(path, expected):
    if digest(path) != expected:
        raise ValueError(f'Wrong fixed input SHA-256: {path}')
    return path.resolve(strict=True)


def cached_jar(cache, coord, name, expected):
    group, module, version = coord.split('/')
    direct = cache / 'forge_gradle/maven_downloader' / Path(*group.split('.'), module, version) / name
    indexed = (cache / 'modules-2/files-2.1' / coord).glob(f'*/{name}')
    for path in (direct, *sorted(indexed)):
        if path.is_file() and digest(path) == expected:
            return path.resolve(strict=True)
    raise ValueError(f'Missing pinned cached library: {coord}/{name}')


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.create_system = 0
            jar.writestr(entry, data)


def build(args):
    if not re.fullmatch(r'[a-z0-9][a-z0-9-]{0,39}', args.label):
        raise ValueError('Use a new short lowercase build label')
    out = JOB / args.label
    if JOB.parent.resolve(strict=True) != JOB.parent or JOB.resolve() != JOB or os.path.lexists(out):
        raise ValueError('Use a fresh output below the fixed validation tmp job directory')
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    mapping = pinned(args.mapping, MAPPING_SHA)
    mapped = pinned(cache / 'forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar', MAPPED_SHA)
    special, *libs = (cached_jar(cache, *lib) for lib in LIBS)
    cp = [mapped, *libs]
    java, javac = (args.java_home.resolve(strict=True) / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    temp, home, classes = (out / n for n in ('tmp', 'home', 'classes'))
    out.mkdir(parents=True, exist_ok=False)
    for path in (temp, home, classes):
        path.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *local}
    env = {k: v for k, v in os.environ.items() if k.upper() not in discard} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    run = {'env': env, 'cwd': out, 'check': True, 'timeout': 90}
    info = subprocess.run([str(java), *flags, '-version'], capture_output=True, **run)
    if b'version "1.8.0_202"' not in info.stderr or b'64-Bit' not in info.stderr:
        raise ValueError('Use the existing Java 8u202 x64 JDK')
    sources = sorted((HERE / 'java' / PACKAGE).glob('*.java'))
    subprocess.run([str(javac), *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
                    '-sourcepath', str(classes), '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), *map(str, sources)], **run)
    mcp, srg, sidecar = (out / n for n in ('probe-mcp.jar', 'probe-srg-raw.jar', ARTIFACT))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], **run)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    if not entries or any(not name.startswith(PACKAGE) or not data.startswith(bytes.fromhex('cafebabe00000034'))
                          for name, data in entries.items()):
        raise ValueError('Only private Java 8 probe classes belong in the sidecar')
    for name, markers in {
        # Integrated launch, callable server scheduling, ICommandManager.executeCommand.
        'R89CraftingTagProbe': (b'func_71371_a', b'func_175586_a', b'func_71556_a'),
        # Native matrix field and Container.slotClick (inherited by ContainerWorkbench).
        'R89Workbench': (b'field_75162_e', b'func_184996_a'),
    }.items():
        code = entries[PACKAGE + name + '.class']
        if not all(marker in code for marker in markers):
            raise ValueError(f'Missing stock SRG names in {name}')
    entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    entries.update(FIXTURE['embedded_packs']())
    archive(sidecar, entries)
    print(f'OFFLINE_SRG_BUILT {digest(sidecar)} {sidecar}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ('java-home', 'gradle-home', 'mapping'):
        parser.add_argument('--' + option, type=Path, required=True)
    parser.add_argument('--label', required=True)
    try:
        build(parser.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
