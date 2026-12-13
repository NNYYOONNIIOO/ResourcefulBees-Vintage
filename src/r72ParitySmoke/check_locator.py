"""Strict contract for the native R72 Bee Locator measurement row."""
from hashlib import sha256

COAL = 'resourcefulbees:coal_bee'
EMERALD = 'resourcefulbees:emerald_bee'
PLAINS = 'minecraft:plains'
FIXTURE = 'data/resourcefulbees/neoforge/biome_modifier/r72_locator_plains_emerald.json'
FIXTURE_BYTES = (b'{"type":"resourcefulbees:spawns","whitelist":["minecraft:plains"],'
                 b'"spawn":{"type":"resourcefulbees:emerald_bee","weight":8,'
                 b'"count":{"type":"minecraft:uniform","min_inclusive":1,"max_inclusive":3}}}\n')
FIXTURE_SHA = sha256(FIXTURE_BYTES).hexdigest()
ITEM = 'resourcefulbees:bee_locator'


def require(ok, message):
    if not ok:
        raise ValueError(f'locator: {message}')


def exact(actual, expected, path):
    require(type(actual) is type(expected), f'{path}: expected {type(expected).__name__}, got {type(actual).__name__}')
    if type(expected) is dict:
        require(actual.keys() == expected.keys(), f'{path}: wrong fields: {sorted(actual)}')
        for key, value in expected.items():
            exact(actual[key], value, f'{path}.{key}')
    elif type(expected) is list:
        require(len(actual) == len(expected), f'{path}: wrong length: {len(actual)}')
        for index, (got, wanted) in enumerate(zip(actual, expected)):
            exact(got, wanted, f'{path}[{index}]')
    else:
        require(actual == expected, f'{path}: expected {expected!r}, got {actual!r}')


