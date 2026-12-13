"""Replay the fixed 26.3 controller and red/green mapped Forge GUI; no game or Gradle."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import runpy
import subprocess
from tempfile import mkdtemp
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
GUI = REPO / 'src/main/java/com/teamresourceful/resourcefulbees/client/GuiColonyController.java'
BASELINE = '1ce2b1899fa4f496c60c8b2310f52d942bb4cf5d'
ROUTE_BASELINE = '00851c6ea8cec5705b363b3ab101abb9fbac8c19'
COURIER_BASELINE = '9ce023ddb6c5aa15b858855c6ae220a9de09298e'  # GUI at 89acdb1d (R88)
TEST = 'com.teamresourceful.resourcefulbees.client.ColonyControllerVerticalFocusTest'


def pin(path, expected):
    with path.open('rb') as f:
        actual = hashlib.file_digest(f, 'sha256').hexdigest()
    if actual != expected:
        raise ValueError(f'Hash mismatch: {path} ({actual})')
    return path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--java8-bin', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202/bin'))
    parser.add_argument('--java25-bin', type=Path, default=Path('D:/java25/bin'))
    parser.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    cases = parser.add_mutually_exclusive_group()
    cases.add_argument('--route-boundaries', action='store_true', help='only check the populated route page boundaries')
    cases.add_argument('--courier-arrows', action='store_true', help='only check populated Couriers vertical navigation')
    args = parser.parse_args()
    validation = args.validation_root.resolve(strict=True)
    java8, java25 = args.java8_bin.resolve(strict=True), args.java25_bin.resolve(strict=True)
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    tmp = validation / 'tmp'
    if tmp.resolve(strict=True) != tmp or not tmp.is_dir():
        raise ValueError('Use the validation root\'s own tmp directory')
    job = Path(mkdtemp(dir=tmp, prefix='controller-vertical-focus-')).resolve(strict=True)
    if job.parent != tmp:
        raise ValueError('Scratch escaped the validation tmp directory')
    print(f'Offline evidence: {job}', flush=True)
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(job))
    denied = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {k: v for k, v in os.environ.items() if k.upper() not in denied} | local | {'GIT_OPTIONAL_LOCKS': '0'}
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={job}', f'-Duser.home={job}', '-Dfile.encoding=UTF-8',
             '-Duser.language=en', '-Duser.country=US']

    def run(label, cmd, expected=0):
        result = subprocess.run(list(map(str, cmd)), cwd=job, env=env, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=45,
                                creationflags=subprocess.CREATE_NO_WINDOW)
        (job / (label + '.log')).write_bytes(result.stdout)
        text = result.stdout.decode('utf-8', errors='replace')
        if result.returncode != expected:
            raise ValueError(f'{label}: exit {result.returncode}, expected {expected}\n{text}')
        return text

    def javac(java, label, cp, out, source):
        out.mkdir()
        run(label, [java / 'javac.exe', *(f'-J{flag}' for flag in flags), '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', out, source])

    if '1.8.0_202' not in run('java8', [java8 / 'java.exe', *flags, '-version']):
        raise ValueError('Use pinned Java 8u202')
    if 'version "25' not in run('java25', [java25 / 'java.exe', *flags, '-version']):
        raise ValueError('The fixed 26.3 witness uses Java 25')
    inputs = validation / 'inputs'
    pin(inputs / 'forge-installer.jar', 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76')
    pin(inputs / 'maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar',
        '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')
    if not (args.route_boundaries or args.courier_arrows):
        r60 = pin(inputs / 'resourcefulbees-1.12.2-r60-48e333dd.jar',
                  '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c')
        run('r60-srg-gui', [java8 / 'javap.exe', *(f'-J{flag}' for flag in flags), '-p', '-c', '-cp', r60,
                            'com.teamresourceful.resourcefulbees.client.GuiColonyController'])

    rebuild = validation / 'colony-controller-ui/source-rebuild-26.3'
    modern = [pin(rebuild / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
                  'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'),
              pin(rebuild / 'build/moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar',
                  'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'),
              pin(inputs / 'olympus-neoforge-26.3-1.9.5.jar',
                  'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e')]
    pinned_names = {p.name for p in modern}
    manifest = json.loads((rebuild / 'controller-client-ready.json').read_bytes())
    modern.extend(p for p in map(Path, manifest['classpath']) if p.suffix == '.jar' and p.name not in pinned_names)
    ref = job / 'reference'
    javac(java25, 'reference-javac', modern, ref, HERE / 'ReferenceVerticalFocus.java')
    reference_args = ['--route-boundaries'] if args.route_boundaries else ['--courier-arrows'] if args.courier_arrows else []
    output = run('reference', [java25 / 'java.exe', *flags, '-Djava.awt.headless=true',
                               '--sun-misc-unsafe-memory-access=allow', '-cp', os.pathsep.join(map(str, [ref, *modern])),
                               'ReferenceVerticalFocus', *reference_args])
    sizes = ('512x384', '427x240')
    if args.route_boundaries:
        rows = [line for line in output.splitlines() if line.startswith('ROUTE_BOUNDARY_REFERENCE ')]
        expected = [f'ROUTE_BOUNDARY_REFERENCE {size} edge={edge} focus=retained next=inventory-close'
                    for size in sizes for edge in ('tab-0', 'tab-1', 'tab-2', 'tab-3', 'bottom')]
    elif args.courier_arrows:
        rows = [line for line in output.splitlines() if line.startswith('COURIER_ARROW_REFERENCE ')]
        expected = [f'COURIER_ARROW_REFERENCE {size} manual={manual} cases={cases}'
                    for size in sizes for manual, cases in (('false', 24), ('true', 28))]
    else:
        rows = [line for line in output.splitlines() if line.startswith('REFERENCE ')]
        expected = [f'REFERENCE {size} page={page} focus=retained up+down next=inventory-close'
                    for size in sizes for page in ('OVERVIEW', 'ROUTES', 'COURIERS', 'UPGRADES')]
    if rows != expected:
        raise ValueError(f'Unexpected reference cases:\n{output}')
    print('\n'.join(rows), flush=True)

    # Reuse the older horizontal witness's cache coordinates without running its suite.
    data = runpy.run_path(str(HERE.parent / 'tab-focus/verify-offline.py'))
    mapping = data['MAPPING']
    forge = f'1.12.2-14.23.5.2859_{mapping}'
    fg = cache / 'forge_gradle'
    ffd_dir = fg / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / f'9983436_{mapping}'
    ffd = pin(ffd_dir / f'farmers-future-delight-1637097-9983436_{mapping}.jar',
              'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    prod = validation / 'port-build/build'
    mapped = pin(fg / 'minecraft_user_repo/net/minecraftforge/forge' / forge / f'forge-{forge}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    libs = [prod / 'classes/java/main', prod / 'resources/main', mapped, ffd,
            fg / 'minecraft_repo/versions/1.12.2/client-extra.jar']
    lib_root = cache / 'modules-2/files-2.1'
    for coordinate in data['MODULES']:
        choices = list((lib_root / coordinate).glob('*/*.jar'))
        if len(choices) != 1:
            raise ValueError(f'Expected one cache match for {coordinate}: {choices}')
        libs.extend(choices)
    native_zip = (lib_root / 'org.lwjgl.lwjgl/lwjgl-platform/2.9.4-nightly-20150209/b84d5102b9dbfabfeb5e43c7e2828d98a7fc80e0'
                  / 'lwjgl-platform-2.9.4-nightly-20150209-natives-windows.jar')
    native = job / 'native'
    native.mkdir()
    with ZipFile(pin(native_zip, 'f2e1f2c6bd7511a7504f389b8b716f5d8dc2fdc71e29c89b52644314cf0a228e')) as source:
        (native / 'lwjgl64.dll').write_bytes(source.read('lwjgl64.dll'))  # Modifier state only; no window/audio.
    if args.route_boundaries:
        baseline, suite, verdict = ROUTE_BASELINE, TEST + '$RouteBoundaries', 'CONTROLLER_ROUTE_BOUNDARIES_OFFLINE'
    elif args.courier_arrows:
        baseline, suite, verdict = COURIER_BASELINE, TEST + '$CourierArrows', 'CONTROLLER_COURIER_ARROWS_OFFLINE'
    else:
        baseline, suite, verdict = BASELINE, TEST, 'CONTROLLER_VERTICAL_FOCUS_OFFLINE'
    old = subprocess.check_output(['git', '-C', str(REPO), 'cat-file', 'blob', baseline], cwd=job, env=env, timeout=15)
    if hashlib.sha1(f'blob {len(old)}\0'.encode() + old).hexdigest() != baseline:
        raise ValueError('Wrong baseline source')
    candidate = GUI.read_bytes()
    print(f'Candidate source SHA256 {hashlib.sha256(candidate).hexdigest()}', flush=True)
    test = job / 'test'
    javac(java8, 'test-javac', libs, test, HERE / 'ColonyControllerVerticalFocusTest.java')
    for label, content, code in (('baseline', old, 1), ('candidate', candidate, 0)):
        scratch_src = job / (label + '-source')
        scratch_src.mkdir()
        gui = scratch_src / GUI.name
        gui.write_bytes(content)
        out = job / label
        javac(java8, label + '-javac', libs, out, gui)
        log = run(label, [java8 / 'java.exe', *flags, '-Djava.awt.headless=true', f'-Djava.library.path={native}',
                          f'-Dorg.lwjgl.librarypath={native}', f'-Dio.netty.native.workdir={job}',
                          '-cp', os.pathsep.join(map(str, [out, test, *libs])), 'org.junit.runner.JUnitCore', suite], code)
        if args.courier_arrows:
            rows = [line.lstrip('.') for line in log.splitlines() if 'COURIER_ARROW_MAPPED ' in line]
            counts = (9, 12, 14) if label == 'baseline' else (0, 0, 0)
            expected = [f'COURIER_ARROW_MAPPED {size} manual={manual} default-wrong={counts[0]} rebound-wrong={rebound}'
                        for size in sizes for manual, rebound in (('false', counts[1]), ('true', counts[2]))]
            if rows != expected or (label == 'baseline' and not all(marker in log for marker in (
                    'Tests run: 1,  Failures: 1', 'expected:<0> but was:<88>',
                    'page=2 DOWN manual=false start=2 rebound=0 focus=3 closes=0',
                    'page=2 DOWN manual=true start=14 rebound=1 focus=0 closes=0'))) or (
                    label == 'candidate' and 'OK (1 test)' not in log):
                raise ValueError(f'Unexpected courier arrows {label}:\n{log}')
            print('\n'.join(rows), flush=True)
            continue
        if args.route_boundaries:
            if label == 'baseline':
                wraps = [('UP', 0, 9), ('UP', 1, 0), ('UP', 2, 1), ('UP', 3, 2), ('DOWN', 9, 0)]
                if ('Tests run: 1,  Failures: 1' not in log or 'expected:<0> but was:<20>' not in log
                        or not all(f'{size} page=1 {arrow} start={start} rebound={rebound} focus={focus} closes=0' in log
                                   for size in sizes for arrow, start, focus in wraps for rebound in ('false', 'true'))):
                    raise ValueError(f'Wrong populated-route red controls:\n{log}')
                print('Mapped pre-fix GUI: all ten populated-route boundary cases failed as expected', flush=True)
            elif 'OK (1 test)' not in log:
                raise ValueError(f'Incomplete populated-route candidate:\n{log}')
            else:
                print('Mapped working GUI: all ten populated-route boundary cases passed', flush=True)
            continue
        if label == 'baseline':
            if (not all(marker in log for marker in ('Tests run: 4,  Failures: 2',
                    'verticalArrowsRetainTheFocusedTabWithNoActionableBody',
                    'verticalHeaderArrowPreservesNativeInventoryCloseBinding',
                    '512x384 page=0 UP got=3', '512x384 page=0 DOWN close=0 focus=1'))
                    or log.count('expected:<0> but was:<16>') != 2):
                raise ValueError(f'Wrong red controls:\n{log}')
            print('Mapped R60 source: both intended failures (16 focus + 16 close cases); controls passed', flush=True)
        elif 'OK (4 tests)' not in log:
            raise ValueError(f'Incomplete candidate:\n{log}')
        else:
            print('Mapped working source: 4/4 tests passed', flush=True)
    print(f'{verdict} PASS', flush=True)


if __name__ == '__main__':
    main()
