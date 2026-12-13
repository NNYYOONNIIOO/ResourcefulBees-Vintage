"""Provision and independently replay R74's native candidate / directed CheckSpawn witness.

This deliberately does not measure natural births or their frequency. In particular, the
wet probes also fail the ordinary liquid-collision control; *wet_only versus startup*
is the isolated fluid-predicate contrast on the very same collision-free dry cell.
"""

import hashlib
import json
import os
from pathlib import Path
import re
import stat

SCHEMA = 'rb-r74-location/v1'
SCOPE = 'native_potential_spawns_and_directed_check_spawn_not_births'
WORLD, SEED = 'rb112-r74-worldgen', 9983436
BEE, HIVE_TIME = 'resourcefulbees:r74_location_bee', 12_000
PACK = f'saves/{WORLD}/datapacks/rb-r74-location'
DATA = f'{PACK}/data/r74_fixture'
MODIFIER = f'{DATA}/neoforge/biome_modifier/r74_location.json'
BOOTSTRAP = 'config/resourcefulbees/bees/r74_location.json'
DRY_TAG, WATER_TAG = f'{DATA}/tags/fluid/dry.json', f'{DATA}/tags/fluid/water.json'
AIR, WIRE, STONE = 'minecraft:air', 'minecraft:redstone_wire', 'minecraft:stone'
TARGET = (5239, 224, 5227)
WEIGHT, CHANGED_WEIGHT, BAD_WEIGHT = 37, 53, 97
DRY, WET = '#r74_fixture:dry', '#r74_fixture:water'
STAGES = ('startup', 'wet_only', 'changed', 'malformed', 'repaired')
CATEGORY = 'RESOURCEFULBEES_BEE'


def _need(condition, message):
    if not condition:
        raise ValueError(message)


def _directory(path, *, create=True):
    """Check each directory before using it as a parent; never follow a junction/symlink."""
    if not os.path.lexists(path):
        _need(create, f'Missing owned fixture directory: {path}')
        path.mkdir()
    info = path.lstat()
    _need(stat.S_ISDIR(info.st_mode)
          and not (getattr(info, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400))
          and path.resolve(strict=True) == path.absolute(), f'Not a private fixture directory: {path}')
    return path


def _rule(weight=WEIGHT, block=AIR, fluids=DRY, x=TARGET[0]):
    return {'type': 'resourcefulbees:spawns', 'whitelist': '#minecraft:is_overworld',
            'spawn': {'type': BEE, 'weight': weight,
                      'count': {'type': 'minecraft:uniform', 'min_inclusive': 2, 'max_inclusive': 4}},
            'spawnPredicate': {'dimension': 'minecraft:overworld',
                               'position': {'x': x, 'y': {'min': TARGET[1], 'max': TARGET[1]}, 'z': TARGET[2]},
                               'block': {'blocks': [block]}, 'fluid': {'fluids': fluids}}}


def _bootstrap():
    return {'resourcefulbees:core/v1': {'maxTimeInHive': HIVE_TIME},
            'resourcefulbees:rendering/v1': {'texture': 'ores/coal/coal_bee'}}


def _tag(values):
    return {'values': list(values)}


def _fixture():
    return {BOOTSTRAP: _bootstrap(),
            f'{PACK}/pack.mcmeta': {'pack': {'pack_format': 48, 'description': 'R74 native location witness'}},
            DRY_TAG: _tag(['minecraft:empty']), WATER_TAG: _tag(['minecraft:water', 'minecraft:flowing_water']),
            MODIFIER: _rule()}


def _bytes(value):
    return (json.dumps(value, indent=2, allow_nan=False) + '\n').encode('utf-8')


