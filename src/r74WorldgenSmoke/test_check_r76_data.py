"""In-memory R76 evidence, fixture and cold-replay regressions. Never launch or reserve a slot."""

from contextlib import redirect_stdout
from copy import deepcopy
from hashlib import sha256
import io
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import check_r76_data as C
from check_location import _bytes, _controls
from test_runner_contract import (GLOBALS, NONCE, PORT_SHA, PROBE_SHA, RUNNER, receipt_object, trace_object,
                                  valid_archives)


def native_trace():
    coal, iron, lapis = 'resourcefulbees:coal_bee', 'resourcefulbees:iron_bee', 'resourcefulbees:lapis_bee'
    plains = [[coal, 8, 1, 3], ['resourcefulbees:diamond_bee', 8, 1, 3], [iron, 8, 1, 3]]
    ocean = [[coal, 29, 2, 4], [iron, 17, 2, 4], [lapis, 31, 2, 4]]
    # Independently spell out the observed outcomes: plains coal, plains iron, ocean coal,
    # ocean iron, above it, ocean lapis, and the amount of lava accepted by the generator.
    matrix = (
        ('DENY', 'ALLOW', 'DENY', 'ALLOW', 'ALLOW', 'DENY', 128),
        ('DENY', 'ALLOW', 'DENY', 'ALLOW', 'ALLOW', 'ALLOW', 0),
        ('DEFAULT', 'ALLOW', 'ALLOW', 'ALLOW', 'ALLOW', 'ALLOW', 0),
        ('DEFAULT', 'DENY', 'ALLOW', 'DENY', 'DENY', 'ALLOW', 0),
        ('DEFAULT', 'ALLOW', 'ALLOW', 'ALLOW', 'DENY', 'ALLOW', 0),
        ('DENY', 'ALLOW', 'DENY', 'ALLOW', 'ALLOW', 'DENY', 128),
    )
    cases = (('plains_coal', (168, 224, 248), coal), ('plains_iron', (168, 224, 248), iron),
             ('ocean_coal', (5239, 224, 5227), coal), ('ocean_iron', (5239, 224, 5227), iron),
             ('ocean_iron_above', (5239, 225, 5227), iron), ('ocean_lapis', (5239, 224, 5227), lapis))
    reload = {'command': '/reload', 'command_class': 'net.minecraft.command.CommandReload',
              'manager_class': 'net.minecraft.server.integrated.IntegratedServerCommandManager',
              'sender': 'rb-r74-location', 'feedback_enabled': True, 'dispatch_count': 1,
              'stats': {'AFFECTED_ENTITIES': 1, 'SUCCESS_COUNT': 1},
              'feedback': [{'kind': 'translation', 'value': 'commands.reload.success'}]}
    digests = {name: sha256(_bytes(value)).hexdigest() for name, value in C.fixture().items()}
    proof = {'scope': C.SCOPE, 'seed': 9983436, 'dimension': 0, 'category': 'RESOURCEFULBEES_BEE',
             'original_sha256': digests, 'restored_sha256': deepcopy(digests), 'steps': []}
    for stage, (*checks, lava) in zip(C.STAGES, matrix, strict=True):
        fills, pads = {}, {}
        generator = {'pos': [172, 224, 248], 'loaded': True, 'block': 'resourcefulbees:honey_generator',
                     'tile': 'com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator',
                     'face': 'east', 'same_tile': True, 'capacity': 10000, 'fills': fills}
        for name, amount in (('water', 128), ('lava', lava), ('resourcefulbees_honey', 0)):
            stack = {'fluid': name, 'amount': amount} if amount else None
            fills[name] = {'offered': 128, 'before': None, 'simulated': amount, 'after_simulated': None,
                           'filled': amount, 'after_filled': deepcopy(stack), 'drained': deepcopy(stack), 'after_drain': None}
        for (name, pos, species), result in zip(cases, checks, strict=True):
            row = _controls(pos, 'minecraft:air', -1, result)
            row['entity'] = species
            if name.startswith('plains_'):
                base = plains
                effective = ([[coal, 43, 2, 4]] if checks[0] == 'DENY' else []) + plains[1:]
                biome = 'minecraft:plains'
            else:
                base, effective, biome = [], ocean, 'farmers_future_delight:lukewarm_ocean'
            row['pool'] = {'biome': biome, 'base': deepcopy(base), 'base_after': deepcopy(base),
                           'effective': deepcopy(effective), 'native_membership': any(r[0] == species for r in effective)}
            pads[name] = row
        step = {'stage': stage, 'world_tick': 42, 'pack': C.fixture(stage), 'pads': pads, 'generator': generator}
        if stage != 'startup':
            step['reload'] = deepcopy(reload)
        proof['steps'].append(step)
    return proof


