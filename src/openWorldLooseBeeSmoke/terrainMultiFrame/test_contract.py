"""Pure in-memory terrain fixtures. Never write a receipt, save or runtime directory."""

from copy import deepcopy
from pathlib import Path
from uuid import UUID
import unittest
from unittest.mock import patch

import contract as C

RID = str(UUID(int=10))
PROBE = 'a' * 64


def readback(spec, qualifying=None, row_count=None, prior_plains=38):
    count = row_count if row_count is not None else qualifying or C.CANDIDATES
    rows = []
    for rank, (x, z) in enumerate(spec['centers_xz'][:count], 1):
        focal = C.MIN_PLAINS if rank == qualifying else prior_plains
        center = dict(pos=[x, 70, z], biome='minecraft:plains', standing='dry_clear')
        cells = [dict(pos=[cx, 69, cz], biome='minecraft:plains' if i < focal else 'minecraft:forest')
                 for i, (cx, cz) in enumerate(C.columns((x, z)))]
        rows.append(dict(center=center, cells=cells))
    return C.identity(spec, RID) | dict(schema=C.TERRAIN_SCHEMA, source=C.SOURCE[spec['side']], candidates=rows)


class ContractCases(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.frame = C.read_frame()
        cls.forge = C.lane(cls.frame, 'forge', 1, 'N')
        cls.ref = C.lane(cls.frame, 'reference', 4, 'F')

    def check(self, data, spec=None):
        return C.check_terrain(C.canonical(data), spec or self.forge, RID)

    def envelope(self, spec, qualifying=None):
        side = spec['side']
        raw = C.canonical(readback(spec, qualifying))
        result = C.check_terrain(raw, spec, RID)
        inputs = self.frame['inputs_sha256'][side] | {'probe': PROBE}
        if side == 'forge':
            before = dict(game_time=0, day_time=0, players=0, loaded_chunks=0, populated_chunks=0)
            after = before | dict(loaded_chunks=result['forge_loaded_chunks'])
            loaded = ('rb', 'forge', 'ffd', 'probe')
        else:
            before = dict(game_time=0, server_tick=0, chunk_holders=0, initialized=False)
            after = before.copy()
            loaded = ('patched', 'neoforge', 'olympus', 'probe')
        proof = C.identity(spec, RID) | dict(schema=C.SOURCE_SCHEMA, world=f'rb-loose-multi-{RID}',
                    dimension='minecraft:overworld', preset='normal', phase=C.PHASE[side], terrain_sha256=C.sha(raw),
                    before=before, after=after, loaded_sha256={k: inputs[k] for k in loaded})
        if side == 'reference':
            proof['rb_code_source'] = 'file:/D:/fixed/source-rebuild-26.3/build/classes/java/main/'
        source = C.canonical(proof)
        begin, complete = C.markers(spec, RID, inputs, result, C.sha(source))
        blobs = {'terrain.json': raw, 'terrain-source.json': source,
                 'jvm.log': f'[native logger] {begin}\r\nnot a marker\r\n{complete}\r\n'.encode('ascii'),
                 'platform-receipt.json': b'{"offline-fixture-only":true}\n'}
        rec = C.identity(spec, RID) | dict(schema=C.RECEIPT_SCHEMA, status=result['status'], inputs_sha256=inputs,
                child_pid=52, child_exit_confirmed=True, jvm_exit=0, error=None)
        return rec, blobs

    def replay(self, spec, rec, blobs, probe=PROBE):
        row = rec | dict(files={name: C.sha(raw) for name, raw in blobs.items()})
        return C.replay(self.frame, spec, C.canonical(row), lambda name, _: blobs[name], probe)

    def test_frame_recomputes_proposal_unmodified(self):
        seeds, tape = C.design()
        self.assertEqual(C.sha(tape), C.REQUESTS_SHA)
        self.assertEqual(seeds, self.frame['seeds'])
        self.assertEqual(tape.splitlines()[0], b'1,-2960452266623484036,N,1,-576,-320')
        self.assertEqual(tape.splitlines()[-1], b'4,6312290769307609575,F,12,-1088,640')
        self.assertEqual((len(tape.splitlines()), self.forge['forge_chunk_limit'], self.ref['forge_chunk_limit']), (144, 558, 636))
        with self.assertRaisesRegex(ValueError, 'frozen multiframe bytes'):
            C.parse_frame((C.HERE / 'frame.json').read_bytes() + b'\n')

    def test_schedule_fixed_side_order_and_caps(self):
        stages = C.schedule(self.frame)
        self.assertEqual([r['lane_id'] for r in stages[:8]], ['s01-n-forge', 's01-n-reference', 's01-m-forge',
                            's01-m-reference', 's01-f-forge', 's01-f-reference', 's02-n-reference', 's02-n-forge'])
        self.assertEqual([r['lane_id'] for r in stages[-2:]], ['s04-f-reference', 's04-f-forge'])
        self.assertEqual(len({r['lane_id'] for r in stages}), 24)
        self.assertEqual(sum(r['candidates'] * r['cells_per_center'] for r in stages), 14976)
        for i in (False, '2', 0, 5):
            with self.subTest(i=i), self.assertRaises(ValueError):
                C.lane(self.frame, 'forge', i, 'N')

    def test_first_hit_threshold_and_native_footprint(self):
        data = readback(self.forge, 4)
        # Enough Plains at rows 2/3 cannot compensate for feet clearance or non-exact center biome.
        for cell in data['candidates'][1]['cells']:
            cell['biome'] = 'minecraft:plains'
        data['candidates'][1]['center']['standing'] = 'unsafe'
        for cell in data['candidates'][2]['cells']:
            cell['biome'] = 'minecraft:plains'
        data['candidates'][2]['center']['biome'] = 'minecraft:mutated_plains'
        result = self.check(data)
        self.assertEqual((result['status'], result['candidate_count'], result['column_count']), ('ANCHOR_READY', 4, 208))
        self.assertEqual(result['survey'], {'cells': 52, 'focal_cells': 39})
        self.assertEqual(result['anchor'][::2], self.forge['centers_xz'][3])
        self.assertEqual(self.check(readback(self.forge, 1))['forge_loaded_chunks'], 53)

    def test_exact_biome_and_exhaustion(self):
        data = readback(self.ref)
        for row in data['candidates']:
            row['cells'][38]['biome'] = 'minecraft:sunflower_plains'
        result = self.check(data, self.ref)
        self.assertEqual((result['status'], result['candidate_count'], result['column_count']), ('UNAVAILABLE', 12, 624))
        self.assertNotIn('anchor', result)
        for broken in (readback(self.ref, None, 11), readback(self.ref, 4, 5)):
            with self.assertRaisesRegex(ValueError, 'exhaustion|past first'):
                self.check(broken, self.ref)

    def test_reject_reordered_or_skipped_or_short_columns_even_when_center_bad(self):
        for kind in ('order', 'skip', 'short', 'duplicate', 'target_data'):
            data = readback(self.forge, 2)
            row = data['candidates'][0]
            row['center']['standing'] = 'unsafe'
            cells = row['cells']
            if kind == 'order':
                cells[1], cells[0] = cells[0], cells[1]
            elif kind == 'skip':
                data['candidates'].pop(0)
            elif kind == 'short':
                cells.pop()
            elif kind == 'duplicate':
                cells[1] = deepcopy(cells[0])
            else:
                row['cells'][0]['bees'] = 0
            with self.subTest(kind=kind), self.assertRaises(ValueError):
                self.check(data)

    def test_version_height_and_exact_integer(self):
        for spec, feet, low, high in ((self.forge, 254, 0, 255), (self.ref, 318, -64, 319)):
            data = readback(spec, 1)
            center, cells = (data['candidates'][0][field] for field in ('center', 'cells'))
            center['pos'][1] = feet
            cells[0]['pos'][1], cells[1]['pos'][1] = low, high
            self.assertEqual(self.check(data, spec)['status'], 'ANCHOR_READY')
            for bad in (feet+1, low-1, True, 70.0):
                center['pos'][1] = bad
                with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, 'feet Y'):
                    self.check(data, spec)

    def test_wrong_frame_seed_phase_role_and_schema_rejected(self):
        row = readback(self.ref, 1)
        for key, value in (
            ('schema', 'rb-open-world-loose-bee-ring-terrain/v1'), ('frame_sha256', '0' * 64),
            ('band', 'M'), ('seed', int(self.ref['seed'])), ('seed', str(int(float(self.ref['seed'])))),
            ('seed_index', 4.0), ('side', 'forge'), ('source', C.SOURCE['forge']), ('run_id', str(UUID(int=11))),
        ):
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.check(row | {key: value}, self.ref)
        duplicate = C.canonical(row).replace(b'"seed_index": 4,', b'"seed_index": 3, "seed_index": 4,')
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
            C.check_terrain(duplicate, self.ref, RID)

    def test_both_common_archive_replays_and_source_uri(self):
        for spec, qualifying in ((self.forge, 1), (self.ref, None)):
            rec, blobs = self.envelope(spec, qualifying)
            result = self.replay(spec, rec, blobs)
            self.assertEqual(result['status'], 'ANCHOR_READY' if qualifying else 'UNAVAILABLE')
            self.assertEqual(result['source_sha256'], C.sha(blobs['terrain-source.json']))
            self.assertEqual(result['probe_sha256'], PROBE)

    def test_wrong_source_boundaries_and_bad_host_path(self):
        for spec, label, key, bad_value in ((self.forge, 'before', 'loaded_chunks', 1),
                 (self.forge, 'after', 'loaded_chunks', 52), (self.forge, 'after', 'populated_chunks', 1),
                 (self.ref, 'after', 'chunk_holders', 1), (self.ref, 'before', 'initialized', 0)):
            rec, blobs = self.envelope(spec, 1)
            src = C.decode(blobs['terrain-source.json'], 8192, 'fixture')
            src[label][key] = bad_value
            blobs['terrain-source.json'] = C.canonical(src)
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'boundary'):
                self.replay(spec, rec, blobs)
        rec, blobs = self.envelope(self.ref, 1)
        src = C.decode(blobs['terrain-source.json'], 8192, 'fixture')
        blobs['terrain-source.json'] = C.canonical(src | dict(rb_code_source='classes/java/main/'))
        with self.assertRaisesRegex(ValueError, 'exploded RB code source'):
            self.replay(self.ref, rec, blobs)

    def test_markers_bind_source_raw_bytes_and_split_order(self):
        rec, blobs = self.envelope(self.forge, 1)
        first, _, last = blobs['jvm.log'].splitlines()
        for editorial in (first + b'\n' + first + b'\n' + last, last + b'\n' + first, first,
                          first.replace(b' -2960', b' -2961') + b'\n' + last):
            with self.subTest(editorial=editorial[:20]), self.assertRaisesRegex(ValueError, 'marker'):
                self.replay(self.forge, rec, blobs | {'jvm.log': editorial})
        with self.assertRaisesRegex(ValueError, 'marker'):
            self.replay(self.forge, rec, blobs | {'terrain-source.json': blobs['terrain-source.json'] + b'\n'})

    def test_require_pins_ledger_pid_and_zero_exit(self):
        rec, blobs = self.envelope(self.ref, 1)
        for patch_rec in (dict(child_pid=None), dict(child_pid=False), dict(child_exit_confirmed=False), dict(jvm_exit=1),
                          dict(jvm_exit=False), dict(status='UNAVAILABLE')):
            with self.subTest(patch=patch_rec), self.assertRaises(ValueError):
                self.replay(self.ref, rec | patch_rec, blobs)
        with self.assertRaisesRegex(ValueError, 'fixed input/probe'):
            self.replay(self.ref, rec, blobs, 'b' * 64)
        raw = C.canonical(rec | dict(files={name: C.sha(raw) for name, raw in blobs.items()}))
        with self.assertRaisesRegex(ValueError, 'archived file bytes'):
            C.replay(self.frame, self.ref, raw, lambda name, _: blobs[name] + b'\n', PROBE)
        with self.assertRaisesRegex(ValueError, 'complete archive'):
            self.replay(self.ref, rec, {k: v for k, v in blobs.items() if k != 'platform-receipt.json'})

    def test_failed_not_reinterpreted_as_exhausted(self):
        rec, _ = self.envelope(self.forge, 1)
        failure = dict(child_pid=None, child_exit_confirmed=False, jvm_exit=None, error='launch could not start', status='FAILED')
        result = self.replay(self.forge, rec | failure, {})
        self.assertEqual(result['status'], 'FAILED')
        self.assertNotIn('candidate_count', result)
        with self.assertRaisesRegex(ValueError, 'complete archive'):
            self.replay(self.forge, rec | failure | dict(status='UNAVAILABLE'), {})

    def test_pinset_binds_original_bytes(self):
        pins = dict(schema=C.PINSET_SCHEMA, frame_sha256=C.FRAME_SHA, base_protocol_sha256=C.BASE_PROTOCOL_SHA,
                    probes_sha256={'forge': 'a'*64, 'reference': 'b'*64})
        raw = C.canonical(pins)
        with patch.object(C, 'read_file', return_value=raw):
            self.assertEqual(C.read_pinset(Path('unused'), C.sha(raw)), pins['probes_sha256'])
            with self.assertRaisesRegex(ValueError, 'pinset bytes'):
                C.read_pinset(Path('unused'), C.sha(raw + b'\n'))


