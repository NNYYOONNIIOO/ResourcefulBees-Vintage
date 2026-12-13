"""Offline-only selection/host isolation checks. Synthetic bytes are not terrain receipts."""

import argparse
from io import BytesIO
import unittest
from zipfile import ZipFile

import build
import ring_runner as r

FRAME = r.RING['parse_frame'](r.frame_bytes())
RUN = 'e158ebd9-7b83-4c53-903f-3fdc0141678d'


def one_candidate():
    request = r.RING['grid'](FRAME)['candidates'][0]
    x, z = request['center_xz']
    return dict(schema=r.RING['TERRAIN_SCHEMA'], side='forge', source=r.REF['SCOUT_SOURCE']['forge'],
                frame_sha256=r.FRAME_SHA, protocol_sha256=r.REF['PROTOCOL_SHA'], world_seed=r.REF['SEED'],
                artifacts=dict(rb='1' * 64, forge=r.REF['FORGE_SHA'], ffd=r.F['FFD_SHA']),
                candidates=[dict(center=dict(pos=[x, 64, z], biome='minecraft:plains', standing='dry_clear'),
                                 cells=[dict(pos=[x, 63, z], biome='minecraft:plains')
                                        for x, z in request['columns_xz']])])


def evidence(terrain=None, chunks=53):
    terrain = one_candidate() if terrain is None else terrain
    pins = r.adapter()['PINS'] | terrain['artifacts'] | {'probe': '2' * 64}
    raw = r.REF['encode'](terrain)
    log = (f'RB12_BLIND_TERRAIN BEGIN {RUN} {pins["protocol"]} {pins["rb"]} {pins["probe"]}\n'
           f'RB12_BLIND_TERRAIN COMPLETE {RUN} {r.REF["sha"](raw)} 1 {chunks}\n').encode()
    return raw, log, RUN, pins


class AdapterTests(unittest.TestCase):
    def test_new_selector_is_a_narrow_variant_and_rejects_source_drift(self):
        raw = build.BLIND_SOURCE.read_bytes()
        changed = build.selector(raw)
        self.assertIn('RingFrame.centers()', changed)
        self.assertIn('"frame_sha256", RingFrame.SHA', changed)
        self.assertNotIn('lattice()', changed)
        self.assertIn('if (center.dryClear && PLAINS.equals(center.biome) && plains >= 39) break;', changed)
        with self.assertRaisesRegex(ValueError, 'source differs'):
            build.selector(raw + b'\n')

    def test_native_transform_retains_provider_guard_and_fails_closed_on_source_drift(self):
        raw = build.NATIVE_SOURCE.read_bytes()
        modified = build.native_surface(raw)
        self.assertIn('chunk(x, z, true)', modified)
        self.assertIn('chunk(x, z, false)', modified)
        self.assertIn('(cx & 1) == (cz & 1)', modified)
        self.assertIn('RingFrame.includes(x, z, center)', modified)
        self.assertIn('requested.size() <= RingFrame.chunkLimit()', modified)
        self.assertIn('provider.getLoadedChunk(cx, cz) == result && !result.isTerrainPopulated()', modified)
        self.assertNotIn('<= 23', modified)
        self.assertNotIn('<= 645', modified)
        with self.assertRaisesRegex(ValueError, 'source differs'):
            build.native_surface(raw + b'\n')

    def test_full_grid_counts_and_first_failure_of_legacy_geometry(self):
        rows = r.RING['grid'](FRAME)['candidates']
        self.assertEqual(rows[0]['center_xz'], [0, -320])
        self.assertEqual(rows[0]['columns_xz'][0], [-48, -432])
        self.assertEqual(len(rows), 40)
        self.assertEqual(sum(len(row['columns_xz']) for row in rows), 2080)
        centers = {tuple(row['center_xz']) for row in rows}
        columns = {tuple(cell) for row in rows for cell in row['columns_xz']}
        self.assertEqual((len(centers), len(columns), len(centers | columns)), (40, 628, 668))
        self.assertFalse(centers & columns)
        self.assertEqual(max(max(abs(x >> 4), abs(z >> 4)) for x, z in columns), 27)
        self.assertGreater(668, 645)  # the legacy unique-chunk cap could also fail before exhaustion

    def test_reused_run_preflight_launch_and_audit_leave_the_base_module_unchanged(self):
        scope = r.adapter()
        for name in ('run', 'preflight', 'launch', 'audit_world', 'outputs'):
            self.assertIs(scope[name].__globals__, scope)
            self.assertEqual(scope[name].__code__.co_code, r.BASE[name].__code__.co_code)
        self.assertEqual(scope['PINS'], r.BASE['PINS'] | {'frame': r.FRAME_SHA})
        self.assertNotEqual(r.BASE['RECEIPT_SCHEMA'], scope['RECEIPT_SCHEMA'])
        self.assertNotIn('frame', r.BASE['main'].__globals__['PINS'])
        self.assertIs(r.BASE['main'].__globals__['capture'], r.BASE['capture'])

    def test_markers_bind_raw_frame_artifacts_and_chunk_count(self):
        picked, regions = r.capture(*evidence())
        self.assertEqual(picked['anchor'], [0, 64, -320])
        self.assertEqual((picked['candidate_count'], picked['column_count']), (1, 52))
        self.assertTrue(regions)
        raw, log, run, pins = evidence()
        for kwargs in ({'frame': '0' * 64}, {'rb': '3' * 64}):
            with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                r.capture(raw, log, run, pins | kwargs)
        with self.assertRaisesRegex(ValueError, 'native footprint'):
            r.capture(*evidence(chunks=52))
        with self.assertRaisesRegex(ValueError, 'markers'):
            r.capture(raw, log + log, run, pins)

    def test_new_receipt_namespace_and_legacy_terrain_are_not_interchangeable(self):
        with self.assertRaises(argparse.ArgumentTypeError):
            r.receipt_name('open-world-forge-plains-loose-terrain-01.json')
        name = 'open-world-forge-plains-loose-terrain-ring320-01.json'
        self.assertEqual(r.receipt_name(name), name)
        raw, _, _, _ = evidence()
        with self.assertRaises(ValueError):
            r.REF['select_anchor'](raw, 'forge')
        old = one_candidate()
        old.pop('frame_sha256')
        old['schema'] = r.REF['TERRAIN']
        with self.assertRaises(ValueError):
            r.capture(*evidence(old))

    def test_ring_requests_cannot_supply_a_population_neighbour(self):
        rows = r.RING['grid'](FRAME)['candidates']
        chunks = {(x >> 4, z >> 4) for row in rows for x, z in [row['center_xz'], *row['columns_xz']]}
        self.assertEqual(len(rows), 40)
        self.assertEqual(len(rows[0]['columns_xz']), 52)
        self.assertFalse(any((x + dx, z + dz) in chunks for x, z in chunks for dx, dz in ((0, 1), (1, 0))))

    def test_jar_record_order_does_not_change_bytes(self):
        raw = build.pack({'b': b'B', 'a': b'A'})
        self.assertEqual(raw, build.pack({'a': b'A', 'b': b'B'}))
        with ZipFile(BytesIO(raw)) as jar:
            self.assertEqual(jar.namelist(), ['a', 'b'])


if __name__ == '__main__':
    unittest.main()
