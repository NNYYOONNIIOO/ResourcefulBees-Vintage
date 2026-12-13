"""Synthetic contract checks only; never starts a client or acquires a slot."""
from copy import deepcopy
from hashlib import sha256
import unittest

import run_stock as s

RUN = 'a70d90f768006f79c7330860b8849885'
EXIT = 'Private child PID: 1234\nPrivate child exit: 0\n'
BASIS = ('minecraft:coal@0*1#~', 'minecraft:clay_ball@0*1#~')


def example():
    rows = [f'{s.SCHEMA}\t{RUN}', s.RUNTIME, 'reload\t52\t1\t20\t21\t1\trbdifference:flower_exclusions']
    inputs = {
        'orchid': 'minecraft:red_flower@1*5#~', 'poppy': 'minecraft:red_flower@0*5#~', 'daisy': 'minecraft:red_flower@8*5#~',
        'dandelion': 'minecraft:yellow_flower@0*5#~', 'one-orchid': 'minecraft:red_flower@1*1#~',
    }
    for phase, tick in (('seed', 52), ('before', 151), ('first', 152)):
        for name, feed in inputs.items():
            allowed = name == 'orchid'
            committed = phase == 'first' and allowed
            items = ['-'] * 29
            if committed:
                items[1:6] = [BASIS[0], 'minecraft:red_flower@1*3#~', BASIS[1], 'minecraft:flint@0*3#~', 'minecraft:prismarine_shard@0*2#~']
                items[11:13] = ['minecraft:diamond@0*1#~', 'minecraft:glass_bottle@0*2#~']
            else:
                items[1:6] = [BASIS[0], feed, BASIS[1], 'minecraft:flint@0*4#~', 'minecraft:prismarine_shard@0*3#~']
            elapsed, length = (99 if phase == 'before' and allowed else 0), (100 if allowed else 0)
            rows.append(f'{phase}\t{tick}\t{name}\t{elapsed}\t{length}\t0\t0\t' + ','.join(items))
    return ('\n'.join(rows) + '\n').encode('ascii')


def intersection_example():
    return (example().replace(b'rb-breeder-difference/v1', b'rb-breeder-intersection/v1')
            .replace(b'rbdifference:flower_exclusions', b'rbintersection:approved_feed')
            .replace(b'minecraft:diamond@', b'minecraft:emerald@'))


def compound_example():
    # Independent of the runner's lane table and slot-token generator.
    rows = [f'rb-breeder-compound/v1\t{RUN}', s.RUNTIME, 'reload\t52\t1\t20\t21\t1\trbcompound:feed_union']
    lanes = (
        ('orchid', 'red_flower@1', 5, True), ('allium', 'red_flower@2', 5, True),
        ('daisy', 'red_flower@8', 5, True), ('dandelion', 'yellow_flower@0', 5, True),
        ('poppy', 'red_flower@0', 5, False), ('one-orchid', 'red_flower@1', 1, False),
    )
    for phase, tick in (('seed', 52), ('before', 151), ('first', 152)):
        for lane, feed, count, allowed in lanes:
            slots = ['-'] * 29
            commit = phase == 'first' and allowed
            slots[1:6] = [BASIS[0], f'minecraft:{feed}*{count - 2 if commit else count}#~', BASIS[1],
                          f'minecraft:flint@0*{3 if commit else 4}#~', f'minecraft:prismarine_shard@0*{2 if commit else 3}#~']
            if commit:
                slots[11:13] = ['minecraft:gold_nugget@0*1#~', 'minecraft:glass_bottle@0*2#~']
            elapsed, end = (99 if allowed and phase == 'before' else 0), (100 if allowed else 0)
            rows.append(f'{phase}\t{tick}\t{lane}\t{elapsed}\t{end}\t0\t0\t' + ','.join(slots))
    return ('\n'.join(rows) + '\n').encode('ascii')


