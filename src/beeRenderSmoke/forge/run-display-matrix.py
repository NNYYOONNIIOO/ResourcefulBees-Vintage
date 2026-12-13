"""Audit fixed 26.3 bee visuals or run the paired stock Forge probe in the shared private slot."""

import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
SMOKE = REPO / 'src/smoke'
sys.path.insert(0, str(SMOKE / 'tools'))
from runtime_slot import discard_runtime, log_tail, receipt_directory, reserve_runtime

STOCK = runpy.run_path(str(SMOKE / 'fixtures/honey-boating/stage-release.py'))
ARCHIVE = REPO / 'upstream/26.3'
CATALOGS = (
    ('default', 'data/resourcefulbees/defaults/default_bees', '', 'default_bees', 25),
    ('developer', 'data/resourcefulbees/dev/dev_bees', 'dev/', 'dev_bees', 4),
    ('supporter', 'data/resourcefulbees/supporter/bees', 'supporter/', 'bees', 1),
)
PACK_DEFAULTS = 'resourcefulbees-port/defaults'
ASSETS = 'assets/resourcefulbees'
MOD = 'resourcefulbees:'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
PROBE = 'local/rb112/beerender/BeeRenderProbe.class'
MATRIX = 'com/teamresourceful/resourcefulbees/client/BeeDisplayMatrix.class'
PLAN = 'local/rb112/beerender/BeeDisplayPlan.class'
UV_CONTROL = 'com/teamresourceful/resourcefulbees/client/BeeDisplayUvControl.class'
PLAN_FILE = 'bee-display-plan.json'
# The exact same marker must be in the remapped plan reader's class constants.
PROTOCOL = 'rb112-bee-display-plan/v1'
RENDER = 'com/teamresourceful/resourcefulbees/client/RenderResourcefulBee.class'
EXCLUDED = {'brown_mushroom_bee', 'red_mushroom_bee', 'crimson_fungus_bee', 'warped_fungus_bee', 'dungeon_bee'}
BABIES = {'beeper_bee', 'coal_bee', 'ender_bee', 'icy_bee', 'nether_quartz_bee'}
STUNG = {'beeper_bee', 'coal_bee', 'nether_quartz_bee'}
ITEMS = ('bee_jar', 'bee_jar_filled', 'bee_spawn_egg')
ITEM_TEXTURES = ('bee_jar_empty.png', 'bee_jar_filled.png', 'bee_jar_filled.png.mcmeta', 'bee_face.png',
                 'bee_spawn_egg.png', 'bee_spawn_egg_wings.png')
SENTINEL = 'CAPTURED RB112 BEE DISPLAY MATRIX '
ANGRY_SENTINEL = 'CAPTURED RB112 ANGRY RESOURCE PACK '
PACK = 'rb-angry-variant.zip'
PACK_PROBE = 'local/rb112/beerender/AngryResourcePackProbe.class'
PACK_PHASES = ('disabled', 'enabled', 'removed', 'reenabled')
ABBEE_ATLAS = f'{ASSETS}/textures/entity/abbee/bee.png'
ABBEE_VARIANT = f'{ASSETS}/textures/entity/abbee/bee_angry.png'
ALTERNATE_ATLAS = f'{ASSETS}/textures/entity/kitten/bee_angry.png'
OFFLINE = ('-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
           '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 '
           '-Dsun.net.client.defaultReadTimeout=4000')


class ProtocolError(ValueError):
    def __init__(self, code, path, detail):
        self.code, self.path = code, path
        super().__init__(f'{code} {path}: {detail}')


def expect(ok, message):
    if not ok:
        raise ValueError(message)


