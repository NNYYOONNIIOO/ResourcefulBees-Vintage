"""Check the fixed 26.3 mouse-return bytecode and replay the exact same mapped JUnit on R62 and the working GUI."""
import argparse
import hashlib
import os
from pathlib import Path
import runpy
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
PKG = 'com/teamresourceful/resourcefulbees/client'
GUI = REPO / 'src/main/java' / PKG / 'GuiColonyController.java'
TEST = REPO / 'src/test/java' / PKG / 'ColonyControllerRouteScrollTest.java'
BASELINE = '99a74bde257fdc1566c09986864e80eafb846ba9'  # source used by R62 (68565150)


def pin(path, expected):
    with path.open('rb') as file:
        digest = hashlib.file_digest(file, 'sha256').hexdigest()
    if digest != expected:
        raise ValueError(f'Wrong SHA-256 for {path}: {digest}')
    print(f'SHA256 {digest} {path.name}', flush=True)
    return path


def code(text, signature):
    start = '\n  ' + signature + ';\n'
    if start not in text:
        raise ValueError(f'Missing method in javap: {signature}')
    return text.split(start, 1)[1].split('\n\n', 1)[0]


def requires(text, *tokens):
    for token in tokens:
        if token not in text:
            raise ValueError(f'Missing expected evidence: {token}\n{text[:2000]}')


