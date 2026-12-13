"""Exercise the R72 receipt envelope independently of game lane contracts."""
from contextlib import ExitStack, redirect_stderr, redirect_stdout
import importlib.util
from io import BytesIO, StringIO
import json
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile
import zlib

HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location('rb_r72_runner', HERE / 'run-release.py')
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)
SCREENS = {'centrifuge': 'mezz.jei.gui.recipes.RecipesGui',
           'beepedia': 'com.teamresourceful.resourcefulbees.client.GuiBeepedia'}


def envelope(lanes=None):
    chosen = RUNNER.LANES if lanes is None else lanes
    server = {}
    client = {}
    for name in chosen:
        server[name] = {'status': 'PASS', 'evidence': {'sample': f'{name}/server'}}
        if name in RUNNER.CLIENT_LANES:
            client[name] = {'status': 'PASS', 'evidence': {'sample': f'{name}/client'},
                            'screen': SCREENS[name], 'screenshot': f'r72-{name}.png',
                            'client_ticks': 1}
    return {'schema': RUNNER.SCHEMA, 'run': 'ab' * 16, 'status': 'COMPLETE',
            'server': {'world': RUNNER.WORLD, 'seed': 9983436, 'transport': 'integrated_local_channel',
                       'terrain': 'prepared_stone_platforms', 'player': '12345678-1234-1234-1234-123456789abc',
                       'start_tick': 50, 'end_tick': 450, 'native_reload_tick': 50,
                       'vanilla_loot_refreshed': True, 'lanes': server}, 'client': client}


def validators(name):
    return {'validate': lambda row, world: True, 'validate_client': lambda row, world: True}


def archive(classes=()):
    buffer = BytesIO()
    with ZipFile(buffer, 'w') as jar:
        for name in classes:
            body = bytes.fromhex('cafebabe00000034')
            if name == 'R72Probe':
                body += b'func_71410_x'
            jar.writestr(RUNNER.PACKAGE + name + '.class', body)
    return ZipFile(BytesIO(buffer.getvalue()))


def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))


