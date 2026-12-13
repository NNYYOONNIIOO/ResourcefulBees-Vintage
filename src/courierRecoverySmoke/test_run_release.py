"""Offline evidence checks only: these fabricated receipts are never accepted as actual game results."""
from contextlib import redirect_stderr
from copy import deepcopy
from io import StringIO
from pathlib import Path
import runpy
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
VERIFY = RUNNER['validate_pair']


def proof(resource, mode):
    dose, partial = RUNNER['DOSES'][resource]
    accepted = partial if mode == 'PARTIAL' else 0
    count = int(accepted > 0)
    route, worker = RUNNER['ROUTE'], RUNNER['WORKER']
    colony_id = 'afcb3810-b0d3-47c1-ae75-b83d2e26f986'
    colony = {'id': colony_id, 'assignment': route, 'original': True, 'pending': True, 'occupants': 0, 'ready': False}
    bee = {'uuid': worker, 'colony': colony_id, 'route': route, 'cargo': dose - accepted, 'controller': 2199023288420,
           'dimension': 0, 'position': [21.5 if accepted else 16.5, 100.5, 12.5],
           'state': 'BLOCKED' if accepted else 'TRAVELING_TO_DESTINATION'}
    source = {'amount': 0, 'allowance': 0, 'inserts': 0, 'extracts': 1}
    edited = {'amount': 0, 'allowance': dose, 'inserts': 0, 'extracts': 0}
    old = {'amount': accepted, 'allowance': 0, 'inserts': count, 'extracts': 0}
    saved = {'worldTick': 81, 'bee': bee, 'colony': colony, 'source': source, 'oldPort': old, 'edited': edited}
    header = {'dose': dose, 'preAccepted': accepted}
    pickup = dict(saved, worldTick=62, bee=dict(bee, cargo=dose, position=[12.5, 100.5, 12.5]),
                  colony=dict(colony, pending=False), oldPort=dict(old, amount=0, inserts=0, allowance=dose))
    write = dict(header, explicitSave=saved, explicitSaveEvents=1, pickup=pickup)
    after = dict(saved, oldPort=dict(old, amount=dose, allowance=dose + accepted, inserts=count + 1), bee=dict(bee, cargo=0))
    reopen = dict(header, anvil=saved, reopenJoins=1, joined=dict(bee, state='TRAVELING_TO_DESTINATION'),
                  first=dict(saved, worldTick=82), held=dict(saved, worldTick=121, bee=dict(bee, state='BLOCKED', position=[21.5, 100.5, 12.5])),
                  delivered=dict(after, worldTick=127),
                  settled=dict(after, worldTick=194, bee=None, colony=dict(colony, pending=False, original=False, occupants=1)))
    return deepcopy(write), deepcopy(reopen)


