"""Synthetic runner and audit cases; fixtures live only within the validation tmp directory."""

from pathlib import Path
import runpy
import subprocess
import unittest
from unittest.mock import Mock, patch

HERE = Path(__file__).resolve().parent
R = runpy.run_path(str(HERE / 'run.py'))
REF = R['REF']
SCRATCH = runpy.run_path(str(HERE.parent / 'offline/check_java.py'))['owned_scratch']
INPUTS = dict(R['PINS'], rb='a' * 64, probe='b' * 64)
RUN = '4a41a20d-e5bf-4423-b092-be6f27567e3b'


def scout(focal=39, count=1):
    rows = []
    for i in range(1, count + 1):
        grid = REF['terrain_grid'](i)
        x, z = grid['center_xz']
        rows.append(dict(center=dict(pos=[x, 64, z], biome=REF['PLAINS'], standing='dry_clear'),
                         cells=[dict(pos=[cx, 63, cz], biome=REF['PLAINS'] if n < focal else 'minecraft:forest')
                                for n, (cx, cz) in enumerate(grid['columns_xz'])]))
    return REF['encode'](dict(schema=REF['TERRAIN'], side='forge', source=REF['SCOUT_SOURCE']['forge'],
                             protocol_sha256=REF['PROTOCOL_SHA'], world_seed=REF['SEED'],
                             artifacts={key: INPUTS[key] for key in ('rb', 'forge', 'ffd')}, candidates=rows))


def transcript(raw, count=1, chunks=53):
    return (f'[FML]: RB12_BLIND_TERRAIN BEGIN {RUN} {INPUTS["protocol"]} {INPUTS["rb"]} {INPUTS["probe"]}\r\n'
            f'[FML]: RB12_BLIND_TERRAIN COMPLETE {RUN} {REF["sha"](raw)} {count} {chunks}\r\n').encode('ascii')


class CaptureTests(unittest.TestCase):
    def test_unticked_chunk_footprint_excludes_all_cardinal_adjacency(self):
        requested = set()
        for i in range(1, 82):
            g = REF['terrain_grid'](i)
            requested.update((x >> 4, z >> 4) for x, z in (g['center_xz'], *g['columns_xz']))
            if i == 1:
                self.assertEqual(len(requested), 53)
        self.assertEqual(len(requested), 645)
        for x, z in requested:
            self.assertTrue(-23 <= x <= 23 and -23 <= z <= 23)
            self.assertEqual(x % 2, z % 2)
            for dx, dz in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                self.assertNotIn((x + dx, z + dz), requested)

    def test_expected_prefix(self):
        raw = scout()
        selection, regions = R['capture'](raw, transcript(raw), RUN, INPUTS)
        self.assertEqual(selection['status'], 'ANCHOR_READY')
        self.assertEqual(selection['survey'], {'cells': 52, 'focal_cells': 39})
        self.assertEqual(regions, {f'region/r.{x}.{z}.mca' for x in (-1, 0) for z in (-1, 0)})

    def test_complete_exhaustion(self):
        raw = scout(38, 81)
        selection, _ = R['capture'](raw, transcript(raw, 81, 645), RUN, INPUTS)
        self.assertEqual((selection['status'], selection['candidate_count']), ('UNAVAILABLE', 81))

    def test_short_row_sequence_is_a_failure(self):
        raw = scout(38)
        with self.assertRaisesRegex(ValueError, 'Incomplete prefix'):
            R['capture'](raw, transcript(raw), RUN, INPUTS)

    def test_missing_duplicate_reordered_or_wrong_jvm_markers(self):
        raw = scout()
        log = transcript(raw)
        begin, end = log.splitlines(keepends=True)
        for bad in (begin, log + end, end + begin, log.replace(RUN.encode(), b'0' * 36),
                    log + b'RB12_BLIND_TERRAIN FAILED\n', transcript(raw, chunks=52), transcript(raw, count=2),
                    log.replace(INPUTS['probe'].encode(), b'c' * 64)):
            with self.subTest(log=bad), self.assertRaisesRegex(ValueError, 'completion / footprint'):
                R['capture'](raw, bad, RUN, INPUTS)

    def test_wrong_artifact_or_hash(self):
        raw = scout()
        with self.assertRaisesRegex(ValueError, 'artifacts do not match'):
            R['capture'](raw, transcript(raw), RUN, dict(INPUTS, rb='c' * 64))
        with self.assertRaisesRegex(ValueError, 'completion / footprint'):
            R['capture'](raw.rstrip(), transcript(raw), RUN, INPUTS)


