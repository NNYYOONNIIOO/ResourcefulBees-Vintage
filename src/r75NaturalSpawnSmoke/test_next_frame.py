"""Pure in-memory protocol tests. These fixtures are not native scout evidence."""

from collections import Counter
from copy import deepcopy
from itertools import combinations
from pathlib import Path
import unittest
from unittest.mock import patch
from uuid import UUID

import contract as C
import next_frame as N

FRAME = N.frozen_frame()
PINS = dict(forge_port='1' * 64, forge_probe='2' * 64, reference_probe='3' * 64)
REG = C.encode(N.registration(PINS))
REG_SHA = C.sha(REG)
ORDER = FRAME['scout_order']


def req(lane='s01-forge'):
    return N.request(FRAME, REG_SHA, PINS, lane)


class Fixture:
    def __init__(self, lane, hit=None, *, frame_id='next'):
        frame = N.frozen_frame(frame_id)
        reg_sha = C.sha(C.encode(N.registration(PINS, frame_id)))
        self.request = N.request(frame, reg_sha, PINS, lane)
        index = ORDER.index(lane)
        run = str(UUID(int=index + 1))
        req_sha = C.sha(C.encode(self.request))
        count = N.CENTERS if hit is None else hit
        rows = []
        y = 73 if self.request['side'] == 'forge' else 93
        for i, (x, z) in enumerate(self.request['candidate_xz'][:count], 1):
            rows.append({'feet': [x, y, z], 'standing': 'dry_clear', 'biome': N.PLAINS,
                         'cells': [{'pos': [cx, y - 1, cz], 'biome': N.PLAINS if k < (39 if i == hit else 38) else 'minecraft:forest'}
                                   for k, (cx, cz) in enumerate(N.columns((x, z)))]})
        self.terrain = {'schema': N.schema('terrain'), 'request_sha256': req_sha, 'run_id': run, 'candidates': rows}
        before, after = N.boundary(self.request, count)
        self.source = {'schema': N.schema('source'), 'request_sha256': req_sha, 'run_id': run,
                       'world': self.request['world'], 'save': self.request['scout_save'], 'seed': self.request['seed'],
                       'phase': self.request['phase'], 'inputs_sha256': deepcopy(self.request['inputs_sha256']),
                       'before': before, 'after': after}
        self.receipt = {'schema': N.schema('receipt'), 'request_sha256': req_sha, 'run_id': run,
                        'save': self.request['scout_save'], 'status': 'COMPLETE', 'error': None,
                        'pid': 100 + index, 'jvm_exit': 0, 'normal_exit': True, 'fresh_save': True,
                        'start_ms': 15_000 * index, 'stop_ms': 15_000 * index + 10_000}
        self.log_override = None

    def evidence(self):
        terrain = C.encode(self.terrain)
        source = C.encode(self.source | {'terrain_sha256': C.sha(terrain)})
        marks = N.markers(self.request, self.receipt['request_sha256'], self.receipt, C.sha(terrain), C.sha(source))
        log = ('\r\n'.join('[main/INFO]: ' + m for m in marks) + '\r\n').encode('ascii')
        blobs = {'terrain.json': terrain, 'source.json': source, 'jvm.log': self.log_override or log}
        receipt = C.encode(self.receipt | {'files_sha256': {name: C.sha(raw) for name, raw in blobs.items()}})
        return receipt, lambda name, limit: blobs[name]

    def replay(self):
        return N.replay_lane(self.request, *self.evidence())


def matrix(fixtures, frame_id='next'):
    frame = N.frozen_frame(frame_id)
    reg_sha = C.sha(C.encode(N.registration(PINS, frame_id)))
    return N.replay_matrix(frame, reg_sha, PINS, {lane: f.evidence() for lane, f in fixtures.items()}.get)


