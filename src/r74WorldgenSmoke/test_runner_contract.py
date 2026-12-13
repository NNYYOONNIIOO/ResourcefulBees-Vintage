"""Offline run-release archive/replay and lifecycle contract checks; no runtime files."""
from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import io
import json
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import patch


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
GLOBALS = RUNNER['run'].__globals__
R73 = RUNNER['R73']
NONCE = 'a23b193f29ba4e03a81de0c6807c5431'
PLAYER = '01234567-89ab-cdef-0123-456789abcdef'
PORT_SHA = 'd' * 64
PROBE_SHA = 'e' * 64
SAVE = {'level.dat': 'a' * 64, 'region/r.0.0.mca': 'b' * 64}
PID = 7312
WITNESS = f'Private child PID: {PID}\nPrivate child exit: 0\n'


def trace_object(run=NONCE, location=None):
    return {'schema': RUNNER['SCHEMA'], 'run': run, 'status': 'MEASURED',
            'world': RUNNER['WORLD'], 'player': PLAYER, 'world_tick': 42,
            'location': {'synthetic': True} if location is None else location}


def receipt_object(raw, archive):
    trace = RUNNER['trace_path'](archive)
    receipt = {'schema': RUNNER['RECEIPT'], 'run': NONCE, 'sha256': R73['hashes'](PORT_SHA, PROBE_SHA),
               'status': 'PASS', 'error': None, 'launch_attempted': True, 'exit_code': 0,
               'child_exit_confirmed': True, 'desktop_witness': WITNESS, 'pid': PID,
               'java_version': R73['JAVA_VERSION'], 'inputs_unchanged': True,
               'publication_failures': {}, 'disposition': 'discard_after_receipt',
               'save_sha256': deepcopy(SAVE), 'trace': R73['trace_record'](trace, raw)}
    return receipt


class MemoryArchive:
    """Small ZipFile stand-in containing bytes only in process memory."""

    def __init__(self, entries):
        self.entries = list(entries)
        java8 = bytes.fromhex('cafebabe00000034')
        self.data = {name: java8 + name.encode('ascii') for name in self.entries}
        self.data[RUNNER['CONTRACT']['PORT']] = java8 + b'func_180639_a'
        self.data[RUNNER['MAIN'] + '.class'] = java8 + b'func_71410_x func_71371_a'

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False

    def namelist(self):
        return list(self.entries)

    def getinfo(self, name):
        return SimpleNamespace(filename=name, file_size=len(self.data[name]))

    def read(self, info):
        return self.data[info.filename]


def valid_archives():
    return (MemoryArchive([RUNNER['CONTRACT']['PORT']]),
            MemoryArchive([RUNNER['MAIN'] + '.class', RUNNER['LANE'] + '.class']))


class ReplayContractTest(unittest.TestCase):
    def setUp(self):
        self.archive = Path(__file__).with_name('virtual-r74-receipt.json')
        self.proof = trace_object()
        self.raw = RUNNER['json_bytes'](self.proof)
        self.receipt = receipt_object(self.raw, self.archive)

    def replay(self, receipt=None, raw=None, validate=None, port_sha=PORT_SHA, probe_sha=PROBE_SHA):
        receipt = self.receipt if receipt is None else receipt
        raw = self.raw if raw is None else raw
        archive_bytes = RUNNER['json_bytes'](receipt)
        trace = RUNNER['trace_path'](self.archive)

        def read_plain(path, *_args, **_kwargs):
            if path.name == self.archive.name:
                return archive_bytes
            if path.name == trace.name:
                return raw
            raise AssertionError(f'Unexpected evidence read: {path.name}')

        api = {'validate': validate or (lambda evidence: True)}
        with patch.dict(GLOBALS, {'read_plain': read_plain, 'contract': lambda: api}):
            with redirect_stdout(io.StringIO()):
                return RUNNER['replay'](SimpleNamespace(receipt=self.archive,
                    port_sha256=port_sha, probe_sha256=probe_sha))

    def test_pinned_receipt_and_archived_trace_replay_offline(self):
        self.assertEqual(RUNNER['STOCK']['FFD_VERSION'], '1.7.1')
        self.assertEqual(RUNNER['STOCK']['FFD_FILE_ID'], 9983436)
        self.assertEqual(self.replay(), 0)

    def test_receipt_provenance_tampering_is_rejected(self):
        edits = {
            'official FFD pin': lambda r: r['sha256'].update(ffd='f' * 64),
            'production pin': lambda r: r['sha256'].update(port='0' * 64),
            'private child pid': lambda r: r.update(pid=PID + 1),
            'native save digest': lambda r: r['save_sha256'].update(**{'region/r.0.0.mca': 'z' * 64}),
            'publication failure': lambda r: r['publication_failures'].update(trace='OSError: blocked'),
            'retained disposition': lambda r: r.update(disposition='retain'),
        }
        for label, edit in edits.items():
            with self.subTest(label=label):
                changed = deepcopy(self.receipt)
                edit(changed)
                with self.assertRaises(ValueError):
                    self.replay(receipt=changed)

    def test_trace_checksum_identity_and_independent_contract_tampering_are_rejected(self):
        changed_proof = deepcopy(self.proof)
        changed_proof['world_tick'] += 1
        changed_raw = RUNNER['json_bytes'](changed_proof)
        with self.assertRaisesRegex(ValueError, 'checksum changed'):
            self.replay(raw=changed_raw)

        wrong_identity = deepcopy(self.proof)
        wrong_identity['run'] = 'b' * 32
        wrong_raw = RUNNER['json_bytes'](wrong_identity)
        changed_receipt = receipt_object(wrong_raw, self.archive)
        with self.assertRaisesRegex(ValueError, 'Wrong trace identity'):
            self.replay(receipt=changed_receipt, raw=wrong_raw)

        with self.assertRaisesRegex(ValueError, 'Independent location contract failed'):
            self.replay(validate=lambda _evidence: False)


