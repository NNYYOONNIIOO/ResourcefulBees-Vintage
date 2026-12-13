"""R76 fixture provisioning and independent cold validation of live Forge consumers."""

from hashlib import sha256
from pathlib import Path

from check_location import (_bytes, _controls, _directory, _exact, _fields, _need, _reload, _rows,
                            AIR, CATEGORY, SEED, WORLD)

TRACE_SECTION = 'data'
TRACE_SCHEMA = 'rb-r76-data-smoke/v1'
RECEIPT_SCHEMA = 'rb-r76-data-receipt/v1'
SCOPE = 'native_fluid_capability_pools_and_directed_check_spawn_not_births'
LOW, HIGH = (f'saves/{WORLD}/datapacks/{pack}' for pack in ('10-rb-r76-data-low', '20-rb-r76-data-high'))
MODIFIERS = f'{HIGH}/data/r76_fixture/neoforge/biome_modifier'
COAL_FILE = 'data/resourcefulbees/neoforge/biome_modifier/coal.json'
A_TAG, B_TAG = f'{HIGH}/data/c/tags/fluid/honey.json', f'{HIGH}/data/r76_fixture/tags/fluid/b.json'
CONDITIONAL, OCEAN_IRON = f'{HIGH}/{COAL_FILE}', f'{MODIFIERS}/iron_ocean.json'
LATER = f'{MODIFIERS}/zz_iron_gate.json'
STAGES = ('startup', 'required_edge', 'disabled', 'unprojectable', 'later_gate', 'restored')
COAL, IRON, LAPIS = (f'resourcefulbees:{name}_bee' for name in ('coal', 'iron', 'lapis'))
PLAINS, OCEAN = 'minecraft:plains', 'farmers_future_delight:lukewarm_ocean'
LAND_PAD, SEA_PAD, ABOVE_PAD = (168, 224, 248), (5239, 224, 5227), (5239, 225, 5227)
GENERATOR_POS = [172, 224, 248]
AMOUNT = 128


def _modifier(species, biome, weight):
    return {'type': 'resourcefulbees:spawns', 'whitelist': biome,
            'spawn': {'type': species, 'weight': weight,
                      'count': {'type': 'minecraft:uniform', 'min_inclusive': 2, 'max_inclusive': 4}}}


def fixture(stage='startup'):
    """The only active fixture files; use the same valid body on both sides of the condition flip."""
    acyclic = stage in ('startup', 'restored')
    disabled = stage in ('disabled', 'unprojectable', 'later_gate')
    coal = _modifier(COAL, PLAINS, 43)
    coal['spawnPredicate'] = {'position': {'y': 225}}
    iron = _modifier(IRON, OCEAN, 17)
    if stage in ('unprojectable', 'later_gate'):
        iron['spawnPredicate'] = {'structures': 'minecraft:ancient_city'}
    later = _modifier(IRON, OCEAN, 0)
    later['spawnPredicate'] = {'position': {'y': 224}} if stage == 'later_gate' else None
    lapis = _modifier(LAPIS, OCEAN, 31)
    lapis['spawnPredicate'] = {'fluid': {'fluids': '#r76_fixture:b'}}
    return {f'{LOW}/pack.mcmeta': {'pack': {'pack_format': 48, 'description': 'R76 low-priority coal row'}},
            f'{LOW}/{COAL_FILE}': _modifier(COAL, PLAINS, 23),
            f'{HIGH}/pack.mcmeta': {'pack': {'pack_format': 48, 'description': 'R76 live world-data witness'}},
            CONDITIONAL: {'neoforge:conditions': [{'type': 'neoforge:never' if disabled else 'neoforge:always'}],
                          'neoforge:value': coal},
            A_TAG: {'replace': True, 'values': [{'id': '#r76_fixture:b', 'required': False},
                                                'minecraft:water', 'minecraft:empty']},
            B_TAG: {'values': ['minecraft:lava'] if acyclic else ['#c:honey', 'minecraft:lava']},
            f'{MODIFIERS}/coal_ocean.json': _modifier(COAL, OCEAN, 29), OCEAN_IRON: iron,
            f'{MODIFIERS}/lapis_ocean.json': lapis, LATER: later}


def prepare(profile: Path):
    """Provision only the two new packs, inside the runner's empty disposable world."""
    profile = _directory(Path(profile).absolute(), create=False)
    world = _directory(_directory(profile / 'saves') / WORLD)
    _need(all(child.name == 'datapacks' for child in world.iterdir()), 'R76 requires an unused world')
    packs = _directory(world / 'datapacks')
    _need(not any(packs.iterdir()), 'R76 requires an empty datapacks directory')
    for relative, value in fixture().items():
        path = profile / relative
        parent = packs
        for part in path.parent.relative_to(packs).parts:
            parent = _directory(parent / part)
        with (parent / path.name).open('xb') as stream:
            stream.write(_bytes(value))


