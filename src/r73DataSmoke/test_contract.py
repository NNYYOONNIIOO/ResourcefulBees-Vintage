"""In-memory R73 launcher contracts: no Java, games, Gradle, slots or test directories."""
from contextlib import ExitStack, contextmanager, redirect_stderr, redirect_stdout
from hashlib import sha256
import importlib.util
from io import BytesIO, StringIO
import json
from pathlib import Path
import subprocess
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location('r73_release', HERE / 'run-release.py')
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)
NONCE = 'ab' * 16
PLAYER = '01a69d3f-4c9c-4bc2-8a60-ad4b02f21cd3'


def proof(phase, nonce=NONCE):
    return {'schema': RUNNER.SCHEMA, 'run': nonce, 'phase': phase, 'status': 'COMPLETE', 'world': RUNNER.WORLD,
            'player': PLAYER, 'world_tick': 40 if phase == 'write' else 85,
            'lanes': {lane: {'status': 'PASS', 'evidence': {'lane': lane, 'observation': phase}} for lane in RUNNER.LANES}}


def launch_witness(pid, code):
    return f'Private child PID: {pid}\nPrivate child exit: {code}\n'.encode()


def jar(entries):
    store = BytesIO()
    with ZipFile(store, 'w') as result:
        for name, data in entries.items():
            result.writestr(name, data)
    return ZipFile(store)


