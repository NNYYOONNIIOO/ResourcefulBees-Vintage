"""Pure contract tests: no slot, caches, JVM, or temporary files touched."""
import argparse
from pathlib import Path
import runpy
import unittest

from contract import BASIC, CASES, EMPTY_GRID, OUT, SCHEMA, parse_trace

RUN = '0123456789abcdef' * 2
RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))


def witness():
    rows = [(SCHEMA, RUN), ('runtime', 'srg', 'integrated-local', 'survival', BASIC, OUT)]
    for index, (label, recipe, inputs) in enumerate(CASES):
        grid = ','.join(i + '*1' if i != '-' else '-' for i in inputs)
        output = OUT + '*1' if index else '-'
        rows.append(('before', label, '1', str(10 + 2 * index), recipe, output, output, grid, grid))
        if index:
            hotbar = ','.join([OUT + '*1'] * index + ['-'] * (3 - index))
            rows.append(('take', label, '1', str(11 + 2 * index), 'window_swap', str(index - 1), str(index),
                         hotbar, hotbar, EMPTY_GRID, EMPTY_GRID))
    rows.append(('close', '1', '1', '1'))
    return ''.join('\t'.join(row) + '\n' for row in rows).encode('ascii')


def mutate(line, field, value):
    rows = witness().decode('ascii').split('\n')
    columns = rows[line].split('\t')
    columns[field] = value
    rows[line] = '\t'.join(columns)
    return '\n'.join(rows).encode('ascii')


class ReleaseCraftingContract(unittest.TestCase):
    def test_report_keeps_three_exact_takes_and_negative(self):
        trace = parse_trace(witness(), RUN)
        cases = trace['cases']
        self.assertEqual(trace['window'], 1)
        self.assertEqual([v['recipe'] for v in cases.values()], ['-', BASIC, BASIC, OUT])
        self.assertEqual([v['event'] for v in list(cases.values())[1:]], [1, 2, 3])
        self.assertEqual([v['remaining'] for v in list(cases.values())[1:]], [0, 0, 0])

    def test_rejects_wrong_run_and_truncation(self):
        with self.assertRaises(ValueError):
            parse_trace(witness(), 'a' * 32)
        with self.assertRaises(ValueError):
            parse_trace(witness().split(b'close\t')[0], RUN)

    def test_recipe_id_yield_and_exact_input_must_match(self):
        for changed in (mutate(3, 4, OUT), mutate(7, 4, BASIC), mutate(5, 6, OUT + '*2'),
                        mutate(5, 8, witness().decode('ascii').split('\n')[3].split('\t')[8])):
            with self.subTest(changed=changed), self.assertRaisesRegex(ValueError, 'choice, yield or exact ingredients'):
                parse_trace(changed, RUN)

    def test_take_rejects_prediction_only_wrong_button_and_unchanged_grid(self):
        for changed in (mutate(4, 4, 'local_only'), mutate(4, 5, '1'), mutate(4, 6, '0'),
                        mutate(4, 8, '-,-,-'), mutate(6, 10, 'minecraft:iron_ingot*1,-,-,-,-,-,-,-,-')):
            with self.subTest(changed=changed), self.assertRaisesRegex(ValueError, 'native take'):
                parse_trace(changed, RUN)

    def test_rejects_other_window_or_out_of_order_time(self):
        for changed in (mutate(5, 2, '2'), mutate(5, 3, '1'), mutate(6, 3, '1')):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                parse_trace(changed, RUN)

    def test_requires_proper_close(self):
        for changed in (mutate(9, 1, '0'), mutate(9, 2, '0'), mutate(9, 3, '0')):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                parse_trace(changed, RUN)

    def test_no_slot_discard_for_failed_unpublished_or_unconfirmed_run(self):
        full = dict(launch_attempted=True, passed=True, world_saved=True, child_exit_confirmed=True, exit_code=0)
        allows = RUNNER['may_discard']
        self.assertTrue(allows(full, True))
        self.assertFalse(allows(full, False))
        for key, bad in (('passed', False), ('world_saved', False), ('child_exit_confirmed', False), ('exit_code', 1)):
            self.assertFalse(allows({**full, key: bad}, True), key)
        self.assertTrue(allows({'launch_attempted': False}, True))

    def test_receipt_rejects_traversal_other_release_and_non_sha(self):
        self.assertEqual(RUNNER['receipt_name']('centrifuge-crafting-r58.json'), 'centrifuge-crafting-r58.json')
        for bad in ('../centrifuge-crafting-r58.json', 'centrifuge-crafting-r57.json', 'r58-actions.tsv'):
            with self.assertRaises(argparse.ArgumentTypeError):
                RUNNER['receipt_name'](bad)
        with self.assertRaises(argparse.ArgumentTypeError):
            RUNNER['digest']('a' * 63)


if __name__ == '__main__':
    unittest.main()
