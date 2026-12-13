"""Synthetic traces that exercise the production contract offline."""
import unittest
from pathlib import Path

from contract import CATEGORY, FFD_GROUP, NETHER_GENERATOR, SEED, counts, validate_witness
from production_contract import PRODUCTION_MATRIX, validate_production_witness
from test_run import RELEASE, RUN_ID, make_zip, witness as baseline_witness


def production_witness(gold_draws=(1, 2, 3), *, extra_visits=None):
    report = dict(status='OBSERVED', run_id=RUN_ID, forge='14.23.5.2859', ffd='1.7.1:9983436',
                  port='resourcefulbees-port.jar', seed=SEED, map_features=False, world_time=0, mode='production',
                  nether_generator=NETHER_GENERATOR, category=dict(CATEGORY), lanes=[], spawner_before_probe_sha256='b' * 64)
    gates = {
        'global-one-at-cap': (289, 19, False),
        'overlap-at-global-cap': (576, 20, False),
        'overlap-at-local-cap': (576, 20, True),
        'separated-at-global-cap': (578, 39, False),
        'separated-local-admission': (578, 39, True),
    }
    for index, spec in enumerate(PRODUCTION_MATRIX):
        id_ = spec['id']
        ordinary, persistent = spec['ordinary'], spec['persistent']
        scan, limit, gate = gates.get(id_, (289, 19, True))
        eligible = len(spec['rooms']) if spec['sent'] else 0
        lane = dict(id=id_, dimension=spec['dimension'], player_chunks=spec['players'], world_rng_seed=SEED + index,
                    before=counts(ordinary, persistent), cap=dict(before=ordinary, limit=limit, scan_count=scan,
                    eligible=eligible, local_gate_reached=gate), chunks=[], added_rb_ids=[], spawner_return_not_births=0)
        report['lanes'].append(lane)
        if ordinary + persistent:
            x, z = spec['rooms'][0]
            lane['resident_chunk'] = [x, z + 1]
        if not gate or not eligible or id_ in {'outside-local-radius', 'overlap-at-local-cap'}:
            visits = []
        elif id_ in {'local-close-after-insert', 'separated-local-admission'}:
            visits = spec['rooms'][1:]
        else:
            visits = spec['rooms']
        visits = (extra_visits or {}).get(id_, visits)
        id_gen = iter(range(100, 500))
        for x, z in visits:
            ox, oz = 16*x + 3, 16*z + 4
            chunk = dict(origin=[ox, 72, oz], ffd_sample=[ox+1, 11, oz+1], packs=[],
                         biome='minecraft:plains' if spec['dimension'] == 0 else 'farmers_future_delight:nether_wastes')
            lane['chunks'].append(chunk)
            counter = 0
            stop = spec['chunk_override'] or 4
            first_counts = dict(zip(('gold-world-draw-1', 'gold-world-draw-2', 'gold-world-draw-3'), gold_draws))
            selected = (first_counts.get(id_, 1), 1, 1)
            for pi, limit in enumerate(selected):
                if counter >= stop:
                    break
                token = next(id_gen)
                raw = 0 if id_ == 'gold-world-draw-4' and pi == 0 else 4
                initial = raw if spec['budgets'][pi] < 0 else spec['budgets'][pi]
                pack = dict(initial_budget=raw, budget=initial, attempts=[])
                chunk['packs'].append(pack)
                if initial == 0:
                    continue
                pack.update(selected_budget=limit, row=dict(id=spec['species'], weight=8, min=1,
                                                           max=1 if spec['dimension'] == 0 else 3))
                for ai in range(limit):
                    if counter >= stop:
                        break
                    entity = next(id_gen)
                    inserted = not (spec['cancel_first_join'] and pi == ai == 0)
                    if inserted:
                        counter += 1
                        lane['added_rb_ids'].append(entity)
                    pack['attempts'].append(dict(pos=[ox + 2 + 2*ai, 72, oz + 2*pi], light=0, entity_id=entity,
                                                 check='ALLOW', ffd_in=token if ai else 0, ffd_out=token,
                                                 ffd_group_class=FFD_GROUP, post_init_clear=True, inserted=inserted,
                                                 chunk_counter=counter, chunk_limit=stop))
        lane['after'] = counts(ordinary + len(lane['added_rb_ids']), persistent)
    return report


