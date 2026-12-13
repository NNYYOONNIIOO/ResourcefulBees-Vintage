"""Offline fixture and receipt-contract tests. No fake mods, game, slot or temporary files."""
from copy import deepcopy
from io import BytesIO
import json
import unittest
from uuid import UUID
from zipfile import ZipFile

import fixtures as F
import run_release as runner

NONCE = 'ac' * 16


def example():
    """Synthetic rows for verifier rejection tests, never native evidence."""
    start = 30
    owner = str(UUID(int=1))
    result = {'schema': F.SCHEMA, 'run': NONCE, 'status': 'COMPLETE', 'world': F.WORLD, 'seed': F.SEED,
              'transport': 'integrated-local', 'forge': '14.23.5.2859', 'ffd': '1.7.1', 'player': owner,
              'close': [1, True], 'stages': [], 'reloads': []}
    seen = 1
    for i, name in enumerate(runner.STAGES):
        begin = start + i * F.WINDOW
        row = {'name': name, 'start_tick': begin, 'end_tick': begin + F.WINDOW, 'ids': {k: [True, i == 0] for k in F.LANES}}
        outcomes = (runner.LOW_SELECTED, runner.LOW_MASKED) if i == 0 else (runner.LIVE_SELECTED, runner.LIVE_MASKED)
        for role, expected in zip(F.CASES, outcomes):
            case = row[role] = deepcopy(expected)
            for ids in ('flow', 'hive', 'hive'):
                seen += 1
                case[ids].append(str(UUID(int=seen)))
            case['mutation'].append(4)
        result['stages'].append(row)
        if i:
            accepted = i == 1
            result['reloads'].append({'name': 'accepted' if accepted else 'rejected', 'tick': begin, 'command_count': 1,
                                      'vanilla_loot_refreshed': accepted, 'same_refs': [not accepted] * 6,
                                      'diagnostic': '' if accepted else runner.DIAGNOSTIC + F.COND + ': Unsupported condition ' + F.BAD_TYPE})
    return result


class Packs(unittest.TestCase):
    def test_pinned_overrides_have_the_same_ids_and_real_ffd_gate(self):
        docs = []
        for i in range(3):
            raw = F.pack_bytes(i)
            self.assertEqual(raw, F.pack_bytes(i))
            with ZipFile(BytesIO(raw)) as pack:
                self.assertIsNone(pack.testzip())
                docs.append({key: json.loads(pack.read(key)) for key in pack.namelist()})
        for lane in F.LANES:
            for case in F.CASES:
                path = F.path(lane, case)
                low, win, candidate = (doc[path] for doc in docs)
                self.assertNotIn(F.COND, low)
                self.assertEqual(candidate[F.VALUE]['type'], low['type'])
                self.assertNotEqual(candidate[F.VALUE], low)
                self.assertEqual(candidate[F.COND], [{'type': 'neoforge:mod_loaded', 'modid': 'farmers_future_delight'}])
                if case == 'selected':
                    self.assertNotEqual(win['type'], low['type'])
                    self.assertEqual(win[F.VALUE]['type'], low['type'])
                    self.assertNotEqual(win[F.VALUE], candidate[F.VALUE])
                    self.assertNotEqual(win[F.VALUE], low)
                    self.assertEqual(win[F.COND][:1], candidate[F.COND])
                    gates = {
                        'generation': [{'type': 'neoforge:registered', 'registry': 'minecraft:block',
                                        'value': 'minecraft:sculk_catalyst'}],
                        'solidification': [{'type': 'neoforge:tag_empty', 'tag': 'rb_r80:candidate_only'}],
                    }
                    self.assertEqual(win[F.COND][1:], gates.get(lane, []))
                else:
                    self.assertNotIn('type', win)
                    self.assertIsInstance(win[F.VALUE], str)
                    self.assertEqual(win[F.COND], [{'type': 'neoforge:never'}])
        bad = F.path('mutation', 'zzz_invalid')
        self.assertNotIn(bad, docs[0])
        self.assertNotIn(bad, docs[1])
        self.assertEqual(docs[2][bad][F.COND], [{'type': F.BAD_TYPE}])
        self.assertEqual(docs[2][bad][F.VALUE]['type'], 'resourcefulbees:mutation')

    def test_default_item_tag_disagrees_between_baseline_and_candidate(self):
        path = 'data/rb_r80/tags/item/candidate_only.json'
        old, candidate, rejected = (F.pack_entries(i) for i in range(3))
        self.assertEqual(json.loads(old[path]), {'values': ['minecraft:stick']})
        self.assertEqual(json.loads(candidate[path]), {'replace': True, 'values': []})
        self.assertNotIn(path, rejected)

    def test_required_jar_template_fields_and_inputs(self):
        for revision in range(3):
            for masked in (False, True):
                recipe = F.recipe('breeding', revision=revision, masked=masked)
                jar = recipe['outputs'][0]['child']['components']['resourcefulbees:jar_bee']
                self.assertEqual(set(jar), {'entity_type', 'insertion_game_time', 'display_name', 'color'})
                self.assertEqual(jar['insertion_game_time'], 0)
                self.assertEqual(recipe['time'], 100)
        low = F.pack_entries(0)
        self.assertEqual(json.loads(low['data/c/tags/fluid/honey.json'])['values'], ['minecraft:water', 'minecraft:lava'])
        self.assertEqual(len(json.loads(low['data/neoforge/recipe_priorities.json'])['entries']), 12)


