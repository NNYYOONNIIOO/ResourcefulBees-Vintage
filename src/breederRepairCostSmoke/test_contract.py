"""Synthetic parser negatives only; never open a world or read a live receipt."""
import unittest
from hashlib import sha256

import contract as c
import run

RUN = '117' * 10 + '00'
BASE = 41


def vector(label, phase):
    # Generate a full synthetic wire fixture; the explicit checkpoints below pin the important counts and tags.
    return ','.join(c.expected_inventory(label, phase))


def good():
    rows = [f'{c.SCHEMA}\t{RUN}', c.RUNTIME, f'start\t{BASE}']
    for i, label in enumerate(c.LANES):
        rows.append(f'tile\t{label}\t{-12+3*i}\t96\t-26\t{c.RECIPE_NS}{"five" if i == 2 else "zero"}')
    for phase, offset in c.PHASES:
        tick = BASE + offset
        if phase == 'freed':
            for label in c.LANES[1:]:
                rows.append(f'withdraw\t{label}\t{tick}\t28\tminecraft:cobblestone@0*64#~')
        for label in c.LANES:
            slots = vector(label, phase)
            rows.append(f'sample\t{label}\t{phase}\t{tick}\t{offset % 100},100,0,0\t{slots}\t{slots}')
    return ('\n'.join(rows) + '\n').encode('ascii')


class Contract(unittest.TestCase):
    def corrupt(self, prefix, before, after):
        rows = good().splitlines(keepends=True)
        matched = [i for i, row in enumerate(rows) if row.startswith(prefix)]
        self.assertEqual(1, len(matched))
        i = matched[0]
        self.assertIn(before, rows[i])
        rows[i] = rows[i].replace(before, after, 1)
        with self.assertRaises(ValueError):
            c.parse_trace(b''.join(rows), RUN)

    def test_valid_synthetic_counts_and_nbt(self):
        lanes = c.parse_trace(good(), RUN)['lanes']
        z, b, p = (lanes[case]['boundary_slots'] for case in c.LANES)
        self.assertEqual('minecraft:glass_bottle@0*64#~', z['first']['13'])
        self.assertEqual('minecraft:paper@0*3#~', z['first']['2'])
        self.assertEqual('minecraft:paper@0*5#~', b['first']['2'])
        self.assertEqual('minecraft:glass_bottle@0*63#~', b['first']['13'])
        self.assertEqual('minecraft:glass_bottle@0*1#~', b['retry']['28'])
        self.assertEqual('minecraft:glass_bottle@0*62#~', p['retry']['13'])
        self.assertEqual('minecraft:glass_bottle@0*2#{RepairCost:5}', p['retry']['28'])

    def test_zero_not_an_nbt_tag(self):
        self.corrupt(b'sample\tzero-fit\tfirst\t', b'glass_bottle@0*64#~', b'glass_bottle@0*64#{RepairCost:0}')

    def test_capacity_must_not_partly_charge(self):
        self.corrupt(b'sample\tzero-capacity\tfirst\t', b'paper@0*5', b'paper@0*3')

    def test_capacity_must_not_partly_commit(self):
        self.corrupt(b'sample\tzero-capacity\tfirst\t', b'glass_bottle@0*63', b'glass_bottle@0*64')

    def test_positive_must_not_merge(self):
        self.corrupt(b'sample\tpositive-distinct\tfirst\t', b'glass_bottle@0*62', b'glass_bottle@0*64')

    def test_positive_requires_integer_root_tag(self):
        self.corrupt(b'sample\tpositive-distinct\tretry\t', b'{RepairCost:5}', b'{RepairCost:5b}')

    def test_serialized_mismatch(self):
        # Change only the first (live) vector; the known good serialized witness remains.
        self.corrupt(b'sample\tpositive-distinct\tsettled\t', b'prismarine_shard@0*2', b'prismarine_shard@0*3')
        rows = good().splitlines(keepends=True)
        malformed = rows[-1].rsplit(b'\t', 1)
        malformed[1] = malformed[1].replace(b'{RepairCost:5}', b'~')
        with self.assertRaisesRegex(ValueError, 'live or tile NBT'):
            c.parse_trace(b''.join(rows[:-1]) + b'\t'.join(malformed), RUN)

    def test_recovery_not_early(self):
        self.corrupt(b'sample\tzero-capacity\tbefore-retry\t', b'99,100,0,0', b'0,100,0,0')
        self.corrupt(b'sample\tzero-capacity\tfreed\t', b'iron_ingot@0*62', b'iron_ingot@0*64')

    def test_no_second_commit_at_201(self):
        self.corrupt(b'sample\tpositive-distinct\tsettled\t', b'glass_bottle@0*2', b'glass_bottle@0*4')

    def test_tick_and_removal_have_to_match(self):
        self.corrupt(b'withdraw\tzero-capacity\t', b'\t28\t', b'\t27\t')
        self.corrupt(b'sample\tzero-fit\tfirst\t', b'\t141\t', b'\t140\t')

    def test_tile_scope_and_recipe(self):
        self.corrupt(b'tile\tzero-capacity\t', b'\t-9\t', b'\t7\t')
        self.corrupt(b'tile\tpositive-distinct\t', b':five', b':zero')

    def test_scope_rejects_other_mod_version_or_run(self):
        self.corrupt(b'runtime\t', b'\t1.7.1\t', b'\t1.7.0\t')
        with self.assertRaises(ValueError):
            c.parse_trace(good(), 'f' * 32)

    def test_missing_duplicate_or_oversized_rows(self):
        rows = good().splitlines(keepends=True)
        for raw in (b''.join(rows[:-1]), good() + rows[-1], good() + b'a' * c.LIMIT, good().replace(b'\n', b'\r\n')):
            with self.subTest(size=len(raw)), self.assertRaises(ValueError):
                c.parse_trace(raw, RUN)