def framebuffer(idat=None):
    if idat is None:
        idat = zlib.compress((b'\x00' + bytes(range(256)) * 12) * 768)
    return (bytes.fromhex('89504e470d0a1a0a') + chunk(b'IHDR', struct.pack('>IIBBBBB', 1024, 768, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', idat) + chunk(b'IEND', b''))


class ReceiptContract(unittest.TestCase):
    def test_accepts_eight_independent_lanes_and_native_tick_span(self):
        result, failures = RUNNER.validate_trace(json.dumps(envelope()).encode(),
                                                 'ab' * 16, list(RUNNER.LANES), validators)
        self.assertEqual(result['server']['end_tick'] - result['server']['start_tick'], 400)
        self.assertEqual(failures, {})

    def test_visual_lanes_require_both_java_witnesses_and_both_receipt_rows(self):
        lanes = ['centrifuge', 'beepedia']
        self.assertEqual(RUNNER.witness_classes(lanes), ['R72Probe', 'R72Probe$Run', 'R72Probe$Lane',
                                                         'R72CentrifugeLane', 'R72BeepediaLane',
                                                         'R72CentrifugeClient', 'R72BeepediaClient'])
        visited = []

        def contracts(name):
            def record(row, phase):
                self.assertEqual(row['sample'], f'{name}/{phase}')
                visited.append((name, phase))
            return {'validate': lambda row, world: record(row, 'server'),
                    'validate_client': lambda row, world: record(row, 'client')}

        raw = envelope(lanes)
        _, failures = RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16, lanes, contracts)
        self.assertEqual(failures, {})
        self.assertEqual(visited, [(name, phase) for phase in ('server', 'client') for name in lanes])
        raw['server']['lanes'].pop('beepedia')
        with self.assertRaisesRegex(ValueError, 'Wrong lane sets'):
            RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16, lanes, contracts)

    def test_missing_selected_java_lane_class_fails_preflight_before_game_launch(self):
        lanes = ['centrifuge', 'beepedia']
        classes = RUNNER.witness_classes(lanes)
        for missing in ('R72Probe$Run', 'R72Probe$Lane', 'R72CentrifugeLane', 'R72CentrifugeClient'):
            with self.subTest(missing=missing), archive(n for n in classes if n != missing) as probe, archive() as port:
                with self.assertRaisesRegex(ValueError, 'Missing selected R72 witnesses'):
                    RUNNER.verify_witness_archives(probe, port, lanes)

    def test_only_selected_witnesses_are_required(self):
        with archive(('R72Probe', 'R72Probe$Run', 'R72Probe$Lane', 'R72CourierLane')) as probe, archive() as port:
            RUNNER.verify_witness_archives(probe, port, ['courier'])
            with self.assertRaisesRegex(ValueError, 'Missing selected R72 witnesses'):
                RUNNER.verify_witness_archives(probe, port, ['courier', 'beepedia'])

    def test_inputs_stay_on_official_ffd_171(self):
        self.assertEqual((RUNNER.STOCK['FFD_VERSION'], RUNNER.STOCK['FFD_FILE_ID']), ('1.7.1', 9983436))
        self.assertEqual(RUNNER.STAGED['ffd'], 'farmers-future-delight-9983436.jar')
        self.assertEqual(RUNNER.BASE['FFD'].parts[-2:], ('9983436', 'farmers-future-delight-1637097-9983436.jar'))
        self.assertEqual(RUNNER.pins('port', 'probe')['ffd'],
                         '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')

    def test_lane_cli_is_unique_and_canonical(self):
        self.assertEqual(RUNNER.lane_list('hivebreak,courier'), list(RUNNER.LANES[:1])
                         + [name for name in RUNNER.LANES[1:] if name in ('hivebreak', 'courier')])
        for bad in ('courier,courier', 'unknown', '', 'courier,'):
            with self.subTest(bad=bad), self.assertRaises(Exception):
                RUNNER.lane_list(bad)

    def test_rejects_wrong_clock_or_missing_visual_witness(self):
        for edit in ('clock', 'frame', 'row', 'reload'):
            raw = envelope()
            if edit == 'clock': raw['server']['end_tick'] += 1
            elif edit == 'frame': raw['client']['centrifuge'].pop('screenshot')
            elif edit == 'row': raw['server']['lanes'].pop('courier')
            else: raw['server']['native_reload_tick'] += 1
            with self.subTest(edit=edit):
                if edit == 'frame':
                    _, failures = RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16,
                                                        list(RUNNER.LANES), validators)
                    self.assertEqual(set(failures), {'centrifuge/client'})
                else:
                    with self.assertRaises(ValueError):
                        RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16,
                                             list(RUNNER.LANES), validators)

    def test_rejects_invalid_envelope_types_as_evidence_failures(self):
        for field, value in (('root', []), ('server', None), ('lanes', ['courier']), ('client', []), ('seed', 9983436.0)):
            with self.subTest(field=field):
                raw = envelope(['courier'])
                if field == 'root':
                    raw = value
                elif field in ('lanes', 'seed'):
                    raw['server'][field] = value
                else:
                    raw[field] = value
                with self.assertRaises(ValueError):
                    RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16, ['courier'], validators)

    def test_requires_the_actual_client_screen_in_the_capture_row(self):
        lanes = list(SCREENS)
        raw = envelope(lanes)
        raw['client']['centrifuge']['screen'] = SCREENS['beepedia']
        _, failures = RUNNER.validate_trace(json.dumps(raw).encode(), 'ab' * 16, lanes, validators)
        self.assertEqual(set(failures), {'centrifuge/client'})

    def test_frame_requires_valid_png_pixels_not_just_header_and_trailer(self):
        good = framebuffer()
        bad = framebuffer(b'not a PNG pixel stream' * 220)
        broken_crc = bytearray(good)
        broken_crc[55] ^= 1
        path = HERE / 'virtual.png'
        with patch.object(RUNNER, 'read', return_value=good) as read:
            self.assertEqual(RUNNER.png(path), good)
            for data in (bad, bytes(broken_crc), good[:-12]):
                read.return_value = data
                with self.subTest(size=len(data)), self.assertRaises(ValueError):
                    RUNNER.png(path)

    def test_surfaces_measurement_contract_failure_without_losing_siblings(self):
        raw = json.dumps(envelope()).encode()
        def contracts(name):
            return {'validate': lambda row, world: (_ for _ in ()).throw(ValueError('bad observation'))
                    if name == 'apiary' else True,
                    'validate_client': lambda row, world: True}
        _, errors = RUNNER.validate_trace(raw, 'ab' * 16, list(RUNNER.LANES), contracts)
        self.assertEqual(set(errors), {'apiary/server'})

    def test_save_receipt_requires_level_and_anvil_region_hashes(self):
        self.assertTrue(RUNNER.valid_save({'level.dat': 'a' * 64, 'region/r.-1.0.mca': 'b' * 64}))
        for bad in ({'level.dat': 'a' * 64}, {'region/r.0.0.mca': 'b' * 64},
                    {'level.dat': 'not-a-hash', 'region/r.0.0.mca': 'b' * 64},
                    {'level.dat': None, 'region/r.0.0.mca': 'b' * 64}):
            with self.subTest(bad=bad): self.assertFalse(RUNNER.valid_save(bad))


