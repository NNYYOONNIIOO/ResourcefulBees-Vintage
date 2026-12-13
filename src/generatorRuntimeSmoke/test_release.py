import json
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

RUN = runpy.run_path(str(Path(__file__).with_name('run-release.py')))


def witness(phase):
    rows = {name: dict(zip(RUN['FIELDS'], values)) for name, values in RUN['EXPECTED'][phase].items()}
    proof = dict(schema=RUN['SCHEMA'], status='PASS', phase=phase, run_id='current', forge='14.23.5.2859',
                 ffd='1.7.1:9983436', port='resourcefulbees-port.jar', world_tick=4, rows=rows)
    proof['jvm'] = '100@host/101' if phase == 'write' else '200@host/201'
    if phase == 'read':
        proof['after_tick'] = 5
    return proof


class EvidenceTests(unittest.TestCase):
    def test_accepts_writer_and_fresh_cold_reader(self):
        writer, reader = witness('write'), witness('read')
        RUN['validate_proof'](writer, 'write', 'current')
        RUN['validate_proof'](reader, 'read', 'current')
        RUN['validate_pair'](writer, reader)

    def test_old_generator_behaviors_cannot_pass(self):
        for case, field, value in (('over_limit', 'honey_mb', 26), ('storage_second', 'transfer_rf', 12974),
                                   ('nbt_rebuild', 'transfer_rf', 10000), ('at_limit', 'storage_upgrades', True)):
            with self.subTest(case=case):
                proof = witness('write')
                proof['rows'][case][field] = value
                with self.assertRaisesRegex(ValueError, case):
                    RUN['validate_proof'](proof, 'write', 'current')

    def test_rejects_stale_run_or_unobserved_phase(self):
        proof = witness('write')
        with self.assertRaisesRegex(ValueError, 'runtime identity'):
            RUN['validate_proof'](proof, 'write', 'earlier')
        del proof['rows']['nbt_rebuild']
        with self.assertRaisesRegex(ValueError, 'generator rows'):
            RUN['validate_proof'](proof, 'write', 'current')

    def test_cold_read_requires_new_jvm_same_save_time_and_one_tick(self):
        writer, reader = witness('write'), witness('read')
        with self.assertRaisesRegex(ValueError, 'reused the writer'):
            RUN['validate_pair'](writer, dict(reader, jvm=writer['jvm']))
        with self.assertRaisesRegex(ValueError, 'saved world tick'):
            RUN['validate_pair'](writer, dict(reader, world_tick=3))
        with self.assertRaisesRegex(ValueError, 'exactly one'):
            RUN['validate_proof'](dict(reader, after_tick=6), 'read', 'current')

    def run_with_stub(self, row, exit_code=0, *, proof=True, eula=False, confirmed=True):
        root = Path('mock-slot')

        def launch(java, command, profile, env, log, state):
            self.assertIn('net.minecraft.launchwrapper.Launch', command)
            self.assertIn(RUN['TWEAKER'], command)
            self.assertIn('-Drb.generatorRuntime.id=current', command)
            self.assertIn(f'-Djava.io.tmpdir={root / "tmp"}', command)
            self.assertEqual(str(root / 'tmp'), env['TEMP'])
            state.update(launch_attempted=True, child_exit_confirmed=confirmed)
            return exit_code

        with patch.dict(RUN['HEADLESS'], launch=launch), patch.dict(RUN['SLOT'], log_tail=lambda *args: ''):
            with patch.object(Path, 'is_file', return_value=proof), patch.object(Path, 'exists', return_value=eula):
                with patch.object(Path, 'read_text', return_value=json.dumps(witness('write'))):
                    RUN['run_phase'](Path('java'), [], root, root / 'profile', 'write', 'current', row)

    def test_exit_zero_requires_fresh_proof_and_no_normal_boot_files(self):
        for kwargs, message in (({'proof': False}, 'no current proof'), ({'eula': True}, 'startup files')):
            with self.subTest(**kwargs):
                row = {}
                with self.assertRaisesRegex(ValueError, message):
                    self.run_with_stub(row, **kwargs)
                self.assertFalse(row['passed'])
                self.assertTrue(row['child_exit_confirmed'])

    def test_proof_requires_confirmed_clean_exit(self):
        passed = {}
        self.run_with_stub(passed)
        self.assertTrue(passed['passed'])
        for kwargs in ({'exit_code': 1}, {'confirmed': False}):
            with self.subTest(**kwargs):
                row = {}
                with self.assertRaisesRegex(ValueError, 'unclean JVM exit'):
                    self.run_with_stub(row, **kwargs)
                self.assertFalse(row['passed'])
                self.assertEqual(kwargs.get('confirmed', True), row['child_exit_confirmed'])


