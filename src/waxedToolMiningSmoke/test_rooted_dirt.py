import unittest

from fixture import parse_shovel_witness

NONCE = '1ab0348dde45448a963e16050dadc456'
SOIL = 'farmers_future_delight:rooted_dirt'
PATH = 'minecraft:grass_path'
WAXED = 'resourcefulbees:waxed_shovel'
IRON = 'minecraft:iron_shovel'
HEADER = ['rb-waxed-shovel-rooted-dirt-v1', 'runtime\tsrg\tintegrated-local\tsurvival\t' + NONCE]
PASS = 'PASS WITNESS native-shovel-right-click'
FIXED = HEADER + [
    f'action\tclear\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tSUCCESS\t{SOIL}\t0\t{PATH}\t1\t{PATH}\t1\t1\t1\t1\t0',
    f'action\trepeat\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{PATH}\t1\tPASS\t{PATH}\t1\t{PATH}\t1\t{PATH}\t1\t1\t1\t0\t0',
    f'action\tcovered\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:stone\t{SOIL}\t0\tPASS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t0\t0',
    f'action\tvanilla\t{IRON}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tPASS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t0\t0',
    f'action\tveto\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tSUCCESS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t1\t1',
    PASS,
]
CONTROL = HEADER + [
    f'action\tclear\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tPASS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t0\t0',
    f'action\trepeat\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tPASS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t0\t0',
    FIXED[4], FIXED[5],
    f'action\tveto\t{WAXED}\tMAIN_HAND\tSOUTH\tminecraft:air\t{SOIL}\t0\tPASS\t{SOIL}\t0\t{SOIL}\t0\t{SOIL}\t0\t1\t1\t0\t0',
    PASS,
]


def raw(rows):
    return ('\n'.join(rows) + '\n').encode('utf-8')


class RootedDirtContractTest(unittest.TestCase):
    def test_requires_matching_control_or_fixed_role(self):
        self.assertEqual(parse_shovel_witness(raw(FIXED), 'fixed', NONCE)['survival_wear'], 1)
        self.assertFalse(parse_shovel_witness(raw(CONTROL), 'control', NONCE)['opened_path'])
        with self.assertRaisesRegex(ValueError, 'clear'):
            parse_shovel_witness(raw(CONTROL), 'fixed', NONCE)
        with self.assertRaisesRegex(ValueError, 'clear'):
            parse_shovel_witness(raw(FIXED), 'control', NONCE)

    def test_rejects_missing_server_transport_or_client_prediction_mutation(self):
        for field, changed in ((9, PATH), (10, '1'), (16, '0'), (16, '2'), (17, '0')):
            with self.subTest(field=field, changed=changed):
                self.reject(2, field, changed, 'clear')

    def test_needs_same_synced_post_state_and_no_second_wear(self):
        self.reject(2, 13, SOIL, 'clear')
        self.reject(3, 14, '2', 'repeat')
        self.reject(3, 7, '0', 'repeat')

    def test_covers_the_real_negative_target_and_rollback(self):
        self.reject(4, 5, 'minecraft:air', 'covered')
        self.reject(5, 2, WAXED, 'vanilla')
        for field, changed in ((11, PATH), (14, '1'), (17, '0'), (18, '0')):
            with self.subTest(field=field):
                self.reject(6, field, changed, 'veto')

    def test_rejects_old_marker_missing_rows_and_failed_verdict(self):
        with self.assertRaisesRegex(ValueError, 'stale'):
            parse_shovel_witness(raw(FIXED), 'fixed', '0' * 32)
        for rows in (FIXED[:-2] + [PASS], FIXED[:-1] + ['FAIL stage=4']):
            with self.assertRaisesRegex(ValueError, 'Incomplete'):
                parse_shovel_witness(raw(rows), 'fixed', NONCE)

    def reject(self, line, field, changed, message):
        rows = FIXED.copy()
        fields = rows[line].split('\t')
        fields[field] = changed
        rows[line] = '\t'.join(fields)
        with self.assertRaisesRegex(ValueError, message):
            parse_shovel_witness(raw(rows), 'fixed', NONCE)


if __name__ == '__main__':
    unittest.main()
