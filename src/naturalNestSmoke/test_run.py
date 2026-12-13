"""Offline receipt/Anvil-path checks only; never start Forge or claim game evidence."""
from copy import deepcopy
from pathlib import Path
import runpy
import tempfile
from types import SimpleNamespace
import unittest
from uuid import uuid4

HERE = Path(__file__).resolve().parent
RUNNER = runpy.run_path(str(HERE / 'run.py'))
ID = str(uuid4())


def sample(phase):
    fixtures = {}
    for name, (dimension, face, count, cap) in RUNNER['WITNESSES'].items():
        row = dict(dimension=dimension, pos=[-1, 96, 513], terrain_populated=True, enabled=name != 'disabled',
                   cap=cap, origin_biome='minecraft:plains', placement_biome='minecraft:plains',
                   support={'center': 'fixture-support'}, block='minecraft:air', occupants=[])
        if face:
            row.update(facing=face, block='resourcefulbees:nest/oak/1', tile_id='resourcefulbees:tiered_beehive',
                       occupants=[dict(species='resourcefulbees:coal_bee', elapsed=100, minimum=1200)
                                  for _ in range(count)])
        fixtures[name] = row
    fixtures['end-second-attempt']['occupants'] = [
        dict(species='resourcefulbees:ender_bee', elapsed=34, minimum=3600),
    ]
    occupied = fixtures['nether-third-attempt']
    occupied.update(origin_biome='minecraft:hell', placement_biome='farmers_future_delight:basalt_deltas')
    occupied['occupants'][0]['species'] = 'resourcefulbees:gold_bee'
    high, low = [-1, 184, 513], [-1, 61, 513]
    fixtures['nether-scan-256'].update(pos=high[:], empty_terrain_draw=low[:])
    heights = dict(ffd_biome_source=True, terrain_height=128, provider_actual_height=128,
                   world_actual_height=256, rb_scope_world_actual_height=256, build_min_y=0, build_max_y_inclusive=255,
                   expected_scan_min_y=10, expected_scan_max_y_exclusive=245, expected_scan_candidates=235,
                   terrain_control_candidates=107, build_draw_pos=high, terrain_draw_pos=low)
    tables = {key: [f'fixture-entry-{i}' for i in range(count)] for key, count in RUNNER['TABLES'].items()}
    nether = [f'resourcefulbees:{bee}_bee:8:1:3' for bee in ('gold', 'pigman', 'nether_quartz')]
    tables.update(nether_origin=nether[:], nether_placement=nether[:], category_cap=20,
                  end=['resourcefulbees:ender_bee:8:1:3'])
    report = dict(phase=phase, status='PASS', run_id=ID, jvm=f'{phase}@fixture', forge='14.23.5.2859', ffd='1.7.1:9983436',
                  world_seed=RUNNER['SEED'], checkpoint_tick=RUNNER['TICK'], disk_only=phase == 'read',
                  no_loose_rb_bees=True, fixtures=fixtures, spawn_tables=tables, nether_height=heights,
                  effective_side='SERVER', nether_range_registry=dict(block='resourcefulbees:nest/netherrack/1',
                      before_level_id=345 if phase == 'read' else 358, after_level_id=358))
    if phase == 'write':
        report['ender_light_gate'] = {'7': 'ALLOW', '8': 'DENY'}
        report['ender_spawn_cell'] = dict(
            pos=[2, 96, 513], loaded=True, generator='fixture-generator', species='resourcefulbees:ender_bee',
            biome='minecraft:sky', feet='minecraft:air', head='minecraft:air', substrate='minecraft:end_stone',
            liquid=False, collision_free=True, placement='ON_GROUND', placement_ok=True, generator_eligible=True,
            generator_rows=tables['end'][:], spawner_control_at_7='DEFAULT',
            light_samples={str(light): dict(block=light, sky=0, effective=light) for light in (7, 8)},
        )
    else:
        report['replay'] = {key: deepcopy(fixtures[key]) for key in RUNNER['REPLAY']}
    return report


