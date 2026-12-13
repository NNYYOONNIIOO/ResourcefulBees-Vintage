"""Offline receipt contracts only; no Forge, Gradle, or temporary profile."""
from copy import deepcopy
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import patch

R = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
RUN = 'a' * 32


def witness(mode='fixed'):
    rows = []
    for name, block in (('neighbor-converts', 'resourcefulbees:nest/grass/1'),
                        ('neighbor-misses', 'minecraft:air'), ('neighbor-canceled', 'minecraft:grass')):
        canceled = name == 'neighbor-canceled'
        trace = ['outer-break', 'destroy-item', 'neighbor-break']
        if not canceled:
            trace.append('neighbor-drops')
        loot = ['minecraft:netherrack@0x1'] if canceled else ['minecraft:dirt@0x1', 'minecraft:netherrack@0x1']
        rows.append(dict(lane=name, neighbor_block=block, neighbor_harvested=not canceled, neighbor_damage=0 if canceled else 1,
                         outer_block='minecraft:air' if mode == 'pre-fix' else 'resourcefulbees:nest/netherrack/1',
                         outer_removed=True, outer_broken=True, order=trace + ['outer-drops'],
                         event_drops=loot.copy(), spawned_drops=loot.copy()))
    return dict(status='PASS', mode=mode, run_id=RUN, forge='14.23.5.2859', ffd='1.7.1:9983436',
                port='resourcefulbees-port.jar', jvm='2345@fixture', cases=rows)


class Contracts(unittest.TestCase):
    def test_fixed_and_expected_old_are_distinct(self):
        R['validate_witness'](witness(), 'fixed', RUN)
        old = witness('pre-fix')
        R['validate_witness'](old, 'pre-fix', RUN)
        old['mode'] = 'fixed'
        with self.assertRaisesRegex(ValueError, 'wrong independent conversion'):
            R['validate_witness'](old, 'fixed', RUN)

    def test_misses_reordered_events_wear_and_wrong_loot_cannot_pass(self):
        good = witness()
        for lane, key, value in (
            (0, 'order', ['outer-break', 'neighbor-break', 'destroy-item', 'neighbor-drops', 'outer-drops']),
            (0, 'outer_broken', False), (0, 'event_drops', []),
            (1, 'neighbor_block', 'resourcefulbees:nest/grass/1'), (1, 'spawned_drops', ['minecraft:netherrack@0x1']),
            (2, 'neighbor_damage', 1), (2, 'neighbor_harvested', True),
        ):
            with self.subTest(lane=lane, key=key), self.assertRaises(ValueError):
                broken = deepcopy(good)
                broken['cases'][lane][key] = value
                R['validate_witness'](broken, 'fixed', RUN)
        for value in (None, {**good, 'run_id': 'b' * 32}, {**good, 'cases': good['cases'][:2]}):
            with self.assertRaises(ValueError):
                R['validate_witness'](value, 'fixed', RUN)

    def test_preflight_only_never_reserves_a_slot_or_launches_java(self):
        run = R['run']
        with patch.dict(run.__globals__, preflight=lambda args: (None, None, None, None, None, [], {})), \
                patch.dict(R['SLOT'], reserve_runtime=lambda *args: self.fail('reserved a slot')), \
                patch.dict(R['HEADLESS'], launch=lambda *args: self.fail('launched Java')):
            self.assertEqual(run(SimpleNamespace(preflight_only=True)), 0)


if __name__ == '__main__':
    unittest.main(verbosity=2)
