"""In-memory terrain shape fixtures. These rows contain no measured results."""

from copy import deepcopy
import unittest

import outer_ring as ring

FRAME = ring.parse_frame(ring.FRAME_PATH.read_bytes())
PLAINS, FOREST = 'minecraft:plains', 'minecraft:forest'


def candidate(index, plains=0, *, center_biome=PLAINS, standing='dry_clear'):
    x, z = FRAME['centers_xz'][index]
    return dict(center=dict(pos=[x, 64, z], biome=center_biome, standing=standing),
                cells=[dict(pos=[cx, 64, cz], biome=PLAINS if i < plains else FOREST)
                       for i, (cx, cz) in enumerate(ring.columns(FRAME, [x, z]))])


def terrain(side, rows):
    artifacts = (dict(rb='1' * 64, forge=ring.REF['FORGE_SHA'], ffd=ring.FORGE['FFD_SHA'])
                 if side == 'forge' else dict(ring.REF['PINS26']))
    return dict(schema=ring.TERRAIN_SCHEMA, side=side, source=ring.REF['SCOUT_SOURCE'][side],
                protocol_sha256=ring.REF['PROTOCOL_SHA'], frame_sha256=ring.FRAME_SHA,
                world_seed=1313166164, artifacts=artifacts, candidates=rows)


def encode(row):
    return ring.REF['encode'](row)


def check(row):
    return ring.check_terrain(encode(row), row['side'], FRAME)


