"""Synthetic readback/receipt tests only; these are not GPU evidence."""
import gzip
import io
import json
import struct
import unittest
from unittest.mock import patch

import common as c
import verify


class VerdictTests(unittest.TestCase):
    def setUp(self):
        override = patch.object(c, 'EDGE', 16)
        override.start()
        self.addCleanup(override.stop)
        data = [(bytes([c.MATTE]) * 3, 1.0)] * 256
        normal = [(b'\x70\x40\x20', .6)] * 120
        crystal = [(b'\x20\xa0\xaf', .4)] * 110
        self.clear = data[:]
        self.normal = data[:]
        self.normal[8:128] = normal
        self.crystal = data[:]
        self.crystal[100:210] = crystal
        self.full = self.normal[:]
        self.full[100:210] = crystal
        self.readbacks = [
            [self.normal, self.normal, self.full, self.clear, self.crystal],
            [self.normal, self.full, self.normal, self.crystal, self.clear],
            [self.normal, self.normal, self.full, self.clear, self.crystal],
        ]
        self.fixture = {'bundled_geometry': 'a' * 64, 'packed_geometry': 'b' * 64}
        self.witness = dict(protocol='rb112-live-bone/v1', run='fake', edge=c.EDGE, gpu='fake', driver='fake', phases=[
            dict(phase=phase, source=c.PACK if phase == 'enabled' else 'stock',
                 geometry_sha256=self.fixture['packed_geometry' if phase == 'enabled' else 'bundled_geometry'],
                 add_loaded_atlas=phase == 'enabled', remove_loaded_atlas=phase != 'enabled') for phase in c.PHASES])

    def replay(self, end=0):
        raw = b''.join(b''.join(rgb for rgb, _ in frame) + struct.pack('>256f', *(z for _, z in frame))
                       for phase in self.readbacks for frame in phase)
        return verify.verify(self.witness, io.BytesIO(gzip.compress(raw[:len(raw) + end])), 'fake', self.fixture)

    def test_expected_matrix(self):
        _, counts, issues = self.replay()
        self.assertEqual(issues, [])
        self.assertEqual(counts['enabled']['add-only']['depth_writes'], 110)
        self.assertEqual(counts['enabled']['remove-only']['depth_writes'], 0)

    def test_r84_like_missing_add_and_stale_remove(self):
        self.readbacks[1][3] = self.clear
        self.witness['phases'][1]['add_loaded_atlas'] = False
        self.witness['phases'][1]['remove_loaded_atlas'] = True
        _, _, issues = self.replay()
        self.assertTrue(any(issue.startswith('enabled/add-only:') for issue in issues))
        self.assertTrue(any(issue.startswith('enabled/material-loads:') for issue in issues))

    def test_always_blank_cannot_pass(self):
        self.readbacks = [[self.clear] * len(c.LANES) for _ in c.PHASES]
        self.assertTrue(self.replay()[2])

    def test_color_drift_outside_crystal_fails(self):
        self.readbacks[1][1] = self.full[:]
        self.readbacks[1][1][10] = (b'\xaf\xaf\xaf', .6)
        self.assertTrue(any('outside the visible crystal' in issue for issue in self.replay()[2]))

    def test_cannot_fake_restoration_or_accept_truncated_data(self):
        self.readbacks[2][0] = self.normal[:]
        self.readbacks[2][0][10] = (b'\xaf\xaf\xaf', .6)
        self.assertTrue(any(issue.startswith('restored/base-invariant:') for issue in self.replay()[2]))
        with self.assertRaisesRegex(ValueError, 'Truncated'):
            self.replay(-1)
        self.witness['phases'][2]['geometry_sha256'] = 'wrong archive geometry'
        with self.assertRaisesRegex(ValueError, 'restored: did not read'):
            self.replay()

    def test_fixture_changes_only_one_bone_name(self):
        source, packed, definitions = c.fixtures(c.PORT)
        base = json.loads(source)
        geometry = json.loads(packed)
        target = next(bone for bone in geometry['minecraft:geometry'][0]['bones'] if bone['name'] == 'r88_live_crystals')
        target['name'] = 'crystals'
        self.assertEqual(geometry, base)
        base, add = [json.loads(definitions[c.CASE + lane + '.json']) for lane in ('base', 'add')]
        self.assertEqual(add[c.RENDERING]['layers'].pop(0)['bone'], 'r88_live_crystals')
        self.assertEqual(add, base)


if __name__ == '__main__':
    unittest.main()
