#!/usr/bin/env python3
"""Write and cold-reopen one private Anvil world, using the shared Forge 2859 slot."""
import argparse
import json
import math
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import UUID, uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE / '../smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE / '../smoke/tools/runtime_slot.py'))
FORGE = STOCK['FORGE']
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
FFD_NAME = STOCK['FFD_FILE']
FFD_SHA = STOCK['FFD_SHA256']
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.beekeepersave'
TWEAKER = PACKAGE + '.launch.BeekeeperSaveTweaker'
PHASES = (('write', 360), ('read', 240))
PREFIX = PACKAGE.replace('.', '/') + '/'
RB = 'com/teamresourceful/resourcefulbees/'
WORLD = 'beekeeper-anvil-world'
SIDECAR = 'beekeeper-save-expected.nbt'
EXAMPLE = 'assets/farmers_future_delight/workstations/_example_profession_workstations.json'
CONFIG = 'config/farmers_future_delight/workstations/profession_workstations.json'
CHEST = [12, 97, 8]
ORDINARY_SIGN_SUPPORT = [8, 100, 8]
BANNER_FLAG = '-Drb.beekeeperSave.queenBanner=true'
WORK_COOLDOWN_FLAG = '-Drb.beekeeperSave.workCooldown=true'
WORK_SITE = (10, 97, 8)
BANNER_CHUNK = (4, 4)
BANNER_NAME = 'item.resourcefulbees.queen_bee_banner'
BANNER_TILE = 'resourcefulbees:queen_bee_banner'
BANNER_PATTERNS = [['mr', 12], ['drs', 11], ['dls', 11], ['bs', 11], ['tt', 11], ['cbo', 11]]
BANNER_CASES = {'standing_harvest': (67, False, 'survival_harvest', True),
                'wall_support_loss': (71, True, 'support_loss', True),
                'standing_destroy': (75, False, 'destroy', True),
                'ordinary_harvest': (78, False, 'survival_harvest', False)}
OLD_ROW = {'profession': 'resourcefulbees:beekeeper', 'career': 'beekeeper', 'enabled': True,
           'generatedFallback': True, 'workstations': [{'block': 'minecraft:chest'}]}
# FFD writes the same chestFallback site/binding schema, but RB does not suppress this explicit override.
CHEST_OVERRIDE = {key: value for key, value in OLD_ROW.items() if key != 'generatedFallback'}
ROTATIONS = {'NONE': (1, 0, 'east'), 'CLOCKWISE_90': (0, 1, 'south'),
             'CLOCKWISE_180': (-1, 0, 'west'), 'COUNTERCLOCKWISE_90': (0, -1, 'north')}
ANCHORS = (('entrance', (0, 0, 3)), ('nest', (3, 1, 7)), ('pot', (4, 2, 4)),
           ('sign', (2, 3, 3)), ('bed_a', (8, 5, 7)), ('bed_b', (8, 5, 8)))


def sha(path):
    return STOCK['sha'](path, 'sha256')


def require(ok, error):
    if not ok:
        raise ValueError(error)


def simple_name(value):
    if not re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a new simple .json basename, not a path')
    return value


def make_config(example, write):
    config = json.loads(example)
    require(not any(row.get('profession') == OLD_ROW['profession'] for row in config['mappings']),
            'Pinned FFD example already contains a beekeeper override')
    config['mappings'].append(OLD_ROW)
    if write:
        config['mappings'].append(CHEST_OVERRIDE)
    return (json.dumps(config, indent=2) + '\n').encode('utf-8')


def server_classpath(cache, probe):
    # Same stock dedicated-side FML inputs as the Sculk Anvil smoke; no installer or downloader.
    forge = STOCK['cached_jar'](cache, f'net.minecraftforge/forge/{FORGE}', f'forge-{FORGE}-universal.jar')
    server = cache / 'caches/forge_gradle/mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar'
    require(sha(forge) == FORGE_SHA and sha(server) == SERVER_SHA, 'Wrong Forge universal or Minecraft server')
    with ZipFile(forge) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '')
    entries = next(line.split(': ', 1)[1].split() for line in manifest.splitlines() if line.startswith('Class-Path: '))
    classpath = [probe, forge, server]
    for entry in entries:
        if entry == 'minecraft_server.1.12.2.jar':
            continue
        parts = Path(entry).parts
        require(len(parts) >= 5 and parts[0] == 'libraries', f'Unexpected Forge library: {entry}')
        coordinate = '/'.join(('.'.join(parts[1:-3]), *parts[-3:-1]))
        classpath.append(STOCK['cached_jar'](cache, coordinate, parts[-1]))
    return classpath


