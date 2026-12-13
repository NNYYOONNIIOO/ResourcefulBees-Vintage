"""Audit pinned breeder screen inputs and replay native Forge QUICK_MOVE with/without the staged patch."""

import argparse
import hashlib
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
BASE = '3ea0cd52ccca212dd6732643c0bca2696e058a13'
MENU = 'src/main/java/com/teamresourceful/resourcefulbees/breeder/ContainerBreeder.java'
PATCH = HERE / 'quick-move-no-fit.patch'
CASES = HERE / 'QuickMoveCases.java'
R58 = '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7'
TEXTURE = 'assets/resourcefulbees/textures/gui/sprites/breeder/background.png'
DONOR = {
    'client/screen/BreederScreen.java': 'f2437c4f09f91954c33b1e78ac336ac90c2e52f2062fed303456c48d70fada5a',
    'common/menus/BreederMenu.java': '9e627c7a19134180a01fed4c98daafbfcc1a244b6a9f66de50f608e52f43fe12',
    'common/menus/base/AbstractModContainerMenu.java': 'b8b5e0b67cf706de4b31a7070f772420e4246b1a2fc8f9205b244f64eff6a171',
    'common/lib/constants/BreederConstants.java': 'd50a86f4be2dcc22dbd47cb5d24fda80e3a867f47d3e1a2000c3392eca568b70',
}
MODULES = '''
    com.google.code.findbugs/jsr305/3.0.2 com.google.guava/guava/21.0 com.google.code.gson/gson/2.8.0
    com.mojang/authlib/1.5.25 io.netty/netty-all/4.1.9.Final it.unimi.dsi/fastutil/7.1.0
    commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5 commons-codec/commons-codec/1.10
    org.apache.logging.log4j/log4j-api/2.15.0 org.apache.logging.log4j/log4j-core/2.15.0
    org.ow2.asm/asm-debug-all/5.2 net.minecraft/launchwrapper/1.12 net.sf.trove4j/trove4j/3.0.3
    org.apache.maven/maven-artifact/3.5.3 java3d/vecmath/1.5.2 net.sf.jopt-simple/jopt-simple/5.0.3
    org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209 org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209
'''.split()


def pin(path, expected):
    with path.open('rb') as stream:
        actual = hashlib.file_digest(stream, 'sha256').hexdigest()
    if actual != expected:
        raise ValueError(f'Wrong input SHA-256 for {path}: {actual}')


def inspect(reference, release):
    for name, digest in DONOR.items():
        pin(reference / 'src/main/java/com/teamresourceful/resourcefulbees' / name, digest)
    donor_texture = reference / 'src/main/resources' / TEXTURE
    pin(donor_texture, '68596d64d7e73f07a749ffe43d58fa4a86118e6565c6d41aa846a77d25788910')
    pin(release, R58)
    with ZipFile(release) as archive:
        if archive.read(TEXTURE) != donor_texture.read_bytes():
            raise ValueError('R58 shipped a different breeder texture')
    print('STATIC: fixed 26.3 screen/menu source pins and byte-identical R58 breeder PNG')


def run(command, cwd, env):
    completed = subprocess.run([str(arg) for arg in command], cwd=cwd, env=env, capture_output=True, timeout=60, check=False)
    if completed.returncode:
        raise ValueError(f'{command[0]} exit {completed.returncode}:\n{(completed.stdout + completed.stderr).decode("utf-8", "replace")}')
    return completed.stdout


