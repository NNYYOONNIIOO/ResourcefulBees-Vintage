"""In-memory host fixtures. No subprocess, staged save, or receipt is created."""

import copy
import json
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import run as scout

V, P = scout.V, scout.P
ID = '12345678-1234-4234-8234-123456789abc'
PROBE = 'a' * 64
DESKTOP = b'Private child PID: 53\r\nPrivate child exit: 0\r\n'


def report():
    build = P['default_build'](scout.BASELINE)
    cp = [build / path for path in ('classes/java/main', 'resources/main')]
    cp.extend(build / P[scout.KEYS[key]] for key in ('patched', 'neoforge', 'olympus'))
    pins = {P[scout.KEYS[key]]: hash_value for key, hash_value in V['PINS26'].items()}
    return dict(baseline=scout.BASELINE, status='inputs_verified_not_launched', blockers={},
                required_pins={'fixed_jars_sha256': pins}, verified={'client_classpath_paths': list(map(str, cp))},
                plan={'files': {'java.args': P['argfile'](['-Drb26.controller.game=ignored', '-Drb26.controller.profile=compact',
                    '-Drb26.controller.scenes=01', P['DEV_MAIN'], '--gameDir', (scout.SLOT / 'game').as_posix(),
                    '--username', 'RB26_Controller']), 'spec.json': '{"fixture":true}\n'}})


def capture(preflight, *, plains=True):
    rows = []
    biome = 'minecraft:plains' if plains else 'minecraft:forest'
    for x, z in V['CANDIDATES'][:1 if plains else len(V['CANDIDATES'])]:
        cells = [dict(pos=[x + dx, 64, z + dz], biome=biome) for dx, dz in V['OFFSETS']]
        rows.append(dict(center=dict(pos=[x, 65, z], biome=biome, standing='dry_clear'), cells=cells))
    terrain = V['encode'](dict(schema=V['TERRAIN'], side='reference', source=V['SCOUT_SOURCE']['reference'],
                               protocol_sha256=scout.PROTOCOL, world_seed=V['SEED'], artifacts=V['PINS26'], candidates=rows))
    status = 'ANCHOR_READY' if plains else 'UNAVAILABLE'
    hashes = {key: V['PINS26'][key] for key in ('patched', 'neoforge', 'olympus')}
    mods = {key: version for key, version in V['MODS26'].items() if key != 'rb26_open_world_loose_bee_smoke'}
    proof = dict(schema=scout.SOURCE_SCHEMA, run_id=ID, world='rb26-loose-terrain-' + ID, seed=V['SEED'],
                 dimension='minecraft:overworld', preset='normal', phase='pre_initialization_noise_column',
                 protocol_sha256=scout.PROTOCOL, status=status, candidate_count=len(rows), terrain_sha256=V['sha'](terrain),
                 before=scout.BOUNDARY, after=scout.BOUNDARY, active_mods=mods | {scout.MOD: '1.0.0'},
                 loaded_sha256=hashes | {'probe': PROBE}, code_sources=scout.fixed_sources(preflight))
    marker = (f'RB26_BLIND_TERRAIN BEGIN {ID} {PROBE}\r\n'
              f'[client] RB26_BLIND_TERRAIN COMPLETE {ID} {V["sha"](terrain)} {status} {len(rows)}\r\n').encode()
    return {'terrain-source.json': V['encode'](proof), 'terrain.json': terrain, 'client.log': marker}


