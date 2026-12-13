"""Open the actual 1.12.2 controller on an unused, private Windows desktop and record the verdict."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE.parent / 'smoke/tools/runtime_slot.py'))
FORGE_SHA256 = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
OLYMPUS_SHA256 = 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e'
PORT = 'com/teamresourceful/resourcefulbees/client/'
SPRITES = ('buttons/normal', 'buttons/hovered', 'icons/chevron_up', 'icons/chevron_down', 'lists/background',
           'lists/entry/normal', 'lists/entry/hovered', 'lists/scroll/bar', 'lists/scroll/thumb')
SCREENSHOTS = {
    '01-overview-empty.png', '02-routes-empty.png', '03-couriers-empty.png', '04-courier-automatic.png',
    '05-routes-unscrolled.png', '06-route-dropdown-scrolled.png', '07-route-actions-scrolled.png',
    '08-route-confirmation.png', '09-manual-preferred-route-dropdown.png', '10-courier-manual-synced.png',
    '11-upgrades-before.png', '12-upgrades-synced.png', '13-reopened-overview.png',
}
CHOOSER_SCREENSHOT = '14-route-type-chooser.png'
LANGUAGE_PROPERTY = 'resourcefulbees.smoke.colonyGuiLanguage'
REOPENED_PROPERTY = 'resourcefulbees.smoke.colonyGuiReopenedOnly'
REOPENED_SCREENSHOT = '13-reopened-overview.png'
REOPENED_VERDICT = ' 13 only; seeded post-route state; upgrade synchronized; controller reopened and rendered'
CONTINUATION_PROPERTY = 'resourcefulbees.smoke.colonyGuiContinuation'
CONTINUATION_VERDICT = ' 06-10,12-13 only; live controller actions and synchronized reopen witnessed'
OFFHAND_PROPERTY = 'resourcefulbees.smoke.colonyGuiOffhandSwap'
OFFHAND_VERDICT = ' offhand swap only; hidden tab refused; install and recovery synced; locked tier intact'
OFFHAND_ACTION_SCHEMA = 'rb-colony-controller-offhand-actions-v1'
OFFHAND_ACTIONS = (
    (4, 'offhand_hidden_refused', None),
    (6, 'offhand_install', None),
    (8, 'offhand_locked_refused', None),
    (10, 'offhand_recover', None),
)
OVERFLOW_PROPERTY = 'resourcefulbees.smoke.colonyGuiOffhandOverflow'
OVERFLOW_VERDICT = ' offhand overflow only; locked and vetoed swaps untouched; one tagged native drop'
OVERFLOW_SCHEMA = 'rb-colony-controller-offhand-overflow-v1'
OVERFLOW_ACTIONS = (
    (5, 'overflow_locked_refused', None),
    (7, 'overflow_join_veto_refused', None),
    (8, 'overflow_one_tagged_drop', None),
    (9, 'overflow_no_second_drop', None),
)
TAB_FOCUS_PROPERTY = 'resourcefulbees.smoke.colonyGuiTabFocus'
TAB_FOCUS_VERDICT = ' tab focus only; arrows kept the page; Enter switched; rebound inventory closed both menus'
TAB_FOCUS_SCHEMA = 'rb-colony-controller-tab-focus-v1'
TAB_FOCUS_ACTIONS = (
    (3, 'tab_focus_navigation', None),
    (4, 'tab_focus_enter', None),
    (5, 'tab_focus_inventory_close', None),
)
TAB_FOCUS_OBSERVATIONS = (
    'keys=TAB,RIGHT,RIGHT,RIGHT; focus=0,1,2,3; client_page=0; server_page=0',
    'key=ENTER; focus=3; client_page=3; server_page=3; same_window=true',
    'key=RIGHT; inventory_rebind=E->RIGHT; focus=0->1; screen_closed=true; client_menu=player; server_menu=player',
)
ACTION_ONLY_RECEIPTS = {
    'tab_focus': (TAB_FOCUS_VERDICT, TAB_FOCUS_SCHEMA, TAB_FOCUS_ACTIONS),
    'offhand_swap': (OFFHAND_VERDICT, OFFHAND_ACTION_SCHEMA, OFFHAND_ACTIONS),
    'offhand_overflow': (OVERFLOW_VERDICT, OVERFLOW_SCHEMA, OVERFLOW_ACTIONS),
}
ACTION_TRACE_SCHEMA = 'rb-colony-controller-actions-v1'
ACTION_TRACE_INPUT = 'colony-gui-actions.tsv'
# Frame names bind actions to their scenes (07's UUID result is observed after Priority +1).
CONTINUATION_ACTIONS = (
    (4, 'tab_slot_gate_hidden', None),
    (6, 'modal_dismissal', None),
    (8, 'scrollbar_track_gutter', '06-route-dropdown-scrolled.png'),
    (9, 'scrollbar_detail_popup_drag', None),
    (10, 'route_snapshot_reordered', None),
    (12, 'stable_route_uuid_priority', '07-route-actions-scrolled.png'),
    (13, 'route_disable', None),
    (14, 'route_delete_open_return', '08-route-confirmation.png'),
    (15, 'route_delete_cancel', None),
    (16, 'route_delete_confirm', None),
    (18, 'courier_manual', None),
    (19, 'courier_preference_popup', '09-manual-preferred-route-dropdown.png'),
    (20, 'courier_preference_sync', '10-courier-manual-synced.png'),
    (21, 'tab_slot_gate_upgrade_gesture', None),
    (22, 'upgrade_sync', '12-upgrades-synced.png'),
    (24, 'arm_source_edit_dipper', None),
    (26, 'upgrade_reopen', '13-reopened-overview.png'),
)
CONTINUATION_SCREENSHOTS = {name for _, _, name in CONTINUATION_ACTIONS if name}


def controller_language_contract():
    readme = HERE / 'README.md'
    rows = re.findall(r'^\| `(gui\.resourcefulbees\.colony_controller\.[a-z0-9_.]+)` \| `([^`]+)` \| `[^`]+` \|$',
                      readme.read_text(encoding='utf-8'), re.MULTILINE)
    if not rows or len(dict(rows)) != len(rows):
        raise ValueError(f'Missing or duplicate controller language contract entries in {readme}')
    return dict(rows)


def check_controller_languages(jar, language):
    expected = controller_language_contract()
    # en_us is also loaded as Minecraft's fallback, so verify it for both modes.
    for locale in dict.fromkeys(('en_us', language)):
        path = f'assets/resourcefulbees/lang/{locale}.lang'
        try:
            lines = jar.read(path).decode('utf-8').splitlines()
        except KeyError as error:
            raise ValueError(f'Candidate JAR is missing {path}') from error
        values = dict(line.split('=', 1) for line in lines if '=' in line and not line.startswith('#'))
        missing = [key for key in expected if not values.get(key, '').strip()]
        if missing:
            raise ValueError(f'{path}: {len(missing)} missing controller translations, including {", ".join(missing[:3])}')
        wrong = [key for key, english in expected.items() if
                 (values[key] != english if locale == 'en_us' else values[key].count('%s') != english.count('%s'))]
        if wrong:
            problem = 'changed English values' if locale == 'en_us' else 'wrong %s placeholder counts'
            raise ValueError(f'{path}: {len(wrong)} {problem}, including {", ".join(wrong[:3])}')


def check_inputs(args):
    java, cache, installer, port, ffd, probe, olympus, launcher = (p.resolve(strict=True) for p in (
        args.java, args.gradle_home, args.installer, args.port_jar, args.ffd_jar, args.probe_jar, args.olympus_jar, args.private_launcher))
    sha = STOCK['sha']
    STOCK['pinned_ffd'](ffd)
    hashes = {str(path): sha(path, 'sha256') for path in (installer, port, probe, olympus)}
    hashes[str(ffd)] = STOCK['FFD_SHA256']
    for path, expected in ((installer, FORGE_SHA256), (olympus, OLYMPUS_SHA256)):
        if hashes[str(path)] != expected:
            raise ValueError(f'Unpinned test input: {path}')
    with ZipFile(port) as jar, ZipFile(olympus) as source, ZipFile(probe) as test:
        probe_class = test.read(PORT + 'ColonyGuiProbe.class')
        if (b'func_73863_a' not in jar.read(PORT + 'GuiColonyController.class')
                or PORT + 'ColonyControllerLayout.class' not in jar.namelist()
                or PORT + 'ColonyGuiProbe.class' in jar.namelist()
                or b'func_71410_x' not in probe_class or b'resourcefulbees.smoke.colonyGuiCompact' not in probe_class
                or LANGUAGE_PROPERTY.encode() not in probe_class or PORT + 'ColonyGuiText.class' not in jar.namelist()):
            raise ValueError('Expected current, separate, reobfuscated port and test JARs')
        if args.reopened_only and REOPENED_PROPERTY.encode() not in probe_class:
            raise ValueError('The probe JAR predates --reopened-only; rebuild just the separate Forge probe')
        if getattr(args, 'continuation', False) and not all(text.encode() in probe_class for text in
                (CONTINUATION_PROPERTY, ACTION_TRACE_SCHEMA, CONTINUATION_VERDICT)):
            raise ValueError('The probe JAR predates --continuation; rebuild just the separate Forge probe')
        if getattr(args, 'offhand_swap', False) and not all(text.encode() in probe_class for text in
                (OFFHAND_PROPERTY, OFFHAND_ACTION_SCHEMA, OFFHAND_VERDICT)):
            raise ValueError('The probe JAR predates --offhand-swap; rebuild just the separate Forge probe')
        if getattr(args, 'offhand_overflow', False) and not all(text.encode() in probe_class for text in
                (OVERFLOW_PROPERTY, OVERFLOW_SCHEMA, OVERFLOW_VERDICT)):
            raise ValueError('The probe JAR predates --offhand-overflow; rebuild just the separate Forge probe')
        if getattr(args, 'tab_focus', False) and not all(text.encode() in probe_class for text in
                (TAB_FOCUS_PROPERTY, TAB_FOCUS_SCHEMA, TAB_FOCUS_VERDICT)):
            raise ValueError('The probe JAR predates --tab-focus; rebuild just the separate Forge probe')
        check_controller_languages(jar, args.language)
        if b'The MIT License' not in jar.read('META-INF/LICENSE-OLYMPUS-COLONY-GUI'):
            raise ValueError('Missing Olympus notice')
        for sprite in SPRITES:
            pinned = source.read(f'assets/olympus/textures/gui/sprites/{sprite}.png')
            if pinned != jar.read(f'assets/resourcefulbees/textures/gui/colony_controller/olympus/{sprite}.png'):
                raise ValueError(f'Widget sprite not byte-identical: {sprite}')

    return (java, cache, installer, port, ffd, probe, launcher), hashes


def launch_client(args, root, inputs, proof):
    java, cache, installer, port, ffd, probe, launcher = inputs
    hashes = proof['input_sha256']
    sha = STOCK['sha']
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    tmp.mkdir()
    home.mkdir()
    local_env = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    local_env.update({key: str(home) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')})
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local_env}}
    env.update(local_env)
    version = subprocess.run([str(java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}', '-version'],
                             capture_output=True, timeout=20, env=env, cwd=root, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    for name, path in (('resourcefulbees-port.jar', port), (STOCK['FFD_FILE'], ffd), ('rb-colony-gui-probe.jar', probe)):
        staged = STOCK['stage'](path, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        if sha(staged, 'sha256') != hashes[str(path)]:
            raise ValueError(f'Staged JAR changed: {name}')
    (profile / 'options.txt').write_text(f'lang:{args.language}\nguiScale:2\nfullscreen:false\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    width, height = proof['display']
    spec = root / 'spec.json'
    compact_flag = str(args.compact).lower()
    command = ['-Xmx2G', '-XX:-UsePerfData', '-XX:ActiveProcessorCount=4', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', '-Dresourcefulbees.smoke.colonyGui=true',
               f'-Dresourcefulbees.smoke.colonyGuiCompact={compact_flag}', f'-D{LANGUAGE_PROPERTY}={args.language}',
               *([f'-D{REOPENED_PROPERTY}=true'] if args.reopened_only else []),
               *([f'-D{CONTINUATION_PROPERTY}=true'] if getattr(args, 'continuation', False) else []),
               *([f'-D{OFFHAND_PROPERTY}=true'] if getattr(args, 'offhand_swap', False) else []),
               *([f'-D{OVERFLOW_PROPERTY}=true'] if getattr(args, 'offhand_overflow', False) else []),
               *([f'-D{TAB_FOCUS_PROPERTY}=true'] if getattr(args, 'tab_focus', False) else []),
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBColonyGuiQA', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', str(width), '--height', str(height), '--uuid', '4b48d10474ee44509c6bf2587712ce5e', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec.write_text(json.dumps({'executable': str(java), 'cwd': str(profile), 'args': command,
                                'environment': local_env}, indent=2), encoding='utf-8')
    with (root / 'desktop.txt').open('w', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(launcher), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=480,
                                            creationflags=subprocess.CREATE_NO_WINDOW).returncode


def receipt_name(value):
    if not re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a simple .json filename, not a path')
    return value


def read_action_trace(profile, schema, checkpoints, scope):
    with (profile / ACTION_TRACE_INPUT).open('rb') as stream:
        raw = stream.read(8193)
    if len(raw) > 8192 or not raw.endswith(b'\n'):
        raise ValueError(f'Invalid {scope} action trace length or terminator')
    rows = raw.decode('utf-8').splitlines()
    if len(rows) != 1 + len(checkpoints) or rows[0] != schema:
        raise ValueError(f'Missing {scope} trace header or action checkpoints')
    for line, (step, action, shot) in zip(rows[1:], checkpoints):
        fields = line.split('\t')
        if (len(fields) != 3 or fields[:2] != [str(step), action] or not fields[2].strip()
                or (shot and not fields[2].startswith(f'{shot}; '))):
            raise ValueError(f'Invalid {scope} trace at probe step {step}: {action}')
    if scope == 'tab_focus' and tuple(line.split('\t')[2] for line in rows[1:]) != TAB_FOCUS_OBSERVATIONS:
        raise ValueError('Unexpected tab_focus observations (navigation, Enter sync or native close)')
    return raw


def continuation_trace(profile):
    return read_action_trace(profile, ACTION_TRACE_SCHEMA, CONTINUATION_ACTIONS, 'continuation')


def check_png_display(path, display):
    with path.open('rb') as stream:
        header = stream.read(24)
    if (len(header) != 24 or header[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR'
            or struct.unpack('>II', header[16:]) != display):
        raise ValueError(f'Wrong PNG header or display dimensions: {path.name}')


def publish_receipt(root, receipt, screenshots, proof, trace=None):
    if screenshots:
        image_dir = receipt.with_name(receipt.stem + '-screenshots')
        image_dir.mkdir()
        proof['screenshot_directory'] = str(image_dir)
        for path in screenshots:
            digest = STOCK['sha'](path, 'sha256')
            copied = image_dir / path.name
            shutil.copyfile(path, copied)
            if STOCK['sha'](copied, 'sha256') != digest:
                raise ValueError(f'Screenshot changed during publication: {path}')
            proof['screenshots'][path.name] = digest
    if trace is not None:
        trace_path = receipt.with_name(receipt.stem + '-actions.tsv')
        with trace_path.open('xb') as stream:
            stream.write(trace)
            stream.flush()
            os.fsync(stream.fileno())
        digest = sha256(trace).hexdigest()
        if STOCK['sha'](trace_path, 'sha256') != digest:
            raise ValueError(f'Action trace changed during publication: {trace_path}')
        _, schema, events = ACTION_ONLY_RECEIPTS.get(proof.get('capture_scope'), (None, ACTION_TRACE_SCHEMA, CONTINUATION_ACTIONS))
        proof['action_trace'] = {'schema': schema, 'file': trace_path.name, 'sha256': digest, 'events': len(events)}
    # Publish only after all image/trace copies completed. Never replace another run's evidence.
    draft = root / 'receipt.json'
    with draft.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(proof, stream, indent=2)
        stream.write('\n')
        stream.flush()
        os.fsync(stream.fileno())
    receipt.hardlink_to(draft)


def run(args):
    if os.name != 'nt':
        raise ValueError('Requires the stock Windows client and private desktop launcher')
    continuation = getattr(args, 'continuation', False)
    offhand = getattr(args, 'offhand_swap', False)
    overflow = getattr(args, 'offhand_overflow', False)
    tab_focus = getattr(args, 'tab_focus', False)
    action_only_scope = 'tab_focus' if tab_focus else 'offhand_overflow' if overflow else 'offhand_swap' if offhand else None
    scope_flags = ((continuation, '--continuation'), (args.reopened_only, '--reopened-only'),
                   (offhand, '--offhand-swap'), (overflow, '--offhand-overflow'), (tab_focus, '--tab-focus'))
    scopes = [flag for enabled, flag in scope_flags if enabled]
    if len(scopes) > 1:
        raise ValueError('Select only one capture scope: ' + ', '.join(scopes))
    if scopes and args.language != 'en_us':
        raise ValueError(f'{scopes[0]} requires --language en_us')
    scratch = args.scratch.resolve(strict=True)
    if any((p / '.git').exists() for p in (scratch, *scratch.parents)):
        raise ValueError('Use a scratch parent outside Git')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    image_dir = receipt.with_name(receipt.stem + '-screenshots')

    trace_path = receipt.with_name(receipt.stem + '-actions.tsv')

    def check_receipt_name():
        if any(path.exists() or path.is_symlink() for path in (receipt, image_dir, trace_path)):
            raise FileExistsError(f'Evidence already exists for {receipt}; supply a new --receipt-name')

    check_receipt_name()
    inputs, hashes = check_inputs(args)
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    width, height = (854, 480) if args.compact else (1024, 768)
    if action_only_scope:
        expected_pictures = set()
    elif continuation:
        expected_pictures = CONTINUATION_SCREENSHOTS
    elif args.reopened_only:
        expected_pictures = {REOPENED_SCREENSHOT}
    else:
        expected_pictures = SCREENSHOTS | {CHOOSER_SCREENSHOT} if args.language == 'zh_cn' else SCREENSHOTS
    proof = {'passed': False, 'verdict': None, 'compact': args.compact, 'display': [width, height], 'gui_scale': 2,
             'language': args.language,
             'forge': STOCK['FORGE'], 'ffd_version': STOCK['FFD_VERSION'], 'ffd_file': STOCK['FFD_FILE_ID'],
             'input_sha256': hashes, 'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False,
             'world_saved': False, 'screenshot_directory': None, 'screenshots': {}, 'error': None}
    if action_only_scope:
        proof.update(capture_scope=action_only_scope, action_trace=None)
    elif continuation:
        proof.update(capture_scope='continuation', action_trace=None)
    elif args.reopened_only:
        proof['capture_scope'] = 'reopened_only'
    published = False
    try:
        check_receipt_name()  # A previous owner may have published while our input checks ran.
        try:
            launch_client(args, root, inputs, proof)
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        witness = SLOT['log_tail'](root / 'desktop.txt')
        proof['desktop_witness'] = witness
        code = proof['exit_code']
        proof['child_exit_confirmed'] = (code not in (None, 259)
                                         and f'Private child exit: {code}' in (witness or '').splitlines())
        screenshots, trace = [], None
        if proof['child_exit_confirmed']:
            # Do not read/copy files still owned by an unconfirmed client.
            profile = root / 'client'
            verdict = profile / 'colony-gui-result.txt'
            proof['verdict'] = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else 'Missing in-game verdict'
            level = profile / 'saves/colony-gui-probe/level.dat'
            proof['world_saved'] = level.is_file() and level.stat().st_size > 0
            if proof['world_saved']:
                proof['level_dat_sha256'] = STOCK['sha'](level, 'sha256')
            picture_paths = list((profile / 'screenshots').glob('*.png'))
            pictures = {p.name: p for p in picture_paths if p.is_file() and p.stat().st_size > 0}
            screenshots = [pictures[name] for name in sorted(pictures.keys() & expected_pictures)]
            prefix = (f"PASS: Forge {STOCK['FORGE'].split('-')[1]}; FFD {STOCK['FFD_VERSION']}; "
                      f"{width}x{height}; lang={args.language};")
            if action_only_scope:
                suffix, schema, events = ACTION_ONLY_RECEIPTS[action_only_scope]
                verdict_matches = proof['verdict'] == prefix + suffix
                try:
                    if picture_paths:
                        label = 'Tab focus' if tab_focus else 'Offhand'
                        raise ValueError(f'{label} scope must not publish any comparison screenshots')
                    trace = read_action_trace(profile, schema, events, action_only_scope)
                except (OSError, ValueError) as error:
                    proof['tab_focus_error' if tab_focus else 'offhand_error'] = f'{type(error).__name__}: {error}'
            elif continuation:
                verdict_matches = proof['verdict'] == prefix + CONTINUATION_VERDICT
                try:
                    if {p.name for p in picture_paths} != expected_pictures or pictures.keys() != expected_pictures:
                        raise ValueError('Expected only continuation scenes 06-10, 12, 13, all nonempty')
                    for picture in screenshots:
                        check_png_display(picture, (width, height))
                    trace = continuation_trace(profile)
                except (OSError, ValueError) as error:
                    proof['continuation_error'] = f'{type(error).__name__}: {error}'
            elif args.reopened_only:
                verdict_matches = proof['verdict'] == prefix + REOPENED_VERDICT
            else:
                verdict_matches = proof['verdict'].startswith(prefix)
            proof['passed'] = (code == 0 and proof['error'] is None and verdict_matches
                               and pictures.keys() == expected_pictures and proof['world_saved']
                               and (not (continuation or action_only_scope) or trace is not None))
        if not proof['passed']:
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        cleanup = not proof['launch_attempted'] or proof['child_exit_confirmed']
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if cleanup else 'retain'}
        publish_receipt(root, receipt, screenshots, proof, trace)
        published = True
    finally:
        if not proof['launch_attempted'] or (proof['child_exit_confirmed'] and published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'}: {receipt}")
    return 0 if proof['passed'] else 1


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'olympus-jar', 'private-launcher', 'scratch'):
        parser.add_argument(f'--{name}', type=Path, required=True)
    parser.add_argument('--receipt-name', required=True, type=receipt_name,
                        help='new JSON basename under the sibling receipts directory; never overwritten')
    parser.add_argument('--compact', action='store_true', help='use 854x480 (240 logical px at GUI scale 2) instead of 1024x768')
    parser.add_argument('--language', choices=('en_us', 'zh_cn'), default='en_us',
                        help='zh_cn adds live translated-label and route-type chooser checks')
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument('--reopened-only', action='store_true',
                       help='capture only 13 with a seeded post-route state and a real upgrade/reopen (en_us)')
    scope.add_argument('--continuation', action='store_true',
                       help='replay the real controller actions; keep only 06-10, 12, 13 and action trace (en_us)')
    scope.add_argument('--offhand-swap', action='store_true',
                       help='verify the controller Swap Hands key and tier lock; publish only an action trace (en_us)')
    scope.add_argument('--offhand-overflow', action='store_true',
                       help='verify one tagged native Swap Hands overflow and a cancelled join; action trace only (en_us)')
    scope.add_argument('--tab-focus', action='store_true',
                       help='verify keyboard tab focus, Enter sync and rebound Inventory close; action trace only (en_us)')
    raise SystemExit(run(parser.parse_args()))
