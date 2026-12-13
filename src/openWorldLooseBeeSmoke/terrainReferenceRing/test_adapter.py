"""Synthetic contract fixtures only. No game, slot, or fake receipt files."""

from io import BytesIO
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import pair
import run_ring as ring

V, F = ring.V, ring.V['F']
ID = '12345678-1234-4234-8234-123456789abc'
REF_ID = '22345678-1234-4234-8234-123456789abc'
F_PLAN_ID = '32345678-1234-4234-8234-123456789abc'
R_PLAN_ID = '42345678-1234-4234-8234-123456789abc'
RB = '1' * 64


def terrain(side, at, count=None):
    rows = ring.RING['grid'](ring.frame()[1])['candidates']
    y = 64 if side == 'forge' else 70
    artifacts = V['PINS26'] if side == 'reference' else dict(rb=RB, forge=V['FORGE_SHA'], ffd=F['FFD_SHA'])
    candidates = []
    for i, request in enumerate(rows[:count if count is not None else at], 1):
        center = dict(pos=[request['center_xz'][0], y, request['center_xz'][1]], standing='dry_clear',
                      biome=V['PLAINS'] if i == at else 'minecraft:forest')
        cells = [dict(pos=[x, y - 1, z], biome=V['PLAINS'] if n <= 39 else 'minecraft:forest')
                 for n, (x, z) in enumerate(request['columns_xz'], 1)]
        candidates.append(dict(center=center, cells=cells))
    return V['encode'](dict(schema=ring.RING['TERRAIN_SCHEMA'], side=side, source=V['SCOUT_SOURCE'][side],
                            frame_sha256=ring.FRAME_SHA, protocol_sha256=V['PROTOCOL_SHA'], world_seed=V['SEED'],
                            artifacts=artifacts, candidates=candidates))


def lane(side, at, run_id):
    raw = terrain(side, at)
    return dict(selection=ring.RING['check_terrain'](raw, side, ring.frame()[1]), scout_run_id=run_id,
                receipt_sha256='f' * 64, scout_probe_sha256=pair.FORGE_PROBE_SHA if side == 'forge' else ring.PROBE_SHA)


def report():
    live = ring.ORIGINAL
    P = live['P']
    build = P['default_build'](live['BASELINE'])
    paths = [build / sub for sub in ('classes/java/main', 'resources/main')]
    paths += [build / P[live['KEYS'][k]] for k in ('patched', 'neoforge', 'olympus')]
    return dict(verified={'client_classpath_paths': list(map(str, paths))},
                required_pins={'fixed_jars_sha256': {P[live['KEYS'][k]]: v for k, v in V['PINS26'].items()}})


def mock_capture(terrain_bytes, preflight):
    original = ring.ORIGINAL
    selection = ring.check_terrain(terrain_bytes)
    count, status, digest = (selection[key] for key in ('candidate_count', 'status', 'terrain_sha256'))
    loaded = {k: V['PINS26'][k] for k in ('neoforge', 'patched', 'olympus')}
    mods = {k: version for k, version in V['MODS26'].items() if k != 'rb26_open_world_loose_bee_smoke'}
    source = dict(schema=original['SOURCE_SCHEMA'], run_id=ID, world=f'rb26-loose-terrain-{ID}', seed=V['SEED'],
                  dimension='minecraft:overworld', preset='normal', phase='pre_initialization_noise_column',
                  protocol_sha256=V['PROTOCOL_SHA'], status=status, candidate_count=count, terrain_sha256=digest,
                  before=original['BOUNDARY'], after=original['BOUNDARY'], active_mods=mods | {original['MOD']: '1.0.0'},
                  loaded_sha256=loaded | {'probe': ring.PROBE_SHA}, code_sources=ring.adapter()['fixed_sources'](preflight))
    logs = f'RB26_BLIND_TERRAIN BEGIN {ID} {ring.PROBE_SHA}\nRB26_BLIND_TERRAIN COMPLETE {ID} {digest} {status} {count}\n'
    return {'terrain.json': terrain_bytes, 'terrain-source.json': V['encode'](source), 'client.log': logs.encode()}


