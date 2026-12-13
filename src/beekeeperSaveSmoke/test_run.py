"""Runner contract tests. All reports, regions and processes here are synthetic."""
import argparse
from copy import deepcopy
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from xml.etree import ElementTree
from zipfile import ZipFile

SPEC = importlib.util.spec_from_file_location('beekeeper_save_runner', Path(__file__).with_name('run.py'))
R = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(R)
RUN = 'a' * 32
OWNER = '408c96c5-2d28-44ad-b849-4b578a5af9b2'
EXAMPLE = b'{"existingProfessionMode": "until_first_workstation", "mappings": []}'
SYNTHETIC_LOG = (b'java.lang.NoClassDefFoundError: synthetic\n'
                 b'\tat test.FakeProbe.main(FakeProbe.java:10)\n' + b'late output\n' * 1500)


def reports(run_id=RUN):
    origin = [515, 4, 518]
    anchors = []
    details = [('minecraft:oak_stairs', 'south'), ('resourcefulbees:nest/oak/1', 'south'),
               ('resourcefulbees:honey_pot', 'closed_empty'), ('resourcefulbees:waxed_wall_sign', 'Bee|Positive!'),
               ('minecraft:bed', 'white:foot'), ('minecraft:bed', 'white:head')]
    for (kind, (x, y, z)), (block, detail) in zip(R.ANCHORS, details):
        anchors.append({'kind': kind, 'pos': [origin[0] - z, origin[1] + y, origin[2] + x],
                        'block': block, 'detail': detail})
    village = dict(storage='Village', start_type='FFDJigsawStructure', start_x=32, start_z=32,
                   component_count=30, processed_columns=17, house_piece_type='FFDJigsawPiece',
                   house_template='resourcefulbees:village/beekeeper_house_1', house_index=12,
                   house_columns=2, rotation='CLOCKWISE_90', origin=origin, anchors=anchors)
    write = dict(phase='write', run_id=run_id, jvm='321@fixture', jvm_started_ms=100, forge='14.23.5.2859',
                 ffd='1.7.1:9983436', world=R.WORLD, world_seed=0, checkpoint_tick=301, village=village,
                  village_sign_generation=dict(sign=anchors[3]['pos'], backer=[512, 7, 519],
                                              deferred_nbt_round_trip=True, queued_after_population=False, drop_count=0),
                 ordinary_wall_sign=dict(sign=[9, 100, 8], backer=list(R.ORDINARY_SIGN_SUPPORT), unsupported_placement='FAIL',
                                         supported_block='resourcefulbees:waxed_wall_sign', removed_on_support_loss=True,
                                         drop_item='resourcefulbees:waxed_sign', drop_count=1, drop_entities=1),
                 legacy=dict(uuid=OWNER, profession='resourcefulbees:beekeeper', career='beekeeper',
                             xp=3, rank=1, last_worked=301, chest=R.CHEST.copy(), offers=2, uses=1))
    chunks = {(village['start_x'], village['start_z'])}
    chunks.update((a['pos'][0] >> 4, a['pos'][2] >> 4) for a in anchors)
    read = deepcopy(write)
    del read['village_sign_generation'], read['ordinary_wall_sign']
    read.update(phase='read', jvm='654@fixture', jvm_started_ms=200, cold_entity_ticks=0,
                anvil_entity_and_ticket=True, reader_chest_mapping=False, cold_populated_village_chunks=len(chunks),
                released_tick=302, no_site_until=641, old_chest_still_unclaimed=True)
    for k, t, d in [('pending', 650, 25.0), ('confirmed', 690, 3.5), ('worked', 720, 2.7)]:
        read[k] = dict(tick=t, distance_sq=d, owner=OWNER, pos=[3, 97, 8], last_worked=720 if k == 'worked' else 301)
    return write, read


