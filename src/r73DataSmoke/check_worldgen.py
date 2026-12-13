"""Provision the R73 startup/pack fixture and replay the paired native worldgen witness."""

import json
import os
import re
import stat
from pathlib import Path

SCHEMA = 'rb-r73-worldgen/v1'
WORLD = 'rb112-r73-data'
SEED = 9983436
BEE = 'resourcefulbees:r73_native_worldgen_bee'
HIVE_TIME = 12_000
WEIGHT = 37
INITIAL_TICKS = (9859, 2463)
PACK = 'rb-r73-native-worldgen'
TAG = 'r73_fixture:inhabited_ocean'
TARGET, BLACKLISTED, NON_TARGET = (5239, 224, 5227), (5430, 224, 5447), (5233, 224, 5217)
LAND_ROWS = {f'resourcefulbees:{name}_bee': [8, 1, 1 if name == 'dungeon' else 3] for name in
             ('coal', 'beeper', 'diamond', 'dungeon', 'iron', 'lapis', 'redstone', 'rgbee', 'skeleton', 'zombee')}


def _need(condition, message):
    if not condition:
        raise ValueError(message)


def _directory(path):
    path.mkdir(exist_ok=True)
    info = path.lstat()
    _need(stat.S_ISDIR(info.st_mode) and not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)
          and path.resolve(strict=True) == path.absolute(), f'Not a private fixture directory: {path}')
    return path


def prepare(profile: Path):
    """Stage only our startup definition and our datapack; never pre-create native world state."""
    _need(profile.is_dir(), 'Worldgen provisioning requires the existing profile')
    _directory(profile)
    world = _directory(_directory(profile / 'saves') / WORLD)
    _need(not any(os.path.lexists(world / name) for name in ('level.dat', 'level.dat_old', 'session.lock', 'region')),
          'Worldgen provisioning requires an unused world')
    packs = _directory(world / 'datapacks')
    bees = _directory(_directory(_directory(profile / 'config') / 'resourcefulbees') / 'bees')
    bee_file = bees / 'r73_native_worldgen.json'
    pack = packs / PACK
    _need(not os.path.lexists(bee_file) and not os.path.lexists(pack), 'Worldgen fixture already exists')

    _directory(pack)
    namespace = _directory(_directory(pack / 'data') / 'r73_fixture')
    modifier = _directory(_directory(namespace / 'neoforge') / 'biome_modifier')
    tags = _directory(_directory(_directory(namespace / 'tags') / 'worldgen') / 'biome')
    files = {
        bee_file: {'resourcefulbees:core/v1': {'maxTimeInHive': HIVE_TIME},
                   'resourcefulbees:rendering/v1': {'texture': 'ores/coal/coal_bee'}},
        pack / 'pack.mcmeta': {'pack': {'pack_format': 48, 'description': 'R73 native worldgen witness'}},
        tags / 'inhabited_ocean.json': {'values': ['minecraft:ocean', 'minecraft:deep_ocean']},
        modifier / 'r73_native_ocean.json': {
            'type': 'resourcefulbees:spawns', 'whitelist': '#' + TAG, 'blacklist': ['minecraft:deep_ocean'],
            'spawn': {'type': BEE, 'weight': WEIGHT,
                      'count': {'type': 'minecraft:uniform', 'min_inclusive': 2, 'max_inclusive': 4}},
        },
    }
    for path, value in files.items():
        with path.open('x', encoding='utf-8', newline='\n') as stream:
            json.dump(value, stream, indent=2, allow_nan=False)
            stream.write('\n')


def _exact(actual, expected, label):
    """Compare the full schema without Python's bool/int or int/float coercions."""
    if type(expected) is range:
        _need(type(actual) is int and actual in expected, f'{label}: wrong resident clock')
        return
    _need(type(actual) is type(expected), f'{label}: expected {type(expected).__name__}')
    if type(expected) is dict:
        _need(actual.keys() == expected.keys(), f'{label}: missing or unexpected fields')
        for key, value in expected.items():
            _exact(actual[key], value, f'{label}/{key}')
    elif type(expected) is list:
        _need(len(actual) == len(expected), f'{label}: wrong array size')
        for index, value in enumerate(expected):
            _exact(actual[index], value, f'{label}/{index}')
    else:
        _need(actual == expected, f'{label}: expected {expected!r}, got {actual!r}')