class SolidificationEvidenceTests(unittest.TestCase):
    @staticmethod
    def proof_pair():
        def row(tick, pos, fluid, mb, item='', count=0):
            return dict(tick=tick, pos=pos, fluid=fluid, mb=mb, item=item, count=count, damage=0)

        left, right = '7,96,8', '9,96,8'
        honey, rainbow = 'resourcefulbees_honey', 'resourcefulbees_rainbow_honey'
        identity = dict(witness('write'), world_tick=301, status='OBSERVED')
        writer = dict(identity, phase='solidification-write', rows=dict(
            ordinary_loaded=row(100, left, honey, 1000), short_loaded=row(299, right, rainbow, 1000),
            ordinary_200=row(300, left, honey, 1000), short_1=row(300, right, rainbow, 1000),
            ordinary_201=row(301, left, '', 0, 'farmers_future_delight:honey_block', 1),
            short_2=row(301, right, rainbow, 750, 'minecraft:iron_ingot', 1)))
        reader = dict(identity, phase='solidification-read', jvm='200@host/201', rows=dict(
            ordinary_saved=writer['rows']['ordinary_201'].copy(), short_saved=writer['rows']['short_2'].copy()))
        return writer, reader

    def test_accepts_both_boundaries_and_same_cold_state_in_fresh_jvm(self):
        writer, reader = self.proof_pair()
        for proof in (writer, reader):
            RUN['validate_proof'](proof, proof['phase'], 'current')
        RUN['validate_pair'](writer, reader)

    def test_rejects_legacy_early_output_for_either_recipe(self):
        for before, after in (('ordinary_200', 'ordinary_201'), ('short_1', 'short_2')):
            with self.subTest(row=before):
                writer, _ = self.proof_pair()
                rows = writer['rows']
                rows[before] = dict(rows[after], tick=300)
                with self.assertRaisesRegex(ValueError, before):
                    RUN['validate_proof'](writer, 'solidification-write', 'current')

    def test_rejects_gaps_wrong_position_and_boolean_counts(self):
        for name, change in (('ordinary_loaded', {'tick': 99}), ('short_loaded', {'tick': 298}),
                             ('short_2', {'pos': '7,96,8'}), ('short_2', {'count': True})):
            with self.subTest(row=name, change=change):
                writer, _ = self.proof_pair()
                writer['rows'][name].update(change)
                with self.assertRaisesRegex(ValueError, name):
                    RUN['validate_proof'](writer, 'solidification-write', 'current')

    def test_cold_phase_rejects_mutated_state_and_shared_jvm_or_wrong_tick(self):
        writer, reader = self.proof_pair()
        with self.assertRaisesRegex(ValueError, 'reused the writer'):
            RUN['validate_pair'](writer, dict(reader, jvm=writer['jvm']))
        with self.assertRaisesRegex(ValueError, 'saved world tick'):
            RUN['validate_pair'](writer, dict(reader, world_tick=302))
        reader['rows']['short_saved']['mb'] = 500
        with self.assertRaisesRegex(ValueError, 'short_saved'):
            RUN['validate_proof'](reader, 'solidification-read', 'current')
        with self.assertRaisesRegex(ValueError, 'two saved chambers'):
            RUN['validate_pair'](writer, reader)