def cooldown_reports(run_id=RUN):
    tick = 305
    write = dict(phase='write', run_id=run_id, jvm='321@fixture', jvm_started_ms=100, forge='14.23.5.2859',
                 ffd='1.7.1:9983436', world=R.WORLD, world_seed=0, checkpoint_tick=tick,
                 work_cooldown=dict(uuid=OWNER, site=list(R.WORK_SITE), worked=tick, sound_tick=tick, sound_count=1,
                                    distance_sq=1.25, last_restock=tick, restocks_today=1, offer_uses=1))
    read = deepcopy(write)
    read.update(phase='read', jvm='654@fixture', jvm_started_ms=200)
    read['work_cooldown'].update(worked=tick + 2, sound_tick=tick + 2, cold_entity_ticks=0, raw_work_check=tick,
                                 cold_last_worked=tick, cold_check_cleared=True)
    return write, read


def banner_reports(run_id=RUN):
    write, read = reports(run_id)
    queen = dict(item='minecraft:banner', count=1, meta=0, loc_name='item.resourcefulbees.queen_bee_banner',
                 patterns=[['mr', 12], ['drs', 11], ['dls', 11], ['bs', 11], ['tt', 11], ['cbo', 11]])
    ordinary = dict(queen, loc_name='', patterns=[])
    placed, restored, drops = {}, {}, {}
    for name, x, wall, via, stack in (
        ('standing_harvest', 67, False, 'survival_harvest', queen),
        ('wall_support_loss', 71, True, 'support_loss', queen),
        ('standing_destroy', 75, False, 'destroy', queen),
        ('ordinary_harvest', 78, False, 'survival_harvest', ordinary),
    ):
        restored[name] = dict(pos=[x, 104, 72], block='minecraft:wall_banner' if wall else 'minecraft:standing_banner',
                              meta=5 if wall else 8,
                              tile=dict(id='resourcefulbees:queen_bee_banner' if stack is queen else 'minecraft:banner',
                                        base=0, patterns=deepcopy(stack['patterns'])))
        placed[name] = dict(deepcopy(restored[name]), hand='OFF_HAND' if wall else 'MAIN_HAND', use='SUCCESS', hand_empty=True)
        drops[name] = dict(via=via, entities=1, stack=deepcopy(stack))
    write['queen_banner'] = dict(trade_profession='resourcefulbees:beekeeper', trade_rank=5, offer_seed=7,
                                 trade_item=queen, placed=placed)
    read['queen_banner'] = dict(load_tick=read['worked']['tick'], anvil_tiles=4, restored=restored, drops=drops)
    return write, read


def process(pid):
    return dict(pid=pid, child_exit_confirmed=True, jvm_exit=0)