def replay(root, cache, jdk, reference):
    release = root / 'inputs/resourcefulbees-1.12.2-r58-50ff5309.jar'
    inspect(reference, release)
    libs = cache / 'caches/forge_gradle'
    forge = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
    production = (root / 'port-build/build/classes/java/main').resolve(strict=True)
    stock = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
    entries = [production, libs / f'minecraft_user_repo/net/minecraftforge/forge/{forge}/forge-{forge}.jar',
               libs / 'minecraft_repo/versions/1.12.2/client-extra.jar']
    for module in MODULES:
        _, name, version = module.split('/')
        entries.append(stock['cached_jar'](cache, module, f'{name}-{version}.jar'))
    classpath = os.pathsep.join(str(path.resolve(strict=True)) for path in entries)
    tmp_base = (root / 'tmp').resolve(strict=True)
    if tmp_base.parent != root or tmp_base.name != 'tmp' or any((p / '.git').exists() for p in (tmp_base, *tmp_base.parents)):
        raise ValueError('Use the validation root tmp, outside Git')
    scratch = Path(tempfile.mkdtemp(dir=tmp_base, prefix='breeder-screen-quick-move-'))
    try:
        if scratch.resolve(strict=True) != scratch or scratch.parent != tmp_base:
            raise ValueError('Scratch escaped validation tmp')
        env = {k: value for k, value in os.environ.items() if k.upper() not in {
            'TEMP', 'TMP', 'TMPDIR', 'CLASSPATH', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'}}
        env.update(TEMP=str(scratch), TMP=str(scratch), TMPDIR=str(scratch))
        jvm = [f'-Djava.io.tmpdir={scratch}', '-XX:-UsePerfData', '-Dfile.encoding=UTF-8']
        disassembly = run([jdk / 'javap.exe', *(f'-J{arg}' for arg in jvm), '-c', '-classpath', release,
                           'com.teamresourceful.resourcefulbees.breeder.ContainerBreeder'], scratch, env).decode('utf-8', 'replace')
        transfer = disassembly.split(' func_82846_b(', 1)[-1].split('  public void func_75142_b(', 1)[0]
        if ' func_82846_b(' not in disassembly or transfer.count('Method func_75135_a:') != 4 or 'bipush        56' not in transfer:
            raise ValueError('Pinned release did not show both fallback merge branches')
        print('STATIC: R58 SRG quick-move has both inventory/hotbar fallback branches')
        patch_targets = run(['git', '-C', REPO, 'apply', '--numstat', PATCH], scratch, env).decode().splitlines()
        if patch_targets != [f'2\t3\t{MENU}']:
            raise ValueError('Expected a two-line replacement in only the breeder menu')
        baseline = run(['git', '-C', REPO, 'show', f'{BASE}:{MENU}'], scratch, env)
        for mode in ('baseline', 'candidate'):
            fixture = scratch / mode
            source = fixture / MENU
            source.parent.mkdir(parents=True)
            source.write_bytes(baseline)
            if mode == 'candidate':
                # Apply to only the copied file, never to the checkout or Git index.
                run(['git', 'apply', '--whitespace=error-all', PATCH], fixture, env)
            classes = fixture / 'classes'
            classes.mkdir()
            run([jdk / 'javac.exe', *(f'-J{arg}' for arg in jvm), '-proc:none', '-source', '8', '-target', '8',
                 '-encoding', 'UTF-8', '-cp', classpath, '-d', classes, source, CASES], fixture, env)
            result = run([jdk / 'java.exe', *jvm, '-Xmx640M', '-Djava.awt.headless=true', f'-Duser.home={scratch}',
                          '-cp', f'{classes}{os.pathsep}{classpath}',
                          'com.teamresourceful.resourcefulbees.breeder.QuickMoveCases', mode], fixture, env).decode('utf-8', 'replace')
            marker = f'BREEDER_QUICK_MOVE {mode} PASS (layout + 5 native QUICK_MOVE cases)'
            if marker not in result:
                raise ValueError(f'Missing {marker}:\n{result}')
            print('\n'.join(line for line in result.splitlines() if line.startswith(
                ('blocked-', 'fits-input ', 'partial-input ', 'output-extraction ', 'BREEDER_QUICK_MOVE '))))
    finally:
        if scratch.resolve(strict=True) != scratch or scratch.parent != tmp_base:
            raise ValueError(f'Refusing to delete relocated scratch {scratch}')
        shutil.rmtree(scratch)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--validation-root', type=Path, required=True)
    cli.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    cli.add_argument('--jdk-bin', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202/bin'))
    cli.add_argument('--reference', type=Path, default=Path('D:/GitHub/ResourcefulBees-26.3'))
    args = cli.parse_args()
    try:
        replay(*(arg.resolve(strict=True) for arg in (args.validation_root, args.gradle_home, args.jdk_bin, args.reference)))
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        cli.exit(1, f'FAIL: {error}\n')


if __name__ == '__main__':
    main()