class ArchiveAndInputIsolationTest(unittest.TestCase):
    def test_archive_verification_requires_a_separate_stock_srg_sidecar(self):
        production, witness = valid_archives()
        RUNNER['verify_archives'](production, witness)

        leaked = MemoryArchive([RUNNER['CONTRACT']['PORT'], RUNNER['PACKAGE'] + 'Leaked.class'])
        with self.assertRaisesRegex(ValueError, 'isolated R74 witness'):
            RUNNER['verify_archives'](leaked, witness)

        duplicate = MemoryArchive([RUNNER['MAIN'] + '.class', RUNNER['MAIN'] + '.class',
                                   RUNNER['LANE'] + '.class'])
        with self.assertRaisesRegex(ValueError, 'isolated R74 witness'):
            RUNNER['verify_archives'](production, duplicate)

    def test_inputs_keep_cache_and_archives_outside_runtime_and_pin_official_ffd(self):
        base = Path(__file__).parent / 'virtual-r74-inputs'
        scratch, cache = base / 'runtime', base / 'gradle-cache'
        port_path, probe_path = base / 'port.jar', base / 'probe.jar'
        args = SimpleNamespace(gradle_home=cache, port_jar=port_path, probe_jar=probe_path)
        production, witness = valid_archives()
        checked = []

        def zip_file(path):
            return production if path == port_path else witness

        def resolve(path, strict=False):
            return path

        def is_dir(_path):
            return True

        with patch.object(Path, 'resolve', resolve), patch.object(Path, 'is_dir', is_dir), \
                patch.dict(GLOBALS, {'pin': lambda path, digest: checked.append((path, digest)),
                                    'ZipFile': zip_file}):
            actual_cache, paths = RUNNER['inputs'](args, scratch,
                {'installer': '1' * 64, 'ffd': RUNNER['STOCK']['FFD_SHA256'],
                 'port': PORT_SHA, 'probe': PROBE_SHA})
            self.assertEqual(actual_cache, cache)
            self.assertEqual(paths['port'], port_path)
            self.assertEqual(RUNNER['STOCK']['FFD_VERSION'], '1.7.1')
            self.assertEqual(RUNNER['STOCK']['FFD_FILE_ID'], 9983436)
            self.assertEqual(len(checked), 4)

            with patch.dict(GLOBALS['STOCK'], {'FFD_VERSION': '1.7.0'}):
                with self.assertRaisesRegex(ValueError, 'official FFD 1.7.1'):
                    RUNNER['inputs'](args, scratch, {'installer': '1' * 64,
                        'ffd': RUNNER['STOCK']['FFD_SHA256'], 'port': PORT_SHA, 'probe': PROBE_SHA})

            inside_args = SimpleNamespace(gradle_home=cache, port_jar=scratch / 'port.jar', probe_jar=probe_path)
            with self.assertRaisesRegex(ValueError, 'outside the runtime'):
                RUNNER['inputs'](inside_args, scratch, {'installer': '1' * 64,
                    'ffd': RUNNER['STOCK']['FFD_SHA256'], 'port': PORT_SHA, 'probe': PROBE_SHA})
            inside_cache = SimpleNamespace(gradle_home=scratch / 'cache', port_jar=port_path, probe_jar=probe_path)
            with self.assertRaisesRegex(ValueError, 'outside the runtime'):
                RUNNER['inputs'](inside_cache, scratch, {'installer': '1' * 64,
                    'ffd': RUNNER['STOCK']['FFD_SHA256'], 'port': PORT_SHA, 'probe': PROBE_SHA})

    def test_checked_staging_is_exact_and_run_marker_is_bound(self):
        profile = Path(__file__).parent / 'virtual-r74-profile'
        mods = profile / 'mods'
        staged = [mods / name for name in RUNNER['STAGED'].values()]
        pins = {'installer': '0' * 64, 'port': '1' * 64, 'ffd': '2' * 64, 'probe': '3' * 64}
        paths = {'installer': Path('virtual-installer.jar'), 'ffd': Path('virtual-ffd.jar'),
                 'port': Path('virtual-port.jar'), 'probe': Path('virtual-probe.jar')}
        pinned = []

        def rglob(path, _pattern):
            return staged if path == mods else []

        with patch.object(Path, 'rglob', rglob), patch.object(Path, 'is_dir', lambda _path: False), \
                patch.dict(GLOBALS, {'plain': lambda *_a, **_kw: None,
                                    'pin': lambda path, digest: pinned.append((path, digest)),
                                    'read_plain': lambda *_a, **_kw: R73['marker_bytes'](NONCE)}):
            RUNNER['checked_inputs'](profile, pins, paths, NONCE)
            self.assertEqual({path.name for path, _ in pinned[:3]}, set(RUNNER['STAGED'].values()))
            self.assertEqual(len(pinned), 7)

            extra = staged + [mods / 'unapproved-mod.jar']
            with patch.object(Path, 'rglob', lambda path, _pattern: extra if path == mods else []):
                with self.assertRaisesRegex(ValueError, 'Unexpected staged mod'):
                    RUNNER['checked_inputs'](profile, pins, paths, NONCE)

    def test_configuration_refuses_existing_native_world_or_prior_proof_before_marker_write(self):
        profile = Path(__file__).parent / 'virtual-r74-profile'
        conflicts = (profile / 'saves' / RUNNER['WORLD'] / 'level.dat', profile / RUNNER['PROOF'])
        for conflict in conflicts:
            with self.subTest(conflict=conflict.name):
                fake_os = SimpleNamespace(name='nt', path=SimpleNamespace(
                    lexists=lambda path, target=conflict: Path(path) == target))
                with patch.dict(GLOBALS, {'os': fake_os, 'plain': lambda *_a, **_kw: None}), \
                        patch.object(Path, 'open', side_effect=AssertionError('marker must not be written')) as open_path:
                    with self.assertRaises(ValueError):
                        RUNNER['configure'](profile, NONCE, {'prepare': lambda _profile: None})
                    open_path.assert_not_called()


