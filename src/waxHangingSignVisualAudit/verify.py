"""Offline red/green of the scoped colored-glow rule, with the genuine FFD SRG draw routine."""
import argparse
from hashlib import file_digest, sha256
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
V = REPO.parents[1] / 'work/forge-validation'
MODERN = V / 'colony-controller-ui/source-rebuild-26.3'
JOB = V / 'wax-hanging-sign-visual'
RENDER = 'com.teamresourceful.resourcefulbees.client.RenderWaxedHangingSign'
REFERENCE = 'net.minecraft.client.renderer.blockentity.AbstractSignRenderer'
FFD = 'xy177.farmersfuturedelight'
SOURCE = Path('src/main/java/' + RENDER.replace('.', '/') + '.java')
OLD_COMMIT = 'd1e8c7eb'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
PINNED = {
    'legacy': (V / 'inputs/resourcefulbees-1.12.2-r59-965dcd5c.jar',
               '965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2'),
    'ffd': (V / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436'
            / 'farmers-future-delight-1637097-9983436.jar',
            '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'),
    'reference': (MODERN / 'nfrt/artifacts/minecraft_26.3_client.jar',
                  '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d'),
    'reference_sources': (MODERN / 'build/moddev/artifacts/minecraft-patched-26.3.0.46-beta-sources.jar',
                          'cc0d8c6d0fe091ae62b9be96ac0a4b9bb826f65c4b879590c6c1859af42ef004'),
    'mod': (MODERN / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
            'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'),
}
ART = ('textures/block/waxed_hanging_sign.png', 'textures/gui/hanging_signs/waxed.png',
       'textures/item/waxed_hanging_sign.png')


def need(ok, detail):
    if not ok:
        raise ValueError(detail)


def body(source, signature):
    prefix = '    ' + signature
    need(source.count(prefix) == 1, f'Unexpected source method: {signature}')
    # At class indentation only; internal if/try braces have deeper indentation.
    return source[source.index(prefix):].split('\n    }', 1)[0] + '\n    }'


def forge_decision(source):
    match = re.search(r'(?m)^        ((?:Minecraft mc = Minecraft\.getMinecraft\(\);\n        )?Entity camera = [^;]+;'
                      r'\n        boolean outline = [^;]+;)', source)
    need(match is not None, 'Could not isolate the exact production outline assignment')
    return match[1]


def method(disassembly, name):
    match = re.search(rf'(?ms)^  (?:public|private|protected) [^\n]* {re.escape(name)}\([^\n]*;\n'
                      r'(.*?)(?=^  \S|\Z)', disassembly)
    need(match is not None, f'Expected bytecode method: {name}')
    return match[1]


def all_tokens(text, tokens, detail):
    need(all(token in text for token in tokens), detail)