class EvidenceTest(unittest.TestCase):
    def test_supported_resources_at_both_checkpoint_windows(self):
        for resource in RUNNER['DOSES']:
            for mode in ('IN_FLIGHT', 'PARTIAL'):
                with self.subTest(resource=resource, mode=mode):
                    VERIFY(*proof(resource, mode), resource, mode)

    def test_rejects_pickup_from_outside_the_source_or_a_later_tick(self):
        for key, value in (('worldTick', 81), ('bee', {**proof('ITEM', 'IN_FLIGHT')[0]['pickup']['bee'], 'position': [1, 2, 3]})):
            with self.subTest(key=key):
                write, reopen = proof('ITEM', 'IN_FLIGHT')
                write['pickup'][key] = value
                with self.assertRaises(ValueError):
                    VERIFY(write, reopen, 'ITEM', 'IN_FLIGHT')

    def test_rejects_only_a_writer_save(self):
        write, reopen = proof('ITEM', 'IN_FLIGHT')
        del reopen['joined']
        with self.assertRaises((ValueError, KeyError)):
            VERIFY(write, reopen, 'ITEM', 'IN_FLIGHT')

    def test_rejects_later_or_mismatched_anvil(self):
        write, reopen = proof('ITEM', 'IN_FLIGHT')
        reopen['anvil']['worldTick'] += 1
        with self.assertRaises(ValueError):
            VERIFY(write, reopen, 'ITEM', 'IN_FLIGHT')

    def test_rejects_replacement_or_duplicate_join(self):
        for key, value in (('uuid', 'a new bee'), ('route', 'different route'), ('cargo', 0),
                           ('state', 'BLOCKED'), ('position', [0, 0, 0])):
            with self.subTest(key=key):
                write, reopen = proof('FLUID', 'PARTIAL')
                reopen['joined'][key] = value
                with self.assertRaises(ValueError):
                    VERIFY(write, reopen, 'FLUID', 'PARTIAL')
        write, reopen = proof('ENERGY', 'PARTIAL')
        reopen['reopenJoins'] = 2
        with self.assertRaises(ValueError):
            VERIFY(write, reopen, 'ENERGY', 'PARTIAL')

    def test_rejects_wrong_endpoint_or_duplicate_commit(self):
        for port, key, amount in (('edited', 'amount', 9), ('edited', 'inserts', 1), ('oldPort', 'inserts', 3),
                                  ('oldPort', 'amount', 22), ('oldPort', 'allowance', 0), ('source', 'extracts', 2)):
            with self.subTest(port=port, key=key):
                write, reopen = proof('ITEM', 'PARTIAL')
                reopen['settled'][port][key] = amount
                with self.assertRaises(ValueError):
                    VERIFY(write, reopen, 'ITEM', 'PARTIAL')

    def test_rejects_early_release_or_early_edit(self):
        write, reopen = proof('ENERGY', 'IN_FLIGHT')
        reopen['held']['worldTick'] = reopen['first']['worldTick'] + 31
        with self.assertRaises(ValueError):
            VERIFY(write, reopen, 'ENERGY', 'IN_FLIGHT')
        write, reopen = proof('FLUID', 'IN_FLIGHT')
        reopen['first']['colony']['pending'] = False
        with self.assertRaises(ValueError):
            VERIFY(write, reopen, 'FLUID', 'IN_FLIGHT')

    def test_rejects_invalid_flight_checkpoint_or_short_end_watch(self):
        for position in ([12.5, 100.5, 12.5], [23.5, 100.5, 12.5], [27.5, 100.5, 12.5]):
            with self.subTest(position=position):
                write, reopen = proof('ITEM', 'IN_FLIGHT')
                for sample in (write['explicitSave']['bee'], reopen['anvil']['bee'], reopen['joined']):
                    sample['position'] = position
                with self.assertRaises(ValueError):
                    VERIFY(write, reopen, 'ITEM', 'IN_FLIGHT')
        write, reopen = proof('FLUID', 'PARTIAL')
        reopen['settled']['worldTick'] = reopen['delivered']['worldTick'] + 63
        with self.assertRaises(ValueError):
            VERIFY(write, reopen, 'FLUID', 'PARTIAL')


