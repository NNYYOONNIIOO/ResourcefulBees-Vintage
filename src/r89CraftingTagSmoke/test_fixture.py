"""Offline contract tests: all witness traces below are synthetic and stay in memory."""

from hashlib import sha256
from io import BytesIO
import json
import unittest
from zipfile import ZipFile

import fixture as f

NONCE = 'c0ffee' + '0' * 26
WINDOW = 7


def synthetic_trace(*, chains=False):
    stages, reloads = [], []
    ids = tuple(f.RESULT_COUNTS) + ((f.SIGN,) if chains else ())
    for i, name in enumerate(f.STAGES):
        epoch = min(i + 1, 3)
        digest = sha256(f'synthetic payload {epoch}'.encode('ascii')).hexdigest()
        stacks = [list(stack) for stack in f.WAX_MEMBERS[i]]
        stages.append({
            'name': name, 'packs': list(f.PACKS[:i + 1]), 'server_tick': 100 + 50 * i,
            'recipe_refs': {recipe: j for j, recipe in enumerate(ids, 1)},
            'server_snapshot': epoch, 'server_wax': stacks, 'server_packet_sha256': digest,
            'open': {side: f.expected_open(i, WINDOW) for side in ('server', 'client')},
            'client': {'connection': 1, 'snapshot': epoch, 'packets': epoch, 'wire_has_wax': True,
                       'wire_sha256': digest, 'wax': [list(x) for x in stacks], 'tick': 60 + 50 * i,
                       'matching_stacks': {recipe: [list(x) for x in stacks] for recipe in f.SHAPES}},
            'bench': {recipe: {trial: f.expected_trial(recipe, trial, name) for trial in f.trials(recipe)}
                      for recipe in ids},
        })
        if chains:
            stage = stages[-1]
            stage['server_chains'] = [list(stack) for stack in f.CHAIN_MEMBERS[i]]
            stage['client']['chains'] = [list(stack) for stack in f.CHAIN_MEMBERS[i]]
            stage['client']['wire_has_chains'] = True
            stage['client']['matching_stacks'][f.SIGN] = [list(stack) for stack in f.CHAIN_MEMBERS[i]]
        if i:
            reloads.append({'pack': f.PACKS[i], 'command_count': 1, 'tick': 90 + 50 * i,
                            'vanilla_loot_refreshed': i < 3, 'diagnostic': '',
                            'open': {'before': f.expected_open(i - 1, WINDOW),
                                     'after': {**f.expected_open(i - 1, WINDOW), 'result': None},
                                     'client_after': {**f.expected_open(i - 1, WINDOW), 'result': None},
                                     'denied': {'taken': None, 'grid': f.expected_open(i - 1, WINDOW)['grid'],
                                                'craft_events': 0}}})
    stages[-1]['client']['ticks_after_reject'] = f.REJECT_CLIENT_TICKS
    reloads[-1]['diagnostic'] = (f'{f.REJECTED} Unresolved or cyclic reference {f.MISSING_TAG} '
                                f'in {f.INVALID_TAG} at {f.PACKS[-1]}:{f.INVALID_PATH}')
    return {'schema': f.TRACE_SCHEMA, 'run': NONCE, 'status': 'COMPLETE', 'close': [1, True], 'chains': chains,
            'forge': '14.23.5.2859', 'ffd': '1.7.1', 'transport': 'integrated-local',
            'world': f.WORLD, 'seed': f.SEED, 'player': '11111111-2222-3333-8444-555555555555',
            'stages': stages, 'reloads': reloads}


def encode(document):
    return (json.dumps(document, separators=(',', ':')) + '\n').encode('utf-8')


class Packs(unittest.TestCase):
    def test_exact_layered_tag_payloads(self):
        expected = [{}, {f.WAX_PATH: {'replace': True, 'values': ['minecraft:red_dye']}},
                    {f.WAX_PATH: {'replace': True, 'values': []}},
                    {f.WAX_PATH: {'replace': True, 'values': ['minecraft:bone_meal']},
                     f.INVALID_PATH: {'values': [{'id': '#rb_r89:missing_required', 'required': True}]}}]
        self.assertEqual(tuple(sorted(f.PACKS)), f.PACKS)
        for i, layer in enumerate(expected):
            with self.subTest(pack=f.PACKS[i]):
                entries = f.pack_entries(i)
                self.assertEqual(json.loads(entries.pop('pack.mcmeta')), {'pack': {'pack_format': 1,
                    'description': f'{f.PACKS[i][:-4]} crafting tag witness'}})
                self.assertEqual({name: json.loads(data) for name, data in entries.items()}, layer)

    def test_deterministic_zip_bytes_and_exact_members(self):
        digests = f.pack_sha256()
        self.assertEqual(len(set(digests.values())), 4)
        for i, name in enumerate(f.PACKS):
            raw = f.pack_bytes(i)
            self.assertEqual(raw, f.pack_bytes(i))
            self.assertEqual(sha256(raw).hexdigest(), digests[name])
            entries = f.pack_entries(i)
            with ZipFile(BytesIO(raw)) as archive:
                self.assertEqual(archive.namelist(), sorted(entries))
                self.assertEqual({n: archive.read(n) for n in archive.namelist()}, entries)

    def test_chain_variants_only_add_two_files_to_the_same_layer_sequence(self):
        self.assertEqual(len(f.embedded_packs()), 6)
        for index, name in enumerate(f.PACKS):
            with self.subTest(pack=name):
                base = f.pack_entries(index)
                overlay = f.pack_entries(index, chains=True)
                if index in f.CHAIN_LAYERS:
                    values = ['minecraft:iron_bars' if index == 1 else 'minecraft:iron_ingot']
                    self.assertEqual(json.loads(overlay.pop(f.CHAIN_PATH)), {'replace': True, 'values': values})
                    self.assertNotEqual(f.pack_bytes(index, chains=True), f.pack_bytes(index))
                else:
                    self.assertEqual(f.pack_bytes(index, chains=True), f.pack_bytes(index))
                self.assertEqual(base, overlay)

    def test_unknown_pack_index_fails(self):
        for index in (-1, 4, True, '0'):
            with self.subTest(index=index), self.assertRaisesRegex(ValueError, 'pack index'):
                f.pack_bytes(index)