class Evidence(unittest.TestCase):
    def setUp(self):
        self.trace = example()

    def check(self):
        return runner.check_trace(F.json_bytes(self.trace), NONCE)

    def test_complete_trace(self):
        self.assertEqual(self.check(), self.trace)

    def test_missing_each_lane_cannot_pass(self):
        for lane in F.LANES:
            with self.subTest(lane=lane):
                self.trace = example()
                del self.trace['stages'][1]['selected'][lane]
                with self.assertRaisesRegex(ValueError, 'Incomplete native consumer'):
                    self.check()

    def test_same_id_fallback_rejected_per_consumer(self):
        for lane in F.LANES:
            with self.subTest(lane=lane):
                self.trace = example()
                # Keep the current resident/projectile evidence while restoring the old result.
                before = runner.LOW_MASKED[lane]
                self.trace['stages'][1]['masked'][lane][:len(before)] = before
                with self.assertRaisesRegex(ValueError, 'accepted.masked.' + lane):
                    self.check()

    def test_accepted_special_gates_must_reach_their_real_consumers(self):
        for lane, no_work in (('solidification', [['-', 0], 100]), ('generation', [0, 29])):
            with self.subTest(lane=lane):
                self.trace = example()
                self.trace['stages'][1]['selected'][lane] = no_work
                with self.assertRaisesRegex(ValueError, 'accepted.selected.' + lane):
                    self.check()

    def test_aborted_reload_must_not_replace_any_reference(self):
        self.trace['reloads'][1]['same_refs'][3] = False
        with self.assertRaisesRegex(ValueError, 'publication/retention'):
            self.check()

    def test_aborted_reload_must_run_fresh_consumers_with_previous_result(self):
        self.trace['stages'][2]['selected']['generation'][0] = 613
        with self.assertRaisesRegex(ValueError, 'retained.selected.generation'):
            self.check()

    def test_aborted_reload_must_report_the_targeted_condition(self):
        self.trace['reloads'][1]['diagnostic'] = 'handwritten error'
        with self.assertRaisesRegex(ValueError, 'native rejection diagnostic'):
            self.check()

    def test_require_native_projectile_and_distinct_released_residents(self):
        with self.subTest('projectile'):
            self.trace['stages'][1]['masked']['mutation'][-1] = 0
            with self.assertRaisesRegex(ValueError, 'projectile impact'):
                self.check()
        with self.subTest('resident'):
            self.trace = example()
            self.trace['stages'][2]['selected']['flow'][-1] = self.trace['stages'][0]['selected']['flow'][-1]
            with self.assertRaisesRegex(ValueError, 'reused native resident'):
                self.check()

    def test_missing_native_boundary_or_save_fails(self):
        self.trace['close'][0] = 0
        with self.assertRaisesRegex(ValueError, 'save/detach'):
            self.check()
        self.trace = example()
        self.trace['reloads'][1]['vanilla_loot_refreshed'] = True
        with self.assertRaisesRegex(ValueError, 'stock /reload dispatch boundary'):
            self.check()


if __name__ == '__main__':
    unittest.main()
