"""Offline lifecycle tests; use an explicit validation directory, not system temp."""
import argparse
from contextlib import redirect_stderr, redirect_stdout
import io
import json
from pathlib import Path
import runpy
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile


RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
GLOBALS = RUN['run'].__globals__
TEST_ROOT = None


class ControllerLanguageInputsTest(unittest.TestCase):
    def test_packaged_language_contract(self):
        english = RUN['controller_language_contract']()
        routes = 'gui.resourcefulbees.colony_controller.route.count'
        self.assertEqual(english[routes], 'Routes: %s / %s')
        # Simulate a nonempty Chinese catalog; actual translated values are supplied by the language owner.
        chinese = {key: '测试' + ' %s' * text.count('%s') for key, text in english.items()}
        for label, en, zh, language, rejection in (
            ('english-only', english, None, 'en_us', None),
            ('both', english, chinese, 'zh_cn', None),
            ('missing-file', english, None, 'zh_cn', r'missing assets/resourcefulbees/lang/zh_cn\.lang'),
            ('missing-key', english, {**chinese, routes: ''}, 'zh_cn', 'missing controller translations.*route.count'),
            ('changed-en', {**english, routes: 'Routes: %s'}, chinese, 'zh_cn', 'changed English values.*route.count'),
            ('wrong-arity', english, {**chinese, routes: '路线：%s'}, 'zh_cn', 'wrong %s placeholder counts.*route.count'),
        ):
            with self.subTest(label=label), io.BytesIO() as buffer:
                with ZipFile(buffer, 'w') as archive:
                    for locale, translations in (('en_us', en), ('zh_cn', zh)):
                        if translations is not None:
                            archive.writestr(f'assets/resourcefulbees/lang/{locale}.lang',
                                             '\n'.join(f'{key}={value}' for key, value in translations.items()))
                with ZipFile(buffer) as archive:
                    if rejection:
                        with self.assertRaisesRegex(ValueError, rejection):
                            RUN['check_controller_languages'](archive, language)
                    else:
                        RUN['check_controller_languages'](archive, language)