class HiveComponentEvidenceTests(unittest.TestCase):
    @staticmethod
    def pair():
        comb = dict(id='farmers_future_delight:honeycomb', count=1, damage=0, repair_cost=0, unbreakable=False)
        pick = dict(id='minecraft:iron_pickaxe', count=1, damage=7, repair_cost=3, unbreakable=True,
                    custom_data=dict(batch='nest', serial=9007199254740993, Unbreakable=False, RepairCost=0))
        tagged = dict(comb, count=4, custom_data=dict(batch='apiary', serial=9007199254740993))
        names = ('normal', 'rainbow', 'catnip', 'starry')
        saved = dict(tick=1, nest_occupants=0, apiary_occupants=0, nest_outputs=[pick], apiary_slots={'1': comb, '2': tagged},
                     generators={key: dict(mb=5, rf=1500) if key == 'starry' else dict(mb=18, rf=340) for key in names})
        before = dict(tick=0, nest_occupants=1, apiary_occupants=2, nest_outputs=[], apiary_slots={'1': comb},
                      generators={key: dict(mb=25, rf=0) for key in names})
        identity = dict(witness('write'), world_tick=1, status='OBSERVED')
        breeds = ['farmers_future_delight:bee', 'resourcefulbees:coal_bee', 'resourcefulbees:coal_bee']
        releases = [dict(species=bee, uuid=f'00000000-1111-1111-1111-00000000000{i}') for i, bee in enumerate(breeds)]
        writer = dict(identity, phase='r67-recipes-write', rows=dict(before=before, after=saved),
                      releases=releases, reload_applied=1, reload_bad_command_result=1, reload_rejected=True, rollback_identity=True,
                      hive_selector_bees=['farmers_future_delight:bee'])
        reader = dict(identity, phase='r67-recipes-read', jvm='200@host/201', rows=dict(saved=saved))
        return writer, json.loads(json.dumps(reader))

    def test_hive_requires_one_real_release_tick_and_native_cold_state(self):
        writer, reader = self.pair()
        for proof in (writer, reader):
            RUN['validate_proof'](proof, proof['phase'], 'current')
        RUN['validate_pair'](writer, reader)

    def test_r67_rejects_tag_with_unremoved_coal_bee(self):
        writer, _ = self.pair()
        writer['hive_selector_bees'].append('resourcefulbees:coal_bee')
        with self.assertRaisesRegex(ValueError, 'only the FFD bee'):
            RUN['validate_proof'](writer, writer['phase'], 'current')

    def test_hive_rejects_rounded_long_or_lost_batch_separation(self):
        for field, value in (('serial', 9007199254740992), ('batch', 'nest')):
            writer, _ = self.pair()
            writer['rows']['after']['apiary_slots']['2']['custom_data'][field] = value
            with self.assertRaisesRegex(ValueError, 'wrong after output'):
                RUN['validate_proof'](writer, writer['phase'], 'current')

    def test_r67_rejects_union_fallback_and_nonmember_fuel_regression(self):
        for lane in ('normal', 'rainbow', 'catnip', 'starry'):
            with self.subTest(lane=lane):
                writer, _ = self.pair()
                writer['rows']['after']['generators'][lane] = dict(mb=25, rf=0)
                with self.assertRaisesRegex(ValueError, 'wrong after output'):
                    RUN['validate_proof'](writer, writer['phase'], 'current')

    def test_hive_does_not_accept_failed_rollback_or_reader_mutation(self):
        writer, reader = self.pair()
        writer['reload_rejected'] = False
        with self.assertRaisesRegex(ValueError, 'atomic rejected'):
            RUN['validate_proof'](writer, writer['phase'], 'current')
        reader['rows']['saved']['apiary_slots']['2']['count'] = 2
        with self.assertRaisesRegex(ValueError, 'preserve the houses and generators'):
            RUN['validate_pair'](writer, reader)


if __name__ == '__main__':
    unittest.main()
