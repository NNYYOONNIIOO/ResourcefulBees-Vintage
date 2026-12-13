"""Offline protocol/lifecycle side evidence. Never launches Java or touches the real slot."""
import copy
import hashlib
import io
import json
import os
from pathlib import Path
import runpy
import struct
import subprocess
import tempfile
from types import SimpleNamespace
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch
from zipfile import ZipFile
import zlib

HERE = Path(__file__).resolve().parent
SCOPE = runpy.run_path(str(HERE / 'solidification_scope.py'))
RELEASE = runpy.run_path(str(HERE / 'run-release.py'))
STOCK = RELEASE['STOCK']


def report():
    return {'schema': SCOPE['SCHEMA'], 'status': 'PASS', 'rows': [
        {'case': case, 'before': copy.deepcopy(before), 'server': copy.deepcopy(after),
         'client': copy.deepcopy(after), 'window_id': 1 if i == 0 else 2,
         'elapsed_world_ticks': 6, 'tooltip': tooltip, 'screenshot': SCOPE['screenshot_name'](case)}
        for i, (case, before, after, tooltip) in enumerate(SCOPE['CASES'])]}


def png(width, height):
    def chunk(kind, payload):
        return (struct.pack('>I', len(payload)) + kind + payload +
                struct.pack('>I', zlib.crc32(kind + payload)))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 0, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(b'\x00' * ((width + 1) * height))) + chunk(b'IEND', b''))


class ProtocolTests(unittest.TestCase):
    def test_exact_rows_and_windows(self):
        SCOPE['validate_result'](report())
        for index, key, value in ((0, 'case', 'extra'), (0, 'elapsed_world_ticks', 5), (0, 'window_id', True),
                                  (1, 'window_id', 1), (3, 'window_id', 3), (0, 'tooltip', ''), (2, 'screenshot', '../a.png')):
            with self.subTest(index=index, key=key, value=value):
                result = report()
                result['rows'][index][key] = value
                with self.assertRaises(ValueError):
                    SCOPE['validate_result'](result)
        shorter = report()
        shorter['rows'].pop()
        with self.assertRaisesRegex(ValueError, 'four'):
            SCOPE['validate_result'](shorter)

    def test_typed_nbt_and_negative_controls_cannot_false_pass(self):
        for index, side, parent, key, value in (
                (0, 'client', 'output', 'damage', 0), (0, 'client', 'output', 'repair_cost', 0),
                (0, 'client', 'output', 'unbreakable', 1), (0, 'server', 'output', 'damage', 7.0),
                (1, 'before', 'output', 'repair_cost', 3), (1, 'server', None, 'honey_mb', 750),
                (2, 'before', 'output', 'count', 62), (3, 'server', None, 'honey_mb', 1000)):
            with self.subTest(index=index, side=side, key=key, value=value):
                result = report()
                target = result['rows'][index][side]
                (target[parent] if parent else target)[key] = value
                with self.assertRaisesRegex(ValueError, f'wrong {side}'):
                    SCOPE['validate_result'](result)

    def test_exit_requires_unique_matching_non_active_witness(self):
        self.assertEqual(0, SCOPE['exit_witness'](0, 'Private child PID: 1\r\nPrivate child exit: 0\r\n'))
        self.assertEqual(7, SCOPE['exit_witness'](7, 'Private child exit: 7\n'))
        for code, witness in ((0, None), (None, 'Private child exit: 0'), (259, 'Private child exit: 259'),
                              (0, 'Private child exit: 2'), (0, 'Private child exit: 0\nPrivate child exit: 0')):
            with self.subTest(code=code, witness=witness):
                self.assertIsNone(SCOPE['exit_witness'](code, witness))


