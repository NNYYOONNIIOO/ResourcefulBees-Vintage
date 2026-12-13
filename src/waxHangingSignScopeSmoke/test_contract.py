"""Synthetic adversarial tests only; does not start Forge or produce a native receipt."""
import unittest
from hashlib import sha256

from contract import (BG, EDGE, FFD_ITEM, FRAMES, PALETTE, RENDERER, SCHEMA, STEPS, check_rgb,
                      parse_trace, recheck_receipt)

NONCE = '9033177a0b354c7881ddfa9ccf7a8201'
PINS = {'port': '1' * 64, 'probe': '2' * 64, 'java': '3' * 64, 'ffd': '4' * 64, 'installer': '5' * 64}
RENDERER_SHA = '6' * 64


def trace():
    rows = [(SCHEMA, NONCE), ('sign', 4, 8, -3, 'resourcefulbees:waxed_wall_hanging_sign', 'north',
                              'FRONT', 'ff0000', 'BACK', '00ffff'),
            ('gl', 'fixture vendor', 'fixture GPU', '4.6 fixture'), ('tesr', RENDERER, FFD_ITEM)]
    tick = 40
    for face in PALETTE:
        for step in STEPS:
            tick += 2
            rows += [('frame', face, step, f'{face}-{step}.rgb', tick, 'main' if step == 'use' else 'inactive',
                      1 if step == 'use' else 0, 2 if step == 'use' else 0,
                      4.5, 7, -26.5 if face == 'front' else 21.5, 0 if face == 'front' else -180, .3, 578.25, 'rgb')]
            if step != 'release':
                rows += [('action', face, 'processRightClick', tick, 'SUCCESS') if step == 'idle'
                         else ('action', face, 'onStoppedUsingItem', tick, 'inactive')]
    rows += [('close', 1, 'detached')]
    return ('\n'.join('\t'.join(map(str, fields)) for fields in rows) + '\n').encode()


def rgb(scoped=True):
    frames = {}
    for face, (base, dark) in PALETTE.items():
        body = bytearray(BG * (EDGE * EDGE))
        for y in range(30, 40):
            start = (y * EDGE + 60) * 3
            body[start:start + 30] = bytes.fromhex(base) * 10
        active = bytearray(body)
        if scoped:
            for y in range(29, 41):
                for x in range(57, 73):
                    i = (y * EDGE + x) * 3
                    if active[i:i + 3] == BG:
                        active[i:i + 3] = bytes.fromhex(dark)
        frames[f'{face}-idle.rgb'] = frames[f'{face}-release.rgb'] = bytes(body)
        frames[f'{face}-use.rgb'] = bytes(active)
    return frames


def archive():
    raw = rgb()
    raw.update({'actions.tsv': trace(), 'result.txt': f'COMPLETE\t{NONCE}\n'.encode('ascii')})
    witness = parse_trace(raw['actions.tsv'], NONCE)
    witness['rgb'] = check_rgb(raw, 'candidate')
    receipt = dict(schema=SCHEMA, mode='candidate', forge='1.12.2-14.23.5.2859', ffd='1.7.1:9983436',
                   run_id=NONCE, sha256=PINS.copy(), renderer_sha256=RENDERER_SHA,
                   passed=True, error=None, exit_code=0, launch_attempted=True, child_exit_confirmed=True,
                   world_saved=True, save_sha256={'level.dat': '7' * 64, 'region/r.-1.0.mca': '8' * 64},
                   evidence_sha256={name: sha256(data).hexdigest() for name, data in raw.items()}, witness=witness)
    return receipt, raw


