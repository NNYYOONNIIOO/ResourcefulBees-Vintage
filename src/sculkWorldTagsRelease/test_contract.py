"""Synthetic transcript tests only. No JVM, cache writes, worlds, or runtime slot."""
import copy
import unittest

from contract import (BAD_TAG, COBBLE, DIRT, FFD, FFD_SHA, FORGE_SHA, JAVA_VERSION, OBSIDIAN, PACK_META,
                      PHASES, PORT, PORT_SHA, REJECTION, SCULK, SERVER_SHA, TAG, check_witness, compare, h)


def synthetic_receipt(mode):
    suffix = 1 if mode == 'baseline' else 2
    run_id = f'00000000-0000-0000-0000-00000000000{suffix}'
    phases = []
    for i, name in enumerate(PHASES):
        mod = mode == 'parity' and i in (2, 3)
        z = 8 + 16 * i
        command = None if i < 2 else {
            'input': '/reload', 'result': 1, 'vanilla_completed': int(i != 3),
            'rejection': REJECTION + ' fixture: minecraft:cinnabar' if i == 3 else None,
        }
        phases.append({
            'name': name, 'tag_sha256': (None, h(TAG), h(TAG), h(BAD_TAG), None)[i], 'command': command,
            'dirt': {'target': [9, 64, z], 'before': DIRT, 'after': DIRT if mod else SCULK,
                     'preserved_state': mod, 'charge': 3 if mod else 5, 'floor_after': COBBLE},
            'obsidian': {'target': [25, 64, z], 'before': OBSIDIAN, 'after': SCULK if mod else OBSIDIAN,
                         'preserved_state': not mod, 'charge': 5 if mod else 3, 'floor_after': COBBLE},
            'movement': {'start': [40, 64, z], 'end': [39 if mod else 41, 64, z], 'charge': 6,
                         'east_support': DIRT, 'west_support': OBSIDIAN},
        })
    return {
        'probe': 'sculk-world-tags-stock-srg', 'mode': mode, 'run_id': run_id, 'passed': True,
        'exit_code': 0, 'error': None, 'launch_attempted': True, 'child_exit_confirmed': True,
        'java_version': JAVA_VERSION,
        'hashes': {FFD: FFD_SHA, PORT: PORT_SHA[mode], 'probe': '1' * 64, 'forge': FORGE_SHA, 'minecraft_server': SERVER_SHA},
        'runtime': {'path': r'X:\validation\run\rb-active-instance'},
        'witness': {
            'schema': 2, 'status': 'OBSERVED', 'run_id': run_id, 'jvm': f'{suffix}@test', 'java': '1.8.0_202',
            'forge': '14.23.5.2859', 'ffd': '1.7.1:9983436', 'port': PORT, 'phases': phases,
            'cursors_created_before_edit': 15, 'pack_meta_sha256': h(PACK_META),
            'native_catalyst': {
                'block': 'farmers_future_delight:sculk_catalyst',
                'tile': 'xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst',
                'position': [11, 64, 88], 'kill_feet_block': [8, 64, 88], 'source': [8, 65, 88],
                'idle_bloom': False, 'idle_queue': 0, 'target': [9, 65, 88], 'target_before': DIRT,
                'death_bloom': True, 'death_queue': 1, 'charge': 5, 'faces': -1, 'delay': 0, 'life': 1,
                'ticks': 24, 'final_bloom': False, 'zombie_dead': True, 'target_after': SCULK,
                'obstacle_after': OBSIDIAN, 'orb_xp': 0,
                'legacy_3x3_entity_tick_ready': False, 'entity_tick_radius': 32,
                'entity_tick_ready_before_kill': True, 'mob_loot': True,
                'corpse_trace': [
                    {'tick': n, 'world_ticks': n, 'entity_ticks': min(n, 20), 'death_time': min(n, 20),
                     'entity_tick_ready': True, 'indexed': n < 20, 'dead': n >= 20}
                    for n in range(25)
                ],
            },
        },
    }