class NextFrameTests(unittest.TestCase):
    def test_design_reproduces_exact_bytes_without_terrain(self):
        self.assertEqual(C.sha(C.encode(N.design())), '24d87f3ffa64453b2412c0a4b34222d0af8622e8e876419868f6bf72de6d806e')
        self.assertEqual(ORDER, ['s01-forge', 's01-reference', 's02-reference', 's02-forge'])
        old_seeds = [C.SEED, -2960452266623484036, -3416699907921264141, -434787031781739061, 6312290769307609575]
        all_seeds = old_seeds + [int(row['seed']) for row in FRAME['cohorts']]
        self.assertEqual(len({seed % 2**48 for seed in all_seeds}), len(all_seeds))
        for cohort in FRAME['cohorts']:
            centers = cohort['centers_xz']
            self.assertEqual(len(set(map(tuple, centers))), 24)
            self.assertTrue(all(384 <= max(abs(x), abs(z)) <= 768 and not x % 64 and not z % 64 for x, z in centers))
            self.assertEqual(set(Counter((x >= 0, z >= 0) for x, z in centers).values()), {6})
            self.assertEqual(cohort['forge_chunk_limit'], len(N.chunks(centers)))
        self.assertEqual(FRAME['budget']['total_survey_columns'], 4992)
        self.assertEqual(FRAME['budget']['total_scout_active_ms'], 1_200_000)

    def test_bootstrap_followup_is_independent_and_pinned_before_terrain(self):
        frame_id = 'bootstrap-followup'
        followup = N.frozen_frame(frame_id)
        digest = '00bf338f0ce06e120e0f6f2a1a7593a284b263983a8be8b7ab92001b3176a711'
        self.assertEqual(N.frame_sha(frame_id), digest)
        self.assertEqual(N.frame_id_for_sha(digest), frame_id)
        self.assertEqual([c['seed'] for c in followup['cohorts']], ['8726176195244733575', '4034332639544219306'])
        self.assertEqual(followup['world'], FRAME['world'])
        self.assertEqual(followup['platforms'], FRAME['platforms'])
        self.assertEqual(followup['geometry'], FRAME['geometry'])
        self.assertEqual(followup['budget'], FRAME['budget'])
        self.assertEqual(followup['scout_order'], ORDER)
        seeds = [C.SEED, -2960452266623484036, -3416699907921264141,
                 -434787031781739061, 6312290769307609575]
        for prior, current in zip(FRAME['cohorts'], followup['cohorts']):
            seeds.extend((int(prior['seed']), int(current['seed'])))
            self.assertNotEqual(prior['centers_xz'], current['centers_xz'])
            self.assertEqual(current['forge_chunk_limit'], len(N.chunks(current['centers_xz'])))
        self.assertEqual(len(seeds), len({s % 2**48 for s in seeds}))

    def test_r85_spread_preserves_contract_and_uses_disjoint_footprints(self):
        frame = N.frozen_frame(N.R85_FRAME)
        self.assertEqual(C.sha(C.encode(frame)), 'd3ae06284645960624e440fe5130eadd464243cda9140ff552c10444b312eb66')
        for key in ('scout_order', 'world', 'platforms', 'budget', 'base_protocol_sha256', 'future_player_protocol'):
            self.assertEqual(frame[key], FRAME[key])
        self.assertEqual(frame['geometry'], FRAME['geometry'] | {'chebyshev_max': 1536, 'min_center_chebyshev_separation': 256})
        self.assertEqual([c['seed'] for c in frame['cohorts']], ['-4643745385026951088', '1496651921087552050'])
        seeds = [C.SEED, -2960452266623484036, -3416699907921264141, -434787031781739061, 6312290769307609575]
        for label in N.FRAME_IDS:
            seeds.extend(int(row['seed']) for row in N.frozen_frame(label)['cohorts'])
        self.assertEqual(len(seeds), len({seed % 2**48 for seed in seeds}))
        for cohort in frame['cohorts']:
            centers = cohort['centers_xz']
            self.assertEqual(len(centers), 24)
            self.assertEqual(set(Counter((x >= 0, z >= 0) for x, z in centers).values()), {6})
            self.assertTrue(all(384 <= max(abs(x), abs(z)) <= 1536 and x % 64 == z % 64 == 0 for x, z in centers))
            self.assertTrue(all(max(abs(x - a), abs(z - b)) >= 256 for (x, z), (a, b) in combinations(centers, 2)))
            self.assertEqual(len({p for c in centers for p in N.columns(c)}), 1248)
            native = N.chunks(centers)
            self.assertEqual(len(native), cohort['forge_chunk_limit'])
            self.assertEqual(len(native), 1272)
            self.assertTrue(all((x & 1) == (z & 1) for x, z in native))

    def test_r85_needs_all_four_lanes_and_both_anchors_at_the_same_seed(self):
        # 38/52 everywhere except the synthetic explicit 39/52 hits.
        name = N.R85_FRAME
        split = {lane: Fixture(lane, hit, frame_id=name) for lane, hit in zip(ORDER, (1, None, 1, None))}
        first_two = {'s01-forge': split['s01-forge'], 's01-reference': Fixture('s01-reference', 2, frame_id=name)}
        incomplete = matrix(first_two, name)
        self.assertEqual(incomplete['status'], 'FRAME_INCOMPLETE_NOT_OBSERVED')
        self.assertIsNone(incomplete['terrain_pair'])
        no_pair = matrix(split, name)
        self.assertEqual(no_pair['status'], 'FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED')
        self.assertIsNone(no_pair['terrain_pair'])
        paired = matrix(split | first_two, name)
        self.assertEqual(paired['status'], 'TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED')
        self.assertEqual(paired['terrain_pair']['seed'], '-4643745385026951088')
        self.assertEqual(paired['terrain_pair']['reference']['plains_columns'], 39)
        self.assertTrue(all(x['window_state'] == 'NOT_OBSERVED_NO_LAUNCH_PLAN' for x in (incomplete, no_pair, paired)))

    def test_r85_rejects_r80_registration_and_cannot_promote_r80_receipts(self):
        old = 'bootstrap-followup'
        pin = C.encode(N.registration(PINS, old))
        with self.assertRaisesRegex(C.ContractError, 'Wrong registration frame'):
            N.read_registration(pin, C.sha(pin), N.R85_FRAME)
        result = matrix({'s01-forge': Fixture('s01-forge', 1, frame_id=old)}, N.R85_FRAME)
        self.assertEqual(result['lanes']['s01-forge']['status'], 'REJECTED')
        self.assertEqual(result['status'], 'SCOUT_REJECTED_OR_FAILED')
        self.assertIsNone(result['terrain_pair'])

    def test_frames_do_not_accept_each_others_registration_or_evidence(self):
        name = 'bootstrap-followup'
        frame = N.frozen_frame(name)
        pin = C.encode(N.registration(PINS, name))
        digest = C.sha(pin)
        self.assertEqual(N.read_registration(pin, digest, name), PINS)
        with self.assertRaisesRegex(C.ContractError, 'Wrong registration frame'):
            N.read_registration(pin, digest)
        with self.assertRaisesRegex(C.ContractError, 'Wrong registration frame'):
            N.read_registration(REG, REG_SHA, name)
        a = N.request(frame, digest, PINS, 's01-forge')
        b = N.request(frame, digest, PINS, 's01-reference')
        self.assertEqual(a['candidate_xz'], b['candidate_xz'])
        self.assertNotEqual(a['scout_save'], req()['scout_save'])
        foreign = Fixture('s01-forge', 1)
        replay = N.replay_matrix(frame, digest, PINS,
                                 lambda lane: foreign.evidence() if lane == 's01-forge' else None)
        self.assertEqual(replay['frame_sha256'], N.frame_sha(name))
        self.assertEqual(replay['lanes']['s01-forge']['status'], 'REJECTED')
        self.assertEqual(replay['status'], 'SCOUT_REJECTED_OR_FAILED')
        with self.assertRaisesRegex(C.ContractError, 'Unregistered frame SHA'):
            N.request(frame | {'world': {}}, digest, PINS, 's01-forge')

    def test_registration_needs_independent_pins_and_forbids_old_ffd_and_r50(self):
        self.assertEqual(N.read_registration(REG, REG_SHA), PINS)
        with self.assertRaisesRegex(C.ContractError, 'Registration SHA-256 mismatch'):
            N.read_registration(REG, '0' * 64)
        changed_ffd = C.encode(N.registration(PINS) | {'forge_ffd_sha256': '0' * 64})
        with self.assertRaisesRegex(C.ContractError, 'FFD'):
            N.read_registration(changed_ffd, C.sha(changed_ffd))
        with self.assertRaisesRegex(C.ContractError, 'R50'):
            N.registration(PINS | {'forge_port': N.R50_PORT})
        with self.assertRaisesRegex(C.ContractError, 'distinct'):
            N.registration(PINS | {'forge_probe': PINS['reference_probe']})

    def test_freeze_checks_official_ffd_bytes_before_other_jars(self):
        options = ['freeze', '--ffd-jar', 'ffd.jar']
        for name, digest in PINS.items():
            opt = '--' + name.replace('_', '-')
            options += [opt + '-jar', name + '.jar', opt + '-sha256', digest]
        with patch.object(N, 'check_jar', side_effect=C.ContractError('wrong FFD SHA')) as check:
            with patch('sys.stderr'):
                self.assertEqual(N.main(options), 2)
            check.assert_called_once_with(Path('ffd.jar'), C.FFD_SHA, 'official FFD 1.7.1 / 9983436')

    def test_request_independent_shared_geometry_and_distinct_runtime(self):
        a, b = req(), req('s01-reference')
        self.assertEqual(a['seed'], b['seed'])
        self.assertEqual(a['candidate_xz'], b['candidate_xz'])
        self.assertNotEqual(a['scout_save'], b['scout_save'])
        self.assertNotEqual(C.sha(C.encode(a)), C.sha(C.encode(b)))
        self.assertEqual(a['inputs_sha256']['ffd'], C.FFD_SHA)
        self.assertNotIn('ffd', b['inputs_sha256'])
        self.assertNotIn('anchor', a)
        self.assertNotIn('anchor', b)
        self.assertNotEqual(a['seed'], req('s02-forge')['seed'])
        with self.assertRaisesRegex(C.ContractError, 'Unknown lane'):
            req('r50-forge')

    def test_all_columns_mandatory_even_when_center_is_unsafe(self):
        first = Fixture('s01-forge', hit=2)
        first.terrain['candidates'][0]['standing'] = 'unsafe'
        self.assertEqual(first.replay()['plains_columns'], 39)
        first.terrain['candidates'][0]['cells'].pop()
        with self.assertRaisesRegex(C.ContractError, 'all 52'):
            first.replay()

    def test_wrong_column_order_center_and_nonterrain_fields_are_rejected(self):
        for mutation in ('column_order', 'r50_center', 'extra_field'):
            with self.subTest(mutation=mutation):
                scout = Fixture('s01-forge', hit=1)
                candidate = scout.terrain['candidates'][0]
                if mutation == 'column_order':
                    candidate['cells'].reverse()
                elif mutation == 'r50_center':
                    candidate['feet'] = [-256, 64, 256]
                else:
                    candidate['entities'] = []
                with self.assertRaises(C.ContractError):
                    scout.replay()

    def test_first_exact_plains_center_selected_and_no_overscout(self):
        scout = Fixture('s01-reference', hit=2)
        a, b = scout.terrain['candidates']
        a['cells'][38]['biome'] = N.PLAINS
        a['biome'] = 'minecraft:sunflower_plains'
        self.assertEqual(scout.replay()['anchor'], b['feet'])
        a['biome'] = N.PLAINS
        with self.assertRaisesRegex(C.ContractError, 'Read past'):
            scout.replay()

    def test_only_full_exhaustion_is_unavailable(self):
        scout = Fixture('s01-reference')
        result = scout.replay()
        self.assertEqual(result['status'], 'UNAVAILABLE')
        self.assertEqual(result['survey_columns'], 1248)
        self.assertNotIn('anchor', result)
        scout.terrain['candidates'].pop()
        with self.assertRaisesRegex(C.ContractError, 'Truncated'):
            scout.replay()

    def test_native_phase_seed_and_pins_must_match_exactly(self):
        for field, value in [('after', {'game_time': 0, 'server_tick': 0, 'chunk_holders': 1, 'initialized': False}),
                             ('phase', 'post_decoration'), ('seed', int(req('s01-reference')['seed'])),
                             ('inputs_sha256', req()['inputs_sha256'])]:
            with self.subTest(field=field):
                scout = Fixture('s01-reference', hit=1)
                scout.source[field] = value
                with self.assertRaisesRegex(C.ContractError, 'Native world'):
                    scout.replay()

    def test_forge_chunk_count_and_source_clock_are_strict(self):
        scout = Fixture('s01-forge', hit=1)
        scout.source['after']['loaded_chunks'] += 1
        with self.assertRaisesRegex(C.ContractError, 'phase boundary'):
            scout.replay()
        scout = Fixture('s01-forge', hit=1)
        scout.source['before']['players'] = False  # not an integer zero
        with self.assertRaisesRegex(C.ContractError, 'phase boundary'):
            scout.replay()

    def test_cross_side_and_cross_seed_scouts_cannot_be_aliased(self):
        evidence = Fixture('s01-forge', hit=1).evidence()
        for other in ('s01-reference', 's02-forge'):
            with self.assertRaisesRegex(C.ContractError, 'Wrong request/run identity'):
                N.replay_lane(req(other), *evidence)

    def test_native_marker_and_raw_hash_are_checked(self):
        scout = Fixture('s01-forge', hit=1)
        receipt, artifact = scout.evidence()
        with self.assertRaisesRegex(C.ContractError, 'SHA-256 mismatch'):
            N.replay_lane(scout.request, receipt, lambda name, limit: artifact(name, limit) + b' ')
        scout.log_override = b'RB_R75_NEXT_SCOUT COMPLETE manually assembled\n'
        with self.assertRaisesRegex(C.ContractError, 'native scout marker'):
            scout.replay()

    def test_wall_budget_fresh_save_and_normal_exit_are_mandatory(self):
        for key, value in [('stop_ms', N.SCOUT_MS + 1), ('jvm_exit', None), ('fresh_save', False), ('normal_exit', False)]:
            with self.subTest(key=key):
                scout = Fixture('s01-forge', hit=1)
                scout.receipt[key] = value
                with self.assertRaises(C.ContractError):
                    scout.replay()

    def test_no_slot_or_incomplete_roster_never_promote(self):
        for fixtures in ({}, {lane: Fixture(lane, hit=1) for lane in ORDER[:2]}):
            result = matrix(fixtures)
            self.assertIsNone(result['terrain_pair'])
            self.assertEqual(result['status'], 'FRAME_INCOMPLETE_NOT_OBSERVED')
            self.assertEqual(N.EXIT[result['status']], 3)
            self.assertEqual(result['window_state'], 'NOT_OBSERVED_NO_LAUNCH_PLAN')
            self.assertEqual(result['lanes'][ORDER[-1]], {'status': 'NOT_RUN'})

    def test_timeout_is_failed_never_zero_or_exhaustion(self):
        failure = Fixture(ORDER[0])
        failure.receipt.update(status='FAILED', error='native scout timed out', normal_exit=False, jvm_exit=None,
                               stop_ms=N.SCOUT_MS + 1)
        result = matrix({ORDER[0]: failure})
        self.assertEqual(N.EXIT[result['status']], 2)
        self.assertEqual(result['lanes'][ORDER[0]]['status'], 'FAILED')
        self.assertNotIn('candidate_count', result['lanes'][ORDER[0]])
        self.assertIsNone(result['terrain_pair'])

    def test_overlap_duplicate_run_or_hole_rejects_archive(self):
        for problem in ('overlap', 'same_uuid', 'missing'):
            with self.subTest(problem=problem):
                a, b = (Fixture(lane, hit=1) for lane in ORDER[:2])
                if problem == 'overlap':
                    b.receipt['start_ms'] = a.receipt['stop_ms'] - 1
                if problem == 'same_uuid':
                    for row in (b.receipt, b.source, b.terrain):
                        row['run_id'] = a.receipt['run_id']
                archives = ({ORDER[0]: a} if problem != 'missing' else {}) | {ORDER[1]: b}
                result = matrix(archives)
                self.assertEqual(result['lanes'][ORDER[1]]['status'], 'REJECTED')
                self.assertEqual(N.EXIT[result['status']], 2)

    def test_two_single_sided_hits_on_different_seeds_do_not_pair(self):
        fixtures = {lane: Fixture(lane, hit=1 if lane in ('s01-forge', 's02-reference') else None) for lane in ORDER}
        result = matrix(fixtures)
        self.assertIsNone(result['terrain_pair'])
        self.assertEqual(result['status'], 'FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED')
        self.assertEqual(N.EXIT[result['status']], 4)

    def test_full_replay_keeps_separate_anchors_and_promotes_at_most_one_pair(self):
        fixtures = {lane: Fixture(lane, hit=1 + i % 2) for i, lane in enumerate(ORDER)}
        result = matrix(fixtures)
        self.assertEqual(result['status'], 'TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED')
        self.assertEqual(N.EXIT[result['status']], 0)
        pair = result['terrain_pair']
        self.assertEqual(pair['seed_index'], 1)
        for side in N.SIDES:
            scout = fixtures['s01-' + side]
            self.assertEqual(pair[side]['anchor'], scout.terrain['candidates'][-1]['feet'])
        self.assertNotEqual(pair['forge']['anchor'], pair['reference']['anchor'])
        self.assertEqual(result['window_state'], 'NOT_OBSERVED_NO_LAUNCH_PLAN')
        self.assertNotIn('witness', result)


if __name__ == '__main__':
    unittest.main()
