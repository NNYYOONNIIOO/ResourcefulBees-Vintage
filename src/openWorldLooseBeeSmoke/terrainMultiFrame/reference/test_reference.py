"""In-memory fixtures only. Never produce a lane receipt, cache pinset, slot or world on disk."""

import json
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest

A = SimpleNamespace(**runpy.run_path(str(Path(__file__).resolve().with_name('run.py'))))
C, P = A.C, A.P
RUN = '00000000-0000-0000-0000-00000000000b'
FAKE_PIN = 'b' * 64
PID = 12804
PLAINS, OTHER = 'minecraft:plains', 'minecraft:forest'


class ReferenceContract(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.frame, cls.frame_raw, cls.protocol = A.frozen_inputs()

    def setUp(self):
        self.lane = C.lane(self.frame, 'reference', 1, 'M')
        self.identity = C.identity(self.lane, RUN)
        self.inputs = self.frame['inputs_sha256']['reference'] | {'probe': FAKE_PIN}
        build = P.default_build(P.REBUILD)
        classes, resources = (build / 'classes/java/main', build / 'resources/main')
        cp = [classes, resources, *(build / 'pure-fixture' / value for value in (P.PATCHED, P.UNIVERSAL, P.OLYMPUS))]
        self.report = {'status': 'inputs_verified_not_launched', 'blockers': [],
                       'required_pins': {'fixed_jars_sha256': {getattr(P, v): self.inputs[k] for k, v in A.OLD.KEYS.items()}},
                       'verified': {'client_classpath_paths': list(map(str, cp))},
                       'plan': P.plan(A.DEFAULT_JAVA, classes, resources, cp, [], build / 'pure-fixture-assets', 'compact', P.DEFAULT_SCENES)}
        self.paths = A.expected_sources(self.report, self.frame)
        self.status = C.READY
        self.files = A.staged_files(self.report, self.lane, RUN, FAKE_PIN, self.frame_raw, self.protocol) | {
            'preflight.json': C.canonical(self.report),
            'desktop.txt': (b'Input desktop: Default; private child desktop: WinSta0\\RBJeiSmoke-' + b'1' * 32
                            + f'\r\nPrivate child PID: {PID}\r\nPrivate child exit: 0\r\n'.encode('ascii'))}
        self.terrain = self.identity | dict(schema=C.TERRAIN_SCHEMA, source=C.SOURCE['reference'], candidates=[])
        for i, (x, z) in enumerate(self.lane['centers_xz'][:2]):
            cells = [{'pos': [cx, 63, cz], 'biome': PLAINS if j < 38 + i else OTHER}
                     for j, (cx, cz) in enumerate(C.columns((x, z)))]
            self.terrain['candidates'].append(dict(center=dict(pos=[x, 64, z], biome=PLAINS, standing='dry_clear'), cells=cells))
        self.source = self.identity | dict(schema=C.SOURCE_SCHEMA, world=f'rb-loose-multi-{RUN}', dimension='minecraft:overworld',
            preset='normal', phase=C.PHASE['reference'], rb_code_source=self.paths['rb_classes'],
            loaded_sha256={k: self.inputs[k] for k in ('patched', 'neoforge', 'olympus', 'probe')}, before=A.OLD.BOUNDARY, after=A.OLD.BOUNDARY)
        self.runtime = self.identity | dict(schema=A.RUNTIME_SCHEMA, status=C.READY, active_mods=dict(A.MODS), code_sources=dict(self.paths),
                                            reader_counts={'columns': 104, 'centers': 2},
                                            seed_readback={'level': self.lane['seed'], 'options': self.lane['seed']})
        self.platform = self.identity | dict(schema=A.PLATFORM_SCHEMA, child_pid=PID, jvm_exit=0)
        self.seal_native()

    def seal_native(self):
        self.files['terrain.json'] = C.canonical(self.terrain)
        self.source['terrain_sha256'] = C.sha(self.files['terrain.json'])
        self.files['terrain-source.json'] = C.canonical(self.source)
        self.result = C.check_terrain(self.files['terrain.json'], self.lane, RUN)
        self.runtime.update(terrain_sha256=self.source['terrain_sha256'], source_sha256=C.sha(self.files['terrain-source.json']))
        self.files['terrain-runtime.json'] = C.canonical(self.runtime)
        start, end = C.markers(self.lane, RUN, self.inputs, self.result, self.runtime['source_sha256'])
        self.runtime_line = A.RUNTIME_MARK + b' ' + RUN.encode() + b' ' + C.sha(self.files['terrain-runtime.json']).encode() + b'\n'
        self.files['jvm.log'] = b'FIXTURE_ONLY: no game/process was run\n' + start.encode() + b'\n' + self.runtime_line + end.encode() + b'\n'

    def receipt(self, status, error):
        return self.identity | dict(schema=C.RECEIPT_SCHEMA, status=status, inputs_sha256=self.inputs,
                                    child_pid=PID, child_exit_confirmed=True, jvm_exit=0, error=error)

    def replay(self, platform_keys=None, after_hash=None):
        keys = A.EXTRAS if platform_keys is None else platform_keys
        self.platform['files'] = {name: C.sha(self.files[name]) for name in keys}
        self.files[A.PLATFORM] = C.canonical(self.platform)
        receipt = self.receipt(self.status, None) | {'files': {name: C.sha(self.files[name]) for name in C.FILES}}
        if after_hash is not None:
            after_hash()
        return A.replay_artifacts(self.frame, self.frame_raw, self.protocol, self.lane, C.canonical(receipt),
                                  lambda name, _: self.files[name], FAKE_PIN, lambda: self.report)

    def test_cold_replay_first_qualifying_and_exact_window(self):
        proof = self.replay()
        self.assertEqual((proof['status'], proof['candidate_count'], proof['column_count']), (C.READY, 2, 104))
        self.assertEqual(proof['survey'], {'cells': 52, 'focal_cells': 39})
        self.assertTrue(proof['platform_replayed'])
        self.assertFalse(proof['run_authorized'])

    def test_cold_replay_exhaustion_is_terrain_not_arrival(self):
        self.terrain['candidates'] = [dict(center=dict(pos=[x, 64, z], biome=OTHER, standing='dry_clear'),
                                          cells=[dict(pos=[cx, 63, cz], biome=OTHER) for cx, cz in C.columns((x, z))])
                                      for x, z in self.lane['centers_xz']]
        self.status = self.runtime['status'] = C.UNAVAILABLE
        self.runtime['reader_counts'] = {'columns': 624, 'centers': 12}
        self.seal_native()
        proof = self.replay()
        self.assertEqual((proof['status'], proof['candidate_count'], proof['column_count']), (C.UNAVAILABLE, 12, 624))
        self.assertNotIn('anchor', proof)

    def test_common_failure_is_never_an_observation_or_platform_pass(self):
        raw = C.canonical(self.receipt(C.FAILED, 'FIXTURE_ONLY: missing pre-init boundary') | {'files': {}})
        result = A.replay_artifacts(self.frame, self.frame_raw, self.protocol, self.lane, raw,
                                    lambda *_: self.fail('No artifact should be requested'), FAKE_PIN,
                                    lambda: self.fail('No live-success audit should be attempted'))
        self.assertEqual(result['status'], C.FAILED)
        self.assertFalse(result['platform_replayed'])

    def test_native_counts_cannot_claim_extra_or_coerce_boolean_or_float(self):
        for count in (True, 105, 104.0):
            with self.subTest(count=count):
                self.runtime['reader_counts']['columns'] = count
                self.seal_native()
                with self.assertRaisesRegex(ValueError, 'reader counts'):
                    self.replay()

    def test_seed_readback_must_not_round_or_use_old_seed(self):
        for wrong in (str(int(self.lane['seed']) + 1), 1313166164, int(self.lane['seed'])):
            with self.subTest(wrong=wrong):
                self.runtime['seed_readback']['options'] = wrong
                self.seal_native()
                with self.assertRaisesRegex(ValueError, 'world-seed readback'):
                    self.replay()

    def test_canonical_raw_source_must_name_exact_exploded_rb(self):
        # This suffix is intentionally enough for the common contract, not for the 26.3 host audit.
        self.source['rb_code_source'] = str(A.WORK / 'other-build/classes/java/main')
        self.seal_native()
        with self.assertRaisesRegex(ValueError, 'Common raw RB code source'):
            self.replay()

    def test_wrong_runtime_loaded_cached_jar_path_is_rejected(self):
        self.runtime['code_sources']['olympus'] = str(A.WORK / 'other-build' / P.OLYMPUS)
        self.seal_native()
        with self.assertRaisesRegex(ValueError, 'Loaded JAR/classes paths'):
            self.replay()

    def test_legacy_or_unexpected_mod_rejected_even_with_recomputed_hashes(self):
        self.runtime['active_mods']['rb26_loose_bee_terrain'] = '1.0.0'
        self.seal_native()
        with self.assertRaisesRegex(ValueError, 'Wrong 26.3 mods'):
            self.replay()

    def test_runtime_marker_must_bind_exact_bytes(self):
        self.files['terrain-runtime.json'] += b'\n'  # Same JSON and updated platform ledger; JVM marker is now stale.
        with self.assertRaisesRegex(ValueError, 'raw-byte binding'):
            self.replay()

    def test_duplicate_out_of_order_or_error_marker_rejected(self):
        original = self.files['jvm.log']
        for bad in (original.replace(self.runtime_line, self.runtime_line * 2),
                    original.replace(self.runtime_line, b'') + self.runtime_line,
                    original + A.RUNTIME_ERROR + b' followed completion\n'):
            with self.subTest(bad=bad[-95:]):
                self.files['jvm.log'] = bad
                with self.assertRaisesRegex(ValueError, 'runtime marker|reported an error'):
                    self.replay()

    def test_desktop_pid_and_exit_are_not_inferred_from_complete(self):
        original = self.files['desktop.txt']
        for bad in (original.replace(f': {PID}'.encode(), b': 42'), original.replace(b'exit: 0', b'exit: 259'),
                    original.replace(b'Input desktop: Default', b'Input desktop: RBJeiSmoke-' + b'1' * 32)):
            with self.subTest(bad=bad[-70:]):
                self.files['desktop.txt'] = bad
                with self.assertRaisesRegex(ValueError, 'private-desktop'):
                    self.replay()

    def test_platform_pid_strict_type_and_exit_match(self):
        for key, bad in (('child_pid', PID + 1), ('child_pid', float(PID)), ('jvm_exit', False), ('jvm_exit', 1)):
            with self.subTest(key=key, bad=bad):
                saved = self.platform[key]
                self.platform[key] = bad
                with self.assertRaisesRegex(ValueError, 'Platform process proof'):
                    self.replay()
                self.platform[key] = saved

    def test_derived_guard_pins_signed_seed_and_all_launch_properties(self):
        args = [json.loads(line) for line in self.files['java.args'].decode().splitlines()]
        props = [token for token in args if token.startswith('-Drb26.')]
        self.assertEqual([value.split('=', 1)[0] for value in props], ['-Drb26.multiTerrain.' + name
                         for name in ('game', 'run', 'probeSha', 'seedIndex', 'band')])
        self.assertEqual(self.files[A.GUARD].splitlines()[2], f'1 M {self.lane["seed"]}'.encode('ascii'))
        self.assertNotIn('1313166164', ' '.join(props))
        self.assertEqual(args[args.index('--username') + 1], 'RB26_Terrain')

    def test_legacy_args_or_rebound_staged_inputs_are_rejected(self):
        for name, replacement in (('java.args', self.report['plan']['files']['java.args'].encode()),
                                  ('spec.json', b'{}\n'), (A.GUARD, self.files[A.GUARD].replace(b'1 M ', b'1 F ')),
                                  ('frame.json', b'{}\n'), ('protocol.json', b'{}\n'), ('options.txt', b'renderDistance:2\n')):
            with self.subTest(name=name):
                saved, self.files[name] = self.files[name], replacement
                with self.assertRaisesRegex(ValueError, 'Archived staging input differs'):
                    self.replay()
                self.files[name] = saved

    def test_archived_preflight_cannot_select_another_cache(self):
        self.files['preflight.json'] = C.canonical(self.report | {'status': 'blocked'})
        with self.assertRaisesRegex(ValueError, 'Archived preflight differs'):
            self.replay()

    def test_ledger_rejects_missing_or_arbitrary_extra_and_digest_tampering(self):
        with self.assertRaisesRegex(ValueError, 'platform archive ledger'):
            self.replay([name for name in A.EXTRAS if name != 'desktop.txt'])
        self.files['extra.txt'] = b'anything'
        with self.assertRaisesRegex(ValueError, 'platform archive ledger'):
            self.replay([*A.EXTRAS, 'extra.txt'])
        with self.assertRaisesRegex(ValueError, 'Archived platform bytes differ'):
            self.replay(after_hash=lambda: self.files.update({'desktop.txt': b'Faked'}))

    def test_package_rejects_different_native_or_old_entrypoint(self):
        # Header-only fixture for container checks. The production build runs ASM on real class bytes separately.
        header = b'\xca\xfe\xba\xbe\x00\x00'
        native = {name: header + b'\x00\x45' for name in A.NATIVE}
        fixture = {name: header + b'\x00\x45' for name in A.MODERN_CLASSES} | {
            name: header + b'\x00\x34' for name in A.SHARED_CLASSES} | {
            A.RESOURCE: self.frame_raw, A.META: A.metadata(), A.MANIFEST: A.MANIFEST_BYTES}
        A.check_package(A.pack(fixture), self.frame_raw, native)
        changes = [({next(iter(native)): header + b'\x00\x45touched'}, 'Native column/zoom bytes'),
                   ({A.PACKAGE + 'TerrainScout.class': header + b'\x00\x45'}, 'Unexpected modern adapter JAR payload'),
                   ({A.RESOURCE: self.frame_raw + b'\n'}, 'Wrong embedded frame')]
        for update, error in changes:
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                A.check_package(A.pack(fixture | update), self.frame_raw, native)


if __name__ == '__main__':
    unittest.main()