def verify_assets(upstream, port):
    props = dict(line.split('=', 1) for line in (upstream / 'version.properties').read_text(encoding='utf-8').splitlines() if '=' in line)
    expect((props.get('currentMCVersion'), props.get('version')) == ('26.3', '2.0.1-alpha.1'), 'Wrong 26.3 source version')
    source = upstream / 'src/main/resources'
    ledger = {path: digest for digest, path in (line.split('  ', 1) for line in (ARCHIVE / 'SHA256SUMS').read_text(encoding='utf-8').splitlines())}
    sha = STOCK['sha'](port, 'sha256')
    hashes, table, watched, skipped, ids = {}, [], set(), set(), set()
    with ZipFile(port) as release:
        names = release.namelist()
        expect(len(names) == len(set(names)), 'Duplicate release ZIP entry')
        expect(not {PROBE, MATRIX, PLAN, UV_CONTROL, PACK_PROBE}.intersection(names) and b'func_77041_b' in release.read(RENDER)
               and b'FMLCorePluginContainsFMLMod: true' in release.read('META-INF/MANIFEST.MF'), 'Expected a reobfuscated release without probes')
        definitions = []
        for group, folder, index_group, index_folder, size in CATALOGS:
            fixed = {path.removeprefix(f'main/{folder}/') for path in ledger if path.startswith(f'main/{folder}/')}
            actual = {path.relative_to(source / folder).as_posix() for path in (source / folder).rglob('*.json')}
            index = release.read(f'{PACK_DEFAULTS}/{index_group}defaults.index').decode('utf-8').splitlines()
            packaged = [path.removeprefix(f'{index_folder}/') for path in index if path.startswith(f'{index_folder}/')]
            expect(len(fixed) == size and len(packaged) == size and set(packaged) == fixed == actual,
                   f'Unexpected {group} bee catalogue (source/archive/JAR index)')
            definitions.extend((group, path, f'{folder}/{path}', f'{PACK_DEFAULTS}/{index_group}{index_folder}/{path}') for path in sorted(fixed))

        def byte_check(path, target=None, *, reference_only=False):
            actual = (source / path).read_bytes()
            digest = hashlib.sha256(actual).hexdigest()
            expect(digest == ledger[f'main/{path}'] and actual == (ARCHIVE / 'main' / path).read_bytes(), f'26.3 source/archive mismatch: {path}')
            if not reference_only:
                target = path if target is None else target
                expect(actual == release.read(target), f'Port asset replaced or changed: {target}')
            hashes[path] = {'sha256': digest, 'release_entry': target}
            return actual

        def texture(stem, optional=False):
            expect(re.fullmatch(r'[a-z0-9_/-]+', stem) and '..' not in stem.split('/'), f'Unexpected texture ID: {stem}')
            path = f'{ASSETS}/textures/entity/{stem}.png'
            if optional and f'main/{path}' not in ledger:
                expect(not (source / path).exists() and path not in names, f'Invented texture variant: {stem}')
                return None
            byte_check(path)
            watched.add(stem)
            return hashes[path]['sha256']

        for group, file, original, packaged in definitions:
            bee = Path(file).stem.lower().replace(' ', '_') + '_bee'
            ids.add(MOD + bee)
            raw = byte_check(original, packaged)
            data = json.loads(raw)['resourcefulbees:rendering/v1']
            model = data.get('model', MOD + 'base')
            if bee in EXCLUDED:
                expect(model == MOD + 'flower_moss', f'Unexpected render family for excluded bee {bee}')
                skipped.add(bee)
                continue
            animation = data.get('animation', MOD + 'bee')
            expect(all(re.fullmatch(r'resourcefulbees:[a-z0-9_/-]+', loc) for loc in (model, animation)), f'Unexpected model/animation ID: {bee}')
            byte_check(f'{ASSETS}/geckolib/models/{model.split(":", 1)[1]}.geo.json')
            byte_check(f'{ASSETS}/geckolib/animations/{animation.split(":", 1)[1]}.animation.json')
            base = data['texture']
            texture(base)
            angry = base + '_angry' if texture(base + '_angry', optional=True) else base
            always, pollen, dynamic = [], [], False
            for layer in data.get('layers', [])[:6]:
                stem = layer['texture']
                texture(stem)
                texture(stem + '_angry', optional=True)  # Watch existing alternate masks; don't expect their use.
                (pollen if layer.get('isPollen') and layer.get('layerEffect') != 'ENCHANTED' else always).append(stem)
                dynamic |= layer.get('layerEffect') == 'ENCHANTED' or layer.get('color') == 'rainbow'
            cases = ['calm', 'angry']
            if pollen:
                cases.append('nectar')
            if bee in BABIES:
                cases.append('baby')
            if bee in STUNG:
                cases.append('stung')
            if bee == 'iron_bee':
                cases.append('wrong_uv')
            table.append(dict(id=MOD + bee, group=group, model=model, animation=animation, size=data.get('sizeModifier', 1.),
                              calm=base, angry=angry, always=always, pollen=pollen, time_dependent=dynamic, variants=cases,
                              jar_color=data.get('colors', {}).get('jarColor', '#FFFFFF'),
                              egg_color=data.get('colors', {}).get('spawnEgg', '#FFFFFF')))
        for item in ITEMS:
            byte_check(f'{ASSETS}/models/item/{item}.json')
        for asset in ITEM_TEXTURES:
            byte_check(f'{ASSETS}/textures/item/{asset}')
        byte_check(f'{ASSETS}/items/bee_jar.json', reference_only=True)
    expect(skipped == EXCLUDED and len(ids) == 30 and len(table) == 25, 'The five previously tested flower-moss controls are not the only exclusions')
    expect(STOCK['sha'](port, 'sha256') == sha, 'Port release changed during the asset audit')
    plan = dict(protocol=PROTOCOL, registered_ids=sorted(ids), bees=sorted(table, key=lambda row: row['id']),
                watched_textures=sorted(watched))
    return dict(upstream=str(upstream), upstream_version=props['version'], port=str(port),
                port_sha256=sha, assets=hashes, excluded=sorted(skipped), plan=plan)


