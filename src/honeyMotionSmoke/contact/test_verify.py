"""Pure contract tests. Coordinates are synthetic inputs to the verifier."""

import hashlib
import unittest

from verify import LEGACY, PARITY, PASS, START, TOP, validate_matrix, validate_rows


def rows_for(phases):
    movements = {
        'honey_enter': ((.625, TOP - .038, False), (.625, TOP - .1172, False)),
        'honey_exit': ((.625, TOP + .02, False), (.625, TOP + .0192, False)),
        'stone_enter': ((.0105, 0, True), (.01638, .0005, False)),
        'stone_exit': ((.0005, 0, True), (-.0053, 0, True)),
        'water_deep': ((.625, .5005, False), (.625, .50149, False)),
        'stone_dry': ((.0105, 0, True), (.01638, 0, True)),
    }
    rows = []
    for name, origin in START.items():
        poses = ((*origin, False), *movements[name])
        samples = [f'{reach:.12f}\t{y:.12f}\t{str(ground).lower()}\t{str(wet).lower()}'
                   for (reach, y, ground), wet in zip(poses, phases[name], strict=True)]
        for tick in (1, 2):
            rows.append(f'contact={name}\t{tick}\t2\t{samples[tick - 1]}\t{samples[tick]}')
    return rows


class ContactVerifierTest(unittest.TestCase):
    def test_fixed_and_legacy_observations(self):
        self.assertEqual(set(validate_rows(rows_for(PARITY), 'parity')), set(START))
        self.assertEqual(set(validate_rows(rows_for(LEGACY), 'legacy')), set(START))

    def test_starting_pose_at_random_game_test_origins(self):
        for cell_x in (7_086_967, -14_999_993, 14_999_991):
            with self.subTest(cell_x=cell_x):
                rows = rows_for(PARITY)
                for index in (4, 6, 10):
                    fields = rows[index].split('\t')
                    relative_reach = float(fields[3])
                    # Item center is set in world space, then its absolute AABB is sampled.
                    max_x = (cell_x + (-.125 + relative_reach)) + .125
                    fields[3] = f'{max_x - cell_x:.12f}'
                    rows[index] = '\t'.join(fields)
                validate_rows(rows, 'parity')

    def test_starting_pose_outside_rounding_budget_fails(self):
        for index, wrong_coordinate in ((3, '0.000500010000'), (4, '0.020000010000')):
            with self.subTest(index=index):
                rows = rows_for(PARITY)
                fields = rows[4].split('\t')
                fields[index] = wrong_coordinate
                rows[4] = '\t'.join(fields)
                with self.assertRaisesRegex(ValueError, 'stone_enter: wrong starting pose'):
                    validate_rows(rows, 'parity')

    def test_old_wet_state_fails_candidate(self):
        with self.assertRaisesRegex(ValueError, 'honey_enter: wet phases'):
            validate_rows(rows_for(LEGACY), 'parity')

    def test_swapping_native_phases_fails(self):
        rows = rows_for(PARITY)
        first = rows[0].split('\t')
        rows[0] = '\t'.join(first[:3] + first[7:11] + first[3:7])
        with self.assertRaisesRegex(ValueError, 'wrong starting pose'):
            validate_rows(rows, 'parity')

    def test_discontinuous_tick_fails(self):
        rows = rows_for(PARITY)
        rows[7] = rows[7].replace('0.000500000000', '0.000900000000', 1)
        with self.assertRaisesRegex(ValueError, 'did not continue'):
            validate_rows(rows, 'parity')

    def test_ground_and_edge_both_required(self):
        rows = rows_for(PARITY)
        rows[6] = rows[6].replace('0.000500000000', '0.001300000000', 1)
        rows[7] = rows[7].replace('0.000500000000', '0.001300000000', 1)
        with self.assertRaisesRegex(ValueError, 'missing edge sliver'):
            validate_rows(rows, 'parity')
        rows = rows_for(PARITY)
        rows[4] = rows[4].replace('\ttrue\ttrue', '\tfalse\ttrue')
        rows[5] = rows[5].replace('\ttrue\ttrue', '\tfalse\ttrue')
        with self.assertRaisesRegex(ValueError, 'did not land on stone'):
            validate_rows(rows, 'parity')

    def test_matrix_fingerprint_and_sample_count(self):
        rows = rows_for(PARITY)
        checksum = hashlib.sha256(('\n'.join([*rows, PASS]) + '\n').encode('utf-8')).hexdigest()
        validate_matrix({'rows': rows, 'sha256': checksum, 'sentinel': PASS}, 'parity')
        rows[0] = rows[0].replace('\t1\t2\t', '\t1\t1\t', 1)
        with self.assertRaisesRegex(ValueError, 'expected two ordered native samples'):
            validate_rows(rows, 'parity')
        with self.assertRaisesRegex(ValueError, 'digest mismatch'):
            validate_matrix({'rows': rows, 'sha256': checksum, 'sentinel': PASS}, 'parity')


if __name__ == '__main__':
    unittest.main()
