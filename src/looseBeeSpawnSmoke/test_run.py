#!/usr/bin/env python3
"""Offline acceptance checks; no game process, slot, or fixtures on disk."""
import copy
import json
from pathlib import Path
import runpy
import unittest
from hashlib import sha256
from unittest.mock import Mock

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
BASE_ID = '99c61ff8-c241-41b5-a86a-1934da9ddaf1'
CAND_ID = '30acf844-5a90-4188-8cba-7d14931e4350'


def sample(mode):
    candidate = mode == 'candidate'
    native = {category: [] for category in RUN['NATIVE']}
    native['MONSTER'] = ['example.EntityA:8:1:3', 'example.EntityB:4:2:2']
    return dict(status='PASS', mode=mode, run_id=CAND_ID if candidate else BASE_ID,
                jvm=f'{mode}@0', forge='14.23.5.2859', ffd='1.7.1:9983436', port='resourcefulbees-port.jar',
                seed=RUN['SEED'], dimension=-1, world_time=0, map_features=False, no_entities=True,
                warped_pos=[3, 64, -512], neighbor_pos=[4, 64, -512], warped_biome=RUN['WARPED'],
                neighbor_biome='farmers_future_delight:nether_wastes', distinct_gold_rows=True, same_biome=True,
                identity_copies_rejected=True, warped_fungus_blocked_in_neighbor=True, native_lists_unchanged=True,
                loaded_chunks_unchanged=True, gold_warped_to_neighbor=candidate, gold_neighbor_to_warped=candidate,
                native_warped=native, native_neighbor=copy.deepcopy(native))


class ReceiptTest(unittest.TestCase):
    def test_both_modes_and_candidate_without_baseline(self):
        for mode, run_id in [('baseline', BASE_ID), ('candidate', CAND_ID)]:
            with self.subTest(mode=mode):
                RUN['validate_witness'](sample(mode), mode, run_id)

    def test_missing_or_inverted_gates_do_not_pass(self):
        for key, bad in [('identity_copies_rejected', None), ('gold_warped_to_neighbor', False),
                         ('gold_neighbor_to_warped', 1), ('same_biome', 'true'), ('world_time', False),
                         ('neighbor_pos', [4, 64, -504]), ('native_warped', {'MONSTER': ['invalid']})]:
            with self.subTest(key=key):
                report = sample('candidate')
                report[key] = bad
                with self.assertRaises(ValueError):
                    RUN['validate_witness'](report, 'candidate', CAND_ID)
        with self.assertRaisesRegex(ValueError, 'fresh'):
            RUN['validate_witness'](sample('candidate'), 'candidate', BASE_ID)
        with self.assertRaisesRegex(ValueError, 'fresh'):
            RUN['validate_witness'](sample('candidate'), 'baseline', CAND_ID)

    def test_ffd_initialization_marker_does_not_allow_world_saves(self):
        init = ['session.lock', 'data/ffd_nether_generation.dat']
        RUN['validate_world_files'](init)
        for save in ('level.dat', 'DIM-1/region/r.0.0.mca', 'data/villages.dat', 'DIM-1/data/ffd_nether_generation.dat'):
            with self.subTest(save=save), self.assertRaisesRegex(ValueError, 'wrote world data'):
                RUN['validate_world_files'](init + [save])

    def test_pair_keeps_native_row_order_and_the_same_boundary(self):
        baseline = {'witness': sample('baseline')}
        candidate = sample('candidate')
        RUN['compare_pair'](baseline, candidate)
        moved = copy.deepcopy(candidate)
        moved['neighbor_pos'][0] -= 2  # A valid edge on its other side still would not be the same edge.
        with self.assertRaisesRegex(ValueError, 'neighbor_pos'):
            RUN['compare_pair'](baseline, moved)
        candidate['native_neighbor']['MONSTER'].reverse()
        with self.assertRaisesRegex(ValueError, 'native_neighbor'):
            RUN['compare_pair'](baseline, candidate)

    def test_only_previous_success_from_same_probe_qualifies(self):
        hashes = dict(RUN['PINS'], release='a' * 64, srg_probe='b' * 64)
        old_hashes = dict(hashes, release='c' * 64)
        path = Mock(spec=Path)
        baseline = dict(schema=1, status='PASS', mode='baseline', run_id=BASE_ID, launch_attempted=True,
                        child_exit_confirmed=True, jvm_exit=0, no_saved_world=True,
                        inputs_sha256=old_hashes, witness=sample('baseline'))
        path.read_text.return_value = json.dumps(baseline)
        self.assertEqual(baseline, RUN['read_baseline'](path, hashes))
        with self.assertRaisesRegex(ValueError, 'different release'):
            RUN['read_baseline'](path, old_hashes)
        with self.assertRaisesRegex(ValueError, 'exact probe'):
            RUN['read_baseline'](path, dict(hashes, srg_probe='0' * 64))
        path.read_text.return_value = json.dumps(dict(baseline, child_exit_confirmed=False))
        with self.assertRaisesRegex(ValueError, 'completed baseline'):
            RUN['read_baseline'](path, hashes)