class RunnerChecks(unittest.TestCase):
    def test_fresh_pair(self):
        write, read = sample('write'), sample('read')
        RUNNER['validate_report'](write, 'write', ID, None)
        RUNNER['validate_report'](read, 'read', ID, write)

    def test_disallow_stale_identity_and_same_jvm(self):
        write, read = sample('write'), sample('read')
        with self.assertRaisesRegex(ValueError, 'fresh PASS'):
            RUNNER['validate_report'](read, 'read', 'stale', write)
        read['jvm'] = write['jvm']
        with self.assertRaisesRegex(ValueError, 'Cold reader JVM'):
            RUNNER['validate_report'](read, 'read', ID, write)

    def test_demand_logical_server_and_restored_registry_id(self):
        write, read = sample('write'), sample('read')
        read['effective_side'] = 'CLIENT'
        with self.assertRaisesRegex(ValueError, 'runtime identity'):
            RUNNER['validate_report'](read, 'read', ID, write)
        read['effective_side'] = 'SERVER'
        read['nether_range_registry']['after_level_id'] = read['nether_range_registry']['before_level_id']
        with self.assertRaisesRegex(ValueError, 'registry did not restore'):
            RUNNER['validate_report'](read, 'read', ID, write)

    def test_disallow_misses_and_populated_controls(self):
        write = sample('write')
        write['fixtures'].pop('wet-north')
        with self.assertRaisesRegex(ValueError, 'fixture set'):
            RUNNER['validate_report'](write, 'write', ID, None)
        write = sample('write')
        write['fixtures']['empty-ocean-pool']['block'] = 'resourcefulbees:nest/prismarine/1'
        with self.assertRaisesRegex(ValueError, 'rejected site'):
            RUNNER['validate_report'](write, 'write', ID, None)

    def test_reject_wrong_end_occupant_and_timing(self):
        for key, value in (('species', 'resourcefulbees:coal_bee'), ('elapsed', 1629), ('minimum', 3598)):
            with self.subTest(key=key):
                write = sample('write')
                write['fixtures']['end-second-attempt']['occupants'][0][key] = value
                with self.assertRaisesRegex(ValueError, 'wrong exact Ender'):
                    RUNNER['validate_report'](write, 'write', ID, None)

    def test_reject_wrong_natural_spawn_verdict_and_cell(self):
        write = sample('write')
        write['ender_light_gate']['7'] = 'DEFAULT'
        with self.assertRaisesRegex(ValueError, 'CheckSpawn verdicts'):
            RUNNER['validate_report'](write, 'write', ID, None)
        for key, value in (('biome', 'minecraft:plains'), ('substrate', 'minecraft:dirt'), ('liquid', True),
                           ('generator_eligible', False)):
            with self.subTest(key=key):
                write = sample('write')
                write['ender_spawn_cell'][key] = value
                with self.assertRaisesRegex(ValueError, 'Ender spawn cell'):
                    RUNNER['validate_report'](write, 'write', ID, None)
        write = sample('write')
        write['ender_spawn_cell']['light_samples']['7']['effective'] = 8
        with self.assertRaisesRegex(ValueError, 'light samples'):
            RUNNER['validate_report'](write, 'write', ID, None)

    def test_reject_wrong_nether_bound_and_site(self):
        for key, value in (('rb_scope_world_actual_height', 128), ('build_max_y_inclusive', 256),
                           ('expected_scan_min_y', 9), ('expected_scan_max_y_exclusive', 246),
                           ('expected_scan_candidates', 236), ('terrain_control_candidates', 235)):
            with self.subTest(key=key):
                write = sample('write')
                write['nether_height'][key] = value
                with self.assertRaisesRegex(ValueError, 'range witness'):
                    RUNNER['validate_report'](write, 'write', ID, None)
        for y in (61, 245):
            with self.subTest(y=y):
                write = sample('write')
                write['fixtures']['nether-scan-256']['pos'][1] = y
                write['nether_height']['build_draw_pos'][1] = y
                with self.assertRaisesRegex(ValueError, 'range witness'):
                    RUNNER['validate_report'](write, 'write', ID, None)

    def test_reject_unmatched_nether_pool_and_false_spawn_rows(self):
        write = sample('write')
        write['fixtures']['nether-third-attempt']['occupants'][0]['species'] = 'resourcefulbees:crimson_fungus_bee'
        with self.assertRaisesRegex(ValueError, 'matched-pool'):
            RUNNER['validate_report'](write, 'write', ID, None)
        write = sample('write')
        write['spawn_tables']['nether_placement'][0] = 'resourcefulbees:gold_bee:8:1:1'
        with self.assertRaisesRegex(ValueError, 'mismatched Nether spawn rows'):
            RUNNER['validate_report'](write, 'write', ID, None)

    def test_disallow_changed_elapsed_and_replay(self):
        write, read = sample('write'), sample('read')
        read['fixtures']['wet-north']['occupants'][0]['elapsed'] += 1
        with self.assertRaisesRegex(ValueError, 'saved block/tile/occupant'):
            RUNNER['validate_report'](read, 'read', ID, write)
        read = sample('read')
        read['replay']['wet-north']['facing'] = 'east'
        with self.assertRaisesRegex(ValueError, 'Fresh same-seed'):
            RUNNER['validate_report'](read, 'read', ID, write)

    def test_preflight_refuses_git_scratch_before_other_inputs(self):
        with self.assertRaisesRegex(ValueError, 'external Forge validation'):
            RUNNER['preflight'](SimpleNamespace(scratch=HERE))

    def test_checkpoint_requires_all_three_dimension_regions_and_level(self):
        with tempfile.TemporaryDirectory(dir=HERE, prefix='.checkpoint-test-') as tmp:
            profile = Path(tmp).resolve(strict=True)
            self.assertEqual(profile.parent, HERE)
            world = profile / RUNNER['WORLD']
            paths = ['DIM-1/region/r.-1.1.mca', 'DIM1/region/r.-1.1.mca', 'region/r.-1.1.mca', 'level.dat']
            for relative in paths:
                target = world / relative
                target.parent.mkdir(exist_ok=True, parents=True)
                target.write_bytes(b'fixture\0' * 2048)
            write = sample('write')
            before = RUNNER['checkpoint'](profile, write)
            self.assertEqual(set(paths), set(before))
            (world / paths[0]).write_bytes(b'changed\0' * 2048)
            self.assertNotEqual(before, RUNNER['checkpoint'](profile, write))
            (world / paths[1]).write_bytes(b'\0' * 8192)
            with self.assertRaisesRegex(ValueError, 'flushed Anvil'):
                RUNNER['checkpoint'](profile, write)


if __name__ == '__main__':
    unittest.main()
