import json
from pathlib import Path
import runpy
import unittest


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = 'a3e61646a1b046d1ab0f73ca5a792f54'


def specimen():
    begin = 24
    drops = []
    for i, (phase, item, meta, unlock) in enumerate(RUNNER['PICKUPS']):
        predicates = [{'class': 'com.teamresourceful.resourcefulbees.advancement.AdvancementPredicates$2',
                       'expected': unlock, 'stack': unlock}]
        stacks = [{'slot': 0, 'item': item, 'meta': meta, 'raw_damage': meta,
                   'snbt': f'{{id:"{item}",Count:1b,Damage:{meta}s}}', 'matches_current_tag': unlock, 'predicate_tests': predicates}]
        drops.append({'phase': phase, 'sample': begin + 12 * (i + 1), 'spawn': begin + 12 * i, 'native_pickups': 1,
                      'wax_criterion': unlock, 'unlocked': unlock, 'item': item, 'meta': meta,
                      'native_predicate_matches': unlock, 'advancement_done': unlock,
                      'stock_items': {'registered_factory': True, 'expected_matches_current_tag': unlock, 'stacks': stacks}})
    inactive = {'amount': 375, 'result_count': 0}
    active = {'amount': 125, 'result_count': 2, 'result': 'farmers_future_delight:honey_block'}
    liquids = [{'offset': offset, 'rainbow_honey': (active if offset >= 3 else inactive).copy(),
                'catnip_honey': inactive.copy(), 'starry_honey': inactive.copy()}
               for offset in (0, 1, 2, 3, 4, 5, 12, 24, 36, 48, 60)]
    server_bees = {name: {'entity': f'resourcefulbees:r68_layer_{name}_bee', 'uuid': str(i), 'effect': 'NONE' if name == 'none' else 'GLOW'}
                   for i, name in enumerate(RUNNER['BEE_FIXTURES'])}
    rendered = {name: dict(row, renderer='com.teamresourceful.resourcefulbees.client.RenderResourcefulBee') for name, row in server_bees.items()}
    return {'schema': 'rb-r68-data/v2', 'run': NONCE, 'status': 'COMPLETE', 'client_recipe_book': True, 'capture_world_time': 18000,
            'server': {'start': begin, 'end': begin + 60, 'reloads': [
                       {'tick': begin, 'tag': 'empty', 'vanilla_loot_refreshed': True, 'minecraft_wax_only_stick': True},
                       {'tick': begin + 12, 'tag': 'charcoal_only', 'vanilla_loot_refreshed': True, 'minecraft_wax_only_stick': True}],
                       'pickups': drops, 'solidification': liquids, 'server_bees': server_bees}, 'rendered_bees': rendered}


def validate(sample):
    return RUNNER['validate'](json.dumps(sample).encode(), NONCE)


