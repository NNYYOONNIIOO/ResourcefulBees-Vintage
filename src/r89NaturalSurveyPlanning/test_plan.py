"""Procedural synthetic fixtures only. No game files, native processes or temp directories."""

from collections import Counter
from itertools import combinations
from pathlib import Path
import subprocess
import sys
import unittest

import plan as p


DIR = Path(__file__).resolve().parent
DESIGN_SHA = '2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1'
SEEDS = ('2055415904035814620', '-670865867138967629', '-7316652220469984498', '-819514830983123085')
OTHER = 'minecraft:forest'


def column(xz, biome=OTHER, y=63):
    x, z = xz
    return {'pos': [x, y, z], 'biome': biome}


def fake_screen(cohort, lane, plains=()):
    return p.encode(p.identity(lane, 'screen-projection') | {
        'columns': [column(xz, p.PLAINS if xz in plains else OTHER) for xz in cohort['screen_xz']],
    })


def fake_exact(lane, request, cache, specs):
    """specs enumerate (total Plains, center biome, center dry) for an exact prefix."""
    seen = dict(cache)
    rows = []
    for candidate, (hits, center_biome, dry) in zip(request['finalists'], specs):
        x, z = candidate['center_xz']
        cells = []
        rest = hits - sum(seen.get(pt, (None, None))[1] == p.PLAINS for pt in candidate['surface_xz'])
        for pt in candidate['surface_xz']:
            if pt not in seen:
                seen[pt] = (63, p.PLAINS if rest > 0 else OTHER)
                rest -= int(rest > 0)
            y, biome = seen[pt]
            cells.append(column(pt, biome, y))
        if rest != 0:
            raise AssertionError('Synthetic fixture cannot set that total without changing earlier evidence')
        rows.append({'feet': [x, 64, z], 'standing': 'dry_clear' if dry else 'unsafe',
                     'biome': center_biome, 'cells': cells})
    return p.identity(lane, 'exact-projection') | {'shortlist_sha256': p.sha(p.encode(request)), 'candidates': rows}


class SurveyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.plan = p.frozen_design(DESIGN_SHA)
        cls.lanes = cls.plan['lanes_in_order']
        cls.cohort = cls.plan['cohorts'][0]
        cls.lane = cls.lanes[0]
        cls.screen = fake_screen(cls.cohort, cls.lane)
        cls.request, cls.cache = p.shortlist(cls.cohort, cls.lane, cls.screen)

    def test_design_pins_and_seed_pair_order(self):
        self.assertEqual(p.sha(p.encode(p.design())), DESIGN_SHA)
        with self.assertRaisesRegex(p.SurveyError, 'frozen'):
            p.frozen_design('f' * 64)
        self.assertEqual(tuple(c['world_seed'] for c in self.plan['cohorts']), SEEDS)
        self.assertEqual([row['lane'] for row in self.lanes], [
            's01-forge', 's01-reference', 's02-reference', 's02-forge',
            's03-forge', 's03-reference', 's04-reference', 's04-forge',
        ])
        for i, seed in enumerate(SEEDS):
            self.assertEqual({lane['world_seed'] for lane in self.lanes[2*i:2*i+2]}, {seed})
            self.assertNotIn(seed, ('-4643745385026951088', '1496651921087552050'))
        forge = self.plan['platforms']['forge']
        self.assertEqual((forge['ffd'], forge['ffd_curse_file']), ('1.7.1', 9983436))
        self.assertEqual(forge['fixed_sha256']['ffd'], '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')

    def test_geometry_preserves_observer_and_forge_limits(self):
        canonical = [(-112 + 32*i, -112 + 32*j) for j in range(8) for i in range(8)
                     if (-112 + 32*i)**2 + (-112 + 32*j)**2 <= 128**2]
        self.assertEqual(p.OFFSETS, tuple(canonical))
        self.assertEqual(len(canonical), 52)
        for cohort in self.plan['cohorts']:
            tiles = cohort['tiles']
            self.assertEqual(Counter((tile['band'], tile['quadrant']) for tile in tiles),
                             {(b, q): 2 for b in range(1, 4) for q in range(1, 5)})
            self.assertTrue(all(p.chebyshev(a['origin_xz'], b['origin_xz']) >= 384 for a, b in combinations(tiles, 2)))
            all_coords, screen = set(), set()
            for tile in tiles:
                self.assertEqual(len(tile['proposals_xz']), 9)
                lo, hi = p.BANDS[tile['band'] - 1]
                sx, sz = p.QUADRANTS[tile['quadrant'] - 1]
                origin = tile['origin_xz']
                self.assertTrue(lo <= max(map(abs, origin)) < hi)
                self.assertTrue(origin[0] * sx > 0 and origin[1] * sz > 0)
                this_tile, this_coarse = set(), set()
                for center in tile['proposals_xz']:
                    self.assertTrue(all(v % 64 == 0 and abs(v) <= 1536 for v in center))
                    self.assertTrue(384 <= max(map(abs, center)) <= 1536)
                    surface = {(center[0] + x, center[1] + z) for x, z in canonical}
                    proxy = {(x, z) for x, z in surface if x % 64 == 16 and z % 64 == 16}
                    self.assertEqual(set(p.coarse(center)), proxy)
                    self.assertEqual(len(proxy), 13)
                    this_tile.update(surface | {center})
                    this_coarse.update(proxy)
                self.assertFalse(all_coords & this_tile)
                self.assertEqual(len(this_coarse), 33)
                all_coords.update(this_tile)
                screen.update(this_coarse)
            chunks = {(x >> 4, z >> 4) for x, z in all_coords}
            self.assertEqual(len(chunks), len(all_coords))
            self.assertTrue(all((x+1, z) not in chunks and (x, z+1) not in chunks for x, z in chunks))
            self.assertEqual(len(cohort['screen_xz']), 792)
            self.assertEqual(cohort['screen_xz'], sorted(screen, key=lambda xy: (xy[1], xy[0])))
        self.assertEqual(len(self.lanes) * self.plan['budget']['lane_ms'], 1_200_000)
        self.assertEqual(self.plan['budget']['max_native_reads_all_lanes'], 10_176)

    def test_coarse_rank_increases_focus_without_a_hard_screen_cutoff(self):
        tile = self.cohort['tiles'][-1]
        hot = tile['proposals_xz'][-1]
        no_bias = [row['center_xz'] for row in self.request['finalists']]
        self.assertEqual(len(no_bias), 12)  # zero coarse hits do not short-circuit any lane
        self.assertTrue(all(row['coarse_plains'] == 0 for row in self.request['finalists']))
        hot_screen = fake_screen(self.cohort, self.lane, set(p.coarse(hot)))
        hot_request, _ = p.shortlist(self.cohort, self.lane, hot_screen)
        rows = hot_request['finalists']
        self.assertEqual((rows[0]['center_xz'], rows[0]['coarse_plains']), (hot, 13))
        self.assertNotEqual(self.request['screen_sha256'], hot_request['screen_sha256'])
        self.assertLessEqual(max(Counter(r['tile_index'] for r in rows).values()), 2)
        # Same seed + geometry does not share screens, ranks or terrain between engines.
        modern = self.lanes[1]
        modern_request, _ = p.shortlist(self.cohort, modern, fake_screen(self.cohort, modern))
        self.assertEqual(no_bias, [r['center_xz'] for r in modern_request['finalists']])
        self.assertNotEqual(rows[0]['center_xz'], modern_request['finalists'][0]['center_xz'])
        self.assertEqual(hot_request['observation'], p.NOT_OBSERVED)

    def test_ties_are_frozen_and_physical_reads_are_deduplicated(self):
        seen = set(self.cohort['screen_xz'])
        tie_order, counts = [], Counter()
        for tile, item in enumerate(self.cohort['tiles'], 1):
            tie_order.extend((p.draw('rank', 1, *pt), pt[1], pt[0], tile) for pt in item['proposals_xz'])
        expected = []
        for _, z, x, tile in sorted(tie_order):
            if counts[tile] < 2:
                expected.append((x, z))
                counts[tile] += 1
        self.assertEqual([r['center_xz'] for r in self.request['finalists']], expected[:12])
        for row in self.request['finalists']:
            self.assertEqual(len(row['surface_xz']), 52)
            self.assertEqual(row['new_surface_xz'], [pt for pt in row['surface_xz'] if pt not in seen])
            self.assertLessEqual(len(row['new_surface_xz']), 39)
            seen.update(row['new_surface_xz'])
            self.assertNotIn(row['center_xz'], seen)
            seen.add(row['center_xz'])
        self.assertEqual(self.request['max_native_reads_if_shortlist_completed'], len(seen))
        self.assertLessEqual(len(seen), 1272)
        self.assertEqual(len({(x // 16, z // 16) for x, z in seen}), len(seen))

    def test_full_gate_38_fails_39_passes_and_cache_is_counted_once_per_row(self):
        accepted = fake_exact(self.lane, self.request, self.cache, [(39, p.PLAINS, True)])
        result = p.confirm(self.lane, self.request, self.cache, p.encode(accepted))
        self.assertEqual((result['status'], result['plains_columns'], result['final_surface_records']), (p.ANCHOR, 39, 52))
        self.assertEqual(result['expected_native_reads'], 792 + 39 + 1)
        rejected = fake_exact(self.lane, self.request, self.cache, [(38, p.PLAINS, True)])
        with self.assertRaisesRegex(p.SurveyError, 'Truncated'):
            p.confirm(self.lane, self.request, self.cache, p.encode(rejected))
        rows = [(0, OTHER, False)] * 12
        complete = p.confirm(self.lane, self.request, self.cache,
                             p.encode(fake_exact(self.lane, self.request, self.cache, rows)))
        self.assertEqual((complete['status'], complete['candidates_checked'], complete['final_surface_records']),
                         (p.EXHAUSTED, 12, 624))
        self.assertEqual(complete['expected_native_reads'], self.request['max_native_reads_if_shortlist_completed'])

    def test_center_standing_and_exact_biome_independently_matter(self):
        for center_biome, dry in ((p.PLAINS, False), ('minecraft:sunflower_plains', True)):
            with self.subTest(center_biome=center_biome, dry=dry):
                raw = p.encode(fake_exact(self.lane, self.request, self.cache, [(39, center_biome, dry)]))
                with self.assertRaisesRegex(p.SurveyError, 'Truncated'):
                    p.confirm(self.lane, self.request, self.cache, raw)
        # Even a perfect coarse match can lack 39 exact Plains columns.
        hot = self.cohort['tiles'][0]['proposals_xz'][0]
        raw = fake_screen(self.cohort, self.lane, set(p.coarse(hot)))
        request, cache = p.shortlist(self.cohort, self.lane, raw)
        self.assertEqual(request['finalists'][0]['coarse_plains'], 13)
        final = fake_exact(self.lane, request, cache, [(13, p.PLAINS, True)])
        with self.assertRaisesRegex(p.SurveyError, 'Truncated'):
            p.confirm(self.lane, request, cache, p.encode(final))

    def test_exact_advances_on_unsafe_center_but_never_past_first_anchor(self):
        exact = fake_exact(self.lane, self.request, self.cache, [(39, p.PLAINS, False), (39, p.PLAINS, True)])
        result = p.confirm(self.lane, self.request, self.cache, p.encode(exact))
        self.assertEqual((result['status'], result['candidates_checked'], result['final_surface_records']),
                         (p.ANCHOR, 2, 104))
        self.assertEqual(result['feet'], exact['candidates'][1]['feet'])
        exact['candidates'][0]['standing'] = 'dry_clear'
        with self.assertRaisesRegex(p.SurveyError, 'past the first'):
            p.confirm(self.lane, self.request, self.cache, p.encode(exact))

    def test_strict_screen_rejects_extra_data_wrong_identity_and_prefix(self):
        for name, change in {
            'seed': lambda d: d.update(world_seed=SEEDS[1]),
            'numeric-seed': lambda d: d.update(world_seed=int(SEEDS[0])),
            'design': lambda d: d.update(design_sha256='f' * 64),
            'cross-engine': lambda d: d.update(lane=self.lanes[1]['lane']),
            'old-schema': lambda d: d.update(schema='rb-r75-natural-next-frame/terrain/v1'),
            'claim-native': lambda d: d.update(evidence='native_open_world'),
            'entity-field': lambda d: d['columns'][0].update(bees=0),
            'nest-field': lambda d: d.update(nests=[]),
            'truncated': lambda d: d['columns'].pop(),
            'wrong-order': lambda d: d['columns'].reverse(),
            'bool-y': lambda d: d['columns'][0]['pos'].__setitem__(1, True),
            'unavailable-biome': lambda d: d['columns'][0].update(biome='unknown'),
        }.items():
            with self.subTest(name=name):
                data = p.decode(self.screen)
                change(data)
                with self.assertRaises(p.SurveyError):
                    p.shortlist(self.cohort, self.lane, p.encode(data))
        with self.assertRaisesRegex(p.SurveyError, 'Duplicate JSON'):
            p.decode(b'{"x":1,"x":2}')
        for malformed in (b'\xff', b'{', b'NaN', b' ' * (p.PROJECTION_BYTE_LIMIT + 1)):
            with self.assertRaises(p.SurveyError):
                p.decode(malformed)

    def test_exact_bindings_and_every_cell_are_checked(self):
        candidate = self.request['finalists'][0]
        coarse_cell = next(i for i, pt in enumerate(candidate['surface_xz']) if pt in self.cache)
        for name, change in {
            'bind-raw-screen': lambda d: d.update(shortlist_sha256='f' * 64),
            'cached-y-drift': lambda d: d['candidates'][0]['cells'][coarse_cell]['pos'].__setitem__(1, 62),
            'cached-biome-drift': lambda d: d['candidates'][0]['cells'][coarse_cell].update(biome=p.PLAINS),
            'skip-cell': lambda d: d['candidates'][0]['cells'].pop(),
            'extra-cell': lambda d: d['candidates'][0]['cells'].append(d['candidates'][0]['cells'][0]),
            'wrong-center-y': lambda d: d['candidates'][0]['feet'].__setitem__(1, 255),
            'wrong-center-x': lambda d: d['candidates'][0]['feet'].__setitem__(0, 1),
            'bat-count': lambda d: d['candidates'][0].update(bats=1),
        }.items():
            with self.subTest(name=name):
                exact = fake_exact(self.lane, self.request, self.cache, [(39, p.PLAINS, True)])
                change(exact)
                with self.assertRaises(p.SurveyError):
                    p.confirm(self.lane, self.request, self.cache, p.encode(exact))
        exact = p.encode(fake_exact(self.lane, self.request, self.cache, [(39, p.PLAINS, True)]))
        request, cache = p.shortlist(self.cohort, self.lane, b' ' + self.screen)
        with self.assertRaisesRegex(p.SurveyError, 'binding'):
            p.confirm(self.lane, request, cache, exact)

    def test_shared_exact_columns_between_finalists_are_immutable(self):
        finals = self.request['finalists']
        # The uniform synthetic case exercises at least one same-tile reuse beyond the screen.
        last, overlap = next((j, pt) for j, row in enumerate(finals) for prev in finals[:j]
                             for pt in row['surface_xz'] if pt in prev['new_surface_xz'])
        records = [(0, OTHER, False)] * 12
        exact = fake_exact(self.lane, self.request, self.cache, records)
        col = exact['candidates'][last]['cells'][finals[last]['surface_xz'].index(overlap)]
        col['pos'][1] += 1
        with self.assertRaisesRegex(p.SurveyError, 'cached row'):
            p.confirm(self.lane, self.request, self.cache, p.encode(exact))

    def matrix(self, fitted):
        archive = {}
        for lane in self.lanes:
            lid = lane['lane']
            cohort = self.plan['cohorts'][lane['seed_index'] - 1]
            screen = fake_screen(cohort, lane)
            req, cache = p.shortlist(cohort, lane, screen)
            specs = [(39, p.PLAINS, True)] if lid in fitted else [(0, OTHER, False)] * 12
            archive[f'{lid}.screen.json'] = screen
            archive[f'{lid}.exact.json'] = p.encode(fake_exact(lane, req, cache, specs))
        return archive

    def test_pair_same_seed_only_and_first_seed_after_complete(self):
        archive = self.matrix({'s01-forge', 's02-reference', 's03-forge', 's03-reference', 's04-forge', 's04-reference'})
        result = p.replay(self.plan, archive.get)
        self.assertEqual(result['status'], p.PAIR)
        self.assertEqual(result['provisional_pair'], {'world_seed': SEEDS[2],
                         'lanes': {'forge': 's03-forge', 'reference': 's03-reference'}})
        self.assertEqual((result['observation'], result['evidence']), (p.NOT_OBSERVED, p.UNATTESTED))
        del archive['s04-forge.exact.json']
        incomplete = p.replay(self.plan, archive.get)
        self.assertEqual(incomplete['status'], p.INCOMPLETE)
        self.assertNotIn('provisional_pair', incomplete)
        self.assertEqual(incomplete['lanes']['s04-forge']['status'], 'ONLY_SCREEN_PROJECTED')
        del archive['s04-reference.exact.json']
        with self.assertRaisesRegex(p.SurveyError, 'serial lane prefix'):
            p.replay(self.plan, archive.get)

    def test_cross_seed_and_no_anchor_have_no_positive_pair(self):
        archive = self.matrix({'s01-forge', 's02-reference'})
        result = p.replay(self.plan, archive.get)
        self.assertEqual(result['status'], p.NO_PAIR)
        self.assertEqual(result['observation'], p.NOT_OBSERVED)
        self.assertNotIn('provisional_pair', result)
        self.assertNotIn('bee', p.encode(result).decode('ascii').lower())
        # Copying an earlier side's original bytes into another lane also cannot make the pair.
        archive['s02-forge.screen.json'] = archive['s01-forge.screen.json']
        with self.assertRaisesRegex(p.SurveyError, 'identity'):
            p.replay(self.plan, archive.get)

    def test_cli_is_read_only_and_uses_binary_frozen_design(self):
        def cli(*args):
            return subprocess.run([sys.executable, '-B', str(DIR / 'plan.py'), *args], capture_output=True, check=False)

        frozen = cli('plan')
        self.assertEqual(frozen.returncode, 0, frozen.stderr)
        self.assertEqual(frozen.stdout, p.encode(self.plan))
        self.assertEqual(p.sha(frozen.stdout), DESIGN_SHA)
        replay = cli('replay', '--archive', str(DIR), '--design-sha256', DESIGN_SHA)
        self.assertEqual(replay.returncode, 3, replay.stderr)
        self.assertEqual(p.decode(replay.stdout)['observation'], p.NOT_OBSERVED)
        refused = cli('replay', '--archive', str(DIR), '--design-sha256', '0' * 64)
        self.assertEqual(refused.returncode, 2)
        self.assertEqual(refused.stdout, b'')


if __name__ == '__main__':
    unittest.main()
