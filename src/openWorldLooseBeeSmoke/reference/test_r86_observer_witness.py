"""Synthetic R86 ABI tests only: no terrain, launch, receipt or observed sample is produced."""

from contextlib import redirect_stderr
from io import BytesIO, StringIO
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import verify as v
from test_reference import join, new_lane, proof


PAIR = '0123456789abcdef' * 4
SEEDS = ('-9223372036854775808', '9223372036854775807')
NEW_SCHEMAS = {'forge': 'rb-forge-open-world-loose-bee-plan/v2',
               'reference': 'rb26-open-world-loose-bee-plan/v2'}
OLD_WITNESSES = {'forge': 'rb-forge-open-world-loose-bee-witness/v1',
                 'reference': 'rb26-open-world-loose-bee-witness/v1'}
APIS = {'forge': v.F, 'reference': vars(v)}
BOUNDS_Y = {'forge': (0, 255), 'reference': (-64, 318)}


def paired_plan(side, legacy_raw, seed, *, keep_anchor=False):
    plan = json.loads(legacy_raw) | dict(schema=NEW_SCHEMAS[side], world_seed=seed, terrain_pair_sha256=PAIR)
    if not keep_anchor:
        plan['anchor'] = [-503, BOUNDS_Y[side][1], 911]  # Outside the v1 blind lattice.
    return plan


def window(side, seed=SEEDS[0]):
    _, legacy_raw, _ = new_lane(side)
    raw = v.encode(paired_plan(side, legacy_raw, seed))
    witness = proof(raw, side)
    witness['runtime']['seed'] = int(seed)
    witness['joins'] = [join(raw, side=side)]
    return raw, witness


def cli_status(api, argv, blobs):
    def open_bytes(path, mode):
        assert mode == 'rb'
        return BytesIO(blobs[Path(path)])

    with patch.object(Path, 'open', open_bytes), redirect_stderr(StringIO()) as err:
        status = api['main'](argv)
    return status, err.getvalue()


