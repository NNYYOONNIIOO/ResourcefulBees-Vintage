"""R88 fixture and trace contracts. Synthetic traces are not native run evidence."""
from copy import deepcopy
from io import BytesIO
import json
import runpy
import unittest
from zipfile import ZipFile

import lane

F = lane.F
R80_TEST = runpy.run_path(str(lane.R80_DIR / 'test_contract.py'))


class Fixture(unittest.TestCase):
    def test_preserve_non_solidification_and_rejection_fixtures(self):
        for stage in range(3):
            old, new = F.pack_entries(stage), lane.pack_entries(stage)
            changed = {p for p in old.keys() | new.keys() if old.get(p) != new.get(p)}
            biome = f'data/{lane.NS}/tags/worldgen/biome/'
            expected = (
                {F.PROBE_TAG_PATH, biome + 'plains.json', biome + 'members.json', biome + 'cleared.json'},
                {F.PROBE_TAG_PATH, biome + 'members.json', biome + 'cleared.json', lane.SELECTED, lane.MASKED},
                set(),
            )
            self.assertEqual(changed, expected[stage])
        self.assertEqual(lane.pack_bytes(2), F.pack_bytes(2))

    def test_both_winning_solidification_recipes_query_biomes(self):
        raw = lane.pack_entries(1)
        selected, masked = (json.loads(raw[p]) for p in (lane.SELECTED, lane.MASKED))
        self.assertEqual(selected[F.COND], [lane.tag_empty('cleared'),
                                           {'type': 'neoforge:not', 'value': lane.tag_empty('plains')}])
        self.assertEqual(masked[F.COND], [lane.tag_empty('members')])
        for carrier, fluid in ((selected, 'water'), (masked, 'lava')):
            self.assertEqual(carrier[F.VALUE]['type'], 'resourcefulbees:solidification')
            self.assertEqual(carrier[F.VALUE]['fluid']['ingredient'], 'minecraft:' + fluid)
        self.assertEqual(selected[F.VALUE]['result'], {'id': 'minecraft:gold_ingot', 'count': 5})
        self.assertEqual(selected[F.VALUE]['fluid']['amount'], 67)
        self.assertEqual(masked[F.VALUE]['result']['id'], 'minecraft:emerald')

    def test_tag_layers_are_registered_literals_and_nested_references(self):
        def tags(stage):
            return {p.rsplit('/', 1)[1]: json.loads(raw) for p, raw in lane.pack_entries(stage).items()
                    if '/tags/worldgen/biome/' in p}
        self.assertEqual(tags(0), {
            'plains.json': {'values': ['minecraft:plains']},
            'members.json': {'values': ['#rb_r88:plains', 'farmers_future_delight:cherry_grove']},
            'cleared.json': {'values': ['#rb_r88:plains']},
        })
        self.assertEqual(tags(1), {
            'members.json': {'values': [], 'remove': ['minecraft:plains']},
            'cleared.json': {'replace': True, 'values': ['#rb_r88:members'],
                             'remove': ['farmers_future_delight:cherry_grove']},
        })

    def test_only_the_exact_fixture_derivative_is_accepted(self):
        candidate = lane.candidate_entries()
        for mutate in ('none', 'class', 'pack', 'manifest'):
            with self.subTest(mutate=mutate):
                entries = dict(candidate)
                if mutate != 'none':
                    name = {'class': F.MAIN + '.class', 'pack': F.PACKAGE + F.PACKS[1],
                            'manifest': 'META-INF/MANIFEST.MF'}[mutate]
                    entries[name] += b'changed'
                buffer = BytesIO()
                F.archive(buffer, entries)
                with ZipFile(buffer) as jar:
                    if mutate == 'none':
                        lane.verify_probe(jar)
                    else:
                        with self.assertRaisesRegex(ValueError, 'Not the fixture-only R88 derivative'):
                            lane.verify_probe(jar)
        with ZipFile(lane.DONOR) as jar, self.assertRaisesRegex(ValueError, 'Not the fixture-only R88 derivative'):
            lane.verify_probe(jar)


class Trace(unittest.TestCase):
    def setUp(self):
        self.base = R80_TEST['example']()
        self.check_trace = lane.runner()['check_trace']

    def check(self, trace):
        return self.check_trace(F.json_bytes(trace), R80_TEST['NONCE'])

    def r88_example(self):
        trace = deepcopy(self.base)
        for stage in trace['stages'][1:]:
            stage['selected']['solidification'] = [['minecraft:gold_ingot', 5], 33]
        return trace

    def test_r80_trace_cannot_pass_for_r88(self):
        with self.assertRaisesRegex(ValueError, 'accepted.selected.solidification'):
            self.check(self.base)
        trace = self.r88_example()
        self.assertEqual(self.check(trace), trace)

    def test_nonempty_tag_case_cannot_activate_or_fall_back(self):
        for bad in ([['minecraft:emerald', 5], 20], [['minecraft:clay_ball', 4], 25], [['-', 0], 99]):
            with self.subTest(bad=bad):
                trace = self.r88_example()
                trace['stages'][1]['masked']['solidification'] = bad
                with self.assertRaisesRegex(ValueError, 'accepted.masked.solidification'):
                    self.check(trace)

    def test_rejection_must_retain_old_reference_and_fresh_output(self):
        trace = self.r88_example()
        trace['reloads'][1]['same_refs'][0] = False
        with self.assertRaisesRegex(ValueError, 'publication/retention'):
            self.check(trace)
        trace = self.r88_example()
        trace['stages'][2]['selected']['solidification'] = [['minecraft:diamond', 4], 30]
        with self.assertRaisesRegex(ValueError, 'retained.selected.solidification'):
            self.check(trace)


if __name__ == '__main__':
    unittest.main()