class ContractTests(unittest.TestCase):
    def test_full_native_evidence_replays(self):
        sample = specimen()
        self.assertEqual(validate(sample), sample)

    def test_rejects_unknown_clock_missing_pickup_and_client_recipe(self):
        for edit in (lambda p: p['server']['reloads'].pop(), lambda p: p['server']['pickups'][0].update(native_pickups=0),
                     lambda p: p['server'].update(end=73), lambda p: p.update(client_recipe_book=False),
                     lambda p: p['server']['pickups'][2].update(unlocked=True), lambda p: p.update(capture_world_time=18001)):
            sample = specimen()
            edit(sample)
            with self.assertRaises(ValueError):
                validate(sample)

    def test_rejects_stock_aliasing_even_with_expected_advancement_result(self):
        for phase, edit in ((3, lambda row: row['stacks'][0]['predicate_tests'][0].update(stack=True)),
                            (4, lambda row: row['stacks'][0]['predicate_tests'][0].update(expected=False)),
                            (4, lambda row: row['stacks'][0].update(raw_damage=0)),
                            (4, lambda row: row.update(registered_factory=False))):
            sample = specimen()
            edit(sample['server']['pickups'][phase]['stock_items'])
            with self.assertRaises(ValueError):
                validate(sample)

    def test_rejects_spurious_fluid_output_and_mismatched_entity(self):
        for edit in (lambda p: p['server']['solidification'][2]['rainbow_honey'].update(amount=125),
                     lambda p: p['server']['solidification'][3]['catnip_honey'].update(amount=125),
                     lambda p: p['rendered_bees']['ordinal'].update(effect='NONE'),
                     lambda p: p['rendered_bees']['lower'].update(uuid='different-from-server')):
            sample = specimen()
            edit(sample)
            with self.assertRaises(ValueError):
                validate(sample)

    def test_combined_receipt_cannot_omit_a_lane_or_report_a_failed_lane(self):
        sample = specimen()
        check = lambda: RUNNER['validate'](json.dumps(sample).encode(), NONCE, True)
        with self.assertRaises(KeyError):
            check()
        rows = sample['server']['systems'] = {}
        with self.assertRaisesRegex(ValueError, 'Missing R69 lanes'):
            check()
        rows.update({name: {'status': 'PASS', 'evidence': {'test': True}} for name in RUNNER['SYSTEMS']})
        rows['courier'] = {'status': 'FAIL', 'offset': 41, 'error': 'cargo was not assigned'}
        with self.assertRaisesRegex(ValueError, 'R69 lane courier not confirmed'):
            check()
        with self.assertRaisesRegex(ValueError, 'Unexpected R69 witnesses'):
            validate(sample)

    def test_combined_authors_only_extend_the_ordinal_render_fixture(self):
        plain = RUNNER['startup_fixtures'](False)
        combined = RUNNER['startup_fixtures'](True)
        key = 'config/resourcefulbees/bees/r68_layer_ordinal.json'
        self.assertEqual(combined[key].pop('resourcefulbees:trait/v1'), {
            'traits': ['resourcefulbees:r69_aura_named', 'resourcefulbees:r69_aura_ordinal'], 'auraRange': 3})
        self.assertEqual({p: combined[p] for p in plain}, plain)
        self.assertEqual(set(combined) - set(plain), {
            'config/resourcefulbees/bee_traits/r69_aura_named.json', 'config/resourcefulbees/bee_traits/r69_aura_ordinal.json'})

    def test_authors_differ_only_by_effect(self):
        decode = RUNNER['author']
        layer = lambda value: decode(value)['resourcefulbees:rendering/v1']['layers'][0]
        none = layer(None)
        for value in ('glow', 2, 'GLOW'):
            authored = layer(value)
            self.assertEqual(authored.pop('layerEffect'), value)
            self.assertEqual(authored, none)