class AuditTests(unittest.TestCase):
    def setUp(self):
        self.profile = self.enterContext(SCRATCH())
        self.world = self.profile / R['WORLD']
        self.world.mkdir()
        (self.world / 'session.lock').write_bytes((137).to_bytes(8, 'big'))
        self.region = self.world / 'region/r.0.-1.mca'
        self.region.parent.mkdir()
        self.region.write_bytes(R['EMPTY_HEADER'])
        self.regions = {self.region.relative_to(self.world).as_posix()}

    def audit(self):
        return R['audit_world'](self.profile, self.regions)

    def test_exact_empty_scaffolds_and_lookup_are_allowed(self):
        for name in ('data/functions', 'data/advancements', 'structures', 'playerdata'):
            (self.world / name).mkdir(parents=True)
        self.assertEqual(set(self.audit()), {'session.lock', *self.regions})
        self.region.unlink()
        self.assertEqual(set(self.audit()), {'session.lock'})

    def test_nonempty_scaffolds_are_rejected(self):
        for name in ('data/functions', 'data/advancements', 'structures', 'playerdata'):
            with self.subTest(directory=name):
                directory = self.world / name
                directory.mkdir(parents=True)
                child = directory / 'nested'
                child.mkdir()
                with self.assertRaisesRegex(ValueError, 'Unexpected contents'):
                    self.audit()
                child.rmdir()
                directory.rmdir()

    def test_unknown_directory_and_saved_level_data_are_rejected(self):
        loot = self.world / 'data/loot_tables'
        loot.mkdir(parents=True)
        with self.assertRaisesRegex(ValueError, 'Unexpected scout world directory'):
            self.audit()
        loot.rmdir()
        (self.world / 'level.dat').write_bytes(b'fixture')
        with self.assertRaisesRegex(ValueError, 'Unexpected scout world entry: level.dat'):
            self.audit()

    def test_only_exact_region_headers_in_the_requested_set(self):
        for bad in (b'\0' * 8191, b'\0' * 8193, b'\x01' + b'\0' * 8191,
                    b'\0' * 4096 + b'\x01' + b'\0' * 4095):
            with self.subTest(size=len(bad)), self.assertRaisesRegex(ValueError, 'empty Anvil lookup header'):
                self.region.write_bytes(bad)
                self.audit()
        self.region.write_bytes(R['EMPTY_HEADER'])
        self.regions.clear()
        with self.assertRaisesRegex(ValueError, 'Unexpected scout world entry'):
            self.audit()

    def test_cannot_point_at_a_reused_world_or_bad_session(self):
        saves = self.profile / 'saves'
        saves.mkdir()
        with self.assertRaisesRegex(ValueError, 'Unexpected normal server startup or save'):
            self.audit()
        saves.rmdir()
        (self.world / 'session.lock').write_bytes(b'\0' * 8)
        with self.assertRaisesRegex(ValueError, 'Invalid new-world session lock'):
            self.audit()

    def test_verification_reads_archived_originals_and_rejects_tampering(self):
        receipt = self.profile / 'synthetic.json'
        files = R['outputs'](receipt)
        raw = scout()
        files['terrain'].write_bytes(raw)
        files['protocol'].write_bytes(R['PROTOCOL'].read_bytes())
        log = transcript(raw)
        files['log'].write_bytes(log)
        selection, _ = R['capture'](raw, log, RUN, INPUTS)
        proof = dict(schema=R['RECEIPT_SCHEMA'], run_id=RUN, status='ANCHOR_READY', inputs_sha256=INPUTS,
                     files={name: R['evidence'](path, path) for name, path in files.items()}, world_files=self.audit(),
                     selection=selection, error=None, jvm_exit=0, child_exit_confirmed=True,
                     runtime=dict(path=str(R['VALIDATION'] / 'run' / R['SLOT']['SLOT']), policy='discard_after_receipt'))
        receipt.write_bytes(REF['encode'](proof))
        self.assertEqual(R['verify'](receipt), selection)
        files['terrain'].write_bytes(raw.rstrip())
        with self.assertRaisesRegex(ValueError, 'Changed archived terrain'):
            R['verify'](receipt)
        files['terrain'].write_bytes(raw)
        receipt.write_bytes(REF['encode'](dict(proof, child_exit_confirmed=False)))
        with self.assertRaisesRegex(ValueError, 'Expected a completed and audited terrain receipt'):
            R['verify'](receipt)

    def test_timeout_terminates_only_the_managed_child_and_confirms_exit(self):
        child = Mock()
        child.wait.side_effect = [subprocess.TimeoutExpired('fake', 900), 1]
        child.poll.side_effect = [None, 1]
        version = Mock(returncode=0, stderr=b'version "1.8.0_202"')
        state = dict(attempted=False, confirmed=False, exit=None)
        with patch.object(subprocess, 'Popen', return_value=child), patch.object(subprocess, 'run', return_value=version):
            with self.assertRaises(subprocess.TimeoutExpired):
                R['launch'](Path('unused-java'), self.profile, self.profile, [], RUN, INPUTS, state)
        child.kill.assert_called_once_with()
        self.assertEqual(state, dict(attempted=True, confirmed=True, exit=1))

    def test_timeout_with_unconfirmed_exit_preserves_unconfirmed_state(self):
        child = Mock()
        child.wait.side_effect = [subprocess.TimeoutExpired('fake', 900), subprocess.TimeoutExpired('fake', 30)]
        child.poll.return_value = None
        version = Mock(returncode=0, stderr=b'version "1.8.0_202"')
        state = dict(attempted=False, confirmed=False, exit=None)
        with patch.object(subprocess, 'Popen', return_value=child), patch.object(subprocess, 'run', return_value=version):
            with self.assertRaises(subprocess.TimeoutExpired):
                R['launch'](Path('unused-java'), self.profile, self.profile, [], RUN, INPUTS, state)
        child.kill.assert_called_once_with()
        self.assertEqual(state, dict(attempted=True, confirmed=False, exit=None))


if __name__ == '__main__':
    unittest.main()