def preflight(args):
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing shared Forge validation run directory outside Git')
    for attr in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, attr).resolve(strict=True)
        require(not path.is_relative_to(scratch), f'{attr} must be outside the slot tree')
        setattr(args, attr, path)
    require(args.java.is_file() and args.gradle_home.is_dir(), 'Missing Java 8 executable or Gradle cache')
    STOCK['pinned_ffd'](args.ffd_jar)
    with ZipFile(args.ffd_jar) as ffd, ZipFile(args.port_jar) as port, ZipFile(args.probe_jar) as probe:
        metadata = json.loads(ffd.read('mcmod.info'))
        require(any(row.get('modid') == 'farmers_future_delight' and row.get('version') == '1.7.1'
                    and row.get('mcversion') == '1.12.2' for row in metadata), 'Unexpected official FFD metadata')
        names = port.namelist()
        require(not any(n.startswith(('xy177/', 'net/minecraft/', RB + 'smoke/')) for n in names),
                'Production JAR bundled Forge, FFD or probe classes')
        for entry in ('core/FfdBeekeeperVillageTransformer.class', 'core/FfdBeekeeperWorkstationTransformer.class'):
            require(RB + entry in names, f'Missing production hook: {entry}')
        require(b'func_70636_d' in port.read(RB + 'entity/EntityResourcefulBee.class')
                and b'func_72835_b' in probe.read(PREFIX + 'BeekeeperSaveProbe.class'), 'Use separate remapped SRG JARs')
        require(TWEAKER.replace('.', '/') + '.class' in probe.namelist(),
                'Rebuild beekeeperSaveSrgProbeJar: the tweaker must be in the separate launch package')
        probe.getinfo(PREFIX + 'VillageSaveWitness.class')
        probe.getinfo(PREFIX + 'LegacyStationWitness.class')
        if args.queen_banner:
            probe.getinfo(PREFIX + 'QueenBeeBannerWitness.class')
            port.getinfo(RB + 'trade/QueenBeeBannerTile.class')
        if args.work_cooldown:
            require(PREFIX + 'WorkCooldownWitness.class' in probe.namelist(),
                    'Rebuild beekeeperSaveSrgProbeJar for --work-cooldown')
        example = ffd.read(EXAMPLE)
    classpath = server_classpath(args.gradle_home, args.probe_jar)
    hashes = {'ffd': FFD_SHA, 'forge_universal': FORGE_SHA, 'minecraft_server': SERVER_SHA,
              'port': sha(args.port_jar), 'probe': sha(args.probe_jar)}
    return scratch, classpath, example, hashes


def integer(value, lower, upper=None):
    return type(value) is int and lower <= value and (upper is None or value <= upper)


def position(value):
    return (type(value) is list and len(value) == 3 and integer(value[0], -29999999, 29999999)
            and integer(value[1], 0, 255) and integer(value[2], -29999999, 29999999))


def exact_uuid(value):
    return isinstance(value, str) and str(UUID(value)) == value and UUID(value).int != 0


def verify_village(village):
    require(village['storage'] == 'Village' and village['start_type'] == 'FFDJigsawStructure'
            and village['house_piece_type'] == 'FFDJigsawPiece'
            and village['house_template'] == 'resourcefulbees:village/beekeeper_house_1', 'Not a generated FFD village/house')
    require(integer(village['start_x'], -200, 200) and integer(village['start_z'], -200, 200)
            and integer(village['component_count'], 3, 2048)
            and integer(village['house_index'], 0, village['component_count'] - 1)
            and integer(village['processed_columns'], 1, 512)
            and integer(village['house_columns'], 1, village['processed_columns']), 'Invalid generated structure counters')
    origin = village['origin']
    require(position(origin) and abs((origin[0] >> 4) - village['start_x']) <= 16
            and abs((origin[2] >> 4) - village['start_z']) <= 16, 'House is not near its start')
    c, s, facing = ROTATIONS[village['rotation']]
    anchors = village['anchors']
    require(len(anchors) == len(ANCHORS), 'Expected all six placed block witnesses')
    for row, (kind, (x, y, z)) in zip(anchors, ANCHORS):
        require(row['kind'] == kind and position(row['pos'])
                and row['pos'] == [origin[0] + x * c - z * s, origin[1] + y, origin[2] + x * s + z * c],
                f'Wrong rotated {kind} witness')
    a, b, pot, sign, bed_a, bed_b = anchors
    require((a['block'], b['block']) == ('minecraft:oak_stairs', 'resourcefulbees:nest/oak/1')
            and a['detail'] == b['detail'] == facing and pot['block'] == 'resourcefulbees:honey_pot'
            and pot['detail'] == 'closed_empty' and sign['block'] == 'resourcefulbees:waxed_wall_sign'
            and sign['detail'] == 'Bee|Positive!' and bed_a['block'] == bed_b['block'] == 'minecraft:bed'
            and {bed_a['detail'], bed_b['detail']} == {'white:foot', 'white:head'}, 'Invalid physical house evidence')


