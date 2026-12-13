"""In-memory rejection controls; no launcher, cache, files or GPU required."""
import struct
import unittest
import zlib

from contract import EDGE, FRAME_BYTES, FRAME_NAMES, SCHEMA, inspect_frames, parse_trace, preview_png

NONCE = 'a' * 32
TRACE = ('\t'.join((SCHEMA, NONCE)) + '\n'
         'placed\tintegrated-local\tsurvival\tresourcefulbees:waxed_trapdoor\tnorth_bottom_closed\t100\t5\t-3\t0\n'
         'particles\tworld_destroy\tclient_air\t64\t64\tresourcefulbees:block/waxed_trapdoor\t16\t1008\t16\t16\n'
         'opengl\tNVIDIA Corporation\tNVIDIA GeForce RTX 4060 Laptop GPU\t4.6.0 NVIDIA 566.24\n'
         'frame\tempty\t9\t-\t0\t354\t308\t32\t1024\t768\t3\n'
         'frame\tfence\t9\tresourcefulbees:waxed_fence\t1\t354\t308\t32\t1024\t768\t3\n'
         'frame\tcleared\t9\t-\t0\t354\t308\t32\t1024\t768\t3\n'
         'close\t1\tdetached\n').encode()


def fake_frames():
    blank = bytes((0x94, 0x92, 0x91)) * (EDGE**2)
    icon = bytearray(blank)
    for y in range(10, 19):
        for x in range(12, 21):
            offset = (y * EDGE + x) * 3
            icon[offset:offset+3] = bytes((150+x, 80+y, 36))
    return dict(zip(FRAME_NAMES, (blank, bytes(icon), blank)))


class Contract(unittest.TestCase):
    def test_native_receipt_and_controlled_buffer(self):
        observation = parse_trace(TRACE, NONCE)
        self.assertEqual(observation['trapdoor']['particles'], 64)
        self.assertEqual(observation['inventory']['crop_gl'], [354, 308, 32])
        self.assertEqual(inspect_frames(fake_frames())['changed_bbox_gl'], [12, 10, 20, 18])

    def test_wrong_nonce_or_missing_close(self):
        for raw, nonce in ((TRACE, 'b'*32), (TRACE.rsplit(b'close', 1)[0], NONCE)):
            with self.assertRaises(ValueError):
                parse_trace(raw, nonce)

    def test_wrong_sprite_and_non_native_effect(self):
        for before, after in ((b'block/waxed_trapdoor', b'missingno'), (b'\t64\t64\t', b'\t64\t63\t'),
                              (b'world_destroy', b'local_addEffect')):
            with self.subTest(before=before), self.assertRaises(ValueError):
                parse_trace(TRACE.replace(before, after), NONCE)

    def test_different_slot_buffer_or_startup_only(self):
        for raw in (TRACE.replace(b'frame\tcleared\t9', b'frame\tcleared\t17'),
                    TRACE.replace(b'\t3\nclose', b'\t2\nclose'), TRACE.split(b'frame\t', 1)[0]):
            with self.assertRaises(ValueError):
                parse_trace(raw, NONCE)

    def test_software_gl_is_not_gpu_evidence(self):
        with self.assertRaises(ValueError):
            parse_trace(TRACE.replace(b'NVIDIA GeForce RTX 4060 Laptop GPU', b'llvmpipe (LLVM 14)'), NONCE)

    def test_blank_flat_or_uncleared_frame_is_rejected(self):
        frames = fake_frames()
        for wrong in ({FRAME_NAMES[1]: frames[FRAME_NAMES[0]]}, {FRAME_NAMES[2]: frames[FRAME_NAMES[1]]},
                      {FRAME_NAMES[1]: bytes(FRAME_BYTES)}, {FRAME_NAMES[1]: b'partial'}):
            with self.subTest(wrong=tuple(wrong)), self.assertRaises(ValueError):
                inspect_frames(frames | wrong)

    def test_png_flips_gl_rows_and_keeps_exact_color_bytes(self):
        frames = fake_frames()
        png = preview_png(frames)
        self.assertEqual(png[:8], b'\x89PNG\r\n\x1a\n')
        self.assertEqual(struct.unpack('>II', png[16:24]), (3*EDGE, EDGE))
        cursor = 8 + 12 + 13
        size, kind = struct.unpack('>I4s', png[cursor:cursor+8])
        self.assertEqual(kind, b'IDAT')
        scan = zlib.decompress(png[cursor+8:cursor+8+size])
        stride = EDGE * 3
        row_size = 1 + 3*stride
        row_from_top = EDGE - 1 - 10
        x = 12
        ix = row_from_top * row_size + 1 + stride + x*3
        self.assertEqual(scan[ix:ix+3], bytes((162, 90, 36)))


if __name__ == '__main__':
    unittest.main()