def prepare(profile: Path):
    """Create only this lane's startup definition and world pack, before native world creation.

    Other fixture packs can coexist. A used world, linked parent, colliding bee file or
    pack root is refused. Files are created exclusively, never overwritten.
    """
    profile = _directory(Path(profile).absolute(), create=False)
    world = _directory(_directory(profile / 'saves') / WORLD)
    _need(all(child.name == 'datapacks' for child in world.iterdir()), 'R74 provisioning requires an unused world')
    packs = _directory(world / 'datapacks')
    bees = _directory(_directory(_directory(profile / 'config') / 'resourcefulbees') / 'bees')
    bee = profile / BOOTSTRAP
    pack = profile / PACK
    _need(bee.parent == bees and pack.parent == packs, 'Unexpected fixture path')
    _need(not os.path.lexists(bee) and not os.path.lexists(pack), 'R74 fixture already exists')
    # Keep the existing profile/other packs intact if staging is refused; do not clean up user paths.
    _directory(pack)
    for relative, value in _fixture().items():
        target = profile / relative
        parent = profile
        for component in target.parent.relative_to(profile).parts:
            parent = _directory(parent / component)
        with target.open('xb') as stream:
            stream.write(_bytes(value))


def _exact(actual, expected, label):
    """Strict JSON comparison (in Python, True == 1 == 1.0 otherwise)."""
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


def _fields(value, keys, label):
    _need(type(value) is dict and value.keys() == set(keys), f'{label}: missing or unexpected fields')


def _rows(rows, label):
    _need(type(rows) is list and len(rows) <= 128, f'{label}: wrong row list')
    seen = set()
    for index, row in enumerate(rows):
        field = f'{label}/{index}'
        _need(type(row) is list and len(row) == 4, f'{field}: expected entity, weight, min, max')
        entity, weight, minimum, maximum = row
        _need(type(entity) is str and re.fullmatch(r'resourcefulbees:[a-z0-9_./-]+', entity) is not None
              and entity not in seen, f'{field}: foreign or duplicate entity row')
        _need(all(type(n) is int for n in (weight, minimum, maximum))
              and 0 < weight <= 2**31 - 1 and 0 < minimum <= maximum <= 2**31 - 1, f'{field}: invalid weight/count')
        seen.add(entity)
    return rows


def _pool(value, weight, label):
    _fields(value, ('biome', 'base', 'effective', 'base_after', 'native_membership'), label)
    biome = value['biome']
    # Do not assume an artificially set ocean or any specific seed column biome here. The real
    # legacy Overworld column is read by the witness, and must remain stable throughout the matrix.
    _need(type(biome) is str and re.fullmatch(r'(?:minecraft|farmers_future_delight):[a-z0-9_]+', biome) is not None
          and biome not in ('minecraft:hell', 'minecraft:sky', 'farmers_future_delight:crimson_forest',
                            'farmers_future_delight:warped_forest', 'farmers_future_delight:soul_sand_valley',
                            'farmers_future_delight:basalt_deltas'), f'{label}: not a native Overworld biome')
    base = _rows(value['base'], label + '/base')
    live = _rows(value['effective'], label + '/effective')
    _need(all(row[0] != BEE for row in base), f'{label}: custom row leaked into biome registry')
    _exact([row for row in live if row[0] == BEE], [[BEE, weight, 2, 4]], label + '/candidate')
    _exact([row for row in live if row[0] != BEE], base, label + '/other_candidates')
    _exact(value['base_after'], base, label + '/base_after')
    _exact(value['native_membership'], True, label + '/native_membership')


def _early(value):
    label = 'early'
    _fields(value, ('event', 'before_server_starting', 'world', 'dimension', 'server_thread', 'chunk', 'pos',
                    'rb_server_command_registered', 'loaded_chunks_before', 'pool', 'loaded_chunks_after'), label)
    for key, expected in {'event': 'ChunkEvent.Load', 'before_server_starting': True, 'world': WORLD,
                          'dimension': 0, 'server_thread': True, 'rb_server_command_registered': False}.items():
        _exact(value[key], expected, label + '/' + key)
    chunk = value['chunk']
    _need(type(chunk) is list and len(chunk) == 2 and all(type(n) is int and abs(n) < 1_875_000 for n in chunk),
          'early/chunk: invalid native chunk indices')
    _exact(value['pos'], [chunk[0] * 16 + 8, 64, chunk[1] * 16 + 8], 'early/pos')
    count = value['loaded_chunks_before']
    _need(type(count) is int and 0 < count <= 1_000_000, 'early: no loaded native chunk')
    _exact(value['loaded_chunks_after'], count, 'early/loaded_chunks_after')
    _pool(value['pool'], WEIGHT, 'early/pool')