class OrchestrationContract(unittest.TestCase):
    """No tests reserve the real slot, write files, or execute a child process."""

    def setUp(self):
        self.root = HERE / 'virtual-slot'
        self.profile = self.root / 'client'
        self.args = SimpleNamespace(lanes=list(SCREENS), gradle_home=HERE, port_sha256='a' * 64,
                                    probe_sha256='b' * 64, receipt_name='__r72_contract_virtual__.json')
        self.out = HERE / self.args.receipt_name
        self.args.receipt = self.out
        self.trace = self.out.with_name(self.out.stem + '-trace.json')
        self.files, self.events = {}, []
        self.failing_output = None
        self.save = {'level.dat': 'c' * 64, 'region/r.0.0.mca': 'd' * 64}
        self.launcher = Mock(side_effect=self.launch)
        self.reserve = Mock(return_value=(self.root, object()))
        self.discard = Mock(side_effect=lambda *args: self.events.append('discard'))
        self.receipt_dir = Mock(return_value=HERE)
        self.contracts = Mock(side_effect=validators)
        self.desktop = 'Private child PID: 1\nPrivate child exit: 0\n'
        stack = ExitStack()
        self.addCleanup(stack.close)
        install = stack.enter_context
        install(patch.multiple(RUNNER, os=SimpleNamespace(name='nt'), SCRATCH=HERE,
                               inputs=Mock(return_value={'port': HERE / 'virtual-port.jar'}), pin=Mock(),
                               read=self.read, read_contract=self.contracts))
        install(patch.dict(RUNNER.BASE, launch=self.launcher, saved_world=Mock(return_value=self.save)))
        install(patch.dict(RUNNER.SLOT, receipt_directory=self.receipt_dir, reserve_runtime=self.reserve,
                           discard_runtime=self.discard, log_tail=lambda path, _: self.desktop
                           if path.name == 'desktop.txt' else 'client diagnostic'))
        install(patch.dict(RUNNER.CONTRACT, publish=self.publish))
        install(patch.object(Path, 'rglob', return_value=[self.profile / 'mods' / name for name in RUNNER.STAGED.values()]))
        install(redirect_stdout(StringIO()))
        install(redirect_stderr(StringIO()))

    def launch(self, root, cache, expected, paths, receipt, **kwargs):
        receipt.update(launch_attempted=True, exit_code=0)
        proof = envelope(self.args.lanes)
        proof['run'] = receipt['run']
        self.files[self.profile / RUNNER.PROOF_FILE] = json.dumps(proof).encode()
        for name in RUNNER.client_lanes(self.args.lanes):
            self.files[self.profile / f'r72-{name}.png'] = framebuffer()

    def read(self, path, limit):
        if path not in self.files:
            raise FileNotFoundError(path.name)
        data = self.files[path]
        self.assertLessEqual(len(data), limit)
        return data

    def publish(self, root, path, data):
        if path == self.failing_output:
            raise OSError(f'cannot publish {path.name}')
        self.assertNotIn(path, self.files)
        self.events.append(path.name)
        self.files[path] = data

    def receipt(self):
        return json.loads(self.files[self.out])

    def test_preflight_rejects_missing_receipt_directory_without_reserving(self):
        with patch.object(Path, 'is_dir', return_value=False), self.assertRaisesRegex(ValueError, 'receipts directory'):
            RUNNER.run(self.args)
        self.reserve.assert_not_called()
        self.launcher.assert_not_called()

    def test_preflight_rejects_selected_checker_without_client_entrypoint(self):
        self.contracts.side_effect = lambda name: {'validate': Mock()}
        with self.assertRaisesRegex(ValueError, 'centrifuge.*validate_client'):
            RUNNER.run(self.args)
        self.reserve.assert_not_called()
        self.launcher.assert_not_called()

    def test_success_publishes_receipt_last_then_discards_and_replays(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        self.reserve.assert_called_once_with(HERE)
        self.discard.assert_called_once()
        frames = [RUNNER.frame_path(self.out, name) for name in self.args.lanes]
        self.assertEqual(self.events, [self.trace.name, *(path.name for path in frames), self.out.name, 'discard'])
        self.assertEqual(self.receipt()['save_sha256'], self.save)
        self.assertEqual(RUNNER.replay(self.args), 0)
        self.files[frames[0]] = framebuffer(zlib.compress((b'\x00' + bytes(reversed(range(256))) * 12) * 768))
        with self.assertRaisesRegex(ValueError, 'Framebuffer checksum changed'):
            RUNNER.replay(self.args)

    def test_server_only_selection_needs_no_client_contract_or_frame(self):
        self.args.lanes = ['courier']
        self.contracts.side_effect = lambda name: {'validate': validators(name)['validate']}
        self.assertEqual(RUNNER.run(self.args), 0)
        self.contracts.assert_called_once_with('courier')
        self.assertEqual(self.events, [self.trace.name, self.out.name, 'discard'])
        self.assertEqual(self.receipt()['frames'], {})
        self.assertEqual(RUNNER.replay(self.args), 0)

    def test_replay_rejects_non_object_receipt_and_malformed_exit_witness(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        receipt = self.receipt()
        for value in ([], {**receipt, 'desktop_witness': 1}, {**receipt, 'frames': []}):
            with self.subTest(value=type(value)), self.assertRaises(ValueError):
                self.files[self.out] = json.dumps(value).encode()
                RUNNER.replay(self.args)

    def test_bad_first_frame_does_not_lose_second_frame_or_save_hashes(self):
        def launch(*args, **kwargs):
            self.launch(*args, **kwargs)
            del self.files[self.profile / 'r72-centrifuge.png']
        self.launcher.side_effect = launch
        self.assertEqual(RUNNER.run(self.args), 1)
        result = self.receipt()
        self.assertEqual(result['status'], 'FAIL')
        self.assertEqual(set(result['lane_failures']), {'centrifuge/client'})
        self.assertEqual(list(result['frames']), ['beepedia'])
        self.assertEqual(result['save_sha256'], self.save)
        self.assertEqual(result['disposition'], 'discard_after_receipt')
        self.discard.assert_called_once()

    def test_malformed_client_row_is_a_failure_without_losing_sibling_evidence(self):
        def launch(*args, **kwargs):
            self.launch(*args, **kwargs)
            path = self.profile / RUNNER.PROOF_FILE
            proof = json.loads(self.files[path])
            proof['client']['centrifuge'] = None
            self.files[path] = json.dumps(proof).encode()
        self.launcher.side_effect = launch
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(set(self.receipt()['lane_failures']), {'centrifuge/client'})
        self.assertEqual(list(self.receipt()['frames']), ['beepedia'])
        self.discard.assert_called_once()

    def test_trace_or_frame_publication_failure_retains_originals_despite_failure_receipt(self):
        for path in (self.trace, RUNNER.frame_path(self.out, 'centrifuge')):
            with self.subTest(artifact=path.name):
                self.files.clear()
                self.failing_output = path
                self.assertEqual(RUNNER.run(self.args), 1)
                result = self.receipt()
                self.assertEqual(result['disposition'], 'retain')
                self.assertEqual(set(result['publication_failures']), {path.name})
                self.assertIn('beepedia', result['frames'])
                self.discard.assert_not_called()

    def test_final_receipt_publication_failure_retains_slot(self):
        self.failing_output = self.out
        with self.assertRaisesRegex(OSError, 'cannot publish'):
            RUNNER.run(self.args)
        self.discard.assert_not_called()

    def test_setup_failure_before_attempt_discards_only_after_failure_receipt(self):
        self.launcher.side_effect = OSError('profile preparation failed')
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(self.events, [self.out.name, 'discard'])
        self.assertFalse(self.receipt()['launch_attempted'])
        self.assertEqual(self.receipt()['disposition'], 'discard_after_receipt')

    def test_no_confirmed_exit_skips_archiving_and_retains_slot(self):
        self.desktop = 'Private child PID: 1\n'
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(self.events, [self.out.name])
        self.assertEqual(self.receipt()['disposition'], 'retain')
        self.discard.assert_not_called()

    def test_interrupted_launch_leaves_a_failure_receipt_without_claiming_exit(self):
        def interrupted(root, cache, expected, paths, receipt, **kwargs):
            receipt['launch_attempted'] = True
            raise KeyboardInterrupt
        self.launcher.side_effect = interrupted
        try:
            result = RUNNER.run(self.args)
        except KeyboardInterrupt:
            self.fail('Launch interruption escaped instead of leaving a failure receipt')
        self.assertEqual(result, 1)
        self.assertIn('KeyboardInterrupt', self.receipt()['error'])
        self.assertEqual(self.receipt()['disposition'], 'retain')
        self.discard.assert_not_called()


if __name__ == '__main__':
    unittest.main()