def verify_probe(probe, angry_resource_pack=False):
    rebuild = 'rebuild beeRenderSrgProbeJar from the same checkout as this runner'
    marker = PROTOCOL.encode('ascii')
    # JVM CONSTANT_Utf8 tag + length + complete string, not a substring like `registered_ids`.
    class_token = b'\x01' + struct.pack('>H', len(marker)) + marker
    try:
        sha = STOCK['sha'](probe, 'sha256')
        with ZipFile(probe) as jar:
            names = jar.namelist()
            if len(names) != len(set(names)) or any(name.startswith('assets/') for name in names):
                raise ProtocolError('BEE_DISPLAY_PROBE_JAR', '$probe', 'expected a test-only JAR without duplicate entries or assets')
            entry, matrix = jar.read(PROBE), jar.read(MATRIX)
            plan_type = PLAN.removesuffix('.class').encode('ascii')
            if (PLAN not in names or UV_CONTROL not in names or class_token not in jar.read(PLAN)
                    or any(plan_type not in consumer for consumer in (entry, matrix))):
                raise ProtocolError('BEE_DISPLAY_PROBE_PROTOCOL', '$.protocol', f'expected {PROTOCOL} in the linked plan reader; {rebuild}')
            if b'func_71410_x' not in entry or b'func_188391_a' not in matrix:
                raise ProtocolError('BEE_DISPLAY_PROBE_JAR', '$probe', f'expected SRG (not MCP) probe classes; {rebuild}')
            if angry_resource_pack and (PACK_PROBE.removesuffix('.class').encode('ascii') not in entry
                                        or b'func_110436_a' not in jar.read(PACK_PROBE)):
                raise ProtocolError('BEE_DISPLAY_PROBE_JAR', '$probe', f'missing SRG resource-pack witness; {rebuild}')
        if STOCK['sha'](probe, 'sha256') != sha:
            raise ProtocolError('BEE_DISPLAY_PROBE_CHANGED', '$probe', 'probe JAR changed during preflight')
        return sha
    except (BadZipFile, KeyError, OSError, RuntimeError) as failure:
        raise ProtocolError('BEE_DISPLAY_PROBE_JAR', '$probe', f'cannot read {probe}: {failure}; {rebuild}') from failure