def verify_sign_witness(report, village):
    generation = report['village_sign_generation']
    sign = village['anchors'][3]['pos']
    dx, dz, _ = ROTATIONS[village['rotation']]
    backer = [sign[0] - dx, sign[1], sign[2] - dz]
    require(position(generation['sign']) and generation['sign'] == sign
            and position(generation['backer']) and generation['backer'] == backer
            and (sign[0] >> 4, sign[2] >> 4) == (backer[0] >> 4, backer[2] >> 4)
            and ((sign[0] - 8) >> 4, (sign[2] - 8) >> 4) != ((backer[0] - 8) >> 4, (backer[2] - 8) >> 4)
            and generation['deferred_nbt_round_trip'] is True and generation['queued_after_population'] is False
            and integer(generation['drop_count'], 0, 0), 'Missing the split-window village sign witness')
    normal = report['ordinary_wall_sign']
    x, y, z = ORDINARY_SIGN_SUPPORT
    require(position(normal['backer']) and normal['backer'] == ORDINARY_SIGN_SUPPORT
            and position(normal['sign']) and normal['sign'] == [x + 1, y, z] and normal['sign'] != sign
            and normal['unsupported_placement'] == 'FAIL' and normal['supported_block'] == 'resourcefulbees:waxed_wall_sign'
            and normal['removed_on_support_loss'] is True and normal['drop_item'] == 'resourcefulbees:waxed_sign'
            and integer(normal['drop_count'], 1, 1) and integer(normal['drop_entities'], 1, 1),
            'Missing the ordinary loaded support-loss and placement-rejection witness')


def read_report(path):
    def unique_fields(pairs):
        obj = {}
        for key, value in pairs:
            require(key not in obj, f'Duplicate witness field: {key}')
            obj[key] = value
        return obj

    def bad_number(value):
        raise ValueError(f'Non-JSON numeric token: {value}')

    def finite_float(value):
        parsed = float(value)
        require(math.isfinite(parsed), f'Non-finite witness number: {value}')
        return parsed

    evidence = json.loads(path.read_text(encoding='utf-8'), object_pairs_hook=unique_fields,
                          parse_constant=bad_number, parse_float=finite_float)
    require(type(evidence) is dict, 'Expected a phase witness JSON object')
    return evidence


