"""Offline runner contracts. No subprocess, slot, or fabricated on-disk receipt."""
import argparse
from pathlib import Path
import runpy
import unittest

from test_fixture import NONCE, encode, f, synthetic_trace

RUN = runpy.run_path(str(f.HERE / 'run.py'))


class Host(unittest.TestCase):
    def test_switches_are_single_arguments_and_bind_the_same_nonce(self):
        profile = Path('D:/private test/client')  # Never resolved or used by the tests.
        prefix = '-Drb.r89CraftingTag.'
        for chains in (True, False):
            self.assertEqual(RUN['switches'](profile, NONCE, chains), [prefix + 'enabled=true', prefix + 'run=' + NONCE,
                             prefix + 'profile=' + str(profile), prefix + 'chains=' + str(chains).lower()])

    def test_runtime_input_is_rejected_lexically(self):
        with self.assertRaisesRegex(ValueError, 'must not name'):
            RUN['outside_runtime'](RUN['SCRATCH'] / 'rb-active-instance/client/mods/port.jar')

    def test_receipt_name_is_fresh_relative_basename_only(self):
        valid = 'r89-crafting-tag-r90-first.json'
        self.assertEqual(RUN['receipt_name'](valid), valid)
        for text in ('../' + valid, 'D:/' + valid, 'r80-reload.json', 'r89-crafting-tag-r90.json.bak'):
            with self.subTest(text=text), self.assertRaises(argparse.ArgumentTypeError):
                RUN['receipt_name'](text)


class Replay(unittest.TestCase):
    def witness(self):
        outputs = {key: Path('memory' + suffix) for key, (suffix, _) in RUN['ARCHIVE'].items()}
        data = {'trace': encode(synthetic_trace(chains=True)),
                'desktop': b'Private child PID: 4000\nPrivate child exit: 0\n', 'client': b'not a native log\n'}
        expected = {'installer': 'a' * 64, 'port': 'b' * 64, 'ffd': 'c' * 64, 'probe': 'd' * 64}
        receipt = {'schema': RUN['SCHEMA'], 'status': 'PASS', 'run': NONCE, 'error': None, 'sha256': expected.copy(),
                   'forge': RUN['FORGE'], 'ffd': RUN['FFD_ID'], 'chains': True, 'disposition': 'retain',
                   'pack_sha256': f.pack_sha256(chains=True), 'save_sha256': {'level.dat': 'e' * 64, 'region/r.-1.0.mca': 'f' * 64},
                   'exit_code': 0, 'launch_attempted': True, 'child_exit_confirmed': True, 'inputs_unchanged': True,
                   'evidence': {key: RUN['digest_record'](path, data[key]) for key, path in outputs.items()}}
        return receipt, data, outputs, expected, True

    def test_replay_binds_native_trace_logs_and_exit_witness(self):
        witness = self.witness()
        RUN['replay'](*witness)
        receipt, data, outputs, *_ = witness
        data['client'] += b'changed log\n'
        with self.assertRaisesRegex(ValueError, 'hash changed'):
            RUN['replay'](*witness)
        receipt['evidence']['client'] = RUN['digest_record'](outputs['client'], data['client'])
        data['desktop'] = b'Private child exit: 0\n'
        receipt['evidence']['desktop'] = RUN['digest_record'](outputs['desktop'], data['desktop'])
        with self.assertRaisesRegex(ValueError, 'exit witness'):
            RUN['replay'](*witness)

    def test_replay_rejects_wrong_pin_failed_exit_or_missing_chunks(self):
        for edit, value in (('exit_code', 259), ('save_sha256', {'level.dat': '1' * 64}), ('pack_sha256', f.pack_sha256())):
            with self.subTest(edit=edit):
                witness = self.witness()
                witness[0][edit] = value
                with self.assertRaisesRegex(ValueError, 'passing pinned native receipt'):
                    RUN['replay'](*witness)
        receipt, data, outputs, _, chains = self.witness()
        with self.assertRaisesRegex(ValueError, 'passing pinned native receipt'):
            RUN['replay'](receipt, data, outputs, {**receipt['sha256'], 'port': '0' * 64}, chains)


if __name__ == '__main__':
    unittest.main()
