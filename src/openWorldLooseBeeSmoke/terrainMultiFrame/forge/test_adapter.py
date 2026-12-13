"""Synthetic, in-memory harness/archival counterexamples; no receipts or worlds are written."""

from pathlib import Path
import os
import unittest
from unittest.mock import patch

import adapter as a

RUN = '00000000-0000-4000-8000-000000000019'
PINS = {'forge': 'a' * 64, 'reference': 'b' * 64}
PLAIN = 'minecraft:plains'


class ForgePlatformTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.cache = Path(os.environ.get('RB_FORGE_TEST_GRADLE_HOME', str(Path.home() / '.gradle'))).resolve(strict=True)
        cls.cp = a.BASE['HEADLESS']['server_classpath'](cls.cache, a.PROFILE / a.JAR)
        cls.header = a.forge_manifest(cls.cp[1])
        cls.protocol = a.BASE['PROTOCOL'].read_bytes()

    def setUp(self):
        self.frame = a.C['read_frame']()
        self.spec = a.C['lane'](self.frame, 'forge', 1, 'N')
        self.identity = a.C['identity'](self.spec, RUN)
        pinset, self.pinset_sha = self.pinset_fixture()
        self.pinset_bytes = pinset
        self.inputs = self.frame['inputs_sha256']['forge'] | {'probe': PINS['forge']}
        self.blobs = {a.PROTOCOL: self.protocol, 'session.lock': (123).to_bytes(8, 'big')}
        self.exit = dict(child_pid=1234, child_exit_confirmed=True, jvm_exit=0)
        self.rec = self.identity | self.exit | dict(schema=a.C['RECEIPT_SCHEMA'], inputs_sha256=self.inputs,
                                                    status=a.C['READY'], error=None)
        self.platform = self.identity | self.exit | dict(schema=a.WORLD_SCHEMA, pinset_sha256=self.pinset_sha,
                        runtime=dict(path=str(a.SLOT), policy='discard_after_receipt'))
        x, z = self.spec['centers_xz'][0]
        data = self.identity | dict(schema=a.C['TERRAIN_SCHEMA'], source=a.C['SOURCE']['forge'], candidates=[{
            'center': dict(pos=[x, 64, z], biome=PLAIN, standing='dry_clear'),
            'cells': [dict(pos=[cx, 63, cz], biome=PLAIN) for cx, cz in a.C['columns']([x, z])],
        }])
        self.blobs['terrain.json'] = a.C['canonical'](data)
        self.result = a.C['check_terrain'](self.blobs['terrain.json'], self.spec, RUN)
        pre = dict(game_time=0, day_time=0, players=0, loaded_chunks=0, populated_chunks=0)
        self.src = self.identity | dict(schema=a.C['SOURCE_SCHEMA'], world=f'rb-loose-multi-{RUN}',
            dimension='minecraft:overworld', preset='normal', phase=a.C['PHASE']['forge'],
            terrain_sha256=self.result['terrain_sha256'], loaded_sha256={k: self.inputs[k] for k in ('rb', 'forge', 'ffd', 'probe')},
            before=pre, after=pre | {'loaded_chunks': self.result['forge_loaded_chunks']})
        self.emit_source_and_markers()
        paths = a.staged_paths(self.cp)
        self.launch = self.exit | dict(schema=a.LAUNCH_SCHEMA, cwd=str(a.PROFILE), gradle_home=str(self.cache),
                           forge_class_path=self.header, jvm_log_sha256=a.sha(self.blobs['jvm.log']),
                           argv=a.argv(Path(r'C:\jdk8\bin\java.exe'), self.cp, self.spec, RUN, PINS['forge'],
                                       a.BASE['REPO'] / 'src/openWorldBeeSmoke/log4j2.xml'),
                           inputs={k: dict(path=str(paths[k]), before_sha256=pin, after_sha256=pin)
                                   for k, pin in (self.inputs | {'protocol': a.C['BASE_PROTOCOL_SHA']}).items()})
        self.platform['world_files'] = {'session.lock': a.sha(self.blobs['session.lock'])}
        self.region = sorted(a.world_regions(self.spec, 1))[0]
        self.platform['world_files'][self.region] = a.sha(a.BASE['EMPTY_HEADER'])
        self.emit_launch_and_platform()

    def pinset_fixture(self):
        raw = a.C['canonical'](dict(schema=a.C['PINSET_SCHEMA'], frame_sha256=a.C['FRAME_SHA'],
                                    base_protocol_sha256=a.C['BASE_PROTOCOL_SHA'], probes_sha256=PINS))
        return raw, a.sha(raw)

    def emit_source_and_markers(self):
        raw = a.C['canonical'](self.src)
        self.blobs['terrain-source.json'] = raw
        markers = a.C['markers'](self.spec, RUN, self.inputs, self.result, a.sha(raw))
        self.blobs['jvm.log'] = ('[Server thread/INFO]: ' + '\n[Server thread/INFO]: '.join(markers) + '\n').encode('utf-8')

    def emit_launch_and_platform(self):
        self.blobs['launch.json'] = a.C['canonical'](self.launch)
        self.platform['files'] = {k: a.sha(self.blobs[k]) for k in a.AUDIT_FILES if k in self.blobs}
        self.blobs['platform-receipt.json'] = a.C['canonical'](self.platform)

    def replay(self):
        self.rec['files'] = {k: a.sha(self.blobs[k]) for k in a.C['FILES'] if k in self.blobs}
        return a.replay(self.frame, self.spec, a.C['canonical'](self.rec), lambda k, n: self.blobs[k], PINS, self.pinset_sha)

    def test_bound_platform_replays_in_memory(self):
        result = self.replay()
        self.assertEqual(result['forge_platform_audit'], 'REPLAYED')
        self.assertEqual(result['forge_loaded_chunks'], 53)
        self.assertEqual(result['world_files'], self.platform['world_files'])

    def test_external_pinset_uses_exact_original_bytes(self):
        check = a.C['read_pinset']
        with patch.dict(check.__globals__, read_file=lambda path, limit: self.pinset_bytes):
            self.assertEqual(check(Path('memory'), self.pinset_sha), PINS)
            with self.assertRaisesRegex(ValueError, 'pinset bytes'):
                check(Path('memory'), '0' * 64)
        self.platform['pinset_sha256'] = '0' * 64
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'pinset, slot or observed PID'):
            self.replay()

    def test_raw_source_byte_change_with_same_json_rejected(self):
        self.blobs['terrain-source.json'] += b'\n'
        with self.assertRaisesRegex(ValueError, 'native markers'):
            self.replay()

    def test_wrong_loaded_prefix_or_population_rejected_even_if_rehashed(self):
        for field in ('loaded_chunks', 'populated_chunks'):
            with self.subTest(field=field):
                self.src['after'][field] += 1
                self.emit_source_and_markers()
                with self.assertRaisesRegex(ValueError, 'native after boundary'):
                    self.replay()
                self.src['after'][field] -= 1

    def test_wrong_lane_or_classpath_rejected_with_resealed_audit(self):
        command = self.launch['argv']
        band = command.index('-Drb.forgeTerrainMulti.band=N')
        command[band] = '-Drb.forgeTerrainMulti.band=F'
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'exact lane'):
            self.replay()
        command[band] = '-Drb.forgeTerrainMulti.band=N'
        cp_at = command.index('-cp') + 1
        command[cp_at] = os.pathsep.join(map(str, [Path(r'D:\wrong') / a.JAR, *self.cp[1:]]))
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'staged classpath'):
            self.replay()

    def test_input_after_run_mismatch(self):
        self.launch['inputs']['ffd']['after_sha256'] = '9' * 64
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'provenance: ffd'):
            self.replay()

    def test_missing_or_changed_audit(self):
        del self.blobs['platform-receipt.json']
        with self.assertRaisesRegex(ValueError, 'complete archive'):
            self.replay()
        self.emit_launch_and_platform()
        self.blobs['launch.json'] += b'\n'
        with self.assertRaisesRegex(ValueError, 'Changed Forge audit: launch.json'):
            self.replay()

    def test_wrong_pid_and_unconfirmed_exit_rejected(self):
        self.platform['child_pid'] = 9876
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'observed PID'):
            self.replay()
        self.rec.update(child_exit_confirmed=False, jvm_exit=None)
        with self.assertRaisesRegex(ValueError, 'normal JVM exit'):
            self.replay()

    def test_child_capture_cannot_be_replaced_by_a_matching_common_and_platform_pid(self):
        self.rec['child_pid'] = self.platform['child_pid'] = 8675
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'Captured Forge child PID'):
            self.replay()
        self.rec['child_pid'] = self.platform['child_pid'] = self.launch['child_pid']
        self.blobs['jvm.log'] += b'normal post-complete line\n'
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'merged log disagrees'):
            self.replay()

    def test_world_audit_wrong_region_nonempty_header_and_bad_session(self):
        self.platform['world_files']['region/r.900.900.mca'] = self.platform['world_files'][self.region]
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'world-write footprint'):
            self.replay()
        del self.platform['world_files']['region/r.900.900.mca']
        expect = self.platform['world_files'][self.region]
        self.platform['world_files'][self.region] = 'f' * 64
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'empty Anvil lookup header'):
            self.replay()
        self.platform['world_files'][self.region] = expect
        self.blobs['session.lock'] = bytes(8)
        self.platform['world_files']['session.lock'] = a.sha(self.blobs['session.lock'])
        self.emit_launch_and_platform()
        with self.assertRaisesRegex(ValueError, 'session lock'):
            self.replay()

    def test_failed_is_not_native_exhaustion(self):
        self.rec.update(status=a.C['FAILED'], error='Synthetic provider rejected a column')
        with self.assertRaisesRegex(ValueError, 'FAILED is not a verified native terrain result'):
            self.replay()


if __name__ == '__main__':
    unittest.main()
