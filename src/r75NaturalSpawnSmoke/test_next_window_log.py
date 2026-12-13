"""Synthetic transaction bytes only; no JVM, slot, live witness or host receipt."""

from hashlib import sha256
import json
import unittest

from next_window_log import verify_log


RUN = 'a1234567-0000-4000-8000-000000000001'
OTHER_RUN = 'a1234567-0000-4000-8000-000000000002'
PID, TICK = 6789, 24025

# Write the fixture's console ABI independently of the implementation constants.
ABI = {
    'forge': ('rb-forge', 'RB_LOOSE_WINDOW', 'rb_open_world_loose_bee_smoke', 'Client thread'),
    'reference': ('rb26', 'RB26_LOOSE_WINDOW', 'rb.op.LooseBeeObserver/', 'modloading-worker-0'),
}


def encode(row):
    return (json.dumps(row, separators=(',', ':')) + '\n').encode('ascii')


def line(side, message, *, thread='Server thread', level='INFO', logger=None):
    _, prefix, origin, _ = ABI[side]
    return f'[00:00:01] [{thread}/{level}] [{logger or origin}]: {prefix} {message}\n'.encode('ascii')


def fixture(side, *, version=2, witness_patch=None):
    schema, _, _, freeze = ABI[side]
    plan = encode({'schema': f'{schema}-open-world-loose-bee-plan/v{version}', 'run_id': RUN})
    plan_sha = sha256(plan).hexdigest()
    proof = {'schema': f'{schema}-open-world-loose-bee-witness/v1', 'plan_sha256': plan_sha, 'run_id': RUN,
             'status': 'COMPLETE', 'error': None, 'ticks': [[TICK, TICK + 1]]}
    witness = encode(proof | (witness_patch or {}))
    rows = [line(side, f'PLAN_FROZEN {RUN} {plan_sha} {PID}', thread=freeze),
            line(side, f'WINDOW_START {RUN} {TICK}'),
            line(side, f'WINDOW_COMPLETE {RUN} {sha256(witness).hexdigest()}')]
    return plan, witness, rows


def verify(side, log, plan, witness, *, run=RUN, pid=PID):
    return verify_log(log, plan, witness, side=side, expected_run_id=run, expected_pid=pid)


