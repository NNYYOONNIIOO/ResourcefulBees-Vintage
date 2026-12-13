"""Strict measured-row contract for the single dry sculk world-tag release witness."""
import hashlib
from pathlib import Path
import re
import uuid
from zipfile import ZipFile

ARTIFACT = 'rb-sculk-world-tags-srg-02.jar'
COLLISION_ARTIFACT = 'rb-sculk-world-tags-stair-r87-srg-02.jar'
PROBE = 'com/teamresourceful/resourcefulbees/entity/SculkWorldTagsProbe'
TWEAKER = 'com/teamresourceful/resourcefulbees/smoke/sculkworldtags/launch/SculkWorldTagsTweaker'
WITNESS = 'sculk-world-tags-witness.json'
JAVA_VERSION = 'java version "1.8.0_202"'
PORT = 'resourcefulbees-port.jar'
FFD = 'farmers-future-delight-9983436.jar'
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PORT_SHA = {
    'baseline': '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7',
    'parity': '965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2',
    'collision': '59ce3a0add45207df210b5aaedaa29e1c049d2aa670be6d997a47c8e1e8a4eb3',
}
SCULK, DIRT, OBSIDIAN, COBBLE = ('farmers_future_delight:sculk', 'minecraft:dirt', 'minecraft:obsidian', 'minecraft:cobblestone')
PHASES = ('initial', 'edited', 'applied', 'rejected', 'restored')
TAG = b'{"values":["minecraft:obsidian"],"remove":["minecraft:dirt"]}\n'
BAD_TAG = b'{"replace":true,"values":["minecraft:cinnabar"]}\n'
PACK_META = b'{"pack":{"pack_format":3,"description":"Sculk world tags stock witness"}}\n'
REJECTION = 'Resourceful Bees kept the previous server resources:'


def sha(path):
    with Path(path).open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest()


def h(data):
    return hashlib.sha256(data).hexdigest()


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def is_digest(text):
    return isinstance(text, str) and re.fullmatch('[0-9a-f]{64}', text) is not None


