import argparse
import json
from pathlib import Path
import runpy
import unittest


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = '04' * 16
LANES = ['mutation', 'flow']


def sample():
    mutation = {'trigger': 'entity_thrown_pollen_block_impact'}
    for case, seed, present in (('seeded', '9007199254740993', True), ('unseeded', '0', False)):
        mutation[case] = {'recipe_id': f'r71_mutation:chest/{case}', 'impact_offset': 10, 'projectile_ticks': 4,
                          'loot_table': 'minecraft:chests/simple_dungeon', 'loot_table_seed_present': present, 'loot_table_seed': seed,
                          'round_trip_loot_table_seed_present': present, 'round_trip_loot_table_seed': seed}
    filled = 'resourcefulbees:honey_bucket'
    flow = {'interaction_boundary': 'placed_tile_direct_server_activation', 'actor': 'unspawned_probe_player',
            'tank_setup': 'internal_fill', 'fluid': 'resourcefulbees_honey', 'filled_bucket': filled,
            'placement': {'blocked': 'FAIL', 'clear': 'SUCCESS', 'roof': 'resourcefulbees:beehouse_top', 'facing': 'south'},
            'automation': {'offset': 120, 'remaining_mb': 250,
                           'ports': {face: False for face in ['down', 'up', 'north', 'south', 'west', 'east', 'unsided']}}}
    for name, tick, before, after in [('creative_first', 1, 2250, 1250), ('creative_repeat', 2, 1250, 250),
                                     ('creative_short', 3, 250, 250), ('reject_filled_bucket', 4, 250, 250)]:
        flow[name] = {'offset': tick, 'before_mb': before, 'after_mb': after, 'handled': tick <= 2,
                      'held_item': filled if tick == 4 else 'minecraft:bucket', 'held_count': 1 if tick == 4 else 2,
                      'main_filled_buckets_before': 0 if tick == 1 else 1, 'main_filled_buckets_after': 1}
    return {'schema': 'rb-r71-systems/v1', 'status': 'COMPLETE', 'run': NONCE,
            'server': {'start_tick': 45, 'end_tick': 165, 'native_reload_tick': 45, 'vanilla_loot_refreshed': True,
                       'transport': 'integrated_local_channel', 'terrain': 'prepared_stone_platforms', 'world': 'rb112-r71-systems', 'seed': 9983436,
                       'player': '01a69d3f-4c9c-4bc2-8a60-ad4b02f21cd3', 'lanes': {
                           'mutation': {'status': 'PASS', 'evidence': mutation},
                           'flow': {'status': 'PASS', 'evidence': flow}}}}


def validate(changed):
    return RUNNER['validate_trace'](json.dumps(changed).encode(), NONCE, LANES)


class SmokeContract(unittest.TestCase):
    def test_canonical_lane_selection(self):
        self.assertEqual(RUNNER['lane_list']('flow,mutation'), LANES)
        for invalid in ('flow,flow', 'flowers', '', 'flow,'):
            with self.subTest(invalid=invalid), self.assertRaises(argparse.ArgumentTypeError):
                RUNNER['lane_list'](invalid)

    def test_accepts_exact_witness_set_and_tick_span(self):
        raw = sample()
        self.assertEqual(validate(raw), raw['server'])

    def test_rejects_missing_failed_or_unexpected_sibling_witness(self):
        for edit in (lambda lanes: lanes.pop('flow'), lambda lanes: lanes.update(hive=lanes['flow']),
                     lambda lanes: lanes['mutation'].update(status='FAIL'), lambda lanes: lanes['flow']['evidence'].clear()):
            raw = sample()
            edit(raw['server']['lanes'])
            with self.assertRaises(ValueError):
                validate(raw)

    def test_rejects_unowned_transport_failed_reload_or_skipped_tick(self):
        for extra in ({'transport': 'dedicated_tcp'}, {'start_tick': 46}, {'end_tick': 164}, {'end_tick': 165.0},
                      {'vanilla_loot_refreshed': False}, {'native_reload_tick': 44}, {'player': 'renamed'}):
            raw = sample()
            raw['server'].update(extra)
            with self.assertRaises(ValueError):
                validate(raw)
        raw = sample()
        raw['run'] = '11' * 16
        with self.assertRaises(ValueError):
            validate(raw)

    def test_requires_exact_native_seed_and_unseeded_control(self):
        for case, edit in (('seeded', {'impact_offset': 0}), ('seeded', {'projectile_ticks': 0}),
                           ('seeded', {'round_trip_loot_table_seed': '9007199254740992'}),
                           ('unseeded', {'round_trip_loot_table_seed_present': True})):
            raw = sample()
            raw['server']['lanes']['mutation']['evidence'][case].update(edit)
            with self.assertRaises(ValueError):
                validate(raw)

    def test_rejects_flow_duplicates_fake_refusals_and_new_automation_ports(self):
        for case, edit in (('creative_first', {'main_filled_buckets_after': False}),
                           ('creative_repeat', {'main_filled_buckets_after': 2}),
                           ('creative_short', {'after_mb': 0}), ('reject_filled_bucket', {'handled': True}),
                           ('automation', {'ports': {'west': True}})):
            raw = sample()
            raw['server']['lanes']['flow']['evidence'][case].update(edit)
            with self.assertRaises(ValueError):
                validate(raw)

    def test_live_progress_and_fresh_control_keep_distinct_completion_ticks(self):
        pending = {'mb': 375, 'count': 0, 'item': ''}
        output = {'mb': 125, 'count': 2, 'item': 'farmers_future_delight:honey_block'}
        rows = []
        for offset in [0, 1, 2, 3, 4, 5, 6, 7, 120]:
            row = {'offset': offset, 'world_tick': 45 + offset, 'live': (pending if offset < 4 else output).copy(),
                   'untouched': (pending if offset < 4 else output).copy()}
            if offset >= 3:
                row['fresh'] = (pending if offset < 7 else output).copy()
            rows.append(row)
        evidence = {'recipe': 'rbr71:solidification/live_blockdata', 'fluid': 'resourcefulbees_honey', 'time': 3,
                    'batch_mb': 250, 'start_world_tick': 45, 'samples': rows,
                    'capabilities': {'fill_face': 'up', 'simulate_drain_face': 'north', 'item_handler_down': False},
                    'merge': {'offset': 3, 'command_success_count': 1, 'affected_blocks': 1, 'same_tile': True,
                              'saved_nbt_unchanged': True, 'fresh_nbt_equal_at_its_position': True}}
        check = lambda: RUNNER['verify_evidence']('solidification', evidence, 45, 165)
        check()
        for offset, key, wrong in ((2, 'fresh', pending), (3, 'fresh', None), (4, 'live', pending),
                                   (4, 'fresh', output), (7, 'fresh', pending)):
            before = rows[offset].copy()
            rows[offset][key] = wrong
            with self.assertRaisesRegex(ValueError, 'solidification.samples'):
                check()
            rows[offset] = before

    def test_native_save_names_and_hashes(self):
        good = {'level.dat': 'a' * 64, 'region/r.-1.0.mca': 'b' * 64}
        self.assertTrue(RUNNER['valid_save'](good))
        for bad in ({'region/r.1.0.mca': 'b' * 64}, {'level.dat': 'a' * 64}, {**good, 'level.dat': 'fake'}):
            self.assertFalse(RUNNER['valid_save'](bad))


if __name__ == '__main__':
    unittest.main()
