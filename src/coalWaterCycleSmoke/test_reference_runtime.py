"""Mocked subprocesses test receipt/log durability. No Java process is launched."""

import contextlib
import io
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import cycle_protocol as P
import reference_runtime as R
from test_cycle_protocol import rows

HERE = Path(__file__).resolve().parent
CLI = runpy.run_path(str(HERE / 'run-cycle.py'))


class MockProcess:
    def __init__(self, exit_code=0, timeout=False):
        self.returncode = None
        self.exit_code = exit_code
        self.timeout = timeout
        self.killed = False

    def __enter__(self):
        return self

    def __exit__(self, *_):
        pass

    def wait(self, timeout=None):
        if self.timeout and not self.killed:
            raise subprocess.TimeoutExpired('mock GameTest', timeout)
        self.returncode = -9 if self.killed else self.exit_code
        return self.returncode

    def poll(self):
        return self.returncode

    def kill(self):
        self.killed = True


class ReferenceLogTestCase(unittest.TestCase):
    def setUp(self):
        # The caller may choose the water-cycle validation directory. Never choose system temp.
        tmp = tempfile.TemporaryDirectory(prefix='.water-cycle-unit-', dir=os.environ.get('RB_WATER_CYCLE_TEST_ROOT', HERE))
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name).resolve()
        self.scratch, self.receipts = self.base / 'run', self.base / 'receipts'
        self.scratch.mkdir()
        self.output = self.receipts / 'synthetic-reference.json'
        self.program, self.trace = CLI['PROGRAM'], CLI['TRACE']
        self.sha = CLI['SHA']
        self.inputs = dict(bundle_sha256=P.BUNDLE_SHA, inner_sha256=P.INNER_SHA, donor_sha256=P.DONOR,
                           fixture_sha256=self.sha(self.program), trace_source_sha256=self.sha(self.trace))

    def capture(self, java):
        with contextlib.redirect_stdout(io.StringIO()), patch.object(R, 'prepare_classpath', return_value=[]), \
                patch.object(R.subprocess, 'Popen', side_effect=[MockProcess(), java] if not callable(java) else java):
            return R.capture(self.base / 'bundle.jar', self.base / 'java.exe', self.program, self.trace,
                             self.scratch, self.receipts, self.output, self.inputs,
                             slot_tools=CLI['SLOT'], extract_verified=None, sha=self.sha,
                             publish_receipt=CLI['FORGE']['publish_receipt'])

    def proof(self):
        return json.loads(self.output.read_text(encoding='utf-8'))


class TestReferenceLog(ReferenceLogTestCase):
    def test_early_real_shape_root_line_published_even_when_not_in_tail(self):
        root = b'Caused by: java.lang.NullPointerException: pollinate goal not initialized\n'
        crash = b'GameTest crash report: ' + root

        def child(cmd, cwd, stdout, **_):
            if Path(cmd[0]).stem == 'javac':
                return MockProcess()
            stdout.write(root + b'shutdown noise\n' * 900)
            (cwd / 'logs').mkdir()
            (cwd / 'logs/latest.log').write_bytes(b'log4j ' + root)
            (cwd / 'crash-reports').mkdir()
            (cwd / 'crash-reports/crash-fixture.txt').write_bytes(crash)
            return MockProcess(1)

        self.assertEqual(self.capture(child), 1)
        proof = self.proof()
        self.assertFalse(proof['passed'])
        self.assertTrue(proof['child_exit_confirmed'])
        self.assertEqual(proof['exit_code'], 1)
        self.assertEqual(proof['failure_stage'], 'gametest')
        self.assertNotIn('NullPointerException', proof['log_tail'])
        saved = {name: Path(artifact['path']) for name, artifact in proof['diagnostics'].items()}
        self.assertIn(root, saved['console'].read_bytes())
        self.assertIn(root, saved['minecraft_latest'].read_bytes())
        self.assertEqual(crash, saved['crash_1'].read_bytes())
        self.assertEqual(self.sha(saved['console']), proof['log_sha256'])
        self.assertFalse((self.scratch / 'rb-active-instance').exists())

    def test_timeout_cleanup_waits_for_child_and_writes_failure_receipt(self):
        java = MockProcess(timeout=True)
        self.assertEqual(self.capture(java), 1)
        self.assertTrue(java.killed)
        proof = self.proof()
        self.assertTrue(proof['child_exit_confirmed'])
        self.assertIn('TimeoutExpired', proof['error'])
        self.assertTrue(Path(proof['diagnostics']['console']['path']).is_file())
        self.assertFalse((self.scratch / 'rb-active-instance').exists())

    def test_success_works_with_same_receipt_protocol(self):
        def child(cmd, **_):
            if Path(cmd[0]).stem == 'java':
                Path(cmd[-1]).write_text('\n'.join(rows('reference')) + '\n', encoding='utf-8')
            return MockProcess()

        self.assertEqual(self.capture(child), 0)
        proof = self.proof()
        self.assertEqual(proof['diagnostics'], {})
        self.assertEqual(len(P.verified_receipt(proof, 'reference')['ref']['breath']), 500)
        self.assertFalse((self.scratch / 'rb-active-instance').exists())


