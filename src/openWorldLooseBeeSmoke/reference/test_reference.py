"""In-memory test inputs only; never write scout data, live receipts, artifacts or a slot."""

from collections import defaultdict
from copy import deepcopy
import json
from runpy import run_path
import unittest

import verify as v
from check_offline import launch_layout, P, SLOT

PLAYER = '12345678-0123-4567-8901-000000000000'
RUN26 = '22345678-0123-4567-8901-000000000000'
RUN12 = '32345678-0123-4567-8901-000000000000'
JOIN = '42345678-0123-4567-8901-000000000000'
PORT = 'a' * 64
PROBE = 'b' * 64


def terrain(side, specifications=((39, 'dry_clear', v.PLAINS),)):
    y = 74 if side == 'forge' else 108
    artifacts = {'rb': PORT, 'forge': v.FORGE_SHA, 'ffd': v.F['FFD_SHA']} if side == 'forge' else dict(v.PINS26)
    rows = []
    for (x, z), (focal, standing, center) in zip(v.CANDIDATES, specifications):
        rows.append({'center': {'pos': [x, y, z], 'standing': standing, 'biome': center},
                     'cells': [{'pos': [x + dx, y - 1, z + dz], 'biome': v.PLAINS if i < focal else 'minecraft:forest'}
                               for i, (dx, dz) in enumerate(v.OFFSETS)]})
    return dict(schema=v.TERRAIN, side=side, source=v.SCOUT_SOURCE[side], protocol_sha256=v.PROTOCOL_SHA,
                world_seed=v.SEED, artifacts=artifacts, candidates=rows)


def new_lane(side='reference', *, survey=None):
    scout = v.encode(terrain(side) if survey is None else survey)
    plan = v.encode(v.make_plan(scout, side, RUN26 if side == 'reference' else RUN12,
                                'plains26' if side == 'reference' else 'plains12', PROBE))
    binding = v.encode(v.forge_binding(plan, scout)) if side == 'forge' else None
    return scout, plan, binding


def proof(plan_raw, side='reference'):
    plan = json.loads(plan_raw)
    runtime = (dict(baseline='source-rebuild-26.3', seed=v.SEED, dimension='minecraft:overworld', preset='normal',
                    host='integrated', active_mods=dict(v.MODS26), rb_code_source='file:/test/26/build/classes/java/main/',
                    loaded_sha256={'patched': v.PINS26['patched'], 'neoforge': v.PINS26['neoforge'], 'probe': PROBE})
               if side == 'reference' else dict(forge=v.F['FORGE'], ffd_sha256=v.F['FFD_SHA'], port_sha256=PORT, probe_sha256=PROBE,
                                              host='integrated', seed=v.SEED, dimension=0, preset='normal',
                                              active_mods=sorted(v.F['MODS'] | v.F['BUILTINS'])))
    who = dict(uuid=PLAYER, position=[plan['anchor'][0] + .25, plan['anchor'][1], plan['anchor'][2] + .75],
               view_distance=10, biome=v.PLAINS)
    result = dict(schema=v.WITNESS26 if side == 'reference' else v.F['WITNESS'], run_id=plan['run_id'], world=plan['world'],
                  plan_sha256=v.sha(plan_raw), runtime=runtime, status='COMPLETE', error=None, player=who, start_day_tick=112,
                  warmup_residents=7, ticks=[[n, n + 1] for n in range(200, 200 + 1200 + 6000)], joins=[])
    if side == 'reference':
        who['simulation_distance'] = 10
        result.update(protocol_sha256=v.PROTOCOL_SHA, scout_sha256=plan['scout_sha256'])
    return result


def join(plan_raw, species='resourcefulbees:sample', *, side='reference', end='same_alive', canceled=False):
    return dict(uuid=JOIN, tick=1400, pos=json.loads(plan_raw)['anchor'], biome='minecraft:forest', species=species,
                stack=list(v.STACK26 if side == 'reference' else v.F['STACK']), cancelled=canceled, end=end)


