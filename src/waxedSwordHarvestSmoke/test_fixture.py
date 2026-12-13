"""Offline contracts only; these rows are synthetic and are never runtime evidence."""
import copy
import hashlib
import math
from types import SimpleNamespace
import unittest

import fixture

NONCE = '961243e716384d1eb4d7842666599f2c'
DROP = 'd3967a24-28e4-4b67-a2f3-c4ecca4b79bc'
PROBE_SHA = '9' * 64
FIXED_SHA = '5' * 64


def sample(control=False, corrected=False, legacy=False):
    coords = '' if legacy else '\t0.25,0.625,0.5\t-0.05,0.0,-0.3'
    veto_coords = '' if legacy else '\t-\t-'
    rows = [
        'rb-waxed-sword-harvest-v1' if legacy else 'rb-waxed-sword-harvest-v2',
        f'runtime\tsrg\tintegrated-local\tsurvival\t{NONCE}',
        'action\taccepted\tresourcefulbees:waxed_sword\tMAIN_HAND\tSOUTH\tfarmers_future_delight:bamboo'
        f'\t0\tminecraft:air\t{2 if control else 0}\t1\t1\t1\t0\tminecraft:air\t2\t1'
        f'\tfarmers_future_delight:bamboo\t1\t{DROP}\t{DROP}\t40{coords}\tminecraft:air\t2',
        'action\tforge-veto\tresourcefulbees:waxed_sword\tMAIN_HAND\tSOUTH\tfarmers_future_delight:bamboo'
        f'\t2\tminecraft:air\t{4 if control else 2}\t1\t1\t1\t1\tfarmers_future_delight:bamboo\t2'
        f'\t0\tnone\t0\t-\t-\t40{veto_coords}\tfarmers_future_delight:bamboo\t{4 if control and not corrected else 2}',
        'PASS WITNESS native-sword-break-and-veto',
        '',
    ]
    return '\n'.join(rows).encode('utf-8')


def replace_field(raw, row, col, value):
    rows = raw.split(b'\n')
    cells = rows[row].split(b'\t')
    cells[col] = value.encode('utf-8')
    rows[row] = b'\t'.join(cells)
    return b'\n'.join(rows)


