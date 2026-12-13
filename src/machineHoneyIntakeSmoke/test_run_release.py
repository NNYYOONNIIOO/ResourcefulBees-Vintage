"""Pure checks for the trace, artifact and close contract. No game, JVM, slot or temporary files."""
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile

RUNNER = runpy.run_path(str(Path(__file__).with_name('run-release.py')))
NONCE = '0123456789abcdef0123456789abcdef'
HEADER = f"{RUNNER['SCHEMA']}\t{NONCE}"
CW, GE = '11,65,8\twest', '5,65,8\teast'
W, B = 'minecraft:water_bucket,1', 'minecraft:bucket,1'
D, E, S, U = '-,0,0', '-,0,1', 'water,1000,1', 'water,1000,0'


def click(label, machine, tick, request, before, after, held, gui, anchor, received, client=None):
    return f"click\t{label}\t{machine}\t{CW if machine == 'chamber' else GE}\t{tick}\t{tick+3}\t1\t{request}\t{before}\t{after}\t" \
           f'{client or after}\t{held}\t{held}\t{gui}\t{anchor}\t{received}'


def reload(label, tick, state, chamber, gen, c_seq, g_seq):
    return f'reload\t{label}\t{tick}\t{tick+10}\t1\t1\t{int(label == "add")}\t{state}\t{state}\t{c_seq}\t{chamber}\t{state}\t{state}\t{g_seq}\t{gen}'


def candidate():
    return [
        click('default', 'chamber', 40, W, D, D, W, 1, 1, '1,-,0,0'),
        click('default', 'generator', 44, W, D, D, W, 1, 2, '2,-,0,0'),
        reload('add', 50, E, '3,-,0,1', '4,-,0,1', 1, 2),
        click('tagged', 'chamber', 64, W, E, S, B, 0, 3, '5,water,1000,1'),
        click('tagged', 'generator', 70, W, E, S, B, 0, 4, '6,water,1000,1'),
        reload('remove', 80, U, '7,water,1000,0', '8,water,1000,0', 5, 6),
        click('withdrawn', 'chamber', 92, W, U, U, W, 1, 7, '7,water,1000,0'),
        click('withdrawn', 'generator', 98, W, U, U, W, 1, 8, '8,water,1000,0'),
        click('draw', 'chamber', 105, B, U, D, W, 0, 7, '9,-,0,0'),
        click('draw', 'generator', 112, B, U, D, W, 0, 8, '10,-,0,0'),
    ]


def legacy():
    return [
        click('default', 'chamber', 40, W, D, D, W, 1, 1, '1,-,0,-'),
        click('default', 'generator', 44, W, D, D, W, 1, 2, '2,-,0,-'),
        reload('add', 50, D, '1,-,0,-', '2,-,0,-', 1, 2),
        click('tagged', 'chamber', 64, W, D, D, W, 1, 1, '1,-,0,-'),
        click('tagged', 'generator', 70, W, D, D, W, 1, 2, '2,-,0,-'),
        reload('remove', 80, D, '1,-,0,-', '2,-,0,-', 1, 2),
        click('withdrawn', 'chamber', 92, W, D, D, W, 1, 1, '1,-,0,-'),
        click('withdrawn', 'generator', 98, W, D, D, W, 1, 2, '2,-,0,-'),
        click('draw', 'chamber', 105, B, D, D, B, 1, 1, '1,-,0,-'),
        click('draw', 'generator', 112, B, D, D, B, 1, 2, '2,-,0,-'),
    ]


def raw(rows, end='close\t1\t1\t1', header=HEADER):
    return ('\n'.join((header, *rows, end)) + '\n').encode('ascii')


def tamper(rows, row, col, value):
    changed = rows[row].split('\t')
    changed[col] = value
    return rows[:row] + ['\t'.join(changed)] + rows[row+1:]


def fake_zip(files):
    result = BytesIO()
    with ZipFile(result, 'w') as jar:
        for name, data in files.items():
            jar.writestr(name, data)
    return result