class ProtocolAndAnchor(unittest.TestCase):
    def test_protocol_and_geometry_match_frozen_recorder(self):
        protocol = v.check_protocol()
        self.assertEqual(protocol['world_seed'], v.SEED)
        self.assertEqual(protocol['window']['horizontal_block_radius'], v.RADIUS)
        self.assertEqual(protocol['window']['warmup_world_ticks'], v.WARMUP)
        self.assertEqual(protocol['window']['observed_world_ticks'], v.WINDOW)
        self.assertEqual(protocol['settings']['view_distance'], v.DISTANCE)
        self.assertEqual(protocol['window']['clear_morning_ticks'], [0, 1000])
        self.assertEqual(len(v.CANDIDATES), 81)
        self.assertEqual(len(v.OFFSETS), 52)
        self.assertEqual(v.CANDIDATES[:5], ((0, 0), (0, -64), (-64, 0), (64, 0), (0, 64)))

    def test_grid_only_emits_coordinates_with_no_evidence(self):
        grid = v.terrain_grid(2)
        self.assertEqual(grid['status'], 'GRID_COORDINATES_NOT_SURVEYED')
        self.assertEqual(grid['center_xz'], [0, -64])
        self.assertEqual(len(grid['columns_xz']), 52)
        self.assertEqual(grid['columns_xz'][0], [-48, -176])
        for key in ('standing', 'biome', 'data', 'arrivals'):
            self.assertNotIn(key, grid)
        with self.assertRaisesRegex(ValueError, 'candidate index'):
            v.terrain_grid(82)

    def test_first_valid_prefix_and_native_engine_y(self):
        samples = ((39, 'unsafe', v.PLAINS), (38, 'dry_clear', v.PLAINS), (52, 'dry_clear', 'minecraft:forest'),
                   (39, 'dry_clear', v.PLAINS))
        raw = v.encode(terrain('reference', samples))
        anchor = v.select_anchor(raw, 'reference')
        self.assertEqual(anchor['anchor'], [64, 108, 0])
        self.assertEqual(anchor['candidate_count'], 4)
        self.assertEqual(anchor['survey'], {'cells': 52, 'focal_cells': 39})
        self.assertEqual(anchor['scout_sha256'], v.sha(raw))

    def test_complete_exhaustion_is_unavailable_only(self):
        raw = v.encode(terrain('forge', ((38, 'dry_clear', v.PLAINS),) * 81))
        unavailable = v.select_anchor(raw, 'forge')
        self.assertEqual(unavailable['status'], 'UNAVAILABLE')
        self.assertNotIn('anchor', unavailable)
        self.assertNotIn('data', unavailable)
        with self.assertRaisesRegex(ValueError, 'without a qualifying anchor'):
            v.make_plan(raw, 'forge', RUN12, 'plains12', PROBE)

    def test_no_cherry_pick_no_overshoot_no_partial_failure(self):
        first = (39, 'dry_clear', v.PLAINS)
        longer = terrain('reference', (first, first))
        with self.assertRaisesRegex(ValueError, 'after first'):
            v.select_anchor(v.encode(longer), 'reference')
        longer['candidates'].pop(0)
        with self.assertRaisesRegex(ValueError, 'Skipped or reordered'):
            v.select_anchor(v.encode(longer), 'reference')
        with self.assertRaisesRegex(ValueError, 'Incomplete prefix'):
            v.select_anchor(v.encode(terrain('reference', ((38, 'dry_clear', v.PLAINS),))), 'reference')

    def test_all_offsets_required_and_no_outcome_fields(self):
        scout = terrain('forge')
        scout['candidates'][0]['cells'][0]['nests_seen'] = 0
        with self.assertRaisesRegex(ValueError, 'no target data'):
            v.select_anchor(v.encode(scout), 'forge')
        scout = terrain('forge')
        scout['candidates'][0]['cells'][0] = scout['candidates'][0]['cells'][1]
        with self.assertRaisesRegex(ValueError, 'duplicated'):
            v.select_anchor(v.encode(scout), 'forge')

    def test_scout_pins_and_world_height(self):
        scout = terrain('reference')
        scout['artifacts']['patched'] = 'a' * 64
        with self.assertRaisesRegex(ValueError, 'fixed 26.3'):
            v.select_anchor(v.encode(scout), 'reference')
        scout = terrain('reference')
        scout['candidates'][0]['center']['pos'][1] = -23
        v.select_anchor(v.encode(scout), 'reference')
        scout['candidates'][0]['center']['pos'][1] = 319
        with self.assertRaisesRegex(ValueError, 'center feet y'):
            v.select_anchor(v.encode(scout), 'reference')
        scout = terrain('forge')
        scout['candidates'][0]['center']['pos'][1] = -23
        with self.assertRaisesRegex(ValueError, 'center feet y'):
            v.select_anchor(v.encode(scout), 'forge')

    def test_pair_binds_versions_and_separate_runs_not_same_coordinates(self):
        fs, fp, binding = new_lane('forge')
        rs, rp, _ = new_lane(survey=terrain('reference', ((38, 'unsafe', v.PLAINS), (39, 'dry_clear', v.PLAINS))))
        pair = v.check_pair(fp, fs, binding, rp, rs)
        self.assertEqual(pair['status'], 'PAIR_PLANS_VALID_NOT_OBSERVED')
        self.assertNotIn('data', pair)
        self.assertNotEqual(pair['forge']['anchor'], pair['reference']['anchor'])
        same = json.loads(rp) | {'run_id': RUN12}
        with self.assertRaisesRegex(ValueError, 'distinct run IDs'):
            v.check_pair(fp, fs, binding, v.encode(same), rs)

    def test_forge_sidecar_and_reference_bind_exact_bytes(self):
        fs, fp, binding = new_lane('forge')
        rs, rp, _ = new_lane()
        for args in [(fp + b'\n', fs, binding, rp, rs), (fp, fs + b'\n', binding, rp, rs), (fp, fs, None, rp, rs),
                     (fp, fs, binding, rp, rs + b'\n')]:
            with self.subTest(args=len(args)), self.assertRaisesRegex(ValueError, 'bind'):
                v.check_pair(*args)

    def test_wrong_anchor_and_forged_coverage_cannot_bind(self):
        rs, rp, _ = new_lane()
        swap = json.loads(rp) | {'anchor': [64, 108, 0]}
        with self.assertRaisesRegex(ValueError, 'first qualifying'):
            v.check_bound(v.encode(swap), rs, 'reference')
        swap = json.loads(rp) | {'survey': {'cells': 52, 'focal_cells': 52}}
        with self.assertRaisesRegex(ValueError, 'first qualifying'):
            v.check_bound(v.encode(swap), rs, 'reference')


