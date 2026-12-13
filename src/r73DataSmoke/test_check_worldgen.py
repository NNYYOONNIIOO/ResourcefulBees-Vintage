import copy
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import check_worldgen as checker

BEE = 'resourcefulbees:r73_native_worldgen_bee'
TARGET = [5239, 224, 5227]
DENIED = [5430, 224, 5447]
PLAINS = [5233, 224, 5217]


def trace(phase, age=0):
    empty = {'block': 'minecraft:air', 'support': 'minecraft:stone', 'nest_count': 0, 'residents': [], 'population': True}
    populated = dict(empty, block='resourcefulbees:nest/prismarine/1', facing='west',
                     tile='resourcefulbees:tiered_beehive', nest_count=1, residents=[
        {'entity_data': {'id': BEE}, 'elapsed': 9859 + age, 'minimum': 24000},
        {'entity_data': {'id': BEE}, 'elapsed': 2463 + age, 'minimum': 24000},
    ])
    default = {f'resourcefulbees:{name}_bee': [8, 1, 3] for name in
               'beeper coal diamond iron lapis redstone rgbee skeleton zombee'.split()}
    default['resourcefulbees:dungeon_bee'] = [8, 1, 1]
    writing = phase == 'write'
    site_flags = {'preloaded': False, 'present_on_disk_before': not writing,
                  'source': 'forge_population' if writing else 'anvil_disk_load'}
    if writing:
        site_flags['before_population'] = dict(empty, population=False)
    return {
        'schema': 'rb-r73-worldgen/v1', 'phase': phase, 'registered_bee': BEE, 'world_seed': 9983436,
        'world_type': 'default', 'dimension': 0, 'hive_time': 12000,
        'sites': {'target': dict(site_flags, pos=TARGET, chunk=[327, 326], after=populated),
                  'blacklisted': dict(site_flags, pos=DENIED, chunk=[339, 340], after=empty)},
        'spawn_tables': {
            'target': {'pos': TARGET, 'biome': 'minecraft:ocean', 'base': {}, 'effective': {BEE: [37, 2, 4]},
                       'admits_custom': True},
            'blacklisted': {'pos': DENIED, 'biome': 'minecraft:deep_ocean', 'base': {}, 'effective': {},
                            'admits_custom': False},
            'non_target': {'pos': PLAINS, 'biome': 'minecraft:plains', 'base': default, 'effective': copy.deepcopy(default),
                           'admits_custom': False},
        },
    }


def envelope(phase, tick):
    return {'schema': 'rb-r73-data/v1', 'run': '9f' * 16, 'phase': phase, 'status': 'COMPLETE', 'world': 'rb112-r73-data',
            'world_tick': tick, 'player': '22222222-3333-4444-aaaa-bbbbbbbbbbbb'}