class WindowLog(unittest.TestCase):
    def test_both_console_sources_and_raw_hashes(self):
        for side in ABI:
            with self.subTest(side=side):
                plan, witness, rows = fixture(side)
                log = b''.join(rows).replace(b'\n', b'\r\n') if side == 'forge' else b''.join(rows)
                self.assertEqual(verify(side, log, plan, witness), {
                    'status': 'OBSERVER_LOG_MATCHED_ONLY', 'side': side, 'run_id': RUN, 'pid': PID,
                    'arm_tick': TICK, 'plan_sha256': sha256(plan).hexdigest(),
                    'witness_sha256': sha256(witness).hexdigest(), 'log_sha256': sha256(log).hexdigest(),
                })

    def test_legacy_plan_and_incomplete_legacy_markers_are_rejected_independently(self):
        for side in ABI:
            with self.subTest(side=side):
                plan, witness, rows = fixture(side, version=1)
                with self.assertRaisesRegex(ValueError, 'v2 observer plan'):
                    verify(side, b''.join(rows), plan, witness)
                plan, witness, (freeze, start, complete) = fixture(side)
                for log in (freeze.rsplit(b' ', 1)[0] + b'\n' + start + complete,
                            freeze.replace(sha256(plan).hexdigest().encode() + b' ', b'') + start + complete,
                            freeze + start + complete.rsplit(b' ', 1)[0] + b'\n'):
                    with self.assertRaisesRegex(ValueError, 'observer log marker'):
                        verify(side, log, plan, witness)

    def test_missing_out_of_order_duplicate_or_unterminated_markers_fail(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            cases = {'missing': freeze + start, 'order': freeze + complete + start,
                     'twice frozen': freeze + freeze + start + complete,
                     'twice started': freeze + start + start + complete,
                     'twice complete': freeze + start + complete + complete,
                     'truncated': (freeze + start + complete)[:-1],
                     'broken header': freeze + start.removeprefix(b'[00:00:01]') + start + complete}
            for case, log in cases.items():
                with self.subTest(side=side, case=case), self.assertRaises(ValueError):
                    verify(side, log, plan, witness)

    def test_failures_cannot_be_followed_or_preceded_by_a_successful_transaction(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            disabled = 'DISABLED: no evidence will be published' if side == 'forge' else 'DISABLED'
            failed_write = ('could not publish witness; no run may be accepted' if side == 'forge'
                            else 'could not publish a new witness')
            for failure in (line(side, f'WINDOW_ABORTED {RUN}'), line(side, disabled, level='ERROR'),
                            line(side, failed_write, level='ERROR'),
                            line(side, 'no accepted evidence', level='WARN')):
                for log in (failure + freeze + start + complete, freeze + start + failure + complete,
                            freeze + start + complete + failure):
                    with self.subTest(side=side, failure=failure), self.assertRaisesRegex(ValueError, 'failed'):
                        verify(side, log, plan, witness)

    def test_unrelated_chatter_cannot_supply_a_marker_or_poison_the_correct_transaction(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            chatter = line(side, f'WINDOW_START {RUN} {TICK}', logger='unrelated')
            bare = f'{ABI[side][1]} WINDOW_START {RUN} {TICK}\n'.encode('ascii')
            self.assertEqual(verify(side, freeze + chatter + bare + start + complete, plan, witness)['arm_tick'], TICK)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, freeze + chatter + bare + complete, plan, witness)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, freeze + start + complete + start.replace(RUN.encode(), OTHER_RUN.encode()), plan, witness)

    def test_source_thread_level_and_side_are_not_interchangeable(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            _, prefix, _, freeze_thread = ABI[side]
            other, = (name for name in ABI if name != side)
            variants = (freeze.replace(freeze_thread.encode(), b'Server thread') + start + complete,
                        freeze + start.replace(b'Server thread', freeze_thread.encode()) + complete,
                        freeze + start + complete.replace(b'/INFO]', b'/WARN]'),
                        freeze + start.replace(prefix.encode(), ABI[other][1].encode()) + complete,
                        freeze + start + complete + fixture(other)[2][0])
            for log in variants:
                with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                    verify(side, log, plan, witness)

    def test_run_pid_and_first_world_tick_must_match_exactly(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            rows = freeze + start + complete
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'frozen run'):
                verify(side, rows, plan, witness, run=OTHER_RUN)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, rows, plan, witness, pid=PID + 1)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, rows.replace(b' 6789\n', b' 06789\n'), plan, witness)
            for bad_start in (start.replace(b'24025', b'25225'), start.replace(b'24025', b'024025'),
                              start.replace(RUN.encode(), OTHER_RUN.encode())):
                with self.subTest(side=side, start=bad_start), self.assertRaisesRegex(ValueError, 'observer log marker'):
                    verify(side, freeze + bad_start + complete, plan, witness)
            for bad_pid in (True, str(PID), float(PID), None, 0, -1, 1 << 32):
                with self.subTest(side=side, pid=bad_pid), self.assertRaisesRegex(ValueError, 'child JVM PID'):
                    verify(side, rows, plan, witness, pid=bad_pid)

    def test_plan_and_witness_byte_edits_and_cross_run_witness_are_rejected(self):
        for side in ABI:
            plan, witness, (freeze, start, complete) = fixture(side)
            log = freeze + start + complete
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'exact plan bytes'):
                verify(side, log, plan + b' ', witness)
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, log, plan, witness + b' ')
            witness = witness.replace(sha256(plan).hexdigest().encode(), sha256(plan + b' ').hexdigest().encode())
            new_complete = line(side, f'WINDOW_COMPLETE {RUN} {sha256(witness).hexdigest()}')
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'observer log marker'):
                verify(side, freeze + start + new_complete, plan + b' ', witness)
            plan, wrong, rows = fixture(side, witness_patch={'run_id': OTHER_RUN})
            with self.subTest(side=side), self.assertRaisesRegex(ValueError, 'frozen run'):
                verify(side, b''.join(rows), plan, wrong)

    def test_incomplete_witness_and_invalid_first_tick_do_not_match_even_if_rehashed(self):
        for side in ABI:
            cases = (({'status': 'ABORTED'}, 'not a completed'), ({'error': 'write error'}, 'not a completed'),
                     ({'ticks': []}, 'first START/END'), ({'ticks': [[False, 1]]}, 'Invalid first'),
                     ({'ticks': [[1.0, 2]]}, 'Invalid first'), ({'ticks': [[TICK, TICK + 2]]}, 'Invalid first'),
                     ({'ticks': [[(1 << 63) - 1, 1 << 63]]}, 'Invalid first'))
            for mutation, error in cases:
                plan, witness, rows = fixture(side, witness_patch=mutation)
                with self.subTest(side=side, mutation=mutation), self.assertRaisesRegex(ValueError, error):
                    verify(side, b''.join(rows), plan, witness)

    def test_rejects_ambiguous_json_and_nonbytes(self):
        plan, witness, rows = fixture('forge')
        log = b''.join(rows)
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
            verify('forge', log, plan.replace(b'{', b'{"run_id":null,'), witness)
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
            verify('forge', log, plan, witness.replace(b'{', b'{"plan_sha256":null,'))
        with self.assertRaisesRegex(ValueError, 'bytes'):
            verify('forge', log.decode('ascii'), plan, witness)


if __name__ == '__main__':
    unittest.main()