class StockContract(unittest.TestCase):
    def parse(self, rows, release='r55'):
        return RUNNER['validate_trace'](raw(rows), NONCE, release)

    def test_roles_are_not_interchangeable(self):
        self.assertEqual(self.parse(candidate())['steps'][3]['server'], S)
        self.assertEqual(self.parse(legacy(), 'r54')['steps'][3]['server'], D)
        for rows, role in ((candidate(), 'r54'), (legacy(), 'r55')):
            with self.assertRaises(ValueError):
                self.parse(rows, role)

    def test_native_event_count_ack_face_position_and_ticks(self):
        for row, col, value in ((0, 3, '10,65,8'), (1, 4, 'west'), (1, 7, '0'), (2, 5, '0'),
                                (2, 3, '57'), (4, 6, '71'), (8, 5, '95'), (5, 6, '1')):
            with self.subTest(row=row, col=col), self.assertRaises(ValueError):
                self.parse(tamper(candidate(), row, col, value))

    def test_rejects_incorrect_client_simulation_contents_inventory_or_gui(self):
        for row, col, value in ((2, 8, D), (3, 11, E), (4, 13, W), (5, 12, S),
                                (6, 10, 'water,2000,0'), (7, 14, '0'), (9, 14, '1')):
            with self.subTest(row=row, col=col), self.assertRaises(ValueError):
                self.parse(tamper(candidate(), row, col, value))

    def test_changed_state_demands_a_fresh_matching_packet(self):
        for row, col, value in ((2, 10, '1,-,0,1'), (3, 16, '3,water,1000,1'),
                                (4, 16, '5,water,1000,1'), (5, 10, '5,water,1000,0'),
                                (7, 16, '8,water,1000,1'), (9, 16, '10,-,0,-')):
            with self.subTest(row=row, col=col), self.assertRaises(ValueError):
                self.parse(tamper(candidate(), row, col, value))

    def test_nonce_close_and_completeness(self):
        check = RUNNER['validate_trace']
        cases = [raw(candidate(), header=HEADER.replace(NONCE, '1' * 32)), raw(candidate()[:-1]),
                 raw(candidate(), 'close\t0\t1\t1'), raw(candidate(), 'close\t1\t1\t0'), raw(candidate()) + b'\n']
        for bad in cases:
            with self.subTest(bad=bad[-32:]), self.assertRaises(ValueError):
                check(bad, NONCE, 'r55')

    def test_reject_mcp_or_bundled_probe(self):
        ports = dict.fromkeys(RUNNER['PORT_CLASSES'], b'func_180639_a')
        probe = RUNNER['CLASS']
        tokens = b'func_71371_a func_187099_a func_71165_d rb-machine-honey-intake-v1'
        check = RUNNER['check_srg']
        check(fake_zip(ports), fake_zip({probe: tokens}))
        for stock, witness in ((ports, {probe: tokens.replace(b'func_71165_d', b'sendChatMessage')}),
                               (ports, {probe: tokens, 'stray.class': b''}), ({**ports, probe: tokens}, {probe: tokens})):
            with self.assertRaises(ValueError):
                check(fake_zip(stock), fake_zip(witness))

    def test_cleanup_requires_receipt_child_exit_and_save(self):
        check = RUNNER['may_discard']
        base = {'launch_attempted': True, 'child_exit_confirmed': True, 'world_saved': True}
        self.assertTrue(check(base, True))
        self.assertFalse(check(base, False))
        for key in ('child_exit_confirmed', 'world_saved'):
            self.assertFalse(check({**base, key: False}, True))
        self.assertTrue(check(dict.fromkeys(base, False), True))
        exit_witness = RUNNER['LEASE']['exit_witness']
        self.assertTrue(exit_witness(0, 'Private child PID: 54\nPrivate child exit: 0\n'))
        self.assertFalse(exit_witness(0, 'Private child PID: 54\n'))


if __name__ == '__main__':
    unittest.main()