class Contract(unittest.TestCase):
    def test_exact_frame(self):
        self.assertEqual(s.parse(example(), RUN), {'reload_tick': 52, 'before_tick': 151, 'commit_tick': 152,
                         'allowed': 'orchid', 'denied': ['poppy', 'daisy', 'dandelion', 'one-orchid'],
                         'machines': 5, 'slots_per_machine': 29})

    def test_reload_must_publish_new_recipe(self):
        for bad in (b'0\t20\t21\t1', b'1\t20\t20\t0', b'1\t20\t22\t2'):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'reload'):
                s.parse(example().replace(b'1\t20\t21\t1', bad), RUN)

    def test_phase_and_tick(self):
        for before, after in ((b'first\t152', b'first\t151'), (b'before\t151\torchid\t99', b'before\t151\torchid\t98')):
            with self.subTest(after=after), self.assertRaises(ValueError):
                s.parse(example().replace(before, after), RUN)

    def test_deny_evidence_not_just_empty_output(self):
        rows = example().splitlines(keepends=True)
        for i, row in enumerate(rows):
            if row.startswith(b'first\t152\tpoppy'):
                rows[i] = row.replace(b'red_flower@0*5', b'red_flower@0*3')
        with self.assertRaisesRegex(ValueError, 'first/poppy'):
            s.parse(b''.join(rows), RUN)

    def test_post_commit_counts_and_nbt(self):
        for bad in (b'glass_bottle@0*1#~', b'glass_bottle@0*2#{RepairCost:0}', b'glass_bottle@1*2#~'):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'first/orchid'):
                s.parse(example().replace(b'glass_bottle@0*2#~', bad), RUN)

    def test_missing_lanes_stale_run_id_or_extra_bytes(self):
        for raw, run in ((b'\n'.join(example().splitlines()[:-1]) + b'\n', RUN), (example(), 'b' * 32),
                         (example() + b'\n', RUN), (example().replace(b'\n', b'\r\n'), RUN)):
            with self.assertRaises(ValueError):
                s.parse(raw, run)

    def test_actual_fixture_contents(self):
        self.assertEqual(len(s.fixture_bytes()), 4)

    def test_receipt_input_exit_and_raw_binding(self):
        raw = example()
        filename = 'test-world-ticks.tsv'
        wire = s.transport()
        pins = s.hashes(wire)
        proof = dict(schema=s.SCHEMA, release='r63', run_id=RUN, passed=True, launch_attempted=True,
                     child_exit_confirmed=True, inputs_unchanged=True, exit_code=0, error=None,
                     verdict=f'COMPLETE\t{RUN}', disposition='discard_after_receipt', desktop_witness=EXIT,
                     trace={'file': filename, 'sha256': sha256(raw).hexdigest()}, world_pack=dict(s.PACK),
                     sha256=dict(pins), witness=s.parse(raw, RUN))
        replay = lambda p, data=raw: s.replay(p, data, filename, pins, wire['LEASE']['exit_witness'])
        self.assertEqual(replay(proof)['commit_tick'], 152)
        for key, value in (('exit_code', False), ('child_exit_confirmed', False), ('disposition', 'retain'),
                           ('sha256', pins | {'port_jar': 'a'*64}), ('world_pack', {}), ('desktop_witness', 'Private child exit: 0')):
            with self.subTest(key=key), self.assertRaises(ValueError):
                replay(proof | {key: value})
        with self.assertRaisesRegex(ValueError, 'digest'):
            replay(proof, raw + b'\n')
        wrong = deepcopy(proof)
        wrong['witness']['denied'].pop()
        with self.assertRaisesRegex(ValueError, 'raw tick trace'):
            replay(wrong)

    def test_intersection_five_lanes_and_distinct_product(self):
        raw = intersection_example()
        self.assertEqual(s.parse(raw, RUN, s.INTERSECTION), s.parse(example(), RUN))
        for old, new, expected in (
            (b'minecraft:emerald@', b'minecraft:diamond@', 'first/orchid'),
            (b'rbintersection:approved_feed', b'rbdifference:flower_exclusions', 'reload'),
            (b'first\t152\tdaisy\t0\t0', b'first\t152\tdaisy\t0\t100', 'first/daisy'),
        ):
            with self.subTest(expected=expected), self.assertRaisesRegex(ValueError, expected):
                s.parse(raw.replace(old, new), RUN, s.INTERSECTION)
        with self.assertRaises(ValueError):
            s.parse(example(), RUN, s.INTERSECTION)
        self.assertEqual(len(s.fixture_bytes(s.INTERSECTION)), 4)

    def test_intersection_receipt_rejects_r63_pins_or_pack(self):
        wire = s.transport()
        case = s.INTERSECTION
        raw = intersection_example()
        recorded = 'breeder-intersection-r64-01-world-ticks.tsv'
        pins = s.hashes(wire, case)
        proof = dict(schema='rb-breeder-intersection/v1', release='r64', run_id=RUN, passed=True, launch_attempted=True,
                     child_exit_confirmed=True, inputs_unchanged=True, exit_code=0, error=None,
                     verdict=f'COMPLETE\t{RUN}', disposition='discard_after_receipt', desktop_witness=EXIT,
                     trace={'file': recorded, 'sha256': sha256(raw).hexdigest()}, world_pack=dict(case.pack),
                     sha256=dict(pins), witness=s.parse(raw, RUN, case))
        exit_witness = wire['LEASE']['exit_witness']
        self.assertEqual(s.replay(proof, raw, recorded, pins, exit_witness, case)['machines'], 5)
        for wrong in ({'release': 'r63'}, {'world_pack': s.PACK}, {'sha256': s.hashes(wire)},
                      {'sha256': pins | {'probe_jar': s.DIFFERENCE.probe_sha}}):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError):
                s.replay(proof | wrong, raw, recorded, pins, exit_witness, case)
        with self.assertRaises(ValueError):
            s.replay(proof, raw, recorded, s.hashes(wire), exit_witness)


    def test_compound_exact_six_lanes_and_fixture(self):
        raw = compound_example()
        expected = dict(reload_tick=52, before_tick=151, commit_tick=152,
                        allowed=['orchid', 'allium', 'daisy', 'dandelion'], denied=['poppy', 'one-orchid'],
                        machines=6, slots_per_machine=29)
        self.assertEqual(s.parse(raw, RUN, s.COMPOUND), expected)
        files = s.fixture_bytes(s.COMPOUND)
        prefix = s.CLASS.rsplit('/', 1)[0] + '/fixture/'
        self.assertEqual({name.removeprefix(prefix) for name in files}, {
            'pack.mcmeta', 'data/rbcompound/recipe/feed_union.json', 'data/rbcompound/tags/item/apiary_feed.json',
        })
        self.assertEqual(s.parse(example(), RUN)['allowed'], 'orchid')
        self.assertEqual(s.parse(intersection_example(), RUN, s.INTERSECTION)['allowed'], 'orchid')

    def test_compound_rejects_incomplete_or_wrong_lane(self):
        raw = compound_example()
        rows = raw.splitlines(keepends=True)
        with self.assertRaisesRegex(ValueError, 'incomplete/duplicate observations'):
            s.parse(b''.join(rows[:-1]), RUN, s.COMPOUND)
        for phase, lane, good, bad in (
            ('before', 'allium', b'red_flower@2*5#~', b'red_flower@2*3#~'),
            ('first', 'orchid', b'gold_nugget@0*1#~', b'emerald@0*1#~'),
            ('first', 'daisy', b'gold_nugget@0*1#~', b'gold_nugget@0*2#~'),
            ('first', 'dandelion', b'glass_bottle@0*2#~', b'glass_bottle@0*2#{RepairCost:0}'),
            ('first', 'poppy', b'red_flower@0*5#~', b'red_flower@0*3#~'),
            ('first', 'one-orchid', b'red_flower@1*1#~', b'red_flower@1*2#~'),
        ):
            with self.subTest(phase=phase, lane=lane):
                prefix = f'{phase}\t{151 if phase == "before" else 152}\t{lane}\t'.encode('ascii')
                changed = b''.join(row.replace(good, bad) if row.startswith(prefix) else row for row in rows)
                self.assertNotEqual(raw, changed)
                with self.assertRaisesRegex(ValueError, f'{phase}/{lane}'):
                    s.parse(changed, RUN, s.COMPOUND)

    def test_compound_receipt_does_not_accept_old_case_pins_or_witness(self):
        wire = s.transport()
        case = s.COMPOUND
        raw = compound_example()
        recorded = 'breeder-compound-r66-01-world-ticks.tsv'
        pins = s.hashes(wire, case)
        proof = dict(schema='rb-breeder-compound/v1', release='r66', run_id=RUN, passed=True, launch_attempted=True,
                     child_exit_confirmed=True, inputs_unchanged=True, exit_code=0, error=None,
                     verdict=f'COMPLETE\t{RUN}', disposition='discard_after_receipt', desktop_witness=EXIT,
                     trace={'file': recorded, 'sha256': sha256(raw).hexdigest()}, world_pack=dict(case.pack),
                     sha256=dict(pins), witness=s.parse(raw, RUN, case))
        exit_witness = wire['LEASE']['exit_witness']
        self.assertEqual(s.replay(proof, raw, recorded, pins, exit_witness, case)['machines'], 6)
        for old_case in (s.DIFFERENCE, s.INTERSECTION):
            with self.subTest(old_case=old_case.kind):
                with self.assertRaisesRegex(ValueError, 'pins differ'):
                    s.replay(proof | {'sha256': s.hashes(wire, old_case)}, raw, recorded, pins, exit_witness, case)
                with self.assertRaises(ValueError):
                    s.replay(proof, raw, recorded, s.hashes(wire, old_case), exit_witness, old_case)
        wrong = proof | {'witness': proof['witness'] | {'allowed': 'orchid'}}
        with self.assertRaisesRegex(ValueError, 'Witness differs'):
            s.replay(wrong, raw, recorded, pins, exit_witness, case)


if __name__ == '__main__':
    unittest.main()