def expected_textures(spec, variant):
    return {spec['angry' if variant == 'angry' else 'calm'], *spec['always'], *(spec['pollen'] if variant == 'nectar' else [])}


def verify_observations(observations, plan):
    specs = {bee['id'].split(':', 1)[1]: bee for bee in plan['bees']}
    expected = {(bee, variant) for bee, spec in specs.items() for variant in spec['variants']}
    observed = {}
    for row in observations:
        key = (row['bee'], row['variant'])
        expect(key not in observed, f'Duplicate observation: {key}')
        observed[key] = row
    expect(set(observed) == expected, f'Wrong matrix coverage: missing={sorted(expected - set(observed))} extras={sorted(set(observed) - expected)}')
    failures = []

    def check(ok, msg):
        if not ok:
            failures.append(f'{bee}/{case}: {msg}')

    for (bee, case), row in observed.items():
        spec = specs[bee]
        wanted = expected_textures(spec, case)
        for column in ('world_textures', 'preview_textures') + (('slot_textures',) if case == 'calm' else ()):
            actual = set(filter(None, row[column].split(',')))
            check(actual == wanted, f'{column} expected {sorted(wanted)}, got {sorted(actual)}')
        world, preview, union, shape, color = (int(row[key]) for key in ('world_pixels', 'preview_pixels', 'union', 'shape_delta', 'rgb_delta'))
        check(max(world, preview) <= union <= min(512**2, world + preview) and shape == 2 * union - world - preview
              and 0 <= color <= union, 'inconsistent pixel counts')
        check(min(world, preview) >= 80, 'empty/missing model in either matched camera')
        uv_vertices = int(row['uv_vertices'])
        check(uv_vertices > 0 if case == 'wrong_uv' else uv_vertices == 0, 'unexpected submitted UV perturbation count')
        if case == 'wrong_uv':
            check(color >= max(100, .08 * union), 'mirrored per-face U on the same Iron atlas was not detected')
        else:
            check(shape <= max(6, .008 * union), f'silhouette mismatch {shape}/{union}')
            if not spec['time_dependent']:
                check(color <= max(8, .01 * union), f'spatial RGB mismatch {color}/{union}')
        if case == 'calm':
            check(min(int(row[k]) for k in ('slot_pixels', 'jar_pixels', 'empty_pixels', 'egg_pixels')) > 16
                  and int(row['jar_delta']) > 6, 'ingredient, jar or egg did not draw, or the filled jar looks empty')
        if case == 'baby':
            control = observed[(bee, 'calm')]
            for axis in ('world_w', 'world_h', 'preview_w', 'preview_h'):
                adult = int(control[axis])
                expected_ratio = spec['size'] * .5  # pre-existing 26.3 root-scale contract
                check(adult > 0 and abs(int(row[axis]) / adult - expected_ratio) <= .07, f'incorrect locked baby/adult ratio on {axis}')
        if (bee, case) == ('coal_bee', 'nectar'):
            check(min(int(row['world_calm_delta']), int(row['preview_calm_delta'])) >= 8, 'Coal nectar mask was bound but did not affect either output')
    return failures