class EnergyPortWitnessTest(unittest.TestCase):
    def proof(self):
        return {'energyPorts': deepcopy(RUNNER['ENERGY_ROWS']), 'explicitSaveEvents': 0, 'reopenJoins': 0}

    def test_exact_energy_port_rows_without_recovery(self):
        RUNNER['validate_energy_ports'](self.proof())

    def test_rejects_truncated_pickup_wrong_side_lost_cargo_and_extra_debit(self):
        for row, index, value in (('partial_pickup', 2, 250), ('partial_wrong_face', 4, 1),
                                  ('full_delivery', 2, 0), ('partial_retry', 3, 2), ('full_probe', 2, False)):
            with self.subTest(row=row, index=index):
                result = self.proof()
                result['energyPorts'][row][index] = value
                with self.assertRaises(ValueError):
                    RUNNER['validate_energy_ports'](result)

    def test_rejects_missing_retry_or_recovery_evidence_in_the_same_run(self):
        result = self.proof()
        del result['energyPorts']['partial_retry']
        with self.assertRaises(ValueError):
            RUNNER['validate_energy_ports'](result)
        for key, value in (('explicitSaveEvents', 1), ('reopenJoins', 1), ('anvil', {})):
            with self.subTest(key=key):
                result = self.proof()
                result[key] = value
                with self.assertRaises(ValueError):
                    RUNNER['validate_energy_ports'](result)

    def test_port_scope_disables_interruption_but_old_phases_do_not(self):
        here = Path(__file__).parent
        runtime = (['client.jar'], here, here, '1.12', {'id': 'forge', 'mainClass': 'net.minecraft.launchwrapper.Launch'})
        prefix = '-D' + RUNNER['PREFIX']
        for phase, expected in (('write', 'true'), ('reopen', 'true'), (RUNNER['ENERGY_PHASE'], 'false')):
            args = RUNNER['stock_args'](SimpleNamespace(resource='ENERGY', mode='PORT_CONTRACT'),
                                        here, phase, 'nonce', here, here, runtime)
            self.assertIn(f'{prefix}phase={phase}', args)
            self.assertIn(f'{prefix}interruptAfterFlush={expected}', args)

    def test_cli_keeps_recovery_defaults_and_rejects_mixed_modes(self):
        main = RUNNER['main']
        here = str(Path(__file__).resolve())
        base = [here, '--receipt', 'offline.json', '--port-candidate', 'offline', '--port-sha256', '0' * 64]
        for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch', 'private-launcher'):
            base += ['--' + name, here]
        seen = []
        with patch.dict(main.__globals__, {'run': lambda opts: seen.append(opts) or 0}):
            for argv in (base, base + ['--energy-port-contract']):
                with patch.object(sys, 'argv', argv):
                    self.assertEqual(0, main())
            for flag, val in (('--resource', 'ENERGY'), ('--mode', 'PARTIAL')):
                with patch.object(sys, 'argv', base + ['--energy-port-contract', flag, val]), redirect_stderr(StringIO()):
                    with self.assertRaises(SystemExit) as error:
                        main()
                    self.assertEqual(2, error.exception.code)
        self.assertEqual([(False, 'ITEM', 'IN_FLIGHT'), (True, 'ENERGY', 'PORT_CONTRACT')],
                         [(opt.energy_port_contract, opt.resource, opt.mode) for opt in seen])