# Contract shapes only; these fake receipts cannot attest to a Forge launch.
class FireReceiptTest(unittest.TestCase):
    @staticmethod
    def model():
        f = 'minecraft:fire'
        a = 'minecraft:air'
        cases = [
            ('dry', [4, 65, 4], (a, a, a), 'ALLOW'),
            ('fire-feet', [8, 65, 4], (f, a, a), 'DENY'),
            ('fire-head', [12, 65, 4], (a, f, a), 'DENY'),
            ('soul-fire-feet', [4, 65, 8], ('farmers_future_delight:soul_fire', a, a), 'DENY'),
            ('fire-east', [8, 65, 8], (a, a, f), 'ALLOW'),
            ('torch-feet', [12, 65, 8], ('minecraft:torch', a, a), 'ALLOW'),
        ]
        rows = [dict(case=name, pos=pos, biome='farmers_future_delight:nether_wastes',
                     substrate='minecraft:soul_sand' if name == 'soul-fire-feet' else 'minecraft:netherrack',
                     feet=feet, head=head, east=east, loaded=True, supported=True, on_ground=True, collision_free=True, event=event)
                for name, pos, (feet, head, east), event in cases]
        witness = dict(status='PASS', mode='fire-placement', run_id=CAND_ID, forge='14.23.5.2859',
                       ffd='1.7.1:9983436', port='resourcefulbees-port.jar', jvm='2468@test@1',
                       seed=0x4e455354, dimension=-1, world_time=0, map_features=False, no_entities=True,
                       fixture='single-loaded-simulated-nether-chunk', species='resourcefulbees:gold_bee',
                       generator='xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether',
                       spawner_control='DEFAULT', simulated_chunk_removed=True, fire_placement=rows)
        return dict(schema=1, status='PASS', mode='fire-placement', run_id=CAND_ID, launch_attempted=True,
                    child_exit_confirmed=True, jvm_exit=0, no_saved_world=True, witness=witness,
                    fixture_initialization_files=['data/ffd_nether_generation.dat', 'session.lock'],
                    runtime=dict(path=r'D:\validation\run\rb-active-instance', policy='discard_after_receipt'),
                    inputs_sha256=dict(RUN['PINS'], release=RUN['R64_SHA'], srg_probe='b' * 64))

    def test_cold_check_binds_receipt_bytes_and_the_exact_probe(self):
        path = Mock(spec=Path)
        data = json.dumps(self.model()).encode()
        pin = sha256(data).hexdigest()
        path.read_bytes.return_value = data
        RUN['read_fire_receipt'](path, pin, 'b' * 64)
        with self.assertRaisesRegex(ValueError, 'artifacts'):
            RUN['read_fire_receipt'](path, pin, 'c' * 64)
        path.read_bytes.return_value = data + b'\n'
        with self.assertRaisesRegex(ValueError, 'SHA-256'):
            RUN['read_fire_receipt'](path, pin, 'b' * 64)

    def test_fire_rows_reject_incomplete_reordered_and_vacuous_results(self):
        for change in (lambda rows: rows.pop(), lambda rows: rows.reverse(),
                       lambda rows: rows[2].update(event='ALLOW'), lambda rows: rows[3].update(feet='minecraft:fire'),
                       lambda rows: rows[0].update(on_ground=False), lambda rows: rows[5].update(loaded=1),
                       lambda rows: rows[4].update(pos=[9, 65, 8])):
            proof = self.model()
            change(proof['witness']['fire_placement'])
            with self.assertRaises(ValueError):
                RUN['validate_fire_receipt'](proof, 'b' * 64)

    def test_fire_cannot_promote_pack_only_or_failed_runs(self):
        for change in (lambda p: p.update(child_exit_confirmed=False), lambda p: p.update(jvm_exit=True),
                       lambda p: p['fixture_initialization_files'].append('DIM-1/region/r.0.0.mca'),
                       lambda p: p['inputs_sha256'].update(release='a' * 64),
                       lambda p: p['witness'].update(spawner_control='DENY'),
                       lambda p: p.update(witness=sample('candidate'))):
            proof = self.model()
            change(proof)
            with self.assertRaises(ValueError):
                RUN['validate_fire_receipt'](proof, 'b' * 64)


if __name__ == '__main__':
    unittest.main()