def stage_angry_pack(profile, upstream, port):
    with ZipFile(port) as release:
        original = release.read(ABBEE_ATLAS)
        expect(ABBEE_VARIANT not in release.namelist() and original == (ARCHIVE / 'main' / ABBEE_ATLAS).read_bytes(),
               'The release must have only the unchanged original AbBee atlas')
    alternate = (ARCHIVE / 'main' / ALTERNATE_ATLAS).read_bytes()
    expect(alternate == (upstream / 'src/main/resources' / ALTERNATE_ATLAS).read_bytes()
           and alternate[:24] == original[:24] and alternate != original, 'Expected a distinct original PNG of the same dimensions')
    pack = profile / 'resourcepacks' / PACK
    pack.parent.mkdir(exist_ok=True)
    with ZipFile(pack, 'x') as archive:
        archive.writestr('pack.mcmeta', json.dumps({'pack': {'pack_format': 3, 'description': 'AbBee variant probe'}}))
        archive.writestr(ABBEE_VARIANT, alternate)
    return {'sha256': STOCK['sha'](pack, 'sha256'), 'texture_sha256': hashlib.sha256(alternate).hexdigest(),
            'source': ALTERNATE_ATLAS, 'resource': ABBEE_VARIANT}


def verify_angry_pack(rows):
    expect(tuple(row['phase'] for row in rows) == PACK_PHASES, 'Missing or reordered resource pack phases')
    for i, row in enumerate(rows):
        active = i in (1, 3)
        expect(row['pack_source'] == (PACK if active else '-')
               and int(row['calm_delta']) == int(row['coal_delta']) == 0,
               f'Unexpected atlas source or control pixels at {row["phase"]}')
        angry_delta, enabled_delta = int(row['angry_delta']), int(row['enabled_delta'])
        expect(angry_delta > 100 and enabled_delta == 0 if active
               else angry_delta == 0 and (enabled_delta == -1 if i == 0 else enabled_delta > 100),
               f'Unexpected angry pixels at {row["phase"]}')