class PromotionCases(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.frame = C.read_frame()
        cls.schedule = C.schedule(cls.frame)

    def matrix(self, statuses):
        return [C.lane_ref(r) | dict(status=statuses.get(r['lane_id'], 'UNAVAILABLE'), run_id=str(UUID(int=i)))
                for i, r in enumerate(self.schedule, 1)]

    def test_first_paired_seed_per_band_and_fixed_side_order(self):
        statuses = {f's{i:02d}-{band}-{side}': 'ANCHOR_READY' for band, i in (('n', 2), ('n', 4), ('m', 3)) for side in C.SIDES}
        statuses |= {'s01-n-forge': 'ANCHOR_READY', 's01-f-forge': 'ANCHOR_READY', 's02-f-reference': 'ANCHOR_READY'}
        result = C.aggregate(self.frame, self.matrix(statuses))
        self.assertEqual(result['status'], 'FRAME_COMPLETE_TERRAIN_PAIRS_NOT_OBSERVED')
        self.assertEqual(len(result['pairs']), 12)
        self.assertEqual([(s['band'], s['seed_index'], s['side_order']) for s in result['terrain_promotion_only']],
                         [('N', 2, ('reference', 'forge')), ('M', 3, ('forge', 'reference'))])
        self.assertFalse(result['run_authorized'])

    def test_no_promotion_when_any_lane_missing_failed_rejected(self):
        for bad in ('NOT_RUN', 'FAILED', 'REJECTED'):
            rows = self.matrix({'s01-n-forge': 'ANCHOR_READY', 's01-n-reference': 'ANCHOR_READY', 's04-f-forge': bad})
            result = C.aggregate(self.frame, rows)
            self.assertEqual(result['status'], 'FRAME_INCOMPLETE_NO_PROMOTION')
            self.assertEqual(result['terrain_promotion_only'], [])
            self.assertEqual(result['lane_counts'][bad], 1)
            self.assertEqual(result['pairs'][0]['status'], 'PAIR_TERRAIN_READY_NOT_OBSERVED')

    def test_archive_driver_reports_absent_distinct_from_reserved_or_unreadable(self):
        root = Path('fixture-only')

        def exists(path):
            if path.name == 's01-n-forge':
                return object()
            if path.name == 's01-n-reference':
                raise PermissionError('unreadable lane')
            raise FileNotFoundError(path)

        with patch.object(C, 'plain'), patch.object(Path, 'lstat', autospec=True, side_effect=exists), \
             patch.object(C, 'archive_replay', side_effect=FileNotFoundError('reserved directory without receipt')):
            result = C.matrix(self.frame, root, {})
        self.assertEqual(result['lane_counts'], {'NOT_RUN': 22, 'REJECTED': 2})
        self.assertEqual(result['terrain_promotion_only'], [])

    def test_true_complete_no_pair_and_strict_order(self):
        rows = self.matrix({'s01-n-forge': 'ANCHOR_READY', 's02-n-reference': 'ANCHOR_READY'})
        result = C.aggregate(self.frame, rows)
        self.assertEqual(result['status'], 'FRAME_COMPLETE_NO_PAIR')
        self.assertEqual(result['terrain_promotion_only'], [])
        with self.assertRaisesRegex(ValueError, 'schedule order'):
            C.aggregate(self.frame, list(reversed(rows)))

    def test_reused_run_id_blocks_even_successful_lanes(self):
        rows = self.matrix({'s01-n-forge': 'ANCHOR_READY', 's01-n-reference': 'ANCHOR_READY'})
        rows[-1]['run_id'] = rows[0]['run_id']
        result = C.aggregate(self.frame, rows)
        self.assertEqual(result['lane_counts']['REJECTED'], 2)
        self.assertEqual(result['terrain_promotion_only'], [])


if __name__ == '__main__':
    unittest.main()
