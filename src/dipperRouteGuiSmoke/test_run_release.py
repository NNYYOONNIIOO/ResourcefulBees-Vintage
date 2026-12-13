"""Pure evidence and launcher-lifecycle tests: no child, files, Gradle, or slot."""
import argparse
from contextlib import redirect_stderr, redirect_stdout
from io import BytesIO, StringIO
import os
from pathlib import Path
import runpy
import subprocess
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = '0f' * 16
# Independent fixed sample, not generated from the runner's checkpoint list.
ROWS = (
    'pending_drawn\t30\t2\t1\t0\t13\t0\trendered_routes\n'
    'preselected\t34\t2\t1\t1\t13\t0\tedit_source_selected\n'
    'rejected\t36\t2\t1\t1\t13\t0\tedit_endpoint_rejected\n'
    'old_trip_completed\t60\t3\t0\t1\t0\t13\told_receiver_delivered\n'
    'retry_sent\t60\t3\t0\t1\t0\t13\tclient_right_click\n'
    'retry_applied\t76\t5\t0\t0\t0\t13\tedit_endpoint_queued\n'
)
TRACE = (f'rb-dipper-pending-retry-actions-v1\t{NONCE}\t00000000-0000-00d1-0000-000000000001\n' + ROWS).encode('ascii')
WITNESS = 'Private child PID: 555\nPrivate child exit: 0\n'


def memzip(entries):
    stream = BytesIO()
    with ZipFile(stream, 'w') as jar:
        for name, value in entries.items():
            jar.writestr(name, value)
    return stream


class EvidenceTest(unittest.TestCase):
    def test_full_bound_trace(self):
        self.assertEqual({'rows': 6, 'first_tick': 30, 'final_tick': 76, 'queued_revision': 2},
                         RUN['validate_trace'](TRACE, NONCE))

    def test_other_run_other_route_or_legacy_output_not_accepted(self):
        for raw, nonce in ((TRACE, 'ab' * 16), (TRACE.replace(b'00d1', b'0001'), NONCE),
                           (b'PASS geometry; focus; gap/edge; Escape\n', NONCE)):
            with self.subTest(raw=raw[:48], nonce=nonce), self.assertRaises(ValueError):
                RUN['validate_trace'](raw, nonce)

    def test_refusal_must_preserve_marker_revision_and_live_cargo(self):
        for prefix in (b'rejected\t36\t2\t1\t0\t13', b'rejected\t36\t3\t1\t1\t13', b'rejected\t36\t2\t1\t1\t0'):
            raw = TRACE.replace(b'rejected\t36\t2\t1\t1\t13', prefix)
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                RUN['validate_trace'](raw, NONCE)

    def test_old_receiver_dose_and_fresh_tick_required(self):
        for old, new in ((b'0\t13\told_receiver', b'0\t0\told_receiver'),
                         (b'completed\t60', b'completed\t36'), (b'retry_sent\t60', b'retry_sent\t61')):
            with self.subTest(new=new), self.assertRaises(ValueError):
                RUN['validate_trace'](TRACE.replace(old, new), NONCE)

    def test_retry_requires_one_queue_one_apply_and_no_second_selection(self):
        for old, new in ((b'applied\t76\t5', b'applied\t76\t6'),
                         (b'5\t0\t0\t0\t13\tedit_endpoint_queued', b'5\t0\t1\t0\t13\tedit_endpoint_queued'),
                         (b'applied\t76', b'applied\t61'), (b'client_right_click', b'direct_server_call')):
            with self.subTest(new=new), self.assertRaises(ValueError):
                RUN['validate_trace'](TRACE.replace(old, new), NONCE)

    def test_truncated_duplicated_or_overlong_trace(self):
        for raw in (TRACE[:-1], TRACE + TRACE, b'X' * 5000 + b'\n'):
            with self.assertRaises(ValueError):
                RUN['validate_trace'](raw, NONCE)

    def test_witness_requires_real_exit_not_a_matching_log_tail_fragment(self):
        self.assertTrue(RUN['child_exit_confirmed'](0, WITNESS))
        self.assertTrue(RUN['child_exit_confirmed'](124, WITNESS.replace('exit: 0', 'exit: 124')))
        for code, text in ((259, WITNESS.replace('exit: 0', 'exit: 259')), (None, WITNESS), (1, WITNESS),
                           (0, 'Private child exit: 0\n'), (0, WITNESS + 'Private child exit: 0\n')):
            with self.subTest(code=code, text=text):
                self.assertFalse(RUN['child_exit_confirmed'](code, text))

    def test_srg_probe_and_release_separation(self):
        gui = 'com/teamresourceful/resourcefulbees/client/GuiColonyController.class'
        probe_class = RUN['PROBE'] + '.class'
        port = {gui: b'func_73864_a'}
        probe = {RUN['BOOTSTRAP']: b'bootstrap', probe_class: b'func_71371_a func_73864_a func_187099_a ' + RUN['SCHEMA'].encode()}
        RUN['check_srg'](memzip(port), memzip(probe))
        for release, fixture in ((port, {RUN['BOOTSTRAP']: b'old_only'}), (port, dict(probe, **{probe_class: b'MCP only'})),
                                 (dict(port, **{probe_class: b'leaked'}), probe), ({gui: b'mouseClicked'}, probe)):
            with self.assertRaises(ValueError):
                RUN['check_srg'](memzip(release), memzip(fixture))

    def test_receipt_name_validation(self):
        self.assertEqual('dipper-pending-ffd171-first.json', RUN['receipt_name']('dipper-pending-ffd171-first.json'))
        for name in ('../other.json', 'dir\\other.json', 'A:other.json', 'missing.txt'):
            with self.assertRaises(argparse.ArgumentTypeError):
                RUN['receipt_name'](name)


