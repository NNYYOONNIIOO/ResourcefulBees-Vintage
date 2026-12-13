"""Synthetic receipt mutations and cold-read of real mapped (not stock) evidence."""
from copy import deepcopy
import json
from pathlib import Path
import unittest

from contract import DEFAULT_AI, FIXTURE, NATIVE_FFD, PREFIX, mapped_rows, release_receipt
from probe import PORT, PINS

HERE = Path(__file__).resolve().parent
OFFLINE = json.loads((HERE / 'offline/observed-r61-r62-mapped.json').read_bytes())
DIGESTS = dict(port_sha=PINS[PORT], probe_sha=OFFLINE['probe_sha256'], ffd_sha=PINS['ffd'])


def synthetic_receipt(phase='green'):
    # This is just a test input to the verifier, never persisted as stock evidence.
    rows = OFFLINE['observations'][phase]['rows']
    head = dict(dimension=0, fixture=FIXTURE, base=[8, 66, 8], pad_radius=16, initial_floor_dy=-1)
    return dict(schema=1, phase='default', passed=True, launch_attempted=True, jvm_exit=0, child_exit_confirmed=True,
                artifacts={k.removesuffix('_sha'): v for k, v in DIGESTS.items()},
                ffd_version='1.7.1', ffd_curse_file=9983436, result='PASS RB112 MANUAL MODE DEFAULT',
                desktop_tail='Private child PID: 1234\nPrivate child exit: 0\n', no_eula_or_server_properties=True,
                runtime={'policy': 'discard_after_receipt'}, checks=[NATIVE_FFD, DEFAULT_AI, PREFIX + 'HEADER ' + json.dumps(head),
                        *(PREFIX + 'ROW ' + json.dumps(r) for r in rows), PREFIX + 'COMPLETE'])


class WitnessContract(unittest.TestCase):
    def test_archive_is_red_and_green_in_mapped_lane_only(self):
        self.assertIs(OFFLINE['not_stock_run'], True)
        for phase in ('red', 'green'):
            rows = OFFLINE['observations'][phase]['rows']
            transcript = '\n'.join('MAPPED_ONLY ' + json.dumps(r) for r in rows)
            self.assertEqual(mapped_rows(transcript, phase), rows)
        with self.assertRaisesRegex(ValueError, 'Mapped-only evidence'):
            release_receipt(OFFLINE, **DIGESTS)

    def test_green_shape_decodes(self):
        self.assertEqual(len(release_receipt(synthetic_receipt(), **DIGESTS)), 6)

    def test_old_half_block_switch_does_not_pass_even_with_a_stock_envelope(self):
        with self.assertRaisesRegex(ValueError, 'near-y75: expected'):
            release_receipt(synthetic_receipt('red'), **DIGESTS)

    def test_changed_target_on_any_row_fails(self):
        original = synthetic_receipt()
        for i in range(3, 9):
            with self.subTest(row=i):
                candidate = deepcopy(original)
                row = json.loads(candidate['checks'][i].removeprefix(PREFIX + 'ROW '))
                row['request'][0] += 1
                candidate['checks'][i] = PREFIX + 'ROW ' + json.dumps(row)
                with self.assertRaisesRegex(ValueError, 'expected .* got'):
                    release_receipt(candidate, **DIGESTS)

    def test_equal_positions_not_enough_to_forge_measured_distance(self):
        candidate = synthetic_receipt()
        i = 5  # near-y75: the exact same feet block but a different legacy block.
        row = json.loads(candidate['checks'][i].removeprefix(PREFIX + 'ROW '))
        row['feet_d2'] = row['legacy_d2']
        candidate['checks'][i] = PREFIX + 'ROW ' + json.dumps(row)
        with self.assertRaisesRegex(ValueError, 'wrong feet_d2'):
            release_receipt(candidate, **DIGESTS)

    def test_missing_duplicate_and_out_of_order_rows_fail(self):
        for edit in (lambda rows: rows.pop(4), lambda rows: rows.insert(4, rows[4]),
                     lambda rows: rows.__setitem__(slice(3, 5), rows[3:5][::-1])):
            candidate = synthetic_receipt()
            edit(candidate['checks'])
            with self.assertRaises(ValueError):
                release_receipt(candidate, **DIGESTS)

    def test_missing_old_or_other_lane_is_not_proof(self):
        candidate = synthetic_receipt()
        candidate['checks'] = [NATIVE_FFD, DEFAULT_AI, 'HIVE_DIRECT_PATH COMPLETE']
        with self.assertRaisesRegex(ValueError, 'stock feet-block transcript'):
            release_receipt(candidate, **DIGESTS)

    def test_release_probe_ffd_and_exit_pins(self):
        mutations = [dict(artifacts={**synthetic_receipt()['artifacts'], key: '0' * 64})
                     for key in ('port', 'probe', 'ffd')]
        mutations.extend([dict(ffd_curse_file=9963505), dict(phase='manual'), dict(jvm_exit=False), dict(jvm_exit=1),
                          dict(child_exit_confirmed=False), dict(desktop_tail='Private child exit: 0\n'),
                          dict(desktop_tail='Private child PID: 1234\nPrivate child exit: 1\n'),
                          dict(runtime={'policy': 'retain'}), dict(launch_attempted=False)])
        for mutation in mutations:
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                release_receipt({**synthetic_receipt(), **mutation}, **DIGESTS)


if __name__ == '__main__':
    unittest.main()
