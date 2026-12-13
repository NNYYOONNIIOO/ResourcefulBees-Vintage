"""Offline only: javac + SpecialSource for the private R90 focus sidecar. No client entry point."""
import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import mkdtemp
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
ARTIFACT = 'rb-r90-focus-srg.jar'
PACKAGE = 'local/rb112/r90focus/'
R90 = '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
FFD = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
SUFFIX = 'mapped_snapshot_20171003-1.12'
FORGE = '1.12.2-14.23.5.2859_' + SUFFIX
FFD_REL = 'curse/maven/farmers-future-delight-1637097/'
FFD_NAME = 'farmers-future-delight-1637097-9983436'
DONOR_REV = '112336d1615caeea8481c1cbd20723fd9cf51e76'
DONOR_CLASS = 'local/rb112/r72/R72BeepediaLane'
DONOR_FILE = f'src/r72ParitySmoke/java/{DONOR_CLASS}.java'
# Stock cache coordinates/pins from the archived R89 workbench build, plus LWJGL 2.
LIBS = (
    ('net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar', '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'),
    ('com.google.guava/guava/21.0', 'guava-21.0.jar', '972139718abc8a4893fa78cba8cf7b2c903f35c97aaf44fa3031b0669948b480'),
    ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar', 'c6221763bd79c4f1c3dc7f750b5f29a0bb38b367b81314c4f71896e340c40825'),
    ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar', 'c8c33e7e8e05496dae69cf0caac8c3092cffd937a164526e92922d2d566d0a55'),
    ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar', 'fd5ad66cdd0a496d281b26c699f4511da7c3f95083659ebb7bae22dab876581a'),
    ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar', '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f'),
    ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar', 'c8a095123be93c59d4ac29e4a0616495b3d479ac65913cb719a81ee583e9dfcd'),
    ('org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar', '833e721817f70d1445eec13d8ce5a86e12af70efac5014356302e2bbc68b3fe2'),
)