class ProductionWitnessChecks(unittest.TestCase):
    def setUp(self):
        self.raw = production_witness()
        self.rows = {r['id']: r for r in self.raw['lanes']}

    def test_valid_trace_and_zero_initial_bound(self):
        validate_production_witness(self.raw, RUN_ID)

    def test_production_and_legacy_modes_require_their_own_evidence(self):
        with self.assertRaisesRegex(ValueError, 'Witness mode'):
            validate_production_witness(baseline_witness(), RUN_ID)
        with self.assertRaisesRegex(ValueError, 'Complete ordered scenario matrix'):
            validate_witness(self.raw, RUN_ID)

    def test_dungeon_bound_is_fixed_after_row_selection(self):
        self.rows['dungeon-fixed-one']['chunks'][0]['packs'][0]['selected_budget'] = 4
        with self.assertRaisesRegex(ValueError, 'Applied selected-row budget'):
            validate_production_witness(self.raw, RUN_ID)

    def test_selected_budget_sets_the_attempt_bound(self):
        self.rows['gold-world-draw-1']['chunks'][0]['packs'][0]['selected_budget'] = 2
        with self.assertRaisesRegex(ValueError, 'Missing attempt'):
            validate_production_witness(self.raw, RUN_ID)

    def test_gold_requires_all_three_counts_observed_in_full(self):
        with self.assertRaisesRegex(ValueError, 'cover all three selected counts'):
            validate_production_witness(production_witness((1, 2, 2)), RUN_ID)

    def test_cancelled_join_cannot_consume_the_chunk_counter(self):
        self.rows['gold-cancel-first-join']['chunks'][0]['packs'][0]['attempts'][0]['chunk_counter'] = 1
        with self.assertRaisesRegex(ValueError, 'Cumulative within-chunk counter'):
            validate_production_witness(self.raw, RUN_ID)

    def test_a_cancelled_join_still_needs_insertion_evidence(self):
        pack = self.rows['gold-cancel-first-join']['chunks'][0]['packs'][0]
        pack['attempts'][0]['inserted'] = True
        with self.assertRaisesRegex(ValueError, 'actual WorldServer.spawnEntity'):
            validate_production_witness(self.raw, RUN_ID)

    def test_overlapping_windows_use_the_union_instead_of_the_forge_scan(self):
        self.rows['overlap-at-global-cap']['cap']['limit'] = 39
        with self.assertRaisesRegex(ValueError, 'union is 306'):
            validate_production_witness(self.raw, RUN_ID)

    def test_global_threshold_equality_must_reject_before_the_local_gate(self):
        self.rows['separated-at-global-cap']['cap']['local_gate_reached'] = True
        with self.assertRaisesRegex(ValueError, 'local iterator entry'):
            validate_production_witness(self.raw, RUN_ID)

    def test_global_pass_does_not_admit_a_room_outside_local_radius(self):
        raw = production_witness(extra_visits={'outside-local-radius': [[10, 14]]})
        with self.assertRaisesRegex(ValueError, 'Rejected before the FFD sampler'):
            validate_production_witness(raw, RUN_ID)

    def test_local_update_must_close_the_second_room(self):
        raw = production_witness(extra_visits={'local-close-after-insert': [[8, 8], [9, 8]]})
        with self.assertRaisesRegex(ValueError, 'before the next room'):
            validate_production_witness(raw, RUN_ID)

    def test_room_for_the_under_cap_player_must_be_the_one_visited(self):
        raw = production_witness(extra_visits={'separated-local-admission': [[8, 8]]})
        with self.assertRaisesRegex(ValueError, 'under-cap player'):
            validate_production_witness(raw, RUN_ID)


class ProductionRunnerChecks(unittest.TestCase):
    def test_java_agent_mode_is_opt_in(self):
        p = Path('diagnostic.jar')
        args = ('java', p, [p], Path('profile'), Path('home'), Path('tmp'), RUN_ID)
        flag = '-Drb.looseBeeBudget.production=true'
        self.assertNotIn(flag, RELEASE['java_command'](*args))
        self.assertIn(flag, RELEASE['java_command'](*args, production=True))

    def test_production_requires_updated_release_and_agent(self):
        rb = 'com/teamresourceful/resourcefulbees/'
        prefix = RELEASE['PREFIX']
        release = {rb + 'worldgen/BeeNaturalSpawns.class': b'', rb + 'entity/EntityResourcefulBee.class': b'func_70636_d'}
        probe = {prefix + 'BudgetFixture.class': b'func_77192_a', prefix + 'BudgetMain.class': b'',
                 prefix + 'BudgetTrace.class': b'', prefix + 'launch/BudgetAgent.class': b'',
                 prefix + 'launch/BudgetTweaker.class': b'', 'META-INF/MANIFEST.MF': 'Premain-Class: ' + RELEASE['AGENT']}
        check = RELEASE['verify_jars']
        with self.assertRaisesRegex(ValueError, 'spawner transformer and hooks'):
            check(make_zip(release), make_zip(probe), production=True)
        for name in ('core/LooseBeeSpawnerTransformer', 'worldgen/LooseBeeSpawnHooks'):
            release[rb + name + '.class'] = b''
        with self.assertRaisesRegex(ValueError, 'rebuilt SRG probe'):
            check(make_zip(release), make_zip(probe), production=True)
        probe[prefix + 'launch/BudgetAgent.class'] = b'localGate'
        check(make_zip(release), make_zip(probe), production=True)


if __name__ == '__main__':
    unittest.main()