class EvidenceContract(unittest.TestCase):
    def test_stock_no_jei_pins(self):
        self.assertEqual(RUNNER.STAGED, {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar',
                                         'probe': 'rb-r73-data.jar'})
        pins = RUNNER.hashes('a' * 64, 'b' * 64)
        self.assertEqual(pins['installer'], 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76')
        self.assertEqual(pins['ffd'], '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')
        self.assertEqual(set(pins), {'installer', *RUNNER.STAGED})

    def test_archive_preflight_requires_isolated_java8_srg_witnesses_and_production(self):
        header = RUNNER.JAVA_8_CLASS
        port_class, main_class = RUNNER.CONTRACT['PORT'], RUNNER.MAIN + '.class'
        port = {port_class: header + b'func_180639_a'}
        probe = {name + '.class': header + b'witness' for name in RUNNER.CLASSES}
        probe[main_class] += b'func_71410_x'
        with jar(port) as p, jar(probe) as s:
            RUNNER.verify_archives(p, s)
        # Coremod or mixin metadata is not mined for tokens: the outer probe or its inner classes must be SRG.
        broken = ({'x/Other.class': header + b'foreign'}, {main_class: header + b'getMinecraft'},
                  {main_class: b'\xca\xfe\xba\xbe\x00\x00\x00\x41wrong JVM'})
        for extra in broken:
            with self.subTest(extra=extra), jar(port) as p, jar(probe | extra) as s, self.assertRaises(ValueError):
                RUNNER.verify_archives(p, s)
        for change in ({}, {main_class: probe[main_class]}, {port_class: header + b'onBlockActivated'}):
            with self.subTest(change=change), jar(change) as p, jar(probe) as s, self.assertRaises(ValueError):
                RUNNER.verify_archives(p, s)
        for name in RUNNER.CLASSES:
            with self.subTest(name=name), jar(port) as p, jar({k: v for k, v in probe.items() if k != name + '.class'}) as s:
                with self.assertRaisesRegex(ValueError, 'Missing R73 witness classes'):
                    RUNNER.verify_archives(p, s)

    def test_valid_envelope_and_complete_with_two_independent_failures(self):
        parsed, errors, malformed = RUNNER.validate_trace(RUNNER.json_bytes(proof('write')), NONCE, 'write')
        self.assertEqual(parsed, proof('write'))
        self.assertEqual((errors, malformed), ({}, []))
        parsed['lanes'] = {lane: {'status': 'FAIL', 'error': f'no {lane}'} for lane in RUNNER.LANES}
        _, errors, malformed = RUNNER.validate_trace(RUNNER.json_bytes(parsed), NONCE, 'write')
        self.assertEqual(errors, {'write/worldgen': 'no worldgen', 'write/crafting': 'no crafting'})
        self.assertFalse(malformed)

    def test_bad_nonce_phase_world_uuid_clock_or_lane_set(self):
        for bad in ({'schema': RUNNER.RECEIPT}, {'run': 'ac' * 16}, {'phase': 'write'}, {'world': 'other'},
                    {'player': 'short'}, {'player': '00000000-0000-0000-0000-000000000000'}, {'world_tick': True},
                    {'world_tick': 0}, {'world_tick': 2**63}, {'world_tick': '85'}, {'lanes': {'crafting': {}}}):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                RUNNER.validate_trace(RUNNER.json_bytes(proof('read') | bad), NONCE, 'read')
        with self.assertRaisesRegex(ValueError, 'sidecar failed: no player'):
            RUNNER.validate_trace(RUNNER.json_bytes({'schema': RUNNER.SCHEMA, 'run': NONCE, 'phase': 'read',
                                                     'status': 'FAIL', 'error': 'no player'}), NONCE, 'read')

    def test_invalid_json_or_evidence_bounds(self):
        for raw in (b'[]\n', b'{"x":1,"x":2}\n', b'{"bad":Infinity}\n', b'{"bad":1e999}\n', b'{}', b'\xff\n',
                    b' ' * RUNNER.LIMIT + b'{}\n'):
            with self.subTest(prefix=raw[:40]), self.assertRaises(ValueError):
                RUNNER.validate_trace(raw, NONCE, 'write')

    def test_malformed_lane_does_not_hide_its_sibling_reason(self):
        observed = proof('read')
        observed['lanes']['worldgen'] = {'status': 'PASS', 'evidence': []}
        observed['lanes']['crafting'] = {'status': 'FAIL', 'error': 'bad recipe'}
        _, errors, malformed = RUNNER.validate_trace(RUNNER.json_bytes(observed), NONCE, 'read')
        self.assertEqual(malformed, ['worldgen'])
        self.assertEqual(errors['read/crafting'], 'bad recipe')
        self.assertIn('Invalid lane row', errors['read/worldgen'])

    def test_save_receipt_requires_realistic_relative_names_and_full_hashes(self):
        good = {'level.dat': 'a' * 64, 'region/r.-3.2.mca': 'b' * 64}
        self.assertTrue(RUNNER.valid_save(good))
        for value in ({}, {'level.dat': good['level.dat']}, {'region/r.-3.2.mca': 'b' * 64},
                      good | {'region/../../p.mca': 'c' * 64}, good | {'region/r.-3.2.mca': 'b' * 63},
                      good | {'region/r.-3.2.mca': True}, list(good)):
            with self.subTest(value=value):
                self.assertFalse(RUNNER.valid_save(value))


class OrchestrationContract(unittest.TestCase):
    """Model the BASE stage, two child processes and owned filesystem without using them."""

    def setUp(self):
        virtual = RUNNER.BASE['VALIDATION'] / 'tmp' / 'r73-contract-virtual'
        self.scratch, self.directory = virtual / 'run', virtual / 'receipts'
        self.root = self.scratch / RUNNER.SLOT['SLOT']
        self.profile = self.root / 'client'
        self.world = self.profile / 'saves' / RUNNER.WORLD
        self.receipt = self.directory / 'r73-contract.json'
        self.trace = {phase: RUNNER.trace_path(self.receipt, phase) for phase in RUNNER.PHASES}
        self.proof_file = {phase: self.profile / file for phase, file in RUNNER.PROOF_FILES.items()}
        self.args = SimpleNamespace(gradle_home=HERE, port_sha256='a' * 64, probe_sha256='b' * 64,
                                    receipt_name=self.receipt.name, receipt=self.receipt)
        self.pins = RUNNER.hashes(self.args.port_sha256, self.args.probe_sha256)
        self.paths = {key: HERE / (key + '.jar') for key in self.pins}
        self.files, self.dirs, self.events = {}, {self.scratch, self.directory}, []
        self.native_region = self.world / 'region/r.-1.2.mca'
        self.output_collision = None
        self.inventory = []
        self.trace_mutator = lambda phase, p: p
        self.publish_hook = lambda _: None
        self.time_out_read = False
        self.writer_exit_code = 0
        self.writer_witness = launch_witness(100, 0)
        self.reader_witness = launch_witness(200, 0)
        self.identity = object()
        for key, path in self.paths.items():
            self.files[path] = self.pins[key].encode('ascii')
        self.prepare = {lane: Mock(side_effect=lambda profile, lane=lane: self.prepare_fixture(lane, profile))
                        for lane in RUNNER.LANES}
        self.validators = {lane: Mock(side_effect=lambda w, r, wm, rm, lane=lane: self.validate_lane(lane, w, r, wm, rm))
                           for lane in RUNNER.LANES}
        self.base = Mock(side_effect=self.base_launch)
        self.process = Mock(side_effect=self.read_process)
        self.reserve = Mock(side_effect=self.reserve_slot)
        self.discard = Mock(side_effect=self.discard_slot)
        self.contract = Mock(side_effect=lambda lane: {'prepare': self.prepare[lane], 'validate_pair': self.validators[lane]})
        stack = ExitStack()
        self.addCleanup(stack.close)
        install = stack.enter_context
        install(patch.multiple(RUNNER, SCRATCH=self.scratch,
                               os=SimpleNamespace(name='nt', environ={'Path': 'keep', '_Java_Options': 'leak', 'TEMP': 'leak'}),
                               exists=lambda p: p in self.files or p in self.dirs, plain=self.plain,
                               inputs=Mock(return_value=(HERE, self.paths)), pin=self.pin, read_contract=self.contract))
        install(patch.dict(RUNNER.BASE, launch=self.base))
        install(patch.dict(RUNNER.STOCK, sha=lambda path, _: sha256(self.files[path]).hexdigest()))
        install(patch.dict(RUNNER.SLOT, reserve_runtime=self.reserve, discard_runtime=self.discard,
                           log_tail=lambda path, limit: self.files[path][-limit:].decode() if path in self.files else None))
        install(patch.dict(RUNNER.CONTRACT, publish=self.publish))
        install(patch.object(RUNNER.subprocess, 'run', self.process))
        install(patch.object(RUNNER.subprocess, 'CREATE_NO_WINDOW', 0x08000000, create=True))
        install(patch.object(Path, 'resolve', lambda path, strict=False: path.absolute()))
        install(patch.object(Path, 'is_dir', lambda path: path in self.dirs))
        install(patch.object(Path, 'open', lambda path, mode: self.open(path, mode)))
        install(patch.object(Path, 'glob', lambda path, _: iter(p for p in self.files if p.parent == path and p.suffix == '.mca')))
        install(patch.object(Path, 'rglob', lambda path, _: iter(p for p in (*self.dirs, *self.files) if path in p.parents)))
        install(redirect_stdout(StringIO()))
        install(redirect_stderr(StringIO()))

    def plain(self, path, *, directory=False):
        if directory and path in self.dirs:
            return 0
        if not directory and path in self.files:
            return len(self.files[path])
        raise FileNotFoundError(path.name)

    def pin(self, path, digest):
        if self.files.get(path) != digest.encode('ascii'):
            raise ValueError(f'Unexpected SHA-256: {path}')

    @contextmanager
    def open(self, path, mode):
        if mode == 'rb':
            if path not in self.files:
                raise FileNotFoundError(path.name)
            yield BytesIO(self.files[path])
            return
        self.assertEqual(mode, 'xb')
        if path in self.files:
            raise FileExistsError(path.name)
        output = BytesIO()
        self.files[path] = b''
        try:
            yield output
        finally:
            self.files[path] = output.getvalue()

    def reserve_slot(self, scratch):
        self.assertEqual(scratch, self.scratch)
        self.assertNotIn(self.root, self.dirs)
        self.dirs.add(self.root)
        return self.root, self.identity

    def discard_slot(self, scratch, root, identity):
        self.assertEqual((scratch, root, identity), (self.scratch, self.root, self.identity))
        self.assertIn(self.receipt, self.files)
        self.events.append('discard')
        self.files = {p: data for p, data in self.files.items() if root not in p.parents}
        self.dirs = {p for p in self.dirs if p != root and root not in p.parents}

    def prepare_fixture(self, lane, profile):
        self.assertEqual(profile, self.profile)
        # A fixture pack can own the save directory before any native world data exists.
        self.dirs.add(self.world)
        self.files[self.world / f'datapacks/{lane}/pack.mcmeta'] = b'configured pack'
        self.inventory.append(('prepare', lane))

    def validate_lane(self, lane, w, r, wm, rm):
        self.assertEqual((w, r), ({'lane': lane, 'observation': 'write'}, {'lane': lane, 'observation': 'read'}))
        self.assertEqual((wm['phase'], rm['phase']), RUNNER.PHASES)
        for meta in (wm, rm):
            self.assertEqual((meta['run'], meta['world'], meta['player']), (self.nonce, RUNNER.WORLD, PLAYER))
            self.assertNotIn('lanes', meta)
        return None

    def publish(self, root, path, raw):
        self.assertEqual(root, self.root)
        if path == self.output_collision or path in self.files:
            raise FileExistsError(path.name)
        self.files[path] = raw
        self.events.append(path.name)
        self.publish_hook(path)

    def base_launch(self, root, cache, pins, paths, state, *, staged, configure, switches):
        self.assertEqual((root, cache, pins, paths), (self.root, HERE, self.pins, self.paths))
        self.assertEqual(staged, RUNNER.STAGED)
        self.dirs.update((self.profile, self.profile / 'mods'))
        for key, name in staged.items():
            self.files[self.profile / 'mods' / name] = self.files[paths[key]]
        self.nonce = state['run']
        configure(self.profile, paths, state)
        self.assertEqual(self.files[self.profile / RUNNER.MARKER], (self.nonce + '\n').encode('ascii'))
        state.update(launch_attempted=True, exit_code=self.writer_exit_code, java_version=RUNNER.JAVA_VERSION)
        self.inventory.append('write JVM')
        self.files[self.root / 'desktop.txt'] = self.writer_witness
        vm_args = switches(self.profile, self.nonce)
        self.assertEqual(vm_args, ['-Drb.r73Data.enabled=true', f'-Drb.r73Data.run={self.nonce}',
                                  f'-Drb.r73Data.profile={self.profile}', '-Drb.r73Data.phase=write'])
        spec = {'executable': 'pinned java 8u202', 'cwd': str(self.profile), 'environment': {'TMP': str(self.root / 'tmp')},
                'args': ['-Xmx2G', *vm_args, '-cp', 'stock classpath', 'net.minecraft.launchwrapper.Launch', '--gameDir', str(self.profile)]}
        self.files[self.root / 'spec.json'] = RUNNER.json_bytes(spec)
        self.files[self.proof_file['write']] = RUNNER.json_bytes(self.trace_mutator('write', proof('write', self.nonce)))
        self.dirs.add(self.world / 'region')
        self.files[self.world / 'level.dat'] = b'writer level'
        self.files[self.native_region] = b'\0' * 8192 + b'writer chunk'
        self.writer_profile = {p: data for p, data in self.files.items() if self.profile in p.parents}

    def read_process(self, argv, *, cwd, env, stdout, **kwargs):
        self.assertEqual(cwd, self.root)
        self.assertEqual(argv[1:3], ['-B', str(RUNNER.BASE['LAUNCHER'])])
        self.assertEqual(argv[4], str(self.root / 'client-read.log'))
        self.assertEqual(env['TEMP'], str(self.root / 'tmp'))
        self.assertEqual(env['APPDATA'], str(self.root / 'home'))
        self.assertEqual(env['Path'], 'keep')
        self.assertNotIn('_Java_Options', env)
        self.assertEqual(kwargs['timeout'], 465)
        original = json.loads(self.files[self.root / 'spec.json'])
        original['args'] = [a if a != '-Drb.r73Data.phase=write' else '-Drb.r73Data.phase=read' for a in original['args']]
        self.assertEqual(json.loads(self.files[Path(argv[3])]), original)
        self.assertEqual(self.files[self.proof_file['write']], self.files[self.trace['write']])
        self.assertNotIn(self.receipt, self.files)
        # No request file, reconfiguration, refresh of staged mods or mutation of the writer's live profile.
        self.assertEqual({p: data for p, data in self.files.items() if self.profile in p.parents}, self.writer_profile)
        self.inventory.append('read JVM')
        if self.time_out_read:
            stdout.write(b'Private child PID: 200\n')
            raise subprocess.TimeoutExpired(argv, kwargs['timeout'])
        stdout.write(self.reader_witness)
        self.files[self.proof_file['read']] = RUNNER.json_bytes(self.trace_mutator('read', proof('read', self.nonce)))
        self.files[self.world / 'level.dat'] = b'reader level'
        return SimpleNamespace(returncode=0)

    def result(self):
        return json.loads(self.files[self.receipt])

    def change_receipt(self, change):
        result = self.result()
        change(result)
        self.files[self.receipt] = RUNNER.json_bytes(result)

    def change_archived_trace(self, phase, change):
        draft = json.loads(self.files[self.trace[phase]])
        change(draft)
        raw = RUNNER.json_bytes(draft)
        self.files[self.trace[phase]] = raw
        def update(receipt):
            receipt['phases'][phase]['trace']['sha256'] = sha256(raw).hexdigest()
            if phase == 'write':
                receipt['before_read']['write_trace_sha256'] = sha256(raw).hexdigest()
        self.change_receipt(update)

    def test_reuse_publish_then_clear_and_replay_without_slot_or_provisioning(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        self.assertEqual(self.inventory, [('prepare', 'worldgen'), ('prepare', 'crafting'), 'write JVM', 'read JVM'])
        self.assertEqual(self.events, [self.trace['write'].name, self.trace['read'].name, self.receipt.name, 'discard'])
        self.assertNotIn(self.root, self.dirs)
        result = self.result()
        self.assertEqual(result['before_read'], {'save_sha256': result['phases']['write']['save_sha256'],
                                                 'write_trace_sha256': sha256(self.files[self.trace['write']]).hexdigest()})
        self.assertNotEqual(result['phases']['write']['save_sha256']['level.dat'], result['phases']['read']['save_sha256']['level.dat'])
        self.contract.side_effect = lambda lane: {'validate_pair': self.validators[lane]}  # verify has no prepare requirement
        self.assertEqual(RUNNER.replay(self.args), 0)
        self.base.assert_called_once()
        self.process.assert_called_once()
        for lane in RUNNER.LANES:
            self.prepare[lane].assert_called_once_with(self.profile)
            self.assertEqual(self.validators[lane].call_count, 2)

    def test_existing_output_is_never_overwritten(self):
        for output in (self.receipt, *self.trace.values()):
            with self.subTest(output=output):
                self.files[output] = b'older immutable output'
                with self.assertRaisesRegex(ValueError, 'already exists'):
                    RUNNER.run(self.args)
                self.assertEqual(self.files.pop(output), b'older immutable output')
        self.reserve.assert_not_called()
        self.base.assert_not_called()

    def test_needs_both_checker_hooks_before_reserving(self):
        self.contract.side_effect = lambda lane: {'validate_pair': self.validators[lane]}
        with self.assertRaisesRegex(ValueError, 'worldgen: missing lane hook prepare'):
            RUNNER.run(self.args)
        self.reserve.assert_not_called()

    def test_fixture_pack_does_not_permit_native_state_before_write(self):
        for relative in ('level.dat', 'level.dat_old', 'region'):
            with self.subTest(relative=relative):
                self.files[self.world / relative] = b'pre-existing save'
                self.assertEqual(RUNNER.run(self.args), 1)
                self.assertIn('pre-existing native world data', self.result()['error'])
                self.assertFalse(self.result()['phases']['write']['launch_attempted'])
                del self.files[self.receipt]
                self.assertNotIn(self.world / relative, self.files)
        self.process.assert_not_called()

    def test_jei_in_an_extra_mod_slot_fails_before_first_child(self):
        def add_jei(profile):
            self.dirs.add(profile / 'mods/1.12.2')
            self.files[profile / 'mods/1.12.2/JEI.ZIP'] = b'not staged by BASE'
        self.prepare['crafting'].side_effect = add_jei
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('Unexpected staged mods', self.result()['error'])
        self.assertFalse(self.result()['phases']['write']['launch_attempted'])

    def test_missing_native_region_prevents_read(self):
        self.publish_hook = lambda path: self.files.pop(self.native_region) if path == self.trace['write'] else None
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('Missing native Anvil save hashes', self.result()['error'])
        self.process.assert_not_called()

    def test_tampered_save_is_not_reopened(self):
        real_hash = RUNNER.native_save
        def snapshot(profile):
            hashes = real_hash(profile)
            self.files[self.world / 'level.dat'] = b'changed after snapshot'
            return hashes
        with patch.object(RUNNER, 'native_save', snapshot):
            self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('Native writer save changed', self.result()['error'])
        self.process.assert_not_called()

    def test_writer_proof_and_archive_must_both_match_at_reopen(self):
        for target in (self.proof_file['write'], self.trace['write']):
            def edit(path):
                if path == self.trace['write']:
                    self.files[target] += b' '
            with self.subTest(target=target):
                self.publish_hook = edit
                self.assertEqual(RUNNER.run(self.args), 1)
                self.assertIn('Original writer proof differs', self.result()['error'])
                del self.files[self.receipt]
                del self.files[self.trace['write']]
        self.process.assert_not_called()

    def test_original_writer_must_also_survive_read_unchanged(self):
        self.publish_hook = lambda path: self.files.pop(self.proof_file['write']) if path == self.trace['read'] else None
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('r73-data-write.json', self.result()['error'])
        self.process.assert_called_once()

    def test_valid_lane_failure_allows_other_pair_work_but_prevents_pass(self):
        def fail_one(phase, value):
            value['lanes']['worldgen'] = {'status': 'FAIL', 'error': f'{phase} worldgen failed'}
            return value
        self.trace_mutator = fail_one
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(self.result()['lane_failures'], {'write/worldgen': 'write worldgen failed',
                                                          'read/worldgen': 'read worldgen failed'})
        self.process.assert_called_once()
        self.validators['worldgen'].assert_not_called()
        self.validators['crafting'].assert_called_once()
        with self.assertRaisesRegex(ValueError, 'Not a pinned successful'):
            RUNNER.replay(self.args)

    def test_malformed_writer_input_is_archived_but_not_reopened(self):
        self.trace_mutator = lambda phase, value: value | {'lanes': {lane: None for lane in RUNNER.LANES}}
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('Malformed writer rows', self.result()['error'])
        self.assertIn(self.trace['write'], self.files)
        self.process.assert_not_called()

    def test_both_pair_checker_failures_are_reported(self):
        self.validators['worldgen'].side_effect = ValueError('no admitted bee')
        self.validators['crafting'].side_effect = None
        self.validators['crafting'].return_value = False
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(self.result()['lane_failures'], {'pair/worldgen': 'ValueError: no admitted bee',
                                                          'pair/crafting': 'ValueError: Checker returned false'})

    def test_without_writer_exit_witness_never_archive_relaunch_or_discard(self):
        self.writer_witness = b'Private child PID: 100\n'
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertEqual(self.events, [self.receipt.name])
        self.assertEqual(self.result()['disposition'], 'retain')
        self.assertIn(self.proof_file['write'], self.files)
        self.process.assert_not_called()
        self.discard.assert_not_called()

    def test_confirmed_nonzero_writer_exit_archives_failure_but_cannot_reopen(self):
        self.writer_exit_code = 1
        self.writer_witness = launch_witness(100, 1)
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('did not exit normally', self.result()['error'])
        self.assertEqual(self.events, [self.trace['write'].name, self.receipt.name, 'discard'])
        self.process.assert_not_called()

    def test_reader_timeout_retains_original_slot_and_writer_trace(self):
        self.time_out_read = True
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('TimeoutExpired', self.result()['error'])
        self.assertEqual(self.events, [self.trace['write'].name, self.receipt.name])
        self.assertEqual(self.result()['disposition'], 'retain')
        self.assertIn(self.proof_file['write'], self.files)
        self.discard.assert_not_called()

    def test_a_trace_publication_collision_preserves_owned_sources(self):
        self.output_collision = self.trace['read']
        self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn(self.trace['read'].name, self.result()['publication_failures'])
        self.assertEqual(self.result()['disposition'], 'retain')
        self.assertIn(self.proof_file['read'], self.files)
        self.discard.assert_not_called()

    def test_interruption_during_trace_publication_preserves_originals(self):
        def interrupted(root, path, raw):
            if path == self.trace['read']:
                raise KeyboardInterrupt
            self.publish(root, path, raw)
        with patch.dict(RUNNER.CONTRACT, publish=interrupted):
            self.assertEqual(RUNNER.run(self.args), 1)
        self.assertIn('KeyboardInterrupt', self.result()['error'])
        self.assertIn(self.proof_file['read'], self.files)
        self.discard.assert_not_called()

    def test_final_receipt_publication_collision_never_cleans_up(self):
        self.output_collision = self.receipt
        with self.assertRaises(FileExistsError):
            RUNNER.run(self.args)
        self.assertEqual(self.events, [self.trace['write'].name, self.trace['read'].name])
        self.discard.assert_not_called()

    def test_replay_rejects_changed_trace_bytes(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        self.files[self.trace['read']] += b'\n'
        with self.assertRaisesRegex(ValueError, 'trace checksum changed'):
            RUNNER.replay(self.args)

    def test_replay_checks_player_and_strictly_increasing_ticks_even_with_matching_hashes(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        original = self.files.copy()
        for change in ({'world_tick': 40}, {'world_tick': 39}, {'player': '31a69d3f-4c9c-4bc2-8a60-ad4b02f21cd3'}):
            with self.subTest(change=change):
                self.files = original.copy()
                self.change_archived_trace('read', lambda value: value.update(change))
                with self.assertRaisesRegex(ValueError, 'same player/world at a later native tick'):
                    RUNNER.replay(self.args)

    def test_replay_rejects_complete_with_lane_failure_even_with_matching_hashes(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        self.change_archived_trace('write', lambda value: value['lanes'].update(worldgen={'status': 'FAIL', 'error': 'no bees'}))
        with self.assertRaisesRegex(ValueError, 'no bees'):
            RUNNER.replay(self.args)

    def test_replay_rejects_unbound_preopen_snapshot_missing_native_hashes_and_reused_pid(self):
        self.assertEqual(RUNNER.run(self.args), 0)
        original = self.files[self.receipt]
        for change in (lambda result: result['before_read'].update(write_trace_sha256='f' * 64),
                       lambda result: result['before_read'].update(save_sha256={}),
                       lambda result: result['phases']['read'].update(save_sha256={'level.dat': 'f' * 64}),
                       lambda result: result['phases']['read'].update(pid=100, desktop_witness=launch_witness(100, 0).decode())):
            self.files[self.receipt] = original
            self.change_receipt(change)
            with self.assertRaises(ValueError):
                RUNNER.replay(self.args)


if __name__ == '__main__':
    unittest.main()