class Receipt(unittest.TestCase):
    def setUp(self):
        self.raw = good()
        self.name = 'breeder-repair-cost-r61-dummy-world-ticks.tsv'
        self.port = run.R61_SHA
        self.probe = 'b' * 64
        self.proof = dict(schema=c.SCHEMA, release='r61', run_id=RUN, passed=True, launch_attempted=True,
                          child_exit_confirmed=True, inputs_unchanged=True, exit_code=0, error=None,
                          verdict=f'COMPLETE\t{RUN}', disposition='discard_after_receipt',
                          desktop_witness='Private child PID: 1001\nPrivate child exit: 0\n',
                          sha256=dict(port_jar=self.port, probe_jar=self.probe, installer=run.LEASE['FORGE_SHA'],
                                      ffd_jar=run.STOCK['FFD_SHA256']),
                          trace={'file': self.name, 'sha256': sha256(self.raw).hexdigest()},
                          witness=c.parse_trace(self.raw, RUN))

    def replay(self):
        return run.replay(self.proof, self.raw, self.name, self.port, self.probe)

    def test_receipt_requires_exit_pid_and_success(self):
        self.assertEqual(self.replay(), self.proof['witness'])
        for key, broken in (('desktop_witness', 'Private child exit: 0\n'), ('exit_code', 1),
                            ('child_exit_confirmed', False), ('inputs_unchanged', False), ('launch_attempted', False)):
            with self.subTest(key=key):
                saved = self.proof[key]
                self.proof[key] = broken
                with self.assertRaises(ValueError):
                    self.replay()
                self.proof[key] = saved

    def test_receipt_rejects_changed_hashes_and_r60(self):
        self.proof['sha256']['probe_jar'] = '3' * 64
        with self.assertRaisesRegex(ValueError, 'input pins'):
            self.replay()
        self.proof['sha256']['probe_jar'] = self.probe
        self.proof['sha256']['port_jar'] = self.port = run.COMPILE_SHA
        with self.assertRaisesRegex(ValueError, 'input pins'):
            self.replay()

    def test_receipt_rejects_renaming_or_tampering(self):
        self.proof['trace']['file'] = 'other.tsv'
        with self.assertRaisesRegex(ValueError, 'filename/hash'):
            self.replay()
        self.proof['trace']['file'] = self.name
        self.proof['witness']['finish_tick'] += 1
        with self.assertRaisesRegex(ValueError, 'replay mismatch'):
            self.replay()


if __name__ == '__main__':
    unittest.main()