@unittest.skipUnless(hasattr(subprocess, 'CREATE_NO_WINDOW'), 'Windows runner')
class ColonyGuiRunnerTest(unittest.TestCase):
    def setUp(self):
        if TEST_ROOT is None:
            self.skipTest('Set --test-root to a dedicated QA directory outside Git')
        owned = tempfile.TemporaryDirectory(prefix='colony-slot-test-', dir=TEST_ROOT)
        self.addCleanup(owned.cleanup)
        self.work = Path(owned.name)
        self.scratch = self.work / 'run'
        self.scratch.mkdir()
        self.slot = self.scratch / RUN['SLOT']['SLOT']
        self.receipts = self.work / 'receipts'
        self.fixture = self.work / 'test-input.jar'
        with ZipFile(self.fixture, 'w') as archive:
            archive.writestr('fixture.txt', 'offline simulation only')
        self.inputs = (self.work / 'java.exe', self.work, self.fixture,
                       self.fixture, self.fixture, self.fixture, self.work / 'private-launcher.py')
        self.hashes = {str(self.fixture): RUN['STOCK']['sha'](self.fixture, 'sha256')}
        p = patch.dict(GLOBALS, check_inputs=lambda _: (self.inputs, self.hashes))
        p.start()
        self.addCleanup(p.stop)
        stock = RUN['STOCK']
        p = patch.dict(stock, organize=lambda *_: ([], self.slot / 'natives', self.work, '1.12',
                                                  {'mainClass': 'net.minecraft.launchwrapper.Launch', 'id': stock['FORGE']}))
        p.start()
        self.addCleanup(p.stop)

    def receipt(self, name):
        return json.loads((self.receipts / name).read_text(encoding='utf-8'))

    def simulate(self, name='test.json', *, compact=False, child_code=0, report_exit=True,
                 timeout=False, world=True, publication_error=False, language='en_us', verdict_language=None, chooser=True,
                 reopened_only=False, reopened_verdict=True, unexpected_shot=False,
                 continuation=False, continuation_fault=None, offhand_overflow=False, overflow_fault=None,
                 tab_focus=False, tab_focus_fault=None):
        calls = []
        display = (854, 480) if compact else (1024, 768)
        verdict_language = language if verdict_language is None else verdict_language
        options = argparse.Namespace(scratch=self.scratch, receipt_name=name, compact=compact, language=language,
                                     reopened_only=reopened_only, continuation=continuation, offhand_overflow=offhand_overflow,
                                     tab_focus=tab_focus)

        def pretend(argv, **kwargs):
            env = kwargs['env']
            self.assertEqual(kwargs['cwd'], self.slot)
            self.assertTrue(self.slot.is_dir())
            for variable in ('TMP', 'TEMP', 'TMPDIR'):
                self.assertEqual(env[variable], str(self.slot / 'tmp'))
            for variable in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'):
                self.assertEqual(env[variable], str(self.slot / 'home'))
            if argv[-1] == '-version':
                calls.append('version')
                return subprocess.CompletedProcess(argv, 0, b'', b'java version "1.8.0_202"')
            calls.append('private launch')
            self.assertEqual(argv[1:3], ['-B', str(self.inputs[-1])])
            spec = json.loads(Path(argv[3]).read_text(encoding='utf-8'))
            args = spec['args']
            self.assertEqual(spec['environment'], {key: env[key] for key in spec['environment']})
            self.assertIn(f'-Djava.io.tmpdir={self.slot / "tmp"}', args)
            self.assertIn('net.minecraftforge.fml.common.launcher.FMLTweaker', args)
            self.assertIn(f'-D{RUN["LANGUAGE_PROPERTY"]}={language}', args)
            self.assertIn(f'-Dresourcefulbees.smoke.colonyGuiCompact={str(compact).lower()}', args)
            self.assertEqual(f'-D{RUN["REOPENED_PROPERTY"]}=true' in args, reopened_only)
            self.assertEqual(f'-D{RUN["CONTINUATION_PROPERTY"]}=true' in args, continuation)
            self.assertEqual(f'-D{RUN["OVERFLOW_PROPERTY"]}=true' in args, offhand_overflow)
            self.assertNotIn(f'-D{RUN["OFFHAND_PROPERTY"]}=true', args)
            self.assertEqual(f'-D{RUN["TAB_FOCUS_PROPERTY"]}=true' in args, tab_focus)
            self.assertEqual(tuple(int(args[args.index(n) + 1]) for n in ('--width', '--height')), display)
            profile = Path(spec['cwd'])
            self.assertEqual(profile, self.slot / 'client')
            self.assertFalse((profile / 'saves').exists())
            self.assertEqual({p.name for p in (profile / 'mods').iterdir()},
                             {RUN['STOCK']['FFD_FILE'], 'resourcefulbees-port.jar', 'rb-colony-gui-probe.jar'})
            self.assertIn('guiScale:2', (profile / 'options.txt').read_text(encoding='utf-8'))
            self.assertIn(f'lang:{language}', (profile / 'options.txt').read_text(encoding='utf-8').splitlines())
            suffix = RUN['REOPENED_VERDICT'] if reopened_only and reopened_verdict else ' SIMULATION ONLY'
            if continuation and continuation_fault != 'wrong_verdict':
                suffix = RUN['CONTINUATION_VERDICT']
            if offhand_overflow:
                suffix = RUN['OFFHAND_VERDICT' if overflow_fault == 'r38_verdict' else 'OVERFLOW_VERDICT']
            if tab_focus:
                suffix = RUN['OVERFLOW_VERDICT' if tab_focus_fault == 'wrong_verdict' else 'TAB_FOCUS_VERDICT']
            (profile / 'colony-gui-result.txt').write_text(
                f'PASS: Forge 14.23.5.2859; FFD 1.7.1; {display[0]}x{display[1]}; lang={verdict_language};{suffix}',
                encoding='utf-8')
            if world:
                path = profile / 'saves/colony-gui-probe/level.dat'
                path.parent.mkdir(parents=True)
                path.write_bytes(b'fake world')
            shots = profile / 'screenshots'
            shots.mkdir()
            if offhand_overflow or tab_focus:
                names = set()
            elif continuation:
                names = RUN['CONTINUATION_SCREENSHOTS']
                if continuation_fault == 'missing_png':
                    names = names - {RUN['REOPENED_SCREENSHOT']}
            else:
                names = {RUN['REOPENED_SCREENSHOT']} if reopened_only else RUN['SCREENSHOTS']
            if unexpected_shot:
                names = names | {'01-overview-empty.png'}
            for filename in names:
                data = b'fake screenshot'
                if continuation:
                    size = (800, 480) if continuation_fault == 'wrong_dimensions' and filename == RUN['REOPENED_SCREENSHOT'] else display
                    data = b'\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR' + struct.pack('>II', *size) + b'only a simulated header'
                (shots / filename).write_bytes(data)
            if continuation and continuation_fault != 'missing_trace':
                rows = [f'{step}\t{action}\t{shot + "; " if shot else ""}simulated observation'
                        for step, action, shot in RUN['CONTINUATION_ACTIONS']]
                if continuation_fault == 'missing_action':
                    rows.pop()
                elif continuation_fault == 'reordered_actions':
                    rows[0], rows[1] = rows[1], rows[0]
                elif continuation_fault == 'wrong_binding':
                    rows[-1] = rows[-1].replace('13-reopened-overview.png', '01-overview-empty.png')
                (profile / RUN['ACTION_TRACE_INPUT']).write_bytes(
                    ('\n'.join([RUN['ACTION_TRACE_SCHEMA'], *rows]) + '\n').encode('utf-8'))
            if offhand_overflow:
                old = overflow_fault == 'r38_trace'
                schema = RUN['OFFHAND_ACTION_SCHEMA' if old else 'OVERFLOW_SCHEMA']
                actions = RUN['OFFHAND_ACTIONS' if old else 'OVERFLOW_ACTIONS']
                lines = [schema] + [f'{step}\t{action}\tsimulated observation' for step, action, _ in actions]
                (profile / RUN['ACTION_TRACE_INPUT']).write_bytes(('\n'.join(lines) + '\n').encode('utf-8'))
            if tab_focus and tab_focus_fault != 'missing_trace':
                lines = [RUN['TAB_FOCUS_SCHEMA']] + [
                    f'{step}\t{action}\t{observation}'
                    for (step, action, _), observation in zip(RUN['TAB_FOCUS_ACTIONS'], RUN['TAB_FOCUS_OBSERVATIONS'])]
                if tab_focus_fault == 'wrong_focus':
                    lines[1] = lines[1].replace('0,1,2,3', '0,0,0,0')
                elif tab_focus_fault == 'wrong_schema':
                    lines[0] = RUN['OVERFLOW_SCHEMA']
                (profile / RUN['ACTION_TRACE_INPUT']).write_bytes(('\n'.join(lines) + '\n').encode('utf-8'))
            if language == 'zh_cn' and chooser:
                (shots / RUN['CHOOSER_SCREENSHOT']).write_bytes(b'fake chooser screenshot')
            if report_exit:
                print(f'Private child exit: {child_code}', file=kwargs['stdout'])
            if timeout:
                raise subprocess.TimeoutExpired(argv, kwargs['timeout'])
            return subprocess.CompletedProcess(argv, child_code)

        with patch.object(subprocess, 'run', side_effect=pretend), redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            if publication_error:
                with patch.object(Path, 'hardlink_to', side_effect=OSError('injected receipt failure')):
                    with self.assertRaisesRegex(OSError, 'injected receipt failure'):
                        RUN['run'](options)
            else:
                code = RUN['run'](options)
                self.assertEqual(code, int(child_code != 0 or not report_exit or timeout or not world
                                           or verdict_language != language or (language == 'zh_cn' and not chooser)
                                           or (reopened_only and (unexpected_shot or not reopened_verdict))
                                           or (continuation and (unexpected_shot or continuation_fault is not None))
                                           or (offhand_overflow and (unexpected_shot or overflow_fault is not None))
                                           or (tab_focus and (unexpected_shot or tab_focus_fault is not None))))
        self.assertEqual(calls, ['version', 'private launch'])

    def test_normal_and_compact_reuse_the_same_slot(self):
        for name, compact, size in (('normal.json', False, [1024, 768]), ('compact.json', True, [854, 480])):
            self.simulate(name, compact=compact)
            result = self.receipt(name)
            self.assertTrue(result['passed'] and result['child_exit_confirmed'] and result['world_saved'])
            self.assertEqual((result['ffd_version'], result['ffd_file']), ('1.7.1', 9983436))
            self.assertEqual((result['display'], result['gui_scale']), (size, 2))
            self.assertEqual(result['runtime'], {'path': str(self.slot), 'policy': 'discard_after_receipt'})
            self.assertFalse(self.slot.exists())
            self.assertEqual(set(result['screenshots']), RUN['SCREENSHOTS'])
            for png, digest in result['screenshots'].items():
                self.assertEqual(RUN['STOCK']['sha'](Path(result['screenshot_directory']) / png, 'sha256'), digest)
        self.assertTrue((self.receipts / 'normal.json').is_file())

    def test_zh_locale_requires_in_game_locale_and_chooser_image(self):
        self.simulate('zh.json', language='zh_cn')
        evidence = self.receipt('zh.json')
        self.assertEqual(evidence['language'], 'zh_cn')
        self.assertTrue(evidence['passed'])
        self.assertEqual(set(evidence['screenshots']), RUN['SCREENSHOTS'] | {RUN['CHOOSER_SCREENSHOT']})
        self.simulate('wrong-locale.json', language='zh_cn', verdict_language='en_us')
        self.assertFalse(self.receipt('wrong-locale.json')['passed'])
        self.simulate('missing-chooser.json', language='zh_cn', chooser=False)
        self.assertFalse(self.receipt('missing-chooser.json')['passed'])
        self.assertFalse(self.slot.exists())

    def test_reopened_only_publishes_only_supplemental_13_in_both_profiles(self):
        for name, compact in (('reopen-full.json', False), ('reopen-compact.json', True)):
            self.simulate(name, compact=compact, reopened_only=True)
            evidence = self.receipt(name)
            self.assertTrue(evidence['passed'])
            self.assertEqual(evidence['capture_scope'], 'reopened_only')
            self.assertEqual(set(evidence['screenshots']), {RUN['REOPENED_SCREENSHOT']})
            self.assertFalse(self.slot.exists())

    def test_reopened_only_rejects_wrong_verdict_or_an_extra_old_scene(self):
        self.simulate('wrong-13-verdict.json', reopened_only=True, reopened_verdict=False)
        self.simulate('extra-13-shot.json', reopened_only=True, unexpected_shot=True)
        for name in ('wrong-13-verdict.json', 'extra-13-shot.json'):
            self.assertFalse(self.receipt(name)['passed'])
        self.assertFalse(self.slot.exists())

    def test_reopened_only_refuses_noncomparison_language_before_reserving(self):
        options = argparse.Namespace(scratch=self.scratch, receipt_name='no.json', compact=False,
                                     language='zh_cn', reopened_only=True)
        with patch.dict(RUN['SLOT'], reserve_runtime=lambda _: self.fail('must not reserve a slot')):
            with self.assertRaisesRegex(ValueError, 'requires --language en_us'):
                RUN['run'](options)
        self.assertFalse(self.slot.exists())

    def test_continuation_uses_one_slot_for_both_profiles_and_binds_trace(self):
        for name, compact, size in (('continued-full.json', False, [1024, 768]), ('continued-compact.json', True, [854, 480])):
            self.simulate(name, compact=compact, continuation=True)
            evidence = self.receipt(name)
            self.assertTrue(evidence['passed'] and evidence['child_exit_confirmed'] and evidence['world_saved'])
            self.assertEqual(evidence['capture_scope'], 'continuation')
            self.assertEqual(evidence['display'], size)
            self.assertEqual({name[:2] for name in evidence['screenshots']}, {'06', '07', '08', '09', '10', '12', '13'})
            self.assertEqual(len(evidence['screenshots']), 7)
            for png, digest in evidence['screenshots'].items():
                self.assertEqual(RUN['STOCK']['sha'](Path(evidence['screenshot_directory']) / png, 'sha256'), digest)
            trace = evidence['action_trace']
            self.assertEqual((trace['schema'], trace['events']), ('rb-colony-controller-actions-v1', 17))
            self.assertEqual(trace['file'], Path(name).stem + '-actions.tsv')
            self.assertEqual(trace['sha256'], RUN['STOCK']['sha'](self.receipts / trace['file'], 'sha256'))
            self.assertFalse(self.slot.exists())

    def test_continuation_rejects_incomplete_or_misbound_evidence(self):
        for fault, detail in (('missing_trace', 'colony-gui-actions.tsv'), ('missing_action', 'action checkpoints'),
                              ('reordered_actions', 'probe step 4'), ('wrong_binding', 'probe step 26'),
                              ('missing_png', 'Expected only continuation'), ('wrong_dimensions', 'Wrong PNG'),
                              ('extra_png', 'Expected only continuation'), ('wrong_verdict', None)):
            with self.subTest(fault=fault):
                name = fault + '.json'
                self.simulate(name, continuation=True, continuation_fault=None if fault == 'extra_png' else fault,
                              unexpected_shot=fault == 'extra_png')
                evidence = self.receipt(name)
                self.assertFalse(evidence['passed'])
                if detail is not None:
                    self.assertIn(detail, evidence['continuation_error'])
                    self.assertIsNone(evidence['action_trace'])
                    self.assertFalse((self.receipts / (fault + '-actions.tsv')).exists())
                self.assertFalse(self.slot.exists())

    def test_continuation_does_not_publish_trace_from_an_unconfirmed_client(self):
        self.simulate(continuation=True, report_exit=False)
        evidence = self.check_retained()
        self.assertIsNone(evidence['action_trace'])
        self.assertFalse((self.receipts / 'test-actions.tsv').exists())
        self.assertTrue((self.slot / 'client' / RUN['ACTION_TRACE_INPUT']).is_file())

    def test_continuation_refuses_conflicting_scope_or_locale_before_reserving(self):
        for reopened_only, language, message in ((True, 'en_us', 'Select only one'), (False, 'zh_cn', 'requires --language en_us')):
            with self.subTest(language=language):
                options = argparse.Namespace(scratch=self.scratch, receipt_name='no.json', compact=False,
                                             language=language, reopened_only=reopened_only, continuation=True)
                with patch.dict(RUN['SLOT'], reserve_runtime=lambda _: self.fail('must not reserve a slot')):
                    with self.assertRaisesRegex(ValueError, message):
                        RUN['run'](options)
                self.assertFalse(self.slot.exists())

    def test_continuation_refuses_an_existing_trace_without_overwriting_it(self):
        self.receipts.mkdir()
        previous = self.receipts / 'existing-actions.tsv'
        previous.write_bytes(b'previous trace')
        options = argparse.Namespace(scratch=self.scratch, receipt_name='existing.json', compact=False,
                                     language='en_us', reopened_only=False, continuation=True)
        with patch.dict(RUN['SLOT'], reserve_runtime=lambda _: self.fail('must not reserve a slot')):
            with self.assertRaisesRegex(FileExistsError, 'Evidence already exists'):
                RUN['run'](options)
        self.assertEqual(previous.read_bytes(), b'previous trace')

    def test_offhand_overflow_publishes_its_own_four_step_trace(self):
        self.simulate('overflow.json', offhand_overflow=True)
        receipt = self.receipt('overflow.json')
        self.assertTrue(receipt['passed'])
        self.assertEqual(receipt['capture_scope'], 'offhand_overflow')
        self.assertEqual(receipt['screenshots'], {})
        self.assertEqual(receipt['action_trace']['schema'], RUN['OVERFLOW_SCHEMA'])
        self.assertEqual(receipt['action_trace']['events'], 4)
        trace = self.receipts / receipt['action_trace']['file']
        self.assertEqual(receipt['action_trace']['sha256'], RUN['STOCK']['sha'](trace, 'sha256'))
        self.assertFalse(self.slot.exists())

    def test_offhand_overflow_cannot_reuse_r38_evidence(self):
        for fault in ('r38_trace', 'r38_verdict'):
            with self.subTest(fault=fault):
                self.simulate(f'{fault}.json', offhand_overflow=True, overflow_fault=fault)
                receipt = self.receipt(f'{fault}.json')
                self.assertFalse(receipt['passed'])
                if fault == 'r38_trace':
                    self.assertIsNone(receipt['action_trace'])
                self.assertFalse(self.slot.exists())

    def test_tab_focus_publishes_three_exact_rows_without_screenshots(self):
        self.simulate('focus.json', tab_focus=True)
        receipt = self.receipt('focus.json')
        self.assertTrue(receipt['passed'] and receipt['world_saved'] and receipt['child_exit_confirmed'])
        self.assertEqual(receipt['capture_scope'], 'tab_focus')
        self.assertEqual(receipt['screenshots'], {})
        self.assertEqual(receipt['action_trace']['schema'], RUN['TAB_FOCUS_SCHEMA'])
        self.assertEqual(receipt['action_trace']['events'], 3)
        trace = self.receipts / 'focus-actions.tsv'
        self.assertEqual(receipt['action_trace']['file'], trace.name)
        self.assertEqual(receipt['action_trace']['sha256'], RUN['STOCK']['sha'](trace, 'sha256'))
        self.assertFalse(self.slot.exists())

    def test_tab_focus_rejects_wrong_or_missing_evidence(self):
        for fault in ('wrong_focus', 'wrong_schema', 'wrong_verdict', 'missing_trace', 'screenshot'):
            with self.subTest(fault=fault):
                self.simulate(f'{fault}.json', tab_focus=True, unexpected_shot=fault == 'screenshot',
                              tab_focus_fault=None if fault == 'screenshot' else fault)
                receipt = self.receipt(f'{fault}.json')
                self.assertFalse(receipt['passed'])
                if fault != 'wrong_verdict':
                    self.assertIn('tab_focus_error', receipt)
                    self.assertIsNone(receipt['action_trace'])
                self.assertFalse(self.slot.exists())

    def test_tab_focus_refuses_offhand_scope_before_reserving(self):
        with patch.object(subprocess, 'run') as launcher:
            with self.assertRaisesRegex(ValueError, 'Select only one capture scope'):
                RUN['run'](argparse.Namespace(scratch=self.scratch, receipt_name='focus.json', compact=False,
                                             language='en_us', reopened_only=False, tab_focus=True, offhand_overflow=True))
            launcher.assert_not_called()
        self.assertFalse(self.slot.exists())

    def test_failed_probe_with_confirmed_exit_is_reclaimed_after_receipt(self):
        self.simulate(child_code=1, world=False)
        result = self.receipt('test.json')
        self.assertTrue(result['child_exit_confirmed'])
        self.assertFalse(result['passed'] or result['world_saved'] or self.slot.exists())
        self.assertEqual(set(result['screenshots']), RUN['SCREENSHOTS'])

    def test_missing_world_rejects_even_exit_zero(self):
        self.simulate(world=False)
        result = self.receipt('test.json')
        self.assertTrue(result['child_exit_confirmed'])
        self.assertFalse(result['passed'] or result['world_saved'] or self.slot.exists())

    def check_retained(self):
        result = self.receipt('test.json')
        self.assertFalse(result['passed'] or result['child_exit_confirmed'])
        self.assertEqual(result['runtime']['policy'], 'retain')
        self.assertIsNone(result['screenshot_directory'])
        self.assertTrue((self.slot / 'client/screenshots').is_dir())
        return result

    def test_missing_exit_witness_retains_slot_even_if_launcher_returns_zero(self):
        self.simulate(report_exit=False)
        self.check_retained()

    def test_still_active_win32_code_retains_slot(self):
        self.simulate(child_code=259)
        self.check_retained()

    def test_launcher_timeout_retains_slot_without_exit_confirmation(self):
        self.simulate(timeout=True, report_exit=False)
        self.assertIn('TimeoutExpired', self.check_retained()['error'])

    def test_receipt_publication_failure_reclaims_nothing(self):
        self.simulate(publication_error=True)
        self.assertFalse((self.receipts / 'test.json').exists())
        self.assertTrue((self.slot / 'client/screenshots').is_dir())

    def test_occupied_slot_cannot_be_taken_or_removed(self):
        self.slot.mkdir()
        marker = self.slot / 'previous-owner'
        marker.touch()
        with patch.object(subprocess, 'run') as launcher:
            with self.assertRaisesRegex(FileExistsError, 'Validation instance already exists'):
                RUN['run'](argparse.Namespace(scratch=self.scratch, receipt_name='test.json', compact=False, language='en_us', reopened_only=False))
            launcher.assert_not_called()
        self.assertTrue(marker.exists())

    def test_occupied_evidence_name_does_not_overwrite_prior_run(self):
        self.simulate()
        original = (self.receipts / 'test.json').read_bytes()
        with patch.object(subprocess, 'run') as launcher:
            with self.assertRaisesRegex(FileExistsError, 'Evidence already exists'):
                RUN['run'](argparse.Namespace(scratch=self.scratch, receipt_name='test.json', compact=True, language='en_us', reopened_only=False))
            launcher.assert_not_called()
        self.assertEqual((self.receipts / 'test.json').read_bytes(), original)
        self.assertFalse(self.slot.exists())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test-root', type=Path, required=True, help='existing dedicated QA directory outside Git')
    TEST_ROOT = parser.parse_args().test_root.resolve(strict=True)
    if not TEST_ROOT.is_dir() or any((p / '.git').exists() for p in (TEST_ROOT, *TEST_ROOT.parents)):
        parser.error('Use a dedicated QA directory outside Git')
    unittest.main(argv=[__file__], verbosity=2)