def _cases():
    result = {'target_air': (TARGET, AIR, -1), 'target_wire': (TARGET, WIRE, -1),
              'target_water_source': (TARGET, 'minecraft:water', 0),
              'target_water_flowing': (TARGET, 'minecraft:flowing_water', 3)}
    for index, axis in enumerate('xyz'):
        outside = tuple(coord + int(i == index) for i, coord in enumerate(TARGET))
        for name, block in (('air', AIR), ('wire', WIRE)):
            result[f'outside_{axis}_{name}'] = (outside, block, -1)
    return result


def _controls(pos, block, level, result):
    wet = level >= 0
    return {'pos': list(pos), 'entity_position': [pos[0] + .5, float(pos[1]), pos[2] + .5], 'entity': BEE,
            'loaded': True, 'support': STONE, 'head': AIR, 'feet': block, 'foot_meta': level if wet else 0,
            'liquid_material': wet, 'liquid_level': level, 'ffd_fluid_block': block if wet else AIR,
            'ffd_fluid_level': level, 'contains_liquid': wet, 'block_collision_free': True,
            'entity_collision_free': True, 'inserted_before': False, 'inserted_after': False, 'check_spawn': result}


def _observations(value, stage, label):
    cases = _cases()
    _fields(value, cases, label)
    target = ('target_wire' if stage in ('changed', 'malformed') else 'target_air'
              if stage in ('startup', 'repaired') else None)
    weight = CHANGED_WEIGHT if stage in ('changed', 'malformed') else WEIGHT
    for key, (pos, block, level) in cases.items():
        expected = _controls(pos, block, level, 'ALLOW' if key == target else 'DENY')
        observed = value[key]
        field = label + '/' + key
        _fields(observed, (*expected, 'pool'), field)
        for name, control in expected.items():
            _exact(observed[name], control, field + '/' + name)
        _pool(observed['pool'], weight, field + '/pool')

    # The pool remains a biome candidate list even when the directed position check denies it.
    # At identical x/z (even changed y and wet/air/wire feet), native Overworld biome and rows agree.
    by_column = {}
    for key, (pos, _, _) in cases.items():
        column = pos[0], pos[2]
        pool = value[key]['pool']
        _exact(pool, by_column.setdefault(column, pool), label + '/' + key + '/column_pool')


def _reload(reload, invalid, label):
    _fields(reload, ('command', 'command_class', 'manager_class', 'sender', 'feedback_enabled',
                     'dispatch_count', 'stats', 'feedback'), label)
    for key, expected in {'command': '/reload', 'command_class': 'net.minecraft.command.CommandReload',
                          'manager_class': 'net.minecraft.server.integrated.IntegratedServerCommandManager',
                          'sender': 'rb-r74-location', 'dispatch_count': 1}.items():
        _exact(reload[key], expected, label + '/' + key)
    _need(type(reload['feedback_enabled']) is bool, label + '/feedback_enabled: expected boolean')
    # Forge 2859 returns one on cancelled CommandEvent too, before setCommandStat. Require the
    # real error feedback from the malformed holder and absence of native completion stats.
    if invalid:
        _exact(reload['stats'], {}, label + '/stats')
        feedback = reload['feedback']
        _need(type(feedback) is list and len(feedback) == 1, label + '/feedback: expected one rejection')
        _fields(feedback[0], ('kind', 'value'), label + '/feedback/0')
        _exact(feedback[0]['kind'], 'literal', label + '/feedback/0/kind')
        message = feedback[0]['value']
        prefix = 'Resourceful Bees kept the previous server resources: Invalid bee spawn modifier r74_fixture:r74_location at '
        suffix = ': spawnPredicate.fluid.fluids must be a string'
        _need(type(message) is str and len(message) < 8192 and message.startswith(prefix) and message.endswith(suffix)
              and message[len(prefix):-len(suffix)].replace('\\', '/').endswith('/' + MODIFIER),
              label + '/feedback: wrong reload rejection')
    else:
        _exact(reload['stats'], {'AFFECTED_ENTITIES': 1, 'SUCCESS_COUNT': 1}, label + '/stats')
        _exact(reload['feedback'], [{'kind': 'translation', 'value': 'commands.reload.success'}]
               if reload['feedback_enabled'] else [], label + '/feedback')