class EvidenceTests(unittest.TestCase):
    def test_only_writer_keeps_explicit_chest_override(self):
        write = json.loads(R.make_config(EXAMPLE, True))
        read = json.loads(R.make_config(EXAMPLE, False))
        self.assertEqual(write['mappings'], [R.OLD_ROW, R.CHEST_OVERRIDE])
        self.assertEqual(read['mappings'], [R.OLD_ROW])
        self.assertNotIn('generatedFallback', R.CHEST_OVERRIDE)

    def test_valid_synthetic_pair(self):
        write, read = reports()
        R.verify_report(write, 'write', RUN, process(321))
        R.verify_report(read, 'read', RUN, process(654), write)

    def test_negative_pair_evidence(self):
        variants = [('run_id', 'b' * 32), ('jvm', '321@fixture'), ('jvm_started_ms', 100),
                    ('checkpoint_tick', 302), ('world_seed', True), ('ffd', '1.7.0'), ('cold_entity_ticks', 1),
                    ('anvil_entity_and_ticket', False), ('reader_chest_mapping', True),
                    ('cold_populated_village_chunks', 0), ('released_tick', 303), ('no_site_until', 639),
                    ('old_chest_still_unclaimed', False), ('legacy.xp', 0), ('legacy.uses', 0),
                    ('village.house_template', 'fake:house'), ('village.anchors', []), ('village.rotation', 'NONE'),
                    ('pending.tick', 641), ('pending.distance_sq', 3.99), ('confirmed.distance_sq', 4),
                    ('worked.distance_sq', 1.73**2), ('worked.last_worked', 301), ('worked.owner', str(R.uuid4()))]
        for key, value in variants:
            with self.subTest(key=key):
                write, read = reports()
                scope, dot, field = key.partition('.')
                (read[scope] if dot else read)[field if dot else scope] = value
                with self.assertRaises(ValueError):
                    R.verify_report(read, 'read', RUN, process(654), write)

    def test_writer_rejects_wrong_sign_witnesses(self):
        for group, field, value in (
            ('village_sign_generation', 'backer', [512, 7, 521]),
            ('village_sign_generation', 'deferred_nbt_round_trip', False),
            ('village_sign_generation', 'queued_after_population', True),
            ('village_sign_generation', 'drop_count', 1),
            ('ordinary_wall_sign', 'unsupported_placement', 'SUCCESS'),
            ('ordinary_wall_sign', 'removed_on_support_loss', False),
            ('ordinary_wall_sign', 'drop_item', 'minecraft:sign'),
            ('ordinary_wall_sign', 'drop_count', 0),
            ('ordinary_wall_sign', 'drop_entities', 2),
        ):
            with self.subTest(group=group, field=field, value=value):
                write, _ = reports()
                write[group][field] = value
                with self.assertRaises(ValueError):
                    R.verify_report(write, 'write', RUN, process(321))

    def test_banner_validation_rejects_missing_or_changed_phase_evidence(self):
        write, read = banner_reports()
        R.verify_queen_banner(write, 'write', None)
        R.verify_queen_banner(read, 'read', write)
        for phase, path, value in (
            ('write', ('trade_rank',), 4),
            ('write', ('placed', 'wall_support_loss', 'hand'), 'MAIN_HAND'),
            ('write', ('placed', 'ordinary_harvest', 'tile', 'id'), R.BANNER_TILE),
            ('read', ('load_tick',), read['worked']['tick'] + 1),
            ('read', ('anvil_tiles',), 3),
            ('read', ('restored', 'standing_harvest', 'tile', 'id'), 'minecraft:banner'),
            ('read', ('drops', 'standing_destroy', 'entities'), 2),
            ('read', ('drops', 'standing_harvest', 'stack', 'loc_name'), ''),
            ('read', ('drops', 'wall_support_loss', 'stack', 'patterns'), list(reversed(R.BANNER_PATTERNS))),
            ('read', ('drops', 'ordinary_harvest', 'stack', 'loc_name'), R.BANNER_NAME),
        ):
            with self.subTest(phase=phase, field=path):
                report = deepcopy(write if phase == 'write' else read)
                target = report['queen_banner']
                for field in path[:-1]:
                    target = target[field]
                target[path[-1]] = value
                with self.assertRaises(ValueError):
                    R.verify_queen_banner(report, phase, write)
        for phase, report in zip(('write', 'read'), reports()):
            with self.assertRaisesRegex(ValueError, f'Missing {phase} queen banner witness'):
                R.verify_queen_banner(report, phase, write)

    def test_cooldown_rejects_late_work_wrong_owner_and_changed_budget(self):
        write, read = cooldown_reports()
        R.verify_report(write, 'write', RUN, process(321), work_cooldown=True)
        R.verify_report(read, 'read', RUN, process(654), write, work_cooldown=True)
        for changes in (
            {'worked': 605, 'sound_tick': 605}, {'uuid': '00000000-0000-0000-0000-000000000000'},
            {'last_restock': 307}, {'offer_uses': 0}, {'restocks_today': 2}, {'raw_work_check': 0},
            {'cold_check_cleared': False}, {'cold_entity_ticks': 1}, {'sound_count': 2},
        ):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                broken = deepcopy(read)
                broken['work_cooldown'].update(changes)
                R.verify_report(broken, 'read', RUN, process(654), write, work_cooldown=True)

    def test_process_must_really_exit(self):
        write, _ = reports()
        for exit_code, confirmed in ((0, False), (1, True), (259, True)):
            with self.subTest(exit_code=exit_code, confirmed=confirmed), self.assertRaises(ValueError):
                R.verify_report(write, 'write', RUN, dict(pid=321, jvm_exit=exit_code, child_exit_confirmed=confirmed))


