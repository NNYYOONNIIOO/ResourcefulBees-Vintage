"""Offline only: Python stand-ins, never Gradle, Forge, or the shared runtime slot."""

from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import shutil
import sys
from tempfile import mkdtemp
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import run as runner


JOBS = r'''
from pathlib import Path
import subprocess, sys, time
work, state, role, mode = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3], sys.argv[4]
print(f'offline stand-in: {role} {mode}', flush=True)
if mode == 'early':
    sys.exit(42)
if mode == 'no-ready':
    time.sleep(60)
    sys.exit(0)
if mode == 'hung':
    # Exit the launcher normally while a grandchild still holds inherited output.
    child = subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(60)'])
    print(f'inherited job descendant: {child.pid}', flush=True)
    time.sleep(0.1)
    sys.exit(0)
state.mkdir(parents=True, exist_ok=True)
def mark(name, text):
    p = state / name
    tmp = p.with_suffix('.tmp')
    tmp.write_text(text, encoding='utf-8')
    tmp.replace(p)
staged = work / 'run' / role / 'mods/farmers-future-delight-9983436-dev.jar'
staged.parent.mkdir(parents=True, exist_ok=True)
staged.write_bytes(b'test mapped artifact' if mode != 'wrong-ffd' else b'unmatched mapped artifact')
if role == 'server':
    mark('server-ready.txt', '25567\n1234@offline-test\n')
    while not (state / 'client-result.txt').exists():
        time.sleep(0.02)
mark(f'{role}-result.txt', 'PASS\n')
'''


class DedicatedRunnerTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(mkdtemp(prefix='dedicated-orchestration-unit-', dir=TEST_TMP))
        self.assertEqual(self.root.parent, TEST_TMP)
        self.addCleanup(self.clean)
        (self.root / 'run').mkdir()
        (self.root / 'receipts').mkdir()
        self.layout = runner.Layout(self.root)

    def clean(self):
        self.assertEqual(runner.plain(self.root, directory=True).parent, TEST_TMP)
        shutil.rmtree(self.root)

    def prepare_offline(self):
        eula = self.layout.prepare()
        self.assertFalse(eula.exists())
        # Only a fixture in an isolated unit-test directory; never touches the actual slot.
        data = b'# Offline test fixture only\r\neula=true\r\n'
        eula.write_bytes(data)
        return eula, data

    def test_prepare_refuses_occupied_slot_and_fresh_auth_is_required(self):
        eula = self.layout.prepare()
        with self.assertRaises(FileExistsError):
            self.layout.prepare()
        with self.assertRaisesRegex(ValueError, 'record missing'):
            self.layout.authorize(eula)
        self.assertFalse(eula.exists())
        data = b'eula=false\n'
        eula.write_bytes(data)
        with self.assertRaisesRegex(ValueError, 'operator-recorded'):
            self.layout.authorize(eula)
        self.assertEqual(eula.read_bytes(), data)
        with self.assertRaisesRegex(ValueError, 'in-place'):
            self.layout.authorize(eula.with_name('another-eula.txt'))
        with self.assertRaisesRegex(ValueError, 'in-place'):
            self.layout.authorize(Path('eula.txt'))
        eula.write_bytes(b'eula=true\neula=false\n')
        with self.assertRaisesRegex(ValueError, 'operator-recorded'):
            self.layout.authorize(eula)

    def test_already_used_slot_is_not_replayed(self):
        eula, _ = self.prepare_offline()
        self.layout.state.mkdir()
        (self.layout.state / 'server-ready.txt').write_text('25567\nstale')
        with self.assertRaisesRegex(ValueError, 'Not a fresh'):
            self.layout.authorize(eula)

    def test_dry_run_offline_outputs_plan_only_and_does_not_write(self):
        eula, original = self.prepare_offline()
        java_home = self.root / 'java 8'
        (java_home / 'bin').mkdir(parents=True)
        (java_home / 'bin/java.exe').touch()
        (java_home / 'release').write_text('JAVA_VERSION="1.8.0_202"\n')
        home = self.root / 'gradle'
        launcher = home / 'wrapper/dists/gradle-4.9-bin/cache/gradle-4.9/lib/gradle-launcher-4.9.jar'
        launcher.parent.mkdir(parents=True)
        launcher.touch()
        origin = self.root / 'inputs/maven' / runner.FFD_COORD
        origin.parent.mkdir(parents=True)
        origin.write_bytes(b'mock official input')
        (self.root / 'use-verified-ffd.init.gradle').touch()
        before = sorted(self.root.rglob('*'))
        args = ['run.py', '--validation-root', str(self.root), 'run', '--authorized-eula', str(eula),
                '--receipt-name', 'dedicated-offline.json', '--dry-run', '--java-home', str(java_home),
                '--gradle-home', str(home)]
        out = io.StringIO()
        with (patch.object(sys, 'argv', args), patch.object(runner, 'FFD_SHA', runner.sha(origin)),
              patch.object(runner, 'WindowsJob', side_effect=AssertionError('no launch allowed')), redirect_stdout(out)):
            self.assertEqual(runner.main(), 0)
        result = json.loads(out.getvalue())
        self.assertEqual(result['status'], 'PLAN_ONLY')
        self.assertFalse(result['stock_srg_acceptance'])
        for role in runner.ROLES:
            command = result['commands'][role]
            self.assertIn('--offline', command)
            self.assertIn(f'-PportWorkDir={self.layout.work(role)}', command)
            self.assertIn(str(self.layout.work(role) / 'project-cache'), command)
        self.assertIn(f'-PdedicatedSmokeAuthorizedEula={eula}', result['commands']['server'])
        self.assertNotIn(f'-PdedicatedSmokeAuthorizedEula={eula}', result['commands']['client'])
        self.assertEqual(sorted(self.root.rglob('*')), before)
        self.assertEqual(eula.read_bytes(), original)

    def test_deadline_and_bad_ready_refuse_guest(self):
        state = self.layout.state
        state.mkdir(parents=True)
        running = SimpleNamespace(poll=lambda: None)
        # A controllable clock makes both deadline checks immediate.
        now = 0

        def tick():
            return now

        def sleep(delay):
            nonlocal now
            now += delay

        with self.assertRaisesRegex(TimeoutError, 'guest not started'):
            runner.await_ready(running, state, 25567, 0.3, tick, sleep)
        self.assertEqual(now, 0.3)
        (state / 'server-ready.txt').write_text('25566\n1234@test')
        with self.assertRaisesRegex(ValueError, 'wrong port'):
            runner.await_ready(running, state, 25567, 1, tick, sleep)
        (state / 'server-ready.txt').write_text('25567\n1234@test')
        with self.assertRaisesRegex(ValueError, 'exited before readiness'):
            runner.await_ready(SimpleNamespace(poll=lambda: 0), state, 25567, 1, tick, sleep)

    def test_exit_gates_require_both_markers_and_drained_job(self):
        state = self.layout.state
        state.mkdir(parents=True)
        exit_codes = {'server': 0, 'client': 0}
        children = {role: SimpleNamespace(poll=lambda role=role: exit_codes[role]) for role in runner.ROLES}
        (state / 'server-result.txt').write_text('PASS\n')
        job = SimpleNamespace(active=lambda: 1)
        with self.assertRaisesRegex(ValueError, 'client Gradle exited 0 without a PASS'):
            runner.await_exit(children, state, job, 1, tick=lambda: 0)
        (state / 'client-result.txt').write_text('PASS\n')
        exit_codes['server'] = 9
        with self.assertRaisesRegex(ValueError, 'server Gradle exited 9'):
            runner.await_exit(children, state, job, 1, tick=lambda: 0)
        exit_codes['server'] = 0
        clock = iter([0, 1, 2])
        with self.assertRaisesRegex(TimeoutError, 'job to exit'):
            runner.await_exit(children, state, job, 2, tick=lambda: next(clock), sleep=lambda _: None)
        (state / 'client-result.txt').write_text('FAIL: synthetic failure\n')
        exit_codes['client'] = None
        with self.assertRaisesRegex(ValueError, 'synthetic failure'):
            runner.await_exit(children, state, job, 1, tick=lambda: 0)

    def stand_ins(self, server_mode, client_mode, ready_seconds=10):
        eula, original = self.prepare_offline()
        receipt = self.root / 'receipts/dedicated-offline.json'
        logs = {role: receipt.with_suffix(f'.{role}.log') for role in runner.ROLES}
        commands = {role: [sys.executable, '-B', '-c', JOBS, str(self.layout.work(role)),
                           str(self.layout.state), role, mode]
                    for role, mode in zip(runner.ROLES, (server_mode, client_mode))}
        args = SimpleNamespace(port=25567, ready_seconds=ready_seconds, session_seconds=10)
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            code = runner.execute(self.layout, args, (original, commands, self.root, self.root), receipt, logs)
        result = json.loads(receipt.read_text(encoding='utf-8'))
        self.assertEqual(eula.read_bytes(), original)
        self.assertTrue(result['operator_eula']['unchanged'])
        self.assertTrue(result['all_children_exited'])
        self.assertEqual(result['acceptance'], 'forgegradle-dev-mapped')
        self.assertFalse(result['stock_srg_acceptance'])
        for role, path in logs.items():
            if path.exists():
                self.assertEqual(runner.sha(path), result[role]['console']['sha256'])
        return code, result, logs

    @unittest.skipUnless(os.name == 'nt', 'Windows job')
    def test_real_offline_process_pair_has_receipt(self):
        code, result, _ = self.stand_ins('normal', 'normal')
        self.assertEqual(code, 0, result)
        self.assertTrue(result['standard_dedicated_tcp'])  # Tests the gate, not a real TCP login.
        self.assertEqual(result['ready']['server_jvm'], '1234@offline-test')
        self.assertEqual({result[role]['exit_code'] for role in runner.ROLES}, {0})
        self.assertEqual(len(set(result['ffd']['staged_mapped_sha256'].values())), 1)

    @unittest.skipUnless(os.name == 'nt', 'Windows job')
    def test_wrong_mapped_pin_fails_despite_passes_and_zero_exits(self):
        code, result, _ = self.stand_ins('normal', 'wrong-ffd')
        self.assertEqual(code, 1)
        self.assertFalse(result['standard_dedicated_tcp'])
        self.assertIn('matching staged mapped FFD', result['errors'][0])
        for role in runner.ROLES:
            self.assertEqual(result[role]['exit_code'], 0)
            self.assertEqual(result[role]['result'], 'PASS')

    @unittest.skipUnless(os.name == 'nt', 'Windows job')
    def test_failed_server_preserves_logs_and_never_launches_client(self):
        code, result, logs = self.stand_ins('early', 'normal')
        self.assertEqual(code, 1)
        self.assertEqual(result['status'], 'FAIL')
        self.assertEqual(result['server']['exit_code'], 42)
        self.assertIsNone(result['client']['launcher_pid'])
        self.assertIn('guest not started', result['errors'][0])
        self.assertFalse(logs['client'].exists())

    @unittest.skipUnless(os.name == 'nt', 'Windows job')
    def test_readiness_timeout_kills_only_the_offline_process_job(self):
        code, result, logs = self.stand_ins('no-ready', 'normal', ready_seconds=1)
        self.assertEqual(code, 1)
        self.assertEqual(result['server']['exit_code'], 124)
        self.assertIsNone(result['client']['launcher_pid'])
        self.assertIn('Timed out waiting for server-ready.txt', result['errors'][0])
        self.assertFalse(logs['client'].exists())

    @unittest.skipUnless(os.name == 'nt', 'Windows job')
    def test_exited_wrapper_does_not_abandon_descendant(self):
        log = self.root / 'job.log'
        job = runner.WindowsJob()
        try:
            child = job.start([sys.executable, '-B', '-c', JOBS, str(self.root), str(self.root), 'server', 'hung'],
                              self.root, runner.environment(self.root, self.root, self.root), log)
            self.assertEqual(child.wait(timeout=10), 0)
            self.assertGreater(job.active(), 0)
            job.stop()
            self.assertEqual(job.active(), 0)
            self.assertIn('inherited job descendant', log.read_text(encoding='utf-8'))
        finally:
            job.close()


if __name__ == '__main__':
    TEST_TMP = Path(sys.argv.pop(1)).resolve(strict=True)
    if TEST_TMP.name != 'tmp' or TEST_TMP.parent.name != 'forge-validation':
        raise SystemExit('Pass the existing work/forge-validation/tmp directory for offline test files')
    unittest.main()
