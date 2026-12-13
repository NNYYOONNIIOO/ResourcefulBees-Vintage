"""Run one focused zh_cn GUI probe on the existing private stock Forge slot."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


SMOKE = Path(__file__).resolve().parents[2]
STOCK = runpy.run_path(str(SMOKE / 'fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SMOKE / 'tools/runtime_slot.py'))
PROFILE = runpy.run_path(str(SMOKE.parent / 'beeRenderSmoke/forge/run-display-matrix.py'))
LAUNCHER = SMOKE / 'tools/win_private_desktop.py'
R15_SHA256 = '4e99c05f626c23d150d7857f84a9a1360f14313ebc604fcf0cbbaabfd4038715'
MODE = 'resourcefulbees.smoke.beepediaZhCn'
SHELL_MODE = 'resourcefulbees.smoke.beepediaZhCnShell'
LORE_MODE = 'resourcefulbees.smoke.beepediaZhCnLore'
TRAIT_LABELS_MODE = 'resourcefulbees.smoke.beepediaZhCnTraitLabels'
BEE_ROW_MODE = 'resourcefulbees.smoke.beepediaBeeRowInput'
BEE_ROW_MARK = '[beepedia bee-row input] '
BEECON_MODE = 'resourcefulbees.smoke.beeconZhCn'
BEECON_MARK = '[beecon zh_cn] '
BEECON_CASES = {'buckets': '彩虹蜂蜜 / 9.137 桶', 'shift-millibuckets': '彩虹蜂蜜 / 9,137 mB',
                'speed-drain': '速度 / 消耗：15.0mb/t'}
SHELL_PASS = 'Shell PASS: tabs=蜜蜂/蜂蜜/特质 sort=按名称/按标识符/按发现时间 keyboard=PASS'
JAVA = '1.8.0_202'
FORGE = STOCK['FORGE'].split('-', 1)[1]
FFD = STOCK['FFD_VERSION']
SIZE = (1024, 768)
MARK = '[beepedia zh_cn] '
CASES = {'courier': 'title=信使; ability=信使', 'sculk': 'title=幽匿; ability=幽匿',
         'rainbow': 'title=彩虹', 'catnip': 'title=猫薄荷', 'starry': 'title=星光'}
SUMMARY = (f'PASS: language=zh_cn, Forge={FORGE}, FFD={FFD}, Java={JAVA}; '
           '2 trait titles, 2 ability names, 3 honey titles')
LORE_CASES = {'abbee_bee': 'lore=蹦蹦小兔。; credit=absent-',
              'kitten_bee': 'lore=小小的猫咪蜜蜂，真可爱。; credit=Dawn_Felstar',
              'oreo_bee': 'lore=一只美味的蜜蜂。; credit=Epic_Oreo',
              'starry_bee': 'lore=去摘星星吧！; credit=Lady Lexxie'}
LORE_SUMMARY = (f'Lore PASS: language=zh_cn, Forge={FORGE}, FFD={FFD}, Java={JAVA}; '
                '4 authored lore rows and credits')
TRAIT_LABEL_CASES = {'blaze': '点燃/高温地面/接触火焰/熔岩/着火/火焰', 'creeper': '爆炸', 'desert': '仙人掌',
                     'can_swim': '溺水', 'wither': '凋零', 'ender': '传送门', 'starry': '虚空伤害', 'starry-aura': '通用伤害 V'}
TRAIT_LABEL_SUMMARY = f'Trait labels PASS: language=zh_cn, Forge={FORGE}, FFD={FFD}, Java={JAVA}; 13 dynamic labels'
BEECON_SUMMARY = f'PASS: language=zh_cn, Forge={FORGE}, FFD={FFD}, Java={JAVA}; 3 tooltips'

BEE_ROW_CASES = {
    'visible': 'left and right open distinct discovered bees; focus follows right click',
    'anonymous': 'left and right preserve the selected bee and row focus',
    'clipped': 'outside left and right preserve selection; visible strip opens and reveals the row',
    'popup': 'first right click only dismisses; next right click at the same point opens the row',
}
BEE_ROW_SUMMARY = f'PASS: language=zh_cn, Forge={FORGE}, FFD={FFD}, Java={JAVA}; 4 cases; LWJGL queue'


def sha(path):
    return STOCK['sha'](path, 'sha256')


def check_inputs(args):
    paths = {key: path.resolve(strict=True) for key, path in {
        'java': args.java, 'gradle_home': args.gradle_home, 'installer': args.installer,
        'port': args.port_jar, 'ffd': args.ffd_jar, 'probe': args.probe_jar, 'launcher': LAUNCHER,
    }.items()}
    STOCK['pinned_ffd'](paths['ffd'])
    hashes = {key: sha(path) for key, path in paths.items() if key not in {'gradle_home', 'ffd'}}
    hashes['ffd'] = STOCK['FFD_SHA256']
    if hashes['port'] != args.expected_port_sha256:
        raise ValueError(f"Wrong port SHA-256: expected {args.expected_port_sha256}, found {hashes['port']}")
    if hashes['installer'] != PROFILE['FORGE_SHA']:
        raise ValueError(f'Expected the pinned Forge {FORGE} installer')
    base = 'com/teamresourceful/resourcefulbees/'
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        book_path = base + 'smoke/BeepediaBookChecks.class'
        book = probe.read(book_path)
        if (book_path in port.namelist() or b'func_73863_a' not in port.read(base + 'client/GuiBeepedia.class')
                or MODE.encode() not in book or b'func_73863_a' not in book
                or b'func_71410_x' not in probe.read(base + 'smoke/CoalSmokeMod.class')):
            raise ValueError('Expected separate, reobfuscated port and focused Beepedia probe JARs')
        if args.localized_shell and SHELL_MODE.encode() not in book:
            raise ValueError('--localized-shell requires the updated Beepedia probe JAR')
        if args.lore and LORE_MODE.encode() not in book:
            raise ValueError('--lore requires the updated Beepedia probe JAR')
        if args.trait_labels and TRAIT_LABELS_MODE.encode() not in book:
            raise ValueError('--trait-labels requires the updated Beepedia probe JAR')
        if args.bee_row_input:
            sidebar_path = base + 'smoke/BeepediaSidebarChecks'
            if (BEE_ROW_MODE.encode() not in book
                    or b'func_146269_k' not in probe.read(sidebar_path + '$BeeRowInput.class')):
                raise ValueError('--bee-row-input requires the updated SRG Beepedia sidebar probe JAR')
        if args.beecon_tooltips:
            beecon_path = base + 'smoke/BeeconClientLocaleProbe.class'
            beecon = probe.read(beecon_path)
            if (beecon_path in port.namelist() or BEECON_MODE.encode() not in beecon or b'func_73863_a' not in beecon
                    or b'func_73863_a' not in port.read(base + 'client/GuiBeecon.class')):
                raise ValueError('Expected separate, reobfuscated port and Beecon client probe JARs')
        version = next(row['version'] for row in json.loads(port.read('mcmod.info')) if row['modid'] == 'resourcefulbees')
    return paths, hashes, version


def launch(root, paths, hashes, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port', 'resourcefulbees-port.jar'), ('ffd', STOCK['FFD_FILE']), ('probe', 'beepedia-smoke.jar')):
        staged = STOCK['stage'](paths[key], mods, name)
        if sha(staged) != hashes[key]:
            raise ValueError(f'Staged input changed: {name}')
    (profile / 'options.txt').write_text('lang:zh_cn\nguiScale:2\noverrideWidth:1024\noverrideHeight:768\n'
                                         'fullscreen:false\nfboEnable:true\nnoRealms:true\nmaxFps:30\n', encoding='utf-8')
    if proof['beecon_tooltips']:
        (profile / '.rb-beecon-zh-cn').touch(exist_ok=False)
    cp, native, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)), 'JAVA_TOOL_OPTIONS': PROFILE['OFFLINE']}
    spec = root / 'spec.json'
    if proof.get('bee_row_input'):
        mode = [f'-D{BEE_ROW_MODE}=true']
    elif proof['beecon_tooltips']:
        mode = [f'-D{BEECON_MODE}=true', '-Duser.language=en', '-Duser.country=US']
    else:
        mode = [f'-D{MODE}=true']
    command = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={native}', f'-Dorg.lwjgl.librarypath={native}', f'-Dnet.java.games.input.librarypath={native}',
               '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info',
               *mode,
               *([f'-D{SHELL_MODE}=true'] if proof['localized_shell'] else []),
               *([f'-D{LORE_MODE}=true'] if proof['lore'] else []),
               *([f'-D{TRAIT_LABELS_MODE}=true'] if proof['trait_labels'] else []),
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBBeepediaZH',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index,
               '--width', str(SIZE[0]), '--height', str(SIZE[1]), '--uuid', '60d20862b3f040feb8bfc4afaf25ae4db',
               '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
               '--versionType', 'Forge']
    STOCK['write_json'](spec, dict(executable=str(paths['java']), cwd=str(profile), args=command, environment=local))
    with (root / 'desktop.txt').open('xb') as desktop:
        proof['launch_attempted'] = True
        proof['launcher_exit'] = subprocess.run(
            [sys.executable, '-B', str(paths['launcher']), str(spec), str(root / 'client.log')],
            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
            timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def confirmed_exit(witness, launcher_exit):
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', witness, re.MULTILINE)
    pid = re.search(r'^Private child PID: ([1-9]\d*)$', witness, re.MULTILINE)
    end = re.search(r'^Private child exit: (\d+)$', witness, re.MULTILINE)
    if launcher_exit is None or not (layout and pid and end):
        return None
    code = int(end[1])
    if code == 259 or code != (launcher_exit & 0xffffffff) or layout[1].casefold() == layout[2].rsplit('\\', 1)[-1].casefold():
        return None
    return code


def read_evidence(root, proof):
    profile = root / 'client'
    log = root / 'client.log'
    sentinel = profile / 'coal-smoke-result.txt'
    beecon = proof.get('beecon_tooltips', False)
    lore = proof.get('lore', False)
    trait_labels = proof.get('trait_labels', False)
    bee_row = proof.get('bee_row_input', False)
    book_cases, book_summary = CASES, SUMMARY
    if lore:
        book_cases, book_summary = LORE_CASES, LORE_SUMMARY
    elif trait_labels:
        book_cases = {key: f'labels={value}' for key, value in TRAIT_LABEL_CASES.items()}
        book_summary = TRAIT_LABEL_SUMMARY
    mark = BEE_ROW_MARK if bee_row else BEECON_MARK if beecon else MARK
    if log.is_file():
        records = [line.split(mark, 1)[1].strip() for line in log.read_text(encoding='utf-8', errors='replace').splitlines()
                   if mark in line]
    else:
        records = []
    proof['observations'] = records
    proof['verdict'] = sentinel.read_text(encoding='utf-8').strip() if sentinel.is_file() else None
    if bee_row:
        pictures = list(sorted(profile.glob('beepedia-sidebar-input-*.png')))
        names = {f'beepedia-sidebar-input-{key}.png' for key in BEE_ROW_CASES}
    elif beecon:
        pictures = list(sorted((profile / 'screenshots').glob('beecon-zh-cn-*.png')))
        names = {f'beecon-zh-cn-{key}.png' for key in BEECON_CASES}
    else:
        pictures = list(sorted(profile.glob('beepedia-zh-cn-*.png')))
        prefix = 'beepedia-zh-cn-trait-' if trait_labels else 'beepedia-zh-cn-'
        names = {f'{prefix}{key}.png' for key in book_cases}
    crashes = list(sorted((profile / 'crash-reports').glob('*.txt')))
    want = [SHELL_PASS] if proof['localized_shell'] else []
    if bee_row:
        want.extend(f'{key}: {value}' for key, value in BEE_ROW_CASES.items())
        want.append(BEE_ROW_SUMMARY)
    elif beecon:
        want.extend(f'{key}: {value}' for key, value in BEECON_CASES.items())
        want.append(BEECON_SUMMARY)
    else:
        want.extend(f'resourcefulbees:{key} {value}' for key, value in book_cases.items())
        want.append(book_summary)
    dimensions = b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR' + struct.pack('>II', *SIZE)
    if proof['jvm_exit'] or proof['verdict'] != 'PASS' or crashes:
        proof['error'] = f"JVM exit {proof['jvm_exit']}; in-game verdict {proof['verdict']!r}; crash reports: {len(crashes)}"
    elif proof['localized_shell'] and records[:1] != [SHELL_PASS]:
        proof['error'] = 'Did not observe the localized tab, sort menu and keyboard checks'
    elif records != want:
        proof['error'] = ('Did not observe all four exact Beepedia mouse cases and the runtime version/locale summary' if bee_row
                          else 'Did not observe all three exact Beecon render-stage tooltips and the runtime version/locale summary' if beecon
                          else f'Did not observe all {len(book_cases)} exact Beepedia results and the runtime version/locale summary')
    elif {p.name for p in pictures} != names or any(p.stat().st_size <= 24 or p.read_bytes()[:24] != dimensions for p in pictures):
        proof['error'] = ('Expected all four named 1024x768 Beepedia mouse-case framebuffer screenshots' if bee_row
                          else 'Expected three 1024x768 Beecon framebuffer screenshots' if beecon
                          else f'Expected all {len(book_cases)} 1024x768 Beepedia framebuffer screenshots')
    elif (beecon or lore or trait_labels or bee_row) and len({sha(picture) for picture in pictures}) != len(names):
        proof['error'] = 'Each fixture case needs a different render'
    else:
        proof['status'] = 'PASS'
    return pictures, [p for p in (log, root / 'desktop.txt', sentinel, *crashes) if p.is_file()]


def publish(root, receipt, proof, pictures, logs):
    if pictures or logs:
        directory = receipt.with_name(receipt.stem + '-evidence')
        directory.mkdir()
        proof['evidence_directory'] = str(directory)
        for sources, key in ((pictures, 'screenshots'), (logs, 'diagnostics')):
            for source in sources:
                target = directory / source.name
                target.hardlink_to(source)  # Exited client; retain the exact bytes when the owned slot is unlinked.
                proof[key][target.name] = sha(target)
    draft = root / 'receipt.json'
    with draft.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(proof, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
        stream.flush()
        os.fsync(stream.fileno())
    receipt.hardlink_to(draft)


def run(args):
    if os.name != 'nt':
        raise ValueError('The stock private-desktop launcher requires Windows')
    scratch = args.scratch.resolve(strict=True)
    if any((p / '.git').exists() for p in (scratch, *scratch.parents)):
        raise ValueError('Use the existing validation scratch outside Git')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    evidence = receipt.with_name(receipt.stem + '-evidence')

    def check_receipt_name():
        for path in (receipt, evidence):
            if path.exists() or path.is_symlink():
                raise FileExistsError(f'Evidence already exists: {path}; choose a new --receipt-name')

    check_receipt_name()
    paths, hashes, version = check_inputs(args)
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = dict(status='FAIL', language='zh_cn', display=list(SIZE), gui_scale=2,
                 minecraft=STOCK['MINECRAFT'], forge=FORGE, java=JAVA, ffd_version=FFD, ffd_file=STOCK['FFD_FILE_ID'],
                 port_version=version, release='R15' if hashes['port'] == R15_SHA256 else 'explicitly pinned candidate',
                 port_short_sha256=hashes['port'][:12], expected_port_sha256=args.expected_port_sha256,
                 input_sha256=hashes, inputs={key: str(path) for key, path in paths.items()}, slot=str(root),
                 localized_shell=args.localized_shell, beecon_tooltips=args.beecon_tooltips, lore=args.lore,
                 trait_labels=args.trait_labels,
                 launch_attempted=False, launcher_exit=None,
                 jvm_exit=None, child_exit_confirmed=False,
                 error=None, screenshots={}, diagnostics={})
    if args.bee_row_input:
        proof['bee_row_input'] = True
    published = False
    try:
        check_receipt_name()  # Also check under the slot lock before starting the client.
        try:
            launch(root, paths, hashes, proof)
        except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        witness = (SLOT['log_tail'](root / 'desktop.txt') or '').replace('\r\n', '\n')
        proof['desktop_witness'] = witness or None
        proof['jvm_exit'] = confirmed_exit(witness, proof['launcher_exit'])
        proof['child_exit_confirmed'] = proof['jvm_exit'] is not None
        pictures, logs = [], []
        if proof['child_exit_confirmed']:
            pictures, logs = read_evidence(root, proof)
        elif proof['error'] is None:
            proof['error'] = 'Private JVM exit not confirmed'
        publish(root, receipt, proof, pictures, logs)
        published = True
    finally:
        if proof['child_exit_confirmed'] and published:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained private slot for diagnosis: {root}', file=sys.stderr)
    print(f"{proof['status']}: {receipt}")
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--expected-port-sha256', default=R15_SHA256, type=str.lower, help='defaults to the audited R15 JAR')
    parser.add_argument('--receipt-name', required=True, help='unused JSON basename under the sibling receipts directory')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--lore', action='store_true', help='only verify the four bundled bee lore lines and credits')
    mode.add_argument('--trait-labels', action='store_true', help='verify the dynamic damage, immunity, particle and aura labels')
    mode.add_argument('--bee-row-input', action='store_true', help='only verify the four sidebar bee-row mouse input cases')
    mode.add_argument('--localized-shell', action='store_true', help='also verify translated tabs and keyboard sort selection')
    mode.add_argument('--beecon-tooltips', action='store_true', help='test Beecon draw-stage tooltips instead of Beepedia')
    args = parser.parse_args()
    if not re.fullmatch(r'[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,95}\.json', args.receipt_name):
        parser.error('--receipt-name must be a simple .json basename')
    if not re.fullmatch(r'[0-9a-f]{64}', args.expected_port_sha256):
        parser.error('--expected-port-sha256 must be a 64-digit hexadecimal SHA-256')
    if args.bee_row_input and args.expected_port_sha256 == R15_SHA256:
        parser.error('--bee-row-input requires --expected-port-sha256 for the selected build')
    try:
        return run(args)
    except (BadZipFile, KeyError, StopIteration, OSError, ValueError) as error:
        parser.exit(2, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
