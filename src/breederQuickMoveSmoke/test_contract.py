"""Synthetic trace contract checks only; nothing creates a live receipt."""
import argparse
import unittest
from unittest.mock import Mock, patch

import contract
import run as runner

RUN = '0123456789abcdef' * 2


def fixture():
    rows = [[contract.SCHEMA, RUN], ['runtime', 'srg', 'integrated-local', 'survival', 'GuiBreeder', 'ContainerBreeder']]
    for i, (name, source, input10, end10, remainder) in enumerate((
        ('blocked-main', 29, 'B64', 'B64', 'D7'), ('blocked-hotbar', 56, 'B64', 'B64', 'D7'),
        ('partial-main', 29, 'D62', 'D64', 'D5'), ('fits-main', 29, '-', 'D7', '-'),
    ), 1):
        start = ['-'] + ['B64'] * 9 + [input10] + ['-'] * 54
        start[source] = 'D7'
        end = start.copy()
        end[10], end[source] = end10, remainder
        row = lambda stacks: [','.join(stacks)] * 2 + ['-', '-']
        rows += [['before', name, '2', str(20 + 5*i), str(i*2), str(source), *row(start)],
                 ['after', name, '2', str(21 + 5*i), str(source), 'QUICK_MOVE', '0', str(i), str(i), '1', *row(end)]]
    return rows


def raw(rows):
    return ('\n'.join('\t'.join(row) for row in rows) + '\n').encode('ascii')


class ContractTest(unittest.TestCase):
    def setUp(self):
        self.rows = fixture()

    def test_complete(self):
        result = contract.parse_trace(raw(self.rows), RUN)
        self.assertEqual(2, result['window'])
        self.assertEqual([1, 2, 3, 4], [case['native_transaction'] for case in result['cases'].values()])
        self.assertEqual('D5', result['cases']['partial-main']['source_after'])
        self.assertEqual('D7', result['cases']['fits-main']['input_10_after'])

    def test_no_manufactured_zero_or_wrong_run(self):
        for data, run in ((raw(self.rows[:-2]), RUN), (raw(self.rows), 'f' * 32), (raw(self.rows).replace(b'\n', b'\r\n'), RUN)):
            with self.subTest(run=run, size=len(data)), self.assertRaises(ValueError):
                contract.parse_trace(data, run)

    def test_click_must_have_exact_window_source_button_and_accepted_ack(self):
        for col, value in ((2, '3'), (4, '56'), (5, 'SWAP'), (6, '1'), (8, '2'), (9, '0')):
            with self.subTest(col=col):
                self.rows = fixture()
                self.rows[3][col] = value
                with self.assertRaisesRegex(ValueError, 'native accepted click|confirm transaction'):
                    contract.parse_trace(raw(self.rows), RUN)

    def test_later_tick_and_draw_on_each_lane(self):
        self.rows[4][4] = self.rows[2][4]
        with self.assertRaisesRegex(ValueError, 'rendered frame'):
            contract.parse_trace(raw(self.rows), RUN)
        self.rows = fixture()
        self.rows[3][3] = self.rows[2][3]
        with self.assertRaisesRegex(ValueError, 'rendered frame'):
            contract.parse_trace(raw(self.rows), RUN)

    def test_blocked_routing_from_either_player_range_is_rejected(self):
        for line, source, to in ((3, 29, 56), (5, 56, 29)):
            with self.subTest(line=line):
                self.rows = fixture()
                old = self.rows[line][10].split(',')
                old[source], old[to] = '-', 'D7'
                self.rows[line][10:12] = [','.join(old)] * 2
                with self.assertRaisesRegex(ValueError, 'wrong exact server/client after slots'):
                    contract.parse_trace(raw(self.rows), RUN)

    def test_legacy_partial_same_tick_retry_is_not_accepted(self):
        old = self.rows[7][10].split(',')
        old[29], old[56] = '-', 'D5'
        self.rows[7][10:12] = [','.join(old)] * 2
        with self.assertRaisesRegex(ValueError, 'partial-main: wrong exact'):
            contract.parse_trace(raw(self.rows), RUN)

    def test_client_prediction_cannot_substitute_for_server(self):
        self.rows[9][10] = self.rows[8][6]
        with self.assertRaisesRegex(ValueError, 'fits-main: wrong exact server/client'):
            contract.parse_trace(raw(self.rows), RUN)

    def test_side_effects_outside_source_destination_or_on_cursor_fail(self):
        for col in (10, 11, 12, 13):
            with self.subTest(col=col):
                self.rows = fixture()
                if col in (10, 11):
                    altered = self.rows[7][col].split(',')
                    altered[13] = 'D1'
                    self.rows[7][col] = ','.join(altered)
                else:
                    self.rows[7][col] = 'D1'
                with self.assertRaisesRegex(ValueError, 'after slots or cursor'):
                    contract.parse_trace(raw(self.rows), RUN)

    def test_preflight_no_launch_or_slot(self):
        args = argparse.Namespace(preflight_only=True)
        check = Mock(return_value=({}, {}))
        reserve = Mock(side_effect=AssertionError('must not reserve'))
        with patch.object(runner, 'check_inputs', check), patch.object(runner, 'launch') as launch, \
                patch.dict(runner.SLOT, reserve_runtime=reserve), patch('builtins.print'):
            self.assertEqual(0, runner.run_live(args))
        check.assert_called_once_with(args, runner.VALIDATION.resolve() / 'run')
        reserve.assert_not_called()
        launch.assert_not_called()


if __name__ == '__main__':
    unittest.main()
