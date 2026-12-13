"""Frozen R60 two-phase habitat and wax support contract; no runtime side effects."""
from hashlib import sha256
import json
from pathlib import Path
from zipfile import ZipFile

SCOPE = 'r60-habitat-wax'
PORT_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
PLAN_SHA = '817605b14c62e8129ff5c32652bba2771582a5a483807ad1918f3e672d0895e8'
PORT_CLASSES = {
    'com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests.class':
        '2f5d0f46f220a6e38b392eab579d9b3947405b86b0353e4be556f310e4ded7c9',
    'com/teamresourceful/resourcefulbees/worldgen/NestTerrain.class':
        '1c83aa62fdf0e235a12dbca3a1ee87b4272562e0990d25d71485be34f398e1d2',
}
CODE_OWNERS = {
    **{name[:-6].replace('/', '.'): 'resourcefulbees-port.jar' for name in PORT_CLASSES},
    'xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager': 'farmers-future-delight-9983436.jar',
    'xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether': 'farmers-future-delight-9983436.jar',
}
FFD_BIOME = 'farmers_future_delight:'
TILE = 'resourcefulbees:tiered_beehive'
WARPED_BEE = 'resourcefulbees:warped_fungus_bee'
# Third Forge draw selects index 25/32 in the warped pool; bundled duration is 1200.
NETHER_BEE = {'species': WARPED_BEE, 'elapsed': 13, 'minimum': 2400}
SEED = 0x4e455354
CHECKPOINT_TICK = 8921
PALETTE_SHA = sha256(bytes(416) + bytes([1]) * (1536 - 416)).hexdigest()


def need(ok, message):
    if not ok:
        raise ValueError(message)


def load_plan(path=Path(__file__).with_name('r60-plan.json')):
    # Canonical LF on both Windows checkouts and the staged file read by Java.
    data = path.read_text(encoding='utf-8').encode('utf-8')
    need(sha256(data).hexdigest() == PLAN_SHA, 'R60 plan changed; re-review fixed sites before running')
    plan = json.loads(data)
    need(plan['scope'] == SCOPE and len(plan['cases']) == 8, 'Wrong R60 plan scope/size')
    return data, {row['id']: row for row in plan['cases']}


def verify_release(path, digest):
    need(digest == PORT_SHA, f'Expected the archived R60 SRG release SHA {PORT_SHA}')
    with ZipFile(path) as jar:
        need(all(jar.namelist().count(name) == 1 and sha256(jar.read(name)).hexdigest() == want
                 for name, want in PORT_CLASSES.items()), 'Wrong R60 generator or terrain-support class')


def validate(report, phase, run_id, writer, cases):
    need(report.get('status') == 'PASS' and report.get('run_id') == run_id and report.get('phase') == phase,
         f'{phase}: missing fresh R60 PASS: {report.get("error", "no error in report")}')
    need(report['scope'] == SCOPE and report['plan_sha256'] == PLAN_SHA and report['loaded_code'] == CODE_OWNERS,
         f'{phase}: wrong scope, plan, or actual loaded class source')
    need(report['forge'] == '14.23.5.2859' and report['ffd'] == '1.7.1:9983436'
         and report['world_seed'] == SEED and report['checkpoint_tick'] == CHECKPOINT_TICK
         and report['disk_only'] is (phase == 'read') and report['effective_side'] == 'SERVER'
         and report['no_loose_rb_bees'] is True and 'replay' not in report
         and isinstance(report['jvm'], str) and '@' in report['jvm'],
         f'{phase}: wrong stock runtime, world seed/checkpoint, or read/write phase')
    registry = report['nether_range_registry']  # Same native level.dat registry witness used by R16.
    need(registry['block'] == 'resourcefulbees:nest/netherrack/1'
         and all(type(registry[k]) is int and registry[k] > 0 for k in ('before_level_id', 'after_level_id')),
         f'{phase}: missing native registry IDs')
    if phase == 'write':
        need(registry['before_level_id'] == registry['after_level_id'], 'Writer registry unexpectedly changed')
    else:
        need(writer is not None and report['jvm'] != writer['jvm']
             and registry['after_level_id'] == writer['nether_range_registry']['after_level_id'],
             'Cold JVM or restored registry did not match the writer checkpoint')

    fixtures, disk, writes = (report[key] for key in ('fixtures', 'anvil', 'native_writes'))
    need(set(fixtures) == set(disk) == set(writes) == set(cases), f'{phase}: incomplete fixture/disk/native evidence')
    need(fixtures == disk, f'{phase}: live tile/state and direct region-file observation disagree')
    for key, case in cases.items():
        row = fixtures[key]
        positive = case['block'] != 'minecraft:air'
        need(all(row.get(field) == case[field] for field in ('dimension', 'pos', 'support', 'axis', 'block'))
             and row['terrain_populated'] is True, f'{phase}: wrong candidate/site/support/axis for {key}')
        if positive:
            need(row['tile_id'] == TILE and row['facing'] == 'west', f'{phase}: wrong live nest tile or exit for {key}')
        else:
            need('tile_id' not in row and 'facing' not in row, f'{phase}: negative candidate was placed: {key}')
        if key == 'vertical_palette':
            bees = row['occupants']
            need(bees == [NETHER_BEE] and all(type(bees[0][k]) is int for k in ('minimum', 'elapsed')),
                 f'{phase}: wrong landed-biome occupant/loaded NBT (expect 13/2400)')
        else:
            need(row['occupants'] == [], f'{phase}: unexpected seeded bees in cap-zero lane {key}')
        expected = [{'pos': case['pos'], 'block': case['block'], 'flags': 2,
                     'production_generate': True, 'forge_dispatch': True}] if phase == 'write' and positive else []
        got = writes[key]
        need(got == expected and all(event['production_generate'] is True and event['forge_dispatch'] is True for event in got),
             f'{phase}: wrong number, origin or target of successful native writes for {key}')

    palette = report['palette']
    need(palette['loaded_origin'] == FFD_BIOME + 'crimson_forest' and palette['loaded_landed'] == FFD_BIOME + 'warped_forest'
         and palette['seed_origin'] == palette['seed_landed'] == FFD_BIOME + 'nether_wastes'
         and palette['saved_version'] == 4 and palette['saved_cells_sha256'] == PALETTE_SHA
         and type(palette['saved_zoom_seed']) is int, f'{phase}: missing discriminator or exact native v4 saved palette')
    if phase == 'read':
        need(all(report[key] == writer[key] for key in ('fixtures', 'anvil', 'palette')),
             'Cold restore changed block state, seeded NBT, or FFD palette')
