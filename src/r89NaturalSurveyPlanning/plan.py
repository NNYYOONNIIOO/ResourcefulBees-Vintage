"""Frozen R89 geometry and terrain-only projection replay. No native or launch interfaces."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import stat
import sys


NAMESPACE = 'rb-r89-natural-survey/v1'
PLAN_SHA256 = '2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1'
SIDES = ('forge', 'reference')
SEED_COUNT = 4
GRID = 64
QUADRANTS = ((-1, -1), (1, -1), (-1, 1), (1, 1))
BANDS = ((448, 896), (896, 1216), (1216, 1536))  # Chebyshev, half-open, tile origins only
ORIGIN_MIN, MIN_SEPARATION, TILES_PER_STRATUM = 128, 384, 2
LOCAL = (-GRID, 0, GRID)
RADIUS, CELLS, MIN_PLAINS = 128, 52, 39
OFFSETS = tuple((dx, dz) for dz in range(-112, 113, 32) for dx in range(-112, 113, 32)
                if dx * dx + dz * dz <= RADIUS * RADIUS)
COARSE_RESIDUE, COARSE_CELLS, SCREEN_READS = 16, 13, 792
FINALISTS, PER_TILE, MAX_READS = 12, 2, 1272
LANE_MS = 150_000  # including boot and clean exit; not a measured runtime
PROJECTION_BYTE_LIMIT = 256 * 1024
PLAINS = 'minecraft:plains'
UNATTESTED = 'unattested_terrain_projection'
NOT_OBSERVED = 'NOT_OBSERVED_NO_LAUNCH_PLAN'
PAIR = 'PROVISIONAL_TERRAIN_PAIR_NOT_OBSERVED'
INCOMPLETE = 'PROJECTION_INCOMPLETE_NOT_OBSERVED'
NO_PAIR = 'PROJECTION_COMPLETE_NO_PAIR_NOT_OBSERVED'
ANCHOR = 'PROVISIONAL_ANCHOR_NOT_OBSERVED'
EXHAUSTED = 'SHORTLIST_EXHAUSTED_PROJECTION'
RESOURCE = re.compile(r'[a-z0-9_.-]+:[a-z0-9/._-]+', re.ASCII)

PLATFORMS = {
    'forge': {
        'forge': '14.23.5.2859', 'java': '8u202', 'ffd': '1.7.1', 'ffd_curse_file': 9983436,
        'fixed_sha256': {'forge': 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d',
                         'ffd': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'},
        'phase': 'pre_population_native_chunks', 'height_bounds': [0, 255],
    },
    'reference': {
        'minecraft': '26.3', 'java': '25', 'baseline': 'source-rebuild-26.3',
        'neoforge': '26.3.0.46-beta', 'rb': '2.0.1-alpha.1', 'olympus': '1.9.5',
        'fixed_sha256': {'rb': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
                         'olympus': 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e',
                         'patched': 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c',
                         'neoforge': 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b'},
        'phase': 'pre_initialization_noise_column', 'height_bounds': [-64, 319],
    },
}


class SurveyError(ValueError):
    pass


def need(condition, message):
    if not condition:
        raise SurveyError(message)


def schema(part):
    return f'rb-r89-natural-survey/{part}/v1'


def encode(value):
    return (json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=True, allow_nan=False)
            + '\n').encode('ascii')


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def draw(*parts):
    return hashlib.sha256('/'.join((NAMESPACE, *map(str, parts))).encode('ascii')).digest()


def z_major(p):
    return p[1], p[0]


def chebyshev(p, q):
    return max(abs(p[0] - q[0]), abs(p[1] - q[1]))


def surface(center):
    x, z = center
    return tuple((x + dx, z + dz) for dx, dz in OFFSETS)


def coarse(center):
    return tuple((x, z) for x, z in surface(center) if x % GRID == z % GRID == COARSE_RESIDUE)


def geometry(index):
    """No terrain, world or previous receipts: deterministic, disjoint tiles in 12 strata."""
    tiles, origins, screen, all_possible = [], [], set(), set()
    origin_grid = range(ORIGIN_MIN, BANDS[-1][1], GRID)
    for band, (lo, hi) in enumerate(BANDS, 1):
        for quadrant, (sx, sz) in enumerate(QUADRANTS, 1):
            pool = ((sx * x, sz * z) for x in origin_grid for z in origin_grid if lo <= max(x, z) < hi)
            ordered = sorted(pool, key=lambda p: (draw('tile', index, band, quadrant, *p), *z_major(p)))
            picked = 0
            for x, z in ordered:
                if any(chebyshev((x, z), prev) < MIN_SEPARATION for prev in origins):
                    continue
                origins.append((x, z))
                proposals = [(x + dx, z + dz) for dz in LOCAL for dx in LOCAL]
                screened = {p for center in proposals for p in coarse(center)}
                possible = {p for center in proposals for p in (center, *surface(center))}
                need(len(screened) == 33 and not possible & all_possible, 'Tile footprints must be disjoint')
                need(all(len(coarse(p)) == COARSE_CELLS and 384 <= chebyshev(p, (0, 0)) <= 1536
                         for p in proposals), 'Proxy footprint or observer-compatible center drifted')
                screen.update(screened)
                all_possible.update(possible)
                tiles.append(dict(band=band, quadrant=quadrant, origin_xz=(x, z), proposals_xz=proposals))
                picked += 1
                if picked == TILES_PER_STRATUM:
                    break
            need(picked == TILES_PER_STRATUM, 'Stratum has insufficient tile origins')
    chunks = {(x // 16, z // 16) for x, z in all_possible}
    need(len(screen) == SCREEN_READS and len(OFFSETS) == CELLS and len(chunks) == len(all_possible)
         and all((cx & 1) == (cz & 1) for cx, cz in chunks), 'Native footprint is not single-column checkerboard')
    return tiles, sorted(screen, key=z_major)


def design():
    cohorts, lanes = [], []
    for i in range(1, SEED_COUNT + 1):
        seed = str(int.from_bytes(draw('world-seed', i)[:8], 'big', signed=True))
        tiles, screen = geometry(i)
        cohort_lanes = [{'lane': f's{i:02d}-{side}', 'side': side, 'seed_index': i, 'world_seed': seed}
                        for side in (SIDES if i % 2 else SIDES[::-1])]
        lanes.extend(cohort_lanes)
        cohorts.append(dict(seed_index=i, world_seed=seed, tiles=tiles, screen_xz=screen))
    need(len({c['world_seed'] for c in cohorts}) == SEED_COUNT, 'Repeated seed')
    return {
        'schema': schema('design'), 'status': 'PAPER_ONLY_NOT_SCOUTED', 'observation': NOT_OBSERVED,
        'namespace': NAMESPACE, 'platforms': PLATFORMS, 'cohorts': cohorts, 'lanes_in_order': lanes,
        'world': {'dimension': 'minecraft:overworld', 'preset': 'normal', 'structures': True, 'bonus_chest': False},
        'geometry': {'quadrants_xz_signs': QUADRANTS, 'origin_chebyshev_bands_half_open': BANDS,
                     'origin_min_axis_magnitude': ORIGIN_MIN, 'grid_stride': GRID, 'tile_center_axis_offsets': LOCAL,
                     'tiles_per_stratum': TILES_PER_STRATUM, 'tile_min_chebyshev_separation': MIN_SEPARATION,
                     'seed_draw': 'world-seed/{seed_index}', 'tile_draw': 'tile/{seed_index}/{band}/{quadrant}/{x}/{z}'},
        'screen': {'biome': PLAINS, 'grid_residue_on_both_axes': COARSE_RESIDUE, 'cells_per_proxy': COARSE_CELLS,
                   'order': 'z_then_x', 'evidence': 'native_surface_column_only_required_for_future_capture'},
        'ranking': {'order': 'descending_coarse_plains_then_ascending_sha256_then_z_then_x',
                    'tie_draw': 'rank/{seed_index}/{x}/{z}', 'finalists_per_lane': FINALISTS,
                    'max_finalists_per_tile': PER_TILE, 'coarse_minimum': None},
        'confirmation': {'center_standing': 'dry_clear', 'center_biome': PLAINS,
                         'plains_columns_minimum': MIN_PLAINS, 'radius_blocks': RADIUS, 'surface_offsets_xz': OFFSETS,
                         'stop': 'first_qualified_or_complete_shortlist', 'pair': 'first_same_seed_after_all_lanes'},
        'budget': {'concurrent_lanes': 1, 'attempts_per_lane': 1, 'scout_lanes': len(lanes), 'lane_ms': LANE_MS,
                   'total_active_ms': len(lanes) * LANE_MS, 'screen_surface_columns_per_lane': SCREEN_READS,
                   'max_final_surface_records_per_lane': FINALISTS * CELLS,
                   'max_new_final_surface_reads_per_lane': FINALISTS * (CELLS - COARSE_CELLS),
                   'max_center_reads_per_lane': FINALISTS, 'max_native_reads_per_lane': MAX_READS,
                   'max_forge_native_chunks_per_lane': MAX_READS,
                   'max_native_reads_all_lanes': len(lanes) * MAX_READS},
    }


def frozen_design(expected_sha256):
    plan = design()
    need(expected_sha256 == PLAN_SHA256 == sha(encode(plan)), 'Wrong frozen R89 design SHA-256')
    return plan


def fields(value, keys, label):
    need(type(value) is dict and set(value) == set(keys.split()), f'{label}: wrong field set')


def decode(raw):
    need(type(raw) is bytes and 0 < len(raw) <= PROJECTION_BYTE_LIMIT, 'Missing or oversized projection')

    def unique(pairs):
        obj = {}
        for key, value in pairs:
            need(key not in obj, 'Duplicate JSON key')
            obj[key] = value
        return obj

    def no_constant(token):
        raise SurveyError(f'Nonfinite JSON constant: {token}')

    try:
        return json.loads(raw.decode('utf-8'), object_pairs_hook=unique, parse_constant=no_constant)
    except SurveyError:
        raise
    except (ValueError, RecursionError) as exc:
        raise SurveyError('Invalid UTF-8/JSON projection') from exc


def identity(lane, part):
    return {'schema': schema(part), 'design_sha256': PLAN_SHA256, 'lane': lane['lane'],
            'world_seed': lane['world_seed'], 'evidence': UNATTESTED}


def read_projection(raw, lane, part, extra_fields):
    data = decode(raw)
    expected = identity(lane, part)
    fields(data, ' '.join(expected) + ' ' + extra_fields, part)
    need(all(type(data[k]) is str and data[k] == v for k, v in expected.items()),
         f'{part}: wrong design, lane, seed or projection identity')
    return data


def check_pos(pos, xz, side, *, feet=False):
    ymin, ymax = PLATFORMS[side]['height_bounds']
    need(type(pos) is list and len(pos) == 3 and all(type(v) is int for v in pos) and tuple(pos[::2]) == xz
         and ymin + int(feet) <= pos[1] <= ymax - int(feet), 'Coordinates, Y range or row order disagree with the request')


def check_biome(value):
    need(type(value) is str and len(value) <= 128 and RESOURCE.fullmatch(value), 'Invalid native biome ID')


def check_column(value, xz, side):
    fields(value, 'pos biome', 'Native surface column')
    check_pos(value['pos'], xz, side)
    check_biome(value['biome'])
    return value['pos'][1], value['biome']


def shortlist(cohort, lane, screen_raw):
    """Replay the entire coarse pass; score proxies, then freeze only the bounded exact request."""
    screen = read_projection(screen_raw, lane, 'screen-projection', 'columns')['columns']
    xzs = cohort['screen_xz']
    need(type(screen) is list and len(screen) == len(xzs) == SCREEN_READS, 'Incomplete or extra coarse columns')
    cache = {p: check_column(row, p, lane['side']) for p, row in zip(xzs, screen)}
    ranked = []
    for tile, item in enumerate(cohort['tiles'], 1):
        for center in item['proposals_xz']:
            score = sum(cache[p][1] == PLAINS for p in coarse(center))
            ranked.append((-score, draw('rank', cohort['seed_index'], *center), *z_major(center), tile))
    count, seen, selected = {}, set(cache), []
    for neg_score, _, z, x, tile in sorted(ranked):
        if count.get(tile, 0) == PER_TILE:
            continue
        center = (x, z)
        cells = surface(center)
        new = [p for p in cells if p not in seen]
        seen.update(new)
        selected.append(dict(center_xz=center, tile_index=tile, coarse_plains=-neg_score,
                             surface_xz=cells, new_surface_xz=new))
        count[tile] = count.get(tile, 0) + 1
        if len(selected) == FINALISTS:
            break
    reads = len(seen) + len(selected)
    need(len(selected) == FINALISTS and reads <= MAX_READS, 'Shortlist exceeds the frozen request budget')
    return identity(lane, 'shortlist') | {'screen_sha256': sha(screen_raw), 'observation': NOT_OBSERVED,
                                        'max_native_reads_if_shortlist_completed': reads, 'finalists': selected}, cache


def confirm(lane, request, cache, exact_raw):
    """Require every full row in the exact prefix. This cannot attest where any row came from."""
    data = read_projection(exact_raw, lane, 'exact-projection', 'shortlist_sha256 candidates')
    request_sha = sha(encode(request))
    need(data['shortlist_sha256'] == request_sha, 'Wrong coarse-pass / exact shortlist binding')
    rows = data['candidates']
    need(type(rows) is list and 1 <= len(rows) <= FINALISTS, 'Invalid exact prefix length')
    seen = dict(cache)
    result = {'screen_sha256': request['screen_sha256'], 'shortlist_sha256': request_sha,
              'exact_sha256': sha(exact_raw), 'candidates_checked': len(rows), 'final_surface_records': len(rows) * CELLS}
    for i, (row, expected) in enumerate(zip(rows, request['finalists']), 1):
        fields(row, 'feet biome standing cells', 'Exact candidate')
        check_pos(row['feet'], expected['center_xz'], lane['side'], feet=True)
        check_biome(row['biome'])
        need(row['standing'] in ('dry_clear', 'unsafe'), 'Invalid center standing result')
        cells = row['cells']
        need(type(cells) is list and len(cells) == CELLS, 'Every attempted center requires all 52 surface records')
        plains = 0
        for column, p in zip(cells, expected['surface_xz']):
            sample = check_column(column, p, lane['side'])
            need(seen.setdefault(p, sample) == sample, 'Repeated native coordinate disagrees with the cached row')
            plains += sample[1] == PLAINS
        if row['standing'] == 'dry_clear' and row['biome'] == PLAINS and plains >= MIN_PLAINS:
            need(i == len(rows), 'Exact phase read past the first qualifying center')
            return result | {'status': ANCHOR, 'feet': row['feet'], 'plains_columns': plains,
                             'expected_native_reads': len(seen) + i}
    need(len(rows) == FINALISTS, 'Truncated shortlist is not exhaustion')
    return result | {'status': EXHAUSTED, 'expected_native_reads': len(seen) + len(rows)}


def replay(plan, load):
    """Load only fixed filenames in order. An incomplete projection clears even a provisional pair."""
    results, gap = {}, False
    for lane in plan['lanes_in_order']:
        lid = lane['lane']
        screen_raw, exact_raw = load(f'{lid}.screen.json'), load(f'{lid}.exact.json')
        if gap or screen_raw is None:
            need(exact_raw is None and (not gap or screen_raw is None), 'Projection is not a serial lane prefix')
            results[lid] = {'status': 'NOT_PROJECTED'}
            gap = True
            continue
        cohort = plan['cohorts'][lane['seed_index'] - 1]
        request, cache = shortlist(cohort, lane, screen_raw)
        if exact_raw is None:
            results[lid] = {'status': 'ONLY_SCREEN_PROJECTED', 'screen_sha256': sha(screen_raw)}
            gap = True
        else:
            results[lid] = confirm(lane, request, cache, exact_raw)
    result = {'schema': schema('replay'), 'design_sha256': PLAN_SHA256, 'evidence': UNATTESTED,
              'observation': NOT_OBSERVED, 'lanes': results}
    if gap:
        return result | {'status': INCOMPLETE}
    for cohort in plan['cohorts']:
        i = cohort['seed_index']
        pair = {side: f's{i:02d}-{side}' for side in SIDES}
        if all(results[lid]['status'] == ANCHOR for lid in pair.values()):
            return result | {'status': PAIR, 'provisional_pair': {'world_seed': cohort['world_seed'], 'lanes': pair}}
    return result | {'status': NO_PAIR}


def read_path(path, *, missing_ok=False):
    try:
        metadata = path.lstat()
    except FileNotFoundError:
        if missing_ok:
            return None
        raise
    need(stat.S_ISREG(metadata.st_mode)
         and not getattr(metadata, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400),
         'Projection inputs must be ordinary files, not links')
    with path.open('rb') as stream:
        raw = stream.read(PROJECTION_BYTE_LIMIT + 1)
    need(len(raw) <= PROJECTION_BYTE_LIMIT, 'Oversized projection file')
    return raw


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    sub.add_parser('plan', help='print the frozen paper design (binary stdout)')
    rank = sub.add_parser('shortlist', help='rank one complete, unattested coarse projection')
    rank.add_argument('--lane', required=True)
    rank.add_argument('--screen', required=True, type=Path)
    matrix = sub.add_parser('replay', help='cold-replay a serial prefix of unattested projections')
    matrix.add_argument('--archive', required=True, type=Path)
    for command in (rank, matrix):
        command.add_argument('--design-sha256', required=True)
    args = parser.parse_args(argv)
    try:
        plan = frozen_design(PLAN_SHA256 if args.command == 'plan' else args.design_sha256)
        exit_code = 0
        if args.command == 'plan':
            output = plan
        elif args.command == 'shortlist':
            lane = next((item for item in plan['lanes_in_order'] if item['lane'] == args.lane), None)
            need(lane is not None, 'Unknown R89 lane')
            output, _ = shortlist(plan['cohorts'][lane['seed_index'] - 1], lane, read_path(args.screen))
        else:
            need(args.archive.is_dir(), 'Projection archive directory does not exist')
            output = replay(plan, lambda name: read_path(args.archive / name, missing_ok=True))
            exit_code = {PAIR: 0, INCOMPLETE: 3, NO_PAIR: 4}[output['status']]
        sys.stdout.buffer.write(encode(output))
        return exit_code
    except (SurveyError, OSError) as exc:
        print(f'R89 planning rejected: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