class AdapterCases(unittest.TestCase):
    def test_frozen_native_slot_and_provenance_hooks(self):
        scope = ring.adapter()
        for key in ('run', 'stage', 'launch_inputs', 'archive', 'child_pid', 'verify'):
            self.assertEqual(scope[key].__code__.co_code, ring.ORIGINAL[key].__code__.co_code)
            self.assertIs(scope[key].__globals__, scope)
        self.assertEqual(ring.ORIGINAL['NAME'], 'rb26-open-world-loose-bee-terrain.jar')
        self.assertNotEqual(ring.ORIGINAL['RECEIPT_SCHEMA'], scope['RECEIPT_SCHEMA'])
        self.assertIs(ring.ORIGINAL['V']['select_anchor'], ring.ORIGINAL['main'].__globals__['V']['select_anchor'])

    def test_capture_binds_markers_and_runtime_to_raw_ring_and_fixed_probe(self):
        preflight = report()
        raw = terrain('reference', 4)
        blobs = mock_capture(raw, preflight)
        capture = ring.adapter()['validate_capture']
        self.assertEqual(capture(blobs, ID, ring.PROBE_SHA, preflight), ring.check_terrain(raw))
        with self.assertRaisesRegex(ValueError, 'fixed outer-ring probe'):
            capture(blobs, ID, ring.BASE_PROBE_SHA, preflight)
        for change in ('terrain', 'log', 'holders'):
            edited = blobs.copy()
            if change == 'terrain':
                edited['terrain.json'] += b'\n'
            elif change == 'log':
                edited['client.log'] += blobs['client.log']
            else:
                src = json.loads(edited['terrain-source.json'])
                src['after']['chunk_holders'] = 1
                edited['terrain-source.json'] = V['encode'](src)
            with self.subTest(change=change), self.assertRaises(ValueError):
                capture(edited, ID, ring.PROBE_SHA, preflight)

    def test_short_nonqualifying_prefix_and_legacy_incompatible(self):
        result = ring.check_terrain(terrain('reference', None))
        self.assertEqual((result['status'], result['candidate_count'], result['column_count']), ('UNAVAILABLE', 40, 2080))
        with self.assertRaisesRegex(ValueError, 'Partial'):
            ring.check_terrain(terrain('reference', None, 39))
        with self.assertRaises(ValueError):
            V['select_anchor'](terrain('reference', 1), 'reference')
        with self.assertRaises(ValueError):
            ring.check_terrain(terrain('reference', 4, 5))
        with self.assertRaises(ValueError):
            ring.jar_metadata(BytesIO(ring.pack({ring.FRAME_RESOURCE: ring.frame()[0]})))

    def test_fixed_requests_and_bad_role_or_frame(self):
        raw = terrain('reference', 1)
        good = json.loads(raw)
        self.assertEqual(good['candidates'][0]['cells'][0]['pos'][::2], [-48, -432])
        self.assertEqual(ring.check_terrain(raw)['anchor'], [0, 70, -320])
        for key, bad in (('frame_sha256', '0' * 64), ('side', 'forge'), ('schema', V['TERRAIN'])):
            with self.subTest(key=key), self.assertRaises(ValueError):
                ring.check_terrain(V['encode'](good | {key: bad}))


class PairCases(unittest.TestCase):
    def setUp(self):
        self.forge = lane('forge', 25, ID)
        self.reference = lane('reference', 4, REF_ID)
        self.pair = pair.terrain_pair(self.forge, self.reference)
        self.fp = dict(schema=F['PLAN'], run_id=F_PLAN_ID, world='forge-ring-human',
                       anchor=self.forge['selection']['anchor'], survey=self.forge['selection']['survey'],
                       port_sha256=RB, probe_sha256='e' * 64)
        self.rp = dict(schema=pair.REFERENCE_PLAN, run_id=R_PLAN_ID, world='reference-ring-human',
                       anchor=self.reference['selection']['anchor'], survey=self.reference['selection']['survey'],
                       protocol_sha256=V['PROTOCOL_SHA'], frame_sha256=ring.FRAME_SHA,
                       scout_sha256=self.reference['selection']['terrain_sha256'], probe_sha256='d' * 64)

    def plans(self, fp=None, rp=None, p=None):
        return pair.checked_plans(p or self.pair, V['encode'](fp or self.fp), V['encode'](rp or self.rp))

    def test_two_independent_anchors_and_blocked_launch(self):
        self.assertEqual(self.plans(), (self.fp, self.rp))
        self.assertNotEqual(self.fp['anchor'], self.rp['anchor'])
        with patch.dict(pair.NAV, checked_jar=lambda _, pin, __: {'sha256': pin}, probe_shape=lambda *a: None):
            result = pair.binding(self.pair, V['encode'](self.fp), V['encode'](self.rp), Path('port.jar'), Path('probe.jar'))
        self.assertEqual(result['status'], 'PAIR_PLAN_BINDINGS_VALID_NOT_RUNNABLE')
        self.assertFalse(result['reference']['window_probe_verified'])
        self.assertEqual(result['input_mode_intent'], 'human-visible')
        self.assertTrue(result['fresh_saves_required'])
        self.assertEqual(result['window'], V['check_protocol']()['window'])
        self.assertEqual(result['wall_budget_seconds'], V['check_protocol']()['wall_budget_seconds'])

    def test_exhaustion_not_plan_ready(self):
        result = pair.terrain_pair(self.forge, lane('reference', None, REF_ID))
        self.assertEqual((result['status'], result['unavailable_lanes']), (pair.UNAVAILABLE, ['reference']))
        with self.assertRaisesRegex(ValueError, 'No pair'):
            self.plans(p=result)

    def test_tampered_frames_pins_anchors_lineage_and_save_reuse_rejected(self):
        cases = [({'port_sha256': '4' * 64}, {}), ({}, {'schema': V['PLAN26']}), ({}, {'frame_sha256': '0' * 64}),
                 ({}, {'anchor': self.fp['anchor']}), ({}, {'survey': {'cells': 52, 'focal_cells': 40}}),
                 ({}, {'scout_sha256': '0' * 64}), ({}, {'run_id': F_PLAN_ID}), ({}, {'run_id': REF_ID}),
                 ({}, {'world': self.fp['world'].upper()}), ({}, {'world': 'rb26-loose-terrain-' + REF_ID})]
        for forge, reference in cases:
            with self.subTest(forge=forge, reference=reference), self.assertRaises(ValueError):
                self.plans(self.fp | forge, self.rp | reference)
        with self.assertRaises(ValueError):
            pair.terrain_pair(self.forge, self.reference | {'scout_run_id': ID})


if __name__ == '__main__':
    unittest.main()