class R86ObserverWitness(unittest.TestCase):
    def test_raw_v1_witness_supports_both_new_signed_long_limits(self):
        for side, api in APIS.items():
            for seed, focal in zip(SEEDS, (39, 52), strict=True):
                with self.subTest(side=side, seed=seed):
                    raw, witness = window(side, seed)
                    plan = json.loads(raw)
                    plan['survey']['focal_cells'] = focal
                    raw = v.encode(plan)
                    witness['plan_sha256'] = v.sha(raw)
                    witness_raw = v.encode(witness)
                    self.assertEqual(witness['schema'], OLD_WITNESSES[side])
                    self.assertNotIn('terrain_pair_sha256', witness)
                    checked = api['check_paired_plan'](plan_raw=raw, expected_seed=seed, expected_pair_sha256=PAIR)
                    self.assertEqual(checked, plan)
                    report = api['verify_paired'](plan_raw=raw, witness_raw=witness_raw, expected_seed=seed,
                                                  expected_pair_sha256=PAIR)
                    self.assertEqual(report['status'], 'OBSERVED')
                    self.assertEqual((report['plan_sha256'], report['witness_sha256']), (v.sha(raw), v.sha(witness_raw)))
                    self.assertIs(type(report['runtime']['seed']), int)
                    self.assertEqual(report['runtime']['seed'], int(seed))
                    data = report['data']
                    self.assertEqual((data['anchor'], data['survey']), (plan['anchor'], {'cells': 52, 'focal_cells': focal}))
                    self.assertEqual((data['warmup_ticks'], data['start_tick'], data['end_tick'], data['observed_ticks']),
                                     (1200, 1400, 7400, 6000))
                    self.assertEqual(data['arrivals'], [{k: witness['joins'][0][k]
                                                        for k in ('uuid', 'tick', 'pos', 'biome', 'species')}])

    def test_well_formed_but_wrong_expected_pins_are_rejected_by_both_entrypoints(self):
        for side, api in APIS.items():
            raw, witness = window(side)
            for seed, pair, reason in ((SEEDS[1], PAIR, 'world_seed'), (SEEDS[0], 'a' * 64, 'terrain_pair_sha256')):
                with self.subTest(side=side, reason=reason):
                    with self.assertRaisesRegex(ValueError, reason):
                        api['check_paired_plan'](raw, seed, pair)
                    with self.assertRaisesRegex(ValueError, reason):
                        api['verify_paired'](raw, v.encode(witness), seed, pair)

    def test_plan_seed_and_expected_seed_cannot_agree_on_noncanonical_or_out_of_range_value(self):
        invalid = (0, True, None, 1.0, '', '+1', '-0', '01', '-01', '1.0', '1e0', '1\n', ' 1', '\uff11',
                   '-9223372036854775809', '9223372036854775808', '9' * 20)
        for side, api in APIS.items():
            raw, _ = window(side, '0')
            plan = json.loads(raw)
            self.assertEqual(api['check_paired_plan'](raw, '0', PAIR)['world_seed'], '0')
            for bad in invalid:
                with self.subTest(side=side, seed=bad):
                    with self.assertRaisesRegex(ValueError, 'world_seed'):
                        api['check_paired_plan'](v.encode(plan | {'world_seed': bad}), bad, PAIR)
                    with self.assertRaisesRegex(ValueError, 'expected_seed'):
                        api['check_paired_plan'](raw, bad, PAIR)

    def test_plan_and_expected_pair_digest_are_exact_lowercase_hex_strings(self):
        for side, api in APIS.items():
            raw, _ = window(side)
            plan = json.loads(raw)
            for bad in (PAIR.upper(), PAIR[:-1], PAIR + '0', 'g' + PAIR[1:], PAIR + '\n', 0, None, True):
                with self.subTest(side=side, pair=bad):
                    with self.assertRaisesRegex(ValueError, 'lowercase SHA-256'):
                        api['check_paired_plan'](v.encode(plan | {'terrain_pair_sha256': bad}), SEEDS[0], bad)
                    with self.assertRaisesRegex(ValueError, 'lowercase SHA-256'):
                        api['check_paired_plan'](raw, SEEDS[0], bad)

    def test_paired_plan_has_exact_version_and_fields(self):
        for side, api in APIS.items():
            raw, _ = window(side)
            plan = json.loads(raw)
            old_schema = plan['schema'].replace('/v2', '/v1')
            other_schema, = (schema for other, schema in NEW_SCHEMAS.items() if other != side)
            for bad_schema in (old_schema, other_schema):
                with self.subTest(side=side, schema=bad_schema), self.assertRaisesRegex(ValueError, 'schema|plan/protocol'):
                    api['check_paired_plan'](v.encode(plan | {'schema': bad_schema}), SEEDS[0], PAIR)
            for key in ('world_seed', 'terrain_pair_sha256', 'probe_sha256'):
                with self.subTest(side=side, missing=key), self.assertRaisesRegex(ValueError, 'unexpected fields'):
                    api['check_paired_plan'](v.encode({k: value for k, value in plan.items() if k != key}), SEEDS[0], PAIR)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'unexpected fields'):
                api['check_paired_plan'](v.encode(plan | {'extra': None}), SEEDS[0], PAIR)

    def test_exact_survey_and_existing_axis_bounds(self):
        for side, api in APIS.items():
            raw, _ = window(side)
            plan = json.loads(raw)
            ymin, ymax = BOUNDS_Y[side]
            for y in (ymin, ymax):
                with self.subTest(side=side, y=y):
                    api['check_paired_plan'](v.encode(plan | {'anchor': [-29999872, y, 29999872]}), SEEDS[0], PAIR)
            for anchor in ([-503, ymin - 1, 911], [-503, ymax + 1, 911], [-29999873, ymin, 0], [0, ymax, 29999873]):
                with self.subTest(side=side, anchor=anchor), self.assertRaisesRegex(ValueError, 'anchor'):
                    api['check_paired_plan'](v.encode(plan | {'anchor': anchor}), SEEDS[0], PAIR)
            for cells, focal in ((51, 39), (53, 40), (52.0, 39), (52, 38), (52, 53), (52, 39.0), (52, True)):
                with self.subTest(side=side, cells=cells, focal=focal), self.assertRaisesRegex(ValueError, 'survey'):
                    api['check_paired_plan'](v.encode(plan | {'survey': {'cells': cells, 'focal_cells': focal}}), SEEDS[0], PAIR)

    def test_runtime_seed_requires_matching_numeric_signed_long(self):
        for side, api in APIS.items():
            raw, witness = window(side, '1')
            for bad in (v.SEED, -1, '1', 1.0, True, None, 1 << 63, -(1 << 63) - 1):
                with self.subTest(side=side, seed=bad), self.assertRaisesRegex(ValueError, 'runtime pins|pinned mod build'):
                    witness['runtime']['seed'] = bad
                    api['verify_paired'](raw, v.encode(witness), '1', PAIR)

    def test_old_witness_shape_is_exact_and_cannot_be_reused_across_plan_bytes(self):
        binding_error = 'exact frozen plan|plan, protocol'
        shape_error = 'schema|unexpected fields|completed 26.3'
        for side, api in APIS.items():
            _, legacy_raw, _ = new_lane(side)
            raw = v.encode(paired_plan(side, legacy_raw, str(v.SEED), keep_anchor=True))
            witness = proof(legacy_raw, side)
            witness['joins'] = [join(legacy_raw, side=side)]
            with self.subTest(side=side, case='witness frozen to v1 plan'), self.assertRaisesRegex(ValueError, binding_error):
                api['verify_paired'](raw, v.encode(witness), str(v.SEED), PAIR)
            witness['plan_sha256'] = v.sha(raw)
            self.assertEqual(api['verify_paired'](raw, v.encode(witness), str(v.SEED), PAIR)['status'], 'OBSERVED')
            with self.subTest(side=side, case='same plan value, different bytes'), self.assertRaisesRegex(ValueError, binding_error):
                api['verify_paired'](raw + b' ', v.encode(witness), str(v.SEED), PAIR)
            for changed in (witness | {'schema': OLD_WITNESSES[side].replace('/v1', '/v2')},
                            witness | {'terrain_pair_sha256': PAIR}):
                with self.subTest(side=side, schema=changed['schema']), self.assertRaisesRegex(ValueError, shape_error):
                    api['verify_paired'](raw, v.encode(changed), str(v.SEED), PAIR)

    def test_runtime_and_modern_scout_pins_are_still_required(self):
        for side, api in APIS.items():
            raw, witness = window(side)
            if side == 'reference':
                with self.assertRaisesRegex(ValueError, 'plan/protocol'):
                    api['check_paired_plan'](v.encode(json.loads(raw) | {'protocol_sha256': 'c' * 64}), SEEDS[0], PAIR)
                with self.assertRaisesRegex(ValueError, 'terrain hash'):
                    api['verify_paired'](raw, v.encode(witness | {'scout_sha256': 'c' * 64}), SEEDS[0], PAIR)
                player = witness['player'] | {'simulation_distance': 5}
                with self.assertRaisesRegex(ValueError, 'simulation distance'):
                    api['verify_paired'](raw, v.encode(witness | {'player': player}), SEEDS[0], PAIR)
                witness['runtime']['loaded_sha256']['probe'] = 'c' * 64
            else:
                witness['runtime']['probe_sha256'] = 'c' * 64
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'runtime pins|pinned mod build'):
                api['verify_paired'](raw, v.encode(witness), SEEDS[0], PAIR)

    def test_observed_zero_requires_confirmed_native_bat_if_no_bee_arrives(self):
        for side, api in APIS.items():
            raw, witness = window(side)
            for rows in ([], [join(raw, v.BAT, side=side, end='missing', canceled=True)]):
                with self.subTest(side=side, joins=len(rows)):
                    result = api['verify_paired'](raw, v.encode(witness | {'joins': rows}), SEEDS[0], PAIR)
                    self.assertEqual(result['status'], 'UNAVAILABLE')
                    self.assertNotIn('data', result)
            witness['joins'] = [join(raw, v.BAT, side=side)]
            result = api['verify_paired'](raw, v.encode(witness), SEEDS[0], PAIR)
            self.assertEqual((result['status'], result['confirmed_native_bat_joins']), ('OBSERVED', 1))
            self.assertEqual(result['data']['arrivals'], [])

    def test_positive_join_cannot_rescue_an_invalid_or_incomplete_window(self):
        for side, api in APIS.items():
            raw, witness = window(side)
            ticks = witness['ticks']
            row, = witness['joins']
            x, y, z = row['pos']
            cases = (({'status': 'ABORTED'}, 'complete'), ({'ticks': ticks[:-1]}, 'tick count'),
                     ({'ticks': ticks[:-1] + [[ticks[-1][1], ticks[-1][1] + 1]]}, 'Nonconsecutive'),
                     ({'joins': [row | {'tick': 1399}]}, 'tick outside'),
                     ({'joins': [row | {'tick': 7400}]}, 'tick outside'),
                     ({'joins': [row | {'pos': [x + 129, y, z]}]}, 'outside'),
                     ({'joins': [row | {'stack': row['stack'][:-1]}]}, 'native.*path'),
                     ({'joins': [row | {'cancelled': True}]}, 'Cancelled native join'))
            for index, (change, reason) in enumerate(cases):
                with self.subTest(side=side, case=index), self.assertRaisesRegex(ValueError, reason):
                    api['verify_paired'](raw, v.encode(witness | change), SEEDS[0], PAIR)

    def test_legacy_apis_reject_v2_even_with_legacy_seed_and_anchor(self):
        for side, api in APIS.items():
            with self.subTest(side=side):
                scout, legacy_raw, binding = new_lane(side)
                plan = paired_plan(side, legacy_raw, str(v.SEED), keep_anchor=True)
                raw = v.encode(plan)
                witness = proof(raw, side)
                witness['joins'] = [join(raw, side=side)]
                witness_raw = v.encode(witness)
                legacy_check = api['check_plan'] if side == 'forge' else api['validate_plan26']
                legacy = legacy_check(legacy_raw)
                with self.assertRaisesRegex(ValueError, 'unexpected fields'):
                    legacy_check(raw)
                with self.assertRaisesRegex(ValueError, 'unexpected fields'):
                    v.verify_lane(raw, scout, witness_raw, side, binding)
                with self.assertRaisesRegex(ValueError, 'unexpected fields'):
                    api['check_paired_plan'](legacy_raw, str(v.SEED), PAIR)
                if side == 'forge':
                    with self.assertRaisesRegex(ValueError, 'unexpected fields'):
                        api['verify'](raw, witness_raw)
                else:
                    for supplied in (legacy, plan):
                        with self.assertRaisesRegex(ValueError, 'unexpected fields'):
                            api['verify26'](raw, witness_raw, supplied)
                    witness['plan_sha256'] = v.sha(legacy_raw)
                    self.assertEqual(api['verify26'](legacy_raw, v.encode(witness), legacy)['status'], 'OBSERVED')

    def test_legacy_cli_rejects_v2_on_both_sides(self):
        protocol_raw = v.PROTOCOL.read_bytes()
        for side in APIS:
            scout, legacy_raw, binding = new_lane(side)
            raw = v.encode(paired_plan(side, legacy_raw, str(v.SEED), keep_anchor=True))
            paths = {Path('plan.json'): raw, Path('witness.json'): v.encode(proof(raw, side)),
                     Path('scout.json'): scout, v.PROTOCOL: protocol_raw}
            args = ['verify', '--plan', 'plan.json', '--witness', 'witness.json']
            lane_args = args + ['--side', side, '--scout', 'scout.json']
            commands = [(vars(v), lane_args)]
            if side == 'forge':
                paths[Path('binding.json')] = binding
                lane_args += ['--binding', 'binding.json']
                commands += [(v.F, args), (v.F, ['check-plan', '--plan', 'plan.json'])]
            for api, argv in commands:
                with self.subTest(side=side, argv=argv):
                    status, error = cli_status(api, argv, paths)
                    self.assertEqual(status, 2)
                    self.assertIn('unexpected fields', error)

    def test_legacy_survey_and_lattice_rules_do_not_change(self):
        _, raw, _ = new_lane('forge')
        plan = json.loads(raw) | {'survey': {'cells': 4, 'focal_cells': 3}}
        self.assertEqual(v.F['check_plan'](v.encode(plan)), plan)
        _, raw, _ = new_lane('reference')
        with self.assertRaisesRegex(ValueError, 'outside blind lattice'):
            v.validate_plan26(v.encode(json.loads(raw) | {'anchor': [-503, 108, 911]}))


if __name__ == '__main__':
    unittest.main()
