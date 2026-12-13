"""Replay native Apiary evidence and falsify its independent checker without Forge."""
import json
from pathlib import Path
import runpy
import unittest
from uuid import UUID


HERE = Path(__file__).resolve().parent
ENVELOPE = runpy.run_path(str(HERE / 'test_runner_contract.py'))
RUNNER = ENVELOPE['RUNNER']
BEE = 'resourcefulbees:coal_bee'
COMB = 'resourcefulbees:coal_honeycomb_block'
STONE = 'minecraft:stone'


def stack(item, count, slot=None):
    value = {'item': item, 'count': count, 'meta': 0, 'tagged': False}
    if slot is not None:
        value['slot'] = slot
    return value


def apiary_trace():
    raw = ENVELOPE['envelope'](['apiary'])
    world = raw['server']
    evidence = {'schema': 'r72-apiary-lane/v1'}
    world['lanes']['apiary']['evidence'] = evidence
    for phase, elapsed in (('sealed', 0), ('waiting', 299), ('boundary', 300), ('opened', 300),
                           ('next_tick', 301), ('end', 400)):
        cases = {}
        evidence[phase] = {'world_tick': world['start_tick'] + elapsed, 'nearby_item_entities': 0, 'cases': cases}
        for index, name in enumerate(('empty', 'partial', 'full', 'blocked'), 1):
            uuid = str(UUID(int=index))
            blocked = name == 'blocked' and phase in ('sealed', 'waiting', 'boundary')
            released = elapsed >= (301 if name == 'blocked' else 300)
            slots = []
            if name in ('partial', 'full'):
                last_slot = 27 if phase in ('opened', 'next_tick', 'end') else 28
                for slot in range(1, last_slot):
                    item = COMB if slot in (2, 26) else STONE
                    count = 64
                    if name == 'partial':
                        if slot == 1:
                            count = 63
                        elif item == COMB and not released:
                            count = 62
                    slots.append(stack(item, count, slot))
            elif released:
                slots.append(stack(COMB, 8, 1))
            cases[name] = {
                'tier': 4, 'slot_count': 28, 'slots': slots, 'apiary_output': stack(COMB, 8),
                'exit_block': STONE if blocked else 'minecraft:air',
                'occupants': [] if released else [{'uuid': uuid, 'species': BEE, 'ticks': elapsed,
                                                   'duration': 300, 'nectar': True, 'locked': False}],
                'released': {'uuid': uuid, 'species': BEE, 'nectar': False, 'home_matches': True} if released else {},
            }
    return raw, evidence


def failures(raw):
    return RUNNER.validate_trace(json.dumps(raw).encode(), raw['run'], ['apiary'])[1]


class ApiaryContract(unittest.TestCase):
    def test_accepts_exact_four_case_inventory_and_release_trace(self):
        self.assertEqual(failures(apiary_trace()[0]), {})

    def test_lost_remainder_cannot_be_replaced_by_item_entities(self):
        for phase in ('boundary', 'next_tick'):
            with self.subTest(phase=phase):
                raw, evidence = apiary_trace()
                evidence[phase]['nearby_item_entities'] = 1
                self.assertRegex(failures(raw)['apiary/server'], 'item entities')

    def test_rejects_early_delayed_release(self):
        raw, evidence = apiary_trace()
        evidence['opened']['cases']['blocked'] = evidence['next_tick']['cases']['blocked']
        self.assertIn('apiary/server', failures(raw))

    def test_rejects_retry_of_uninserted_output_after_a_slot_is_freed(self):
        raw, evidence = apiary_trace()
        evidence['next_tick']['cases']['full']['slots'].append(stack(COMB, 8, 27))
        self.assertRegex(failures(raw)['apiary/server'], 'slots differ')

    def test_rejects_merging_different_item_even_if_it_has_space(self):
        raw, evidence = apiary_trace()
        evidence['boundary']['cases']['partial']['slots'][0]['count'] = 64
        self.assertRegex(failures(raw)['apiary/server'], 'slots differ')

    def test_rejects_changed_bee_and_wrong_native_phase_tick(self):
        raw, evidence = apiary_trace()
        evidence['next_tick']['cases']['blocked']['released']['uuid'] = str(UUID(int=5))
        self.assertRegex(failures(raw)['apiary/server'], 'preserve and release')
        raw, evidence = apiary_trace()
        evidence['boundary']['world_tick'] += 1
        self.assertRegex(failures(raw)['apiary/server'], 'native offset')


if __name__ == '__main__':
    unittest.main()
