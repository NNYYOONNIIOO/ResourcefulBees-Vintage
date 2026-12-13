"""Offline checks for the single-slot receipt; no Java, game or scratch directory."""
import json
from hashlib import sha256
from pathlib import Path
import runpy
import unittest


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = 'a23b193f29ba4e03a81de0c6807c5431'
PROBE = 'abcd' * 16
TRACE = 'r67-data-client-ffd171-r67-test-trace.json'


def data():
    return {'schema': RUNNER['SCHEMA'], 'run': NONCE, 'status': 'COMPLETE',
            'world_kind': 'integrated-local-survival-flat', 'seed': 9983436,
            'world': {'breeder': {'start': 21, 'end': 121, 'observed': {'fixture': 'nesting'}},
                      'centrifuge': {'start': 122, 'end': 161, 'observed': {'fixture': 'spin'}},
                      'trades': {'start': 162, 'end': 163, 'observed': {'fixture': 'trade'}}},
            'core': {'tick': 21, **{name: {'entity_id': f'resourcefulbees:r67_core_{name}_bee',
                     'poppy': name == 'empty', 'dandelion': False} for name in RUNNER['CORE']}},
            'jei': {'schema': 'rb-r67-centrifuge-jei/v1', 'status': 'PASS', 'assertions': {'visible_row_once': True}}}


def raw(obj):
    return (json.dumps(obj) + '\n').encode('utf-8')


def receipt(record):
    trace = raw(record)
    return {
        'schema': RUNNER['RECEIPT'], 'status': 'PASS', 'run': NONCE, 'sha256': RUNNER['hashes'](PROBE),
        'launch_attempted': True, 'child_exit_confirmed': True, 'exit_code': 0, 'error': None, 'inputs_unchanged': True,
        'desktop_witness': 'Private child PID: 128\nPrivate child exit: 0\n',
        'disposition': 'discard_after_receipt', 'trace': {'file': TRACE, 'sha256': sha256(trace).hexdigest()},
        'startup_templates': dict.fromkeys(RUNNER['TRADE_STARTUP'], 'c' * 64),
        'save_sha256': {'level.dat': 'a' * 64, 'region/r.0.-1.mca': 'b' * 64},
        'witness': {'world': record['world'], 'core': record['core'], 'jei': record['jei']},
    }, trace


class ContractTest(unittest.TestCase):
    def test_clean_archive_replays(self):
        obj = data()
        signed, trace = receipt(obj)
        self.assertEqual(RUNNER['replay'](signed, trace, TRACE, PROBE), signed['witness'])

    def test_missing_or_nonconsecutive_lanes_are_not_accepted(self):
        for name, edit in {
            'missing': lambda p: p['world'].pop('breeder'),
            'next tick missing': lambda p: p['world']['centrifuge'].update(start=123),
            'no real tick': lambda p: p['world']['trades'].update(end=162),
            'empty observation': lambda p: p['world']['trades'].update(observed={}),
            'JEI difference': lambda p: p['jei'].update(status='DIFFERENCE'),
            'false JEI assertion': lambda p: p['jei']['assertions'].update(visible_row_once=False),
            'no actual JEI proof': lambda p: p.update(jei={}),
            'accidental poppy': lambda p: p['core']['omitted'].update(poppy=True),
            'no raw completion': lambda p: p.update(status='FAIL'),
        }.items():
            with self.subTest(name=name):
                obj = data()
                edit(obj)
                with self.assertRaises(ValueError):
                    RUNNER['validate'](raw(obj), NONCE)

    def test_wrong_identity_duplicate_fields_or_truncation_are_rejected(self):
        proof = raw(data())
        for changed, nonce in ((proof, 'b' * 32), (proof[:-1], NONCE),
                               (proof.replace(b'"seed":', b'"seed": 1, "seed":'), NONCE)):
            with self.assertRaises(ValueError):
                RUNNER['validate'](changed, nonce)

    def test_clean_private_exit_hash_and_save_witness_are_required(self):
        for edit in (lambda p: p.update(exit_code=259), lambda p: p.update(exit_code=False),
                     lambda p: p.update(desktop_witness='Private child exit: 0\n'),
                     lambda p: p.update(startup_templates={}), lambda p: p.update(save_sha256={'level.dat': 'a' * 64}),
                     lambda p: p['sha256'].update(ffd='f' * 64), lambda p: p['trace'].update(sha256='0' * 64),
                     lambda p: p.update(witness={'world': {}, 'jei': {}})):
            signed, trace = receipt(data())
            edit(signed)
            with self.assertRaises(ValueError):
                RUNNER['replay'](signed, trace, TRACE, PROBE)

    def test_retention_on_unconfirmed_child(self):
        safely_releases = RUNNER['CONTRACT']['may_discard']
        self.assertFalse(safely_releases({'launch_attempted': True, 'child_exit_confirmed': False}, True))
        self.assertFalse(safely_releases({'launch_attempted': True, 'child_exit_confirmed': True}, False))
        self.assertTrue(safely_releases({'launch_attempted': True, 'child_exit_confirmed': True}, True))


if __name__ == '__main__':
    unittest.main()