class FluidPickupWitnessTest(unittest.TestCase):
    @staticmethod
    def proof():
        def row(tick, state, counts, distances=(25, 25)):
            return dict(tick=tick, state=state, assigned=state != 'IDLE', counts=counts,
                        sourceDistanceSq=distances[0], sinkDistanceSq=distances[1])

        def trip(full, start):
            remaining = 1000 if full else 500
            rows = {
                'ready': row(start, 'IDLE', [1500, 3596, 0, 0, 1, 0]),
                'assigned': row(start+1, 'TRAVELING_TO_SOURCE', [1500, 3596, 0, 0, 1, 0]),
                'pickup': row(start+12, 'TRAVELING_TO_DESTINATION', [500, 4096 if full else 3596, 1000, 1,
                                                                      2 if full else 1, 0], (1.5, 80)),
                'first_reject': row(start+42, 'BLOCKED', [500, 4096, remaining, 1, 2, 1], (90, 2.5)),
                'full_retry': row(start+74, 'BLOCKED', [500, 4096, remaining, 1, 2, 3], (90, 2.5)),
                'room_reopened': row(start+74, 'BLOCKED', [500, 4096-remaining, remaining, 1, 2, 3], (90, 2.5)),
                'delivered': row(start+82, 'RETURNING', [500, 4096, 0, 1, 3, 3], (90, 2.5)),
            }
            if full:
                rows['after_fill'] = row(start+1, 'TRAVELING_TO_SOURCE', [1500, 4096, 0, 0, 2, 0])
            else:
                rows['first_delivery'] = row(start+25, 'DELIVERING', [500, 4096, 500, 1, 2, 0], (90, 2.5))
            return dict(rows=rows, face='WEST', worker='00000000-0000-0000-0000-000000000066' if full else RUNNER['WORKER'],
                        route='00000000-0000-0000-0000-000000000067' if full else RUNNER['ROUTE'],
                        colony='eeeeeeee-dddd-cccc-bbbb-aaaaaaaaaaaa' if full else 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee')

        return dict(fluidPickup=dict(partial=trip(False, 100), filled_after_dispatch=trip(True, 182)),
                    explicitSaveEvents=0, reopenJoins=0)

    def test_two_live_first_trips_allow_real_repeat_counts(self):
        verify = RUNNER['validate_fluid_pickup']
        result = self.proof()
        verify(result)
        for key in ('full_retry', 'room_reopened', 'delivered'):
            result['fluidPickup']['partial']['rows'][key]['counts'][5] = 2
        verify(result)

    def test_rejects_old_pickup_amount_wrong_face_out_of_range_or_duplicate_debit(self):
        verify = RUNNER['validate_fluid_pickup']
        for field, value in (('counts', [1000, 3596, 500, 1, 1, 0]), ('counts', [500, 3596, 1000, 2, 1, 0]),
                             ('sourceDistanceSq', 4.01), ('sourceDistanceSq', float('nan')), ('assigned', False)):
            with self.subTest(field=field, value=value):
                result = self.proof()
                result['fluidPickup']['partial']['rows']['pickup'][field] = value
                with self.assertRaises(ValueError):
                    verify(result)
        result = self.proof()
        result['fluidPickup']['partial']['face'] = 'EAST'
        with self.assertRaises(ValueError):
            verify(result)

    def test_rejects_fake_wait_or_filling_after_pickup(self):
        verify = RUNNER['validate_fluid_pickup']
        result = self.proof()
        for key in ('full_retry', 'room_reopened', 'delivered'):
            result['fluidPickup']['partial']['rows'][key]['counts'][5] = 1
        with self.assertRaises(ValueError):
            verify(result)
        result = self.proof()
        for key in ('full_retry', 'room_reopened'):
            result['fluidPickup']['partial']['rows'][key]['tick'] -= 1
        with self.assertRaises(ValueError):
            verify(result)
        result = self.proof()
        rows = result['fluidPickup']['filled_after_dispatch']['rows']
        rows['after_fill']['tick'] = rows['pickup']['tick'] + 1
        with self.assertRaises(ValueError):
            verify(result)

    def test_requires_both_cases_without_energy_save_or_reopen(self):
        verify = RUNNER['validate_fluid_pickup']
        result = self.proof()
        del result['fluidPickup']['filled_after_dispatch']
        with self.assertRaises(ValueError):
            verify(result)
        for field, value in (('energyPorts', {}), ('anvil', {}), ('explicitSaveEvents', 1), ('reopenJoins', 1)):
            with self.subTest(field=field):
                result = self.proof()
                result[field] = value
                with self.assertRaises(ValueError):
                    verify(result)

    def test_cli_uses_live_phase_and_rejects_recovery_or_energy_flags(self):
        here = Path(__file__).resolve()
        runtime = (['client.jar'], here, here, '1.12', {'id': 'forge', 'mainClass': 'launch'})
        main = RUNNER['main']
        base = [str(here), '--receipt', 'offline.json', '--port-candidate', 'offline', '--port-sha256', '0' * 64, '--fluid-pickup']
        for arg in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch', 'private-launcher'):
            base += ['--' + arg, str(here)]
        seen = []
        with patch.dict(main.__globals__, {'run': lambda opts: seen.append(opts) or 0}):
            with patch.object(sys, 'argv', base):
                self.assertEqual(0, main())
            for extra in (['--energy-port-contract'], ['--resource', 'FLUID'], ['--mode', 'PARTIAL']):
                with patch.object(sys, 'argv', base + extra), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as error:
                    main()
                self.assertEqual(2, error.exception.code)
        opt, = seen
        self.assertEqual((True, False, 'FLUID', 'FLUID_PICKUP'), (opt.fluid_pickup, opt.energy_port_contract, opt.resource, opt.mode))
        args = RUNNER['stock_args'](opt, here, RUNNER['FLUID_PHASE'], 'nonce', here, here, runtime)
        self.assertIn(f'-D{RUNNER["PREFIX"]}phase=fluid-pickup', args)
        self.assertIn(f'-D{RUNNER["PREFIX"]}interruptAfterFlush=false', args)


if __name__ == '__main__':
    unittest.main()