class Bench(unittest.TestCase):
    def test_only_baseline_wax_and_replacement_red_craft(self):
        positives = {'baseline': ['wax'], 'replace': ['red'], 'empty': [], 'retained': []}
        for stage, matches in positives.items():
            for recipe in f.SHAPES:
                self.assertEqual([case for case in f.TRIALS if f.expected_trial(recipe, case, stage)['taken']], matches)
            self.assertEqual(f.expected_trial(f.BUTTON, 'plank', stage)['taken'], [f.BUTTON, 0, 1])

    def test_chains_use_the_shaped_two_corner_recipe_and_survive_wax_empty(self):
        for stage in f.STAGES:
            winner = 'chain' if stage == 'baseline' else 'bars'
            accepted = f.expected_trial(f.SIGN, winner, stage)
            self.assertIsNone(accepted['before'][1])
            self.assertEqual(accepted['before'][3:], [[f.PLANKS, 0, 1]] * 6)
            self.assertEqual(accepted['taken'], [f.SIGN, 0, 6])
            for trial in set(f.trials(f.SIGN)) - {winner}:
                self.assertIsNone(f.expected_trial(f.SIGN, trial, stage)['taken'])

    def test_matrix_is_metadata_sensitive_and_checks_last_wax_slot(self):
        for recipe, slots in ((f.BEE_BOX, [3, 5]), (f.PLANKS, [0, 2, 4, 6, 8])):
            red = f.expected_trial(recipe, 'red', 'replace')
            mixed = f.expected_trial(recipe, 'mixed_meta', 'replace')
            self.assertEqual([i for i, stack in enumerate(red['before']) if stack == ['minecraft:dye', 1, 1]], slots)
            self.assertEqual([i for i, (a, b) in enumerate(zip(red['before'], mixed['before'])) if a != b], slots[-1:])
            self.assertEqual(mixed['before'][slots[-1]], ['minecraft:dye', 0, 1])
            self.assertEqual(red['result'], [recipe, 0, 4 if recipe == f.PLANKS else 1])
            self.assertEqual(red['after'], [None] * 9)
            self.assertIsNone(mixed['taken'])
            self.assertEqual(mixed['after'], mixed['before'])


