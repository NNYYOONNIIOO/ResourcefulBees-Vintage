"""Offline controls. Synthetic RGB is kept in memory, never emitted as live evidence."""
from copy import deepcopy
import struct
import unittest

import verify as v


class Witness(unittest.TestCase):
    nonce = '1' * 32
    probe_sha = 'e' * 64

    @classmethod
    def setUpClass(cls):
        cls.images = v.resources('r94')
        cls.src = bytes(n for y in range(v.H) for x in range(v.W)
                        for n in (90 + x % 38, 57 + (y + x) % 35, 45 + y % 31))
        cls.indices = list(v.pixel_indices(1.07, 1.07 * 4 / 3))
        cls.warmed = {asset: cls.blend(asset) for asset in cls.images}

    @classmethod
    def blend(cls, asset, multiplier=1.):
        dst = bytearray(cls.src)
        for i, texel in cls.indices:
            rgba = cls.images[asset][texel]
            alpha = rgba[3] * 25 / 255**2
            if multiplier == 2:
                alpha = alpha * (2 - alpha)  # Same quad over the same pixel twice.
            for c in range(3):
                dst[i + c] = round(cls.src[i + c] * (1 - alpha) + rgba[c] * alpha)
        return bytes(dst)

    def setUp(self):
        self.trace = dict(schema=v.SCHEMA, run=self.nonce, status='COMPLETE', detached=True, forge='14.23.5.2859', java='1.8.0_202',
                          port_sha256=v.PORTS['r94'], ffd_sha256=v.FFD, probe_sha256=self.probe_sha, world=v.WORLD, seed=v.SEED,
                          transport='integrated-local', ordinary_raw_absent=True, ordinary_png_sha256=v.PNG_SHA[v.ORDINARY],
                          custom_png_sha256=v.PNG_SHA[v.CUSTOM], owner='01a69d3f-4c9c-4bc2-8a60-ad4b02f21cd3',
                          saves=1, gl_vendor='synthetic-vendor', gl_renderer='synthetic-test-only', gl_version='synthetic-version', frames=[])
        self.frames = {}
        for stage, (label, column, block, eye, view, asset) in enumerate(v.CASES):
            after = (self.warmed.get(asset, self.src) if label != 'water'
                     else bytes((n + 30) & 255 for n in self.src))
            for ordinal in (0, 1):
                stem = f'{label}-{ordinal}'
                self.frames[stem + '-before.rgb'], self.frames[stem + '-after.rgb'] = self.src, after
                self.trace['frames'].append(dict(case=label, ordinal=ordinal, block=block, above=v.AIR, below=block, source_meta=0,
                                                 view=view, texture=asset, vanilla_overlays=['WATER'] if label == 'water' else [],
                                                 hud_post=True, display=v.DISPLAY, crop=v.CROP, frame=4 * stage + ordinal + 1,
                                                 client_tick=6 * stage + 1, server_tick=5 * stage + 1, fbo=20,
                                                 cell=[2 + 4 * column, 64, 7], eye=eye, server_eye=eye, feet=eye - 1.62,
                                                 light=255, projection_x=1.07, projection_y=1.07 * 4 / 3,
                                                 texture_state_before=[33984, 2], texture_state_after=[33984, 2],
                                                 before_sha256=v.digest(self.src), after_sha256=v.digest(after)))

    def check(self):
        return v.validate(self.trace, self.nonce, 'r94', self.probe_sha, self.images, self.frames.__getitem__)

    def negative(self, case, pattern, **change):
        row = next(r for r in self.trace['frames'] if r['case'] == case)
        row.update(change)
        with self.assertRaisesRegex(ValueError, pattern):
            self.check()

    def replace_pixels(self, index, after):
        row = self.trace['frames'][index]
        self.frames[row['case'] + '-' + str(row['ordinal']) + '-after.rgb'] = after
        row['after_sha256'] = v.digest(after)

    def test_assets_and_orientation(self):
        self.assertEqual(self.images, v.resources('r93'))
        self.assertEqual(self.images[v.ORDINARY][0], (250, 171, 28, 129))
        self.assertEqual(len(self.indices), sum(1 for _ in v.pixel_indices(1.07, 1.07 * 4 / 3)))
        # Independent corner check, bottom-left: S/T both decrease with increasing framebuffer axes.
        at, texel = self.indices[0]
        xx, yy = (at // 3) % v.W, (at // 3) // v.W
        s = (2 - (2 * (v.CROP[0] + xx + .5) / 1024 - 1) / 1.07) % 1
        t = (2 - (2 * (v.CROP[1] + yy + .5) / 768 - 1) / (1.07 * 4 / 3)) % 1
        self.assertEqual(texel, 16 * int(t * 16) + int(s * 16))

    def test_accepts_calibrated_pattern_and_sheet(self):
        data, preview = self.check()
        self.assertEqual(len(data), 16)
        self.assertEqual(data['custom-third-0']['changed'], 0)
        self.assertLess(data['custom-0']['asset_rmse'], .51)
        png = v.sheet_png(preview)
        self.assertEqual(struct.unpack_from('>II', png, 16), (512, 1536))

    def test_rejects_honey_hidden(self):
        self.replace_pixels(4, self.src)
        with self.assertRaisesRegex(ValueError, 'no substantial overlay difference'):
            self.check()

    def test_rejects_swapped_texture_even_with_good_hash(self):
        self.replace_pixels(4, self.warmed[v.CUSTOM])
        with self.assertRaisesRegex(ValueError, 'wrong/weak native blend'):
            self.check()

    def test_rejects_double_overlay(self):
        self.replace_pixels(4, self.blend(v.ORDINARY, multiplier=2))
        with self.assertRaisesRegex(ValueError, 'wrong/weak native blend'):
            self.check()

    def test_rejects_overlay_after_surfacing(self):
        self.replace_pixels(6, self.warmed[v.ORDINARY])
        with self.assertRaisesRegex(ValueError, 'overlay-free bracket changed'):
            self.check()

    def test_rejects_overlay_in_rear_view(self):
        self.replace_pixels(10, self.warmed[v.CUSTOM])
        with self.assertRaisesRegex(ValueError, 'overlay-free bracket changed'):
            self.check()

    def test_rejects_vanilla_water_fallback(self):
        self.negative('ordinary', 'vanilla_overlays', vanilla_overlays=['WATER'])

    def test_rejects_unmatched_source(self):
        self.negative('custom', 'source metadata', source_meta=3)

    def test_rejects_missing_hud(self):
        self.negative('dry', 'hud_post', hud_post=False)

    def test_rejects_leaked_binding(self):
        self.negative('ordinary', 'leaked active-unit binding', texture_state_after=[33984, 99])

    def test_rejects_hash_tampering(self):
        self.negative('dry', 'RGB SHA-256 mismatch', after_sha256='0' * 64)

    def test_rejects_partial_or_stale_evidence(self):
        original = deepcopy(self.trace)
        self.trace['frames'].pop()
        with self.assertRaisesRegex(ValueError, '16 complete frame pairs'):
            self.check()
        self.trace = original
        self.trace['run'] = '2' * 32
        with self.assertRaisesRegex(ValueError, 'Wrong run'):
            self.check()

    def test_rejects_duplicate_or_nonfinite_json(self):
        for raw in (b'{"run": 0, "run": 1}\n', b'{"eye": NaN}\n'):
            with self.assertRaises(ValueError):
                v.parse(raw)


if __name__ == '__main__':
    unittest.main()
