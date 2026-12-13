#!/usr/bin/env python3
"""Synthetic protocol tests: never reserve a slot, start a JVM, or create game evidence."""
import copy
import json
import unittest
from uuid import UUID

from contract import (BUCKET, COMB_PATH, COMB_SHA, COVER, CURRENCY, DRAW_SHA, EXPORTS, FEEDBACK, GENERATE, ITEM,
                      JAVA_VERSION, META_SHA, NULL_BUCKET, NULL_BUCKET_FIXTURES, PHASES, PORT, PREFIX, TRADE_ID,
                      check_witness, h)

RUN_ID = str(UUID(int=123))


def capture(key, data):
    text = json.dumps(data) + '\n'
    return {'path': EXPORTS[key], 'text': text, 'sha256': h(text.encode())}


def positive(cover=False, *, null_bucket=False):
    files = {'definition': capture('definition', {
        'wants': {'id': CURRENCY, 'count': {'type': 'minecraft:uniform', 'min': 8, 'max': 16}},
        'gives': {'id': ITEM}, 'given_item_modifier': {'type': 'minecraft:set_count', 'count': 2}, 'max_uses': 7, 'xp': 5,
    }), 'level3_tag': capture('level3_tag', {
        'replace': False, 'values': [f'resourcefulbees:beekeeper/3/{name}' for name in
                                     ('honeycomb', 'honey_bottle', 'honey_bucket', 'honey_block')] + [TRADE_ID],
    }), 'level5_tag': capture('level5_tag', {'replace': False, 'values': ['resourcefulbees:beekeeper/5/queen_bee_banner']})}
    if null_bucket:
        data = json.loads(files['definition']['text'])
        data.update(additional_wants={'id': BUCKET, 'count': {'type': 'minecraft:uniform', 'min': 1, 'max': 4}},
                    max_uses=6, xp=4, reputation_discount=0.125)
        files['definition'] = capture('definition', data)
    witness = {'schema': 1, 'status': 'OBSERVED', 'cover': cover, 'run_id': RUN_ID, 'java': JAVA_VERSION,
               'forge': '14.23.5.2859', 'ffd': '1.7.1:9983436', 'port': PORT, 'registered_item': ITEM,
               'comb_fixture_sha256': COMB_SHA, 'pack_meta_sha256': META_SHA, 'draw_set_sha256': DRAW_SHA, 'phases': []}
    if null_bucket:
        witness.update(variant=NULL_BUCKET, registered_secondary_item=BUCKET,
                       comb_fixture_sha256=h(NULL_BUCKET_FIXTURES[COMB_PATH]))
    for i, phase in enumerate(PHASES if cover else PHASES[:3]):
        fresh = {'entity_id': i, 'uuid': str(UUID(int=i + 1)), 'profession': 'resourcefulbees:beekeeper',
                 'rank': 3, 'ffd_level': 3, 'xp': 70, 'rank2_size': 4, 'offer_count': 25 + int(i >= 2),
                 'ledger_sha256': h(f'ledger{i}'.encode()), 'target': []}
        cmd = None
        if i >= 1:
            cmd = {'input': GENERATE if i == 1 else '/reload', 'result': 1, 'vanilla_completed': int(i >= 2),
                   'feedback': FEEDBACK if i == 1 else None, 'rejection': None}
        if i >= 2:
            sale, price, uses, xp = (2, 12, 6, 4) if null_bucket else ((2, 12, 7, 5) if i == 2 else (5, 7, 9, 6))
            fresh['target'].append({'index': 6, 'sell': {'id': ITEM, 'count': sale, 'meta': 0},
                                    'buy': {'id': CURRENCY, 'count': price, 'meta': 0}, 'buy_b': None,
                                    'uses': 0, 'max_uses': uses, 'experience': xp,
                                    'nbt': f'{{sell:{{id:"{ITEM}",Count:{sale}b}},"farmers_future_delight:offer":{{experience:{xp}}}}}'})
            if null_bucket:
                offer = fresh['target'][0]
                offer.update(buy_b={'id': BUCKET, 'count': 3, 'meta': 0}, price_multiplier=0.125)
                offer['nbt'] = (f'{{buyB:{{id:"{BUCKET}",Count:3b}},sell:{{id:"{ITEM}",Count:2b}},'
                                '"farmers_future_delight:offer":{experience:4,priceMultiplier:0.125f}}')
        witness['phases'].append({'phase': phase, 'fresh': fresh, 'command': cmd,
                                  'retained': copy.deepcopy([row['fresh'] for row in witness['phases']]),
                                  'shadow_sha256': h(COVER) if i == 3 else None,
                                  **{key + '_sha256': file['sha256'] if i else None for key, file in files.items()}})
    return witness, files


