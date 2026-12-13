"""Offline checks over synthetic evidence only; no filesystem fixtures or launcher."""
from copy import deepcopy
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile

import check_ticks as T

R = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
S = R['SHARED']
RUN, PORT, SIDECAR = 'a' * 32, 'b' * 64, 'c' * 64
TRACE = Path('r75-honey-fall-fixture-trace.json')


def witness():
    proof = {**T.HEADER, 'run': RUN, 'rounds': []}
    for i in range(4):
        lanes = {}
        for j, (name, block) in enumerate(T.LANES.items()):
            shallow = name == 'shallow'
            feet = 0.75 if shallow else 0.125
            fluid = name in ('honey', 'rainbow', 'water')
            start = 18.0 if i == 0 or name == 'air' else 18 / 2**i if name == 'lava' else 0.0
            end = 18.0 if name == 'air' else start / 2 if name == 'lava' else 0.0
            before = dict(distance=start, ground=False, native_water=i > 0 and fluid, native_lava=name == 'lava',
                          block=block, level=int(shallow), above='minecraft:air', below='minecraft:stone',
                          box=[0.05, feet, 0.05, 0.95, feet + 0.9, 0.95], motion=[0.0, 0.0, 0.0])
            lanes[name] = dict(entity_id=100 + j, age=i + 1, cell=[-12 + 4 * (j % 3), 80, 5 + 5 * (j // 3)],
                               before=before, after={**deepcopy(before), 'distance': end, 'native_water': fluid})
        proof['rounds'].append(dict(tick=43 + i, lanes=lanes))
    return proof


def combined_witness():
    proof = witness()
    proof['schema'] = T.AIRBORNE_SCHEMA
    lanes = {}
    for i, (name, (block, level)) in enumerate(T.MOVE_LANES.items()):
        before = dict(distance=4.0, age=0, ground=False, collided=False, no_clip=False,
                      native_water=False, native_lava=False, block=block, level=level, above=T.AIR, above2=T.AIR,
                      below=T.STONE, box=[0.05, 1.5, 0.05, 0.95, 2.4, 0.95], motion=[0.0, 0.0, 0.0])
        after = {**deepcopy(before), 'box': [0.05, 0.75, 0.05, 0.95, 1.65, 0.95],
                 'distance': 4.75 if name == 'dry_air' else 4.0}
        lanes[name] = dict(entity_id=200 + i, cell=[-12 + 4 * i, 80, 13], resolved_dy=-0.75, before=before, after=after)
    proof['airborne'] = dict(path='native-entity-move-airborne', mover='SELF', requested_dy=-0.75, fall_events=0,
                             tick=proof['rounds'][-1]['tick'], lanes=lanes)
    return proof


def passed_receipt(raw, schema=R['RECEIPT']):
    return dict(schema=schema, run=RUN, status='PASS', error=None, publication_failed=False, inputs_unchanged=True,
                java_version=S['JAVA_VERSION'], disposition='discard_after_receipt', sha256=R['hashes'](PORT, SIDECAR),
                save_sha256={'level.dat': 'd' * 64, 'region/r.-1.0.mca': 'e' * 64}, pid=123,
                launch_attempted=True, child_exit_confirmed=True, exit_code=0,
                desktop_witness='Private child PID: 123\nPrivate child exit: 0\n', trace=S['trace_record'](TRACE, raw))


class TickContract(unittest.TestCase):
    def test_complete_same_world_witness(self):
        proof = witness()
        self.assertEqual(R['validate_raw'](S['json_bytes'](proof), RUN), proof)

    def test_landing_only_multiplier_and_old_legacy_reset_both_fail(self):
        for lane, actual, reason in [('honey', 18.0, 'landing only'), ('rainbow', 2.7, 'per-tick 0.15'),
                                     ('shallow', 18.0, 'legacy water scan only')]:
            with self.subTest(reason=reason), self.assertRaisesRegex(ValueError, f'{lane}: .*expected 0.0'):
                proof = witness()
                proof['rounds'][0]['lanes'][lane]['after']['distance'] = actual
                T.validate_trace(proof, RUN)

    def test_shallow_must_intersect_flow_and_miss_water_scan(self):
        for field, actual in [('native_water', True), ('level', 0), ('above', T.RAINBOW),
                              ('box', [0.05, 0.8, 0.05, 0.95, 1.7, 0.95])]:
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, 'shallow/after'):
                proof = witness()
                proof['rounds'][0]['lanes']['shallow']['after'][field] = actual
                T.validate_trace(proof, RUN)

    def test_vanilla_control_paths_are_independent(self):
        for lane, key, value in [('air', 'distance', 0.0), ('water', 'native_water', False),
                                 ('water', 'distance', 18.0), ('lava', 'native_lava', False), ('lava', 'distance', 0.0)]:
            with self.subTest(lane=lane, key=key), self.assertRaises(ValueError):
                proof = witness()
                proof['rounds'][0]['lanes'][lane]['after'][key] = value
                T.validate_trace(proof, RUN)

    def test_ticks_and_unchanged_entity_carryover(self):
        for field, value in [('entity_id', 999), ('age', 1), ('cell', [8, 80, 5])]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                proof = witness()
                proof['rounds'][1]['lanes']['honey'][field] = value
                T.validate_trace(proof, RUN)
        proof = witness()
        proof['rounds'][1]['lanes']['honey']['before']['distance'] = 18
        with self.assertRaisesRegex(ValueError, 'carryover'):
            T.validate_trace(proof, RUN)
        proof = witness()
        proof['rounds'][1]['tick'] += 1
        with self.assertRaisesRegex(ValueError, 'consecutive'):
            T.validate_trace(proof, RUN)

    def test_rejects_landing_movement_and_older_ffd(self):
        for field, wrong in [('fall_events', 1), ('path', 'direct-fall-call'), ('ffd_version', '1.7.0'), ('ffd_file', 9963505)]:
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, 'Wrong run identity'):
                T.validate_trace({**witness(), field: wrong}, RUN)
        for field, wrong in [('ground', True), ('motion', [0, -0.1, 0]), ('distance', False)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                proof = witness()
                proof['rounds'][0]['lanes']['air']['after'][field] = wrong
                T.validate_trace(proof, RUN)

    def test_rejects_invalid_json_and_stale_nonce(self):
        raw = S['json_bytes'](witness())
        for bad in (raw[:-1], raw.replace(b'18.0', b'1e999'), raw.replace(b'"status":', b'"status": "MEASURED", "status":')):
            with self.assertRaises(ValueError):
                R['validate_raw'](bad, RUN)
        with self.assertRaisesRegex(ValueError, 'Wrong run identity'):
            R['validate_raw'](raw, 'f' * 32)


class AirborneContract(unittest.TestCase):
    def test_combined_witness_checks_both_paths(self):
        proof = combined_witness()
        self.assertEqual(R['validate_raw'](S['json_bytes'](proof), RUN, require_airborne=True), proof)
        proof['rounds'][0]['lanes']['shallow']['after']['distance'] = 18
        with self.assertRaisesRegex(ValueError, 'shallow: .*expected 0.0'):
            T.validate_trace(proof, RUN, require_airborne=True)

    def test_only_dry_lane_accumulates_resolved_downward_step(self):
        for lane, wrong in [('dry_air', 4), ('honey_source', 4.75), ('rainbow_shallow', 4.75),
                            ('honey_source', 0), ('rainbow_shallow', 0)]:
            with self.subTest(lane=lane, wrong=wrong), self.assertRaisesRegex(ValueError, f'airborne {lane}: .*expected'):
                proof = combined_witness()
                proof['airborne']['lanes'][lane]['after']['distance'] = wrong
                T.validate_trace(proof, RUN)
        proof = combined_witness()
        row = proof['airborne']['lanes']['honey_source']
        row['before']['distance'] = row['after']['distance'] = 0
        with self.assertRaisesRegex(ValueError, 'wrong seeded previous distance'):
            T.validate_trace(proof, RUN)

    def test_rejects_landing_native_reset_and_fake_position(self):
        for phase, field, wrong in [('after', 'ground', True), ('after', 'collided', True), ('before', 'no_clip', True),
                                    ('after', 'age', 1), ('after', 'native_water', True), ('before', 'native_lava', True),
                                    ('after', 'level', 0), ('after', 'above', T.RAINBOW), ('before', 'above2', T.RAINBOW),
                                    ('before', 'box', [0.05, 0.75, 0.05, 0.95, 1.65, 0.95]),
                                    ('after', 'box', [0.05, 0.8, 0.05, 0.95, 1.7, 0.95])]:
            with self.subTest(phase=phase, field=field), self.assertRaisesRegex(ValueError, f'rainbow_shallow/{phase}'):
                proof = combined_witness()
                proof['airborne']['lanes']['rainbow_shallow'][phase][field] = wrong
                T.validate_trace(proof, RUN)
        proof = combined_witness()
        proof['airborne']['lanes']['dry_air']['after']['box'][1] += 1e-8  # box tolerance alone cannot certify dy
        with self.assertRaisesRegex(ValueError, 'descending displacement'):
            T.validate_trace(proof, RUN)

    def test_fresh_pigs_and_native_call_identity_are_required(self):
        for field, wrong in [('path', 'updateFallState-test-injection'), ('mover', 'PISTON'), ('fall_events', 1),
                             ('requested_dy', -1), ('tick', 47)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                proof = combined_witness()
                proof['airborne'][field] = wrong
                T.validate_trace(proof, RUN)
        for field, wrong in [('entity_id', 100), ('entity_id', 201), ('cell', [-12, 80, 5]), ('resolved_dy', 0)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                proof = combined_witness()
                proof['airborne']['lanes']['dry_air'][field] = wrong
                T.validate_trace(proof, RUN)

    def test_live_contract_cannot_succeed_with_stationary_only(self):
        with self.assertRaisesRegex(ValueError, 'Missing the R76 airborne'):
            R['validate_raw'](S['json_bytes'](witness()), RUN, require_airborne=True)
        proof = combined_witness()
        del proof['airborne']
        with self.assertRaisesRegex(ValueError, 'missing or unexpected fields'):
            T.validate_trace(proof, RUN)
        proof = combined_witness()
        del proof['airborne']['lanes']['dry_air']
        with self.assertRaisesRegex(ValueError, 'airborne lanes: missing or unexpected fields'):
            T.validate_trace(proof, RUN)


class RunnerContract(unittest.TestCase):
    def test_cold_verifier_cannot_mislabel_stationary_receipts_as_combined(self):
        v1 = S['json_bytes'](witness())
        proof = combined_witness()
        v2 = S['json_bytes'](proof)
        for schema, raw, msg in [(R['RECEIPT'], v1, 'Expected a combined R76 airborne receipt'),
                                 (R['AIRBORNE_RECEIPT'], v1, 'Missing the R76 airborne'),
                                 (R['RECEIPT'], v2, 'Receipt and trace disagree')]:
            with self.subTest(schema=schema, raw_size=len(raw)), self.assertRaisesRegex(ValueError, msg):
                R['verify'](passed_receipt(raw, schema), raw, TRACE, PORT, SIDECAR,
                            require_airborne=(schema == R['RECEIPT'] and raw == v1))
        self.assertEqual(R['verify'](passed_receipt(v2, R['AIRBORNE_RECEIPT']), v2, TRACE, PORT, SIDECAR,
                                     require_airborne=True), proof)

    def test_live_archive_gate_requires_the_rebuilt_srg_move_reference(self):
        java8 = S['JAVA_8_CLASS']
        for move in (b'', b'move', b'func_70091_d'):
            with self.subTest(move=move), ZipFile(BytesIO(), 'w') as port, ZipFile(BytesIO(), 'w') as probe:
                port.writestr(R['ARCHIVE']['PORT'], java8 + b'func_180639_a')
                probe.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\n')
                for name in R['CLASSES']:
                    markers = {R['PROBE']: b'func_71371_a', R['TRIAL']: b'field_70143_R' + move}
                    probe.writestr(name, java8 + markers.get(name, b'x'))
                if move == b'func_70091_d':
                    R['verify_archives'](port, probe)
                else:
                    with self.assertRaisesRegex(ValueError, 'rebuilt SRG sidecar'):
                        R['verify_archives'](port, probe)

    def test_cold_verifier_binds_exit_pins_trace_and_nonce(self):
        raw = S['json_bytes'](witness())
        receipt = passed_receipt(raw)
        self.assertEqual(R['verify'](receipt, raw, TRACE, PORT, SIDECAR), witness())
        for key, wrong in [('pid', True), ('exit_code', 259), ('run', 'b' * 32), ('inputs_unchanged', False),
                           ('desktop_witness', ''), ('status', 'FAIL'), ('save_sha256', {'level.dat': 'd' * 64})]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                R['verify']({**receipt, key: wrong}, raw, TRACE, PORT, SIDECAR)
        for args in ((raw + b'\n', TRACE, PORT, SIDECAR), (raw, TRACE.with_suffix('.txt'), PORT, SIDECAR),
                     (raw, TRACE, PORT, 'a' * 64)):
            with self.assertRaises(ValueError):
                R['verify'](receipt, *args)
        old_ffd = {**receipt['sha256'], 'ffd': 'd' * 64}
        with self.assertRaises(ValueError):
            R['verify']({**receipt, 'sha256': old_ffd}, raw, TRACE, PORT, SIDECAR)

    def test_discard_requires_published_receipt_and_exit_or_no_launch(self):
        state = dict(launch_attempted=True, child_exit_confirmed=True, publication_failed=False)
        self.assertTrue(R['can_discard'](state, True))
        self.assertFalse(R['can_discard'](state, False))
        self.assertFalse(R['can_discard']({**state, 'child_exit_confirmed': False}, True))
        self.assertFalse(R['can_discard']({**state, 'publication_failed': True}, True))
        self.assertTrue(R['can_discard']({**state, 'launch_attempted': False, 'child_exit_confirmed': False}, True))


if __name__ == '__main__':
    unittest.main()