def validate(row, world):
    require(type(row) is dict and type(world) is dict, 'expected raw evidence and world objects')
    require(world.get('world') == 'rb112-r72-parity' and world.get('seed') == 9983436
            and world.get('transport') == 'integrated_local_channel'
            and world.get('terrain') == 'prepared_stone_platforms', 'wrong native R72 world')
    start, reload_tick, end = (world.get(key) for key in ('start_tick', 'native_reload_tick', 'end_tick'))
    require(all(type(tick) is int for tick in (start, reload_tick, end)) and start > 0
            and reload_tick == start and end - start == 400 and world.get('vanilla_loot_refreshed') is True,
            'missing R72 native ticks or reload control')
    origin = row.get('origin')
    require(type(origin) is list and len(origin) == 3 and all(type(value) is int for value in origin), 'invalid origin')
    x, y, z = origin
    require(-30_000_000 <= x < 30_000_000 and 0 <= y < 256 and -30_000_000 <= z < 30_000_000,
            'origin outside the native Overworld')
    sample = [(x // 16) * 16 + 8, y, (z // 16) * 16 + 8]
    cleanup = row.get('cleanup')
    require(type(cleanup) is dict and type(cleanup.get('selected_before')) is int
            and 0 <= cleanup['selected_before'] < 9, 'invalid selected hotbar slot')
    selected = cleanup['selected_before']
    pool = {'biome': PLAINS, 'coal_row': True, 'emerald_row': False,
            'coal_candidate': True, 'emerald_candidate': False}
    coal = {'pos': sample, 'bee': COAL, 'biome': PLAINS, 'dimension': 0,
            'dimension_name': 'minecraft:overworld'}

    def state(offset, cooldown, binding=None, target=None):
        value = {'offset': offset, 'slot': 9, 'item': ITEM, 'count': 1,
                 'cooldown': cooldown, 'binding_key': binding is not None}
        if binding is not None:
            value['binding'] = binding
        if target is not None:
            value.update(target=target, accepted=True)
        return value

    coal_hit, emerald_start, exhausted = (row.get(key) for key in ('coal_hit', 'emerald_start', 'emerald_exhausted'))
    require(type(coal_hit) is dict and type(emerald_start) is dict and type(exhausted) is dict,
            'missing native search observations')
    hit_tick, emerald_tick, exhausted_tick = (coal_hit.get('offset'), emerald_start.get('offset'), exhausted.get('offset'))
    require(type(hit_tick) is int and 1 < hit_tick <= 1 + 6 and emerald_tick == hit_tick
            and type(exhausted_tick) is int and emerald_tick < exhausted_tick <= emerald_tick + 6,
            'native sample/exhaustion tick sequence changed')
    retained = row.get('emerald_retained')
    require(type(retained) is dict and type(retained.get('offset')) is int
            and emerald_tick < retained['offset'] < exhausted_tick,
            'missing retained-binding observation before exhaustion')

    expected = {
        'schema': 'rb-r72-locator/v1', 'range': 1, 'mob_spawning': False,
        'registered_bees': [COAL, EMERALD],
        'fixture_after_reload': {'path': FIXTURE, 'sha256': FIXTURE_SHA},
        'origin': origin, 'sample': sample, 'pool_before': pool, 'pool_after': pool,
        'coal_start': state(1, False, target=COAL), 'coal_hit': state(hit_tick, True, coal),
        'emerald_start': state(emerald_tick, False, coal, EMERALD),
        'emerald_exhausted': state(exhausted_tick, True),
        'cleanup': {'slot': 9, 'count': 0, 'cooldown': False, 'selected_before': selected,
                    'selected_after': selected, 'player_position_unchanged': True},
    }
    expected['emerald_retained'] = state(retained['offset'], False, coal)
    exact(row, expected, 'evidence')
    require((x >> 4, z >> 4) == (sample[0] >> 4, sample[2] >> 4),
            'sample is not the player origin chunk center')


if __name__ == '__main__':
    import unittest

    class LocatorContract(unittest.TestCase):
        def setUp(self):
            self.world = {'world': 'rb112-r72-parity', 'seed': 9983436, 'transport': 'integrated_local_channel',
                          'terrain': 'prepared_stone_platforms', 'start_tick': 47, 'native_reload_tick': 47,
                          'end_tick': 447, 'vanilla_loot_refreshed': True}
            self.binding = {'pos': [-8, 4, 24], 'bee': COAL, 'biome': PLAINS,
                            'dimension': 0, 'dimension_name': 'minecraft:overworld'}
            self.pool = {'biome': PLAINS, 'coal_row': True, 'emerald_row': False,
                         'coal_candidate': True, 'emerald_candidate': False}
            self.row = {
                'schema': 'rb-r72-locator/v1', 'range': 1, 'mob_spawning': False,
                'registered_bees': [COAL, EMERALD],
                'fixture_after_reload': {'path': FIXTURE, 'sha256': FIXTURE_SHA},
                'origin': [-1, 4, 17], 'sample': [-8, 4, 24],
                'pool_before': self.pool.copy(), 'pool_after': self.pool.copy(),
                'coal_start': {'offset': 1, 'slot': 9, 'item': ITEM, 'count': 1, 'cooldown': False,
                               'binding_key': False, 'target': COAL, 'accepted': True},
                'coal_hit': {'offset': 2, 'slot': 9, 'item': ITEM, 'count': 1, 'cooldown': True,
                             'binding_key': True, 'binding': self.binding.copy()},
                'emerald_start': {'offset': 2, 'slot': 9, 'item': ITEM, 'count': 1, 'cooldown': False,
                                  'binding_key': True, 'binding': self.binding.copy(),
                                  'target': EMERALD, 'accepted': True},
                'emerald_retained': {'offset': 3, 'slot': 9, 'item': ITEM, 'count': 1, 'cooldown': False,
                                     'binding_key': True, 'binding': self.binding.copy()},
                'emerald_exhausted': {'offset': 4, 'slot': 9, 'item': ITEM, 'count': 1,
                                      'cooldown': True, 'binding_key': False},
                'cleanup': {'slot': 9, 'count': 0, 'cooldown': False, 'selected_before': 2,
                            'selected_after': 2, 'player_position_unchanged': True},
            }

        def test_exact_witness(self):
            validate(self.row, self.world)

        def test_fixture_registration_and_reload_are_required(self):
            for key, value in (('fixture_after_reload', {'path': FIXTURE, 'sha256': '0' * 64}),
                               ('registered_bees', [COAL]), ('mob_spawning', True)):
                with self.subTest(key=key), self.assertRaises(ValueError):
                    validate(dict(self.row, **{key: value}), self.world)
            with self.assertRaisesRegex(ValueError, 'reload'):
                validate(self.row, dict(self.world, native_reload_tick=46))

        def test_range_sample_pool_and_candidates_are_measured(self):
            for key, value in (('range', True), ('sample', [8, 4, 24]),
                               ('pool_before', dict(self.pool, coal_row=False)),
                               ('pool_after', dict(self.pool, emerald_candidate=True))):
                with self.subTest(key=key), self.assertRaises(ValueError):
                    validate(dict(self.row, **{key: value}), self.world)

        def test_binding_retention_and_exhaustion_are_required(self):
            with self.assertRaisesRegex(ValueError, 'retained-binding'):
                validate({key: value for key, value in self.row.items() if key != 'emerald_retained'}, self.world)
            for key, changes in (
                    ('coal_hit', {'binding': dict(self.binding, dimension_name='minecraft:the_nether')}),
                    ('coal_hit', {'count': False}), ('coal_hit', {'slot': 40}),
                    ('emerald_start', {'accepted': False}),
                    ('emerald_retained', {'binding_key': False}),
                    ('emerald_exhausted', {'offset': 4.0}),
                    ('emerald_exhausted', {'cooldown': False}),
                    ('emerald_exhausted', {'binding': self.binding})):
                with self.subTest(key=key, changes=changes), self.assertRaises(ValueError):
                    validate(dict(self.row, **{key: dict(self.row[key], **changes)}), self.world)

        def test_cleanup_restores_slot_cooldown_selection_and_position(self):
            for changes in ({'count': 1}, {'cooldown': True}, {'selected_after': 3},
                            {'slot': 40}, {'player_position_unchanged': False}):
                with self.subTest(changes=changes), self.assertRaises(ValueError):
                    validate(dict(self.row, cleanup=dict(self.row['cleanup'], **changes)), self.world)

    unittest.main()