def log(witness):
    yield '15:00:00.000 [Server thread/INFO] Unrelated startup line'
    for row in witness['phases']:
        yield '15:00:01.000 [Server thread/INFO] [STDOUT]: ' + PREFIX + ' PHASE ' + json.dumps(row)
    yield f'15:00:02.000 [Server thread/INFO] [STDOUT]: {PREFIX} OBSERVED {RUN_ID} phases={len(witness["phases"])}'


class ContractTest(unittest.TestCase):
    def setUp(self):
        self.witness, self.captures = positive()
        self.rows = self.witness['phases']

    def check(self, *, transcript=None, cover=False):
        check_witness(self.witness, self.captures, RUN_ID, log(self.witness) if transcript is None else transcript, cover=cover)

    def rewrite_export(self, key, data):
        self.captures[key] = capture(key, data)
        for row in self.rows[1:]:
            row[key + '_sha256'] = self.captures[key]['sha256']

    def test_base_three_frames_allow_entity_id_zero(self):
        self.check()

    def test_opt_in_world_shadow(self):
        self.witness, self.captures = positive(cover=True)
        self.check(cover=True)

    def test_rc62_like_write_only_fails_even_with_real_reload_stat(self):
        self.rows[2]['fresh']['target'] = []
        with self.assertRaisesRegex(ValueError, 'exactly one generated item'):
            self.check()

    def test_offer_visible_before_reload(self):
        self.rows[1]['fresh']['target'] = self.rows[2]['fresh']['target']
        with self.assertRaisesRegex(ValueError, 'visible before'):
            self.check()

    def test_plural_or_disguised_base_quantity_rejected(self):
        original = json.loads(self.captures['definition']['text'])
        for edit in ('plural', 'base_two', 'boolean'):
            with self.subTest(edit=edit):
                data = copy.deepcopy(original)
                if edit == 'plural':
                    data['given_item_modifiers'] = [data.pop('given_item_modifier')]
                elif edit == 'base_two':
                    data['gives']['count'] = 2
                else:
                    data['given_item_modifier']['count'] = True
                self.rewrite_export('definition', data)
                with self.assertRaisesRegex(ValueError, 'singular set_count'):
                    self.check()

    def test_missing_target_tag_reference(self):
        data = json.loads(self.captures['level3_tag']['text'])
        data['values'].remove(TRADE_ID)
        self.rewrite_export('level3_tag', data)
        with self.assertRaisesRegex(ValueError, 'unique target'):
            self.check()

    def test_wrong_draw_set_identity(self):
        self.witness['draw_set_sha256'] = h(b'world set with target embedded')
        with self.assertRaisesRegex(ValueError, 'deterministic L3 draw fixture'):
            self.check()

    def test_unexhausted_draw_cannot_claim_absence(self):
        row = self.rows[0]['fresh']
        row['offer_count'] = row['rank2_size'] + 64
        with self.assertRaisesRegex(ValueError, 'rank-three trader'):
            self.check()

    def test_same_old_villager_with_changed_ledger(self):
        self.rows[2]['retained'][0]['ledger_sha256'] = h(b'recomputed')
        with self.assertRaisesRegex(ValueError, 'recalculated'):
            self.check()

    def test_id_reuse_is_not_fresh(self):
        self.rows[1]['fresh']['entity_id'] = self.rows[0]['fresh']['entity_id']
        with self.assertRaisesRegex(ValueError, 'Reused a fresh'):
            self.check()

    def test_rejected_or_unscheduled_reload_with_success_count(self):
        for wrong in ({'vanilla_completed': 0}, {'rejection': 'previous resources retained'}):
            with self.subTest(wrong=wrong):
                self.rows[2]['command'].update(wrong)
                with self.assertRaisesRegex(ValueError, 'unrejected /reload'):
                    self.check()

    def test_shadow_does_not_pass_if_config_hash_changes(self):
        self.witness, self.captures = positive(cover=True)
        self.witness['phases'][3]['definition_sha256'] = h(b'overwrote config')
        with self.assertRaisesRegex(ValueError, 'archived config file'):
            self.check(cover=True)

    def test_framed_logs_cannot_be_sentinel_only_or_duplicate(self):
        transcript = list(log(self.witness))
        for bad in (transcript[-1:], transcript + transcript[-1:], transcript[:-1]):
            with self.subTest(length=len(bad)):
                with self.assertRaisesRegex(ValueError, 'transcript'):
                    self.check(transcript=bad)

    def test_archived_raw_export_must_hash(self):
        self.captures['definition']['text'] += '\n'
        with self.assertRaisesRegex(ValueError, 'disk path or hash'):
            self.check()

    def test_duplicate_json_members_are_not_last_wins(self):
        entry = self.captures['definition']
        entry['text'] = '{"gives":{},' + entry['text'][1:]
        entry['sha256'] = h(entry['text'].encode())
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON member gives'):
            self.check()


