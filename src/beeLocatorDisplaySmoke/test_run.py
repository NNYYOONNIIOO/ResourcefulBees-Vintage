"""Contract-only tests. These are synthetic verifier rows, never runtime evidence."""
from copy import deepcopy
from pathlib import Path
import runpy
import unittest

RUN = runpy.run_path(str(Path(__file__).with_name('run.py')))
VERIFY = RUN['verify']


def witness():
    def draw(bee, box, clip, m0, m5, x, y):
        return dict(bee=f'resourcefulbees:{bee}_bee', renderer=RUN['RENDERER'], entity_box=box,
                    samples_passed=127, scissor=clip,
                    modelview=[m0, 0, -m0, 0, 0, m5, 0, 0, m0, 0, m0, 0, x, y, -1950, 1])
    def row(name, draw_result, **extra):
        return dict(name=name, gui_scale=2, framebuffer=[854, 480], draw=draw_result, **extra)
    return dict(run_id='unit', gpu='unit only', stage='FINISH', action='unit only',
                binding_bee='resourcefulbees:icy_bee', binding_biome='minecraft:ice_flats',
                offered=['resourcefulbees:coal_bee', 'resourcefulbees:icy_bee'], frames=[
                    row('row-full', draw('coal', [.7, .6], [214, 272, 60, 60], 15.1523, -21.4286, 122, 95.4286),
                        row_origin=[107, 74], list_bounds=[32, 208], scroll=0),
                    row('row-clipped', draw('coal', [.7, .6], [214, 376, 60, 40], 15.1523, -21.4286, 122, 43.4286),
                        row_origin=[107, 22], list_bounds=[32, 208], scroll=52),
                    row('hud-bound', draw('icy', [.525, .45], [10, 390, 70, 80], 35.3553, -50, 22.5, 36.25))])


class CameraContractTest(unittest.TestCase):
    def test_expected_geometry(self):
        VERIFY(witness(), 'unit')

    def test_real_draw_required_not_a_label(self):
        item = witness()
        item['frames'][2]['draw'] = None
        with self.assertRaisesRegex(ValueError, 'hud-bound: missing detached registered draw'):
            VERIFY(item, 'unit')
        item = witness()
        item['frames'][2]['draw']['samples_passed'] = 0
        with self.assertRaisesRegex(ValueError, 'hud-bound: no actual passing renderer samples'):
            VERIFY(item, 'unit')

    def test_old_projection_must_fail(self):
        item = witness()
        for row in item['frames']:
            draw = row['draw']
            draw.pop('scissor')
            draw['modelview'][5] = -37 if row['name'] == 'hud-bound' else -29
        with self.assertRaisesRegex(ValueError, 'row-full: scissor .*row-clipped: scissor .*hud-bound: scissor .*y-axis=-37'):
            VERIFY(item, 'unit')

    def test_clipping_must_not_move_camera(self):
        item = witness()
        item['frames'][1]['draw']['modelview'][13] += 5
        with self.assertRaisesRegex(ValueError, 'row-clipped: wrong model-view'):
            VERIFY(item, 'unit')
        item = witness()
        item['frames'][1]['draw']['scissor'][3] = 60
        with self.assertRaisesRegex(ValueError, 'row-clipped: scissor'):
            VERIFY(item, 'unit')

    def test_reject_stale_or_wrong_path(self):
        item = witness()
        with self.assertRaisesRegex(ValueError, 'Incomplete GPU session'):
            VERIFY(item, 'stale')
        other = deepcopy(item)
        other['binding_biome'] = 'minecraft:plains'
        with self.assertRaisesRegex(ValueError, 'Missing actual Ice Plains'):
            VERIFY(other, 'unit')
        item['frames'].reverse()
        with self.assertRaisesRegex(ValueError, 'Missing or reordered'):
            VERIFY(item, 'unit')

    def test_exit_proof_requires_real_private_child(self):
        verify_exit = RUN['confirmed_exit']
        prefix = 'Input desktop: Default; private child desktop: WinSta0\\RBTest\nPrivate child PID: 1234\n'
        self.assertEqual(verify_exit(prefix + 'Private child exit: 0\n', 0), (1234, 0))
        self.assertEqual(verify_exit(prefix + 'Private child exit: 124\n', 124), (1234, 124))
        self.assertEqual(verify_exit(prefix + 'Private child exit: 259\n', 259), (1234, None))
        self.assertEqual(verify_exit(prefix + 'Private child exit: 1\n', 0), (1234, None))
        self.assertEqual(verify_exit(prefix.replace('RBTest', 'DEFAULT') + 'Private child exit: 0\n', 0), (1234, None))
        self.assertEqual(verify_exit(prefix, 0), (None, None))


if __name__ == '__main__':
    unittest.main()
