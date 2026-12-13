"""Emit a frozen follow-up terrain grid, or check the shape and selection of ring-only terrain."""

import argparse
from pathlib import Path
import runpy
import sys

HERE = Path(__file__).resolve().parent
REF = runpy.run_path(str(HERE.parent / 'reference/verify.py'))
FORGE = REF['F']
need, fields = FORGE['need'], FORGE['fields']
sha, decode, read = REF['sha'], REF['decode'], REF['read']
FRAME_PATH = HERE / 'outer-ring.json'
FRAME_SHA = '0db0327e3b5af1fdf43c44e53d292e2df0953a5f26ac26855f4cc94cef24c6c8'
TERRAIN_SCHEMA = 'rb-open-world-loose-bee-ring-terrain/v1'


def parse_frame(raw):
    REF['check_protocol']()
    need(sha(raw) == FRAME_SHA, 'The frozen outer-ring input bytes changed')
    return decode(raw, 8192, 'outer-ring frame')


def columns(frame, center_xz):
    x, z = center_xz
    survey = frame['survey']
    offsets, radius = survey['grid_offsets'], survey['horizontal_block_radius']
    return [[x + dx, z + dz] for dz in offsets for dx in offsets if dx * dx + dz * dz <= radius * radius]


def grid(frame):
    return {
        'status': 'GRID_COORDINATES_NOT_SURVEYED',
        'frame_sha256': FRAME_SHA,
        'world_seed': frame['world_seed'],
        'candidates': [dict(index=index, center_xz=center, columns_xz=columns(frame, center))
                       for index, center in enumerate(frame['centers_xz'], start=1)],
    }


def check_terrain(raw, side, frame):
    need(side in REF['SCOUT_SOURCE'], 'Unknown terrain side')
    terrain = decode(raw, REF['MAX_SCOUT_BYTES'], 'ring-only terrain')
    fields(terrain, ('schema', 'side', 'source', 'protocol_sha256', 'frame_sha256', 'world_seed',
                     'artifacts', 'candidates'), 'ring terrain')
    need((terrain['schema'], terrain['side'], terrain['source'], terrain['protocol_sha256'], terrain['frame_sha256'],
          terrain['world_seed']) == (TERRAIN_SCHEMA, side, REF['SCOUT_SOURCE'][side], frame['base_protocol_sha256'],
                                    FRAME_SHA, frame['world_seed']) and type(terrain['world_seed']) is int,
         'Wrong ring schema, side, native source, parent protocol, frame or seed')
    artifacts = terrain['artifacts']
    if side == 'forge':
        fields(artifacts, ('rb', 'forge', 'ffd'), 'Forge terrain artifacts')
        FORGE['digest'](artifacts['rb'])
        need(artifacts['forge'] == REF['FORGE_SHA'] and artifacts['ffd'] == FORGE['FFD_SHA'],
             'Wrong Forge or official FFD build')
    else:
        need(artifacts == REF['PINS26'], 'Expected the fixed 26.3 source rebuild')

    centers = frame['centers_xz']
    rows = terrain['candidates']
    need(type(rows) is list and 1 <= len(rows) <= len(centers), 'Expected a nonempty prefix of the outer ring')
    per_center = frame['survey']['cells_per_candidate']
    result = dict(side=side, frame_sha256=FRAME_SHA, terrain_sha256=sha(raw), artifacts=artifacts,
                  candidate_count=len(rows), column_count=len(rows) * per_center)
    for index, row in enumerate(rows):
        expected_center = centers[index]
        fields(row, ('center', 'cells'), 'ring candidate')
        center = row['center']
        fields(center, ('pos', 'biome', 'standing'), 'ring center (terrain only)')
        REF['xyz'](center['pos'], side, 'center feet', feet=True)
        need(center['pos'][::2] == expected_center, 'Skipped or reordered ring candidate')
        need(FORGE['resource'](center['biome']) and center['standing'] in ('dry_clear', 'unsafe'),
             'Invalid center biome or standing result')
        cells = row['cells']
        need(type(cells) is list and len(cells) == per_center, 'Incomplete circular column survey')
        plains = 0
        for cell, xz in zip(cells, columns(frame, expected_center), strict=True):
            fields(cell, ('pos', 'biome'), 'ring column (terrain only)')
            REF['xyz'](cell['pos'], side, 'surface column')
            need(cell['pos'][::2] == xz, 'Missing, duplicated or reordered ring column')
            need(FORGE['resource'](cell['biome']), 'Invalid surface biome ID')
            plains += cell['biome'] == REF['PLAINS']
        if plains >= frame['survey']['plains_at_least'] and center['biome'] == REF['PLAINS'] and center['standing'] == 'dry_clear':
            need(index + 1 == len(rows), 'Survey continued beyond the first qualifying ring center')
            return result | dict(status='ANCHOR_READY', anchor=center['pos'],
                                 survey=dict(cells=per_center, focal_cells=plains))
    need(len(rows) == len(centers), 'Partial nonqualifying prefix is not ring exhaustion')
    return result | dict(status='UNAVAILABLE', reason='no qualifying center in the fixed outer ring')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    modes.add_parser('frame', help='write the canonical frame bytes to stdout')
    modes.add_parser('grid', help='write all requested X/Z coordinates to stdout')
    terrain = modes.add_parser('check-terrain', help='check ring terrain only; no runtime or window verification')
    terrain.add_argument('--side', choices=tuple(REF['SCOUT_SOURCE']), required=True)
    terrain.add_argument('--terrain', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        raw = read(FRAME_PATH, 8192)
        frame = parse_frame(raw)
        if args.mode == 'grid':
            raw = REF['encode'](grid(frame))
        elif args.mode == 'check-terrain':
            raw = REF['encode'](check_terrain(read(args.terrain, REF['MAX_SCOUT_BYTES']), args.side, frame))
        sys.stdout.buffer.write(raw)
    except (ValueError, OSError, RecursionError) as error:
        parser.exit(2, f'Outer-ring input rejected: {error}\n')
    return 0


if __name__ == '__main__':
    sys.exit(main())