def _site(pos, read, ticks=()):
    empty = {'support': 'minecraft:stone', 'block': 'minecraft:air', 'nest_count': 0, 'residents': []}
    site = {'pos': list(pos), 'chunk': [pos[0] // 16, pos[2] // 16], 'preloaded': False,
            'present_on_disk_before': read, 'source': 'anvil_disk_load' if read else 'forge_population'}
    if not read:
        site['before_population'] = dict(empty, population=False)
    after = dict(empty, population=True)
    if ticks:
        after.update(block='resourcefulbees:nest/prismarine/1', facing='west', tile='resourcefulbees:tiered_beehive',
                     nest_count=1, residents=[{'entity_data': {'id': BEE}, 'elapsed': elapsed,
                                                      'minimum': 2 * HIVE_TIME} for elapsed in ticks])
    site['after'] = after
    return site


def _expected(phase, ticks):
    read = phase == 'read'
    return {
        'schema': SCHEMA, 'phase': phase, 'registered_bee': BEE, 'hive_time': HIVE_TIME,
        'world_seed': SEED, 'world_type': 'default', 'dimension': 0,
        'sites': {'target': _site(TARGET, read, ticks), 'blacklisted': _site(BLACKLISTED, read)},
        'spawn_tables': {
            'target': {'pos': list(TARGET), 'biome': 'minecraft:ocean', 'base': {},
                       'effective': {BEE: [WEIGHT, 2, 4]}, 'admits_custom': True},
            'blacklisted': {'pos': list(BLACKLISTED), 'biome': 'minecraft:deep_ocean', 'base': {},
                            'effective': {}, 'admits_custom': False},
            'non_target': {'pos': list(NON_TARGET), 'biome': 'minecraft:plains', 'base': LAND_ROWS,
                           'effective': LAND_ROWS, 'admits_custom': False},
        },
    }


def _verify_meta(meta, phase):
    _need(type(meta) is dict, f'{phase}: missing worldgen envelope')
    for name, value in {'schema': 'rb-r73-data/v1', 'status': 'COMPLETE', 'phase': phase, 'world': WORLD}.items():
        _need(meta.get(name) == value, f'{phase}: wrong envelope {name}')
    run, player, tick = (meta.get(key) for key in ('run', 'player', 'world_tick'))
    _need(type(run) is str and re.fullmatch(r'[0-9a-f]{32}', run) is not None
          and type(player) is str and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', player) is not None
          and player != '00000000-0000-0000-0000-000000000000'
          and type(tick) is int and 0 < tick < 2**63, f'{phase}: invalid nonce, owner or world clock')
    return run, player, tick


def validate_pair(write_evidence, read_evidence, write_meta, read_meta):
    writer, reader = _verify_meta(write_meta, 'write'), _verify_meta(read_meta, 'read')
    _need(writer[:2] == reader[:2] and reader[2] > writer[2], 'Worldgen pair is not the same reopened world and owner')
    _exact(write_evidence, _expected('write', INITIAL_TICKS), 'write/worldgen')
    # Nest residents can age twice per world tick (four with a keeper), but cannot be replaced or reordered.
    delta = reader[2] - writer[2]
    allowed = tuple(range(initial, min(initial + 4 * delta + 1, 2 * HIVE_TIME), 2) for initial in INITIAL_TICKS)
    _exact(read_evidence, _expected('read', allowed), 'read/worldgen')
    residents = read_evidence['sites']['target']['after']['residents']
    _need(len({row['elapsed'] - start for row, start in zip(residents, INITIAL_TICKS)}) == 1,
          'Reopened residents disagree on the intervening tick count')
    return True