class NullBucketContractTest(unittest.TestCase):
    def setUp(self):
        self.witness, self.captures = positive(null_bucket=True)
        self.rows = self.witness['phases']
        raw = NULL_BUCKET_FIXTURES[COMB_PATH]
        self.author = {'path': COMB_PATH, 'text': raw.decode(), 'sha256': h(raw)}

    def check(self, *, cover=False, null_bucket=True):
        check_witness(self.witness, self.captures, RUN_ID, log(self.witness), cover=cover,
                      null_bucket=null_bucket, author_input=self.author)

    def rewrite_definition(self, definition):
        self.captures['definition'] = capture('definition', definition)
        for row in self.rows[1:]:
            row['definition_sha256'] = self.captures['definition']['sha256']

    def test_opt_in_bucket_and_authored_fields_after_explicit_reload(self):
        self.check()

    def test_cannot_replace_explicit_null_with_omission_even_with_matching_hash(self):
        text = self.author['text'].replace('"secondaryItemCost":null,', '')
        self.author.update(text=text, sha256=h(text.encode()))
        self.witness['comb_fixture_sha256'] = self.author['sha256']
        with self.assertRaisesRegex(ValueError, 'explicit null'):
            self.check()

    def test_requires_raw_author_input_and_its_startup_hash(self):
        self.witness['comb_fixture_sha256'] = COMB_SHA
        with self.assertRaisesRegex(ValueError, 'runtime startup comb'):
            self.check()
        self.author = None
        with self.assertRaisesRegex(ValueError, 'null bucket author input'):
            self.check()

    def test_requires_witnessed_registered_bucket(self):
        del self.witness['registered_secondary_item']
        with self.assertRaisesRegex(ValueError, 'registered vanilla bucket'):
            self.check()

    def test_cannot_mix_modes_or_add_shadow(self):
        with self.assertRaisesRegex(ValueError, 'incomplete stock witness header'):
            self.check(null_bucket=False)
        with self.assertRaisesRegex(ValueError, 'no shadow frame'):
            self.check(cover=True)

    def test_export_requires_precise_uniform_provider_not_a_single_roll(self):
        original = json.loads(self.captures['definition']['text'])
        for count in (None, 2, {'type': 'minecraft:uniform', 'min': True, 'max': 4},
                      {'type': 'minecraft:uniform', 'min': 1, 'max': 3}):
            with self.subTest(count=count):
                definition = copy.deepcopy(original)
                definition['additional_wants']['count'] = count
                self.rewrite_definition(definition)
                with self.assertRaisesRegex(ValueError, 'exact uniform'):
                    self.check()

    def test_export_must_preserve_explicit_limit_xp_and_discount(self):
        original = json.loads(self.captures['definition']['text'])
        for field in ('max_uses', 'xp', 'reputation_discount'):
            with self.subTest(field=field):
                definition = dict(original, **{field: 1})
                self.rewrite_definition(definition)
                with self.assertRaisesRegex(ValueError, 'lost other explicit trade fields'):
                    self.check()

    def test_live_payment_requires_vanilla_bucket_within_range(self):
        offer, = self.rows[2]['fresh']['target']
        for value in (None, dict(id='minecraft:water_bucket', count=3, meta=0),
                      dict(id=BUCKET, count=0, meta=0), dict(id=BUCKET, count=5, meta=0)):
            with self.subTest(buy_b=value):
                offer['buy_b'] = value
                with self.assertRaisesRegex(ValueError, 'native secondary bucket payment'):
                    self.check()

    def test_live_offer_must_preserve_ffd_multiplier(self):
        self.rows[2]['fresh']['target'][0]['price_multiplier'] = 0.05
        with self.assertRaisesRegex(ValueError, 'native FFD priceMultiplier'):
            self.check()

    def test_write_must_not_reload_and_reload_must_not_reprice_old_entities(self):
        self.rows[1]['command']['vanilla_completed'] = 1
        with self.assertRaisesRegex(ValueError, 'real generate with no reload'):
            self.check()
        self.rows[1]['command']['vanilla_completed'] = 0
        self.rows[2]['retained'][1]['ledger_sha256'] = h(b'not the observed old ledger')
        with self.assertRaisesRegex(ValueError, 'replaced or recalculated'):
            self.check()


if __name__ == '__main__':
    unittest.main(verbosity=2)