class LifecycleTests(unittest.TestCase):
    def setUp(self):
        key = 'RB_VALIDATION_TMP'
        self.assertIn(key, os.environ, 'Point RB_VALIDATION_TMP at the existing work/forge-validation/tmp')
        parent = Path(os.environ[key]).resolve(strict=True)
        self.assertEqual(('forge-validation', 'tmp'), parent.parts[-2:])
        temp = tempfile.TemporaryDirectory(prefix='solidification-scope-test-', dir=parent)
        self.base = Path(temp.name).resolve(strict=True)
        self.assertEqual(parent, self.base.parent)
        self.addCleanup(temp.cleanup)
        root = self.base / 'forge-validation'
        self.scratch = root / 'run'
        self.scratch.mkdir(parents=True)
        self.receipts = root / 'receipts'
        self.receipts.mkdir()
        self.receipt = self.receipts / 'solidification-test.json'
        self.slot = self.scratch / 'rb-active-instance'
        self.args = SimpleNamespace(scratch=self.scratch, receipt_name=self.receipt.name, scale=2, long_name=False)

    def runtime(self, launch=None, check_inputs=None):
        with redirect_stdout(io.StringIO()):
            return SCOPE['run'](self.args, STOCK, check_inputs or (lambda _: ((), {'port.jar': 'candidate'})),
                                launch or self.fake_client)

    def fake_client(self, args, root, inputs, hashes, proof, *, code=0, witness=True, manifest=True, images=True):
        self.assertEqual(self.slot, root)
        self.assertTrue(root.is_dir())
        proof['launch_attempted'] = True
        if witness:
            (root / 'desktop.txt').write_text(f'Private child PID: 3\nPrivate child exit: {code}\n', encoding='utf-8')
        profile = root / 'client'
        world = profile / 'saves' / SCOPE['WORLD']
        world.mkdir(parents=True)
        (world / 'level.dat').write_bytes(b'not an Anvil-world witness; test stub')
        if manifest:
            result = report() if manifest is True else manifest
            (profile / SCOPE['RESULT']).write_text(json.dumps(result), encoding='utf-8')
        if images:
            shots = profile / 'screenshots'
            shots.mkdir()
            for name, *_ in SCOPE['CASES']:
                (shots / SCOPE['screenshot_name'](name)).write_bytes(png(*SCOPE['DISPLAY']))
        return code

    def evidence(self):
        return json.loads(self.receipt.read_text(encoding='utf-8'))

    def test_exact_pass_published_before_reclaim(self):
        slot_api = SCOPE['SLOT']
        discard = slot_api['discard_runtime']

        def after_receipt(*args):
            self.assertTrue(self.evidence()['passed'])
            self.assertEqual(4, len(self.evidence()['screenshots']))
            discard(*args)

        with patch.dict(slot_api, discard_runtime=after_receipt):
            self.assertEqual(0, self.runtime())
        self.assertFalse(self.slot.exists())
        proof = self.evidence()
        self.assertEqual((0, 0), (proof['launcher_exit'], proof['jvm_exit']))
        self.assertEqual(9983436, proof['ffd_file'])
        self.assertEqual({'port.jar': 'candidate'}, proof['input_sha256'])
        for name, digest in proof['screenshots'].items():
            self.assertEqual(STOCK['sha'](Path(proof['screenshot_directory']) / name, 'sha256'), digest)

    def test_probe_fail_can_preserve_diagnostic_images_without_marking_pass(self):
        bad = report()
        bad.update(status='FAIL', error='tool: wrong tooltip')
        self.assertEqual(1, self.runtime(lambda *args: self.fake_client(*args, manifest=bad)))
        self.assertIn('wrong tooltip', self.evidence()['error'])
        self.assertEqual(4, len(self.evidence()['screenshots']))
        self.assertFalse(self.slot.exists())

    def test_wrong_or_missing_png_fails_at_jvm_zero(self):
        def launch(*args):
            code = self.fake_client(*args)
            image = args[1] / 'client' / 'screenshots' / SCOPE['screenshot_name']('tool')
            image.write_bytes(png(800, 600))
            return code
        self.assertEqual(1, self.runtime(launch))
        self.assertIn('PNG header/display', self.evidence()['error'])
        self.assertEqual(3, len(self.evidence()['screenshots']))

    def test_nonzero_jvm_cannot_pass_with_complete_probe(self):
        self.assertEqual(1, self.runtime(lambda *args: self.fake_client(*args, code=17)))
        self.assertEqual(17, self.evidence()['jvm_exit'])
        self.assertFalse(self.slot.exists())

    def test_missing_probe_fails_even_with_zero_exit_and_screenshots(self):
        self.assertEqual(1, self.runtime(lambda *args: self.fake_client(*args, manifest=False)))
        self.assertIn(SCOPE['RESULT'], self.evidence()['error'])
        self.assertFalse(self.slot.exists())

    def test_unconfirmed_client_retains_slot_without_collecting(self):
        self.assertEqual(1, self.runtime(lambda *args: self.fake_client(*args, witness=False)))
        self.assertIsNone(self.evidence()['in_game'])
        self.assertEqual({}, self.evidence()['screenshots'])
        self.assertTrue(self.slot.is_dir())

    def test_launcher_timeout_retains_slot(self):
        def launch(args, root, inputs, hashes, proof):
            proof['launch_attempted'] = True
            raise subprocess.TimeoutExpired('mock desktop', 480)
        self.assertEqual(1, self.runtime(launch))
        self.assertIn('TimeoutExpired', self.evidence()['error'])
        self.assertTrue(self.slot.is_dir())

    def test_staging_failure_does_not_leave_the_slot_busy(self):
        def launch(*args):
            raise ValueError('unavailable cached input')
        self.assertEqual(1, self.runtime(launch))
        self.assertIn('unavailable cached input', self.evidence()['error'])
        self.assertFalse(self.slot.exists())

    def test_failed_publication_retains_a_launched_slot(self):
        module = SCOPE['run'].__globals__
        with patch.dict(module, publish=lambda *args: self.fail_publication()):
            with self.assertRaisesRegex(OSError, 'mock receipt I/O error'):
                self.runtime()
        self.assertTrue(self.slot.is_dir())
        self.assertFalse(self.receipt.exists())

    @staticmethod
    def fail_publication():
        raise OSError('mock receipt I/O error')

    def test_busy_slot_and_duplicate_receipt_are_not_overwritten(self):
        self.receipt.write_text('keep', encoding='utf-8')
        with self.assertRaisesRegex(FileExistsError, 'Receipt'):
            self.runtime(check_inputs=lambda _: self.fail('receipt check must precede input staging'))
        self.assertEqual('keep', self.receipt.read_text(encoding='utf-8'))
        self.receipt.unlink()
        self.slot.mkdir()
        with self.assertRaisesRegex(FileExistsError, 'already exists'):
            self.runtime(lambda *args: self.fail('must not launch into occupied slot'))
        self.assertTrue(self.slot.is_dir())

    def test_check_inputs_rejects_stale_scope_and_unverified_ffd(self):
        paths = {name: self.base / name for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher')}
        for path in paths.values():
            path.touch()
        package = RELEASE['CLIENT_PACKAGE']
        with ZipFile(paths['port_jar'], 'w') as port:
            port.writestr(package + 'GuiHoneyPot.class', b'func_73863_a')
            port.writestr(package + 'SingleTankGui.class', b'placeholder')

        def write_probe(scoped):
            with ZipFile(paths['probe_jar'], 'w') as probe:
                probe.writestr(package + 'MachineTankGuiProbe.class', b'func_71410_x rb.machineTankGui.solidificationComponents')
                if scoped:
                    probe.writestr(package + 'SolidificationComponentsProbe.class', b'func_71410_x')

        def input_hash(path, algorithm):
            return expected.get(path, hashlib.sha256(path.read_bytes()).hexdigest())

        expected = {paths['installer']: RELEASE['FORGE_SHA256'], paths['ffd_jar']: STOCK['FFD_SHA256']}
        args = SimpleNamespace(scope=SCOPE['SCOPE'], **paths)
        with patch.dict(STOCK, sha=input_hash):
            write_probe(False)
            with self.assertRaisesRegex(ValueError, 'Missing SRG solidification scope'):
                RELEASE['check_inputs'](args)
            write_probe(True)
            RELEASE['check_inputs'](args)
            expected[paths['ffd_jar']] = 'unverified-file'
            with self.assertRaisesRegex(ValueError, 'official FFD 9983436'):
                RELEASE['check_inputs'](args)

    def test_scoped_launcher_uses_marker_and_reserved_temp_not_legacy_flags(self):
        root = self.base / 'mock-stage'
        root.mkdir()
        self.args.scope = SCOPE['SCOPE']
        fake_path = self.base / 'input.jar'
        fake_path.write_bytes(b'candidate')
        settings = {'stage': lambda path, *args, **kw: path,
                    'organize': lambda *args: ([fake_path], root, root, '1.12', {'mainClass': 'Launch', 'id': 'fixture'})}
        calls = []

        def stub(command, **kwargs):
            calls.append((command, kwargs))
            return SimpleNamespace(returncode=0, stderr=b'version "1.8.0"')

        proof = {}
        with patch.dict(STOCK, **settings), patch.object(subprocess, 'run', side_effect=stub):
            self.assertEqual(0, RELEASE['launch'](self.args, root, (fake_path,) * 7,
                                                 {str(fake_path): STOCK['sha'](fake_path, 'sha256')}, proof))
        self.assertTrue(proof['launch_attempted'])
        self.assertEqual([20, 480], [call[1]['timeout'] for call in calls])
        self.assertEqual(str(root / 'tmp'), calls[0][1]['env']['TEMP'])
        self.assertTrue((root / 'client' / SCOPE['MARKER']).exists())
        spec = json.loads((root / 'spec.json').read_text(encoding='utf-8'))
        self.assertIn('-Drb.machineTankGui.solidificationComponents=true', spec['args'])
        self.assertNotIn('-Drb.machineTankGui.scale=2', spec['args'])
        self.assertEqual(str(root / 'tmp'), spec['environment']['TMPDIR'])


if __name__ == '__main__':
    unittest.main()
