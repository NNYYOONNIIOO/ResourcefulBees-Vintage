"""Witness stock Forge jar tooltips, inventory animation, or a captured jar in its native world contexts."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import struct
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile
import zlib

SRC = Path(__file__).resolve().parents[3]
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
LAUNCHER = SRC / 'smoke/tools/win_private_desktop.py'
LOG4J = SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
FORGE = '14.23.5.2859'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
FFD = STOCK['FFD_VERSION']
CASES = ('coal', 'rainbow-a', 'rainbow-b', 'empty')
PROBE = 'local/rb112/jarTooltip/BeeJarTooltipProbe.class'
CAPTURE_PROBE = 'local/rb112/jarTooltip/BeeJarCaptureZhCn.class'
CAPTURE_SCENARIO = 'capture-zh-cn'
ICON_SCENARIO = 'icon-animation'
ICON_PROBE = 'local/rb112/jarTooltip/BeeJarIconWitness.class'
ICON_PIXELS = 'local/rb112/jarTooltip/BeeJarIconPixels.class'
ICON_CASES = ('icon-background', 'icon-empty', *(f'icon-frame-{i}' for i in range(4)))
ICON_DIAGNOSTICS = ('icon-unmatched.png', 'icon-empty-unmatched.png')
WORLD_SCENARIO = 'world-contexts'
WORLD_PROBE = 'local/rb112/jarTooltip/BeeJarContextsWitness.class'
WORLD_VIEWS = (
    ('first-right', 'FIRST_PERSON_RIGHT_HAND', 'RenderSpecificHandEvent', 'ItemRenderer', 'MAIN_HAND', 0),
    ('third-right', 'THIRD_PERSON_RIGHT_HAND', 'RenderPlayerEvent.Post', 'RenderPlayer', 'MAIN_HAND', 2),
    ('first-left', 'FIRST_PERSON_LEFT_HAND', 'RenderSpecificHandEvent', 'ItemRenderer', 'OFF_HAND', 0),
    ('third-left', 'THIRD_PERSON_LEFT_HAND', 'RenderPlayerEvent.Post', 'RenderPlayer', 'OFF_HAND', 2),
    ('ground', 'GROUND', 'RenderWorldLastEvent', 'RenderEntityItem', 'none', 0),
    ('fixed', 'FIXED', 'RenderItemInFrameEvent', 'RenderItemFrame', 'none', 0),
)
WORLD_CASES = tuple(view[0] for view in WORLD_VIEWS)
SURVIVAL_ENTITY_REACH = 3.0
WORLD_ACTIONS = ('select-capture', 'swap-to-offhand', 'swap-to-mainhand', 'drop-one',
                 'approach-for-native-pickup', 'recovered-same-stack', 'insert-via-aimed-use-entity')
ATLAS_ROOT = 'assets/resourcefulbees/textures/item/'
ATLAS_SHA256 = {
    'bee_jar_empty.png': 'ea1600f7bcbc6e2c3bec4fb84bc8881080081b7ec3d487dd8ebab382f904e204',
    'bee_jar_filled.png': '1d706a85dc5cc842c7880331006b4ab5b451a0a386ee4a5eac149a2748796305',
    'bee_jar_filled.png.mcmeta': 'caa2f504d553e2c4cdd3c64dd2d0f89e5e2e0647874d1720832099d8dc72b9ed',
    'bee_face.png': '88477c3fc4b5a1b749fd6dd70c342bc32ac8992af2fc605e3322f130a28ca716',
    'bee_face.png.mcmeta': 'caa2f504d553e2c4cdd3c64dd2d0f89e5e2e0647874d1720832099d8dc72b9ed',
}
CAPTURE_TITLES = {'coal': '蜂罐 - 煤炭蜜蜂', 'rainbow-a': '蜂罐 - RGBee', 'rainbow-b': '蜂罐 - RGBee',
                  'native': '蜂罐 - 蜜蜂', 'named': '蜂罐 - Coal Bee', 'empty': '空蜂罐'}
CAPTURE_SAMPLES = (
    ('coal', 'resourcefulbees:coal_bee', {'translate': 'entity.resourcefulbees.coal_bee.name'}, 1, 0x303030),
    ('rainbow', 'resourcefulbees:rgbee_bee', {'translate': 'entity.resourcefulbees.rgbee_bee.name'}, 2, -1),
    ('native', 'farmers_future_delight:bee', {'translate': 'entity.farmers_future_delight.bee.name'}, 3, 0xedc343),
    ('named', 'resourcefulbees:coal_bee', {'text': 'Coal Bee'}, 0, 0x303030),
)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def inputs(args):
    files = {key: getattr(args, key).resolve(strict=True)
             for key in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar')}
    STOCK['pinned_ffd'](files['ffd_jar'])
    hashes = {key: sha(path) for key, path in files.items() if key != 'gradle_home'}
    for key, expected in (('installer', FORGE_SHA), ('port_jar', args.expect_port_sha256.lower()),
                          ('probe_jar', args.expect_probe_sha256.lower())):
        if hashes[key] != expected:
            raise ValueError(f'{key}: expected SHA-256 {expected}, got {hashes[key]}')
    with ZipFile(files['port_jar']) as port, ZipFile(files['probe_jar']) as probe:
        bytecode = probe.read(PROBE)
        # The same sidecar may also be run against the stock pre-fix port as a negative.
        if (PROBE in port.namelist() or 'com/teamresourceful/resourcefulbees/item/ItemBeeJar.class' not in port.namelist()
                or not all(name in bytecode for name in (b'func_71410_x', b'func_73863_a', b'rb112.jarTooltip.runId'))):
            raise ValueError('Expected the port and separate reobfuscated beeJarTooltipSrgProbeJar')
        if (args.capture_zh_cn or args.icon_animation or args.world_contexts) and (CAPTURE_PROBE in port.namelist() or CAPTURE_PROBE not in probe.namelist()
                or b'rb112.jarTooltip.captureZhCn' not in bytecode
                or not all(name in probe.read(CAPTURE_PROBE) for name in
                           (b'func_187097_a', b'func_152344_a', b'func_185045_a', b'func_186857_a'))):
            raise ValueError('Capture mode requires the rebuilt SRG beeJarTooltipSrgProbeJar with survival interaction support')
        if args.icon_animation:
            if (set((ICON_PROBE, ICON_PIXELS)) & set(port.namelist()) or ICON_PIXELS not in probe.namelist()
                    or ICON_PROBE not in probe.namelist() or b'rb112.jarTooltip.iconAnimation' not in bytecode
                    or not all(name in probe.read(ICON_PROBE) for name in (b'func_184393_a', b'func_147117_R', b'func_75147_a'))):
                raise ValueError('Icon mode requires the rebuilt SRG sidecar with the real inventory item observer')
            check_atlas(port)
        if args.world_contexts:
            world = probe.read(WORLD_PROBE) if WORLD_PROBE in probe.namelist() else b''
            if (WORLD_PROBE in port.namelist() or b'rb112.jarTooltip.worldContexts' not in bytecode
                    or not all(name in world for name in (b'func_71040_bB', b'func_187097_a', b'func_184393_a',
                                                          b'func_147110_a', b'getOriginalEntity', b'server_drop_unindexed'))):
                raise ValueError('World contexts require the rebuilt SRG sidecar with native player/pickup/renderer witnesses')
            if b'receiptPassed' not in bytecode or b'frame_aim' not in world or b'frame_trace' not in world:
                raise ValueError('World contexts require the sidecar with the completed world verdict and native frame aim')
            check_atlas(port)
    return files, hashes


def check_atlas(port):
    for name, expected in ATLAS_SHA256.items():
        entry = ATLAS_ROOT + name
        if port.namelist().count(entry) != 1 or hashlib.sha256(port.read(entry)).hexdigest() != expected:
            raise ValueError(f'Expected the fixed donor sprite/animation: {entry}')


def stage(root, files, hashes, run_id, capture_zh_cn=False, icon_animation=False, world_contexts=False):
    profile, home, tmp = (root / child for child in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port_jar', 'resourcefulbees.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                      ('probe_jar', 'rb-bee-jar-tooltip-probe.jar')):
        if sha(STOCK['stage'](files[key], mods, name)) != hashes[key]:
            raise ValueError(f'Staged JAR changed: {name}')
    (profile / '.rb-jar-tooltip-fixture').touch(exist_ok=False)
    language = 'zh_cn' if capture_zh_cn else 'en_us'
    (profile / 'options.txt').write_text(f'lang:{language}\nguiScale:1\noverrideWidth:800\noverrideHeight:600\n'
                                         'fullscreen:false\npauseOnLostFocus:false\nfboEnable:true\n'
                                         'soundCategory_master:0.0\nrenderDistance:3\nmaxFps:30\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](files['gradle_home'], files['installer'], profile)
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
             'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}
    command = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', '-Duser.language=en', '-Duser.country=US', f'-Dlog4j.configurationFile={LOG4J.as_uri()}',
               f'-Drb112.jarTooltip.runId={run_id}', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBJarTooltip', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
               '--assetIndex', index, '--uuid', 'de043ae653404442bfe46d467820baf1', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
               '--width', '800', '--height', '600']
    if capture_zh_cn:
        command.insert(command.index('-cp'), '-Drb112.jarTooltip.captureZhCn=true')
    if icon_animation:
        command.insert(command.index('-cp'), '-Drb112.jarTooltip.iconAnimation=true')
    if world_contexts:
        command.insert(command.index('-cp'), '-Drb112.jarTooltip.worldContexts=true')
    spec = root / 'launch.json'
    STOCK['write_json'](spec, dict(executable=str(files['java']), cwd=str(profile), args=command, environment=local))
    return profile, spec


def confirmed_exit(log, launcher_exit):
    text = (SLOT['log_tail'](log) or '').replace('\r\n', '\n')
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', text, re.MULTILINE)
    pid = re.search(r'^Private child PID: [1-9]\d*$', text, re.MULTILINE)
    exit_line = re.search(r'^Private child exit: (\d+)$', text, re.MULTILINE)
    if launcher_exit is None or not (layout and pid and exit_line):
        return None
    code = int(exit_line[1])
    if code == 259 or code != (launcher_exit & 0xffffffff) or layout[1].casefold() == layout[2].rsplit('\\', 1)[-1].casefold():
        return None
    return code


def verify(witness, run_id, capture_zh_cn=False):
    rows = witness['observations']
    language = 'zh_cn' if capture_zh_cn else 'en_us'
    cases = tuple(CAPTURE_TITLES) if capture_zh_cn else CASES
    if ((witness['run_id'], witness['forge'], witness['ffd'], witness['language']) != (run_id, FORGE, FFD, language)
            or witness['passed'] is not True or not witness['renderer'] or witness['failed_cases']
            or tuple(row['case'] for row in rows) != cases):
        raise ValueError(f'Incomplete live witness: {witness.get("error")} / {witness.get("failed_cases")}')
    for row in rows:
        case = row['case']
        if (not row['stack'] or row['prefix_white'] < 8 or row['prefix_tinted'] != 0 or row['occupant_white'] != 0
                or row['stock_font'] is not (case == 'empty') or (case == 'coal' and row['coal_pixels'] < 8)
                or (case.startswith('rainbow-') and (row['rainbow_rgb'] < 0 or row['rainbow_pixels'] < 8))):
            raise ValueError(f'Incomplete live pixel assertion: {row}')
    if rows[1]['rainbow_rgb'] == rows[2]['rainbow_rgb']:
        raise ValueError('Rainbow occupant did not visibly change')
    if capture_zh_cn:
        verify_capture(witness, rows)


def verify_capture(witness, rows):
    if witness['scenario'] != CAPTURE_SCENARIO:
        raise ValueError('Wrong capture scenario')
    captures = verify_survival_captures(witness)
    captures_by_case = {row['case']: row for row in captures}
    for row in rows:
        case = row['case']
        source = captures_by_case.get('rainbow' if case.startswith('rainbow-') else case)
        tint = -1 if source is None else source['tint']
        if (row['title'] != CAPTURE_TITLES[case] or row['filled_model'] != (0 if case == 'empty' else 1)
                or row['solid_tint'] != tint or (tint >= 0 and row['solid_pixels'] < 8)):
            raise ValueError(f'Incomplete Chinese tooltip evidence: {row}')


def verify_survival_captures(witness):
    captures = witness['captures']
    if (tuple(row['case'] for row in captures) != tuple(sample[0] for sample in CAPTURE_SAMPLES)
            or len({row['uuid'] for row in captures}) != len(CAPTURE_SAMPLES)):
        raise ValueError('Missing or repeated actual survival captures')
    for index, (row, (case, entity, component, slot, tint)) in enumerate(zip(captures, CAPTURE_SAMPLES)):
        before = len(CAPTURE_SAMPLES) - index
        if (row['entity_type'] != entity or row['game_type'] != 'survival' or row['output_slot'] != slot
                or (row['empty_before'], row['empty_after']) != (before, before - 1) or row['filled_model'] != 1
                or row['insertion_time'] != row['interaction_time'] or row['insertion_time'] <= 0
                or json.loads(row['component']) != component or row['tint'] != tint or row['health'] != 6
                or not all(row[key] is True for key in ('no_ai', 'server_consumed', 'client_removed', 'same_stack'))
                or not all(row[key] for key in ('uuid', 'held_stack', 'client_stack', 'server_stack'))):
            raise ValueError(f'Incomplete server/client capture evidence for {case}: {row}')
    return captures


def verify_icons(witness, run_id, captured, evidence):
    icons = witness['icons']
    cases = set(stem + '.png' for stem in ICON_CASES)
    if ((witness['run_id'], witness['forge'], witness['ffd'], witness['language'], witness['scenario']) !=
            (run_id, FORGE, FFD, 'en_us', ICON_SCENARIO) or witness['passed'] is not True or not witness['renderer']
            or witness['observations'] or witness['failed_cases']):
        raise ValueError(f'Incomplete live inventory icon witness: {witness.get("error")}')
    coal = verify_survival_captures(witness)[0]
    if ((icons['filled_slot'], icons['empty_slot'], icons['blank_slot']) != (1, 8, 7)
            or not icons['empty_stack'] or icons['filled_stack'] != coal['client_stack']
            or icons['tint'] != coal['tint'] or icons['empty_differences'] != 0
            or sorted(icons['frames']) != [0, 1, 2, 3] or icons['frames_read'] < 4
            or set(captured) != cases | {'result.json'} or len({captured[n] for n in cases}) != len(cases)):
        raise ValueError('Incomplete or repeated GPU phase evidence')
    for name in sorted(cases):
        path = evidence / name
        with path.open('rb') as png:
            header = png.read(24)
        if header[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR' or header[16:] != struct.pack('>II', 16, 16):
            raise ValueError(f'Wrong uncropped slot size: {name}')


def verify_world_rows(witness, run_id):
    if ((witness['run_id'], witness['forge'], witness['ffd'], witness['language'], witness['scenario']) !=
            (run_id, FORGE, FFD, 'en_us', WORLD_SCENARIO) or witness['passed'] is not True
            or witness.get('error') is not None or not isinstance(witness['renderer'], str) or not witness['renderer'].strip()
            or witness['observations'] != [] or witness['failed_cases'] != []):
        raise ValueError(f'Incomplete live world contexts witness: {witness.get("error")}')
    coal = verify_survival_captures(witness)[0]
    scene = witness['world_contexts']
    if tuple(scene['actions']) != WORLD_ACTIONS or len(scene['frames']) != len(WORLD_VIEWS):
        raise ValueError('Missing stock hand/toss/pickup/frame stage')
    subjects = []
    for row, expected in zip(scene['frames'], WORLD_VIEWS, strict=True):
        fields = ('case', 'context', 'callback', 'renderer_class', 'hand', 'perspective')
        if (tuple(row[k] for k in fields) != expected or row['stack'] != coal['client_stack'] or row['face_rgb'] != coal['tint']
                or row['tick'] < coal['insertion_time'] or (row['width'], row['height']) != (800, 600)
                or type(row['subject_id']) is not int or row['subject_id'] < 0
                or not re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', row['subject_uuid'])):
            raise ValueError(f'Wrong jar, renderer, or world context: {row}')
        subjects.append((row['subject_id'], row['subject_uuid']))
    if len(set(subjects[:4])) != 1 or len({s[0] for s in subjects[3:]}) != 3 or len({s[1] for s in subjects[3:]}) != 3:
        raise ValueError('Expected one player, a distinct tracked drop, and a distinct tracked frame')
    ground, fixed = scene['frames'][-2:]
    if (not (200 < ground['projected_x'] < 600 and 150 < ground['projected_y'] < 450
             and 0 < ground['projected_depth'] < 1) or ground['drop_age'] < 22):
        raise ValueError('Native drop is not visibly framed in the stock world view')
    pickup = scene.get('pickup', {})
    if (pickup.get('callback') != 'ItemPickupEvent' or type(pickup.get('event_count')) is not int or pickup['event_count'] != 1
            or (pickup.get('drop_id'), pickup.get('drop_uuid')) != subjects[4] or pickup.get('player_uuid') != subjects[0][1]
            or pickup.get('server_drop_unindexed') is not True or type(pickup.get('server_tick')) is not int
            or pickup['server_tick'] < coal['insertion_time'] or type(pickup.get('dead_index_polls')) is not int
            or not 0 <= pickup['dead_index_polls'] <= 20 or type(pickup.get('server_slot')) is not int
            or not 0 <= pickup['server_slot'] < 9 or type(pickup.get('client_slot')) is not int
            or pickup['server_slot'] != pickup['client_slot']
            or any(pickup.get(k) != coal['client_stack'] for k in ('event_stack', 'server_stack', 'client_stack'))):
        raise ValueError('Missing exact native pickup, cleanup, or synchronized hotbar evidence')
    if fixed['frame_rotation'] != 0 or fixed['facing'] != 'south' or fixed['lookup_without_world_or_owner'] is not True:
        raise ValueError('Expected an ordinary unrotated wall frame using the ownerless FIXED lookup')
    verify_world_frame_records(scene, subjects[5], pickup['client_slot'])


def verify_world_frame_records(scene, subject, slot):
    def bound_frame(record):
        return (isinstance(record, dict) and (record.get('frame_id'), record.get('frame_uuid')) == subject
                and type(record.get('frame_id')) is int and type(record.get('selected_slot')) is int
                and record['selected_slot'] == slot and record.get('facing') == 'south'
                and type(record.get('rotation')) is int and record['rotation'] == 0)

    aim = scene.get('frame_aim')
    if (not bound_frame(aim) or aim.get('state') != 'native-survival-hit'
            or aim.get('first_person_player') is not True or aim.get('extended_reach') is not False
            or aim.get('ray_type') != 'ENTITY' or type(aim.get('ray_entity_id')) is not int
            or aim['ray_entity_id'] != subject[0] or type(aim.get('ray_distance')) not in (int, float)
            or not 0 <= aim['ray_distance'] <= SURVIVAL_ENTITY_REACH
            or aim.get('recovered_main_hand') is not True or aim.get('main_hand_empty') is not False
            or aim.get('displayed_empty') is not True or aim.get('displayed_matches') is not False):
        raise ValueError('Missing exact native survival frame aim at the recovered hotbar slot')
    # The fixture has already checked the authoritative mount. A new ray hit is not required here.
    trace = scene.get('frame_trace')
    if (not bound_frame(trace) or trace.get('state') != 'waiting-for-stock-frame-render'
            or trace.get('recovered_main_hand') is not False or trace.get('main_hand_empty') is not True
            or trace.get('displayed_empty') is not False or trace.get('displayed_matches') is not True):
        raise ValueError('Missing synchronized wall-frame mount trace')


def verify_world_png(path):
    # This lane saves ImageIO TYPE_INT_RGB: validate the raw PNG stream, not what it depicts.
    data = path.read_bytes()
    ihdr = struct.pack('>I4sIIBBBBB', 13, b'IHDR', 800, 600, 8, 2, 0, 0, 0)
    if not data.startswith(b'\x89PNG\r\n\x1a\n' + ihdr):
        raise ValueError(f'Wrong stock world framebuffer format or size: {path.name}')
    offset = 8
    compressed = bytearray()
    while offset + 12 <= len(data):
        size, kind = struct.unpack_from('>I4s', data, offset)
        end = offset + 8 + size
        if end + 4 > len(data) or zlib.crc32(data[offset + 4:end]) != struct.unpack_from('>I', data, end)[0]:
            break
        if kind == b'IDAT':
            compressed.extend(data[offset + 8:end])
        elif kind == b'IEND':
            if size == 0 and end + 4 == len(data) and compressed:
                stride = 1 + 3 * 800  # PNG filter byte plus the 8-bit RGB scanline.
                expected = 600 * stride
                decoder = zlib.decompressobj()
                try:
                    pixels = decoder.decompress(compressed, expected + 1)
                except zlib.error as error:
                    raise ValueError(f'Invalid world framebuffer image data: {path.name}') from error
                if (decoder.eof and not decoder.unused_data and len(pixels) == expected
                        and max(pixels[::stride]) <= 4):
                    return
            break
        elif offset != 8:  # Stock ImageIO writes IHDR, consecutive IDATs and IEND, without extra chunks.
            break
        offset = end + 4
    raise ValueError(f'Incomplete or corrupt world framebuffer PNG: {path.name}')


def verify_world(witness, run_id, captured, evidence):
    verify_world_rows(witness, run_id)
    cases = {stem + '.png' for stem in WORLD_CASES}
    if set(captured) != cases | {'result.json'} or len({captured[n] for n in cases}) != len(cases):
        raise ValueError('Incomplete or repeated raw world framebuffer evidence')
    for name in sorted(cases):
        verify_world_png(evidence / name)


def run(args, files, hashes):
    scratch = args.scratch.resolve(strict=True)
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    evidence = receipts / args.evidence_name
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    proof = dict(verdict='FAIL', paths={key: str(path) for key, path in files.items()}, sha256=hashes,
                 forge=FORGE, ffd=f'{FFD} / {STOCK["FFD_FILE_ID"]}', run_id=uuid4().hex, launcher_exit=None, jvm_exit=None)
    cases = WORLD_CASES if args.world_contexts else ICON_CASES if args.icon_animation else tuple(CAPTURE_TITLES) if args.capture_zh_cn else CASES
    if args.world_contexts:
        proof.update(scenario=WORLD_SCENARIO, image_review_required=True)
    elif args.capture_zh_cn or args.icon_animation:
        proof['scenario'] = ICON_SCENARIO if args.icon_animation else CAPTURE_SCENARIO
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, files, hashes, proof['run_id'], args.capture_zh_cn, args.icon_animation, args.world_contexts)
            desktop = evidence / 'desktop.txt'
            log = evidence / 'client.log'
            env = {key: value for key, value in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            with desktop.open('xb') as out:
                attempted = True
                proof['launcher_exit'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                    timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            proof['jvm_exit'] = confirmed_exit(desktop, proof['launcher_exit'])
            if proof['jvm_exit'] is None:
                raise ValueError(f'Private JVM exit unconfirmed; retained slot {root}')
            result = profile / 'bee-jar-tooltip'
            captured = {}
            diagnostics = ICON_DIAGNOSTICS if args.icon_animation else ()
            for name in ('result.json', *(case + '.png' for case in cases), *diagnostics):
                if (result / name).is_file():
                    shutil.copy2(result / name, evidence / name)
                    captured[name] = sha(evidence / name)
            proof['captured'] = captured
            if proof['jvm_exit'] != 0 or len(captured) != len(cases) + 1 or any((profile / 'crash-reports').glob('*.txt')):
                if args.world_contexts and 'result.json' in captured:
                    incomplete = json.loads((evidence / 'result.json').read_bytes())
                    if incomplete.get('error'):
                        raise ValueError(f'Incomplete world-context capture (JVM exit {proof["jvm_exit"]}): {incomplete["error"]}')
                raise ValueError(f'Incomplete live result (JVM exit {proof["jvm_exit"]}); see client.log and retained crops')
            witness = json.loads((evidence / 'result.json').read_text(encoding='utf-8'))
            if args.world_contexts:
                verify_world(witness, proof['run_id'], captured, evidence)
            elif args.icon_animation:
                verify_icons(witness, proof['run_id'], captured, evidence)
            else:
                verify(witness, proof['run_id'], args.capture_zh_cn)
            proof['verdict'] = 'CAPTURED_REVIEW_REQUIRED' if args.world_contexts else 'PASS'
        except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
            proof['error'] = str(error)
        finally:
            if args.world_contexts:
                proof['logs'] = {n: sha(evidence / n) for n in ('desktop.txt', 'client.log') if (evidence / n).is_file()}
            STOCK['write_json'](evidence / 'session.json', proof)
        print(f'{proof["verdict"]}: {evidence / "session.json"}')
        return int(proof['verdict'] not in ('PASS', 'CAPTURED_REVIEW_REQUIRED'))
    finally:
        if not attempted or proof['jvm_exit'] is not None:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Private JVM exit unresolved; retained diagnostics at {root}', file=sys.stderr)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for path in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        cli.add_argument('--' + path, type=Path, required=True)
    cli.add_argument('--expect-port-sha256', required=True)
    cli.add_argument('--expect-probe-sha256', required=True)
    cli.add_argument('--evidence-name', required=True, help='Fresh bee-jar-tooltip-* receipt basename')
    scenario = cli.add_mutually_exclusive_group()
    scenario.add_argument('--capture-zh-cn', action='store_true', help='Capture real tracked bees in survival and hover in zh_cn')
    scenario.add_argument('--icon-animation', action='store_true', help='Observe four natural phases on the captured Coal Bee inventory jar')
    scenario.add_argument('--world-contexts', action='store_true', help='Observe one live captured coal jar held, tossed, and wall-mounted')
    cli.add_argument('--check-only', action='store_true', help='Verify input pins and SRG sidecar only; no slot or JVM')
    args = cli.parse_args()
    if not all(re.fullmatch(r'[0-9a-fA-F]{64}', digest) for digest in (args.expect_port_sha256, args.expect_probe_sha256)):
        cli.error('Expected full port and probe SHA-256 pins')
    if not re.fullmatch(r'bee-jar-tooltip-[a-z0-9-]+', args.evidence_name):
        cli.error('Expected a simple bee-jar-tooltip-* receipt basename')
    try:
        files, hashes = inputs(args)
        if args.check_only:
            print('Verified pinned Forge, original FFD, port, and separate SRG sidecar; no slot or JVM used')
            return 0
        if os.name != 'nt':
            raise ValueError('Requires the existing Windows private desktop launcher')
        return run(args, files, hashes)
    except (AssertionError, BadZipFile, OSError, KeyError, ValueError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
