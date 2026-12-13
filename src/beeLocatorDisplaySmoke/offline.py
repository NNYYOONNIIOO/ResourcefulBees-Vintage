"""Replay the fixed donor / shipped R60 / current Locator camera contract without a game."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
PACKAGE = 'com.teamresourceful.resourcefulbees.client'
DONOR_SHA = 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'
R60_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
R61_SHA = 'caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86'
ROW, HUD, PREVIEW = 'locator.GuiBeeLocator$Choices', 'locator.BeeLocatorClient', 'GuiEntityPreview'
SOURCES = (PREVIEW, HUD, 'locator.GuiBeeLocator')
OLD_DRAW = 'GuiInventory.func_147046_a:'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def local_env(scratch):
    result = {k: v for k, v in os.environ.items()
              if k.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    result.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(scratch)))
    return result


def run(argv, scratch):
    result = subprocess.run(list(map(str, argv)), env=local_env(scratch), cwd=REPO,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding='utf-8', errors='replace')
    require(result.returncode == 0, f'{argv[0]} exited {result.returncode}:\n{result.stdout}')
    return result.stdout


def javap(jdk, scratch, cp, *classes):
    return run([jdk / 'bin/javap.exe', '-J-XX:-UsePerfData', f'-J-Djava.io.tmpdir={scratch}', '-p', '-c',
                '-classpath', cp, *(PACKAGE + '.' + name for name in classes)], scratch)


def body(disasm, declaration):
    lines = disasm.splitlines()
    matches = [i for i, line in enumerate(lines) if re.match(r'^  \S', line) and declaration.search(line)]
    require(len(matches) == 1, f'Expected one method {declaration.pattern}, found {len(matches)}')
    output = []
    for line in lines[matches[0] + 1:]:
        if re.match(r'^  \S', line):
            break
        if insn := re.match(r'^\s*\d+:\s+(.*)', line):
            output.append(re.sub(r'\s+', ' ', re.sub(r'#\d+', '#', insn[1])))
    return '\n'.join(output)


def op(disasm, name):
    return body(disasm, re.compile(r'\b' + re.escape(name) + r'\('))


def assets(donor, stock):
    require(hashlib.sha256(donor.read_bytes()).hexdigest() == DONOR_SHA, 'Not the fixed 26.3 donor')
    require(hashlib.sha256(stock.read_bytes()).hexdigest() == R60_SHA, 'Not the archived R60 release')
    with ZipFile(donor) as upstream, ZipFile(stock) as release:
        def models(jar):
            return {n for n in jar.namelist() if n.startswith('assets/resourcefulbees/geckolib/') and n.endswith('.json')}
        paths = models(upstream)
        require(len(paths) == 28 and paths == models(release)
                and all(upstream.read(p) == release.read(p) for p in paths), 'Unexpected GeckoLib source asset delta')
        for species in ('Coal', 'Icy'):
            path = 'defaults/default_bees/' + species + '.json'
            require(upstream.read('data/resourcefulbees/' + path) == release.read('resourcefulbees-port/' + path),
                    f'Unexpected {species} definition delta')


def donor_contract(text):
    row, hud, geom = (op(text, method) for method in ('extractContent', 'render', 'renderEntity'))
    require(re.search(r'iconst_2\niadd\niload 8\niconst_2\niadd\nbipush 30\nbipush 30\nldc # // float -135\.0f\n'
                      r'ldc # // float 0\.5f\ninvokestatic .*ClientRenderUtils.renderEntity:', row), 'Fixed donor row camera')
    require(re.search(r'iconst_5\niconst_5\nbipush 35\nbipush 40\nldc # // float -135\.0f\n'
                      r'ldc # // float 0\.75f\ninvokestatic .*ClientRenderUtils.renderEntity:', hud), 'Fixed donor HUD camera')
    require('BeeLocatorEntry."<init>":' in op(text, 'lambda$updateEntries$1')
            and 'ClientRenderUtils.preparePreviewEntity:' in op(text, 'lambda$updateEntries$1'),
            'Fixed donor chooser entry/prepare route')
    require('VanillaGuiLayers.HOTBAR:' in op(text, 'registerGuiLayers') and 'BeeLocatorOverlay.INSTANCE:' in text,
            'Fixed donor native HUD layer')
    require('java/lang/Math.min:(II)I' in geom and 'java/lang/Math.max:(FF)F' in geom, 'Fixed donor viewport fit')


def callers(classes):
    row = body(classes[ROW], re.compile(r'\b(?:drawSlot|func_192637_a)\('))
    return row, op(classes[HUD], 'overlay')


def camera_failures(classes):
    row, hud = callers(classes)
    return [name for name, method, callee in (('chooser row', row, 'drawLocatorChoice'), ('bound HUD', hud, 'drawLocatorHud'))
            if f'GuiEntityPreview.{callee}:' not in method]


def candidate_contract(classes, stock):
    require(not camera_failures(classes), 'Locator camera callsite regression: ' + ', '.join(camera_failures(classes)))
    row, hud = callers(classes)
    require(re.search(r'iload_2\niconst_2\niadd\niload_3\niconst_2\niadd\naload_0\ngetfield .*Field (?:top|field_148153_b):I\n'
                      r'aload_0\ngetfield .*Field (?:bottom|field_148154_c):I', row), 'Row anchor or live scroll bounds')
    require('Map.computeIfAbsent:' in row and 'RenderGameOverlayEvent$ElementType.ALL:' in hud
            and 'LocatorBinding.read:' in hud, 'Real chooser/cache or original bound-ALL trigger')
    require('EntityList.' in op(classes[HUD], 'preview') and op(classes[HUD], 'preview').count('GuiEntityPreview.prepare:') == 1,
            'Prepare on detached instance creation, not per draw')
    text = classes[PREVIEW]
    require(re.search(r'bipush 30\nbipush 30\niload_3\niload 4\naload 5\nldc # // float -135\.0f\n'
                      r'ldc # // float 0\.5f\niconst_0\ninvokestatic .*Method drawRect:', op(text, 'drawLocatorChoice')),
            'Chooser 30x30, -135, .5, no ingredient mesh fit')
    require(re.search(r'iconst_5\niconst_5\nbipush 35\nbipush 40\niconst_5\nbipush 45\naload_1\nldc # // float -135\.0f\n'
                      r'ldc # // float 0\.75f\niconst_0\ninvokestatic .*Method drawRect:', op(text, 'drawLocatorHud')),
            'HUD (5,5), 35x40, -135, .75, no ingredient mesh fit')
    rect = op(text, 'drawRect')
    require('iload_3\niload 4\ninvokestatic # // Method java/lang/Math.min:(II)I' in rect
            and re.search(r'iload_1\niload 11\niload_3\niload 12\niload 11\nisub\ninvokestatic .*Method clip:', rect)
            and re.search(r'iload_1\ni2f\niload_3\ni2f\nldc # // float 0\.5f\nfmul\nfadd.*?'
                          r'iload_2\ni2f\niload 4\ni2f\nldc # // float 0\.5f\nfmul\nfadd', rect, re.S)
            and 'RenderResourcefulBee.renderPreview:' in rect and rect.count('GL11.glPopAttrib:') == 2,
            'Fit by short side, clip only the visible interval, preserve camera and scoped immediate render')
    square = body(text, re.compile(r'^  private static void draw\('))
    require(re.search(r'iload_3\niload_3\niload_2\niload_2\niload_3\niadd\n.*?Method drawRect:', square, re.S),
            'Unchanged square delegation')
    for method in ('drawApiaryBee', 'drawBeepediaBee', 'drawBreedingBee'):
        require(op(text, method) == op(stock[PREVIEW], method), f'Out-of-scope camera changed: {method}')
    public_square = re.compile(r'^  public static void draw\(')
    require(body(text, public_square) == body(stock[PREVIEW], public_square), 'Out-of-scope ingredient camera changed')


def mapped_classpath(gradle_home, stock):
    cache = gradle_home / 'caches'
    forge_id = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
    fg = cache / 'forge_gradle'
    jars = [stock, fg / f'minecraft_user_repo/net/minecraftforge/forge/{forge_id}/forge-{forge_id}.jar',
            fg / ('deobf_dependencies/curse/maven/farmers-future-delight-1637097/'
                  '9983436_mapped_snapshot_20171003-1.12/farmers-future-delight-1637097-9983436_mapped_snapshot_20171003-1.12.jar'),
            fg / 'maven_downloader/org/lwjgl/lwjgl/lwjgl/2.9.4-nightly-20150209/lwjgl-2.9.4-nightly-20150209.jar']
    for lib, artifact in (('com.google.guava/guava', '21.0'), ('com.google.code.gson/gson', '2.8.0'),
                          ('com.google.code.findbugs/jsr305', '3.0.1'), ('io.netty/netty-all', '4.1.9.Final'),
                          ('net.minecraft/launchwrapper', '1.12')):
        matches = list((cache / f'modules-2/files-2.1/{lib}/{artifact}').glob(f'*/{lib.split("/")[1]}-{artifact}.jar'))
        require(len(matches) == 1, f'Missing/ambiguous mapped compile dependency: {lib}/{artifact}')
        jars.extend(matches)
    jars.append(fg / 'maven_downloader/org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar')
    return os.pathsep.join(str(jar.resolve(strict=True)) for jar in jars)


def compile_java(jdk, scratch, cp, sources, dest):
    dest.mkdir(exist_ok=True)
    return run([jdk / 'bin/javac.exe', '-J-XX:-UsePerfData', '-J-Dfile.encoding=UTF-8', '-J-Duser.language=en', f'-J-Djava.io.tmpdir={scratch}', '-proc:none',
                '-encoding', 'UTF-8', '-classpath', cp, '-d', dest, *sources], scratch)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for path in ('donor', 'stock', 'jdk8', 'jdk-modern', 'gradle-home', 'scratch'):
        parser.add_argument('--' + path, type=Path, required=True)
    parser.add_argument('--candidate', type=Path, help='also check the exact archived R61 SRG jar')
    args = parser.parse_args()
    try:
        scratch = args.scratch.resolve()
        require(scratch.parent.parent.name == 'forge-validation' and scratch.parent.name == 'tmp'
                and not scratch.is_relative_to(REPO), 'Use a private work/forge-validation/tmp/<name> directory')
        scratch.mkdir(exist_ok=True)
        assets(args.donor, args.stock)
        print('PIN: fixed donor/R60 JARs, 28 identical GeckoLib JSON files and the Coal/Icy definitions')
        donor = javap(args.jdk_modern, scratch, args.donor, 'screen.locator.BeeLocatorEntry', 'screen.locator.BeeListWidget',
                      'overlay.BeeLocatorOverlay', 'ResourcefulBeesClient', 'util.ClientRenderUtils')
        donor_contract(donor)
        old = {name: javap(args.jdk8, scratch, args.stock, name) for name in (ROW, HUD, PREVIEW)}
        old_row, old_hud = callers(old)
        require(camera_failures(old) == ['chooser row', 'bound HUD'] and 'BeeLocatorClient.render:' in old_row
                and 'Method render:' in old_hud and OLD_DRAW in op(old[HUD], 'render'), 'Expected both real R60 routes to be red')
        print('RED (actual R60 release): chooser row and bound HUD both call the vanilla inventory portrait')
        cp = mapped_classpath(args.gradle_home, args.stock)
        dest = scratch / 'production-classes'
        sources = [REPO / f'src/main/java/{PACKAGE.replace(".", "/")}/{name.replace(".", "/")}.java' for name in SOURCES]
        compile_java(args.jdk8, scratch, cp, sources, dest)
        new = {name: javap(args.jdk8, scratch, dest, name) for name in (ROW, HUD, PREVIEW)}
        candidate_contract(new, old)
        (scratch / 'donor-javap.txt').write_text(donor, encoding='utf-8')
        (scratch / 'candidate-javap.txt').write_text('\n'.join(new.values()), encoding='utf-8')
        print('GREEN (Java 8 compiled production): both donor cameras, scroll-only clipping, four unchanged square callers')
        if args.candidate is not None:
            require(hashlib.sha256(args.candidate.read_bytes()).hexdigest() == R61_SHA, 'Not the archived R61 release')
            srg = {name: javap(args.jdk8, scratch, args.candidate, name) for name in (ROW, HUD, PREVIEW)}
            candidate_contract(srg, old)
            (scratch / 'r61-javap.txt').write_text('\n'.join(srg.values()), encoding='utf-8')
            print('GREEN (archived R61 SRG release): same production camera contract')
        compile_java(args.jdk8, scratch, cp, [HERE / 'BeeLocatorDisplayProbe.java'], scratch / 'probe-classes')
        print('GREEN (Java 8 compiled probe against stock R60 API): no candidate-specific callable dependency; no GL run')
    except (OSError, ValueError, KeyError, BadZipFile) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