class Windows(unittest.TestCase):
    def setUp(self):
        self.scout, self.plan, _ = new_lane()
        self.source = proof(self.plan)

    def validate(self):
        return v.verify_lane(self.plan, self.scout, v.encode(self.source), 'reference')

    def test_confirmed_rb_provides_positive_control_at_actual_biome(self):
        self.source['joins'].append(join(self.plan))
        result = self.validate()
        self.assertEqual(result['status'], 'OBSERVED')
        self.assertEqual(result['data']['source'], 'natural_spawner_chunk_tick')
        self.assertEqual(result['data']['observed_ticks'], 6000)
        self.assertEqual(result['data']['warmup_residents'], 7)
        self.assertEqual(result['data']['arrivals'][0]['biome'], 'minecraft:forest')
        self.assertEqual(result['protocol_sha256'], v.PROTOCOL_SHA)

    def test_true_zero_bat_but_no_rb(self):
        self.source['joins'] = [join(self.plan, v.BAT), join(self.plan, end='missing') | {'uuid': RUN12}]
        result = self.validate()
        self.assertEqual(result['data']['arrivals'], [])
        self.assertEqual(result['confirmed_native_bat_joins'], 1)
        self.assertEqual(result['data']['unconfirmed_joins'], 1)

    def test_no_positive_even_when_native_join_was_attempted(self):
        for rows in ([], [join(self.plan, v.BAT, end='missing', canceled=True)], [join(self.plan, end='not_live')]):
            self.source['joins'] = rows
            result = self.validate()
            self.assertEqual(result['status'], 'UNAVAILABLE')
            self.assertNotIn('data', result)

    def test_missing_tick_aborted_wrong_status_and_cancelled_same_alive(self):
        for update, reason in [({'ticks': self.source['ticks'][1:]}, 'tick count'), ({'status': 'ABORTED'}, 'Not a completed'),
                               ({'joins': [join(self.plan, canceled=True)]}, 'Cancelled native join')]:
            original = self.source
            self.source = original | update
            with self.assertRaisesRegex(ValueError, reason):
                self.validate()
            self.source = original

    def test_wrong_stack_and_joins_outside_sample(self):
        for field, val, message in [('stack', list(v.F['STACK']), 'Not the direct native'),
                                    ('stack', [x.replace('spawnForChunk', 'spawnMobsForChunkGeneration') for x in v.STACK26], 'Not the direct native'),
                                    ('tick', 1399, 'tick outside'), ('pos', [129, 107, 0], 'outside observation')]:
            self.source['joins'] = [join(self.plan) | {field: val}]
            with self.assertRaisesRegex(ValueError, message):
                self.validate()

    def test_mod_drift_unbound_or_bad_player(self):
        self.source['runtime']['active_mods']['fixture'] = '1.0.0'
        with self.assertRaisesRegex(ValueError, 'Wrong pinned'):
            self.validate()
        self.source = proof(self.plan)
        self.source['scout_sha256'] = 'a' * 64
        with self.assertRaisesRegex(ValueError, 'terrain hash'):
            self.validate()
        self.source = proof(self.plan)
        self.source['player']['simulation_distance'] = 5
        with self.assertRaisesRegex(ValueError, 'simulation distance'):
            self.validate()

    def test_frozen_forge_contract_is_used_not_remapped(self):
        fs, fp, binding = new_lane('forge')
        raw = proof(fp, side='forge')
        raw['joins'] = [join(fp, v.BAT, side='forge')]
        checked = v.verify_lane(fp, fs, v.encode(raw), 'forge', binding)
        self.assertEqual(checked['data']['source'], 'world_entity_spawner_tick')
        self.assertEqual(checked['data']['arrivals'], [])
        raw['joins'][0]['stack'] = v.STACK26
        with self.assertRaisesRegex(ValueError, 'native tick spawn path'):
            v.verify_lane(fp, fs, v.encode(raw), 'forge', binding)

    def test_both_data_shapes_fit_existing_distribution_reader(self):
        dist = run_path(str(v.HERE.parents[2] / 'tools/world_distribution.py'))
        for side, platform in [('forge', dist['FORGE']), ('reference', dist['REFERENCE'])]:
            scout, plan, binding = new_lane(side)
            witness = proof(plan, side)
            witness['joins'] = [join(plan, side=side)]
            result = v.verify_lane(plan, scout, v.encode(witness), side, binding)
            outcome = dist['live_sample'](result['data'], platform, 'overworld', result['world'], set(),
                                          defaultdict(list), 'tests')
            self.assertEqual(outcome['units'], 6000)
            self.assertEqual(len(outcome['observations']), 1)


