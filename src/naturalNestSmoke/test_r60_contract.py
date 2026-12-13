#!/usr/bin/env python3
"""Offline receipt/plan checks only; no process, slot, game, or Gradle is started."""
from copy import deepcopy
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest

import r60_contract as contract


class R60ReceiptTest(unittest.TestCase):
    def setUp(self):
        _, self.cases = contract.load_plan()
        self.run_id = '3737c466-0d94-4e3d-bbf0-6c3d63739596'
        rows, writes = {}, {}
        for key, case in self.cases.items():
            positive = case['block'] != 'minecraft:air'
            rows[key] = {**{k: v for k, v in case.items() if k != 'id' and v is not None},
                         'terrain_populated': True, 'occupants': []}
            if positive:
                rows[key].update(tile_id=contract.TILE, facing='west')
            writes[key] = [{'pos': case['pos'], 'block': case['block'], 'flags': 2,
                            'production_generate': True, 'forge_dispatch': True}] if positive else []
        rows['vertical_palette']['occupants'] = [dict(species=contract.WARPED_BEE, elapsed=13, minimum=2400)]
        biome = contract.FFD_BIOME
        self.writer = dict(status='PASS', phase='write', run_id=self.run_id, scope=contract.SCOPE,
                           plan_sha256=contract.PLAN_SHA, loaded_code=deepcopy(contract.CODE_OWNERS),
                           forge='14.23.5.2859', ffd='1.7.1:9983436', effective_side='SERVER',
                           world_seed=contract.SEED, checkpoint_tick=contract.CHECKPOINT_TICK,
                           jvm='100@1', no_loose_rb_bees=True, disk_only=False,
                           nether_range_registry=dict(block='resourcefulbees:nest/netherrack/1',
                                                      before_level_id=309, after_level_id=309),
                           fixtures=rows, anvil=deepcopy(rows), native_writes=writes,
                           palette=dict(loaded_origin=biome+'crimson_forest', loaded_landed=biome+'warped_forest',
                                        seed_origin=biome+'nether_wastes', seed_landed=biome+'nether_wastes',
                                        saved_version=4, saved_cells_sha256=contract.PALETTE_SHA, saved_zoom_seed=-500))
        self.reader = deepcopy(self.writer)
        self.reader.update(phase='read', jvm='101@2', disk_only=True, native_writes={key: [] for key in rows})
        self.reader['nether_range_registry']['before_level_id'] = 348

    def validate(self, phase):
        contract.validate(self.writer if phase == 'write' else self.reader, phase, self.run_id,
                          None if phase == 'write' else self.writer, self.cases)

    def test_plan_has_six_axes_non_interfering_neighborhoods_and_negative(self):
        self.assertEqual({(row['support'], row['axis']) for row in self.cases.values() if row['axis']},
                         {(f'resourcefulbees:{block}', axis)
                          for block in ('waxed_log', 'stripped_waxed_log') for axis in 'xyz'})
        self.assertEqual(self.cases['planks_negative']['block'], 'minecraft:air')
        self.assertEqual(self.cases['vertical_palette']['dimension'], -1)
        occupied = set()
        for row in self.cases.values():
            x, _, z = row['pos']
            self.assertTrue(3 <= x % 16 <= 12 and 3 <= z % 16 <= 12)
            area = {(row['dimension'], (x >> 4) + dx, (z >> 4) + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1)}
            self.assertFalse(occupied & area)
            occupied.update(area)

    def test_positive_two_jvm_contract(self):
        self.validate('write')
        self.validate('read')

    def test_same_jvm_or_regenerated_cold_candidate_rejected(self):
        self.reader['jvm'] = self.writer['jvm']
        with self.assertRaisesRegex(ValueError, 'Cold JVM'):
            self.validate('read')
        self.reader['jvm'] = '101@2'
        self.reader['native_writes']['wax_x'] = self.writer['native_writes']['wax_x']
        with self.assertRaisesRegex(ValueError, 'successful native writes'):
            self.validate('read')

    def test_unattributed_or_missing_write_rejected(self):
        self.writer['native_writes']['wax_x'][0]['forge_dispatch'] = False
        with self.assertRaisesRegex(ValueError, 'successful native writes'):
            self.validate('write')
        self.writer['native_writes']['wax_x'] = []
        with self.assertRaisesRegex(ValueError, 'successful native writes'):
            self.validate('write')

    def test_wrong_axis_with_matching_lie_in_raw_disk_rejected(self):
        self.writer['fixtures']['stripped_z']['axis'] = self.writer['anvil']['stripped_z']['axis'] = 'y'
        with self.assertRaisesRegex(ValueError, 'axis for stripped_z'):
            self.validate('write')

    def test_reader_disk_and_live_disagreement_rejected(self):
        self.reader['anvil']['vertical_palette']['occupants'][0]['elapsed'] += 1
        with self.assertRaisesRegex(ValueError, 'region-file observation'):
            self.validate('read')
        self.reader['fixtures'] = deepcopy(self.reader['anvil'])
        with self.assertRaisesRegex(ValueError, 'wrong landed-biome occupant'):
            self.validate('read')
        self.reader['fixtures'] = deepcopy(self.writer['fixtures'])
        self.reader['anvil'] = deepcopy(self.writer['anvil'])
        self.reader['palette']['saved_zoom_seed'] += 1
        with self.assertRaisesRegex(ValueError, 'Cold restore changed'):
            self.validate('read')

    def test_seed_fallback_or_damaged_palette_rejected(self):
        original = deepcopy(self.reader['palette'])
        for key, value in [('seed_landed', original['loaded_landed']), ('loaded_origin', original['seed_origin']),
                           ('saved_version', 3), ('saved_cells_sha256', 'a'*64)]:
            with self.subTest(key=key):
                self.reader['palette'] = {**original, key: value}
                with self.assertRaisesRegex(ValueError, 'v4 saved palette'):
                    self.validate('read')

    def test_negative_tile_and_missing_row_rejected(self):
        self.writer['anvil']['planks_negative']['tile_id'] = self.writer['fixtures']['planks_negative']['tile_id'] = contract.TILE
        with self.assertRaisesRegex(ValueError, 'negative candidate'):
            self.validate('write')
        del self.writer['anvil']['planks_negative']
        with self.assertRaisesRegex(ValueError, 'incomplete fixture'):
            self.validate('write')

    def test_loaded_code_and_protocol_guards(self):
        before = deepcopy(self.writer['loaded_code'])
        self.writer['loaded_code'][next(iter(before))] = 'mapped-output-directory'
        with self.assertRaisesRegex(ValueError, 'loaded class source'):
            self.validate('write')
        self.writer['loaded_code'] = before
        self.writer['plan_sha256'] = '0'*64
        with self.assertRaisesRegex(ValueError, 'wrong scope, plan'):
            self.validate('write')

    def test_checkpoint_detects_changed_or_added_off_fixture_regions(self):
        here = Path(__file__).resolve().parent
        validation_tmp = here.parents[1].parents[1] / 'work/forge-validation/tmp'
        runner = runpy.run_path(str(here / 'run.py'))
        checkpoint = runner['checkpoint']
        with TemporaryDirectory(dir=validation_tmp, prefix='nest-r60-contract-') as tmp:
            profile = Path(tmp)
            save = profile / runner['WORLD']
            for world in (save, save / 'DIM-1'):
                (world / 'region').mkdir(parents=True)
            (save / 'level.dat').write_bytes(b'level')
            for case in self.cases.values():
                world = save if case['dimension'] == 0 else save / 'DIM-1'
                x, _, z = case['pos']
                (world / f'region/r.{x >> 9}.{z >> 9}.mca').write_bytes(bytes(12288))
            external = save / 'region/r.-123.-123.mca'
            external.write_bytes(bytes(12288))
            before = checkpoint(profile, self.writer, all_regions=True)
            self.assertIn('region/r.-123.-123.mca', before)
            external.write_bytes(b'!' * 12288)
            self.assertNotEqual(before, checkpoint(profile, self.reader, all_regions=True))
            external.write_bytes(bytes(12288))
            self.assertEqual(before, checkpoint(profile, self.reader, all_regions=True))
            (save / 'DIM-1/region/r.-42.42.mca').write_bytes(bytes(12288))
            self.assertNotEqual(before, checkpoint(profile, self.reader, all_regions=True))

    def test_port_hash_gate_is_before_zip_lookup(self):
        with self.assertRaisesRegex(ValueError, 'archived R60 SRG'):
            contract.verify_release(Path('never-open-this.jar'), '0'*64)


if __name__ == '__main__':
    unittest.main()