class WorldDataContract(unittest.TestCase):
    def test_complete_native_matrix(self):
        self.assertIs(C.validate(native_trace()), True)

    def test_required_leg_must_supply_empty_to_b_on_same_dry_cell(self):
        proof = native_trace()
        proof['steps'][1]['pads']['ocean_lapis']['check_spawn'] = 'DENY'
        with self.assertRaisesRegex(ValueError, '/required_edge/pads/ocean_lapis/check_spawn'):
            C.validate(proof)

    def test_optional_leg_must_work_then_yield_in_live_tank(self):
        for wrong, right in ((0, 1), (1, 0)):
            proof = native_trace()
            proof['steps'][wrong]['generator']['fills']['lava'] = deepcopy(proof['steps'][right]['generator']['fills']['lava'])
            with self.subTest(replace=wrong), self.assertRaisesRegex(ValueError, '/generator/fills/lava'):
                C.validate(proof)

    def test_fill_simulation_cannot_replace_real_transfer_or_mutate_contents(self):
        for key, value in [('filled', 0), ('after_simulated', {'amount': 128, 'fluid': 'water'}),
                           ('drained', None), ('after_drain', {'amount': 128, 'fluid': 'water'})]:
            proof = native_trace()
            proof['steps'][1]['generator']['fills']['water'][key] = value
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, '/generator/fills/water/' + key):
                C.validate(proof)
        proof = native_trace()
        proof['steps'][1]['generator']['same_tile'] = False
        with self.assertRaisesRegex(ValueError, '/generator/same_tile'):
            C.validate(proof)

    def test_disabled_winner_cannot_fall_back_to_low_pack_or_synthetic_default(self):
        for weight, minimum, maximum in ((23, 2, 4), (8, 1, 3)):
            proof = native_trace()
            for pad in ('plains_coal', 'plains_iron'):
                proof['steps'][2]['pads'][pad]['pool']['effective'].insert(0, [C.COAL, weight, minimum, maximum])
            with self.subTest(weight=weight), self.assertRaisesRegex(ValueError, '/disabled/pads/plains_coal/pool/override'):
                C.validate(proof)

    def test_disabled_predicate_must_not_leak_to_remaining_coal_row(self):
        proof = native_trace()
        proof['steps'][2]['pads']['ocean_coal']['check_spawn'] = 'DENY'
        with self.assertRaisesRegex(ValueError, '/disabled/pads/ocean_coal/check_spawn'):
            C.validate(proof)

    def test_unprojectable_gate_cannot_be_local_to_its_biome_or_erase_pool(self):
        proof = native_trace()
        proof['steps'][3]['pads']['plains_iron']['check_spawn'] = 'ALLOW'
        with self.assertRaisesRegex(ValueError, '/unprojectable/pads/plains_iron/check_spawn'):
            C.validate(proof)
        proof = native_trace()
        for key in ('ocean_coal', 'ocean_iron', 'ocean_iron_above', 'ocean_lapis'):
            proof['steps'][3]['pads'][key]['pool']['effective'].pop(1)
        with self.assertRaisesRegex(ValueError, '/unprojectable/pads/ocean_coal/pool/override'):
            C.validate(proof)
        proof = native_trace()
        proof['steps'][3]['pads']['ocean_coal']['check_spawn'] = 'DENY'
        with self.assertRaisesRegex(ValueError, '/unprojectable/pads/ocean_coal/check_spawn'):
            C.validate(proof)

    def test_later_zero_weight_gate_is_not_blanket_allow(self):
        proof = native_trace()
        proof['steps'][4]['pads']['ocean_iron_above']['check_spawn'] = 'ALLOW'
        with self.assertRaisesRegex(ValueError, '/later_gate/pads/ocean_iron_above/check_spawn'):
            C.validate(proof)

    def test_requires_native_membership_collision_controls_and_no_entity_insertion(self):
        for field, replacement in [('contains_liquid', True), ('block_collision_free', False), ('inserted_after', True),
                                   ('pool/native_membership', False), ('pool/biome', 'minecraft:plains')]:
            proof = native_trace()
            parent = proof['steps'][1]['pads']['ocean_lapis']
            if '/' in field:
                parent = parent['pool']
            parent[field.rsplit('/', 1)[-1]] = replacement
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, '/ocean_lapis/' + field):
                C.validate(proof)

    def test_parse_echo_or_success_return_value_without_native_reload_is_rejected(self):
        proof = native_trace()
        proof['steps'][1]['reload']['stats'] = {}
        with self.assertRaisesRegex(ValueError, '/required_edge/reload/stats'):
            C.validate(proof)
        proof = native_trace()
        del proof['steps'][1]['generator']
        with self.assertRaisesRegex(ValueError, '/required_edge: missing'):
            C.validate(proof)

    def test_original_bytes_and_each_exact_input_delta_are_required(self):
        proof = native_trace()
        proof['restored_sha256'][C.A_TAG] = '0' * 64
        with self.assertRaisesRegex(ValueError, '/restored_sha256/'):
            C.validate(proof)
        proof = native_trace()
        proof['steps'][1]['pack'][C.B_TAG]['values'][0] = {'id': '#c:honey', 'required': False}
        with self.assertRaisesRegex(ValueError, '/required_edge/pack/.*/b.json'):
            C.validate(proof)
        proof = native_trace()
        proof['steps'][2]['pack'][C.CONDITIONAL]['neoforge:value']['spawn']['weight'] = 71
        with self.assertRaisesRegex(ValueError, '/disabled/pack/.*/coal.json'):
            C.validate(proof)
        proof = native_trace()
        proof['steps'][4]['world_tick'] += 1
        with self.assertRaisesRegex(ValueError, '/later_gate/world_tick'):
            C.validate(proof)