@unittest.skipUnless(os.name == 'nt', 'exercise the Windows-only launcher control flow with mocks')
class LeaseTest(unittest.TestCase):
    def execute(self, *, exit_code=0, witness=WITNESS, collide=False, fail_publish=False, timeout=False, wrong_scratch=False, busy=False):
        scratch = Path('D:/mock-only-dipper-slot/run')
        root = scratch / 'rb-active-instance'
        receipts = scratch.with_name('receipts')
        args = SimpleNamespace(scratch=(Path('D:/not-the-shared-slot') if wrong_scratch else scratch), receipt_name='test.json')
        events = []

        def reserve(path):
            self.assertEqual(scratch, path)
            events.append('reserve')
            if busy:
                raise FileExistsError('busy')
            return root, 'identity'

        def discard(path, runtime, identity):
            self.assertEqual((scratch, root, 'identity'), (path, runtime, identity))
            events.append('discard')

        def launch(path, _, proof):
            self.assertEqual(root, path)
            events.append('launch')
            proof['launch_attempted'] = True
            if timeout:
                raise subprocess.TimeoutExpired('subprocess replaced by test stub', 1)
            proof['exit_code'] = exit_code

        def check(_, proof):
            events.append('read_client')
            self.assertTrue(proof['child_exit_confirmed'])
            if exit_code != 0:
                raise ValueError('deliberate fake nonzero exit')
            return TRACE, RUN['validate_trace'](TRACE, NONCE)

        def publish(path, artifact, data):
            self.assertEqual(root, path)
            self.assertEqual(receipts, artifact.parent)
            if artifact.suffix == '.json':
                events.append('receipt')
                if fail_publish:
                    raise OSError('deliberate publication failure')
                self.assertIn(b'"scope": "pending_retry"', data)
            else:
                events.append('actions')
                self.assertEqual(TRACE, data)

        stubs = {'SCRATCH': scratch, 'check_inputs': lambda _arg: ({}, {}), 'launch_client': launch, 'check_result': check,
                 'publish_file': publish, 'SLOT': {'receipt_directory': lambda *_: receipts,
                     'reserve_runtime': reserve, 'discard_runtime': discard,
                     'log_tail': lambda path, **kw: witness if path.name == 'desktop.txt' else None}}
        with (patch.dict(RUN['run'].__globals__, stubs), patch.object(Path, 'resolve', lambda self, **kw: self),
              patch.object(Path, 'exists', lambda self: collide and self == receipts / 'test-actions.tsv'),
              patch.object(Path, 'is_symlink', return_value=False), patch.object(Path, 'mkdir', return_value=None),
              redirect_stdout(StringIO()), redirect_stderr(StringIO())):
            if collide or fail_publish or wrong_scratch or busy:
                with self.assertRaises((OSError, ValueError)):
                    RUN['run'](args)
                code = None
            else:
                code = RUN['run'](args)
        return code, events

    def test_success_publishes_both_files_before_discard(self):
        self.assertEqual((0, ['reserve', 'launch', 'read_client', 'actions', 'receipt', 'discard']), self.execute())

    def test_failure_with_real_exit_still_publishes_then_discards(self):
        self.assertEqual((1, ['reserve', 'launch', 'read_client', 'receipt', 'discard']),
                         self.execute(exit_code=124, witness=WITNESS.replace('exit: 0', 'exit: 124')))

    def test_unconfirmed_child_never_read_or_discarded(self):
        self.assertEqual((1, ['reserve', 'launch', 'receipt']), self.execute(timeout=True))
        self.assertEqual((1, ['reserve', 'launch', 'receipt']), self.execute(witness='Private child PID: 555\n'))

    def test_no_parallel_or_replacement_slot_or_receipt(self):
        self.assertEqual((None, ['reserve']), self.execute(busy=True))
        self.assertEqual((None, []), self.execute(wrong_scratch=True))
        self.assertEqual((None, []), self.execute(collide=True))

    def test_no_cleanup_before_receipt_is_published(self):
        self.assertEqual((None, ['reserve', 'launch', 'read_client', 'actions', 'receipt']), self.execute(fail_publish=True))


if __name__ == '__main__':
    unittest.main()
