"""Synthetic verification fixtures only. These are not measured samples."""

from copy import deepcopy
import json
from pathlib import Path
import runpy
import unittest

import contract as c


PLAYER = 'e711fa4f-08a4-493b-a5b4-2187cb20fdb7'
WORLD_TICK = 24_025
FIRST_OBSERVED = WORLD_TICK + c.WARMUP
ANCHOR = [-32, 67, 32]


def encode(value):
    return json.dumps(value, separators=(',', ':')).encode('utf-8')


def candidate(n=1, **updates):
    row = {'tick': FIRST_OBSERVED, 'uuid': f'50000000-0000-4000-a000-{n:012d}',
           'pos': [ANCHOR[0] - 128, 43, ANCHOR[2]], 'biome': c.PLAINS,
           'species': 'resourcefulbees:coal_bee', 'stack': list(c.STACK), 'cancelled': False, 'end': 'same_alive'}
    row.update(updates)
    return row


class WindowContract(unittest.TestCase):
    def setUp(self):
        self.plan = {'schema': c.PLAN, 'run_id': 'f343881f-6426-4a9b-a24c-e84a7c11dc84',
                     'world': 'normal-plains-forge-one', 'anchor': list(ANCHOR),
                     'survey': {'cells': 52, 'focal_cells': 39}, 'port_sha256': 'a' * 64, 'probe_sha256': 'b' * 64}
        self.plan_raw = encode(self.plan)
        self.proof = {'schema': c.WITNESS, 'plan_sha256': c.sha(self.plan_raw), 'run_id': self.plan['run_id'],
                      'world': self.plan['world'], 'status': 'COMPLETE', 'error': None,
                      'runtime': {'forge': c.FORGE, 'ffd_sha256': c.FFD_SHA, 'port_sha256': self.plan['port_sha256'],
                                  'probe_sha256': self.plan['probe_sha256'], 'host': 'integrated', 'seed': c.SEED,
                                  'dimension': 0, 'preset': 'normal', 'active_mods': sorted(c.MODS | c.BUILTINS)},
                      'player': {'uuid': PLAYER, 'position': [-31.75, 67.0, 32.2],
                                 'view_distance': c.VIEW_DISTANCE, 'biome': c.PLAINS},
                      'start_day_tick': 25, 'warmup_residents': 4,
                      'ticks': [[i, i + 1] for i in range(WORLD_TICK, WORLD_TICK + c.WARMUP + c.WINDOW)],
                      'joins': []}

    def verify(self):
        return c.verify(self.plan_raw, encode(self.proof))

    def reject(self, error):
        with self.assertRaisesRegex(c.ContractError, error):
            self.verify()

    def test_confirmed_ambient_rb_arrival_provides_native_positive_control(self):
        row = candidate(biome='minecraft:forest')  # Within this Plains window, still preserve the actual biome.
        self.proof['joins'] = [row]
        result = self.verify()
        self.assertEqual(result['status'], 'OBSERVED')
        self.assertEqual(result['confirmed_native_bat_joins'], 0)
        data = result['data']
        self.assertEqual(data['source'], 'world_entity_spawner_tick')
        self.assertEqual((data['warmup_ticks'], data['start_tick'], data['end_tick'], data['observed_ticks']),
                         (1200, FIRST_OBSERVED, FIRST_OBSERVED + 6000, 6000))
        self.assertEqual(data['arrivals'], [{k: row[k] for k in ('uuid', 'tick', 'pos', 'biome', 'species')}])
        self.assertEqual((data['warmup_residents'], data['censuses']), (4, []))

    def test_true_zero_with_confirmed_bat_and_no_rb(self):
        self.proof['joins'] = [candidate(species=c.BAT)]
        report = self.verify()
        self.assertEqual((report['status'], report['confirmed_native_bat_joins']), ('OBSERVED', 1))
        self.assertEqual(report['data']['arrivals'], [])
        self.assertEqual(report['data']['observed_ticks'], 6000)

    def test_no_positive_control_is_unavailable_not_zero_even_with_residents(self):
        report = self.verify()
        self.assertEqual(report['status'], 'UNAVAILABLE')
        self.assertNotIn('data', report)

    def test_only_unconfirmed_bats_and_rb_are_not_positive_controls(self):
        self.proof['joins'] = [candidate(species=c.BAT, end='missing'), candidate(2, end='not_live')]
        report = self.verify()
        self.assertEqual(report['status'], 'UNAVAILABLE')
        self.assertEqual((report['unconfirmed_native_bat_joins'], report['unconfirmed_native_rb_joins']), (1, 1))
        self.assertNotIn('data', report)

    def test_cancellation_despawn_and_uuid_replacement_do_not_count_as_arrivals(self):
        self.proof['joins'] = [candidate(species=c.BAT), candidate(2, cancelled=True, end='missing'),
                               candidate(3, end='not_live'), candidate(4, end='different'), candidate(5, end='missing')]
        data = self.verify()['data']
        self.assertEqual(data['unconfirmed_joins'], 4)
        self.assertEqual(data['arrivals'], [])

    def test_cancelled_but_present_is_inconsistent(self):
        self.proof['joins'] = [candidate(cancelled=True)]
        self.reject('Cancelled native join')

    def test_exact_native_stack_not_chunk_generation_disk_nest_or_command(self):
        alternatives = ('net.minecraft.world.WorldEntitySpawner.func_77191_a',
                        'net.minecraft.world.WorldServer.func_175650_b', 'resourcefulbees.Nest.release',
                        'net.minecraft.command.CommandSummon.func_184881_a')
        for frame in alternatives:
            with self.subTest(frame=frame):
                row = candidate()
                row['stack'][3] = frame
                self.proof['joins'] = [row]
                self.reject('direct integrated-server native tick spawn path')

    def test_anchor_radius_is_inclusive_horizontal_block_distance(self):
        self.proof['joins'] = [candidate(pos=[-160, 240, 32]), candidate(2, pos=[96, 7, 32])]
        self.assertEqual(len(self.verify()['data']['arrivals']), 2)
        self.proof['joins'][1]['pos'][2] += 1
        self.reject('outside anchor radius')

    def test_warmup_or_end_boundary_join_is_rejected(self):
        for tick in (FIRST_OBSERVED - 1, FIRST_OBSERVED + c.WINDOW):
            with self.subTest(tick=tick):
                self.proof['joins'] = [candidate(tick=tick)]
                self.reject('outside ordered observation window')

    def test_observation_join_order_and_uuid_uniqueness(self):
        self.proof['joins'] = [candidate(tick=FIRST_OBSERVED + 1), candidate(2)]
        self.reject('outside ordered observation window')
        self.proof['joins'] = [candidate(), candidate()]
        self.reject('Duplicate native join UUID')
        self.proof['joins'] = [candidate(uuid=PLAYER)]
        self.reject('Duplicate native join UUID')

    def test_out_of_scope_species_and_malformed_post_state_are_rejected(self):
        self.proof['joins'] = [candidate(species='minecraft:zombie')]
        self.reject('Unexpected ambient species or raw biome')
        self.proof['joins'] = [candidate(end='present')]
        self.reject('Invalid post-join evidence')
        self.proof['joins'] = [candidate(cancelled=0)]
        self.reject('Invalid post-join evidence')

    def test_nonconsecutive_ticks_fail_even_when_tick_count_is_correct(self):
        start, end = self.proof['ticks'][c.WARMUP + 2]
        self.proof['ticks'][c.WARMUP + 2] = [start + 1, end + 1]
        self.reject('Nonconsecutive world ticks')

    def test_short_tick_window_and_incomplete_phase_are_unverifiable(self):
        row = self.proof['ticks'].pop()
        self.reject('Wrong warmup/observation tick count')
        self.proof['ticks'].append([row[0]])
        self.reject('Expected paired world tick START/END')

    def test_aborted_window_or_fixture_cannot_produce_distribution_data(self):
        self.proof['status'] = 'ABORTED'
        self.reject('did not complete')
        with self.assertRaisesRegex(c.ContractError, 'R25 is a fixture'):
            c.verify(self.plan_raw, encode({'mode': 'production', 'status': 'OBSERVED', 'lanes': [1] * 18}))

    def test_plan_is_hash_bound_including_whitespace_and_session_id(self):
        with self.assertRaisesRegex(c.ContractError, 'exact frozen plan'):
            c.verify(self.plan_raw + b'\n', encode(self.proof))
        self.proof['run_id'] = PLAYER
        self.reject('exact frozen plan')

    def test_native_identity_pins_and_no_other_mods(self):
        for key, bad in [('dimension', False), ('dimension', -1), ('preset', 'flat'), ('host', 'dedicated'),
                         ('forge', '14.23.5.2860'), ('ffd_sha256', 'f' * 64), ('port_sha256', 'e' * 64),
                         ('probe_sha256', 'd' * 64), ('seed', 0)]:
            with self.subTest(key=key, bad=bad):
                old = self.proof['runtime'][key]
                self.proof['runtime'][key] = bad
                self.reject('Unexpected runtime pins')
                self.proof['runtime'][key] = old
        self.proof['runtime']['active_mods'] = sorted(c.MODS | {'rb_colony_gui_probe'})
        self.reject('Unexpected active mods')

    def test_stationary_player_block_uses_floor_not_truncation(self):
        self.assertEqual(self.verify()['status'], 'UNAVAILABLE')
        self.proof['player']['position'][0] = -30.9999
        self.reject('not in the frozen anchor block')

    def test_wrong_player_readiness_inputs_and_non_morning_start_are_rejected(self):
        self.proof['player']['view_distance'] = 8
        self.reject('effective view distance')
        self.proof['player']['view_distance'] = 10
        self.proof['player']['biome'] = 'minecraft:forest'
        self.reject('anchor biome')
        self.proof['player']['biome'] = c.PLAINS
        self.proof['start_day_tick'] = 1000
        self.reject('clear morning arm tick')

    def test_plan_rejects_bad_coverage_anchor_and_path_like_save_id(self):
        for key, bad in [('survey', {'cells': 52, 'focal_cells': 38}), ('anchor', [0, -1, 0]), ('world', '../world')]:
            with self.subTest(key=key):
                plan = dict(self.plan, **{key: bad})
                with self.assertRaises(c.ContractError):
                    c.check_plan(encode(plan))

    def test_input_bounds_duplicate_keys_and_nonfinite_are_rejected(self):
        self.proof['joins'] = [candidate()] * (c.MAX_JOINS + 1)
        self.reject('Native join limit')
        with self.assertRaisesRegex(c.ContractError, 'Duplicate JSON key'):
            c.check_plan(b'{"schema":1,"schema":1}')
        with self.assertRaisesRegex(c.ContractError, 'byte limit'):
            c.check_plan(b' ' * (c.MAX_PLAN_BYTES + 1))
        self.proof['warmup_residents'] = float('nan')
        self.reject('Nonfinite JSON number')

    def test_observed_data_fragment_fits_existing_distribution_schema(self):
        self.proof['joins'] = [candidate(), candidate(2, species=c.BAT)]
        data = self.verify()['data']
        tools = Path(__file__).resolve().parents[2] / 'tools/world_distribution.py'
        dist = runpy.run_path(str(tools))
        host = 'vanilla_client'
        pins = dist['PINS'][dist['FORGE']]
        example_envelope = {'schema': dist['SCHEMA'], 'platform': dist['FORGE'], 'world_seed': c.SEED,
                            'protocol_sha256': 'a' * 64, 'artifacts': {**pins, 'rb': self.plan['port_sha256'],
                            host: dist['FORGE_HOST_JARS'][host]}, 'samples': [
            {'id': 'shape-unit-test', 'evidence': 'native_open_world', 'kind': 'loose_bees',
             'dimension': 'overworld', 'habitat': 'plains', 'status': 'observed', 'world': self.plan['world'],
             'plan_sha256': c.sha(self.plan_raw), 'receipt_sha256': 'c' * 64, 'generator': 'normal',
             'controls': deepcopy(dist['CONTROLS']), 'data': data}]}
        dist['parse_manifest'](example_envelope, dist['FORGE'])


if __name__ == '__main__':
    unittest.main()
