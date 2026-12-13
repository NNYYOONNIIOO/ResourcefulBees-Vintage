"""Offline: no filesystem staging and no JVM or slot lease."""
import argparse
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile

RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = '5' * 32
HEADER = f'rb-centrifuge-bucket-actions-v1\t{NONCE}'
MIXED = ('mixed\t80\t82\twest\tminecraft:bucket\t1\t100\t1000\tresourcefulbees:rainbow_honey_bucket\t1\t100\t0'
         '\tresourcefulbees_rainbow_honey\t1000\tresourcefulbees:rainbow_honey_bucket\t1')
SPLIT = 'split\t86\t89\teast\tminecraft:bucket\t1\t500\t500\tminecraft:bucket\t1\t500\t500\t-\t0\tminecraft:bucket\t1'
LEGACY_MIXED = 'mixed\t80\t82\twest\tminecraft:bucket\t1\t100\t1000\tminecraft:bucket\t1\t100\t1000\t-\t0\tminecraft:bucket\t1'
LEGACY_SPLIT = ('split\t86\t89\teast\tminecraft:bucket\t1\t500\t500\tresourcefulbees:honey_bucket\t1\t0\t0'
                '\tresourcefulbees_honey\t1000\tresourcefulbees:honey_bucket\t1')
PIPE = 'pipe\t90\teast>west\t0\t0\t500\t1500\t0\t1000\t500\t1500\t0\t1000\t0\t1000\t1000'


def trace(mixed=MIXED, split=SPLIT, pipe=PIPE):
    return ('\n'.join((HEADER, mixed, split, pipe)) + '\n').encode('ascii')


def zip_bytes(files):
    raw = BytesIO()
    with ZipFile(raw, 'w') as archive:
        for name, data in files.items():
            archive.writestr(name, data)
    return raw


class ReleaseContract(unittest.TestCase):
    def test_positive_contracts_are_distinct(self):
        parse = RUNNER['validate_trace']
        self.assertEqual(parse(trace(), NONCE, 'candidate')['mixed']['tanks_after'], [100, 0])
        self.assertEqual(parse(trace(LEGACY_MIXED, LEGACY_SPLIT), NONCE, 'legacy')['split']['tanks_after'], [0, 0])
        with self.assertRaisesRegex(ValueError, 'mixed'):
            parse(trace(), NONCE, 'legacy')
        with self.assertRaisesRegex(ValueError, 'mixed'):
            parse(trace(LEGACY_MIXED, LEGACY_SPLIT), NONCE, 'candidate')

    def test_reject_stale_nonce_or_missing_row(self):
        for raw in (trace().replace(NONCE.encode(), b'4' * 32), trace().split(b'pipe')[0], trace() + b'\n', trace().rstrip(b'\n')):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                RUNNER['validate_trace'](raw, NONCE, 'candidate')

    def test_reject_client_and_server_disagreement_or_wrong_native_face(self):
        wrong_client = MIXED.rsplit('\t', 2)[0] + '\tminecraft:bucket\t1'
        wrong_dose = MIXED.replace('resourcefulbees_rainbow_honey\t1000', 'resourcefulbees_honey\t1000')
        for mixed in (wrong_client, wrong_dose, MIXED.replace('\twest\t', '\tup\t')):
            with self.subTest(mixed=mixed), self.assertRaisesRegex(ValueError, 'mixed'):
                RUNNER['validate_trace'](trace(mixed), NONCE, 'candidate')

    def test_reject_missing_tick_witness(self):
        for raw in (trace(MIXED.replace('\t80\t82\t', '\t80\t81\t')),
                    trace(split=SPLIT.replace('\t86\t89\t', '\t81\t89\t'))):
            with self.subTest(raw=raw), self.assertRaisesRegex(ValueError, 'observation'):
                RUNNER['validate_trace'](raw, NONCE, 'candidate')

    def test_reject_pipe_side_simulation_or_real_mismatch(self):
        for pipe in (PIPE.replace('east>west', 'north>down'), PIPE.replace('\t500\t1500\t0\t1000\t500\t',
                                                                          '\t500\t1500\t0\t1000\t0\t'),
                     PIPE[:-4] + '999'):
            with self.subTest(pipe=pipe), self.assertRaisesRegex(ValueError, 'capability'):
                RUNNER['validate_trace'](trace(pipe=pipe), NONCE, 'candidate')

    def test_reject_mcp_or_bundled_classes(self):
        port = RUNNER['PORT']
        probe = RUNNER['CLASS']
        correct = {probe: b'func_71371_a func_187099_a rb-centrifuge-bucket-actions-v1'}
        check = RUNNER['check_srg']
        check(zip_bytes({port: b'func_180639_a'}), zip_bytes(correct))
        for witness in ({probe: b'launchIntegratedServer processRightClickBlock'}, {**correct, port: b''}):
            with self.subTest(witness=witness), self.assertRaises(ValueError):
                check(zip_bytes({port: b'func_180639_a'}), zip_bytes(witness))
        with self.assertRaisesRegex(ValueError, 'production'):
            check(zip_bytes({port: b'func_180639_a', **correct}), zip_bytes(correct))

    def test_lease_requires_published_receipt_and_unambiguous_exit(self):
        witness = 'Private child PID: 1893\nPrivate child exit: 0\n'
        confirms = RUNNER['exit_witness']
        self.assertTrue(confirms(0, witness))
        self.assertFalse(confirms(1, witness))
        self.assertFalse(confirms(0, witness + 'Private child exit: 0\n'))
        self.assertFalse(confirms(None, witness))
        self.assertFalse(confirms(259, witness.replace('exit: 0', 'exit: 259')))
        discard = RUNNER['may_discard']
        self.assertFalse(discard({'launch_attempted': True, 'child_exit_confirmed': False}, True))
        self.assertFalse(discard({'launch_attempted': True, 'child_exit_confirmed': True}, False))
        self.assertTrue(discard({'launch_attempted': True, 'child_exit_confirmed': True}, True))
        self.assertTrue(discard({'launch_attempted': False, 'child_exit_confirmed': False}, True))

    def test_reject_unsafe_receipt_or_truncated_pin(self):
        with self.assertRaises(argparse.ArgumentTypeError):
            RUNNER['receipt_name']('../r54.json')
        with self.assertRaises(argparse.ArgumentTypeError):
            RUNNER['digest']('6d7e8c9e')


if __name__ == '__main__':
    unittest.main()