class ContractTest(unittest.TestCase):
    def setUp(self):
        self.a = synthetic_receipt('baseline')
        self.b = synthetic_receipt('parity')
        self.phases = self.b['witness']['phases']

    def test_framed_pair(self):
        self.assertTrue(compare(self.a, self.b).startswith('PASS:'))

    def test_old_cursor_must_not_pass_as_fixed(self):
        with self.assertRaisesRegex(ValueError, 'applied: wrong dirt conversion'):
            check_witness(self.a['witness'], 'parity', self.a['run_id'])

    def test_writing_the_file_is_not_a_reload(self):
        self.phases[1]['dirt'] = {**self.phases[2]['dirt'], 'target': [9, 64, 24]}
        with self.assertRaisesRegex(ValueError, 'edited: wrong dirt conversion'):
            compare(self.a, self.b)

    def test_a_successful_return_is_not_a_rejection_receipt(self):
        self.phases[3]['command']['vanilla_completed'] = 1
        with self.assertRaisesRegex(ValueError, 'wrong vanilla reload execution'):
            compare(self.a, self.b)

    def test_rollback_must_keep_modified_generation(self):
        self.phases[3]['movement'] = copy.deepcopy(self.a['witness']['phases'][3]['movement'])
        with self.assertRaisesRegex(ValueError, 'rejected: wrong preferred support'):
            compare(self.a, self.b)

    def test_unwitnessed_native_capture_fails_even_if_rb_passes(self):
        self.b['witness']['native_catalyst']['death_queue'] = 0
        with self.assertRaisesRegex(ValueError, 'Wrong original FFD death'):
            compare(self.a, self.b)

    def test_catalyst_ticks_do_not_prove_an_entity_tick(self):
        native = self.b['witness']['native_catalyst']
        native['zombie_dead'] = False
        for frame in native['corpse_trace']:
            frame.update(entity_ticks=0, death_time=0, dead=False, indexed=True)
        with self.assertRaisesRegex(ValueError, 'at world tick 1:'):
            compare(self.a, self.b)

    def test_death_flag_does_not_prove_world_removal(self):
        self.b['witness']['native_catalyst']['corpse_trace'][20]['indexed'] = True
        with self.assertRaisesRegex(ValueError, 'at world tick 20:'):
            compare(self.a, self.b)

    def test_original_release_contract_cannot_consume_schema_one(self):
        self.b['witness']['schema'] = 1
        with self.assertRaisesRegex(ValueError, 'Unbound/incomplete child witness'):
            compare(self.a, self.b)

    def test_zero_xp_is_still_required_after_death_fence(self):
        self.b['witness']['native_catalyst']['orb_xp'] = 5
        with self.assertRaisesRegex(ValueError, 'orb_xp=5'):
            compare(self.a, self.b)

    def test_unconfirmed_jvm_or_other_sidecar_cannot_pass(self):
        self.b['child_exit_confirmed'] = False
        with self.assertRaisesRegex(ValueError, 'missing actual stock JVM success'):
            compare(self.a, self.b)
        self.b['child_exit_confirmed'] = True
        self.b['hashes']['probe'] = '2' * 64
        with self.assertRaisesRegex(ValueError, 'byte-identical sidecars'):
            compare(self.a, self.b)

    def test_legacy_or_unpinned_input_cannot_pass(self):
        self.b['hashes'][FFD] = '0' * 64
        with self.assertRaisesRegex(ValueError, 'wrong pinned artifacts'):
            compare(self.a, self.b)
        self.b['hashes'][FFD] = FFD_SHA
        self.b['hashes'][PORT] = self.a['hashes'][PORT]
        with self.assertRaisesRegex(ValueError, 'wrong pinned artifacts'):
            compare(self.a, self.b)


class StairCollisionContractTest(unittest.TestCase):
    def setUp(self):
        source = synthetic_receipt('parity')
        self.run_id = source['run_id']
        self.witness = source['witness']
        del self.witness['native_catalyst'], self.witness['phases'], self.witness['cursors_created_before_edit']
        self.witness.update(variant='r87-stair-collision',
                            collision_tag_sha256=h(b'{"replace":true,"values":["minecraft:oak_stairs"]}\n'),
                            command={'input': '/reload', 'result': 1, 'vanilla_completed': 1, 'rejection': None})
        self.rows = self.witness['collision'] = []
        for x, before, after, lip, id_after in ((9, 64.5, 64.5, 65, 'minecraft:oak_stairs'),
                                                (25, 64.5, 65, 65, SCULK), (41, 64.125, 64.5, 64.5, SCULK)):
            self.rows.append(dict(target=[x, 64, 8], half='top' if x == 41 else 'bottom', old_boxes=2,
                                  before='minecraft:oak_stairs', after=id_after, pocket_before=[x + 0.75, before, 8.5],
                                  pocket_after=[x + 0.75, after, 8.5], riser_before=[x + 0.25, before, 8.5],
                                  riser_after=[x + 0.25, before, 8.5], edge_before=[x + 0.75, lip, 8.5],
                                  edge_after=[x + 0.75, lip, 8.5]))

    def test_distinct_stair_rows(self):
        check_witness(self.witness, 'collision', self.run_id)

    def test_whole_block_lift_is_not_collision_difference(self):
        self.rows[2]['pocket_after'][1] = 65
        with self.assertRaisesRegex(ValueError, 'Wrong entity movement'):
            check_witness(self.witness, 'collision', self.run_id)

    def test_wrong_tag_or_unchecked_reload_cannot_attest(self):
        self.witness['command']['vanilla_completed'] = 0
        with self.assertRaisesRegex(ValueError, 'Expected exactly one accepted stock reload'):
            check_witness(self.witness, 'collision', self.run_id)


if __name__ == '__main__':
    unittest.main(verbosity=2)