def verify_report(report, phase, run_id, process, write=None, work_cooldown=False):
    require(process['child_exit_confirmed'] and process['jvm_exit'] == 0, f'{phase} JVM did not exit cleanly')
    require(report['phase'] == phase and report['run_id'] == run_id and report['forge'] == '14.23.5.2859'
            and report['ffd'] == '1.7.1:9983436' and report['world'] == WORLD and type(report['world_seed']) is int
            and report['world_seed'] == 0 and integer(report['jvm_started_ms'], 1)
            and re.fullmatch(rf'{process["pid"]}@[^@\s]+', report['jvm']), f'Wrong {phase} phase/JVM/input identity')
    if work_cooldown:
        verify_work_cooldown(report, phase, write)
        return
    legacy = report['legacy']
    require(exact_uuid(legacy['uuid']) and legacy['profession'] == OLD_ROW['profession'] and legacy['career'] == 'beekeeper'
            and legacy['chest'] == CHEST and integer(legacy['xp'], 1) and integer(legacy['rank'], 1, 5)
            and integer(legacy['offers'], 1) and integer(legacy['uses'], 1) and integer(legacy['last_worked'], 1)
            and integer(report['checkpoint_tick'], 1) and report['checkpoint_tick'] == legacy['last_worked'],
            'Missing write-time confirmed and traded chest witness')
    village = report['village']
    verify_village(village)
    if phase == 'write':
        verify_sign_witness(report, village)
        return
    require(write is not None and report['jvm'] != write['jvm'] and report['jvm_started_ms'] > write['jvm_started_ms']
            and report['checkpoint_tick'] == write['checkpoint_tick'] and legacy == write['legacy']
            and village == write['village'], 'Reader did not reopen the same writer world in another JVM')
    cold_chunks = {(village['start_x'], village['start_z'])}
    cold_chunks.update((row['pos'][0] >> 4, row['pos'][2] >> 4) for row in village['anchors'])
    require(type(report['cold_entity_ticks']) is int and report['cold_entity_ticks'] == 0
            and report['anvil_entity_and_ticket'] is True and report['reader_chest_mapping'] is False
            and integer(report['cold_populated_village_chunks'], len(cold_chunks), len(cold_chunks)),
            'Missing pre-tick Anvil entity, ticket or populated house proof')
    saved = report['checkpoint_tick']
    require(integer(report['released_tick'], saved + 1, saved + 1)
            and integer(report['no_site_until'], saved + 340, saved + 340)
            and report['old_chest_still_unclaimed'] is True, 'Missing chest invalidation or unbound negative period')
    prev = report['no_site_until']
    pending, confirmed, worked = (report[k] for k in ('pending', 'confirmed', 'worked'))
    for row in (pending, confirmed, worked):
        require(row['owner'] == legacy['uuid'] and position(row['pos']) and row['pos'] == pending['pos']
                and row['pos'] in ([3, 97, 8], [13, 97, 8]) and integer(row['tick'], prev + 1, saved + 1540)
                and type(row['distance_sq']) in (int, float) and math.isfinite(row['distance_sq'])
                and row['distance_sq'] >= 0, 'Invalid same-owner rebind sequence')
        prev = row['tick']
    require(pending['distance_sq'] >= 4 and confirmed['distance_sq'] < 4 and worked['distance_sq'] < 1.73**2
            and pending['last_worked'] == confirmed['last_worked'] == saved and worked['last_worked'] == worked['tick'],
            'Missing distant pending, arrival, or fresh work tick')


def verify_work_cooldown(report, phase, write):
    row = report.get('work_cooldown')
    tick = report['checkpoint_tick']
    require(type(row) is dict, f'Missing {phase} work cooldown witness')
    require(integer(tick, 300) and exact_uuid(row['uuid']) and position(row['site']) and tuple(row['site']) == WORK_SITE
            and integer(row['worked'], tick) and row['sound_tick'] == row['worked'] and integer(row['sound_count'], 1, 1)
            and type(row['distance_sq']) in (int, float) and 0 <= row['distance_sq'] < 1.73 ** 2
            and row['last_restock'] == tick and integer(row['restocks_today'], 1, 1) and integer(row['offer_uses'], 1, 1),
            f'Incomplete {phase} work sound, station or preserved restock witness')
    if phase == 'write':
        require(row['worked'] == tick, 'Write checkpoint was not captured at work')
        return
    require(write is not None and report['jvm'] != write['jvm'] and report['jvm_started_ms'] > write['jvm_started_ms']
            and tick == write['checkpoint_tick'] and row['uuid'] == write['work_cooldown']['uuid'],
            'Reader did not reopen the same beekeeper checkpoint in another JVM')
    require(integer(row['cold_entity_ticks'], 0, 0) and row['raw_work_check'] == row['cold_last_worked'] == tick
            and row['cold_check_cleared'] is True and tick < row['worked'] < tick + 300,
            'Cold work did not resume inside the saved cooldown interval')