def execute(args, runtime, result, destination):
    profile, home, tmp = (runtime / p for p in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    installer, ffd = (p.resolve(strict=True) for p in (args.installer, args.ffd_jar))
    probe, port = Path(result['probe']), Path(result['port'])
    java, cache = args.java.resolve(strict=True), args.gradle_home.resolve(strict=True)
    expect(STOCK['sha'](installer, 'sha256') == FORGE_SHA, 'Expected stock Forge 1.12.2 14.23.5.2859 installer')
    STOCK['pinned_ffd'](ffd)
    destinations = {STOCK['FFD_FILE']: ffd, 'resourcefulbees.jar': port, 'bee-render-probe.jar': probe}
    artifacts = {STOCK['FFD_FILE']: STOCK['sha'](ffd, 'sha256'), 'resourcefulbees.jar': result['port_sha256'],
                 'bee-render-probe.jar': result['probe_sha256']}
    result.update(artifacts=artifacts, ffd_version=STOCK['FFD_VERSION'], ffd_curse_file=STOCK['FFD_FILE_ID'], forge_installer_sha256=FORGE_SHA)
    for name, jar in destinations.items():
        staged = STOCK['stage'](jar, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        staged_sha = STOCK['sha'](staged, 'sha256')
        if name == 'bee-render-probe.jar' and staged_sha != artifacts[name]:
            raise ProtocolError('BEE_DISPLAY_PROBE_CHANGED', '$probe', 'staged probe differs from the preflight JAR')
        expect(staged_sha == artifacts[name], f'Staged file changed: {name}')
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    private_env = {'USERPROFILE': str(home), 'APPDATA': str(home), 'LOCALAPPDATA': str(home),
                   'TMP': str(tmp), 'TEMP': str(tmp), 'TMPDIR': str(tmp), 'JAVA_TOOL_OPTIONS': OFFLINE}
    env.update(private_env)
    version = subprocess.run([str(java), f'-Djava.io.tmpdir={tmp}', '-version'], cwd=runtime, env=env,
                             capture_output=True, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    result['java'] = version.stderr.decode('utf-8', errors='replace')
    expect(version.returncode == 0 and b'version "1.8.0_202"' in version.stderr, 'Use the pinned Java 8u202 executable')
    (profile / 'options.txt').write_text('fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n'
                                        'renderDistance:3\nmaxFps:30\nclouds:false\nlang:en_us\nguiScale:3\nfboEnable:true\n', encoding='utf-8')
    if args.angry_resource_pack:
        result['resource_pack'] = stage_angry_pack(profile, Path(result['upstream']), port)
        toggle = '-Drb112.beeRenderProbe.angryResourcePack=true'
    else:
        STOCK['write_json'](profile / PLAN_FILE, result['plan'])
        toggle = '-Drb112.beeRenderProbe.displayMatrix=true'
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    cmd = ['-Xmx2G', toggle, f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
           f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
           '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info', '-cp', ';'.join(map(str, cp)), forge['mainClass'],
           '--username', 'RBDisplayMatrix', '--version', forge['id'], '--gameDir', str(profile),
           '--assetsDir', str(assets), '--assetIndex', index, '--uuid', '4ac22b95d1f041f2bcacccb5d5738b33',
           '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
           '--versionType', 'Forge', '--width', '960', '--height', '720']
    spec, log, desktop = (runtime / name for name in ('launch.json', 'client.log', 'desktop.log'))
    STOCK['write_json'](spec, dict(executable=str(java), cwd=str(profile), args=cmd, environment=private_env))
    launcher = SMOKE / 'tools/win_private_desktop.py'
    with desktop.open('wb') as out:
        result['launcher_started'] = True  # A missing exit witness leaves the slot owned, not reusable.
        process = subprocess.run([sys.executable, '-B', str(launcher), str(spec), str(log)], cwd=runtime, env=env,
                                 stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT, timeout=500)
    result['launcher_exit'] = process.returncode
    result['desktop'] = log_tail(desktop)
    result['client_tail'] = log_tail(log, 9000)
    exit_match = re.search(r'^Private child exit: (\d+)\s*$', result['desktop'] or '', re.MULTILINE)
    if exit_match:
        result['jvm_exit'] = int(exit_match.group(1))
        result['safe_to_release'] = result['jvm_exit'] != 259  # Win32 STILL_ACTIVE
    evidence_files = (('bee-angry-pack.tsv', 'bee-angry-pack.png') if args.angry_resource_pack
                      else ('bee-display-observations.tsv', 'bee-display-contact.png'))
    for name in evidence_files:
        ext = Path(name).suffix
        evidence = profile / name
        if evidence.is_file():
            saved = destination.with_suffix(ext)
            with evidence.open('rb') as source, saved.open('xb') as output:
                shutil.copyfileobj(source, output)
            result[name] = {'path': str(saved), 'sha256': STOCK['sha'](saved, 'sha256')}
    sentinel_file = profile / 'bee-render-result.txt'
    result['sentinel'] = sentinel_file.read_text(encoding='utf-8').strip() if sentinel_file.is_file() else ''
    invalid = re.match(r'^FAIL: (BEE_DISPLAY_PLAN_[A-Z]+) (\$[^\r\n]*?): ([^\r\n]*)', result['sentinel'])
    if invalid:
        raise ProtocolError(*invalid.groups())
    sentinel = ANGRY_SENTINEL if args.angry_resource_pack else SENTINEL
    expect(result.get('safe_to_release') and result['jvm_exit'] == process.returncode == 0 and result['sentinel'].startswith(sentinel)
           and not list((profile / 'crash-reports').glob('*.txt'))
           and not any(p.name.lower() in {'eula.txt', 'server.properties'} for p in profile.rglob('*')),
           f'Forge client capture did not complete: exit={process.returncode}, {result["sentinel"]}')
    with destination.with_suffix('.tsv').open(encoding='utf-8', newline='') as stream:
        rows = list(csv.DictReader(stream, delimiter='\t'))
    if args.angry_resource_pack:
        verify_angry_pack(rows)
        count, size, failures = len(rows), (512, 1024), []
    else:
        count = sum(len(spec['variants']) for spec in result['plan']['bees'])
        size, failures = (662, (count + 1) * 96), verify_observations(rows, result['plan'])
    with destination.with_suffix('.png').open('rb') as png:
        header = png.read(24)
    expect(header[:16] == b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR'
           and struct.unpack('>II', header[16:]) == size, 'Incomplete framebuffer contact sheet')
    result['rows'] = count
    result['failures'] = failures
    expect(not failures, '; '.join(failures))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group()
    mode.add_argument('--static', action='store_true', help='check assets and an optional --probe-jar; never acquire a runtime or start Java')
    mode.add_argument('--angry-resource-pack', action='store_true', help='capture only AbBee atlas enable/remove/re-enable and coal controls')
    for arg in ('upstream', 'port-jar', 'scratch'):
        cli.add_argument('--' + arg, type=Path, required=True)
    for arg in ('java', 'gradle-home', 'installer', 'ffd-jar', 'probe-jar'):
        cli.add_argument('--' + arg, type=Path)
    cli.add_argument('--name', required=True, help='new receipt basename without extension')
    args = cli.parse_args()
    if not re.fullmatch(r'[a-z][a-z0-9-]{0,94}', args.name):
        cli.error('--name must be a new lowercase receipt basename without extension')
    if not args.static and not all((args.java, args.gradle_home, args.installer, args.ffd_jar, args.probe_jar)):
        cli.error('Forge capture needs --java, --gradle-home, --installer, --ffd-jar and --probe-jar')
    runtime = identity = None
    receipt_written = False
    result = {'status': 'FAIL', 'runtime': 'NOT_RUN', 'safe_to_release': False}
    try:
        scratch = args.scratch.resolve(strict=True)
        expect(scratch.name == 'run' and scratch.parent.name == 'forge-validation', 'Use the shared work/forge-validation/run directory')
        directory = receipt_directory(scratch, None)
        destination = directory / (args.name + '.json')
        expect(not any(destination.with_suffix(ext).exists() for ext in ('.json', '.tsv', '.png')), 'Use a fresh receipt basename')
        directory.mkdir(exist_ok=True)
        try:
            if args.probe_jar is not None:
                probe = args.probe_jar.resolve()
                result['probe'] = str(probe)
                result['probe_sha256'] = verify_probe(probe, args.angry_resource_pack)
                result['probe_protocol'] = PROTOCOL
            result.update(verify_assets(args.upstream.resolve(strict=True), args.port_jar.resolve(strict=True)))
            if args.static:
                result['status'] = 'ASSETS_PASS'
            else:
                runtime, identity = reserve_runtime(scratch)
                result['runtime'] = str(runtime)
                execute(args, runtime, result, destination)
                result['status'] = 'PASS'
        except (KeyError, OSError, ValueError, BadZipFile, subprocess.TimeoutExpired) as failure:
            result['error'] = str(failure)
            if isinstance(failure, ProtocolError):
                result.update(error_code=failure.code, error_path=failure.path)
            if runtime is not None:
                result.setdefault('desktop', log_tail(runtime / 'desktop.log'))
                result.setdefault('client_tail', log_tail(runtime / 'client.log', 9000))
            raise
        finally:
            with destination.open('x', encoding='utf-8') as stream:
                stream.write(json.dumps(result, indent=2) + '\n')
            receipt_written = True
        print(f'{result["status"]} {(ANGRY_SENTINEL if args.angry_resource_pack else SENTINEL).removeprefix("CAPTURED ").strip()}: {destination}')
    except (KeyError, OSError, ValueError, BadZipFile, subprocess.TimeoutExpired) as failure:
        cli.exit(1, f'{failure}\n')
    finally:
        if runtime is not None:
            if receipt_written and (result['safe_to_release'] or not result.get('launcher_started')):
                discard_runtime(scratch, runtime, identity)
            else:
                print(f'Retained slot until its child exit can be verified: {runtime}', file=sys.stderr)


if __name__ == '__main__':
    main()
