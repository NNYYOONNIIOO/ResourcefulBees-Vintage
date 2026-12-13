"""Offline handoff regressions: no terrain runner, launch, slot, or real receipt writes."""

import json
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

from check_java import scratch
import contract as C
import handoff as H
from test_contract import digest, probe_jar_bytes


def scout(side, *, exhausted=False):
    ref = H.REF
    y = 64 if side == 'forge' else 70
    column = 'minecraft:plains' if not exhausted else 'minecraft:forest'
    points = ref['CANDIDATES'] if exhausted else ref['CANDIDATES'][:1]
    return ref['encode']({
        'schema': ref['TERRAIN'], 'side': side, 'source': ref['SCOUT_SOURCE'][side],
        'protocol_sha256': C.PROTOCOL_SHA, 'world_seed': C.SEED,
        'artifacts': ({'rb': digest('b'), 'forge': ref['FORGE_SHA'], 'ffd': C.FFD_SHA}
                      if side == 'forge' else ref['PINS26']),
        'candidates': [
            {'center': {'pos': [x, y, z], 'standing': 'dry_clear', 'biome': column},
             'cells': [{'pos': [x + dx, y - 1, z + dz], 'biome': column} for dx, dz in ref['OFFSETS']]}
            for x, z in points],
    })


def inputs(scouts, raw_probe):
    archives = {side: {'selection': H.REF['select_anchor'](data, side)} for side, data in scouts.items()}
    port = {'sha256': digest('b')}
    status, blockers = H.status(archives, port)
    return {'status': status, 'blockers': blockers, 'terrain': archives, 'order': list(H.LANES),
            'forge_probe': {'sha256': C.sha(raw_probe)}, 'forge_port': port}


class HandoffTests(unittest.TestCase):
    def test_exhaustion_and_stale_port_are_independent_blockers(self):
        raw_probe = probe_jar_bytes()
        scouts = {'forge': scout('forge'), 'reference': scout('reference', exhausted=True)}
        info = inputs(scouts, raw_probe)
        self.assertEqual(info['status'], H.BLOCKED)
        self.assertEqual(info['blockers'], ['REFERENCE_NO_QUALIFYING_ANCHOR'])
        self.assertEqual(info['terrain']['reference']['selection']['candidate_count'], 81)
        status, blockers = H.status(info['terrain'], {'sha256': digest('c')})
        self.assertEqual(status, H.BLOCKED)
        self.assertEqual(blockers, ['REFERENCE_NO_QUALIFYING_ANCHOR', 'FORGE_TERRAIN_PORT_SHA_MISMATCH'])
        with self.assertRaisesRegex(C.ContractError, 'REFERENCE_NO_QUALIFYING_ANCHOR'):
            H.pair_files(info, scouts, raw_probe, {'sha256': digest('a')})

    def test_archive_must_match_independently_recorded_hash_before_reading_ledger(self):
        with scratch() as root:
            receipt = root / 'receipt.json'
            receipt.write_bytes(b'not matching\n')
            args = SimpleNamespace(forge_receipt=receipt, forge_receipt_sha256=digest('a'))
            with patch.dict(H.NAV, {'archive': Mock()}) as nav:
                with self.assertRaisesRegex(C.ContractError, 'independently recorded hash'):
                    H.checked_archives(args)
                nav['archive'].assert_not_called()

    def test_ready_queue_binds_exact_scouts_protocol_and_each_observer(self):
        raw_probe = probe_jar_bytes()
        scouts = {side: scout(side) for side in H.LANES}
        info = inputs(scouts, raw_probe)
        self.assertEqual(info['status'], H.READY)
        files, queue = H.pair_files(info, scouts, raw_probe, {'sha256': digest('a')})
        self.assertEqual(queue['status'], 'QUEUE_FROZEN_NOT_OBSERVED')
        self.assertEqual(queue['order'], ['forge', 'reference'])
        self.assertEqual(queue['files_sha256'], {name: C.sha(data) for name, data in files.items()})
        self.assertEqual(C.sha(files['protocol.json']), C.PROTOCOL_SHA)
        for side in H.LANES:
            self.assertEqual(files[f'{side}-scout.json'], scouts[side])
        r75 = C.check_plan(files['plan.json'])
        forge = H.REF['F']['check_plan'](files['forge-plan.json'])
        modern = H.REF['validate_plan26'](files['reference-plan.json'])
        self.assertEqual(r75['pair_id'], json.loads(files['pair.json'])['pair_id'])
        self.assertEqual(r75['probe_sha256'], forge['probe_sha256'])
        self.assertEqual(r75['probe_sha256'], C.sha(raw_probe))
        self.assertEqual(r75['reference']['probe_sha256'], modern['probe_sha256'])
        self.assertEqual(r75['reference']['plan_sha256'], C.sha(files['reference-plan.json']))
        self.assertNotEqual(r75['run_id'], modern['run_id'])
        self.assertNotEqual(r75['world'].casefold(), modern['world'].casefold())
        self.assertNotEqual(r75['anchor'], modern['anchor'])

    def test_queue_publish_is_exclusive_and_never_writes_run(self):
        with scratch() as root:
            (root / 'receipts').mkdir()
            destination = root / 'receipts/r75-test'
            with patch.object(H, 'WORK', root):
                H.publish(destination, {'plan.json': b'raw\n'}, {'status': 'QUEUE_FROZEN_NOT_OBSERVED'})
                with self.assertRaises(FileExistsError):
                    H.publish(destination, {'plan.json': b'substituted\n'}, {})
                with self.assertRaises(C.ContractError):
                    H.publish(root / 'run/r75-test', {}, {})
            self.assertEqual((destination / 'plan.json').read_bytes(), b'raw\n')
            self.assertEqual(set(path.name for path in destination.iterdir()), {'plan.json', 'queue.json'})
            self.assertFalse((root / 'run').exists())


if __name__ == '__main__':
    unittest.main()