class WorldgenPairTest(unittest.TestCase):
    def setUp(self):
        self.writer, self.reader = trace('write'), trace('read', age=8)
        self.writer_meta, self.reader_meta = envelope('write', 25), envelope('read', 51)

    def check(self):
        return checker.validate_pair(self.writer, self.reader, self.writer_meta, self.reader_meta)

    def test_accepts_native_pair_with_and_without_occupation_age(self):
        self.assertIs(self.check(), True)
        self.reader = trace('read')
        self.assertIs(self.check(), True)

    def test_rejects_missing_or_false_spawn_witness(self):
        for field, replacement in [('admits_custom', False), ('admits_custom', 1), ('effective', {}),
                                   ('effective', {BEE: [37, 2, 3]}), ('base', {BEE: [37, 2, 4]})]:
            with self.subTest(field=field, value=replacement):
                self.writer = trace('write')
                self.writer['spawn_tables']['target'][field] = replacement
                with self.assertRaisesRegex(ValueError, 'spawn_tables/target'):
                    self.check()
        del self.reader['spawn_tables']
        with self.assertRaises(ValueError):
            self.check()

    def test_rejects_blacklist_and_default_regressions(self):
        self.reader['spawn_tables']['blacklisted']['effective'][BEE] = [37, 2, 4]
        with self.assertRaisesRegex(ValueError, '/blacklisted/effective'):
            self.check()
        self.reader = trace('read')
        del self.reader['spawn_tables']['non_target']['effective']['resourcefulbees:coal_bee']
        with self.assertRaisesRegex(ValueError, '/non_target/effective'):
            self.check()

    def test_rejects_missing_population_or_nonempty_precondition(self):
        site = self.writer['sites']['target']
        site['before_population']['population'] = True
        with self.assertRaisesRegex(ValueError, '/before_population/population'):
            self.check()
        site['before_population']['population'] = False
        site['after']['nest_count'] = True
        with self.assertRaisesRegex(ValueError, '/after/nest_count'):
            self.check()
        site['after']['nest_count'] = 1
        del site['after']['tile']
        with self.assertRaisesRegex(ValueError, '/after'):
            self.check()

    def test_rejects_wrong_chunk_position_or_regeneration_on_read(self):
        self.reader['sites']['target']['pos'] = [5239, 224, 5228]
        with self.assertRaisesRegex(ValueError, '/target/pos'):
            self.check()
        self.reader = trace('read')
        self.reader['sites']['target']['source'] = 'forge_population'
        with self.assertRaisesRegex(ValueError, '/target/source'):
            self.check()
        self.reader = trace('read')
        self.reader['sites']['blacklisted']['present_on_disk_before'] = False
        with self.assertRaisesRegex(ValueError, '/blacklisted/present_on_disk_before'):
            self.check()

    def test_rejects_replaced_reordered_or_changed_resident(self):
        for field, value in [('entity_data', {'id': 'resourcefulbees:coal_bee'}), ('elapsed', 9858),
                             ('elapsed', 9859 + 106), ('elapsed', 9859 + 3), ('minimum', 23999)]:
            with self.subTest(field=field, value=value):
                self.reader = trace('read', age=8)
                self.reader['sites']['target']['after']['residents'][0][field] = value
                with self.assertRaisesRegex(ValueError, 'residents'):
                    self.check()
        self.reader = trace('read', age=8)
        self.reader['sites']['target']['after']['residents'].reverse()
        with self.assertRaisesRegex(ValueError, 'residents'):
            self.check()
        self.reader = trace('read', age=8)
        self.reader['sites']['target']['after']['residents'][1]['elapsed'] += 2
        with self.assertRaisesRegex(ValueError, 'intervening tick count'):
            self.check()

    def test_rejects_envelope_mismatch_and_int_coercion(self):
        for key, value in [('run', 'cd' * 16), ('player', '44444444-3333-4444-aaaa-bbbbbbbbbbbb'),
                           ('world_tick', True), ('world_tick', 25), ('world', 'different-world'), ('phase', 'write')]:
            with self.subTest(key=key, value=value):
                self.reader_meta = envelope('read', 51)
                self.reader_meta[key] = value
                with self.assertRaises(ValueError):
                    self.check()
        self.reader_meta = envelope('read', 51)
        self.reader['dimension'] = False
        with self.assertRaisesRegex(ValueError, '/dimension'):
            self.check()


class ProvisioningTest(unittest.TestCase):
    def test_provisioning_writes_only_our_fixture(self):
        profile = Path('owned-profile')
        files = {}

        class Output(io.StringIO):
            def __init__(self, path):
                super().__init__()
                self.path = path

            def __exit__(self, *exc):
                files[self.path.relative_to(profile).as_posix()] = json.loads(self.getvalue())
                return super().__exit__(*exc)

        def write(path, mode, *, encoding, newline):
            self.assertEqual((mode, encoding, newline), ('x', 'utf-8', '\n'))
            return Output(path)

        with patch.object(Path, 'is_dir', return_value=True), patch.object(checker, '_directory', side_effect=lambda path: path), \
                patch.object(checker.os.path, 'lexists', return_value=False), patch.object(Path, 'open', new=write):
            checker.prepare(profile)
        pack = 'saves/rb112-r73-data/datapacks/rb-r73-native-worldgen'
        startup = 'config/resourcefulbees/bees/r73_native_worldgen.json'
        tag = f'{pack}/data/r73_fixture/tags/worldgen/biome/inhabited_ocean.json'
        modifier = f'{pack}/data/r73_fixture/neoforge/biome_modifier/r73_native_ocean.json'
        self.assertEqual(set(files), {startup, f'{pack}/pack.mcmeta', tag, modifier})
        self.assertEqual(files[startup]['resourcefulbees:core/v1']['maxTimeInHive'], 12000)
        self.assertEqual(files[tag]['values'], ['minecraft:ocean', 'minecraft:deep_ocean'])
        self.assertEqual(files[modifier], {'type': 'resourcefulbees:spawns', 'whitelist': '#r73_fixture:inhabited_ocean',
                                          'blacklist': ['minecraft:deep_ocean'], 'spawn': {'type': BEE, 'weight': 37,
            'count': {'type': 'minecraft:uniform', 'min_inclusive': 2, 'max_inclusive': 4}}})

    def test_provisioning_rejects_existing_world_without_writing(self):
        with patch.object(Path, 'is_dir', return_value=True), patch.object(checker, '_directory', side_effect=lambda path: path), \
                patch.object(checker.os.path, 'lexists', side_effect=lambda path: path.name == 'level.dat'), \
                patch.object(Path, 'open') as open_path:
            with self.assertRaisesRegex(ValueError, 'unused world'):
                checker.prepare(Path('owned-profile'))
            open_path.assert_not_called()


if __name__ == '__main__':
    unittest.main()