class Contract(unittest.TestCase):
    def test_both_faces_reversible(self):
        result = check_rgb(rgb(), 'candidate')
        self.assertEqual(result['front']['body_pixels'], 100)
        self.assertEqual(result['back']['scoped_outline_pixels'], 92)
        self.assertEqual(set(parse_trace(trace(), NONCE)['frames']), set(FRAMES))

    def test_modes_not_interchangeable(self):
        self.assertEqual(check_rgb(rgb(False), 'baseline')['back']['scoped_outline_pixels'], 0)
        with self.assertRaisesRegex(ValueError, 'no substantial'):
            check_rgb(rgb(False), 'candidate')
        with self.assertRaisesRegex(ValueError, 'negative unexpectedly drew'):
            check_rgb(rgb(), 'baseline')

    def test_one_face_is_not_enough(self):
        frames = rgb()
        frames['back-use.rgb'] = frames['back-idle.rgb']
        with self.assertRaisesRegex(ValueError, 'back: no substantial'):
            check_rgb(frames, 'candidate')

    def test_wrong_side_or_body_recolor(self):
        frames = rgb()
        frames['back-use.rgb'] = frames['front-use.rgb']
        with self.assertRaisesRegex(ValueError, 'back: incorrect|body instead'):
            check_rgb(frames, 'candidate')

    def test_not_reversible_after_release(self):
        frames = rgb()
        frames['front-release.rgb'] = frames['front-use.rgb']
        with self.assertRaisesRegex(ValueError, 'not reversible'):
            check_rgb(frames, 'candidate')

    def test_distant_dark_stamp_is_not_an_outline(self):
        frames = rgb()
        frames['front-use.rgb'] = bytes.fromhex('660000') + frames['front-use.rgb'][3:]
        with self.assertRaisesRegex(ValueError, 'disconnected'):
            check_rgb(frames, 'candidate')

    def test_must_observe_active_server_not_just_holding_item(self):
        invalid = trace().replace(b'front-use.rgb\t44\tmain\t1\t2', b'front-use.rgb\t44\tmain\t1\t0')
        with self.assertRaisesRegex(ValueError, 'Native handshake'):
            parse_trace(invalid, NONCE)

    def test_first_face_and_distance_must_match(self):
        invalid = trace().replace(b'\t-26.5\t0\t0.3\t578.25', b'\t21.5\t-180\t0.3\t578.25')
        with self.assertRaisesRegex(ValueError, 'camera at 24'):
            parse_trace(invalid, NONCE)
        invalid = trace().replace(b'\t578.25\trgb\n', b'\t255.0\trgb\n')
        with self.assertRaisesRegex(ValueError, 'camera at 24'):
            parse_trace(invalid, NONCE)

    def test_release_must_follow_native_action_and_server_tick(self):
        invalid = trace().replace(b'front\tonStoppedUsingItem', b'front\tstopActiveHand')
        with self.assertRaisesRegex(ValueError, 'controller transition'):
            parse_trace(invalid, NONCE)
        invalid = trace().replace(b'front-release.rgb\t46', b'front-release.rgb\t44')
        with self.assertRaisesRegex(ValueError, 'Noncausal'):
            parse_trace(invalid, NONCE)

    def test_unavailable_rgb_is_distinct_from_an_observed_frame(self):
        absent = trace().replace(b'\trgb\n', b'\tunavailable\n', 1)
        result = parse_trace(absent, NONCE)['frames']
        self.assertEqual(result['front-idle.rgb']['capture'], 'unavailable')
        self.assertEqual(result['front-use.rgb']['capture'], 'rgb')

    def test_nonce_software_and_save_rejected(self):
        with self.assertRaisesRegex(ValueError, 'schema/nonce'):
            parse_trace(trace(), '1' * 32)
        with self.assertRaisesRegex(ValueError, 'Software rendering'):
            parse_trace(trace().replace(b'fixture GPU', b'llvmpipe (LLVM)'), NONCE)
        with self.assertRaisesRegex(ValueError, 'save/detach'):
            parse_trace(trace().replace(b'close\t1', b'close\t0'), NONCE)


    def test_archive_recomputes_and_does_not_trust_saved_summary(self):
        receipt, raw = archive()
        recomputed = recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)
        self.assertEqual(recomputed['rgb']['front']['scoped_outline_pixels'], 92)
        receipt['witness']['rgb']['front']['scoped_outline_pixels'] += 1
        with self.assertRaisesRegex(ValueError, 'summary differs'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)

    def test_archive_rejects_changed_release_and_incomplete_runs(self):
        receipt, raw = archive()
        receipt['sha256']['port'] = 'f' * 64
        with self.assertRaisesRegex(ValueError, 'pinned inputs'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)
        receipt['sha256'] = PINS.copy()
        receipt['child_exit_confirmed'] = False
        with self.assertRaisesRegex(ValueError, 'completed stock receipt'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)

    def test_archive_validates_digests_and_rejects_a_rehashed_face_swap(self):
        receipt, raw = archive()
        raw['back-use.rgb'] = raw['front-use.rgb']
        with self.assertRaisesRegex(ValueError, 'changed archived raw evidence'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)
        receipt['evidence_sha256']['back-use.rgb'] = sha256(raw['back-use.rgb']).hexdigest()
        with self.assertRaisesRegex(ValueError, 'back: incorrect|body instead'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)

    def test_archive_cannot_turn_unavailable_rgb_into_a_pass(self):
        receipt, raw = archive()
        raw['actions.tsv'] = raw['actions.tsv'].replace(b'\trgb\n', b'\tunavailable\n', 1)
        receipt['evidence_sha256']['actions.tsv'] = sha256(raw['actions.tsv']).hexdigest()
        with self.assertRaisesRegex(ValueError, r'unverified GPU frame\(s\): front-idle\.rgb'):
            recheck_receipt(receipt, raw, 'candidate', PINS, RENDERER_SHA)


if __name__ == '__main__':
    unittest.main()