def digest(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, content in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.create_system = 0
            jar.writestr(entry, content)


def build(args):
    validation = args.validation_root.resolve(strict=True)
    temp = validation / 'tmp'
    if temp.resolve(strict=True) != temp or not temp.is_dir():
        raise ValueError('Use the existing work/forge-validation/tmp, not a redirect')
    job = Path(mkdtemp(prefix='r90-focus-build-', dir=temp)).resolve(strict=True)
    print(f'Offline scratch: {job}', flush=True)
    home, classes = job / 'home', job / 'classes'
    home.mkdir()
    classes.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(job)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    denied = {*local, '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH'}
    env = {k: v for k, v in os.environ.items() if k.upper() not in denied} | local
    java_home = args.java_home.resolve(strict=True)
    # Absolute git argv, no project file edits, no checkout, no reading working copies of archived helpers.
    donor = job / 'R72BeepediaLane.java'
    donor.write_bytes(subprocess.run(['git', '-C', str(REPO), 'show', f'{DONOR_REV}:{DONOR_FILE}'],
                                     env=env, cwd=job, timeout=30, check=True, stdout=subprocess.PIPE).stdout)
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={job}', f'-Duser.home={home}']
    input_hashes = {}

    def pin(path, expected):
        path = path.resolve(strict=True)
        if digest(path) != expected:
            raise ValueError(f'Unexpected SHA-256; expected {expected}: {path}')
        input_hashes[str(path)] = expected
        return path

    def run(log, tool, *argv):
        pre = flags if tool == 'java' else ['-J' + f for f in flags]
        result = subprocess.run([str(java_home / 'bin' / (tool + '.exe')), *pre, *map(str, argv)],
                                env=env, cwd=job, timeout=90, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        (job / (log + '.log')).write_bytes(result.stdout)
        if result.returncode:
            raise ValueError(f'{tool} exited {result.returncode}; see {job / (log + ".log")}')
        return result.stdout.decode('utf-8', 'replace')

    cache = args.gradle_home.resolve(strict=True) / 'caches'
    fg = cache / 'forge_gradle'

    def lib(coord, name, expected):
        group, module, ver = coord.split('/')
        paths = sorted((cache / 'modules-2/files-2.1' / coord).glob(f'*/{name}'))
        paths.append(fg / 'maven_downloader' / Path(*group.split('.'), module, ver) / name)
        for path in paths:
            if path.is_file() and digest(path) == expected:
                return pin(path, expected)
        raise ValueError(f'Missing pinned library: {coord}/{name}')

    pin(java_home / 'bin/java.exe', 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47')
    for tool in ('javac.exe', 'javap.exe'):
        exe = (java_home / 'bin' / tool).resolve(strict=True)
        input_hashes[str(exe)] = digest(exe)
    version = run('java-version', 'java', '-version')
    if 'version "1.8.0_202"' not in version or '64-Bit' not in version:
        raise ValueError('Expected Java 8u202 x64')
    port = pin(REPO.parent / 'ResourcefulBees-Vintage-Forge-1.12.2-r90.jar', R90)
    pin(validation / 'inputs/maven' / FFD_REL / '9983436' / (FFD_NAME + '.jar'), FFD)
    pin(validation / 'inputs/forge-installer.jar', 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76')
    ffd_mapped = pin(fg / 'deobf_dependencies' / FFD_REL / ('9983436_' + SUFFIX) / (FFD_NAME + '_' + SUFFIX + '.jar'),
                     'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    forge = pin(fg / 'minecraft_user_repo/net/minecraftforge/forge' / FORGE / f'forge-{FORGE}.jar',
                '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    mapping = pin(validation / 'port-build/build/createMcpToSrg/output.tsrg',
                  'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    special, *libs = (lib(*item) for item in LIBS)
    classpath = os.pathsep.join(map(str, (forge, port, ffd_mapped, *libs)))
    sources = [*(HERE / 'java' / PACKAGE).glob('*.java'), donor]
    sources.sort()
    for source in sources:
        input_hashes[str(source)] = digest(source)
    run('javac', 'javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-proc:none', '-sourcepath', classes,
        '-cp', classpath, '-d', classes, *sources)
    mcp, srg, output = (job / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', ARTIFACT))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    run('remap', 'java', '-cp', os.pathsep.join((str(special), str(mcp), classpath)),
        'net.md_5.specialsource.SpecialSource', '--live', '-i', mcp, '-o', srg, '-m', mapping)
    entries = {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'}
    with ZipFile(srg) as jar:
        for entry in jar.namelist():
            if entry.endswith('.class'):
                data = jar.read(entry)
                if (not (entry.startswith(PACKAGE) or entry == DONOR_CLASS + '.class')
                        or not data.startswith(bytes.fromhex('cafebabe00000034')) or entry in entries):
                    raise ValueError(f'Unexpected class in SRG output: {entry}')
                entries[entry] = data
    archive(output, entries)
    bytecode = run('sidecar-srg-javap', 'javap', '-p', '-c', '-classpath', output,
                   *(e[:-6].replace('/', '.') for e in entries if e.endswith('.class')))
    for name in ('GuiScreen.func_146269_k', 'Minecraft.func_71371_a', 'func_187101_a', 'func_187099_a',
                 'ScreenShotHelper.func_186719_a', 'field_146292_n', 'R72BeepediaLane', 'CPacketCloseWindow'):
        if name not in bytecode:
            raise ValueError(f'Missing expected SRG boundary {name}; see sidecar-srg-javap.log')
    if re.search(r'func_73869_a|func_73864_a|func_146286_b|scrollAt|setInt:|sun/misc/Unsafe', bytecode):
        raise ValueError('Found direct GUI handlers, private scroll/focus writes or Unsafe')
    run('forge-dispatch-javap', 'javap', '-p', '-c', '-classpath', classpath,
        'net.minecraft.client.gui.GuiScreen', 'net.minecraft.client.gui.inventory.GuiContainer')
    run('lwjgl-queues-javap', 'javap', '-p', '-c', '-classpath', classpath, 'org.lwjgl.input.Keyboard', 'org.lwjgl.input.Mouse')
    client = 'com.teamresourceful.resourcefulbees.client.'
    observed = run('r90-observation-javap', 'javap', '-p', '-classpath', port,
                   *(client + c for c in ('GuiBeepedia', 'GuiColonyController', 'BeepediaScrollViewport', 'GuiColonyController$Panel')))
    for name in ('sidebarFocus', 'detailViewport', 'resultList', 'BEE_PREVIEW_FOCUS', 'focusBeePreview',
                 'selectedCourier', 'openPicker', 'int focus;', 'int offset;', 'int scroll;'):
        if name not in observed:
            raise ValueError(f'Pinned SRG production observation field/method missing: {name}')
    (job / 'build.json').write_text(json.dumps({'status': 'BUILT_SRG_NOT_LAUNCHED', 'input_sha256': input_hashes,
                                                'donor': f'{DONOR_REV}:{DONOR_FILE}', ARTIFACT: digest(output)}, indent=2) + '\n',
                                    encoding='utf-8')
    print(f'BUILT_SRG_NOT_LAUNCHED {digest(output)} {output}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    try:
        build(parser.parse_args())
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        parser.exit(1, f'{exc}\n')


if __name__ == '__main__':
    main()
