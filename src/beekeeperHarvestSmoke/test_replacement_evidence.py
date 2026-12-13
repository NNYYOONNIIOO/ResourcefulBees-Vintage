"""Contract regressions only: their in-memory rows are not Forge evidence."""
import copy
from pathlib import Path
import runpy
import unittest
from uuid import UUID

RUN = runpy.run_path(str(Path(__file__).with_name('run.py')))
VERIFY = RUN['verify_replacement_evidence']


def report():
    rows = dict(status='PASS', scenario='replacement-delivery', villager=str(UUID(int=100)),
                initial_block='resourcefulbees:apiary/1', replacement_block='resourcefulbees:nest/oak/1',
                initial_claim_tick=80, initial_work_tick=320, invalidated_tick=320, released_tick=321,
                pending_tick=400, pending_distance_sq=42, confirmed_tick=450, confirmed_distance_sq=2.8,
                empty_queue_at_confirmation=0, full_tick=1878, full_honey=5, work_armed_tick=1913,
                quiet_until_tick=2200, deliveries=[], scrapes=[])
    for i, (species, spawned, entered, exited) in enumerate((('iron', 450, 455, 1057), ('coal', 450, 457, 1059),
                                                             ('diamond', 1059, 1072, 1674), ('gold', 1059, 1076, 1878))):
        stack = f'resourcefulbees:{species}_honeycomb'
        rows['deliveries'].append(dict(uuid=str(UUID(int=i+1)), stack=stack, spawn_tick=spawned,
                                       entered_tick=entered, exited_tick=exited))
        scrape = 1918 + 50*i
        rows['scrapes'].append(dict(tick=scrape, sound=RUN['SHEAR'], sound_tick=scrape, distance_sq=3.9,
                                    stack=stack, count=1, remaining=3-i, honey=0 if i == 3 else 5))
    return rows


class ReplacementEvidenceTest(unittest.TestCase):
    def test_accepts_observed_order_not_species_seed_order(self):
        VERIFY(report())

    def test_accepts_simultaneous_entries_and_exits(self):
        evidence = report()
        evidence['deliveries'][0].update(entered_tick=457, exited_tick=1059)
        VERIFY(evidence)

    def test_rejects_wrong_station_loss_and_rebind(self):
        for key, value in dict(initial_block='minecraft:beehive', invalidated_tick=321, pending_tick=450,
                               pending_distance_sq=3.99, confirmed_distance_sq=4, confirmed_tick=True).items():
            with self.subTest(key=key):
                evidence = report()
                evidence[key] = value
                with self.assertRaises(ValueError):
                    VERIFY(evidence)

    def test_rejects_prefilled_fake_delivery_and_crossed_waves(self):
        for key, value in dict(empty_queue_at_confirmation=1, full_honey=4, full_tick=1879).items():
            with self.subTest(key=key):
                evidence = report()
                evidence[key] = value
                with self.assertRaises(ValueError):
                    VERIFY(evidence)
        for index, update in ((0, dict(entered_tick=450)), (0, dict(exited_tick=455)),
                              (2, dict(spawn_tick=1058)), (3, dict(uuid='not-a-uuid'))):
            with self.subTest(index=index, update=update):
                evidence = report()
                evidence['deliveries'][index].update(update)
                with self.assertRaises(ValueError):
                    VERIFY(evidence)
        evidence = report()
        evidence['deliveries'][0]['uuid'] = evidence['deliveries'][1]['uuid']
        with self.assertRaises(ValueError):
            VERIFY(evidence)

    def test_rejects_wrong_drop_fifo_sound_and_separation(self):
        for key, value in dict(stack='resourcefulbees:gold_honeycomb', count=2, distance_sq=float('nan'),
                               sound_tick=1917, honey=4, sound='fake:shear', remaining=2).items():
            with self.subTest(key=key):
                evidence = report()
                evidence['scrapes'][0][key] = value
                with self.assertRaises(ValueError):
                    VERIFY(evidence)
        evidence = report()
        evidence['scrapes'][1].update(tick=1957, sound_tick=1957)
        with self.assertRaises(ValueError):
            VERIFY(evidence)

    def test_rejects_truncated_idle_and_empty_controls(self):
        evidence = report()
        not_empty = copy.deepcopy(evidence)
        not_empty['quiet_until_tick'] = 2187
        evidence['work_armed_tick'] -= 1
        for broken in (evidence, not_empty):
            with self.assertRaises(ValueError):
                VERIFY(broken)

    def test_old_scenario_cannot_pass_replacement_verifier(self):
        evidence = report()
        evidence['scenario'] = 'harvest'
        with self.assertRaises(ValueError):
            VERIFY(evidence)


if __name__ == '__main__':
    unittest.main()