class InteractionLayout(unittest.TestCase):
    def test_pure_template_drops_fixture_switches_but_preserves_fixed_host(self):
        args = ['-classpath', 'pinned-classpath', '-Drb26.controller.game=discard', '-Dfml.modFolders=only-rb',
                '-Drb26.controller.profile=discard', '-Drb26.controller.scenes=discard', P['DEV_MAIN'],
                '--gameDir', (SLOT / 'game').as_posix(), '--username', 'fixture']
        stub = {'plan': {'files': {'java.args': P['argfile'](args), 'spec.json': '{"cwd":"test"}',
                                  'game/options.txt': 'renderDistance:4\nsimulationDistance:5\n'}}}
        out = launch_layout(deepcopy(stub))
        args_now = [json.loads(line) for line in out['argvfile'].splitlines()]
        self.assertEqual(out['status'], 'LAYOUT_NOT_LAUNCHED')
        self.assertNotIn('controller.', out['argvfile'])
        self.assertNotIn('fixture', out['argvfile'])
        self.assertIn('-Dfml.modFolders=only-rb', args_now)
        self.assertEqual(args_now[args_now.index(P['DEV_MAIN']) - 1], f'-Drb26.looseBee.witness={(SLOT / "witness.json").as_posix()}')
        self.assertEqual(out['options'], 'renderDistance:10\nsimulationDistance:10\npauseOnLostFocus:true\n')


if __name__ == '__main__':
    unittest.main()
