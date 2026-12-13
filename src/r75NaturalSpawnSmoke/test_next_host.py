"""Shared-host control tests. Fake child handles and fixtures; no game, slot or archive is opened."""

from pathlib import Path
from types import SimpleNamespace
import subprocess
import unittest
from unittest.mock import MagicMock, Mock, patch

import contract as C
import next_host as H
from test_next_frame import FRAME, PINS, REG_SHA, Fixture, req


class HostTests(unittest.TestCase):
    def test_bootstrap_followup_cannot_claim_from_the_old_directory(self):
        name = 'bootstrap-followup'
        frame = H.N.frozen_frame(name)
        digest = C.sha(C.encode(H.N.registration(PINS, name)))
        request = H.N.request(frame, digest, PINS, 's01-forge')
        self.assertEqual(H.archive_for_frame('next'), H.ARCHIVE)
        self.assertEqual(H.archive_for_frame(name), H.FOLLOWUP_ARCHIVE)
        self.assertNotEqual(H.FOLLOWUP_ARCHIVE, H.ARCHIVE)
        with patch.object(H.slots, 'reserve_runtime') as reserve:
            with self.assertRaisesRegex(C.ContractError, 'Wrong canonical registration path'):
                H.run_lane(None, None, frame, digest, PINS, request, H.ARCHIVE / 'registration.json')
            reserve.assert_not_called()

    def test_r85_cannot_claim_from_either_prior_archive(self):
        name = H.N.R85_FRAME
        frame = H.N.frozen_frame(name)
        digest = C.sha(C.encode(H.N.registration(PINS, name)))
        request = H.N.request(frame, digest, PINS, 's01-forge')
        self.assertEqual(H.archive_for_frame(name), H.VALIDATION / 'receipts' / 'r85-natural-spread')
        self.assertEqual(len({H.archive_for_frame(key) for key in H.N.FRAME_IDS}), 3)
        with patch.object(H.slots, 'reserve_runtime') as reserve:
            for wrong in (H.ARCHIVE, H.FOLLOWUP_ARCHIVE):
                with self.subTest(wrong=wrong), self.assertRaisesRegex(C.ContractError, 'Wrong canonical registration path'):
                    H.run_lane(None, None, frame, digest, PINS, request, wrong / 'registration.json')
            reserve.assert_not_called()

    def test_may_only_claim_the_next_lane(self):
        root = H.ARCHIVE
        with patch.object(H.N, 'archive_reader', return_value=lambda lane: None), patch.object(H, 'absent', return_value=True):
            self.assertEqual([], H.history(root, FRAME, REG_SHA, PINS, 's01-forge'))
            with self.assertRaisesRegex(C.ContractError, 'Wait for the earlier lane'):
                H.history(root, FRAME, REG_SHA, PINS, 's01-reference')
        with patch.object(H.N, 'archive_reader', return_value=lambda lane: None), patch.object(H, 'absent', return_value=False):
            with self.assertRaisesRegex(C.ContractError, 'already claimed'):
                H.history(root, FRAME, REG_SHA, PINS, 's01-forge')

    def test_predecessor_requires_common_pass_and_host_audit(self):
        fixture = Fixture('s01-forge', 1)
        with patch.object(H.N, 'archive_reader', return_value=lambda lane: fixture.evidence()), \
                patch.object(H, 'absent', return_value=True), patch.object(H, 'check_archive_host') as audit:
            rows = H.history(H.ARCHIVE, FRAME, REG_SHA, PINS, 's01-reference')
            self.assertEqual([r['status'] for r in rows], ['ANCHOR_READY'])
            audit.assert_called_once()
            fixture.receipt.update(status='FAILED', error='example')
            with self.assertRaisesRegex(C.ContractError, 'previous attempt failed'):
                H.history(H.ARCHIVE, FRAME, REG_SHA, PINS, 's01-reference')

    def test_predecessor_has_same_monotonic_time_and_distinct_id(self):
        first, second = Fixture('s01-forge', 1), Fixture('s01-reference', 1)
        second.receipt.update(start_ms=first.receipt['stop_ms'] - 1)
        ledger = {f.request['lane']: f.evidence() for f in (first, second)}
        with patch.object(H.N, 'archive_reader', return_value=ledger.get), patch.object(H, 'absent', return_value=True), \
                patch.object(H, 'check_archive_host'):
            with self.assertRaisesRegex(C.ContractError, 'overlapped time'):
                H.history(H.ARCHIVE, FRAME, REG_SHA, PINS, 's02-reference')

    def test_wait_and_poll_record_the_direct_child(self):
        child = SimpleNamespace(pid=333, wait=Mock(return_value=0), poll=Mock(return_value=0), kill=Mock())
        adapter = SimpleNamespace(spawn=Mock(return_value=child))
        state = dict(start_ms=0, stop_ms=None, pid=None, exit=None, forced=False, launch_called=False)
        staged = {'log': Path('mock-only.log')}
        with patch.object(Path, 'open', return_value=MagicMock()), patch.object(H.os, 'fsync'), \
                patch.object(H, 'now_ns', side_effect=[1_000_000_000, 1_010_000_000, 1_020_000_000]):
            H.run_child(staged, state, adapter, 300_000)
        self.assertEqual((state['pid'], state['exit'], state['start_ms'], state['stop_ms']), (333, 0, 1000, 1020))
        self.assertTrue(state['launch_called'])
        self.assertFalse(state['forced'])
        child.wait.assert_called_once_with(timeout=299.99)
        child.kill.assert_not_called()

    def test_timeout_even_if_late_exit_zero_is_not_normal(self):
        child = SimpleNamespace(pid=333, wait=Mock(side_effect=[subprocess.TimeoutExpired('fake', 1), 0]),
                                poll=Mock(side_effect=[None, 0]), kill=Mock())
        adapter = SimpleNamespace(spawn=Mock(return_value=child))
        state = dict(start_ms=0, stop_ms=None, pid=None, exit=None, forced=False, fresh=False, launch_called=False)
        with patch.object(Path, 'open', return_value=MagicMock()), patch.object(H.os, 'fsync'), \
                patch.object(H, 'now_ns', side_effect=[1_000_000_000, 1_000_000_001, 2_000_100_000]):
            with self.assertRaises(subprocess.TimeoutExpired):
                H.run_child({'log': Path('mock-only.log')}, state, adapter, 1000)
        child.kill.assert_called_once()
        request = req()
        run_id = Fixture('s01-forge', 1).receipt['run_id']
        receipt = H.record(request, C.sha(C.encode(request)), run_id, state, {}, 'timeout')
        self.assertIn(b'"normal_exit": false', receipt)
        self.assertEqual(H.N.replay_lane(request, receipt, None)['status'], 'FAILED')

    def test_no_symlink_escape_or_extra_file_override(self):
        slot = H.SCRATCH / H.slots.SLOT
        for path in (slot, slot / '..' / 'other', H.ARCHIVE / 'unsafe.log'):
            with self.assertRaisesRegex(C.ContractError, 'inside the one slot'):
                H.local_child(slot, path, missing=True)
        for name in ('request.json', 'receipt.json', 'jvm.log', '../unsafe.json', 'a/b.json'):
            with self.assertRaisesRegex(C.ContractError, 'Invalid side-specific'):
                H.check_extra_name(name)
        H.check_extra_name('native-boundary.json')


if __name__ == '__main__':
    unittest.main()