class Trace(unittest.TestCase):
    def check(self, document, *, chains=False):
        return f.check_trace(encode(document), NONCE, chains=chains)

    def test_shape_only_is_accepted_by_the_offline_checker(self):
        example = synthetic_trace()
        self.assertEqual(self.check(example), example)
        example['reloads'][-1]['command_count'] = 0  # Neither 0 nor 1 proves the canceled outcome.
        self.check(example)

    def test_chain_receipt_cannot_omit_the_chain_or_wax_lane(self):
        raw = synthetic_trace(chains=True)
        self.assertEqual(self.check(raw, chains=True), raw)
        with self.assertRaisesRegex(ValueError, 'chain lane'):
            self.check(raw)
        with self.assertRaisesRegex(ValueError, 'chain lane'):
            self.check(synthetic_trace(), chains=True)
        raw['stages'][0]['bench'].pop(f.PLANKS)
        with self.assertRaisesRegex(ValueError, 'native workbench recipes'):
            self.check(raw, chains=True)

    def test_chain_trace_rejects_stale_ingot_or_missing_wire_key(self):
        for field, wrong in (('wire_has_chains', False), ('chains', [list(f.IRON)]), ('chains', [list(f.CHAIN)])):
            with self.subTest(field=field, wrong=wrong):
                doc = synthetic_trace(chains=True)
                doc['stages'][-1]['client'][field] = wrong
                with self.assertRaisesRegex(ValueError, 'c:chains'):
                    self.check(doc, chains=True)
        doc = synthetic_trace(chains=True)
        doc['stages'][-1]['bench'][f.SIGN]['rejected_ingot']['taken'] = [f.SIGN, 0, 6]
        with self.assertRaisesRegex(ValueError, 'rejected_ingot'):
            self.check(doc, chains=True)

    def test_rejects_missing_client_wire_or_install_evidence(self):
        for field, wrong in (('packets', 1), ('snapshot', 1), ('connection', 2), ('wire_has_wax', False),
                             ('wire_sha256', '0' * 64), ('wax', [list(f.WAX)]), ('matching_stacks', {})):
            with self.subTest(field=field):
                doc = synthetic_trace()
                doc['stages'][1]['client'][field] = wrong
                with self.assertRaisesRegex(ValueError, 'replace'):
                    self.check(doc)

    def test_empty_is_not_omitted_and_no_packet_is_resent_on_reject(self):
        for stage, field, wrong in ((2, 'wax', None), (2, 'wire_has_wax', False), (3, 'packets', 4),
                                    (3, 'snapshot', 4), (3, 'ticks_after_reject', 39)):
            with self.subTest(stage=stage, field=field):
                doc = synthetic_trace()
                doc['stages'][stage]['client'][field] = wrong
                with self.assertRaises(ValueError):
                    self.check(doc)

    def test_rejects_partial_commit_and_wrong_diagnostic(self):
        for field, wrong in (('vanilla_loot_refreshed', True), ('diagnostic', f.REJECTED + ' syntax error')):
            with self.subTest(field=field):
                doc = synthetic_trace()
                doc['reloads'][-1][field] = wrong
                with self.assertRaises(ValueError):
                    self.check(doc)
        doc = synthetic_trace()
        doc['stages'][-1]['server_snapshot'] = 4
        with self.assertRaisesRegex(ValueError, 'server publication'):
            self.check(doc)

    def test_rejects_recipe_reregistration_metadata_and_ghost_output(self):
        doc = synthetic_trace()
        doc['stages'][2]['recipe_refs'][f.BEE_BOX] = 4
        with self.assertRaisesRegex(ValueError, 'registry stability'):
            self.check(doc)
        doc = synthetic_trace()
        red = doc['stages'][1]['bench'][f.PLANKS]['red']
        red['before'][0][1] = 0
        with self.assertRaisesRegex(ValueError, '/red grid'):
            self.check(doc)
        doc = synthetic_trace()
        doc['stages'][1]['bench'][f.PLANKS]['red']['taken'] = None
        with self.assertRaisesRegex(ValueError, '/red grid'):
            self.check(doc)
        doc = synthetic_trace()
        doc['stages'][-1]['bench'][f.BEE_BOX]['candidate_only']['result'] = [f.BEE_BOX, 0, 1]
        with self.assertRaisesRegex(ValueError, 'candidate_only'):
            self.check(doc)

    def test_requires_one_open_window_on_both_sides(self):
        doc = synthetic_trace()
        for side in ('server', 'client'):
            doc['stages'][1]['open'][side]['window'] = WINDOW + 1
        with self.assertRaisesRegex(ValueError, 'same open workbench'):
            self.check(doc)
        doc = synthetic_trace()
        doc['reloads'][0]['open']['client_after']['window'] = WINDOW + 1
        with self.assertRaisesRegex(ValueError, 'untouched client workbench'):
            self.check(doc)

    def test_reload_must_clear_preview_without_touching_client_or_server_grid(self):
        for side in ('after', 'client_after'):
            for edit in ('overwrite_cell', 'stale_result'):
                with self.subTest(side=side, edit=edit):
                    doc = synthetic_trace()
                    witness = doc['reloads'][1]['open'][side]
                    if edit == 'overwrite_cell':
                        witness['grid'][0] = None
                    else:
                        witness['result'] = [f.PLANKS, 0, 4]
                    with self.assertRaisesRegex(ValueError, 'untouched .* workbench'):
                        self.check(doc)

    def test_pre_reload_preview_and_post_reload_denied_pickup_are_required(self):
        doc = synthetic_trace()
        doc['reloads'][0]['open']['before']['result'] = None
        with self.assertRaisesRegex(ValueError, 'pre-reload workbench'):
            self.check(doc)
        for field, wrong in (('taken', [f.PLANKS, 0, 4]), ('craft_events', 1), ('grid', [None] * 9)):
            with self.subTest(field=field):
                doc = synthetic_trace()
                doc['reloads'][-1]['open']['denied'][field] = wrong
                with self.assertRaisesRegex(ValueError, 'pickup denial'):
                    self.check(doc)

    def test_requires_current_schema_world_seed_and_player(self):
        for field, wrong in (('schema', 'rb-r89-crafting-tag-trace/v2'), ('world', 'old-world'),
                             ('seed', 0), ('player', 'offline-nickname')):
            with self.subTest(field=field):
                doc = synthetic_trace()
                doc[field] = wrong
                with self.assertRaises(ValueError):
                    self.check(doc)

    def test_wrong_nonce_and_duplicate_trace_key_fail(self):
        raw = encode(synthetic_trace())
        with self.assertRaisesRegex(ValueError, 'identity'):
            f.check_trace(raw, '0' * 32)
        with self.assertRaisesRegex(ValueError, 'Duplicate trace key'):
            f.check_trace(b'{"run":"duplicate",' + raw[1:], NONCE)


if __name__ == '__main__':
    unittest.main()