class SwordWitnessTest(unittest.TestCase):
    def test_fixed_requires_authoritative_wear_after_non_spending_prediction(self):
        observed = fixture.parse_witness(sample(), NONCE, 'fixed')
        self.assertEqual(observed['client_damage_immediate'], [0, 2])
        self.assertEqual(observed['client_damage_final'], [2, 2])
        self.assertEqual(observed['server_damage_final'], [2, 2])
        self.assertEqual(observed['accepted_bamboo_drop'], DROP)
        self.assertEqual(observed['server_observation_ticks'], [40, 40])
        self.assertEqual(observed['bamboo_spawn_offset'], [0.25, 0.625, 0.5])
        self.assertEqual(observed['bamboo_end_offset'], [-0.05, 0.0, -0.3])

    def test_pinned_control_distinguishes_actual_correction_from_lingering_client_wear(self):
        for corrected in (False, True):
            with self.subTest(corrected=corrected):
                observed = fixture.parse_witness(sample(control=True, corrected=corrected), NONCE, 'control')
                self.assertEqual(observed['client_damage_immediate'], [2, 4])
                self.assertEqual(observed['client_damage_final'], [2, 2 if corrected else 4])
                self.assertIs(observed['veto_client_matches_server_after_window'], corrected)

    def test_same_witness_must_not_pass_opposite_roles(self):
        for raw, mode in ((sample(control=True), 'fixed'), (sample(), 'control')):
            with self.subTest(mode=mode), self.assertRaises(ValueError):
                fixture.parse_witness(raw, NONCE, mode)

    def test_forge_veto_must_preserve_exact_block_and_server_wear_for_whole_sample(self):
        for col, value in ((9, '0'), (10, '2'), (11, '0'), (12, '0'), (13, 'minecraft:air'), (14, '4'),
                           (15, '1'), (16, fixture.BAMBOO), (19, DROP), (21, '0.5,0.5,0.5'),
                           (22, '0.5,0,0.5'), (23, 'minecraft:air'), (24, '4')):
            with self.subTest(col=col), self.assertRaises(ValueError):
                fixture.parse_witness(replace_field(sample(), 3, col, value), NONCE, 'fixed')

    def test_accepted_drop_must_be_one_real_matching_ffd_entity(self):
        for col, value in ((16, 'minecraft:stick'), (17, '2'), (18, '-'), (19, 'ea396801-4cb2-498f-adce-4cc98c0d612a')):
            with self.subTest(col=col), self.assertRaises(ValueError):
                fixture.parse_witness(replace_field(sample(), 2, col, value), NONCE, 'fixed')

    def test_client_must_reach_native_south_instant_break_and_synced_wear(self):
        for col, value in ((3, 'OFF_HAND'), (4, 'UP'), (7, fixture.BAMBOO), (24, '0')):
            with self.subTest(col=col), self.assertRaises(ValueError):
                fixture.parse_witness(replace_field(sample(), 2, col, value), NONCE, 'fixed')

    def test_unrounded_upper_half_spawn_is_included_for_negative_world_coordinates(self):
        # Stock coordinates are relative to the harvested block, not Entity#getPosition()'s y + 0.5.
        for dy in (0.25, 0.499, 0.5, 0.625, 0.749):
            with self.subTest(dy=dy):
                raw = replace_field(sample(), 2, 21, f'0.5,{dy},0.5')
                self.assertEqual(fixture.parse_witness(raw, NONCE, 'fixed')['bamboo_spawn_offset'][1], dy)
                self.assertEqual(math.floor(-65 + dy), -65)
                self.assertEqual(math.floor(-65 + dy + 0.5), -65 + int(dy >= 0.5))
        for offset in ('0.5,0.249,0.5', '0.5,0.75,0.5', '0.75,0.5,0.5', '0.5,0.5,0.249', '0.5,nan,0.5', '0.5,0.6'):
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                fixture.parse_witness(replace_field(sample(), 2, 21, offset), NONCE, 'fixed')

    def test_end_offset_is_strictly_bounded_but_may_leave_source_block(self):
        raw = replace_field(sample(), 2, 22, '-1.5,-1,2.499')
        self.assertEqual(fixture.parse_witness(raw, NONCE, 'fixed')['bamboo_end_offset'], [-1.5, -1, 2.499])
        for offset in ('2.5,0,0', '-1.501,0,0', '0,-1.001,0', '0,2,0', '0,0,2.5'):
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                fixture.parse_witness(replace_field(sample(), 2, 22, offset), NONCE, 'fixed')

    def test_authoritative_sample_is_at_exactly_40_server_ticks(self):
        for action in (2, 3):
            for ticks in ('0', '39', '41', '200'):
                with self.subTest(action=action, ticks=ticks), self.assertRaises(ValueError):
                    fixture.parse_witness(replace_field(sample(), action, 20, ticks), NONCE, 'fixed')

    def test_archived_control_v1_can_still_be_replayed_but_is_not_current_evidence(self):
        raw = sample(control=True, legacy=True)
        with self.assertRaises(ValueError):
            fixture.parse_witness(raw, NONCE, 'control')
        archived = fixture.parse_witness(raw, NONCE, 'control', allow_v1_archive=True)
        self.assertEqual(archived['client_damage_final'], [2, 4])
        self.assertNotIn('server_observation_ticks', archived)

    def test_reject_stale_nonce_and_missing_trailer(self):
        for raw, nonce in ((sample(), '0' * 32), (sample().rsplit(b'\n', 2)[0], NONCE)):
            with self.subTest(nonce=nonce), self.assertRaises(ValueError):
                fixture.parse_witness(raw, nonce, 'fixed')

    def test_port_role_requires_its_own_archive(self):
        self.assertEqual(fixture.port_digest(SimpleNamespace(mode='control', port_sha256=None)), fixture.CONTROL_SHA)
        self.assertEqual(fixture.port_digest(SimpleNamespace(mode='fixed', port_sha256=FIXED_SHA)), FIXED_SHA)
        for mode, pin in (('control', FIXED_SHA), ('fixed', fixture.CONTROL_SHA), ('fixed', None)):
            with self.subTest(mode=mode, pin=pin), self.assertRaises(ValueError):
                fixture.port_digest(SimpleNamespace(mode=mode, port_sha256=pin))

    def test_cold_receipt_recomputes_pins_hash_summary_and_exit(self):
        raw = sample()
        good = dict(probe='waxed-sword-harvest', mode='fixed', nonce=NONCE, passed=True, error=None, save_verified=True,
                    launch_attempted=True, child_exit_confirmed=True, exit_code=0, desktop_witness='Private child exit: 0\r\n',
                    runtime_policy='discard_after_receipt', forge=fixture.STOCK['FORGE'], ffd_file=fixture.STOCK['FFD_FILE_ID'],
                    sha256=dict(installer=fixture.R58['INSTALLER_SHA'], ffd_jar=fixture.STOCK['FFD_SHA256'],
                                port_jar=FIXED_SHA, probe_jar=PROBE_SHA), witness_text=raw.decode('utf-8'),
                    witness_sha256=hashlib.sha256(raw).hexdigest(), witness=fixture.parse_witness(raw, NONCE, 'fixed'))
        self.assertEqual(fixture.verify_receipt(good, 'fixed', FIXED_SHA, PROBE_SHA), good['witness'])
        for key, value in (('witness_text', ''), ('exit_code', 259), ('exit_code', False), ('save_verified', False),
                           ('desktop_witness', 'Private child exit: 0\nPrivate child exit: 1\n'), ('witness', {}),
                           ('runtime_policy', 'retain_until_exit_confirmed')):
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                changed = copy.deepcopy(good)
                changed[key] = value
                fixture.verify_receipt(changed, 'fixed', FIXED_SHA, PROBE_SHA)
        for port, probe in (('6' * 64, PROBE_SHA), (FIXED_SHA, '2' * 64)):
            with self.subTest(port=port, probe=probe), self.assertRaises(ValueError):
                fixture.verify_receipt(good, 'fixed', port, probe)


if __name__ == '__main__':
    unittest.main()