class FileAndSlotTests(unittest.TestCase):
    def setUp(self):
        self.case = Path(tempfile.mkdtemp(prefix='fixture-', dir=TEST_ROOT)).resolve(strict=True)
        if self.case.parent != TEST_ROOT or not self.case.name.startswith('fixture-'):
            raise RuntimeError(f'Unhandled test directory: {self.case}')
        self.addCleanup(self.discard)

    def discard(self):
        if self.case.resolve(strict=True) != self.case or self.case.parent != TEST_ROOT:
            raise RuntimeError(f'Test directory was moved: {self.case}')
        shutil.rmtree(self.case)

    def test_duplicate_evidence_and_non_json_nan_rejected(self):
        p = self.case / 'synthetic-witness.json'
        for data in ('{"phase":"write","phase":"read"}', '{"distance_sq":NaN}'):
            p.write_text(data, encoding='utf-8')
            with self.assertRaises(ValueError):
                R.read_report(p)

    def test_region_checks_actual_slot_and_bounds(self):
        region_dir = self.case / 'region'
        region_dir.mkdir()
        test_region = region_dir / 'r.-1.0.mca'
        payload = bytearray(3 * 4096)
        address = 4 * (31 + 2 * 32)  # chunk (-1, 2)
        payload[address:address + 4] = (2 * 256 + 1).to_bytes(4, 'big')
        payload[8192:8198] = b'\x00\x00\x00\x02\x02\xff'
        test_region.write_bytes(payload)
        R.region_slot(self.case, -1, 2)
        with self.assertRaisesRegex(ValueError, 'No saved chunk'):
            R.region_slot(self.case, -2, 2)
        test_region.write_bytes(payload[:-1])
        with self.assertRaisesRegex(ValueError, 'No saved chunk'):
            R.region_slot(self.case, -1, 2)

    def test_receipt_create_is_exclusive(self):
        path = self.case / 'prior.json'
        path.write_bytes(b'prior')
        with self.assertRaises(FileExistsError):
            R.publish(self.case, path, {'fixture': 'synthetic'})
        self.assertEqual(path.read_bytes(), b'prior')

    def test_existing_diagnostic_log_is_not_overwritten(self):
        scratch = self.case / 'run'
        scratch.mkdir()
        receipts = self.case / 'receipts'
        receipts.mkdir()
        log = receipts / 'synthetic-write.log'
        log.write_bytes(b'previous diagnostics')
        with patch.object(R, 'preflight', return_value=(scratch, [], EXAMPLE, {})):
            with self.assertRaisesRegex(ValueError, 'Diagnostic log exists'):
                R.run(SimpleNamespace(receipt_name='synthetic.json'))
        self.assertEqual(log.read_bytes(), b'previous diagnostics')
        self.assertFalse((scratch / 'rb-active-instance').exists())

    def scenario(self, behavior, queen_banner=False, work_cooldown=False):
        scratch = self.case / 'run'
        scratch.mkdir()
        args = SimpleNamespace(receipt_name='synthetic.json', java=self.case / 'NO-JAVA-LAUNCHED',
                               queen_banner=queen_banner, work_cooldown=work_cooldown)
        hashes = {}
        for attr in ('probe', 'port', 'ffd'):
            p = self.case / (attr + '.jar')
            with ZipFile(p, 'x') as fixture_jar:
                fixture_jar.writestr('synthetic-fixture.txt', attr)
            setattr(args, attr + '_jar', p)
            hashes[attr] = R.sha(p)
        observed = []
        receipt = self.case / 'receipts/synthetic.json'

        def fake_launch(command, profile, env, log, state, timeout):
            phase = command[1].rsplit('=', 1)[1]
            nonce = next(arg.rsplit('=', 1)[1] for arg in command if arg.startswith('-Drb.beekeeperSave.id='))
            observed.append('launch-' + phase)
            self.assertEqual((profile / R.CONFIG).read_bytes(), R.make_config(EXAMPLE, phase == 'write' and not work_cooldown))
            self.assertEqual(Path(env['TMP']).parent, scratch / 'rb-active-instance')
            self.assertFalse(receipt.exists())
            log_config = log.parent / 'beekeeper-log4j2.xml'
            cp = command.index('-cp')
            self.assertIn(f'-Dlog4j.configurationFile={log_config.as_uri()}', command[:cp])
            self.assertEqual(R.BANNER_FLAG in command[:cp], queen_banner)
            self.assertEqual(R.WORK_COOLDOWN_FLAG in command[:cp], work_cooldown)
            self.assertEqual(Path(command[cp + 1]), log.parent / 'probe/rb-beekeeper-save-probe.jar')
            self.assertEqual(command[cp + 2:],
                             ['net.minecraft.launchwrapper.Launch', '--tweakClass',
                              R.PACKAGE + '.launch.BeekeeperSaveTweaker', '--gameDir', str(profile)])
            self.assertEqual({p.name for p in (profile / 'mods').iterdir()}, {'resourcefulbees-port.jar', R.FFD_NAME})
            layout = ElementTree.parse(log_config).find('./Appenders/Console/PatternLayout')
            self.assertIn('%m%n%ex{full}', layout.attrib['pattern'])
            self.assertNotIn('minecraftFormatting', layout.attrib['pattern'])
            log.write_bytes(SYNTHETIC_LOG)
            state['launch_attempted'] = True
            if phase == 'write' and behavior == 'unconfirmed':
                raise subprocess.TimeoutExpired('synthetic', 1)
            state.update(process(321 if phase == 'write' else 654))
            if phase == 'write' and behavior == 'nonzero':
                state['jvm_exit'] = 4
                return
            build_report = reports
            if queen_banner and behavior != 'no_banner':
                build_report = banner_reports
            if work_cooldown and behavior != 'no_cooldown':
                build_report = cooldown_reports
            row = build_report(nonce)[phase == 'read']
            (profile / f'beekeeper-save-{phase}.json').write_text(json.dumps(row), encoding='utf-8')

        def fake_checkpoint(profile, report):
            observed.append('checkpoint-' + report['phase'])
            return {'synthetic.mca': 'changed' if report['phase'] == 'read' and behavior == 'mutated' else 'same'}

        with patch.object(R, 'preflight', return_value=(scratch, [args.probe_jar], EXAMPLE, hashes)), \
                patch.object(R, 'launch', side_effect=fake_launch), patch.object(R, 'checkpoint', side_effect=fake_checkpoint):
            code = R.run(args)
            old = receipt.read_bytes()
            with self.assertRaisesRegex(ValueError, 'Receipt exists'):
                R.run(args)
            self.assertEqual(receipt.read_bytes(), old)
        return scratch, code, json.loads(old), observed

    def test_two_sequential_phase_witnesses_and_cleanup(self):
        scratch, code, proof, observed = self.scenario('complete')
        self.assertEqual((code, proof['status']), (0, 'PASS'))  # A contract test, not a Forge result.
        self.assertEqual(observed, ['launch-write', 'checkpoint-write', 'launch-read', 'checkpoint-read'])
        self.assertFalse((scratch / 'rb-active-instance').exists())
        self.assertFalse((self.case / 'receipts/synthetic-write.log').exists())

    def test_opt_in_banner_uses_same_two_phase_slot(self):
        scratch, code, proof, observed = self.scenario('complete', queen_banner=True)
        self.assertEqual((code, proof['status'], proof['queen_banner']), (0, 'PASS', True))  # Synthetic.
        self.assertEqual(observed, ['launch-write', 'checkpoint-write', 'launch-read', 'checkpoint-read'])
        self.assertFalse((scratch / 'rb-active-instance').exists())

    def test_unextended_writer_never_starts_opt_in_reader(self):
        _, code, proof, observed = self.scenario('no_banner', queen_banner=True)
        self.assertEqual((code, proof['status']), (1, 'FAIL'))
        self.assertEqual(observed, ['launch-write'])
        self.assertIn('Missing write queen banner witness', proof['error'])

    def test_opt_in_cooldown_has_its_own_witness_and_uses_one_slot(self):
        scratch, code, proof, observed = self.scenario('complete', work_cooldown=True)
        self.assertEqual((code, proof['status'], proof['work_cooldown']), (0, 'PASS', True))
        self.assertEqual(observed, ['launch-write', 'checkpoint-write', 'launch-read', 'checkpoint-read'])
        self.assertFalse((scratch / 'rb-active-instance').exists())

    def test_cooldown_receipt_replay_without_a_slot_or_java(self):
        scratch, code, _, _ = self.scenario('complete', work_cooldown=True)
        self.assertEqual(code, 0)
        receipt = self.case / 'receipts/synthetic.json'
        with patch('sys.argv', [__file__, '--replay-cooldown', str(receipt)]), \
                patch.object(R, 'run', side_effect=AssertionError('Replay must not launch')):
            self.assertEqual(R.main(), 0)
        self.assertFalse((scratch / 'rb-active-instance').exists())

    def test_cooldown_receipt_replay_rejects_changed_evidence(self):
        _, _, proof, _ = self.scenario('complete', work_cooldown=True)
        for keys, value in (
            (('work_cooldown',), False), (('reader_left_checkpoint_unchanged',), False),
            (('phases', 'read', 'expected_config_sha256'), 'a' * 64), (('phases', 'read', 'jvm_exit'), 1),
            (('phases', 'read', 'witness', 'work_cooldown', 'cold_check_cleared'), False),
        ):
            with self.subTest(keys=keys):
                broken = deepcopy(proof)
                target = broken
                for key in keys[:-1]:
                    target = target[key]
                target[keys[-1]] = value
                path = self.case / 'broken.json'
                path.write_text(json.dumps(broken), encoding='utf-8')
                with self.assertRaises(ValueError):
                    R.replay_work_cooldown(path)

    def test_ordinary_writer_does_not_count_as_cooldown_evidence(self):
        _, code, proof, observed = self.scenario('no_cooldown', work_cooldown=True)
        self.assertEqual((code, proof['status']), (1, 'FAIL'))
        self.assertIn('Missing write work cooldown witness', proof['error'])
        self.assertEqual(observed, ['launch-write'])

    def test_nonzero_writer_never_starts_reader(self):
        scratch, code, proof, observed = self.scenario('nonzero')
        self.assertEqual((code, proof['status']), (1, 'FAIL'))
        self.assertEqual(observed, ['launch-write'])
        self.assertFalse((scratch / 'rb-active-instance').exists())
        phase = proof['phases']['write']
        self.assertEqual(proof['error'], 'ValueError: write JVM exited 4; full log: synthetic-write.log')
        self.assertNotIn('NoClassDefFoundError', phase['log_tail'])
        self.assertEqual((self.case / 'receipts' / phase['log_file']).read_bytes(), SYNTHETIC_LOG)
        self.assertFalse((self.case / 'receipts/synthetic-read.log').exists())

    def test_checkpoint_mutation_fails_even_after_both_exited(self):
        _, code, proof, observed = self.scenario('mutated')
        self.assertEqual((code, proof['status'], proof['reader_left_checkpoint_unchanged']), (1, 'FAIL', False))
        self.assertEqual(observed[-1], 'checkpoint-read')

    def test_unconfirmed_process_retains_slot_and_blocks_second_attempt(self):
        scratch, code, proof, observed = self.scenario('unconfirmed')
        self.assertEqual((code, proof['status'], proof['runtime']['policy']), (1, 'FAIL', 'retain_unconfirmed_jvm'))
        self.assertEqual(observed, ['launch-write'])
        with self.assertRaises(FileExistsError):
            R.SLOT['reserve_runtime'](scratch)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test-root', type=Path, required=True, help='Explicit disposable fixture parent; never the shared slot')
    opts = parser.parse_args()
    TEST_ROOT = opts.test_root.resolve(strict=True)
    if not TEST_ROOT.is_dir() or any(p.name == 'rb-active-instance' or (p / '.git').exists()
                                     for p in (TEST_ROOT, *TEST_ROOT.parents)):
        parser.error('Use a dedicated test directory outside the active profile and checkout')
    unittest.main(argv=[__file__], verbosity=2)
