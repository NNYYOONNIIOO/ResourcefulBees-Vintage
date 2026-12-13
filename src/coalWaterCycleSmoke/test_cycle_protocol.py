"""Synthetic rows exercise the receipt and comparisons only. No gameplay proof is produced."""
import unittest

import cycle_protocol as P


def rows(engine, rb_refill=False, change_ffd_vy=False):
    output = [f'{P.SCHEMA}\t{engine}']
    state = {}
    for actor, lane, tick in P.expected_keys(engine):
        phase = P.phase(lane, tick)
        wet = phase in ('submerged', 'resubmerged', 'wet')
        modern = actor == 'ref' or actor == 'rb' and rb_refill
        old_air, old_health, old_wet = state.get((actor, lane), (300, 80 if lane == 'breath' else 10, 0))
        air = old_air - 1 if wet else min(300, old_air + 4) if modern else 300
        wet_ticks = old_wet + 1 if wet else 0
        attacks = (2.0,) if air == -20 else (1.0,) if wet_ticks >= 21 and wet_ticks % 10 == 1 else ()
        air = 0 if air == -20 else air
        health = old_health - sum(attacks)
        state[actor, lane] = air, health, wet_ticks
        running = phase == 'wet' and tick >= 8 + int(lane[-1])
        y = 0.14 if running else 0.125
        vy = 0.025 if running and change_ffd_vy and actor == 'ffd' else 0.02 if running else 0.0
        entity_id = 41000 + (32 if actor == 'ffd' else 0) + 2 * P.LANES.index(lane)
        flags = lambda b: str(b).lower()
        hits = ','.join(map(str, attacks)) if attacks else '-'
        output.append('\t'.join(map(str, ['tick', actor, lane, tick, phase, tick, entity_id, flags(wet), flags(wet),
                                          wet_ticks, air, health, 20 if attacks else 0, 10 if attacks else 0,
                                          flags(running), flags(running), 0.5 if wet else 3.5, y, 0.5,
                                          0.0, vy, 0.0, hits, hits])))
    return [*output, f'PASS\t{P.SCHEMA}']


class TestWaterCycleProtocol(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.ref = P.parse(rows('reference'), 'reference')
        cls.baseline = P.parse(rows('forge'), 'forge')
        cls.candidate = P.parse(rows('forge', rb_refill=True), 'forge')

    def test_baseline_gate_requires_observed_first_dry_recovery_difference(self):
        report = P.comparison(self.ref, self.baseline)
        self.assertTrue(report['passed'])
        self.assertEqual(report['baseline_first_rb_air_difference'],
                         {'tick': 327, 'phase': 'air', 'reference': -2, 'rb': 300})
        self.assertFalse(P.comparison(self.ref, self.candidate)['passed'])

    def test_candidate_gate_checks_reentry_and_native_ffd(self):
        self.assertTrue(P.comparison(self.ref, self.baseline, self.candidate)['passed'])
        self.assertFalse(P.comparison(self.ref, self.baseline, self.baseline)['passed'])
        ffd_regressed = P.parse(rows('forge', rb_refill=True, change_ffd_vy=True), 'forge')
        report = P.comparison(self.ref, self.baseline, ffd_regressed)
        self.assertFalse(report['passed'])
        self.assertIsNone(report['candidate_first_rb_air_difference'])
        self.assertEqual(report['first_ffd_difference']['lane'], 'float0')

    def test_exact_regression_accepts_fixed_baseline_and_checks_all_actor_frames(self):
        report = P.exact_regression(self.ref, self.candidate, self.candidate)
        self.assertTrue(report['passed'])
        self.assertEqual(report['matched_forge_rows'], {'rb': 692, 'ffd': 692})
        self.assertEqual(report['matched_reference_air_rows'], 500)
        ffd_regressed = P.parse(rows('forge', rb_refill=True, change_ffd_vy=True), 'forge')
        report = P.exact_regression(self.ref, self.candidate, ffd_regressed)
        self.assertFalse(report['passed'])
        self.assertIsNone(report['first_forge_difference']['rb'])
        self.assertEqual(report['first_forge_difference']['ffd']['lane'], 'float0')
        self.assertEqual(report['matched_reference_air_rows'], 500)

    def test_exact_regression_rejects_equal_forge_frames_when_air_is_wrong(self):
        report = P.exact_regression(self.ref, self.baseline, self.baseline)
        self.assertFalse(report['passed'])
        self.assertEqual(report['first_forge_difference'], {'rb': None, 'ffd': None})
        self.assertEqual(report['candidate_first_rb_air_difference']['tick'], 327)
        self.assertFalse(P.exact_regression(self.ref, self.baseline, self.candidate)['passed'])

    def test_truncation_duplicate_and_missing_phase_are_not_a_pass(self):
        data = rows('reference')
        for broken in (data[:-1], [*data[:20], data[20], *data[20:]], [*data[:20], data[19], *data[21:]],
                       [*data[:20], data[20].replace('\twarmup\t', '\twet\t'), *data[21:]]):
            with self.assertRaises(ValueError):
                P.parse(broken, 'reference')

    def test_goal_eligibility_without_request_or_impulse_is_rejected(self):
        data = rows('reference')
        for i, line in enumerate(data[1:-1], start=1):
            cols = line.split('\t')
            if cols[2] == 'float0':
                cols[15] = 'false'
                data[i] = '\t'.join(cols)
        with self.assertRaisesRegex(ValueError, 'no real active FloatGoal jump'):
            P.parse(data, 'reference')

    def test_nonfinite_and_silent_damage_are_rejected(self):
        data = rows('forge')
        parts = data[1].split('\t')
        parts[20] = 'nan'
        with self.assertRaisesRegex(ValueError, 'Nonfinite'):
            P.parse([data[0], '\t'.join(parts), *data[2:]], 'forge')
        index = next(i for i, line in enumerate(data) if '\trb\tbreath\t21\t' in line)
        parts = data[index].split('\t')
        parts[-1] = '-'
        with self.assertRaisesRegex(ValueError, 'health change'):
            P.parse([*data[:index], '\t'.join(parts), *data[index + 1:]], 'forge')

    def test_receipt_requires_confirmed_exit_and_original_inputs_and_rows(self):
        data = rows('forge')
        identity = dict(forge=P.FORGE, ffd_file=P.FFD, ffd_sha256=P.FFD_SHA,
                        port_sha256='1' * 64, probe_sha256='2' * 64,
                        universal_sha256=P.UNIVERSAL_SHA, server_sha256=P.SERVER_SHA)
        receipt = dict(schema=P.RECEIPT_SCHEMA, engine='forge', capture='forge-srg-registered-bees',
                       inputs=identity, passed=True, exit_code=0, child_exit_confirmed=True,
                       source=dict(port_commit=None, port_candidate='synthetic-unit-only'),
                       rows=data, witness_sha256=P.digest(data), log_sha256='3' * 64)
        self.assertEqual(len(P.verified_receipt(receipt, 'forge')['ffd']['breath']), 500)
        for altered in (dict(child_exit_confirmed=False), dict(exit_code=1), dict(witness_sha256='0' * 64),
                        dict(inputs=dict(identity, ffd_sha256='4' * 64)),
                        dict(source=dict(port_commit='f' * 40, port_candidate='invalid-both'))):
            with self.assertRaises(ValueError):
                P.verified_receipt(dict(receipt, **altered), 'forge')


if __name__ == '__main__':
    unittest.main()