class RunnerCases(unittest.TestCase):
    def setUp(self):
        self.report = report()
        self.blobs = capture(self.report)

    def verify_capture(self):
        return scout.validate_capture(self.blobs, ID, PROBE, self.report)

    def edit_source(self, change):
        value = json.loads(self.blobs['terrain-source.json'])
        change(value)
        self.blobs['terrain-source.json'] = V['encode'](value)

    def test_first_row_accepted(self):
        self.assertEqual(self.verify_capture()['anchor'], [0, 65, 0])

    def test_exhaustion_is_not_a_missing_anchor(self):
        self.blobs = capture(self.report, plains=False)
        result = self.verify_capture()
        self.assertEqual((result['status'], result['candidate_count']), ('UNAVAILABLE', 81))
        self.assertNotIn('anchor', result)
        short = json.loads(self.blobs['terrain.json'])
        short['candidates'].pop()
        self.blobs['terrain.json'] = V['encode'](short)
        with self.assertRaisesRegex(ValueError, 'Incomplete prefix'):
            self.verify_capture()

    def test_bad_source_paths_or_loaded_hash(self):
        for change, message in (
                (lambda value: value['code_sources'].update(rb_classes=str(scout.SLOT / 'wrong')), 'code-source paths'),
                (lambda value: value['loaded_sha256'].update(olympus='f' * 64), 'Runtime provenance')):
            with self.subTest(message=message):
                self.blobs = capture(self.report)
                self.edit_source(change)
                with self.assertRaisesRegex(ValueError, message):
                    self.verify_capture()

    def test_initialized_ticks_and_holders_rejected(self):
        for key, bad in (('initialized', True), ('chunk_holders', 1), ('game_time', 1), ('server_tick', False)):
            with self.subTest(key=key):
                self.blobs = capture(self.report)
                self.edit_source(lambda value: value['after'].update({key: bad}))
                with self.assertRaisesRegex(ValueError, 'Runtime provenance'):
                    self.verify_capture()

    def test_no_duplicate_or_failed_markers(self):
        original = self.blobs['client.log']
        for bad in (original.splitlines()[0], original + original, original + b'RB26_BLIND_TERRAIN FAIL shutdown\n',
                    original.replace(b'ANCHOR_READY 1', b'UNAVAILABLE 1')):
            with self.subTest(log=bad[-80:]):
                self.blobs['client.log'] = bad
                with self.assertRaisesRegex(ValueError, 'completion markers'):
                    self.verify_capture()

    def test_bad_pins_and_artifact_tampering(self):
        changed = copy.deepcopy(self.report)
        changed['required_pins']['fixed_jars_sha256'][P['RB_JAR']] = 'f' * 64
        with self.assertRaisesRegex(ValueError, 'frozen reference pins'):
            scout.fixed_sources(changed)
        self.blobs['terrain.json'] += b'\n'
        with self.assertRaisesRegex(ValueError, 'Runtime provenance'):
            self.verify_capture()

    def test_layout_strips_fixture_and_preserves_game_dir(self):
        result = scout.launch_inputs(self.report, ID, PROBE)
        self.assertNotIn(b'controller.', result)
        self.assertIn(f'"-Drb26.blindTerrain.run={ID}"'.encode(), result)
        self.assertIn(b'"RB26_Terrain"', result)
        args = self.report['plan']['files']
        args['java.args'] = args['java.args'].replace((scout.SLOT / 'game').as_posix(), scout.SLOT.as_posix())
        with self.assertRaisesRegex(ValueError, 'launch template'):
            scout.launch_inputs(self.report, ID, PROBE)

    def test_jvm_exit_is_pid_and_single_status(self):
        self.assertEqual(scout.child_pid(DESKTOP, 0), 53)
        self.assertEqual(scout.child_pid(DESKTOP.replace(b'exit: 0', b'exit: 124'), 124), 53)
        for logs, code in ((DESKTOP, None), (DESKTOP + DESKTOP, 0), (b'Private child exit: 0\n', 0),
                           (DESKTOP, 1), (DESKTOP.replace(b'exit: 0', b'exit: 259'), 259)):
            with self.subTest(logs=logs, code=code):
                self.assertIsNone(scout.child_pid(logs, code))

    def test_jar_sha_rejects_before_reservation(self):
        args = SimpleNamespace(probe_jar=scout.WORK / 'tools' / scout.NAME, probe_sha256=PROBE)
        with patch.object(scout, 'checked_path'), patch.object(scout, 'raw_file', return_value=b'changed probe'), \
                patch.dict(scout.S, reserve_runtime=lambda *args: self.fail('must not reserve slot on a changed probe')):
            with self.assertRaisesRegex(ValueError, 'SHA-256 differs'):
                scout.run(args, self.report)

    def test_archive_verified_from_bytes(self):
        root = scout.WORK / 'receipts' / 'rb26-loose-terrain-fixture'
        self.blobs.update({'protocol.json': V['PROTOCOL'].read_bytes(), 'preflight.json': V['encode'](self.report),
                           'java.args': scout.launch_inputs(self.report, ID, PROBE), 'desktop.txt': DESKTOP,
                           'spec.json': self.report['plan']['files']['spec.json'].encode()})
        outcome = self.verify_capture()
        proof = dict(schema=scout.RECEIPT_SCHEMA, status=outcome['status'], launch_attempted=True, exit_code=0,
                     child_pid=53, run_id=ID, probe_sha256=PROBE, outcome=outcome,
                     files={name: V['sha'](data) for name, data in self.blobs.items()})
        self.blobs['receipt.json'] = V['encode'](proof)
        with patch.object(scout, 'checked_path'), patch.object(scout, 'raw_file', side_effect=lambda path, size: self.blobs[path.name]):
            self.assertEqual(scout.verify(root / 'receipt.json'), outcome)
            self.blobs['java.args'] += b'changed\n'
            with self.assertRaisesRegex(ValueError, 'Archive digest mismatch'):
                scout.verify(root / 'receipt.json')
            proof['files']['java.args'] = V['sha'](self.blobs['java.args'])
            self.blobs['receipt.json'] = V['encode'](proof)
            with self.assertRaisesRegex(ValueError, 'Archived launch inputs differ'):
                scout.verify(root / 'receipt.json')
            proof['files'].pop('terrain-source.json')
            self.blobs['receipt.json'] = V['encode'](proof)
            with self.assertRaisesRegex(ValueError, 'Receipt archives missing'):
                scout.verify(root / 'receipt.json')


if __name__ == '__main__':
    unittest.main()
