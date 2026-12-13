"""Synthetic contract rows only; this file does not boot Minecraft or claim live results."""
from copy import deepcopy
import json
import unittest
from uuid import UUID

import contract as c

RUN = str(UUID(int=73))


def stack(item, count):
    return {'id': item, 'count': count, 'meta': 0}


def offer(item, price, count, max_uses, xp):
    return {'buy': stack(c.CURRENCY, price), 'buy_b': None, 'sell': stack(item, count), 'uses': 0,
            'max_uses': max_uses, 'reward_exp': True, 'experience': xp, 'nbt': f'{{example:"{item}"}}'}


def witness(fixed_defaults=False):
    bundled = [offer('resourcefulbees:wax', 2, 1 if fixed_defaults else 4, 12, 3),
               offer('resourcefulbees:bee_jar', 3, 1 if fixed_defaults else 2, 8, 3)]
    paper = [offer('minecraft:paper', 2, 3, 7, 5)]
    rows = []
    for i, phase in enumerate(c.PHASES):
        present = 0 < i < 4
        message = f'{c.REJECTION} Invalid beekeeper trade rb_trade_witness:paper: Expected a set_count modifier with a count'
        row = {
            'phase': phase, 'pack_present': present,
            'meta_sha256': c.h(c.PACK_META) if present else None,
            'set_sha256': c.h(c.TRADE_SET) if present else None,
            'trade_sha256': c.h(c.BROKEN_TRADE if i == 3 else c.TRADE) if present else None,
            'command': {'input': '/reload', 'result': 1, 'vanilla_completed': 0 if i == 3 else 1,
                        'rejection': message if i == 3 else None} if i > 1 else None,
            'fresh': {'uuid': str(UUID(int=i+1)), 'entity_id': i, 'rank': 1, 'profession': 'resourcefulbees:beekeeper',
                      'offers': deepcopy(paper if i in (2, 3) else bundled)},
            'retained_default': deepcopy(rows[0]['fresh']) if i > 0 else None,
            'retained_applied': deepcopy(rows[2]['fresh']) if i > 2 else None,
        }
        rows.append(row)
    return {'schema': 1, 'run_id': RUN, 'status': 'OBSERVED', 'java': c.JAVA_VERSION,
            'forge': '14.23.5.2859', 'ffd': '1.7.1:9983436', 'port': c.PORT, 'phases': rows}


def log_rows(result):
    return [f'[Server thread/INFO] [STDOUT]: {c.PREFIX} PHASE {json.dumps(row)}' for row in result['phases']] + [
        f'[Server thread/INFO] [STDOUT]: {c.PREFIX} OBSERVED {RUN} phases=5']


class ContractTest(unittest.TestCase):
    def setUp(self):
        self.result = witness()
        self.rows = self.result['phases']

    def assertInvalid(self, message):
        with self.assertRaisesRegex(ValueError, message):
            c.check_witness(self.result, RUN, log_rows(self.result))

    def test_exact_five_samples(self):
        c.check_witness(self.result, RUN, log_rows(self.result))

    def test_fixed_modern_counts_pass_the_strict_capture(self):
        fixed = witness(fixed_defaults=True)
        c.check_witness(fixed, RUN, log_rows(fixed), fixed_defaults=True)

    def test_archived_legacy_counts_cannot_pass_a_fixed_capture(self):
        c.check_witness(self.result, RUN, log_rows(self.result))
        with self.assertRaisesRegex(ValueError, 'Unexpected actual offer for resourcefulbees:wax'):
            c.check_witness(self.result, RUN, log_rows(self.result), fixed_defaults=True)

    def test_negative_entity_id_is_not_a_stock_spawn(self):
        self.rows[3]['fresh']['entity_id'] = -1
        self.assertInvalid('Expected real, rank-one beekeeper identity')

    def test_no_early_pack_publish(self):
        self.rows[1]['fresh']['offers'] = deepcopy(self.rows[2]['fresh']['offers'])
        self.assertInvalid('pack leaked before')

    def test_good_reload_must_reach_native_reload(self):
        self.rows[2]['command']['vanilla_completed'] = 0
        self.assertInvalid('vanilla reload did not complete')

    def test_old_no_trade_reload_behavior_is_not_a_pass(self):
        for i in (2, 3):
            self.rows[i]['fresh']['offers'] = deepcopy(self.rows[0]['fresh']['offers'])
        for i in (3, 4):
            self.rows[i]['retained_applied']['offers'] = deepcopy(self.rows[0]['fresh']['offers'])
        self.assertInvalid('Good reload did not replace')

    def test_singular_set_count_actually_applied(self):
        self.rows[2]['fresh']['offers'][0]['sell']['count'] = 1
        for i in (3, 4):
            self.rows[i]['retained_applied']['offers'][0]['sell']['count'] = 1
        self.assertInvalid('Unexpected actual offer for minecraft:paper')

    def test_existing_default_keeps_its_serialized_ledger(self):
        self.rows[2]['retained_default']['offers'][0]['nbt'] = '{}'
        self.assertInvalid('original villager or its serialized ledger changed')

    def test_existing_custom_not_regenerated_on_remove(self):
        self.rows[4]['retained_applied']['offers'] = deepcopy(self.rows[0]['fresh']['offers'])
        self.assertInvalid('previously generated custom ledger changed')

    def test_bad_pack_command_return_one_not_sufficient(self):
        self.rows[3]['command'].update(vanilla_completed=1, rejection=None)
        self.assertInvalid('Bad trade must be rejected')

    def test_other_rejection_not_sufficient(self):
        self.rows[3]['command']['rejection'] = c.REJECTION + ' some unrelated resource'
        self.assertInvalid('Bad trade must be rejected')

    def test_bad_pack_cannot_publish_or_reset(self):
        self.rows[3]['fresh']['offers'] = deepcopy(self.rows[0]['fresh']['offers'])
        self.assertInvalid('Invalid candidate replaced')

    def test_remove_must_restore_fresh_defaults(self):
        self.rows[4]['fresh']['offers'] = deepcopy(self.rows[2]['fresh']['offers'])
        self.assertInvalid('did not restore bundled offers')

    def test_wrong_pack_hash_even_if_offers_look_right(self):
        self.rows[3]['trade_sha256'] = c.h(c.TRADE)
        self.assertInvalid('wrong bytes read back')

    def test_each_fresh_villager_really_independent(self):
        self.rows[4]['fresh']['uuid'] = self.rows[0]['fresh']['uuid']
        self.assertInvalid('five independently spawned villagers')

    def test_corrupt_live_transcript_not_replayable(self):
        real = log_rows(self.result)
        with self.assertRaisesRegex(ValueError, 'log frames'):
            c.check_witness(self.result, RUN, real[:-1])
        self.rows[0]['fresh']['offers'][0]['nbt'] = '{}'
        with self.assertRaisesRegex(ValueError, 'do not match'):
            c.check_witness(self.result, RUN, real)


if __name__ == '__main__':
    unittest.main()