class AnvilContractTest(unittest.TestCase):
    @staticmethod
    def specimen():
        from hashlib import sha256

        player = '01a69d3f-4c9c-4bc2-8a60-ad4b02f21cd3'
        flow_pos = [530, 4, -3]
        flow = {'amount': 431, 'batch': 'gold', 'serial': 9007199254740993, 'serial_type': 'TAG_Long',
                'fluid': 'resourcefulbees_honey'}
        old = {'uuid': 'f33e24a6-5df0-48d6-82d7-954369aceb43', 'profession': 'resourcefulbees:beekeeper',
               'career_level': 1, 'ffd_level': 1, 'experience': 3, 'offer_count': 1, 'buy': 'resourcefulbees:gold_rose_bush',
               'buy_count': 2, 'buy_b': 'minecraft:bucket', 'buy_b_count': 1, 'sell': 'minecraft:paper', 'sell_count': 2,
               'uses': 1, 'max_uses': 6, 'offer_xp': 3, 'offers_snbt_sha256': 'a' * 64}
        fresh = {**old, 'uuid': '78a2d3ca-38a5-4264-89d6-ecaa3f154124', 'experience': 0, 'sell_count': 1, 'uses': 0,
                 'offers_snbt_sha256': 'b' * 64}
        writer = {'server': {'end': 102, 'anvil_writer': {'player_uuid': player, 'flow_pos': flow_pos},
                             'systems': {'beekeeper': {'evidence': {
                                 'old_at_end': {**old, 'offset': 60, 'world_tick': 102, 'entity_id': 1001},
                                 'fresh_after_second_reload': {**fresh, 'offset': 60, 'world_tick': 102, 'entity_id': 1002}}}}}}
        files = {'level.dat': '1' * 64, 'region/r.1.-1.mca': '2' * 64, f'advancements/{player}.json': '3' * 64}
        def process(pid):
            return {'pid': pid, 'exit_code': 0, 'launch_attempted': True, 'child_exit_confirmed': True,
                    'desktop_witness': f'Private child PID: {pid}\nPrivate child exit: 0\n'}
        saved = RUNNER['saved_selection'](writer)
        request_sha = sha256(RUNNER['request_bytes'](NONCE, saved, files)).hexdigest()
        proof = {**process(200), 'run': NONCE, 'save_sha256': {k: v for k, v in files.items() if not k.startswith('advancements/')},
                 'anvil': {'writer_pid': 200, 'reader': process(201), 'native_files_before_open': files.copy(),
                           'request_sha256': request_sha, 'same_launch_spec_sha256': '4' * 64}}
        cold = {'schema': RUNNER['ANVIL_PHASE'], 'run': NONCE, 'status': 'COMPLETE', 'native_files_before_open': files.copy(),
                'request_sha256': request_sha, 'client_recipe_book': True, 'connected_flow_hive': dict(RUNNER['GOLD_VIEW']),
                'server': {'world_tick': 138, 'loaded_flow': {**flow, 'pos': flow_pos.copy(), 'nbt_matches_tank': True},
                           'startup_flow': flow.copy(), 'old_villager': old.copy(), 'fresh_villager': fresh.copy(),
                           'player': {'player_uuid': player, 'advancement_done': True, 'recipe_book': True,
                                      'charcoal_in_c_wax': True, 'coal_in_c_wax': False, 'stick_in_c_wax': False,
                                      'stick_in_minecraft_wax': True}}}
        return proof, writer, cold

    def check_cold(self, proof, writer, cold):
        return RUNNER['validate_anvil'](json.dumps(cold).encode(), proof, writer)

    def test_accepts_two_real_process_identities_and_unchanged_cold_state(self):
        proof, writer, cold = self.specimen()
        self.assertEqual(self.check_cold(proof, writer, cold), cold)

    def test_rejects_reused_or_unconfirmed_process_and_mismatched_native_hashes(self):
        for edit in (
            lambda p, c: p['anvil']['reader'].update(pid=200, desktop_witness=p['desktop_witness']),
            lambda p, c: p['anvil']['reader'].update(child_exit_confirmed=False),
            lambda p, c: p['save_sha256'].update({'level.dat': '9' * 64}),
            lambda p, c: c['native_files_before_open'].update({'region/r.1.-1.mca': '9' * 64}),
            lambda p, c: c.update(request_sha256='9' * 64),
            lambda p, c: c.update(client_recipe_book=False),
        ):
            proof, writer, cold = self.specimen()
            edit(proof, cold)
            with self.assertRaises(ValueError):
                self.check_cold(proof, writer, cold)

    def test_rejects_reset_clock_wrong_namespace_corrupt_stack_or_recreated_offers(self):
        for edit in (
            lambda r: r.update(world_tick=102),
            lambda r: r['player'].update(recipe_book=False),
            lambda r: r['player'].update(stick_in_c_wax=True),
            lambda r: r['loaded_flow'].pop('nbt_matches_tank'),
            lambda r: r['loaded_flow'].update(pos=[531, 4, -3]),
            lambda r: r['loaded_flow'].update(fluid='resourcefulbees_rainbow_honey'),
            lambda r: r['loaded_flow'].update(serial=9007199254740992),
            lambda r: r['startup_flow'].update(serial_type='TAG_Double'),
            lambda r: r['old_villager'].update(uses=0),
            lambda r: r['old_villager'].update(experience=0),
            lambda r: r['old_villager'].update(offers_snbt_sha256='b' * 64),
            lambda r: r['fresh_villager'].pop('buy_b_count'),
            lambda r: r['fresh_villager'].update(sell_count=True),
        ):
            proof, writer, cold = self.specimen()
            edit(cold['server'])
            with self.assertRaises(ValueError):
                self.check_cold(proof, writer, cold)

    def test_keeps_slot_when_either_exit_or_receipt_is_unconfirmed(self):
        proof, _, _ = self.specimen()
        may_discard = RUNNER['may_discard']
        self.assertTrue(may_discard(proof, True))
        self.assertFalse(may_discard(proof, False))
        proof['anvil']['reader']['child_exit_confirmed'] = False
        self.assertFalse(may_discard(proof, True))
        proof['anvil']['reader']['launch_attempted'] = False
        self.assertTrue(may_discard(proof, True))
        proof['child_exit_confirmed'] = False
        self.assertFalse(may_discard(proof, True))


if __name__ == '__main__':
    unittest.main()
