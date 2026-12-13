"""Synthetic cold-contract counterexamples only. No live receipt, log, game or window is created."""

import copy
import unittest
from unittest.mock import patch

import check_forge_window as w
from test_window_plan import RUN, WORLD, PROBE_SHA, inputs

F, REF = w.F, w.REF
ARM_TICK, PID = 24025, 2031
PLAYER = 'e711fa4f-08a4-493b-a5b4-2187cb20fdb7'
BEE = 'bb7fe1f6-523f-4464-a996-6037398d3fed'


class ForgeWindowArchive(unittest.TestCase):
    def setUp(self):
        self.terrain, self.scout = inputs('forge')
        self.terrain.update(terrain_sha256=w.sha(self.scout), receipt_sha256='c' * 64)
        self.plan = REF['make_plan'](self.scout, 'forge', RUN, WORLD, PROBE_SHA)
        self.raw = {'plan': REF['encode'](self.plan)}
        self.raw['binding'] = REF['encode'](REF['forge_binding'](self.raw['plan'], self.scout))
        self.proof = dict(schema=F['WITNESS'], plan_sha256=w.sha(self.raw['plan']), run_id=RUN, world=WORLD,
                          status='COMPLETE', error=None, warmup_residents=3, start_day_tick=25,
                          runtime=dict(forge=F['FORGE'], ffd_sha256=F['FFD_SHA'], host='integrated', seed=F['SEED'],
                                       dimension=0, preset='normal', active_mods=sorted(F['MODS'] | F['BUILTINS']),
                                       port_sha256=self.plan['port_sha256'], probe_sha256=PROBE_SHA),
                          player=dict(uuid=PLAYER, position=[0.5, 64.0, 0.5], view_distance=10, biome=F['PLAINS']),
                          ticks=[[i, i + 1] for i in range(ARM_TICK, ARM_TICK + 7200)],
                          joins=[dict(uuid=BEE, tick=ARM_TICK + 1200, pos=[128, 51, 0], biome='minecraft:forest',
                                      stack=list(F['STACK']), species='resourcefulbees:coal_bee', cancelled=False, end='same_alive')])
        self.receipt = dict(schema=w.SCHEMA, run_id=RUN, world=WORLD,
                            runtime=dict(pid=PID, path=str(w.SLOT), host='stock_forge_integrated', input_mode='human-visible',
                                         fresh_save=True, normal_ui_exit=True, child_exit_confirmed=True, jvm_exit=0),
                            wall_ms=dict(process_start_to_world_entry=30000, world_entry_to_anchor=72000,
                                         anchor_to_window_start=102000, window_start_to_complete=360000, normal_shutdown=11000),
                            inputs_sha256=dict(forge=REF['FORGE_SHA'], vanilla_client=w.CLIENT_SHA, ffd=F['FFD_SHA'],
                                               rb=self.plan['port_sha256'], probe=PROBE_SHA, protocol=REF['PROTOCOL_SHA'],
                                               terrain_receipt=self.terrain['receipt_sha256']))
        self.render_witness_and_log()

    def render_witness_and_log(self):
        self.raw['witness'] = REF['encode'](self.proof)
        lines = [
            '[23:48:57] [main/INFO] [LaunchWrapper]: Launching wrapped minecraft {net.minecraft.client.main.Main}',
            f'[23:49:12] [Client thread/INFO] [rb_open_world_loose_bee_smoke]: RB_LOOSE_WINDOW PLAN_FROZEN {RUN} {w.sha(self.raw["plan"])} {PID}',
            '[23:49:18] [Server thread/INFO] [minecraft/IntegratedServer]: Starting integrated minecraft server version 1.12.2',
            f'[23:59:59] [Server thread/INFO] [rb_open_world_loose_bee_smoke]: RB_LOOSE_WINDOW WINDOW_START {RUN} {ARM_TICK}',
            f'[00:05:59] [Server thread/INFO] [rb_open_world_loose_bee_smoke]: RB_LOOSE_WINDOW WINDOW_COMPLETE {RUN} {w.sha(self.raw["witness"])}',
            '[00:06:00] [Server thread/INFO] [minecraft/MinecraftServer]: Stopping server',
            '[00:06:09] [Client thread/INFO] [minecraft/Minecraft]: Stopping!',
        ]
        # Real log layout with two different threads and midnight rollover. The phase durations come from the host, not these times.
        self.raw['log'] = ('\r\n'.join(lines) + '\r\n').encode('ascii')

    def receipt_raw(self):
        return REF['encode'](self.receipt | dict(files_sha256={key: w.sha(value) for key, value in self.raw.items()}))

    def verify(self):
        raw = self.receipt_raw()
        pin = w.sha(raw)
        return w.verify_capture(w.checked_receipt(raw, pin), pin, self.terrain, self.scout, self.raw)

    def test_positive_counts_confirmed_before_motion_in_one_6000_tick_window(self):
        result = self.verify()
        self.assertEqual(result['scope'], 'forge_base_frame_single_window')
        self.assertFalse(result['paired'])
        self.assertEqual(result['status'], 'OBSERVED')
        data = result['data']
        self.assertEqual((data['start_tick'], data['observed_ticks'], data['players']), (ARM_TICK + 1200, 6000, 1))
        self.assertEqual(data['arrivals'][0]['pos'], [128, 51, 0])
        self.assertEqual(data['arrivals'][0]['biome'], 'minecraft:forest')

    def test_zero_requires_a_confirmed_native_bat_in_the_same_window(self):
        self.proof['joins'][0].update(species=F['BAT'])
        self.render_witness_and_log()
        self.assertEqual(self.verify()['data']['arrivals'], [])
        self.proof['joins'][0].update(end='missing')
        self.render_witness_and_log()
        result = self.verify()
        self.assertEqual(result['status'], 'UNAVAILABLE')
        self.assertNotIn('data', result)

    def test_resealed_archive_does_not_bypass_raw_native_path_or_tick_checks(self):
        for change in (lambda q: q['joins'][0]['stack'].__setitem__(3, 'net.minecraft.world.WorldEntitySpawner.func_77191_a'),
                       lambda q: q['ticks'].pop(1300), lambda q: q['player'].update(position=[16.0, 64.0, 0.0])):
            with self.subTest(change=change):
                saved = copy.deepcopy(self.proof)
                change(self.proof)
                self.render_witness_and_log()
                with self.assertRaises(ValueError):
                    self.verify()
                self.proof = saved

    def test_fixture_scout_and_receipt_byte_pin_are_not_window_admission(self):
        raw = self.receipt_raw()
        with self.assertRaisesRegex(ValueError, 'receipt SHA-256'):
            w.checked_receipt(raw + b'\n', w.sha(raw))
        for schema in ('rb-forge-open-world-loose-bee-terrain-receipt/v1', 1):
            wrong = REF['encode'](self.receipt | {'schema': schema})
            with self.assertRaisesRegex(ValueError, 'window receipt'):
                w.checked_receipt(wrong, w.sha(wrong))
        self.terrain['selection']['status'] = 'UNAVAILABLE'
        with self.assertRaisesRegex(ValueError, 'certified Forge base-frame anchor'):
            self.verify()

    def test_exact_sidecars_and_observer_witness_hash_are_both_required(self):
        receipt = self.receipt_raw()
        pin = w.sha(receipt)
        self.raw['witness'] += b'\n'   # Equivalent JSON, but edited raw bytes.
        with self.assertRaisesRegex(ValueError, 'sidecar bytes changed'):
            w.verify_capture(w.checked_receipt(receipt, pin), pin, self.terrain, self.scout, self.raw)
        with self.assertRaisesRegex(ValueError, 'log marker'):
            self.verify()             # Even after a new host pin, the original JVM log differs.

    def test_wrong_program_logger_pid_run_arm_or_shutdown_never_promotes(self):
        log = self.raw['log']
        lines = log.splitlines(keepends=True)
        for altered in (log.replace(b'net.minecraft.client.main.Main', b'fixture.Main'),
                        log.replace(b'[rb_open_world_loose_bee_smoke]', b'[minecraft/GuiNewChat]'),
                        log.replace(b' 2031\r\n', b' 2032\r\n'),
                        log.replace(b' 24025\r\n', b' 24026\r\n'),
                        log.replace(RUN.encode(), PLAYER.encode()),
                        b''.join(lines[:3] + lines[4:5] + lines[3:4] + lines[5:]),
                        b''.join(lines + [lines[2]]), b''.join(lines[:5]),
                        log + b'[00:06:15] [Server thread/ERROR] [rb_open_world_loose_bee_smoke]: RB_LOOSE_WINDOW WINDOW_ABORTED\n'):
            with self.subTest(altered=altered):
                self.raw['log'] = altered
                with self.assertRaisesRegex(ValueError, 'marker'):
                    self.verify()

    def test_host_no_automation_and_true_exit_are_separate_requirements(self):
        for key, value in (('input_mode', 'native-keys-visible'), ('fresh_save', False), ('normal_ui_exit', False),
                           ('child_exit_confirmed', False), ('jvm_exit', 1), ('jvm_exit', False), ('pid', True)):
            with self.subTest(key=key, value=value):
                before = self.receipt['runtime'][key]
                self.receipt['runtime'][key] = value
                with self.assertRaises(ValueError):
                    self.verify()
                self.receipt['runtime'][key] = before
        self.receipt['wall_ms']['window_start_to_complete'] = 600001
        with self.assertRaisesRegex(ValueError, 'wall ms'):
            self.verify()

    def test_archive_uses_only_canonical_receipt_siblings_not_the_slot(self):
        path = w.RECEIPTS / 'not-a-real-window.json'
        terrain_path = w.RECEIPTS / 'not-a-real-scout.json'
        proof = self.receipt_raw()
        items = {path: proof} | {path.with_suffix(ext): self.raw[k] for k, ext in w.SUFFIXES.items()}
        with patch.object(w, 'real_file'), patch.object(w, 'archive', return_value=(self.terrain, self.scout)) as scout, \
             patch.object(w, 'read', side_effect=lambda p, _: items[p]) as read:
            self.assertEqual(w.verify_archive(path, w.sha(proof), terrain_path)['status'], 'OBSERVED')
            scout.assert_called_once_with('forge', terrain_path)
            self.assertEqual([call.args[0] for call in read.call_args_list], list(items))
            with self.assertRaisesRegex(ValueError, 'validation receipts'):
                w.verify_archive(w.SLOT / path.name, w.sha(proof), terrain_path)


if __name__ == '__main__':
    unittest.main()