def verify_sidecar(path, stair_collision=False):
    with ZipFile(path) as jar:
        entries = jar.namelist()
        expected = {'META-INF/MANIFEST.MF', PROBE + '.class', PROBE + '$ProbeServer.class', TWEAKER + '.class'}
        require(len(entries) == len(expected) and set(entries) == expected, 'Sidecar must contain only its three classes')
        require(jar.testzip() is None, 'Corrupt sidecar')
        main, server = (jar.read(PROBE + suffix) for suffix in ('.class', '$ProbeServer.class'))
        require(all(jar.read(name).startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x34') for name in entries if name.endswith('.class')),
                'Sidecar must use Java 8 class files')
        require(all(name in main for name in (b'func_71556_a', b'func_180501_a', b'func_72939_s', b'BeeSculkCursor'))
                and all(name in main for name in (b'field_70173_aa', b'field_70725_aQ', b'func_73045_a', b'SCULK_NATIVE_TICKS'))
                and b'func_193031_aM' in server and b'func_145747_a' in server
                and b'BeeTraitRuntime' not in main, 'Not the dedicated SRG command/world witness shared by both releases')
        if stair_collision:
            require(all(token in main for token in (b'r87-stair-collision', b'func_71261_m', b'collision_tag_sha256')),
                    'Need the dedicated stair-collision SRG entry and actual save-directory binding')


def check_witness(witness, mode, run_id):
    require(mode in PORT_SHA, 'Unknown A/B leg')
    require(str(uuid.UUID(run_id)) == run_id, 'Invalid run identity')
    require(witness['schema'] == 2 and witness['status'] == 'OBSERVED' and 'error' not in witness
            and witness['run_id'] == run_id and re.fullmatch(r'[1-9][0-9]*@[^\s]+', witness['jvm']), 'Unbound/incomplete child witness')
    require((witness['java'], witness['forge'], witness['ffd'], witness['port'])
            == ('1.8.0_202', '14.23.5.2859', '1.7.1:9983436', PORT), 'Wrong JVM/Forge/loaded mod inputs')
    require(witness['pack_meta_sha256'] == h(PACK_META), 'Wrong pack.mcmeta bytes')
    if mode == 'collision':
        check_stair_collision(witness)
        return
    require(witness['cursors_created_before_edit'] == 15, 'Expected pre-existing cursors under defaults')
    phases = witness['phases']
    require(tuple(phase['name'] for phase in phases) == PHASES, 'Expected five ordered in-world phases')
    for index, row in enumerate(phases):
        name = row['name']
        z = 8 + 16 * index
        expected_hashes = (None, h(TAG), h(TAG), h(BAD_TAG), None)
        require('tag_sha256' in row and row['tag_sha256'] == expected_hashes[index], f'{name}: wrong world pack inputs')
        command = row['command']
        if index < 2:
            require(command is None, f'{name}: unexpected command')
        else:
            require(command['input'] == '/reload' and command['result'] == 1, f'{name}: stock command return was not 1')
            cancelled = name == 'rejected'
            require(command['vanilla_completed'] == (0 if cancelled else 1), f'{name}: wrong vanilla reload execution')
            reason = command['rejection']
            if cancelled:
                require(isinstance(reason, str) and reason.startswith(REJECTION) and 'minecraft:cinnabar' in reason,
                        f'{name}: missing real production rejection for unavailable cinnabar')
            else:
                require(reason is None, f'{name}: accepted reload had rejection text')
        modified = mode == 'parity' and name in ('applied', 'rejected')
        for key, before, x, converted in (('dirt', DIRT, 9, not modified), ('obsidian', OBSIDIAN, 25, modified)):
            conversion = row[key]
            require(conversion['target'] == [x, 64, z] and conversion['before'] == before
                    and conversion['after'] == (SCULK if converted else before)
                    and conversion['preserved_state'] is not converted and conversion['floor_after'] == COBBLE,
                    f'{name}: wrong {key} conversion: {conversion}')
            # Failed spread may decay the charge; the live delta of a successful conversion must be one.
            require(conversion['charge'] in ((5,) if converted else (3, 6)), f'{name}: unexpected {key} cursor charge')
        move = row['movement']
        require(move == {'start': [40, 64, z], 'end': [39 if modified else 41, 64, z], 'charge': 6,
                         'east_support': DIRT, 'west_support': OBSIDIAN}, f'{name}: wrong preferred support: {move}')

    catalyst = witness['native_catalyst']
    expected = {
        'block': 'farmers_future_delight:sculk_catalyst',
        'tile': 'xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst',
        'position': [11, 64, 88], 'kill_feet_block': [8, 64, 88], 'source': [8, 65, 88],
        'idle_bloom': False, 'idle_queue': 0, 'target': [9, 65, 88], 'target_before': DIRT,
        'death_bloom': True, 'death_queue': 1, 'charge': 5, 'faces': -1, 'delay': 0, 'life': 1,
        'ticks': 24, 'final_bloom': False, 'zombie_dead': True, 'target_after': SCULK, 'obstacle_after': OBSIDIAN, 'orb_xp': 0,
    }
    require(type(catalyst['legacy_3x3_entity_tick_ready']) is bool, 'Missing legacy 3x3 tick-gate diagnostic')
    require(catalyst['entity_tick_radius'] == 32 and catalyst['entity_tick_ready_before_kill'] is True
            and catalyst['mob_loot'] is True, 'Missing loaded Forge entity tick halo or mob loot')
    trace = catalyst['corpse_trace']
    require(len(trace) == 25, 'Expected one corpse witness before ticking and one at every world/entity tick 1..24')
    for tick, sample in enumerate(trace):
        age = min(tick, 20)
        require(sample == {'tick': tick, 'world_ticks': tick, 'entity_ticks': age, 'death_time': age,
                           'entity_tick_ready': True, 'indexed': tick < 20, 'dead': tick >= 20},
                f'Corpse did not complete its native entity tick path at world tick {tick}: {sample}')
    for key, value in expected.items():
        require(catalyst[key] == value, f'Wrong original FFD death → tile/charge → block/XP: {key}={catalyst[key]!r} != {value!r}')
    require(set(catalyst) == set(expected) | {'legacy_3x3_entity_tick_ready', 'entity_tick_radius',
            'entity_tick_ready_before_kill', 'mob_loot', 'corpse_trace'}, 'Unexpected native witness fields')


def check_stair_collision(witness):
    require(witness['variant'] == 'r87-stair-collision', 'Expected the full-engine collision probe')
    require(witness['collision_tag_sha256'] == h(b'{"replace":true,"values":["minecraft:oak_stairs"]}\n'),
            'Wrong tagged stairs input')
    require(witness['command'] == {'input': '/reload', 'result': 1, 'vanilla_completed': 1, 'rejection': None},
            'Expected exactly one accepted stock reload')
    rows = witness['collision']
    require(len(rows) == 3, 'Require untagged, tagged bottom and tagged top')
    for i, row in enumerate(rows):
        top = i == 2
        x, y, z = 9 + i * 16, 64, 8
        floor, lip = (0.125, 0.5) if top else (0.5, 1)
        require(row['target'] == [x, y, z] and row['half'] == ('top' if top else 'bottom') and row['old_boxes'] == 2,
                'Wrong stair geometry')
        require(row['before'] == 'minecraft:oak_stairs' and row['after'] == ('minecraft:oak_stairs' if i == 0 else SCULK),
                'Conversion must follow the published tag')
        expected = {'pocket_before': [x + 0.75, y + floor, z + 0.5],
                    'pocket_after': [x + 0.75, y + (lip if i else floor), z + 0.5],
                    'riser_before': [x + 0.25, y + floor, z + 0.5],
                    'riser_after': [x + 0.25, y + floor, z + 0.5],
                    'edge_before': [x + 0.75, y + lip, z + 0.5],
                    'edge_after': [x + 0.75, y + lip, z + 0.5]}
        require(all(row[key] == pos for key, pos in expected.items()), f'Wrong entity movement: {row}')


def compare(baseline, parity):
    """Compare already-attested legs; never accept a single runtime row as an A/B."""
    for receipt, mode in ((baseline, 'baseline'), (parity, 'parity')):
        require(receipt['probe'] == 'sculk-world-tags-stock-srg' and receipt['mode'] == mode
                and receipt['passed'] is True and receipt['error'] is None and receipt['exit_code'] == 0
                and receipt['launch_attempted'] is True and receipt['child_exit_confirmed'] is True
                and receipt['java_version'] == JAVA_VERSION, f'{mode}: missing actual stock JVM success')
        check_witness(receipt['witness'], mode, receipt['run_id'])
        hashes = receipt['hashes']
        require(hashes[FFD] == FFD_SHA and hashes['forge'] == FORGE_SHA and hashes['minecraft_server'] == SERVER_SHA
                and hashes[PORT] == PORT_SHA[mode] and is_digest(hashes['probe']), f'{mode}: wrong pinned artifacts')
    a, b = (receipt['witness'] for receipt in (baseline, parity))
    require(baseline['run_id'] != parity['run_id'], 'The two legs must be distinct runs')
    require(baseline['hashes'][PORT] != parity['hashes'][PORT], 'The two legs must use distinct releases')
    require(baseline['hashes']['probe'] == parity['hashes']['probe'], 'The two legs must use byte-identical sidecars')
    require(baseline['runtime']['path'] == parity['runtime']['path'], 'Expected same reusable runtime slot')
    native = tuple({k: v for k, v in row['native_catalyst'].items() if k != 'legacy_3x3_entity_tick_ready'} for row in (a, b))
    require(native[0] == native[1], 'The native catalyst control or corpse trace changed')
    for i in (0, 1, 4):
        require(a['phases'][i] == b['phases'][i], f'Unrelated change in {PHASES[i]}')
    return 'PASS: applied/rejected flipped only RB conversion and movement; initial/edited/restored and the native FFD death control agree'
