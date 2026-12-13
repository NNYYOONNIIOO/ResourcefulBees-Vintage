import unittest

from fixture import parse_witness

NONCE = '1ab0348dde45448a963e16050dadc456'


def record(mode):
    lines = ['rb-waxed-tool-mining-v1', 'runtime\tsrg\tintegrated-local\tsurvival\t' + NONCE]
    for variant, speeds in enumerate(((1, 6),) * 4 if mode == 'fixed' else ((6, 6),) * 4):
        suffix = f'_{variant}' if variant else ''
        mask = str(1 + 16 * variant)
        for tool, base in zip(('axe', 'hoe'), speeds):
            used = min(base, 3)
            lines.append(f'sample\tfarmers_future_delight:sculk_vein{suffix}\t1\t{mask}\t1\t{mask}'
                         f'\tresourcefulbees:waxed_{tool}\tcap\t{base}\t{base}\t{used}\t{used}\t{used / 6}\t2\t1\t1\t1\tintact')
    base = 1 if mode == 'fixed' else 6
    lines += [f'sample\tfarmers_future_delight:sculk_vein\t1\t1\t1\t1\tresourcefulbees:waxed_axe\tboost\t{base}\t{base}'
              '\t2\t2\t0.33333334\t2\t3\t1\t1\tintact', 'PASS WITNESS native-dig-aborted']
    return lines


def raw(lines):
    return ('\n'.join(lines) + '\n').encode('utf-8')


class ContractTest(unittest.TestCase):
    def test_accepts_nine_cases_in_each_matching_role(self):
        for mode, speed in (('control', 6), ('fixed', 1)):
            with self.subTest(mode=mode):
                seen = parse_witness(raw(record(mode)), mode, NONCE)
                self.assertEqual(seen['samples'], 9)
                self.assertEqual(seen['ffd_variant_masks'], [1, 17, 33, 49])
                self.assertEqual(seen['waxed_axe_original_speed'], speed)

    def test_rejects_pre_fix_witness_as_fixed_and_vice_versa(self):
        for bad, claimed in (('control', 'fixed'), ('fixed', 'control')):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'native progress'):
                parse_witness(raw(record(bad)), claimed, NONCE)

    def test_requires_exact_registry_id_and_packed_meta_on_both_sides(self):
        for field, corrupt in ((1, 'minecraft:vine'), (2, '0'), (3, '1'), (4, '3'), (5, '17')):
            with self.subTest(field=field):
                self.reject_change(8, field, corrupt, 'FFD states')

    def test_event_override_must_change_real_client_progress(self):
        self.reject_change(10, 12, str(1 / 6), 'native progress')
        self.reject_change(10, 11, '1', 'native progress')
        self.reject_change(2, 12, 'nan', 'native progress')

    def test_requires_both_clicks_both_sides_and_native_abort(self):
        for field, corrupt, message in ((13, '1', 'START/continue'), (14, '0', 'START/continue'),
                                        (16, '0', 'click counts'), (17, 'broken', 'abort')):
            with self.subTest(field=field):
                self.reject_change(2, field, corrupt, message)

    def test_rejects_stale_truncated_and_failed_receipts(self):
        good = record('fixed')
        with self.assertRaisesRegex(ValueError, 'stale'):
            parse_witness(raw(good), 'fixed', '2' * 32)
        for bad in (good[:-1], good[:-2] + good[-1:], good[:-1] + ['FAIL sample=8']):
            with self.assertRaisesRegex(ValueError, 'Incomplete'):
                parse_witness(raw(bad), 'fixed', NONCE)

    def reject_change(self, row, field, value, error):
        lines = record('fixed')
        fields = lines[row].split('\t')
        fields[field] = value
        lines[row] = '\t'.join(fields)
        with self.assertRaisesRegex(ValueError, error):
            parse_witness(raw(lines), 'fixed', NONCE)


if __name__ == '__main__':
    unittest.main()