class RuntimePublicationTest(unittest.TestCase):
    def execute(self, *, fail_publication=None, exit_code=0, proof=None, records=None):
        records = {} if records is None else records
        scratch = Path(__file__).parent / 'virtual-r74-scratch'
        receipts = scratch.with_name('receipts')
        root = Path(__file__).parent / 'virtual-r74-runtime'
        profile = root / 'client'
        proof_path = profile / RUNNER['PROOF']
        archive = receipts / 'offline-contract.json'
        trace = RUNNER['trace_path'](archive)
        proof_raw = RUNNER['json_bytes'](trace_object() if proof is None else proof)
        args = SimpleNamespace(receipt_name=archive.name, port_sha256=PORT_SHA,
            probe_sha256=PROBE_SHA, port_jar=Path('virtual-port.jar'), probe_jar=Path('virtual-probe.jar'),
            gradle_home=Path('virtual-gradle-cache'))
        published, discarded = [], []

        def publish(_root, destination, data):
            published.append((destination.name, data))
            if destination.name == fail_publication:
                raise OSError(f'synthetic publication failure: {destination.name}')

        def launch(_root, _cache, _pins, _paths, receipt, **_kwargs):
            receipt['launch_attempted'] = True
            receipt['exit_code'] = exit_code
            receipt['java_version'] = R73['JAVA_VERSION']

        def log_tail(path, _limit):
            if path.name == 'desktop.txt':
                return WITNESS if exit_code == 0 else WITNESS.replace('exit: 0', f'exit: {exit_code}')
            return 'synthetic client log'

        fake_os = SimpleNamespace(name='nt', path=SimpleNamespace(
            lexists=lambda path: Path(path) == proof_path))
        actual_paths = {'installer': Path('virtual-installer.jar'), 'ffd': Path('virtual-ffd.jar'),
                        'port': args.port_jar, 'probe': args.probe_jar}
        stack = []
        stack.append(patch.dict(GLOBALS, {
            'SCRATCH': scratch,
            'os': fake_os,
            'inputs': lambda _args, _scratch, _pins: (Path('virtual-gradle-cache'), actual_paths),
            'contract': lambda: {'validate': lambda _evidence: True},
            'read_plain': lambda path, *_a, **_kw: proof_raw if Path(path) == proof_path else
                (_ for _ in ()).throw(AssertionError(f'Unexpected read: {path}')),
            'uuid4': lambda: SimpleNamespace(hex=NONCE),
            'checked_inputs': lambda *_a, **_kw: records.update(checked_inputs=True),
        }))
        stack.append(patch.dict(GLOBALS['BASE'], {
            'launch': launch,
            'saved_world': lambda *_a, **_kw: deepcopy(SAVE),
        }))
        stack.append(patch.dict(GLOBALS['SLOT'], {
            'receipt_directory': lambda path, _name: path.with_name('receipts'),
            'reserve_runtime': lambda _scratch: (root, 'synthetic-lease'),
            'log_tail': log_tail,
            'discard_runtime': lambda *args: discarded.append(args),
        }))
        stack.append(patch.dict(GLOBALS['CONTRACT'], {'publish': publish}))
        stack.append(patch.object(Path, 'resolve', lambda path, strict=False: path))
        stack.append(patch.object(Path, 'is_dir', lambda path: path in (scratch, receipts)))
        stack.append(patch.object(Path, 'open', side_effect=AssertionError('runner must not write virtual paths')))
        try:
            for active in stack:
                active.__enter__()
            records.update(published=published, discarded=discarded, archive=archive, trace=trace)
            output = io.StringIO()
            with redirect_stdout(output), redirect_stderr(output):
                result = RUNNER['run'](args)
            records.update(result=result, output=output.getvalue())
            return result
        finally:
            for active in reversed(stack):
                active.__exit__(None, None, None)

    def test_success_publishes_trace_then_receipt_and_discards_owned_runtime(self):
        records = {}
        self.assertEqual(self.execute(records=records), 0)
        self.assertEqual([name for name, _ in records['published']],
                         [records['trace'].name, records['archive'].name])
        self.assertEqual(len(records['discarded']), 1)
        self.assertTrue(records['checked_inputs'])
        receipt = json.loads(records['published'][-1][1])
        self.assertEqual(receipt['status'], 'PASS')
        self.assertEqual(receipt['sha256']['ffd'], RUNNER['STOCK']['FFD_SHA256'])

    def test_trace_publication_failure_is_recorded_and_runtime_is_retained(self):
        records = {}
        result = self.execute(fail_publication='offline-contract-trace.json', records=records)
        self.assertEqual(result, 1)
        self.assertEqual(len(records['published']), 2)  # failed trace attempt, then failure receipt
        self.assertEqual(records['discarded'], [])
        receipt = json.loads(records['published'][-1][1])
        self.assertEqual(receipt['status'], 'FAIL')
        self.assertEqual(receipt['disposition'], 'retain')
        self.assertIn(records['trace'].name, receipt['publication_failures'])

    def test_receipt_publication_failure_does_not_discard_runtime(self):
        records = {}
        with self.assertRaisesRegex(OSError, 'synthetic publication failure'):
            self.execute(fail_publication='offline-contract.json', records=records)
        self.assertEqual([name for name, _ in records['published']],
                         [records['trace'].name, records['archive'].name])
        self.assertEqual(records['discarded'], [])

    def test_invalid_trace_is_archived_as_failure_then_runtime_is_discarded(self):
        records = {}
        invalid = trace_object()
        invalid['world_tick'] = 0
        self.assertEqual(self.execute(proof=invalid, records=records), 1)
        self.assertEqual([name for name, _ in records['published']],
                         [records['trace'].name, records['archive'].name])
        self.assertEqual(len(records['discarded']), 1)
        receipt = json.loads(records['published'][-1][1])
        self.assertEqual(receipt['status'], 'FAIL')
        self.assertEqual(receipt['disposition'], 'discard_after_receipt')
        self.assertIn('Wrong native world or incomplete trace', receipt['error'])

    def test_unconfirmed_child_exit_publishes_failure_but_retains_runtime(self):
        records = {}
        self.assertEqual(self.execute(exit_code=259, records=records), 1)
        self.assertEqual([name for name, _ in records['published']], [records['archive'].name])
        self.assertEqual(records['discarded'], [])
        receipt = json.loads(records['published'][0][1])
        self.assertFalse(receipt['child_exit_confirmed'])
        self.assertEqual(receipt['disposition'], 'retain')


if __name__ == '__main__':
    unittest.main()