def reference(disassemble, root):
    rebuild = root / 'colony-controller-ui/source-rebuild-26.3/build'
    rb = pin(rebuild / 'libs/resourcefulbees-2.0.1-alpha.1.jar',
             'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7')
    mc = pin(rebuild / 'moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar',
             'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c')
    olympus = pin(root / 'inputs/olympus-neoforge-26.3-1.9.5.jar',
                  'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e')
    prefix = 'earth.terrarium.olympus.client'
    dropdown = disassemble('26.3-dropdown', olympus, prefix + '.components.dropdown.DropdownBuilder')
    requires(dropdown, 'DropdownState.set:', 'Consumer.accept:', 'ContextMenu.open:', 'ContextMenu.withCloseCallback:')
    context = disassemble('26.3-context', olympus, prefix + '.ui.context.ContextMenu')
    requires(code(context, 'public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent, boolean)'),
             'isScrolling:', 'autoClose:Z', 'Method onClose:()V')
    requires(code(context, 'public void onClose()'), 'Overlay.onClose:()V')
    overlay = disassemble('26.3-overlay', olympus, prefix + '.ui.Overlay')
    requires(code(overlay, 'public void onClose()'), 'Field background:', 'Gui.setScreen:')
    gui = disassemble('26.3-gui', mc, 'net.minecraft.client.gui.Gui')
    requires(code(gui, 'public void setScreen(net.minecraft.client.gui.screens.Screen)'), 'Screen.init:(II)V')
    screen = disassemble('26.3-screen', mc, 'net.minecraft.client.gui.screens.Screen')
    requires(code(screen, 'public final void init(int, int)'), 'repositionElements:()V')
    requires(code(screen, 'protected void repositionElements()'), 'rebuildWidgets:()V')
    requires(code(screen, 'protected void rebuildWidgets()'), 'Method init:()V')
    container = disassemble('26.3-container', mc, 'net.minecraft.client.gui.screens.inventory.AbstractContainerScreen')
    controller = disassemble('26.3-controller', rb,
                             'com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen')
    for child in (container, controller):
        if '\n  protected void repositionElements();' in child:
            raise ValueError('Reference now overrides Screen.repositionElements')
    requires(code(controller, 'protected void init()'), 'createRouteDetails:')
    details = next((line.strip()[:-1] for line in controller.splitlines() if line.endswith(' createRouteDetails();')), None)
    if not details:
        raise ValueError('Missing controller details factory')
    requires(code(controller, details), 'Widgets.list:', 'Field routeDetails:')
    widgets = disassemble('26.3-widgets', olympus, prefix + '.components.Widgets')
    factory = next(line.strip()[:-1] for line in widgets.splitlines() if ' list(java.util.function.Consumer<' in line)
    requires(code(widgets, factory), 'new', 'class earth/terrarium/olympus/client/components/compound/LayoutWidget',
             'LayoutWidget."<init>"')
    print('FIXED_26_3: native mouse selection closes ContextMenu -> Screen reinit -> new route details', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--java8-bin', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202/bin'))
    parser.add_argument('--java25-bin', type=Path, default=Path('D:/java25/bin'))
    parser.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    parser.add_argument('--baseline-only', action='store_true', help='verify the fixed reference and expected red, without the working GUI')
    args = parser.parse_args()
    root = args.validation_root.resolve(strict=True)
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    tmp = root / 'tmp'
    if tmp.resolve(strict=True) != tmp or not tmp.is_dir():
        raise ValueError('Use the existing tmp under the validation root')
    job = Path(mkdtemp(dir=tmp, prefix='controller-route-scroll-')).resolve(strict=True)
    if job.parent != tmp:
        raise ValueError(f'Scratch escaped the validation tmp: {job}')
    print(f'Offline evidence: {job}', flush=True)
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(job))
    excluded = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {k: v for k, v in os.environ.items() if k.upper() not in excluded} | local | {'GIT_OPTIONAL_LOCKS': '0'}
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={job}', f'-Duser.home={job}', '-Dfile.encoding=UTF-8',
             '-Duser.language=en', '-Duser.country=US']

    def run(label, cmd, expected=0):
        result = subprocess.run(list(map(str, cmd)), cwd=job, env=env, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=45,
                                creationflags=subprocess.CREATE_NO_WINDOW)
        (job / (label + '.log')).write_bytes(result.stdout)
        if result.returncode != expected:
            raise ValueError(f'{label}: exit {result.returncode}, expected {expected}\n'
                             + result.stdout.decode('utf-8', errors='replace'))
        return result.stdout

    java8, java25 = args.java8_bin.resolve(strict=True), args.java25_bin.resolve(strict=True)
    jflags = [f'-J{flag}' for flag in flags]
    requires(run('java8', [java8 / 'java.exe', *flags, '-version']).decode(), '1.8.0_202')
    requires(run('java25', [java25 / 'java.exe', *flags, '-version']).decode(), 'version "25')

    def disassemble(label, jar, class_name):
        return run(label, [java25 / 'javap.exe', *jflags, '-c', '-p', '-cp', jar, class_name]).decode('utf-8').replace('\r\n', '\n')

    reference(disassemble, root)
    inputs = root / 'inputs'
    r62 = pin(inputs / 'resourcefulbees-1.12.2-r62-a7a1f8a8.jar',
              'a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01')
    old_gui = disassemble('r62-srg-controller', r62, PKG.replace('/', '.') + '.GuiColonyController')
    choice = [block for block in old_gui.split('\n\n') if 'lambda$openPicker$' in block
              and 'putfield' in block and 'Field selectedRoute:' in block and 'Field pendingDelete:' in block]
    if len(choice) != 1 or 'setScroll:' in choice[0]:
        raise ValueError('R62 published choice callback is not the expected no-reset control')
    pin(inputs / 'forge-installer.jar', 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76')
    pin(inputs / 'maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar',
        '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')

    # Read cache coordinates only; never execute the previous focus audit or Gradle.
    data = runpy.run_path(str(HERE.parent / 'tab-focus/verify-offline.py'))
    mapping = data['MAPPING']
    fg = cache / 'forge_gradle'
    forge = f'1.12.2-14.23.5.2859_{mapping}'
    ffd = fg / 'deobf_dependencies/curse/maven/farmers-future-delight-1637097' / f'9983436_{mapping}'
    ffd = pin(ffd / f'farmers-future-delight-1637097-9983436_{mapping}.jar',
              'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7')
    mapped = pin(fg / 'minecraft_user_repo/net/minecraftforge/forge' / forge / f'forge-{forge}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    prod = root / 'port-build/build'
    libs = [prod / 'classes/java/main', prod / 'resources/main', mapped, ffd,
            fg / 'minecraft_repo/versions/1.12.2/client-extra.jar']
    for coordinate in data['MODULES']:
        jars = list((cache / 'modules-2/files-2.1' / coordinate).glob('*/*.jar'))
        if len(jars) != 1:
            raise ValueError(f'Expected exactly one cached JAR for {coordinate}: {jars}')
        libs.extend(jars)
    for path in libs:
        if not path.exists():
            raise ValueError(f'Need cached mapped build input: {path}')

    def javac(label, source, out):
        out.mkdir()
        run(label, [java8 / 'javac.exe', *jflags, '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, libs)), '-d', out, source])

    old = run('r62-source', ['git', '-C', REPO, 'cat-file', 'blob', BASELINE])
    if hashlib.sha1(f'blob {len(old)}\0'.encode() + old).hexdigest() != BASELINE:
        raise ValueError('Wrong R62 source blob')
    test = job / 'test'
    javac('test-javac', TEST, test)
    cases = [('baseline', old, 1)]
    if not args.baseline_only:
        cases.append(('candidate', GUI.read_bytes(), 0))
    for label, source, expected in cases:
        print(f'{label} source SHA256 {hashlib.sha256(source).hexdigest()}', flush=True)
        source_dir = job / (label + '-src')
        source_dir.mkdir()
        gui = source_dir / GUI.name
        gui.write_bytes(source)
        classes = job / label
        javac(label + '-javac', gui, classes)
        text = run(label, [java8 / 'java.exe', *flags, '-Djava.awt.headless=true', f'-Dio.netty.native.workdir={job}',
                           '-cp', os.pathsep.join(map(str, [classes, test, *libs])), 'org.junit.runner.JUnitCore',
                           PKG.replace('/', '.') + '.' + TEST.stem], expected).decode('utf-8', errors='replace')
        modes = [('512x384', 29), ('427x240', 67)]
        if label == 'baseline':
            requires(text, 'Tests run: 8,  Failures: 4')
            for size, offset in modes:
                for reordered in ('false', 'true'):
                    requires(text, f'{size} reordered={reordered} old={offset} UUID=00000000-0000-0000-0000-000000000007 '
                                   f'new detail scroll expected:<0> but was:<{offset}>')
            print('R62 expected red: 4 selection failures (29 / 67 px retained); 4 no-change controls passed', flush=True)
        else:
            requires(text, 'OK (8 tests)')
            for size, offset in modes:
                for reordered in ('false', 'true'):
                    requires(text, f'ROUTE_SCROLL {size} reordered={reordered} {offset}->0 header/status/priority/endpoints=visible')
            for line in text.splitlines():
                if 'ROUTE_SCROLL' in line:
                    print(line.lstrip('.'), flush=True)
            print('CONTROLLER_ROUTE_SCROLL_OFFLINE PASS (mapped JUnit 8/8; no game launch)', flush=True)


if __name__ == '__main__':
    main()
