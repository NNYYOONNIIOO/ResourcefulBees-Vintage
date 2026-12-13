"""Read the real R87 archive and exercise reader rejection paths with in-memory traces only."""
from copy import deepcopy
from io import BytesIO
from pathlib import Path
import runpy
from struct import pack_into
import unittest
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
C = runpy.run_path(str(HERE / 'contract.py'))


class ArchiveContract(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.checkpoint, cls.members = C['archived'](C['inputs']())

    def test_verify_actual_written_save_and_projected_packs(self):
        disk, members = self.checkpoint, self.members
        self.assertEqual(disk['time'], 67)
        self.assertEqual(disk['registry'][C['WORKER']], 112)
        self.assertEqual(disk['player_pos_on_disk'], [-219.5, 64.0, -75.5])
        self.assertEqual(disk['nest']['pos'], [-146, 65, -106])
        self.assertEqual((disk['nest']['bee'], disk['nest']['min_ticks'], disk['nest']['ticks']),
                         ('resourcefulbees:coal_bee', 1200, 158))
        self.assertEqual(disk['accepted_site']['biome'], 'minecraft:plains')
        self.assertEqual(disk['accepted_site']['forge'][-1], ['resourcefulbees:ender_bee', 67, 3, 3])
        self.assertIn(C['PACKS'][2], disk['archived_packs'])
        self.assertNotIn(C['BAD'], members)
        self.assertNotIn('session.lock', members)
        C['check_packset'](disk['reader_packs'], C['pack_hashes'](members))
        self.assertEqual(disk['save'], {k: C['sha'](members[k]) for k in disk['save']})

    def test_original_bad_pack_or_missing_accepted_pack_is_not_reader_input(self):
        disk = self.checkpoint
        keep = disk['reader_packs']
        for observed in (disk['archived_packs'], {C['PACKS'][0]: keep[C['PACKS'][0]]},
                         keep | {C['PACKS'][1]: '0' * 64}):
            with self.subTest(observed=observed), self.assertRaisesRegex(ValueError, 'frozen baseline and accepted'):
                C['check_packset'](keep, observed)

    def test_unallocated_chunk_is_not_a_saved_nest(self):
        key = 'region/r.-1.-1.mca'
        region = bytearray(self.members[key])
        x, _, z = C['NEST']
        pack_into('>I', region, 4 * (((z >> 4) & 31) * 32 + ((x >> 4) & 31)), 0)
        modified = self.members | {key: bytes(region)}
        with self.assertRaisesRegex(ValueError, 'No allocated chunk'):
            C['saved_nest'](modified, self.checkpoint['registry'])

    def test_zip_escape_and_case_alias_are_rejected_without_extraction(self):
        for names in (('../level.dat',), ('level.dat', 'LEVEL.dat'), ('saves\\other',)):
            archive = BytesIO()
            with ZipFile(archive, 'w') as stream:
                for name in names:
                    info = ZipInfo('entry')
                    info.filename = name  # Bypass ZipInfo's platform-dependent separator normalization.
                    stream.writestr(info, b'test only')
            with self.subTest(names=names), self.assertRaisesRegex(ValueError, 'unsafe world member'):
                C['read_members'](archive.getvalue())

    def test_synthetic_reader_contract_and_negatives_not_a_game_run(self):
        disk = self.checkpoint
        run = '8' * 32
        start = disk['writer_archived_ms'] + 5000
        desktop = 'Private child PID: 4242\nPrivate child exit: 0\n'
        trace = {'schema': C['SCHEMA'], 'status': 'COMPLETE', 'run': run, 'jvm': '4242@synthetic',
                 'jvm_start_ms': start + 100, 'world': C['WORLD'], 'seed': C['SEED'], 'forge': '14.23.5.2859',
                 'ffd': '1.7.1', 'transport': 'integrated-local', 'player': disk['player'], 'detached': True,
                 'saves': 1, 'load': {'server_tick': 0, 'world_time': disk['time'], 'nest': disk['nest']},
                 'tick': 9, 'world_time': disk['time'] + 9, 'registry': disk['registry'], 'worker': C['WORKER'],
                 'site': disk['accepted_site'], 'ender_admitted': True, 'raw_coal_blocked': True}
        check = C['verify_reader']
        check(trace, disk, run, desktop, 0, start, start + 500)
        for path, bad in [(('run',), disk['writer_run']), (('jvm',), '9999@wrong'),
                          (('jvm_start_ms',), disk['writer_archived_ms']), (('ffd',), '1.7.0'),
                          (('tick',), 0), (('world_time',), 0), (('detached',), False), (('saves',), 0),
                          (('load', 'nest', 'ticks'), 0), (('load', 'world_time'), 27),
                          (('registry', C['WORKER']), 113), (('site', 'forge', -1, 1), 41),
                          (('raw_coal_blocked',), False)]:
            edited = deepcopy(trace)
            parent = edited
            for key in path[:-1]:
                parent = parent[key]
            parent[path[-1]] = bad
            with self.subTest(path=path), self.assertRaises(ValueError):
                check(edited, disk, run, desktop, 0, start, start + 500)
        with self.assertRaisesRegex(ValueError, 'No clean reader JVM exit'):
            check(trace, disk, run, desktop, 1, start, start + 500)


if __name__ == '__main__':
    unittest.main()