class FixtureTest(unittest.TestCase):
    def test_exclusively_provisions_expected_packs_without_config_or_older_fixture(self):
        profile = Path.cwd() / 'virtual-r76-client'
        written = {}

        class Capture(io.BytesIO):
            def __init__(self, path):
                super().__init__()
                self.path = path

            def __exit__(self, *exc):
                written[self.path.relative_to(profile).as_posix()] = self.getvalue()
                return super().__exit__(*exc)

        def open_path(path, mode):
            self.assertEqual(mode, 'xb')
            return Capture(path)

        with patch.object(C, '_directory', side_effect=lambda path, **_: path), \
                patch.object(Path, 'iterdir', return_value=()), patch.object(Path, 'open', new=open_path):
            C.prepare(profile)
        self.assertEqual(written, {name: _bytes(value) for name, value in C.fixture().items()})
        self.assertTrue(all(name.startswith((C.LOW + '/', C.HIGH + '/')) for name in written))
        self.assertEqual(len(written), 10)

    def test_refuses_used_world_and_every_preexisting_pack(self):
        profile = Path.cwd() / 'virtual-r76-client'
        world = profile / 'saves' / C.WORLD
        for parent, child in ((world, 'level.dat'), (world / 'datapacks', 'any-existing-pack')):
            with self.subTest(child=child), patch.object(C, '_directory', side_effect=lambda path, **_: path), \
                    patch.object(Path, 'iterdir', lambda path: iter((path / child,)) if path == parent else iter(())), \
                    patch.object(Path, 'open') as open_path:
                with self.assertRaisesRegex(ValueError, 'R76 requires an (unused world|empty datapacks directory)'):
                    C.prepare(profile)
                open_path.assert_not_called()


class RunnerLaneTest(unittest.TestCase):
    def run_replay(self, receipt, raw, lane):
        archive = Path(__file__).with_name('virtual-r76-receipt.json')
        trace = RUNNER['trace_path'](archive)

        def read_plain(path):
            if path == archive:
                return RUNNER['json_bytes'](receipt)
            self.assertEqual(path, trace)
            return raw

        args = SimpleNamespace(receipt=archive, port_sha256=PORT_SHA, probe_sha256=PROBE_SHA, lane=lane)
        with patch.dict(GLOBALS, {'read_plain': read_plain}), redirect_stdout(io.StringIO()) as printed:
            self.assertEqual(RUNNER['replay'](args), 0)
            self.assertIn('PASS_REPLAY:', printed.getvalue())

    def test_cold_replay_and_lane_identity(self):
        proof = trace_object()
        proof['schema'] = C.TRACE_SCHEMA
        del proof['location']
        proof['data'] = native_trace()
        raw = RUNNER['json_bytes'](proof)
        receipt = receipt_object(raw, Path(__file__).with_name('virtual-r76-receipt.json'))
        receipt['schema'] = C.RECEIPT_SCHEMA
        self.run_replay(receipt, raw, 'r76')
        with self.assertRaisesRegex(ValueError, 'receipt for this lane'):
            self.run_replay(receipt, raw, 'r74')
        with self.assertRaisesRegex(ValueError, 'checksum changed'):
            self.run_replay(receipt, raw + b' ', 'r76')
        proof['world_tick'] += 1
        with self.assertRaisesRegex(ValueError, 'envelope tick'):
            RUNNER['validate_trace'](RUNNER['json_bytes'](proof), NONCE, RUNNER['contract'](True))

    def test_live_switch_and_srg_archive_guard_require_the_new_lane(self):
        profile = Path('virtual-profile')
        flag = '-Drb.r74Worldgen.r76Data=true'
        self.assertNotIn(flag, RUNNER['runtime_switches'](profile, NONCE, False))
        self.assertEqual(RUNNER['runtime_switches'](profile, NONCE, True)[-1], flag)
        port, probe = valid_archives()
        with self.assertRaisesRegex(ValueError, 'R76 SRG data lane'):
            RUNNER['verify_archives'](port, probe, r76=True)
        main, data_lane = RUNNER['MAIN'] + '.class', RUNNER['DATA_LANE'] + '.class'
        probe.data[main] += RUNNER['DATA_LANE'].encode('ascii')
        probe.entries.append(data_lane)
        probe.data[data_lane] = bytes.fromhex('cafebabe00000034') + b'func_175625_s'
        RUNNER['verify_archives'](port, probe, r76=True)


if __name__ == '__main__':
    unittest.main()