def replay_work_cooldown(path):
    proof = read_report(path)
    require(integer(proof.get('schema'), 1, 1) and proof.get('status') == 'PASS' and proof.get('work_cooldown') is True,
            'Not a successful work cooldown receipt')
    checkpoint_hashes = proof.get('written_checkpoint_sha256')
    require(proof.get('reader_left_checkpoint_unchanged') is True
            and type(checkpoint_hashes) is dict and checkpoint_hashes, 'No unchanged Anvil checkpoint')
    run_id = proof['run_id']
    require(isinstance(run_id, str) and re.fullmatch(r'[0-9a-f]{32}', run_id), 'Missing receipt run identity')
    phases = proof['phases']
    require(type(phases) is dict and set(phases) == {'write', 'read'}, 'Expected exactly the writer and reader')
    config_hash = phases['write']['expected_config_sha256']
    require(isinstance(config_hash, str) and re.fullmatch(r'[0-9a-f]{64}', config_hash)
            and config_hash == phases['read']['expected_config_sha256'], 'Workstation config differed across JVMs')
    write = phases['write']['witness']
    for phase, _ in PHASES:
        state = phases[phase]
        require(state['launch_attempted'] is True and state['child_exit_confirmed'] is True
                and integer(state['jvm_exit'], 0, 0) and integer(state['pid'], 1)
                and state['config_byte_identical'] is True and state['no_eula_or_server_properties'] is True,
                f'Incomplete {phase} JVM exit or config evidence')
        verify_report(state['witness'], phase, run_id, state, write if phase == 'read' else None, work_cooldown=True)
    start = write['checkpoint_tick']
    resumed = phases['read']['witness']['work_cooldown']['worked']
    print(f'PASS (receipt only): {path} T={start} R={resumed} delta={resumed-start}')
    return 0


def verify_banner_stack(stack, queen, label):
    require(stack['item'] == 'minecraft:banner' and integer(stack['meta'], 0, 0) and integer(stack['count'], 1, 1)
            and stack['loc_name'] == (BANNER_NAME if queen else '')
            and stack['patterns'] == (BANNER_PATTERNS if queen else []), f'Wrong {label} banner stack')


def verify_queen_banner(report, phase, write):
    result = report.get('queen_banner')
    require(type(result) is dict, f'Missing {phase} queen banner witness')
    if phase == 'write':
        require(result['trade_profession'] == OLD_ROW['profession'] and integer(result['trade_rank'], 5, 5)
                and integer(result['offer_seed'], 0, 255), 'Missing registered rank-five trade provenance')
        verify_banner_stack(result['trade_item'], True, 'trade')
        rows = result['placed']
    else:
        require(result['load_tick'] == report['worked']['tick']
                and integer(result['anvil_tiles'], len(BANNER_CASES), len(BANNER_CASES)), 'Missing cold Anvil banner tiles')
        require(result['drops'].keys() == BANNER_CASES.keys(), 'Missing native banner drop lanes')
        rows = result['restored']
    require(rows.keys() == BANNER_CASES.keys(), f'Wrong {phase} banner lanes')
    for name, (x, wall, via, queen) in BANNER_CASES.items():
        row = rows[name]
        require(row['pos'] == [x, 104, 72]
                and row['block'] == ('minecraft:wall_banner' if wall else 'minecraft:standing_banner')
                and integer(row['meta'], 5 if wall else 8, 5 if wall else 8), f'Wrong {phase} {name} block state')
        tile = row['tile']
        require(tile['id'] == (BANNER_TILE if queen else 'minecraft:banner') and integer(tile['base'], 0, 0)
                and tile['patterns'] == (BANNER_PATTERNS if queen else []), f'Wrong {phase} {name} tile')
        if phase == 'write':
            require(row['hand'] == ('OFF_HAND' if wall else 'MAIN_HAND') and row['use'] == 'SUCCESS'
                    and row['hand_empty'] is True, f'Wrong hand/consumption for {name}')
        else:
            placed = write['queen_banner']['placed'][name]
            require(row == {k: placed[k] for k in ('pos', 'block', 'meta', 'tile')}, f'Cold state changed for {name}')
            drop = result['drops'][name]
            require(drop['via'] == via and integer(drop['entities'], 1, 1), f'Wrong native drop path/count for {name}')
            verify_banner_stack(drop['stack'], queen, name)


def region_slot(world, x, z):
    region = world / 'region' / f'r.{x >> 5}.{z >> 5}.mca'
    size = region.stat().st_size
    with region.open('rb') as f:
        f.seek(4 * ((x & 31) + (z & 31) * 32))
        location = int.from_bytes(f.read(4), 'big')
        offset, count = location >> 8, location & 255
        require(offset >= 2 and count >= 1 and (offset + count) * 4096 <= size,
                f'No saved chunk ({x}, {z}) in {region.name}')
        f.seek(offset * 4096)
        length, codec = int.from_bytes(f.read(4), 'big'), f.read(1)
        require(1 < length <= count * 4096 - 4 and codec in (b'\x01', b'\x02'), f'Corrupt chunk ({x}, {z})')


