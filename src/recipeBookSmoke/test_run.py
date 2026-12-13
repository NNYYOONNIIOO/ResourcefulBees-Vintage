"""Offline red/green receipt checks; never reserve a slot or start a JVM."""
from pathlib import Path
import runpy
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch

from contract import BUCKET, BOTTLE, RECIPE, SCHEMA, parse_witness

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
DROP = '0da3c2ff-15a6-4b59-9c4b-bf09d27dd429'


def witness(fixed):
    state, before, after, adds = ('unlocked', 'pending', 'inventory', 1) if fixed else ('locked', 'absent', 'absent', 0)
    return ('\n'.join((SCHEMA, 'runtime\tsrg\tintegrated-local\tsurvival',
                      f'before\t{RECIPE}\tlocked\tlocked\t{before}', f'pickup\t{DROP}\t{BUCKET}\t1\t60',
                      f'book\t{RECIPE}\t{state}\t{state}\t{adds}\t0\t{after}',
                      f'workbench\t{RECIPE}\t{BOTTLE}\t4\t{BOTTLE}\t4\t1', f'PASS WITNESS {state}')) + '\n').encode()


class WitnessTests(unittest.TestCase):
    def test_r54_control_replays_but_is_not_fixed(self):
        raw = witness(False)
        self.assertEqual(parse_witness(raw, 'control')['target_add_packets'], 0)
        with self.assertRaises(ValueError):
            parse_witness(raw, 'fixed')

    def test_fixed_needs_server_and_client_and_is_not_control(self):
        raw = witness(True)
        self.assertEqual(parse_witness(raw, 'fixed')['target_add_packets'], 1)
        with self.assertRaises(ValueError):
            parse_witness(raw, 'control')
        with self.assertRaises(ValueError):
            parse_witness(raw.replace(b'unlocked\tunlocked', b'unlocked\tlocked'), 'fixed')

    def test_rejects_wrong_recipe_and_result_even_with_fixed_verdict(self):
        raw = witness(True)
        for proposed in (raw.replace(RECIPE.encode(), b'farmers_future_delight:honey_bottles', 1),
                         raw.replace(f'{BOTTLE}\t4\t1'.encode(), f'{BOTTLE}\t3\t1'.encode()),
                         raw.replace(b'\t4\t1\nPASS', b'\t4\t0\nPASS')):
            with self.subTest(raw=proposed), self.assertRaises(ValueError):
                parse_witness(proposed, 'fixed')

    def test_requires_pickup_and_exact_single_add(self):
        raw = witness(True)
        for proposed in (raw.replace(DROP.encode(), b'00000000-0000-0000-0000-000000000000'),
                         raw.replace(b'\t1\t60\n', b'\t1\t59\n'),
                         raw.replace(b'\t1\t0\tinventory', b'\t0\t0\tinventory'),
                         raw.replace(b'\t1\t0\tinventory', b'\t2\t0\tinventory'),
                         raw.replace(b'\t1\t0\tinventory', b'\t1\t1\tinventory'),
                         raw[:-1]):
            with self.subTest(raw=proposed), self.assertRaises(ValueError):
                parse_witness(proposed, 'fixed')

    def test_preflight_never_reserves_or_launches(self):
        run = RUN['run']
        reserve = Mock(side_effect=AssertionError('runtime reservation during preflight'))
        launch = Mock(side_effect=AssertionError('JVM during preflight'))
        with patch.dict(run.__globals__, {'preflight': lambda args: ({}, {'port_jar': 'port', 'probe_jar': 'probe'}),
                                          'SLOT': {'reserve_runtime': reserve}, 'launch': launch}), patch('builtins.print'):
            self.assertEqual(run(SimpleNamespace(preflight_only=True, mode='control')), 0)
        reserve.assert_not_called()
        launch.assert_not_called()

    def test_unconfirmed_exit_is_not_reclaimable(self):
        child_exited = RUN['child_exited']
        self.assertTrue(child_exited(0, 'Private child PID: 7\nPrivate child exit: 0\n'))
        self.assertFalse(child_exited(0, 'Private child PID: 7\n'))
        self.assertFalse(child_exited(259, 'Private child exit: 259\n'))
        self.assertFalse(child_exited(0, 'Private child exit: 1\n'))


if __name__ == '__main__':
    unittest.main()