class TestExistingReferenceCache(ReferenceLogTestCase):
    def setUp(self):
        super().setUp()
        self.existing = self.base / 'cached'
        for name in ('modern', 'tmp', 'home', 'libs'):
            (self.existing / name).mkdir(parents=True)
        self.attempt = self.existing / 'modern' / self.output.stem
        self.inner = self.base / 'pinned-inner.jar'
        self.jar = self.existing / 'libs/pinned-lib.jar'
        self.inner.write_bytes(b'fake inner')
        self.jar.write_bytes(b'fake library')
        self.cp = os.pathsep.join(map(str, (self.inner, self.jar)))
        (self.existing / 'modern.cp').write_text(self.cp, encoding='utf-8')
        self.bundle = self.base / 'bundle.jar'
        with ZipFile(self.bundle, 'w') as zipped:
            zipped.writestr('META-INF/libraries.list', f'{self.sha(self.jar)}\tfake\tpath/{self.jar.name}\n')

    def capture_cached(self, child):
        with contextlib.redirect_stdout(io.StringIO()), patch.object(P, 'INNER_SHA', self.sha(self.inner)), \
                patch.object(R.subprocess, 'Popen', side_effect=child) as spawn:
            rc = R.capture_cached(self.bundle, self.base / 'java.exe', self.program, self.trace, self.existing,
                                  self.receipts, self.output, self.inputs, log_tail=CLI['SLOT']['log_tail'],
                                  sha=self.sha, publish_receipt=CLI['FORGE']['publish_receipt'])
        self.assertFalse((self.scratch / 'rb-active-instance').exists())
        return rc, spawn.call_count

    def test_reuses_verified_jars_and_keeps_success_frames_and_logs(self):
        def child(cmd, cwd, stdout, env, **_):
            self.assertEqual(cwd, self.attempt)
            self.assertEqual(cmd[cmd.index('-cp') + 1], str(self.attempt / 'classes') + os.pathsep + self.cp)
            self.assertEqual(env['TEMP'], str(self.existing / 'tmp'))
            self.assertEqual(env['USERPROFILE'], str(self.existing / 'home'))
            if Path(cmd[0]).stem == 'java':
                stdout.write(b'All 1 required tests passed :)\n')
                Path(cmd[-1]).write_text('\n'.join(rows('reference')) + '\n', encoding='utf-8')
            return MockProcess()

        self.assertEqual(self.capture_cached(child), (0, 2))
        proof = self.proof()
        self.assertEqual(proof['runtime'], dict(path=str(self.attempt), policy='retain'))
        self.assertEqual(len(P.verified_receipt(proof, 'reference')['ref']['breath']), 500)
        self.assertEqual(self.sha(Path(proof['witness_path'])), proof['witness_file_sha256'])
        self.assertIn(b'All 1 required tests passed', Path(proof['diagnostics']['console']['path']).read_bytes())
        self.assertEqual(list(self.existing.glob('**/*.jar')), [self.jar])
        with self.assertRaises(FileExistsError):
            self.capture_cached(AssertionError('Existing receipt must not start a child'))

    def test_cached_game_failure_before_fixture_callback_keeps_root(self):
        root = b'Caused by: java.lang.NullPointerException in Bee$1.tick: beePollinateGoal is null\n'

        def child(cmd, cwd, stdout, **_):
            if Path(cmd[0]).stem == 'javac':
                return MockProcess()
            stdout.write(root + b'shutdown noise\n' * 900)
            (cwd / 'crash-reports').mkdir()
            (cwd / 'crash-reports/crash-fixture.txt').write_bytes(root)
            return MockProcess(1)

        self.assertEqual(self.capture_cached(child), (1, 2))
        proof = self.proof()
        self.assertEqual(proof['failure_stage'], 'gametest')
        self.assertEqual(proof['exit_code'], 1)
        self.assertTrue(proof['child_exit_confirmed'])
        self.assertNotIn('NullPointerException', proof['log_tail'])
        self.assertIn(root, Path(proof['diagnostics']['console']['path']).read_bytes())
        self.assertEqual(root, Path(proof['diagnostics']['crash_1']['path']).read_bytes())

    def test_rejects_changed_cached_dependency_without_starting_jvm(self):
        self.jar.write_bytes(b'changed fake library')
        self.assertEqual(self.capture_cached(AssertionError('Bad cache must not start a child')), (1, 0))
        proof = self.proof()
        self.assertEqual(proof['failure_stage'], 'prepare')
        self.assertIn('Wrong cached library: pinned-lib.jar', proof['error'])
        self.assertFalse(proof['launch_attempted'])
        self.assertEqual(self.jar.read_bytes(), b'changed fake library')


if __name__ == '__main__':
    unittest.main()
