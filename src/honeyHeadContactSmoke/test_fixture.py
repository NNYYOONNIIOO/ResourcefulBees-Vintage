"""Cold-only contract checks; no fixture process or game is started."""
import hashlib
import runpy
from pathlib import Path
import unittest

F = runpy.run_path(str(Path(__file__).with_name('fixture.py')))
NONCE = '456789abcdef0123456789abcdef0123'
PIN = 'a' * 64
RAINBOW = 'resourcefulbees:rainbow_honey_fluid_block'
AIR = 'minecraft:air'


def report(mode):
    transitions = ('true\t299', 'true\t298') if mode == 'control' else ('false\t300', 'false\t300')
    lines = ['rb-honey-head-contact-v1', f'runtime\tsrg\tintegrated-local\tsurvival\t{NONCE}',
             f'sample\texposed\t{RAINBOW}\t0\t{AIR}\t0.9500000000000028\t52\t300\t{transitions[0]}',
             f'sample\tsubmerged\t{RAINBOW}\t0\t{AIR}\t0.7999999999999972\t53\t300\ttrue\t299',
             f'sample\trise\t{RAINBOW}\t0\t{AIR}\t0.95\t54\t299\t{transitions[1]}',
             f'sample\tstacked\t{RAINBOW}\t0\t{RAINBOW}\t0.95\t55\t300\ttrue\t299',
             f'sample\twater\tminecraft:water\t0\t{AIR}\t0.95\t56\t300\ttrue\t299',
             'PASS WITNESS native-survival-air', '']
    return '\n'.join(lines).encode('utf-8')


def fixture_receipt():
    raw = report('control')
    return dict(probe='honey-head-contact', mode='control', nonce=NONCE, passed=True, error=None, save_verified=True,
                launch_attempted=True, exit_code=0, child_exit_confirmed=True, desktop_witness='Private child exit: 0\r\n',
                runtime_policy='discard_after_receipt', forge=F['STOCK']['FORGE'], ffd_file=9983436,
                sha256=dict(installer=F['SUPPORT']['INSTALLER_SHA'], ffd_jar=F['STOCK']['FFD_SHA256'],
                            port_jar=F['CONTROL'], probe_jar=PIN), witness_text=raw.decode('utf-8'),
                witness_sha256=hashlib.sha256(raw).hexdigest(), witness=F['parse_witness'](raw, NONCE, 'control'))


class WitnessTest(unittest.TestCase):
    def test_control_and_fixed_record_the_opposite_surface_transitions(self):
        control = F['parse_witness'](report('control'), NONCE, 'control')
        fixed = F['parse_witness'](report('fixed'), NONCE, 'fixed')
        self.assertEqual(298, control['rise']['air_after'])
        self.assertEqual(300, fixed['rise']['air_after'])
        self.assertEqual([c for c in control if control[c] != fixed[c]], ['exposed', 'rise'])

    def test_wrong_role_and_stale_nonce_are_rejected(self):
        with self.assertRaises(ValueError):
            F['parse_witness'](report('control'), NONCE, 'fixed')
        with self.assertRaises(ValueError):
            F['parse_witness'](report('fixed'), 'd' * 32, 'fixed')

    def test_wrong_geometry_state_and_nonfinite_eye_are_rejected(self):
        for bad in (report('fixed').replace(b'0.95\t55', b'0.80\t55'),
                    report('fixed').replace(b'0.95\t55', b'NaN\t55'),
                    report('fixed').replace(b'minecraft:water\t0', b'minecraft:flowing_water\t1')):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                F['parse_witness'](bad, NONCE, 'fixed')

    def test_rise_requires_observed_air_and_the_next_real_tick(self):
        for wrong in (b'0.95\t54\t300', b'0.95\t58\t299'):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError):
                F['parse_witness'](report('fixed').replace(b'0.95\t54\t299', wrong), NONCE, 'fixed')

    def test_receipt_replay_checks_child_exit_input_hash_and_summary(self):
        receipt = fixture_receipt()
        replay = F['verify_receipt']
        self.assertEqual(299, replay(receipt, 'control', F['CONTROL'], PIN)['exposed']['air_after'])
        for key, value in (('desktop_witness', 'Private child exit: 259'), ('witness_sha256', PIN), ('witness', {}),
                           ('save_verified', False), ('witness_text', receipt['witness_text'].rstrip())):
            with self.subTest(key=key), self.assertRaises(ValueError):
                replay({**receipt, key: value}, 'control', F['CONTROL'], PIN)
        with self.assertRaises(ValueError):
            replay(receipt, 'control', F['CONTROL'], 'b' * 64)
