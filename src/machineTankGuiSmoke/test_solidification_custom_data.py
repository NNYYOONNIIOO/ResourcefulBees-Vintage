"""Offline custom_data contract and launcher tests; all JVM calls are fake."""
from copy import deepcopy
import hashlib
import json
import os
from pathlib import Path
import runpy
import struct
import subprocess
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
CUSTOM = runpy.run_path(str(HERE / 'solidification_custom_data.py'))
RELEASE = runpy.run_path(str(HERE / 'run-release.py'))
STOCK = RELEASE['STOCK']
SCOPE = CUSTOM['SCOPE']
POSITIONS = ((-1, 4, 511), (3, 4, 511), (3, 4, 511))


def writer():
    return {'schema': CUSTOM['SCHEMA'], 'status': 'PASS', 'phase': 'write', 'jvm_started_at_ms': 1000, 'flushed': True,
            'rows': [dict(case=name, pos=list(POSITIONS[i]), before=deepcopy(before), server=deepcopy(after),
                          client=deepcopy(after), window_id=1 if i == 0 else 2, elapsed_world_ticks=6,
                          tooltip=tooltip, screenshot=CUSTOM['screenshot'](name))
                     for i, (name, before, after, tooltip) in enumerate(CUSTOM['CASES'])]}


def reader(written):
    return {'schema': CUSTOM['SCHEMA'], 'status': 'PASS', 'phase': 'read', 'jvm_started_at_ms': 2000,
            'rows': [dict(case=row['case'], pos=row['pos'][:], anvil=deepcopy(row['server']), reopened=deepcopy(row['server']))
                     for row in (written['rows'][0], written['rows'][2])]}


class Evidence(unittest.TestCase):
    def test_accepts_exact_writer_and_reader(self):
        written = writer()
        CUSTOM['validate_write'](written)
        CUSTOM['validate_read'](reader(written), written)

    def test_rejects_missing_or_numerically_equal_wrong_typed_payload(self):
        for tag in (None, [3, 4294967337], [4, 4294967337.0], [4, 41]):
            with self.subTest(tag=tag):
                written = writer()
                payload = written['rows'][0]['client']['output']['custom_data']
                if tag is None:
                    del payload['serial']
                else:
                    payload['serial'] = tag
                with self.assertRaisesRegex(ValueError, 'custom-tool writer client'):
                    CUSTOM['validate_write'](written)

    def test_rejects_different_batch_honey_loss_or_missing_real_ticks(self):
        for target, field, bad in (('server', 'honey_mb', 750), (None, 'elapsed_world_ticks', 5), (None, 'window_id', 1)):
            with self.subTest(field=field):
                written = writer()
                row = written['rows'][1]
                (row if target is None else row[target])[field] = bad
                with self.assertRaises(ValueError):
                    CUSTOM['validate_write'](written)

    def test_rejects_same_jvm_shifted_position_or_different_anvil_or_live_data(self):
        written = writer()
        changes = (
            ('new JVM', lambda read: read.update(jvm_started_at_ms=1000)),
            ('reopened position', lambda read: read['rows'][1]['pos'].__setitem__(0, 4)),
            ('custom-tool anvil', lambda read: read['rows'][0]['anvil']['output'].update(custom_data=None)),
            ('custom-merged reopened', lambda read: read['rows'][1]['reopened']['output'].update(count=62)),
        )
        for diagnostic, change in changes:
            with self.subTest(diagnostic=diagnostic):
                result = reader(written)
                change(result)
                with self.assertRaisesRegex(ValueError, diagnostic):
                    CUSTOM['validate_read'](result, written)


