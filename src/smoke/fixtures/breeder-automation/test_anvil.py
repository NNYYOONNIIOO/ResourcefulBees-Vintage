"""Offline Anvil receipt and two-process orchestration contracts; no slot or child process."""

from pathlib import Path
import runpy
import unittest
from unittest.mock import Mock, patch


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
RUN_ID = 'cafefeed' * 4
RUNTIME = dict(schema='breeder-anvil/v1', status='PASS', run_id=RUN_ID, java='1.8.0_202',
               forge='14.23.5.2859', ffd='1.7.1', port='resourcefulbees-port.jar', pos=[-12, 96, 11], saved_tick=156)
TIMERS = [133, 43, 400, 500]
WRITER = dict(RUNTIME, phase='write', jvm_started_at_ms=1000, warm_start=23,
              saved_timers=TIMERS, saved_inventory_verified=True, vanilla_stop_observed=True)
READER = dict(RUNTIME, phase='read', jvm_started_at_ms=2000, before_tick=156, after_tick=157,
              anvil_timers=TIMERS, reopened_timers=TIMERS, first_tick_timers=[0, 0, 100, 0],
              remaining_inputs=[2, 1, 0, 4, 2, 1], child='minecraft:diamond', anvil_inventory_verified=True,
              reopened_inventory_verified=True, first_tick_inventory_verified=True)


class AnvilContracts(unittest.TestCase):
    def test_realistic_graceful_shutdown_tick_can_follow_the_threshold(self):
        RUNNER['validate_anvil'](WRITER, 'write', RUN_ID)
        RUNNER['validate_anvil'](READER, 'read', RUN_ID, WRITER)

    def test_writer_must_have_both_clocks_and_saved_inventory(self):
        for delta in ({'saved_timers': [133, 0, 400, 500]}, {'saved_tick': 152},
                      {'saved_inventory_verified': 1}, {'phase': 'read'}, {'pos': [-12, 97, 11]}):
            with self.subTest(delta=delta), self.assertRaises(ValueError):
                RUNNER['validate_anvil'](dict(WRITER, **delta), 'write', RUN_ID)

    def test_writer_rejects_pre_stop_pass(self):
        for marker in (None, False, 1):
            with self.subTest(marker=marker), self.assertRaisesRegex(ValueError, 'vanilla stop lifecycle'):
                RUNNER['validate_anvil'](dict(WRITER, vanilla_stop_observed=marker), 'write', RUN_ID)
        with self.assertRaisesRegex(ValueError, 'vanilla stop lifecycle'):
            RUNNER['validate_anvil']({k: v for k, v in WRITER.items() if k != 'vanilla_stop_observed'}, 'write', RUN_ID)

    def test_reject_stale_or_uncoupled_reader(self):
        for delta in ({'run_id': 'a' * 32}, {'jvm_started_at_ms': 1000}, {'pos': [4, 96, 11]},
                      {'saved_tick': 157}, {'before_tick': 157}, {'after_tick': 158}):
            with self.subTest(delta=delta), self.assertRaises(ValueError):
                RUNNER['validate_anvil'](dict(READER, **delta), 'read', RUN_ID, WRITER)

    def test_reject_wrong_or_unverified_anvil_and_first_tick_state(self):
        for delta in ({'anvil_timers': [0, 43, 400, 500]}, {'reopened_timers': [133, 0, 400, 500]},
                      {'first_tick_timers': [134, 44, 400, 500]}, {'remaining_inputs': [2, 1, 0, 3, 2, 1]},
                      {'remaining_inputs': [2, True, 0, 4, 2, 1]}, {'child': 'minecraft:gold_ingot'},
                      {'anvil_inventory_verified': False}, {'reopened_inventory_verified': False},
                      {'first_tick_inventory_verified': False}):
            with self.subTest(delta=delta), self.assertRaises(ValueError):
                RUNNER['validate_anvil'](dict(READER, **delta), 'read', RUN_ID, WRITER)

    def test_both_phases_require_confirmed_clean_private_process_exit(self):
        ok = 'Input desktop: Default; private child desktop: WinSta0\\Fixture\nPrivate child PID: 42\nPrivate child exit: 0\n'
        for phase in ('write', 'read'):
            for witness, wrapper, valid in ((ok, 0, True), (ok, 1, False), (ok, None, False),
                                             (ok.replace('exit: 0', 'exit: 3'), 3, False),
                                             (ok.replace('exit: 0', 'exit: 4294967295'), 4294967295, False),
                                             (ok.replace('\\Fixture', '\\Default'), 0, False),
                                             (ok.split('Private child exit:')[0], 0, False)):
                with self.subTest(phase=phase, wrapper=wrapper, witness=witness):
                    child = RUNNER['SHARED']['confirmed_exit'](witness, wrapper)
                    state = dict(launcher_exit=wrapper, jvm_exit=child, child_exit_confirmed=child is not None)
                    if valid:
                        self.assertEqual(RUNNER['require_anvil_exit'](state, witness, phase), 42)
                    else:
                        with self.assertRaises(ValueError):
                            RUNNER['require_anvil_exit'](state, witness, phase)

    def orchestrate(self, saved_hashes, *, writer=WRITER, reader_pid=43):
        result = {'run_id': RUN_ID, 'phases': {}}
        phases = []

        def simulated_phase(root, paths, hashes, proof, phase):
            self.assertEqual(root, Path('mock-owned-slot'))
            phases.append(phase)
            proof['phases'][phase] = {'pid': 42 if phase == 'write' else reader_pid}
            return writer if phase == 'write' else READER

        run = RUNNER['run_anvil']
        patches = dict(anvil_phase=simulated_phase, anvil_hashes=Mock(side_effect=saved_hashes), sha=Mock(return_value='stable'))
        return patch.dict(run.__globals__, patches), phases, result

    def test_one_slot_and_same_anvil_bytes_before_two_distinct_jvms(self):
        saved = {'level.dat': 'a', 'region/r.-1.0.mca': 'b'}
        context, phases, result = self.orchestrate([saved, saved])
        with context:
            RUNNER['run_anvil'](Path('mock-owned-slot'), {}, dict.fromkeys(('port', 'ffd', 'probe'), 'stable'), result)
        self.assertEqual(phases, ['write', 'read'])
        self.assertEqual(result['written_world'], saved)

    def test_do_not_launch_reader_after_writer_or_save_failure(self):
        saved = {'level.dat': 'a', 'region/r.-1.0.mca': 'b'}
        for hashes, writer in (([saved, dict(saved, **{'level.dat': 'changed'})], WRITER),
                               ([ValueError('no Anvil file')], WRITER), ([], dict(WRITER, run_id='old'))):
            with self.subTest(hashes=hashes, writer=writer):
                context, phases, result = self.orchestrate(hashes, writer=writer)
                with context, self.assertRaises(ValueError):
                    RUNNER['run_anvil'](Path('mock-owned-slot'), {}, dict.fromkeys(('port', 'ffd', 'probe'), 'stable'), result)
                self.assertEqual(phases, ['write'])

    def test_reject_reused_pid_even_with_good_game_results(self):
        saved = {'level.dat': 'a', 'region/r.-1.0.mca': 'b'}
        context, phases, result = self.orchestrate([saved, saved], reader_pid=42)
        with context, self.assertRaisesRegex(ValueError, 'reused the writer PID'):
            RUNNER['run_anvil'](Path('mock-owned-slot'), {}, dict.fromkeys(('port', 'ffd', 'probe'), 'stable'), result)
        self.assertEqual(phases, ['write', 'read'])


if __name__ == '__main__':
    unittest.main()