def _rules():
    return [_rule(), _rule(fluids=WET), _rule(CHANGED_WEIGHT, WIRE),
            _rule(BAD_WEIGHT, AIR, {'values': ['minecraft:empty']}, TARGET[0] + 1), _rule()]


def _metadata():
    return {'schema': SCHEMA, 'scope': SCOPE, 'world': WORLD, 'world_seed': SEED, 'world_type': 'default',
            'dimension': 0, 'registered_bee': BEE, 'hive_time': HIVE_TIME, 'category': CATEGORY, 'forge_build': 2859,
            'ffd_version': '1.7.1', 'java_specification': '1.8', 'integrated': True, 'server_thread': True}


def _pack_evidence():
    digest = hashlib.sha256(_bytes(_rule())).hexdigest()
    return {'modifier': MODIFIER, 'initial_sha256': digest, 'final_sha256': digest, 'bootstrap': _bootstrap(),
            'dry_tag': _tag(['minecraft:empty']), 'water_tag': _tag(['minecraft:water', 'minecraft:flowing_water'])}


def _normalized_pool(pool):
    # Compare full native and effective rows, including order, across successful weight changes.
    return dict(pool, effective=[[row[0], WEIGHT, *row[2:]] if row[0] == BEE else row for row in pool['effective']])


def validate(evidence):
    """Raise ValueError on any incomplete, contradictory or unexpected witness; return True on success."""
    meta = _metadata()
    _fields(evidence, (*meta, 'early', 'pack', 'steps'), 'location')
    for key, expected in meta.items():
        _exact(evidence[key], expected, 'location/' + key)
    _exact(evidence['pack'], _pack_evidence(), 'location/pack')
    _early(evidence['early'])
    steps = evidence['steps']
    _need(type(steps) is list and len(steps) == len(STAGES), 'location/steps: incomplete reload sequence')
    for step, name, rule in zip(steps, STAGES, _rules()):
        label = 'steps/' + name
        keys = ('stage', 'rule', 'observations') if name == 'startup' else ('stage', 'rule', 'observations', 'reload')
        _fields(step, keys, label)
        _exact(step['stage'], name, label + '/stage')
        _exact(step['rule'], rule, label + '/rule')
        if name != 'startup':
            _reload(step['reload'], name == 'malformed', label + '/reload')
        _observations(step['observations'], name, label + '/observations')

    initial, wet_only, changed, malformed, repaired = (step['observations'] for step in steps)
    for case, original in initial.items():
        # No unrelated pool change (or weight-order change) may be hidden in the reload sequence.
        for name, current in (('wet_only', wet_only), ('changed', changed)):
            _exact(_normalized_pool(current[case]['pool']), original['pool'], f'steps/{name}/{case}/pool_preservation')
    _exact(malformed, changed, 'steps/malformed/exact_previous_candidate_and_position_layer')
    _exact(repaired, initial, 'steps/repaired/exact_startup_candidate_and_position_layer')
    return True
