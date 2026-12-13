"""Cold-check only the R60 hoe witness (no world/Gradle/slot)."""
from contextlib import redirect_stdout
from io import StringIO
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import fixture as f

NONCE = 'a' * 32
LEFT = '1a066c8a-d7c9-4e3d-8aae-36ececacad88'
BELOW = 'dad5405b-98e3-4ba2-9392-0c326eb26d9b'
TOOL = 'resourcefulbees:waxed_hoe'
SOIL, ROOTS, DIRT = f.SOIL, f.ROOTS, 'minecraft:dirt'
ROWS = [f.SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{NONCE}',
        f'action\tcovered-side\t{TOOL}\tMAIN_HAND\tSOUTH\tminecraft:stone\t{SOIL}\t0\tSUCCESS\t{SOIL}\t0'
        f'\t1\t1\t1\t0\t{DIRT}\t1\t{ROOTS}\t1\t0,0,1\t{LEFT}\t{LEFT}\t1\t{DIRT}\t1\t1',
        f'action\tbottom\t{TOOL}\tMAIN_HAND\tDOWN\tminecraft:air\t{SOIL}\t1\tSUCCESS\t{SOIL}\t1'
        f'\t1\t1\t1\t0\t{DIRT}\t2\t{ROOTS}\t1\t0,-1,0\t{BELOW}\t{BELOW}\t2\t{DIRT}\t2\t2',
        f'action\tcovered-veto\t{TOOL}\tMAIN_HAND\tSOUTH\tminecraft:stone\t{SOIL}\t2\tSUCCESS\t{SOIL}\t2'
        f'\t1\t1\t1\t1\t{SOIL}\t2\tnone\t0\t-\t-\t-\t2\t{SOIL}\t2\t2', f.PASS]


def raw(rows):
    return ('\n'.join(rows) + '\n').encode('utf-8')


class WitnessTest(unittest.TestCase):
    def test_two_real_pickups_and_separate_rollback(self):
        witness = f.parse_witness(raw(ROWS), NONCE)
        self.assertEqual(witness['picked_drop_uuids'], [LEFT, BELOW])
        self.assertEqual(witness['final_inventory_hanging_roots'], 2)
        self.assertEqual(witness['remaining_durability'], [128, 127, 126, 126])
        self.assertEqual(witness['server_placement_rollback'], 'covered-veto')

    def test_rejects_wrong_cover_face_prediction_or_server_events(self):
        for line, field, value in ((2, 5, 'minecraft:air'), (3, 4, 'UP'), (2, 8, 'PASS'), (2, 9, DIRT),
                                   (3, 12, '0'), (3, 13, '0'), (3, 24, '1')):
            with self.subTest(line=line, field=field):
                self.reject(line, {field: value}, 'click, placement/rollback or synced survival')

    def test_requires_distinct_same_entity_pickup_from_each_clicked_face(self):
        for changes in ({17: 'minecraft:stick'}, {18: '2'}, {19: '0,1,0'}, {21: LEFT}, {20: LEFT, 21: LEFT}):
            with self.subTest(changes=changes):
                self.reject(3, changes, 'unique same-entity FFD spawn/pickup')

    def test_rejects_drop_damage_or_inventory_after_veto(self):
        self.reject(4, {14: '0'}, 'placement/rollback')
        self.reject(4, {16: '3'}, 'placement/rollback')
        self.reject(4, {22: '3'}, 'placement/rollback')
        self.reject(4, {17: ROOTS, 18: '1'}, 'Canceled placement emitted')

    def test_rejects_stale_or_incomplete_evidence_and_unconfirmed_exit(self):
        for rows, nonce in ((ROWS, 'b' * 32), (ROWS[:-2] + [f.PASS], NONCE), (ROWS[:-1] + ['FAIL'], NONCE)):
            with self.assertRaisesRegex(ValueError, 'Incomplete, failed or stale'):
                f.parse_witness(raw(rows), nonce)
        self.assertTrue(f.child_exited(0, 'Private child PID: 42\r\nPrivate child exit: 0\r\n'))
        self.assertFalse(f.child_exited(0, 'Private child PID: 42\r\n'))

    def test_preflight_only_never_reserves_or_launches(self):
        with patch.object(f, 'preflight', return_value=({}, None, {'port_jar': f.R60_SHA})), \
                patch.dict(f.SLOT, reserve_runtime=lambda _: self.fail('reserved the live slot')), \
                patch.dict(f.R58, launch=lambda *_: self.fail('launched a JVM')), redirect_stdout(StringIO()) as output:
            self.assertEqual(f.run(SimpleNamespace(preflight_only=True)), 0)
        self.assertIn('INPUTS_READY_NOT_LAUNCHED', output.getvalue())

    def reject(self, line, changes, message):
        rows = ROWS.copy()
        fields = rows[line].split('\t')
        for field, value in changes.items():
            fields[field] = value
        rows[line] = '\t'.join(fields)
        with self.assertRaisesRegex(ValueError, message):
            f.parse_witness(raw(rows), NONCE)


if __name__ == '__main__':
    unittest.main()