class Runtime(unittest.TestCase):
    def setUp(self):
        base = Path(os.environ['RB_VALIDATION_TMP']).resolve(strict=True)
        if base.name != 'tmp' or base.parent.name != 'forge-validation':
            self.fail('Set RB_VALIDATION_TMP to the existing forge-validation/tmp')
        owned = TemporaryDirectory(dir=base, prefix='solidification-custom-offline-')
        self.base = Path(owned.name).resolve(strict=True)
        self.assertEqual(base, self.base.parent)
        self.addCleanup(owned.cleanup)
        self.scratch = self.base / 'forge-validation' / 'run'
        self.scratch.mkdir(parents=True)
        self.receipts = self.scratch.with_name('receipts')
        self.receipts.mkdir()
        self.args = SimpleNamespace(scratch=self.scratch, receipt_name='custom-data.json', scale=2, long_name=False, reopen=False)
        self.calls = []
        self.read_exit = 0
        self.read_witness = True
        self.region = True
        self.writer_pass = True

    def fake_launch(self, args, root, inputs, hashes, proof, *, read):
        self.assertEqual(self.scratch / 'rb-active-instance', root)
        self.calls.append((root, read))
        proof['launch_attempted'] = True
        profile = root / 'client'
        written = writer()
        if not read and not self.writer_pass:
            written.update(status='FAIL', error='writer fixture rejected')
        if read:
            self.assertEqual(written, json.loads((profile / f'{SCOPE}-write-result.json').read_text(encoding='utf-8')))
        else:
            pictures = profile / 'screenshots'
            pictures.mkdir(parents=True)
            png = (b'\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR' + struct.pack('>II', *CUSTOM['SHARED']['DISPLAY'])
                   + b'fixture-only-placeholder' + b'\x00\x00\x00\x00IEND\xaeB`\x82')
            for row in written['rows']:
                (pictures / row['screenshot']).write_bytes(png)
            world = profile / 'saves' / CUSTOM['WORLD']
            (world / 'region').mkdir(parents=True)
            (world / 'level.dat').write_bytes(b'fake level evidence')
            if self.region:
                for name in ('r.-1.0.mca', 'r.0.0.mca'):
                    (world / 'region' / name).write_bytes(b'\x00' * 12288)
        phase = 'read' if read else 'write'
        (profile / f'{SCOPE}-{phase}-result.json').write_text(json.dumps(reader(written) if read else written), encoding='utf-8')
        code = self.read_exit if read else 0
        if not read or self.read_witness:
            (root / ('desktop-read.txt' if read else 'desktop.txt')).write_text(f'Private child exit: {code}\n', encoding='utf-8')
        return code

    def execute(self):
        code = CUSTOM['run'](self.args, STOCK, lambda args: (None, {}), self.fake_launch)
        proof = json.loads((self.receipts / self.args.receipt_name).read_text(encoding='utf-8'))
        self.assertEqual(3, len(proof['screenshots']))
        return code, proof

    def test_hot_only_never_starts_reader(self):
        code, proof = self.execute()
        self.assertEqual(0, code)
        self.assertEqual(['write'], list(proof['phases']))
        self.assertFalse(self.calls[0][1])
        self.assertFalse(self.calls[0][0].exists())

    def test_two_sequential_jvms_share_world_and_publish_before_reclaiming(self):
        self.args.reopen = True
        code, proof = self.execute()
        self.assertEqual(0, code)
        self.assertTrue(proof['passed'])
        self.assertEqual([False, True], [read for _, read in self.calls])
        self.assertEqual(self.calls[0][0], self.calls[1][0])
        self.assertEqual({'r.-1.0.mca', 'r.0.0.mca'}, set(proof['written_world']['region_sha256']))
        self.assertTrue(all(entry['jvm_exit'] == 0 for entry in proof['phases'].values()))
        self.assertFalse(self.calls[0][0].exists())

    def test_no_reader_after_missing_region(self):
        self.args.reopen = True
        self.region = False
        code, proof = self.execute()
        self.assertEqual(1, code)
        self.assertIn('Missing nonempty writer Anvil region', proof['error'])
        self.assertEqual(1, len(self.calls))
        self.assertFalse(self.calls[0][0].exists())

    def test_zero_writer_exit_cannot_override_ingame_fail(self):
        self.args.reopen = True
        self.writer_pass = False
        code, proof = self.execute()
        self.assertEqual(1, code)
        self.assertIn('writer fixture rejected', proof['error'])
        self.assertEqual(1, len(self.calls))
        self.assertFalse(self.calls[0][0].exists())

    def test_reader_without_exit_witness_leaves_slot_and_cannot_pass(self):
        self.args.reopen = True
        self.read_witness = False
        code, proof = self.execute()
        self.assertEqual(1, code)
        self.assertIn('exit was not confirmed', proof['error'])
        self.assertEqual('retain', proof['runtime']['policy'])
        self.assertTrue(self.calls[0][0].exists())

    def test_nonzero_confirmed_reader_exit_cannot_pass(self):
        self.args.reopen = True
        self.read_exit = 7
        code, proof = self.execute()
        self.assertEqual(1, code)
        self.assertIn('JVM exit 7', proof['error'])
        self.assertFalse(self.calls[0][0].exists())

    def test_stale_r36_probe_or_production_rejected_before_slot(self):
        paths = {name: self.base / name for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher')}
        for path in paths.values():
            path.touch()
        package = RELEASE['CLIENT_PACKAGE']

        def fixtures(candidate, probe):
            with ZipFile(paths['port_jar'], 'w') as jar:
                jar.writestr(package + 'GuiHoneyPot.class', b'func_73863_a')
                jar.writestr(package + 'SingleTankGui.class', b'placeholder')
                if candidate:
                    jar.writestr('com/teamresourceful/resourcefulbees/solidification/SolidificationRecipes.class', b'minecraft:custom_data')
            with ZipFile(paths['probe_jar'], 'w') as jar:
                jar.writestr(package + 'MachineTankGuiProbe.class', b'func_71410_x rb.machineTankGui.solidificationComponents '
                             + (RELEASE['CUSTOM_PROPERTY'].encode() if probe else b''))
                jar.writestr(package + 'SolidificationComponentsProbe.class', b'func_71410_x ' + (SCOPE.encode() if probe else b''))

        expected = {paths['installer']: RELEASE['FORGE_SHA256'], paths['ffd_jar']: STOCK['FFD_SHA256']}
        args = SimpleNamespace(scope=SCOPE, **paths)
        with patch.dict(STOCK, sha=lambda path, algorithm: expected.get(path) or hashlib.sha256(path.read_bytes()).hexdigest()):
            fixtures(True, False)
            with self.assertRaisesRegex(ValueError, 'Missing SRG custom_data scope'):
                RELEASE['check_inputs'](args)
            fixtures(False, True)
            with self.assertRaisesRegex(ValueError, 'do not use the R36 production JAR'):
                RELEASE['check_inputs'](args)
            fixtures(True, True)
            RELEASE['check_inputs'](args)

    def test_launcher_reuses_one_stage_with_phase_specific_logs_and_reserved_tmp(self):
        root = self.base / 'mock-stage'
        root.mkdir()
        artifact = self.base / 'candidate.jar'
        artifact.write_bytes(b'fixture')
        hashes = {str(artifact): STOCK['sha'](artifact, 'sha256')}
        fake_args = SimpleNamespace(scope=SCOPE, scale=2, long_name=False)
        specs = []
        stages = []

        def stage(path, folder, name, **kwargs):
            target = folder / name
            target.write_bytes(path.read_bytes())
            stages.append(target)
            return target

        def stub(command, **kwargs):
            self.assertEqual(str(root / 'tmp'), kwargs['env']['TEMP'])
            if command[-1] != '-version':
                specs.append((json.loads(Path(command[-2]).read_text(encoding='utf-8')), Path(command[-1]).name))
            return SimpleNamespace(returncode=0, stderr=b'version "1.8.0"')

        organize = lambda *args: ([artifact], root, root, '1.12', {'mainClass': 'Launch', 'id': 'fixture'})
        with patch.dict(STOCK, stage=stage, organize=organize), patch.object(subprocess, 'run', side_effect=stub) as launch:
            self.assertEqual(0, RELEASE['launch'](fake_args, root, (artifact,) * 7, hashes, {}))
            self.assertEqual(0, RELEASE['launch'](fake_args, root, (artifact,) * 7, hashes, {}, read=True))
            self.assertEqual(3, len(stages))
            self.assertEqual(3, launch.call_count)  # Java version, writer, reader; no second staging or Java version check.
            stages[0].write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError, 'Staged JAR changed before cold read'):
                RELEASE['launch'](fake_args, root, (artifact,) * 7, hashes, {}, read=True)
            self.assertEqual(3, launch.call_count)
        prop = '-D' + RELEASE['CUSTOM_PROPERTY'] + '='
        write, read = specs[0][0], specs[1][0]
        self.assertIn(prop + 'write', write['args'])
        self.assertIn(prop + 'read', read['args'])
        self.assertEqual(write['cwd'], read['cwd'])
        self.assertEqual(write['environment'], read['environment'])
        self.assertEqual(write['args'], [(prop + 'write' if arg == prop + 'read' else arg) for arg in read['args']])
        self.assertEqual(['client.log', 'client-read.log'], [log for _, log in specs])
        self.assertTrue((root / 'client' / f'.rb-{SCOPE}-fixture').is_file())


if __name__ == '__main__':
    unittest.main()