class OuterRing(unittest.TestCase):
    def test_ring_has_40_ordered_distinct_centers_excluding_legacy_square(self):
        points = {(x, z) for x in range(-320, 321, 64) for z in (-320, 320)}
        points |= {(x, z) for z in range(-256, 257, 64) for x in (-320, 320)}
        expected = sorted(points, key=lambda point: (point[0] ** 2 + point[1] ** 2, point[1], point[0]))
        self.assertEqual(list(map(tuple, FRAME['centers_xz'])), expected)
        self.assertEqual(len(expected), 40)
        self.assertTrue(points.isdisjoint(ring.REF['CANDIDATES']))
        self.assertEqual(FRAME['world_seed'], ring.REF['SEED'])
        self.assertEqual(FRAME['base_protocol_sha256'], ring.REF['PROTOCOL_SHA'])

    def test_grid_has_full_ordered_columns_with_no_probe_results(self):
        result = ring.grid(FRAME)
        self.assertEqual(result['status'], 'GRID_COORDINATES_NOT_SURVEYED')
        self.assertEqual(result['frame_sha256'], ring.FRAME_SHA)
        rows = result['candidates']
        self.assertEqual(sum(len(row['columns_xz']) for row in rows), 2080)
        offsets = range(-112, 113, 32)
        for index, (row, (x, z)) in enumerate(zip(rows, FRAME['centers_xz'], strict=True), start=1):
            expected = [[x + dx, z + dz] for dz in offsets for dx in offsets if dx ** 2 + dz ** 2 <= 128 ** 2]
            self.assertEqual(row, dict(index=index, center_xz=[x, z], columns_xz=expected))
            self.assertEqual(len(expected), 52)

    def test_reject_even_nonsemantic_edits_to_pinned_frame(self):
        with self.assertRaisesRegex(ValueError, 'frozen outer-ring input bytes changed'):
            ring.parse_frame(ring.FRAME_PATH.read_bytes() + b'\n')

    def test_first_eligible_uses_all_three_filters_and_exact_minimum(self):
        for side in ring.REF['SCOUT_SOURCE']:
            with self.subTest(side=side):
                rows = [candidate(0, 38), candidate(1, 52, standing='unsafe'),
                        candidate(2, 52, center_biome=FOREST), candidate(3, 39)]
                raw = terrain(side, rows)
                outcome = check(raw)
                self.assertEqual(outcome['status'], 'ANCHOR_READY')
                self.assertEqual(outcome['anchor'], rows[-1]['center']['pos'])
                self.assertEqual(outcome['terrain_sha256'], ring.sha(encode(raw)))
                self.assertEqual(outcome['survey'], {'cells': 52, 'focal_cells': 39})
                self.assertEqual((outcome['candidate_count'], outcome['column_count']), (4, 208))
                self.assertNotIn('data', outcome)

    def test_full_exhaustion_has_no_anchor_or_sample(self):
        outcome = check(terrain('reference', [candidate(i) for i in range(40)]))
        self.assertEqual(outcome['status'], 'UNAVAILABLE')
        self.assertEqual((outcome['candidate_count'], outcome['column_count']), (40, 2080))
        self.assertTrue({'anchor', 'survey', 'data', 'arrivals'}.isdisjoint(outcome))

    def test_partial_unsuccessful_prefix_rejects(self):
        with self.assertRaisesRegex(ValueError, 'not ring exhaustion'):
            check(terrain('reference', [candidate(i) for i in range(39)]))

    def test_skipped_and_reordered_centers_reject(self):
        for indices in ((1,), (0, 2), (1, 0)):
            with self.subTest(indices=indices), self.assertRaisesRegex(ValueError, 'Skipped or reordered ring candidate'):
                check(terrain('forge', [candidate(i) for i in indices]))

    def test_missing_duplicated_and_reordered_columns_reject(self):
        for corruption in ('missing', 'duplicate', 'swapped'):
            with self.subTest(corruption=corruption):
                row = candidate(0, 52)
                cells = row['cells']
                if corruption == 'missing':
                    cells.pop()
                elif corruption == 'duplicate':
                    cells[0] = cells[1]
                else:
                    cells[0], cells[1] = cells[1], cells[0]
                with self.assertRaisesRegex(ValueError, r'Incomplete circular|reordered ring column'):
                    check(terrain('reference', [row]))

    def test_trace_must_end_at_first_qualifying_center(self):
        with self.assertRaisesRegex(ValueError, 'beyond the first qualifying'):
            check(terrain('forge', [candidate(0, 39), candidate(1, 52)]))

    def test_wrong_side_source_seed_frame_and_artifact_pins_reject(self):
        pinned = terrain('reference', [candidate(0, 52)])
        for key, wrong in (('side', 'forge'), ('source', 'synthetic'), ('world_seed', 1313166165),
                           ('protocol_sha256', '0' * 64), ('frame_sha256', '0' * 64),
                           ('artifacts', pinned['artifacts'] | {'rb': '0' * 64})):
            with self.subTest(key=key), self.assertRaises(ValueError):
                ring.check_terrain(encode(pinned | {key: wrong}), 'reference', FRAME)
        forge = terrain('forge', [candidate(0, 52)])
        for key in ('forge', 'ffd', 'rb'):
            with self.subTest(artifact=key), self.assertRaises(ValueError):
                check(forge | {'artifacts': forge['artifacts'] | {key: 'bad'}})

    def test_terrain_contract_rejects_target_fields(self):
        for section in ('center', 'column'):
            with self.subTest(section=section), self.assertRaisesRegex(ValueError, 'unexpected fields'):
                row = candidate(0, 52)
                target = row['center'] if section == 'center' else row['cells'][0]
                target['bee_count'] = 0
                check(terrain('forge', [row]))

    def test_base_and_ring_schemas_cannot_be_substituted(self):
        raw = terrain('reference', [candidate(0, 52)])
        with self.assertRaises(ValueError):
            ring.REF['select_anchor'](encode(raw), 'reference')
        base = deepcopy(raw)
        del base['frame_sha256']
        base['schema'] = ring.REF['TERRAIN']
        with self.assertRaisesRegex(ValueError, 'Skipped or reordered blind candidate'):
            ring.REF['select_anchor'](encode(base), 'reference')
        with self.assertRaisesRegex(ValueError, 'unexpected fields'):
            check(base)


if __name__ == '__main__':
    unittest.main()