def _pads(value, stage, base_by_biome, label):
    acyclic = stage in ('startup', 'restored')
    disabled = stage in ('disabled', 'unprojectable', 'later_gate')
    iron = 'DENY' if stage == 'unprojectable' else 'ALLOW'
    above = 'DENY' if stage == 'later_gate' else iron
    cases = {'plains_coal': (PLAINS, LAND_PAD, COAL, 'DEFAULT' if disabled else 'DENY'),
             'plains_iron': (PLAINS, LAND_PAD, IRON, iron),
             'ocean_coal': (OCEAN, SEA_PAD, COAL, 'ALLOW' if disabled else 'DENY'),
             'ocean_iron': (OCEAN, SEA_PAD, IRON, iron),
             'ocean_iron_above': (OCEAN, ABOVE_PAD, IRON, above),
             'ocean_lapis': (OCEAN, SEA_PAD, LAPIS, 'DENY' if acyclic else 'ALLOW')}
    _fields(value, cases, label)
    live_by_biome = {}
    for key, (biome, pos, species, result) in cases.items():
        field = f'{label}/{key}'
        row = value[key]
        expected = _controls(pos, AIR, -1, result)
        expected['entity'] = species
        _fields(row, (*expected, 'pool'), field)
        for name, control in expected.items():
            _exact(row[name], control, f'{field}/{name}')
        pool = row['pool']
        field += '/pool'
        _fields(pool, ('biome', 'base', 'effective', 'base_after', 'native_membership'), field)
        _exact(pool['biome'], biome, field + '/biome')
        base = _rows(pool['base'], field + '/base')
        live = _rows(pool['effective'], field + '/effective')
        _exact(pool['base_after'], base, field + '/base_after')
        _exact(base, base_by_biome.setdefault(biome, base), field + '/fixed_base')
        _exact(live, live_by_biome.setdefault(biome, live), field + '/same_column')

        if biome == PLAINS:
            changed = {COAL}
            _exact([r for r in base if r[0] == COAL], [[COAL, 8, 1, 3]], field + '/base_coal')
            _exact([r for r in base if r[0] == IRON], [[IRON, 8, 1, 3]], field + '/base_iron')
            override = [] if disabled else [[COAL, 43, 2, 4]]
        else:
            changed = {COAL, IRON, LAPIS}
            _exact([r for r in base if r[0] in changed], [], field + '/base_ocean')
            override = [[COAL, 29, 2, 4], [IRON, 17, 2, 4], [LAPIS, 31, 2, 4]]
        _exact([r for r in live if r[0] in changed], override, field + '/override')
        _exact([r for r in live if r[0] not in changed], [r for r in base if r[0] not in changed], field + '/other_rows')
        _exact(pool['native_membership'], not (key == 'plains_coal' and disabled), field + '/native_membership')
    return live_by_biome


def _generator(value, stage, label):
    expected = {'pos': GENERATOR_POS, 'loaded': True, 'block': 'resourcefulbees:honey_generator',
                'tile': 'com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator', 'face': 'east', 'same_tile': True}
    _fields(value, (*expected, 'capacity', 'fills'), label)
    for key, fact in expected.items():
        _exact(value[key], fact, f'{label}/{key}')
    _need(type(value['capacity']) is int and AMOUNT <= value['capacity'] <= 2**31 - 1, label + '/capacity: too small')
    fills = value['fills']
    _fields(fills, ('water', 'lava', 'resourcefulbees_honey'), label + '/fills')
    for name in fills:
        accepted = name == 'water' or name == 'lava' and stage in ('startup', 'restored')
        amount = AMOUNT if accepted else 0
        stored = {'fluid': name, 'amount': amount} if accepted else None
        _exact(fills[name], {'offered': AMOUNT, 'before': None, 'simulated': amount, 'after_simulated': None,
                             'filled': amount, 'after_filled': stored, 'drained': stored, 'after_drain': None},
               f'{label}/fills/{name}')


def validate(value):
    metadata = {'scope': SCOPE, 'seed': SEED, 'dimension': 0, 'category': CATEGORY}
    _fields(value, (*metadata, 'original_sha256', 'restored_sha256', 'steps'), 'data')
    for key, fact in metadata.items():
        _exact(value[key], fact, f'data/{key}')
    digests = {path: sha256(_bytes(doc)).hexdigest() for path, doc in fixture().items()}
    for key in ('original_sha256', 'restored_sha256'):
        _exact(value[key], digests, f'data/{key}')
    steps = value['steps']
    _need(type(steps) is list and len(steps) == len(STAGES), 'data/steps: incomplete stage sequence')
    base_by_biome, observed_live = {}, {}
    tick = capacity = None
    for step, stage in zip(steps, STAGES, strict=True):
        label = f'data/{stage}'
        fields = ('stage', 'world_tick', 'pack', 'pads', 'generator')
        _fields(step, fields if stage == 'startup' else (*fields, 'reload'), label)
        _exact(step['stage'], stage, label + '/stage')
        if tick is None:
            tick = step['world_tick']
            _need(type(tick) is int and tick > 0, label + '/world_tick: expected native tick')
        _exact(step['world_tick'], tick, label + '/world_tick')
        _exact(step['pack'], fixture(stage), label + '/pack')
        if stage != 'startup':
            _reload(step['reload'], False, label + '/reload')
        observed_live[stage] = _pads(step['pads'], stage, base_by_biome, label + '/pads')
        _generator(step['generator'], stage, label + '/generator')
        if capacity is None:
            capacity = step['generator']['capacity']
        _exact(step['generator']['capacity'], capacity, label + '/generator/fixed_capacity')
    # These transitions alter only a tag edge or the species gate, not the weighted candidate list.
    for stage, anchor in zip(STAGES[1:], ('startup', 'required_edge', 'disabled', 'disabled', 'startup'), strict=True):
        for biome in (OCEAN,) if stage == 'disabled' else (PLAINS, OCEAN):
            _exact(observed_live[stage][biome], observed_live[anchor][biome], f'data/{stage}/fixed_candidates/{biome}')
    return True
