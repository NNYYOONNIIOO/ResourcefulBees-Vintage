"""Synthetic transcript checks; never stand in for a stock private-world run."""
from copy import deepcopy
import json
import unittest

from handoff_contract import DEFAULT_AI, NATIVE_FFD, PREFIX, release_receipt, trajectories

HASHES = dict(port_sha='1' * 64, probe_sha='2' * 64, ffd_sha='3' * 64)
START = dict(age=3, owner='wander', hive=None, same_wander=True, index=2, length=5,
             node=[1, 1, 2], end=[2, 0, 4], pos=[0.54, 0.07, 0.55])
BASE = dict(START, owner='return', hive=[0, 0, -6])


def scene():
    return deepcopy([
        dict(case='return', opening=START, handoff=dict(BASE, age=4),
             progressed=dict(BASE, age=9, index=3, node=[2, 1, 3], pos=[0.7, 0.4, 0.9]),
             finished=dict(BASE, age=42, index=5, node=None, pos=[2.5, 0.0, 4.2]),
             home_route=dict(BASE, age=44, same_wander=False, index=0, length=13,
                             node=[2, 0, 4], end=[0, 0, -7], pos=[2.5, 0.0, 4.2])),
        dict(case='tempt', opening=dict(START), handoff=dict(START, age=4, owner='tempt', same_wander=False,
                                                          index=0, length=6, node=[0, 0, 0], end=[5, 0, 0])),
    ])


def receipt(rows=None):
    header = dict(fixture='flat_pad_split_living_step', dimension=0, base=[968, 66, 24],
                  species='resourcefulbees:coal_bee', seed=0, entity_id=100000)
    return dict(schema=1, phase='default', passed=True, ffd_version='1.7.1', ffd_curse_file=9983436,
                artifacts={kind: HASHES[f'{kind}_sha'] for kind in ('port', 'probe', 'ffd')},
                launch_attempted=True, child_exit_confirmed=True, jvm_exit=0,
                desktop_tail='Private child PID: 1234\nPrivate child exit: 0\n',
                result='PASS RB112 MANUAL MODE DEFAULT', no_eula_or_server_properties=True,
                runtime=dict(policy='discard_after_receipt'),
                checks=[NATIVE_FFD, DEFAULT_AI, PREFIX + 'HEADER ' + json.dumps(header),
                        *(PREFIX + 'ROW ' + json.dumps(r) for r in (scene() if rows is None else rows)), PREFIX + 'COMPLETE'])


class HandoffContractTest(unittest.TestCase):
    def test_both_native_handoff_rows(self):
        self.assertEqual(release_receipt(receipt(), **HASHES), scene())

    def test_rejects_identical_coordinates_with_a_replacement_path(self):
        rows = scene()
        rows[0]['handoff']['same_wander'] = False
        with self.assertRaises(ValueError):
            trajectories(rows)

    def test_rejects_node_reset_and_unsplit_movement(self):
        for mutation in (dict(index=0), dict(node=[0, 0, 0]), dict(pos=[0.7, 0.4, 0.9])):
            rows = scene()
            rows[0]['handoff'].update(mutation)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                trajectories(rows)

    def test_rejects_assigned_hive_during_opening_or_finished_route(self):
        for mutation in (dict(hive=[0, 0, -6]), dict(index=5, node=None)):
            rows = scene()
            rows[0]['opening'].update(mutation)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                trajectories(rows)

    def test_return_waits_for_follower_to_finish(self):
        for stage, mutation in [('progressed', dict(index=2)), ('finished', dict(index=4)),
                                ('home_route', dict(age=42)), ('home_route', dict(end=[0, 0, -6]))]:
            rows = scene()
            rows[0][stage].update(mutation)
            with self.subTest(stage=stage, mutation=mutation), self.assertRaises(ValueError):
                trajectories(rows)
        rows = scene()
        rows[0]['progressed']['age'] = 4  # Follower may advance on the handoff step after sampling.
        rows[0]['finished']['age'] = 41
        rows[0]['home_route']['age'] = 42
        self.assertEqual(trajectories(rows), rows)

    def test_alternate_preemption_must_install_its_own_live_route(self):
        for mutation in (dict(same_wander=True), dict(end=[2, 0, 4]), dict(index=6, node=None), dict(owner='return')):
            rows = scene()
            rows[1]['handoff'].update(mutation)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                trajectories(rows)
        for rows in (scene()[:1], scene()[::-1], [scene()[0]] * 2):
            with self.assertRaises(ValueError):
                release_receipt(receipt(rows), **HASHES)

    def test_probe_receipt_needs_its_scope_artifacts_and_exit(self):
        original = receipt()
        for mutation in (dict(not_stock_run=True), dict(ffd_curse_file=9963505), dict(child_exit_confirmed=False),
                         dict(jvm_exit=False), dict(artifacts=dict(original['artifacts'], probe='0' * 64)),
                         dict(desktop_tail='Private child exit: 0\n'), dict(checks=original['checks'][:-1])):
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                release_receipt({**original, **mutation}, **HASHES)


if __name__ == '__main__':
    unittest.main()
