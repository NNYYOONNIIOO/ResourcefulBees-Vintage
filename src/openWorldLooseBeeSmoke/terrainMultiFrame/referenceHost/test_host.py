"""Host-only contracts. Synthetic bytes and process stubs; no writes, launcher, slot, or world."""

from contextlib import nullcontext
from io import BytesIO
from pathlib import Path
import runpy
import stat
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

HERE = Path(__file__).resolve().parent
H = SimpleNamespace(**runpy.run_path(str(HERE / 'run.py')))
F = SimpleNamespace(**runpy.run_path(str(HERE.parent / 'reference/test_reference.py')))
C, A, RUN, PID = H.C, H.A, F.RUN, F.PID
PINS = {'reference': F.FAKE_PIN, 'forge': 'a' * 64}
PINSET = 'c' * 64


def row(path, size=0, kind='file'):
    return dict(path=path, kind=kind, bytes=size)


class HostContract(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        F.ReferenceContract.setUpClass()

    def setUp(self):
        self.fixture = ref = F.ReferenceContract('test_cold_replay_first_qualifying_and_exact_window')
        ref.setUp()
        self.fence = {name: ref.files[name] for name in H.RAW} | {H.PREFIX: ref.files[H.JAVA_LOG]}
        self.proc = H.Process(attempted=True, wrapper_pid=173, wrapper_exit=0, elapsed_ms=9123, child_pid=PID,
                              jvm_exit=0, desktop=ref.files[H.DESKTOP_LOG])

    def accepted(self):
        f = self.fixture
        files = dict(f.files)
        files[H.JAVA_LOG] += b'FIXTURE_ONLY: stock shutdown after COMPLETE\r\n'
        files[H.PREFIX] = self.fence[H.PREFIX]
        files[H.INVENTORY] = C.canonical(H.inventory(RUN, [row('level.dat', 792), row('data', kind='directory'), row('data/raids.dat', 231)]))
        files[A.PLATFORM] = C.canonical(f.platform | {'files': {name: C.sha(files[name]) for name in A.EXTRAS}})
        receipt = H.common_receipt(f.lane, RUN, f.inputs, C.READY, self.proc, None, files)
        return files, receipt

    def replay(self, files, receipt, status=C.READY, error=None, save_state='after_exit', host=None, proc=None):
        f = self.fixture
        if host is None:
            host = H.host_record(f.lane, RUN, PINSET, status, proc or self.proc, error, save_state, files, receipt)
        return H.replay_host(f.frame, f.frame_raw, f.protocol, f.lane, PINS, PINSET, host, receipt,
                             lambda name, _: files[name], lambda: f.report)

    def test_inspect_never_checks_cache_claims_slot_or_spawns(self):
        args = H.parser().parse_args(['inspect', '--lane-id', 's01-n-reference'])
        with patch.object(A, 'audit', side_effect=AssertionError('cache audit')), \
             patch.dict(H.OLD.S, reserve_runtime=Mock(side_effect=AssertionError('slot claim'))), \
             patch.object(H.subprocess, 'Popen', side_effect=AssertionError('spawn')):
            result = H.dispatch(args)
        self.assertEqual((result['preceding_lane'], result['schedule_ordinal']), ('s01-n-forge', 2))
        self.assertFalse(result['run_authorized'])

    def test_both_live_flags_required_before_cache_or_campaign_handling(self):
        argv = ['run', '--lane-id', 's01-n-reference', '--receipts-root', 'NOT_ACCESSED',
                '--pinset', 'NOT_ACCESSED', '--pinset-sha256', PINSET]
        for flags in ([], ['--execute'], ['--allow-transient-native-save']):
            with self.subTest(flags=flags), self.assertRaisesRegex(ValueError, 'needs --execute and --allow'):
                H.dispatch(H.parser().parse_args(argv + flags))
        with self.assertRaisesRegex(ValueError, 'exact preregistered reference'):
            H.locate(self.fixture.frame, 's01-n-forge')

    def test_schedule_exact_prefix_and_no_retry(self):
        order, i, _ = H.locate(self.fixture.frame, 's02-n-reference')
        preceding = {spec['lane_id']: j for j, spec in enumerate(order[:i])}

        def read(spec):
            return dict(child_pid=PID, child_exit_confirmed=True), dict(run_id=str(preceding[spec['lane_id']]))

        self.assertEqual(H.check_prefix(order, i, preceding.__contains__, read), set(map(str, preceding.values())))
        for claim in (order[i]['lane_id'], order[-1]['lane_id']):
            with self.subTest(claim=claim), self.assertRaisesRegex(ValueError, 'already claimed'):
                H.check_prefix(order, i, (preceding.keys() | {claim}).__contains__, read)
        with self.assertRaisesRegex(ValueError, 'Missing preceding'):
            H.check_prefix(order, i, lambda _: False, read)
        with self.assertRaisesRegex(ValueError, 'unconfirmed child'):
            H.check_prefix(order, i, preceding.__contains__, lambda _: (dict(child_pid=PID, child_exit_confirmed=False), {}))
        with self.assertRaisesRegex(ValueError, 'Duplicate preceding'):
            H.check_prefix(order, i, preceding.__contains__, lambda _: (dict(child_pid=None), dict(run_id=RUN)))

    def test_stage_exact_adapter_bytes_and_never_makes_a_save(self):
        f = self.fixture
        staged = {}
        with patch.object(Path, 'iterdir', return_value=iter(())), patch.object(Path, 'mkdir', autospec=True) as mkdir, \
             patch.object(H.OLD, 'write_new', side_effect=lambda path, raw: staged.setdefault(path, raw)), \
             patch.object(Path, 'lstat', side_effect=FileNotFoundError):
            plan, immutable = H.stage(SimpleNamespace(probe_jar=A.PROBE), f.frame_raw, f.protocol, f.lane, RUN,
                                      PINS['reference'], b'FIXTURE_ONLY', f.report)
        self.assertEqual(plan, A.staged_files(f.report, f.lane, RUN, F.FAKE_PIN, f.frame_raw, f.protocol))
        self.assertEqual(len(staged), 7)
        self.assertEqual(immutable.keys(), staged.keys() - {H.GAME / 'options.txt'})
        self.assertEqual(staged[H.GAME / 'mods' / A.NAME], b'FIXTURE_ONLY')
        self.assertEqual([c.args[0] for c in mkdir.call_args_list], [H.GAME, H.GAME / 'mods', H.SLOT / 'home', H.SLOT / 'tmp'])
        with patch.object(Path, 'iterdir', return_value=iter((H.GAME / 'saves',))), self.assertRaisesRegex(ValueError, 'not empty'):
            H.stage(SimpleNamespace(probe_jar=A.PROBE), f.frame_raw, f.protocol, f.lane, RUN, F.FAKE_PIN, b'', f.report)

    def test_fence_stream_waits_for_flushed_newline_and_excludes_suffix(self):
        prefix = self.fence[H.PREFIX]
        stream = H.FenceStream()
        self.assertIsNone(stream.feed(prefix[:27]))
        self.assertIsNone(stream.feed(prefix[27:-1]))
        self.assertEqual(stream.feed(b'\nshutdown\r\n'), prefix)
        f = self.fixture
        got = H.validate_fence(f.lane, RUN, f.inputs, self.fence, prefix)
        self.assertEqual((got['candidate_count'], got['column_count']), (2, 104))
        for bad in (prefix.rstrip(b'\n'), prefix + b'shutdown\n', prefix + b'RB26_MULTI_TERRAIN_ERROR\n',
                    prefix.replace(f.runtime_line, b''), prefix.replace(f.runtime_line, f.runtime_line * 2)):
            with self.subTest(bad=bad[-100:]), self.assertRaises(ValueError):
                H.validate_fence(f.lane, RUN, f.inputs, self.fence, bad)

    def test_wrapper_captured_then_confirmed_by_its_real_interface(self):
        f, synthetic = self.fixture, H.Process()
        # Probe/helper/read APIs are stubs carrying FIXTURE_ONLY bytes. No Windows process is created.
        mock_child = SimpleNamespace(pid=173, poll=Mock(side_effect=[None, None, 0]))
        key = {path: name for name, path in H.raw_paths().items()}
        globals_ = H.observe.__globals__
        captured = {}
        log = BytesIO(self.proc.desktop)
        info = SimpleNamespace(st_ino=123, st_dev=1, st_size=len(self.proc.desktop))
        log.fileno = lambda: 99

        def poll(stream, _):
            stream.file_id = info
            return self.fence[H.PREFIX]

        with patch.object(H.subprocess, 'Popen', return_value=mock_child) as popen, patch.object(H.time, 'sleep'), \
             patch.object(Path, 'open', return_value=nullcontext(log)), patch.object(H.os, 'fstat', return_value=info), \
             patch.object(H.OLD, 'checked_path', return_value=info), patch.object(H.FenceStream, 'poll', autospec=True, side_effect=poll), \
             patch.dict(globals_, owned=Mock(), read_raw=lambda path, _: f.files[key[path]]):
            self.assertIsNone(H.observe(f.frame, f.lane, RUN, f.inputs, f.report, object(), synthetic, captured))
        self.assertEqual(popen.call_args.args[0], f.report['plan']['private_desktop_argv'])
        self.assertTrue(synthetic.normal)
        self.assertEqual((synthetic.child_pid, synthetic.wrapper_pid), (PID, 173))
        self.assertEqual(captured, self.fence)

    def test_replaced_desktop_stdout_is_unconfirmed_even_with_fitting_exit(self):
        f, process = self.fixture, H.Process()
        log = BytesIO(self.proc.desktop)
        log.fileno = lambda: 99
        observed = SimpleNamespace(st_ino=123, st_dev=1, st_size=len(self.proc.desktop))
        other = SimpleNamespace(st_ino=124, st_dev=1, st_size=len(self.proc.desktop))
        wrapper = SimpleNamespace(pid=173, poll=Mock(return_value=0))
        with patch.object(H.subprocess, 'Popen', return_value=wrapper), patch.object(Path, 'open', return_value=nullcontext(log)), \
             patch.object(H.os, 'fstat', return_value=observed), patch.object(H.OLD, 'checked_path', return_value=other), \
             patch.dict(H.observe.__globals__, owned=Mock()), self.assertRaisesRegex(ValueError, 'transcript replaced'):
            H.observe(f.frame, f.lane, RUN, f.inputs, f.report, object(), process, {})
        self.assertTrue(process.attempted)
        self.assertEqual(process.wrapper_exit, 0)
        self.assertFalse(process.confirmed)

    def test_publication_uses_exclusive_links_last_and_never_overwrites(self):
        folder = H.RECEIPTS / 'fixture' / self.fixture.lane['lane_id']
        steps = []
        with patch.dict(H.publish.__globals__, owned=Mock()), \
             patch.object(H.OLD, 'write_new', side_effect=lambda path, _: steps.append(('write-new', path))), \
             patch.object(Path, 'hardlink_to', autospec=True, side_effect=lambda dest, src: steps.append(('link-new', dest, src))):
            H.publish(folder, object(), object(), {H.PREFIX: b'test'}, b'host', b'common')
        self.assertEqual(steps, [('write-new', folder / H.PREFIX), ('write-new', H.SLOT / H.HOST),
                                 ('link-new', folder / H.HOST, H.SLOT / H.HOST), ('write-new', H.SLOT / 'receipt.json'),
                                 ('link-new', folder / 'receipt.json', H.SLOT / 'receipt.json')])

    def test_wrapper_timeout_does_not_infer_a_child_exit_or_reclaim(self):
        f, process = self.fixture, H.Process()
        mocked = SimpleNamespace(pid=173, poll=Mock(return_value=None))
        with patch.object(H.subprocess, 'Popen', return_value=mocked), patch.object(Path, 'open', return_value=nullcontext(BytesIO())), \
             patch.object(H.time, 'monotonic', side_effect=[0.0, 480.001]), \
             patch.dict(H.observe.__globals__, owned=Mock()), self.assertRaisesRegex(ValueError, 'wrapper timeout'):
            H.observe(f.frame, f.lane, RUN, f.inputs, f.report, object(), process, {})
        self.assertFalse(process.confirmed)
        self.assertFalse(H.may_reclaim(True, True, process, False))

    def test_exit_checks_pid_banner_actual_status_and_limits(self):
        transcript = self.proc.desktop
        self.assertEqual(H.desktop_exit(transcript, 0), (PID, 0))
        self.assertEqual(H.desktop_exit(transcript.replace(b'exit: 0', b'exit: 124'), 124), (PID, 124))
        with self.assertRaisesRegex(ValueError, 'not terrain'):
            H.require_capture(H.Process(True, 173, 124, 9000, PID, 124), self.fence, None)
        for bad, code in ((transcript, 1), (transcript.replace(b'exit: 0', b'exit: 259'), 259),
                          (transcript.replace(b'Input desktop: Default', b'Input desktop: RBJeiSmoke-' + b'1' * 32), 0),
                          (transcript.replace(b'Private child exit: 0\r\n', b''), 0),
                          (transcript + b'Private child exit: 0\n', 0)):
            with self.subTest(bad=bad, code=code), self.assertRaises(ValueError):
                H.desktop_exit(bad, code)
        self.proc.elapsed_ms = H.NATIVE_EXIT_LIMIT * 1000
        with self.assertRaisesRegex(ValueError, '420 s'):
            H.require_capture(self.proc, self.fence, None)
        self.proc.elapsed_ms -= 1
        with self.assertRaisesRegex(ValueError, 'No validated pre-init'):
            H.require_capture(self.proc, {}, None)

    def test_final_must_preserve_each_raw_and_prefix_byte(self):
        final = dict(self.fixture.files)
        final[H.JAVA_LOG] += b'non-sample\r\n'
        H.same_capture(self.fence, final)
        for name in (*H.RAW, H.JAVA_LOG):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'changed before child exit'):
                H.same_capture(self.fence, final | {name: b'!' + final[name]})

    def test_inventory_has_no_world_contents_and_rejects_links(self):
        got = H.inventory(RUN, [row('dimensions', kind='directory'), row('dimensions/level.dat', 512), row('session.lock', 3)])
        self.assertEqual((got['file_count'], got['total_logical_bytes']), (2, 515))
        self.assertEqual(got['slot_relative_root'], 'game/saves/rb-loose-multi-' + RUN)
        self.assertFalse(got['contents_archived'])
        for mode, attributes, links in ((stat.S_IFREG, 0, 2), (stat.S_IFLNK, 0, 1),
                                        (stat.S_IFDIR, C.REPARSE, 1), (stat.S_IFIFO, 0, 1)):
            with self.subTest(mode=mode, attrs=attributes), self.assertRaises(ValueError):
                H.node_kind(SimpleNamespace(st_mode=mode, st_nlink=links, st_file_attributes=attributes), 'fixture')

    def test_only_exact_single_world_name_is_admissible(self):
        expected = H.world_name(RUN)
        for names in ((expected, 'extra'), ('elsewhere',), ('RB-' + RUN,), ('..',)):
            with self.subTest(names=names), patch.dict(H.inspect_save.__globals__, present=lambda _: True), \
                 patch.object(H.OLD, 'checked_path'), patch.object(H.os, 'scandir', return_value=nullcontext(
                     iter(SimpleNamespace(name=name) for name in names))), self.assertRaisesRegex(ValueError, 'Unexpected or extra world'):
                H.inspect_save(RUN)

    def test_inventory_bounds_reject_without_unbounded_enumeration(self):
        bad_entries = ([row('../level.dat')], [row('/level.dat')], [row('data\\evil')], [row('level.dat:ads')],
                       [row('x' * (H.SAVE_PATH_BYTES + 1))], [row('a/' * H.SAVE_DEPTH + 'x')],
                       [row('a/x')], [row('level.dat'), row('LEVEL.DAT')], [row('level.dat', H.SAVE_FILE_BYTES + 1)],
                       [row(f'r{i}.mca', H.SAVE_FILE_BYTES) for i in range(1 + H.SAVE_TOTAL_BYTES // H.SAVE_FILE_BYTES)])
        for entries in bad_entries:
            with self.subTest(entries=str(entries)[:90]), self.assertRaises(ValueError):
                H.inventory(RUN, entries)

        def endless():
            for i in range(H.SAVE_ENTRIES + 1):
                yield row(f'r.{i}')
            self.fail('Save audit enumerated beyond the hard entry bound')

        with self.assertRaisesRegex(ValueError, 'entry count'):
            H.inventory(RUN, endless())

    def test_acceptance_builder_uses_staged_options_and_frozen_platform_schema(self):
        f = self.fixture
        planned = A.staged_files(f.report, f.lane, RUN, F.FAKE_PIN, f.frame_raw, f.protocol)
        final = {path: f.files[name] for name, path in H.raw_paths().items()}
        final[H.SLOT / 'client.log'] += b'FIXTURE_ONLY: shutdown after COMPLETE\n'
        final[H.GAME / 'options.txt'] = b'FIXTURE_ONLY: native rewrite (must not be archived)\n'
        immutable = {H.SLOT / 'java.args': planned['java.args']}
        final.update(immutable)
        args = SimpleNamespace(pinset=Path('NOT_READ'), probe_jar=A.PROBE, pinset_sha256=PINSET)
        with patch.dict(H.acceptance.__globals__, present=lambda _: False, read_raw=lambda path, _: final[path]), \
             patch.object(C, 'read_pinset', return_value=PINS), patch.object(A, 'probe_bytes') as check_probe, \
             patch.object(A, 'audit', return_value=f.report):
            status, files = H.acceptance(args, f.frame, f.frame_raw, f.lane, RUN, PINS, self.proc, self.fence, None,
                                         H.inventory(RUN, [row('level.dat', 864)]), planned, immutable, f.report)
        check_probe.assert_called_once()
        receipt = H.common_receipt(f.lane, RUN, f.inputs, status, self.proc, None, files)
        self.assertEqual(files['options.txt'], planned['options.txt'])
        self.assertTrue(self.replay(files, receipt)['platform_replayed'])

    def test_success_replays_both_layers_and_rejects_rehashed_prefix_mismatch(self):
        files, receipt = self.accepted()
        result = self.replay(files, receipt)
        self.assertTrue(result['platform_replayed'] and result['host_replayed'])
        self.assertEqual(result['status'], C.READY)
        self.assertEqual(result['save_audit'], 'after_exit')
        # Even if a different whole log is rehashed into both receipts, it must still contain the saved prefix.
        files[H.JAVA_LOG] = b'changed\n' + files[H.JAVA_LOG]
        f = self.fixture
        receipt = H.common_receipt(f.lane, RUN, f.inputs, C.READY, self.proc, None, files)
        with self.assertRaisesRegex(ValueError, 'changed before child exit'):
            self.replay(files, receipt)

    def test_archive_rejects_tampered_raw_and_changed_exit_binding(self):
        files, receipt = self.accepted()
        f = self.fixture
        host = H.host_record(f.lane, RUN, PINSET, C.READY, self.proc, None, 'after_exit', files, receipt)
        files[H.INVENTORY] += b'\n'
        with self.assertRaisesRegex(ValueError, 'Wrong host archive bytes'):
            self.replay(files, receipt, host=host)
        files[H.INVENTORY] = files[H.INVENTORY][:-1]
        self.proc.child_pid += 1
        with self.assertRaisesRegex(ValueError, 'original private child exit'):
            self.replay(files, receipt)

    def test_failure_never_emits_terrain_and_unknown_never_settles(self):
        f = self.fixture
        self.proc.wrapper_exit = self.proc.jvm_exit = 124
        desktop = f.files[H.DESKTOP_LOG].replace(b'exit: 0', b'exit: 124')
        files = {H.DESKTOP_LOG: desktop, H.JAVA_LOG: b'FIXTURE_ONLY: abnormal shutdown\n', H.PREFIX: self.fence[H.PREFIX]} | {
            'fence-' + name: self.fence[name] for name in H.RAW}
        err = 'FIXTURE_ONLY: terminated child'
        receipt = H.common_receipt(f.lane, RUN, f.inputs, C.FAILED, self.proc, err, files)
        outcome = self.replay(files, receipt, status=C.FAILED, error=err, save_state='absent')
        self.assertFalse(outcome['platform_replayed'])
        self.assertNotIn('anchor', outcome)
        proc = H.Process(attempted=True, wrapper_pid=173)
        outcome = self.replay({}, None, status=H.PENDING, error=err, save_state='unconfirmed', proc=proc)
        self.assertEqual((outcome['status'], outcome['slot_policy']), (H.PENDING, 'retain'))
        misleading = H.common_receipt(f.lane, RUN, f.inputs, C.FAILED, proc, err, {})
        with self.assertRaisesRegex(ValueError, 'Unconfirmed launch cannot settle'):
            self.replay({}, misleading, status=C.FAILED, error=err, save_state='unconfirmed', proc=proc)

    def test_slot_reclaim_requires_safe_process_and_durable_replay(self):
        blank = H.Process()
        uncertain = H.Process(attempted=True, wrapper_pid=173)
        for claimed, published, proc, rejected, expect in (
            (False, False, blank, False, True), (True, False, blank, False, False),
            (True, True, blank, False, True), (True, True, self.proc, True, False),
            (True, False, self.proc, False, False), (True, True, self.proc, False, True),
            (True, True, uncertain, False, False)):
            self.assertEqual(H.may_reclaim(claimed, published, proc, rejected), expect)


if __name__ == '__main__':
    unittest.main()
