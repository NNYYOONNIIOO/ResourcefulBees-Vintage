"""Offline gate tests. No files, Minecraft, or GL are used by these tests."""
import unittest

from contract import EDGE, JAVA_VERSION, MATTE, child_exit, expected, geometry, release_pins, verify_release_inputs


class WestContractTest(unittest.TestCase):
    def test_rejects_another_jvm_or_an_older_receipt_without_a_pin(self):
        pins = release_pins('r55')
        verify_release_inputs('r55', pins, JAVA_VERSION)
        with self.assertRaisesRegex(ValueError, 'Java 8u202'):
            verify_release_inputs('r55', pins, 'openjdk version "1.8.0_504"')
        with self.assertRaisesRegex(ValueError, 'runtime inputs'):
            verify_release_inputs('r55', {k: v for k, v in pins.items() if k != 'java'}, JAVA_VERSION)

    def test_marker_separates_mirror_with_same_alpha(self):
        atlas = bytearray(1024)
        for x, rgba in ((12, (249, 164, 20, 180)), (3, (246, 153, 9, 180))):
            start = 4 * (13 * 16 + x)
            atlas[start:start + 4] = bytes(rgba)
        self.assertEqual(expected(atlas, 'r54'), ([249, 164, 20, 180], bytes((185, 130, 33))))
        self.assertEqual(expected(atlas, 'r55'), ([246, 153, 9, 180], bytes((183, 122, 25))))

    def test_silhouette_rejects_empty_and_stray_pixels(self):
        rgb = bytearray(MATTE * (EDGE * EDGE))
        with self.assertRaisesRegex(ValueError, 'silhouette'):
            geometry(rgb)
        for y in range(49, 112):
            start = 3 * (y * EDGE + 17)
            rgb[start:start + 3 * 126] = bytes((185, 130, 33)) * 126
        self.assertEqual(len(geometry(rgb)), 7938)
        rgb[0] = 0
        with self.assertRaisesRegex(ValueError, 'silhouette'):
            geometry(rgb)

    def test_desktop_exit_requires_single_different_desktop_and_real_exit(self):
        prefix = 'Input desktop: Default; private child desktop: WinSta0\\Private\nPrivate child PID: 42\n'
        self.assertTrue(child_exit(prefix + 'Private child exit: 0\n', 0))
        self.assertFalse(child_exit(prefix, 0))
        self.assertFalse(child_exit(prefix + 'Private child exit: 0\nPrivate child exit: 0\n', 0))
        self.assertFalse(child_exit(prefix + 'Private child exit: 0\n', 1))
        self.assertFalse(child_exit(prefix + 'Private child exit: 259\n', 259))
        self.assertFalse(child_exit(prefix.replace('\\Private', '\\Default') + 'Private child exit: 0\n', 0))


if __name__ == '__main__':
    unittest.main()
