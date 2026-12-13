"""Synthetic review/exit counterexamples in memory; never a production receipt, slot, or observation."""

from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import patch

A = SimpleNamespace(**runpy.run_path(str(Path(__file__).with_name('audit.py'))))
C = A.C
FIXTURE_PINS = {'forge': 'a' * 64, 'reference': 'b' * 64}
FIXTURE_PINSET_SHA = 'c' * 64
PLAINS, OTHER = 'minecraft:plains', 'minecraft:desert'


def fixture_result(frame, lane, status, run_id):
    """Exercise the real shared envelope verification; no evidence or pinset file is emitted."""
    ident = C.identity(lane, run_id)
    side = lane['side']
    inputs = frame['inputs_sha256'][side] | {'probe': FIXTURE_PINS[side]}
    common = ident | dict(schema=C.RECEIPT_SCHEMA, status=status, inputs_sha256=inputs)
    if status == C.FAILED:
        raw = C.canonical(common | dict(child_pid=None, child_exit_confirmed=False, jvm_exit=None,
                                       error='FIXTURE_ONLY: no process', files={}))
        return C.replay(frame, lane, raw, lambda *_: None, FIXTURE_PINS[side])
    rows = []
    biome = PLAINS if status == C.READY else OTHER
    for x, z in lane['centers_xz'][:1 if status == C.READY else C.CANDIDATES]:
        rows.append(dict(center=dict(pos=[x, 64, z], biome=biome, standing='dry_clear'),
                         cells=[dict(pos=[cx, 63, cz], biome=biome) for cx, cz in C.columns((x, z))]))
    raw = C.canonical(ident | dict(schema=C.TERRAIN_SCHEMA, source=C.SOURCE[side], candidates=rows))
    result = C.check_terrain(raw, lane, run_id)
    src = ident | dict(schema=C.SOURCE_SCHEMA, world=f'rb-loose-multi-{run_id}', phase=C.PHASE[side],
                       dimension='minecraft:overworld', preset='normal', terrain_sha256=C.sha(raw))
    if side == 'forge':
        pre = dict(game_time=0, day_time=0, players=0, loaded_chunks=0, populated_chunks=0)
        src |= dict(before=pre, after=pre | {'loaded_chunks': result['forge_loaded_chunks']},
                    loaded_sha256={key: inputs[key] for key in ('rb', 'forge', 'ffd', 'probe')})
    else:
        boundary = dict(game_time=0, server_tick=0, chunk_holders=0, initialized=False)
        src |= dict(before=boundary, after=boundary, rb_code_source='D:/pure-fixture/classes/java/main',
                    loaded_sha256={key: inputs[key] for key in ('patched', 'neoforge', 'olympus', 'probe')})
    source = C.canonical(src)
    markers = C.markers(lane, run_id, inputs, result, C.sha(source))
    files = {'terrain.json': raw, 'terrain-source.json': source,
             'jvm.log': ('FIXTURE_ONLY: no JVM observed\n' + '\n'.join(markers) + '\n').encode('ascii'),
             'platform-receipt.json': C.canonical({'fixture': 'deliberately not a real platform audit'})}
    receipt = common | dict(child_pid=1234, child_exit_confirmed=True, jvm_exit=0, error=None,
                            files={name: C.sha(value) for name, value in files.items()})
    return C.replay(frame, lane, C.canonical(receipt), lambda name, _: files[name], FIXTURE_PINS[side])


class PairingAuditTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.frame = C.read_frame()
        cls.tape = C.schedule(cls.frame)

    def run_fixture(self, statuses, *, duplicate=None, alter_platform=None):
        evidence = {}
        called = []

        def common(spec):
            name = spec['lane_id']
            status = statuses.get(name)
            if status is None:
                return None
            ordinal = self.tape.index(spec) + 1
            if duplicate and name in duplicate:
                ordinal = 0x99
            run_id = f'00000000-0000-4000-8000-{ordinal:012x}'
            evidence[name] = fixture_result(self.frame, spec, status, run_id)
            return evidence[name]

        def platform(spec):
            name = spec['lane_id']
            called.append(name)
            # Adapter CLIs are stubs in THIS campaign fixture: their real envelope tests are independent.
            extras = ({'forge_platform_audit': 'REPLAYED'} if spec['side'] == 'forge' else
                      dict(platform_replayed=True, pinset_sha256=FIXTURE_PINSET_SHA))
            proof = evidence[name] | extras
            if alter_platform:
                return alter_platform(name, proof)
            return proof

        return A.review(self.frame, FIXTURE_PINSET_SHA, common, platform), called

    def test_plan_hash_denominators_and_interleaving(self):
        plan = A.plan(self.frame)
        pin = plan.pop('offline_plan_sha256')
        self.assertEqual(pin, '7523d3c9c9f0d1e1e0ed8647f3c0279312ec3ab5fe4fdfdc0a8f75e216c5e819')
        self.assertEqual(pin, C.sha(C.canonical(plan)))
        self.assertEqual((plan['expected_lanes'], plan['expected_cohorts']), (24, 12))
        self.assertEqual([x['lane_id'] for x in plan['lanes'][:8]], [
            's01-n-forge', 's01-n-reference', 's01-m-forge', 's01-m-reference',
            's01-f-forge', 's01-f-reference', 's02-n-reference', 's02-n-forge'])
        self.assertEqual(plan['lanes'][-1]['lane_id'], 's04-f-forge')
        self.assertEqual(plan['lanes'][0]['seed'], '-2960452266623484036')
        self.assertFalse(plan['run_authorized'])

    def test_empty_cohorts_have_no_numeric_sample(self):
        result, called = self.run_fixture({})
        self.assertEqual(called, [])
        self.assertEqual(result['lane_counts'], {'NOT_RUN': 24})
        self.assertEqual({pair['status'] for pair in result['pairs']}, {'PAIR_TERRAIN_INCOMPLETE'})
        self.assertTrue(all(set(row) == {'lane_id', 'seed_index', 'seed', 'band', 'side', 'status'} for row in result['lanes']))
        self.assertEqual(result['terrain_promotion_only'], [])
        self.assertEqual(result['observation_status'], 'OUT_OF_SCOPE')
        self.assertEqual(A.audit_exit(result), 3)

    def test_early_paired_seed_does_not_promote_without_every_lane(self):
        result, called = self.run_fixture({'s01-n-forge': C.READY, 's01-n-reference': C.READY})
        self.assertEqual(called, ['s01-n-forge', 's01-n-reference'])
        self.assertEqual(result['pairs'][0]['status'], 'PAIR_TERRAIN_READY_NOT_OBSERVED')
        self.assertEqual(result['status'], 'FRAME_INCOMPLETE_NO_PROMOTION')
        self.assertEqual(result['terrain_promotion_only'], [])

    def test_failed_lane_is_not_unavailable_or_a_platform_pass(self):
        result, called = self.run_fixture({'s01-n-forge': C.FAILED})
        self.assertEqual(called, [])
        self.assertEqual(result['lane_counts'], {'NOT_RUN': 23, 'FAILED': 1})
        self.assertEqual(result['pairs'][0]['status'], 'PAIR_TERRAIN_INCOMPLETE')
        self.assertNotIn('candidate_count', result['lanes'][0])
        self.assertEqual(A.audit_exit(result), 2)

    def test_common_pass_is_not_enough_for_either_platform(self):
        def incomplete(name, proof):
            return {k: v for k, v in proof.items() if k not in ('forge_platform_audit', 'platform_replayed')}
        result, called = self.run_fixture({'s01-n-forge': C.READY, 's01-n-reference': C.READY}, alter_platform=incomplete)
        self.assertEqual(len(called), 2)
        self.assertEqual(result['lane_counts'], {'NOT_RUN': 22, 'REJECTED': 2})
        self.assertEqual(result['pairs'][0]['status'], 'PAIR_TERRAIN_INCOMPLETE')
        self.assertTrue(all('anchor' not in row and 'candidate_count' not in row for row in result['lanes'][:2]))
        self.assertEqual(A.audit_exit(result), 2)

    def test_real_adapter_exception_would_reject_without_leaking_values(self):
        def bad(_name, _proof):
            raise ValueError('FIXTURE_ONLY: missing platform audit original')
        outcome, _ = self.run_fixture({'s01-n-forge': C.UNAVAILABLE}, alter_platform=bad)
        self.assertEqual(outcome['lane_counts'], {'NOT_RUN': 23, 'REJECTED': 1})
        rejected = outcome['lanes'][0]
        self.assertTrue(rejected['reason'].startswith('platform: '))
        self.assertNotIn('column_count', rejected)

    def test_platform_result_must_bind_bytes_lane_and_numeric_types(self):
        for edit in ({'receipt_sha256': '0' * 64}, {'source_sha256': '0' * 64}, {'terrain_sha256': '0' * 64},
                     {'platform_audit_sha256': '0' * 64}, {'band': 'M'}, {'seed_index': True}, {'candidate_count': 1.0},
                     {'anchor': [1, 1, 1]}, {'probe_sha256': '0' * 64}, {'status': C.UNAVAILABLE},
                     {'platform_replayed': 1}, {'pinset_sha256': 'z' * 64}):
            with self.subTest(edit=edit):
                result, _ = self.run_fixture({'s01-n-reference': C.READY}, alter_platform=lambda _, proof: proof | edit)
                self.assertEqual(result['lane_counts'], {'NOT_RUN': 23, 'REJECTED': 1})

    def test_platform_object_key_order_is_not_data(self):
        result, _ = self.run_fixture({'s01-n-forge': C.READY},
            alter_platform=lambda _, proof: proof | {'survey': {'focal_cells': 52, 'cells': 52}})
        self.assertEqual(result['lane_counts'], {C.READY: 1, 'NOT_RUN': 23})

    def test_duplicates_across_cohorts_reject_each_lane(self):
        duplicate = {'s01-n-forge', 's03-f-reference'}
        result, _ = self.run_fixture(dict.fromkeys(duplicate, C.READY), duplicate=duplicate)
        self.assertEqual(result['lane_counts']['REJECTED'], 2)
        self.assertEqual({row['lane_id'] for row in result['lanes'] if row['status'] == 'REJECTED'}, duplicate)
        self.assertEqual(result['terrain_promotion_only'], [])

    def test_complete_matrix_promotes_lowest_paired_seed_per_band_only(self):
        # A missing reference mate at s01/N exposes any accidental cross-seed pairing or retry selection.
        statuses = {spec['lane_id']: C.READY for spec in self.tape}
        statuses['s01-n-reference'] = C.UNAVAILABLE
        statuses['s01-f-forge'] = statuses['s02-f-reference'] = C.UNAVAILABLE
        result, called = self.run_fixture(statuses)
        self.assertEqual(called, [spec['lane_id'] for spec in self.tape])
        self.assertEqual(result['status'], 'FRAME_COMPLETE_TERRAIN_PAIRS_NOT_OBSERVED')
        self.assertEqual(result['pairs'][0]['status'], 'PAIR_TERRAIN_UNAVAILABLE')
        self.assertEqual([(item['band'], item['seed_index'], tuple(item['side_order'])) for item in result['terrain_promotion_only']],
                         [('N', 2, ('reference', 'forge')), ('M', 1, ('forge', 'reference')), ('F', 3, ('forge', 'reference'))])
        self.assertFalse(result['run_authorized'])
        self.assertEqual(A.audit_exit(result), 0)

    def test_complete_exhaustion_is_not_an_observed_zero(self):
        result, _ = self.run_fixture({spec['lane_id']: C.UNAVAILABLE for spec in self.tape})
        self.assertEqual(result['status'], 'FRAME_COMPLETE_NO_PAIR')
        self.assertEqual({p['status'] for p in result['pairs']}, {'PAIR_TERRAIN_UNAVAILABLE'})
        self.assertEqual(result['lanes'][0]['column_count'], 624)
        self.assertEqual(result['terrain_promotion_only'], [])
        self.assertEqual(result['observation_status'], 'OUT_OF_SCOPE')
        self.assertEqual(A.audit_exit(result), 0)

    def test_cli_dispatch_is_verify_only_and_platform_specific(self):
        args = SimpleNamespace(pinset_sha256=FIXTURE_PINSET_SHA, pinset=Path('fixture-pins-not-on-disk.json'),
                               client_jar=A.DEFAULT_CLIENT, java_home=A.DEFAULT_JAVA, reference_probe_jar=A.REFERENCE_PROBE)
        path = Path('fixture-receipt-not-on-disk.json')
        for spec in self.tape[:2]:
            cmd = A.adapter_argv(spec, path, args)
            self.assertEqual(cmd[1:4], ['-B', str(A.SHARED / spec['side'] / 'run.py'), 'verify'])
            self.assertEqual('--probe-jar' in cmd, spec['side'] == 'reference')
            self.assertNotIn('launch', cmd)
        with patch.object(A.subprocess, 'run', return_value=SimpleNamespace(returncode=2, stderr=b'rejected', stdout=b'{}')):
            with self.assertRaisesRegex(ValueError, 'verify exit 2'):
                A.platform_verify(self.tape[0], path, args)
        with patch.object(A.subprocess, 'run', return_value=SimpleNamespace(returncode=0, stderr=b'', stdout=b'{"a":1,"a":2}')):
            with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
                A.platform_verify(self.tape[0], path, args)


if __name__ == '__main__':
    unittest.main()