def run(a):
    validation = V.resolve(strict=True)
    out = a.out_dir.resolve()
    need(JOB.resolve() == validation / JOB.name and out.is_relative_to(JOB) and out != JOB and not out.exists(),
         f'Use a fresh bounded output directory strictly under {JOB}')
    jars = {}
    for name, (p, expected) in PINNED.items():
        with p.open('rb') as stream:
            actual = file_digest(stream, 'sha256').hexdigest()
        need(actual == expected, f'Mismatched pinned input: {p}: {actual}')
        jars[name] = p
    with ZipFile(jars['legacy']) as port, ZipFile(jars['mod']) as donor:
        for name in ART:
            asset = 'assets/resourcefulbees/' + name
            original = donor.read(asset)
            need(port.namelist().count(asset) == donor.namelist().count(asset) == 1 and port.read(asset) == original,
                 f'Original hanging sign asset changed: {asset}')
            print(f'original_asset {sha256(original).hexdigest()} {asset}')
    with ZipFile(jars['reference_sources']) as source_jar:
        modern = source_jar.read(REFERENCE.replace('.', '/') + '.java').decode('utf-8')
    all_tokens(modern, ('OUTLINE_RENDER_DISTANCE = Mth.square(16)', 'textColor == DyeColor.BLACK.getTextColor() || state.drawOutline',
                        'lightVal = 15728880', 'drawOutline = false;', 'drawOutline ? darkColor : 0', 'ARGB.scaleRGB(color, 0.4F)'),
               'Fixed modern draw/light/outline contract changed')

    cache = a.gradle_home.resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED
              / f'forge-{MAPPED}.jar').resolve(strict=True)
    tools = (a.java_home.resolve(strict=True) / 'bin')
    out.mkdir(parents=True)
    temp, home, real_classes, replay_classes = (out / n for n in ('tmp', 'home', 'candidate-classes', 'replay-classes'))
    for p in (temp, home, real_classes, replay_classes):
        p.mkdir()
    redirected = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *redirected}} | redirected
    jvm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8', '-Duser.language=en']

    def cmd(*argv):
        result = subprocess.run(list(map(str, argv)), cwd=out, env=env, capture_output=True, stdin=subprocess.DEVNULL,
                                timeout=35, encoding='utf-8', errors='replace')
        need(result.returncode == 0, f'{argv[0]} exited {result.returncode}:\n{result.stderr}\n{result.stdout}')
        return result.stdout, result.stderr

    def disasm(cp, cls):
        return cmd(tools / 'javap.exe', *[f'-J{f}' for f in jvm], '-p', '-c', '-classpath', cp, cls)[0]

    need('version "1.8.0_202"' in cmd(tools / 'java.exe', *jvm, '-version')[1], 'Use Java 8u202')
    old_dump = method(disasm(jars['legacy'], RENDER), 'drawSide')
    gate = old_dump.split('Minecraft.func_71410_x:', 1)[1].split('istore        8', 1)[0]
    opcodes = re.findall(r'(?m)^\s*\d+:\s*(\w+)', gate)
    need(opcodes == ('invokevirtual astore iload ifeq aload ifnull aload aload_1 invokevirtual '
                     'invokevirtual ldc2_w dcmpg ifge iconst_1 goto iconst_0').split(),
         'R59 bytecode is not the production color-and-distance-only branch')
    all_tokens(old_dump, ('Entity.func_174831_c:', 'double 256.0d', 'SignTextRendering.draw:', 'float 240.0f'),
               'Sealed R59 does not feed that branch into the FFD glow draw')
    stock_ref = disasm(jars['reference'], REFERENCE)
    modern_gate = method(stock_ref, 'isOutlineVisible')
    all_tokens(modern_gate, ('isFirstPerson:', 'LocalPlayer.isScoping:', 'distanceToSqr:', 'OUTLINE_RENDER_DISTANCE:I'),
               'Official client lost either the scoping path or the distance path')
    all_tokens(stock_ref, ('int 15728880', 'Mth.square:'), 'Official client modern light/range constants not found')
    ffd_native = disasm(jars['ffd'], FFD + '.client.ClientEventHandler')
    all_tokens(method(ffd_native, 'isUsingSpyglass'), ('func_184587_cr:', 'func_184607_cu:', 'func_190926_b:', 'FFDItems.SPYGLASS:'),
               'FFD does not expose a real active-use spyglass path')
    all_tokens(ffd_native, ('GameSettings.field_74320_O:', 'FOVUpdateEvent.setNewfov:'), 'FFD does not gate the scope by first person')
    all_tokens(method(disasm(jars['ffd'], FFD + '.common.item.ItemSpyglass'), 'func_77659_a'), ('func_184598_c:',),
               'FFD spyglass does not enter the native active-hand state')

    legacy = cmd('git', '--no-optional-locks', '-C', REPO, 'show', f'{OLD_COMMIT}:{SOURCE.as_posix()}')[0]
    old = forge_decision(legacy)
    need(' '.join(old.split()) == 'Entity camera = Minecraft.getMinecraft().getRenderViewEntity(); '
         'boolean outline = color == 0 || camera != null && camera.getDistanceSqToCenter(sign.getPos()) < 256D;',
         'Pinned Forge source and stock bytecode disagree')
    target = out / SOURCE
    target.parent.mkdir(parents=True)
    target.write_text(legacy, encoding='utf-8', newline='\n')
    # One Java file in the isolated replay job, not the checkout or a second worktree.
    cmd('git', '--no-optional-locks', 'apply', '--no-index', '--unidiff-zero', '--', HERE / 'scoped-outline.patch')
    patched = target.read_text(encoding='utf-8')
    javac = [tools / 'javac.exe', *[f'-J{f}' for f in jvm], '-proc:none', '-encoding', 'UTF-8']
    cmd(*javac, '-cp', os.pathsep.join(map(str, (mapped, jars['legacy'], jars['ffd']))), '-d', real_classes, target)
    real = disasm(real_classes, RENDER)
    all_tokens(method(real, 'isFirstPersonScoping'), ('thirdPersonView:', 'isHandActive:', 'getActiveItemStack:', 'FFDItems.SPYGLASS:'),
               'Candidate does not use the published FFD first-person active-item guard')
    all_tokens(method(real, 'drawSide'), ('isFirstPersonScoping:', 'SignTextRendering.draw:'),
               'Candidate did not wire the corrected flag into the real renderer')

    replay = (HERE / 'replay/OutlineReplay.java.in').read_text(encoding='utf-8')
    for marker, text in {
        'MODERN_METHOD': body(modern, 'private static boolean isOutlineVisible(').lstrip(),
        'FORGE_HELPER': body(patched, 'private static boolean isFirstPersonScoping(').lstrip(),
        'FORGE_OLD': old, 'FORGE_NEW': forge_decision(patched),
    }.items():
        tag = f'/*@{marker}@*/'
        need(replay.count(tag) == 1, f'Unexpected replay marker: {marker}')
        replay = replay.replace(tag, text)
    src = out / 'OutlineReplay.java'
    src.write_text(replay, encoding='utf-8', newline='\n')
    cmd(*javac, '-cp', jars['ffd'], '-d', replay_classes, src, HERE / 'replay/net/minecraft/client/gui/FontRenderer.java')
    print('PATCH_COMPILED against cached Forge + sealed R59 + official FFD; no game initialized')
    report, _ = cmd(tools / 'java.exe', *jvm, '-cp', os.pathsep.join(map(str, (replay_classes, jars['ffd']))),
                    'net.minecraft.client.gui.OutlineReplay')
    print(report, end='')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--out-dir', type=Path, required=True)
    p.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    try:
        run(p.parse_args())
    except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError) as e:
        p.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    main()