def checkpoint(profile, report):
    world = profile / WORLD
    files = [world / 'level.dat', world / 'data/farmers_future_delight_workstations.dat', profile / SIDECAR]
    if 'work_cooldown' in report:
        region_slot(world, WORK_SITE[0] >> 4, WORK_SITE[2] >> 4)
    else:
        village = report['village']
        region_slot(world, village['start_x'], village['start_z'])
        for pos in [CHEST, *(row['pos'] for row in village['anchors'])]:
            region_slot(world, pos[0] >> 4, pos[2] >> 4)
        if 'queen_banner' in report:
            region_slot(world, *BANNER_CHUNK)
        files.append(world / 'data/Village.dat')
    for path in files:
        with path.open('rb') as f:
            require(f.read(3) == b'\x1f\x8b\x08' and path.stat().st_size > 20, f'Not compressed NBT: {path.name}')
    # reader takes a new session.lock; do not mistake that lock for world data or exempt the region/index files.
    files = set(files) | set((world / 'data').glob('*.dat')) | set((world / 'region').glob('*.mca'))
    return {path.relative_to(profile).as_posix(): sha(path) for path in sorted(files)}


def launch(command, profile, env, log, state, timeout):
    with log.open('xb') as output:
        state['launch_attempted'] = True
        process = subprocess.Popen(command, cwd=profile, env=env, stdin=subprocess.DEVNULL,
                                   stdout=output, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        state['pid'] = process.pid
        try:
            process.wait(timeout=timeout)
        finally:
            try:
                if process.poll() is None:
                    process.kill()
                    process.wait(timeout=20)
            finally:
                state['jvm_exit'] = process.returncode
                state['child_exit_confirmed'] = process.returncode is not None and process.returncode != 259


def publish(slot, receipt, proof):
    draft = slot / 'receipt.json'
    with draft.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(proof, out, indent=2, allow_nan=False)
        out.write('\n')
        out.flush()
        os.fsync(out.fileno())
    receipt.hardlink_to(draft)  # Exclusive publication: even a concurrent creator cannot be overwritten.


def run(args):
    scratch, classpath, example, hashes = preflight(args)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    require(not receipt.exists() and not receipt.is_symlink(), f'Receipt exists: {receipt}')
    failure_logs = {phase: receipt.with_name(f'{receipt.stem}-{phase}.log') for phase, _ in PHASES}
    for target in failure_logs.values():
        require(not target.exists() and not target.is_symlink(), f'Diagnostic log exists: {target}')
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    run_id = uuid4().hex
    states = {}
    proof = {'schema': 1, 'status': 'FAIL', 'run_id': run_id, 'sha256': hashes, 'phases': states}
    try:
        profile, tmp, home = (slot / p for p in ('profile', 'tmp', 'home'))
        for path in (profile / 'mods', slot / 'probe', tmp, home):
            path.mkdir(parents=True)
        staged = {STOCK['stage'](args.probe_jar, slot / 'probe', 'rb-beekeeper-save-probe.jar'): hashes['probe']}
        classpath[0] = next(iter(staged))
        for source, name, digest in ((args.port_jar, 'resourcefulbees-port.jar', hashes['port']),
                                     (args.ffd_jar, FFD_NAME, hashes['ffd'])):
            installed = STOCK['stage'](source, profile / 'mods', name, reuse_input=(name == FFD_NAME))
            staged[installed] = digest
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
                   APPDATA=str(home), LOCALAPPDATA=str(home))
        logging = slot / 'beekeeper-log4j2.xml'
        with logging.open('xb') as output:
            output.write((HERE / 'log4j2-headless.xml').read_bytes())
        common = ['-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                  '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
                  '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
                  f'-Dlog4j.configurationFile={logging.as_uri()}', f'-Drb.beekeeperSave.id={run_id}', '-cp', os.pathsep.join(map(str, classpath)),
                  'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER,
                  '--gameDir', str(profile)]
        if args.queen_banner:
            proof['queen_banner'] = True
            common.insert(0, BANNER_FLAG)
        if args.work_cooldown:
            proof['work_cooldown'] = True
            common.insert(0, WORK_COOLDOWN_FLAG)
        config = profile / CONFIG
        config.parent.mkdir(parents=True)
        write = None
        for phase, timeout in PHASES:
            require(all(sha(path) == digest for path, digest in staged.items()), 'Staged mod/probe changed')
            content = make_config(example, phase == 'write' and not args.work_cooldown)
            temporary = profile / f'{phase}-workstation-config.json'
            with temporary.open('xb') as out:
                out.write(content)
            # In the original scenario only, drop the explicit chest override before cold read.
            temporary.replace(config)
            state = states[phase] = {'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
            state['expected_config_sha256'] = sha(config)
            log = slot / f'forge-{phase}.log'
            print(f'{phase}: {log}', flush=True)
            try:
                launch([str(args.java), f'-Drb.beekeeperSave.phase={phase}', *common], profile, env, log, state, timeout)
            finally:
                state['log_tail'] = SLOT['log_tail'](log, 12000)
            state['config_byte_identical'] = config.is_file() and config.read_bytes() == content
            state['no_eula_or_server_properties'] = not any((profile / name).exists()
                                                            for name in ('eula.txt', 'server.properties'))
            require(state['child_exit_confirmed'], f'{phase} JVM exit was not confirmed; retained log: {log}')
            require(state['jvm_exit'] == 0,
                    f'{phase} JVM exited {state["jvm_exit"]}; full log: {failure_logs[phase].name}')
            require(state['config_byte_identical'] and state['no_eula_or_server_properties'], 'Fixture config or server files changed')
            require(all(sha(path) == digest for path, digest in staged.items()), 'A staged JAR changed during the phase')
            report = read_report(profile / f'beekeeper-save-{phase}.json')
            state['witness'] = report
            verify_report(report, phase, run_id, state, write, args.work_cooldown)
            if args.queen_banner:
                verify_queen_banner(report, phase, write)
            if phase == 'write':
                write = report
                proof['written_checkpoint_sha256'] = checkpoint(profile, write)
            else:
                proof['reader_left_checkpoint_unchanged'] = checkpoint(profile, report) == proof['written_checkpoint_sha256']
                require(proof['reader_left_checkpoint_unchanged'], 'Cold reader changed or replaced the writer checkpoint')
        proof['status'] = 'PASS'
    except (OSError, ValueError, BadZipFile, KeyError, TypeError, AttributeError, OverflowError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
        proof['error'] = f'{type(ex).__name__}: {ex}'
    safe = all(not state['launch_attempted'] or state['child_exit_confirmed'] for state in states.values())
    proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
    if safe and proof['status'] == 'FAIL':
        for phase, state in states.items():
            log = slot / f'forge-{phase}.log'
            if log.is_file():
                target = failure_logs[phase]
                target.hardlink_to(log)  # Exclusive; preserve the whole stack even if outside the receipt tail.
                state['log_file'] = target.name
    publish(slot, receipt, proof)
    if safe:
        SLOT['discard_runtime'](scratch, slot, identity)
    else:
        print(f'Retained unconfirmed JVM slot: {slot}')
    print(f'{proof["status"]}: {receipt}', flush=True)
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    inputs = ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch')
    for name in inputs:
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--receipt-name', type=simple_name, help='New JSON basename in the sibling receipts directory')
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument('--queen-banner', action='store_true', help='Also verify the trade banner through cold load and drops')
    modes.add_argument('--work-cooldown', action='store_true', help='Only verify same-station work before the old 300-tick deadline')
    modes.add_argument('--replay-cooldown', type=Path, metavar='RECEIPT', help='Validate a saved cooldown receipt without a slot or JVM')
    args = parser.parse_args()
    missing = [name for name in (*inputs, 'receipt-name') if getattr(args, name.replace('-', '_')) is None]
    if args.replay_cooldown is not None and len(missing) != len(inputs) + 1:
        parser.error('--replay-cooldown takes no launch arguments')
    if args.replay_cooldown is None and missing:
        parser.error('launch requires ' + ', '.join('--' + name for name in missing))
    try:
        if args.replay_cooldown is not None:
            return replay_work_cooldown(args.replay_cooldown)
        return run(args)
    except (OSError, ValueError, BadZipFile, KeyError, TypeError, AttributeError) as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')


if __name__ == '__main__':
    raise SystemExit(main())
