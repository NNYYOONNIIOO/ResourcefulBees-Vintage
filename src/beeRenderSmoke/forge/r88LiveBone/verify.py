"""Recompute the live-bone verdict from color/depth readbacks; no client, GL or Pillow needed."""
from array import array
import gzip
import itertools
import math
import struct
import sys
import zlib

import common as c


PHASES, LANES = c.PHASES, c.LANES
MIN_WRITES, EDGE_TOLERANCE, DEPTH_EPSILON = 100, 8, 2e-6


class Frame:
    def __init__(self, rgb, depth, name):
        self.rgb, self.depth = rgb, depth
        self.written = bytearray(len(depth))
        self.covered = 0
        background = bytes([c.MATTE]) * 3
        for i, z in enumerate(depth):
            c.require(math.isfinite(z) and 0 <= z <= 1, f'{name}: invalid FBO depth')
            color = rgb[3*i:3*i+3] != background
            c.require(not color or z < 1, f'{name}: visible color without depth')
            self.written[i] = z < 1
            self.covered += color
        self.count = sum(self.written)
        c.require(not self.written[0], f'{name}: clipped or wrong framebuffer')

    def counts(self):
        return dict(covered=self.covered, depth_writes=self.count)


def depth_delta(a, b):
    return sum(abs(x-y) > DEPTH_EPSILON for x, y in zip(a.depth, b.depth))


def pixel_delta(a, b):
    return sum(a.rgb[i:i+3] != b.rgb[i:i+3] for i in range(0, len(a.rgb), 3))


def compare_material(base, full, isolated, name):
    # A replacement may differ only on the projected crystal, including the formerly
    # transparent texels of the ordinary atlas. Occluded crystal fragments need not be visible.
    allowed = 0
    for i, z in enumerate(isolated.depth):
        if isolated.written[i] and z <= base.depth[i] + DEPTH_EPSILON:
            allowed += 1
            c.require(abs(full.depth[i] - z) <= DEPTH_EPSILON or abs(full.depth[i] - base.depth[i]) <= DEPTH_EPSILON,
                      f'{name}: unrelated depth in the crystal silhouette')
        else:
            c.require(full.rgb[3*i:3*i+3] == base.rgb[3*i:3*i+3]
                      and abs(full.depth[i] - base.depth[i]) <= DEPTH_EPSILON,
                      f'{name}: ordinary base changed outside the visible crystal at pixel {i}')
    changed = pixel_delta(base, full)
    c.require(allowed >= MIN_WRITES and changed >= MIN_WRITES, f'{name}: no visible material in the full bee')
    return changed


def verify(witness, archive, run_id, fixture):
    c.require(witness['protocol'] == 'rb112-live-bone/v1' and witness['run'] == run_id
              and witness['edge'] == c.EDGE and all(isinstance(witness[k], str) and witness[k].strip() for k in ('gpu', 'driver')),
              'Wrong runtime witness, FBO size or GPU identity')
    rows = witness['phases']
    c.require(tuple(row['phase'] for row in rows) == PHASES, 'Missing/reordered pack phases')
    for row in rows:
        enabled = row['phase'] == 'enabled'
        c.require(bool(row['source']) and (row['source'] == c.PACK) == enabled
                  and row['geometry_sha256'] == fixture['packed_geometry' if enabled else 'bundled_geometry'],
                  f'{row["phase"]}: did not read the exact expected resource')
    c.require(rows[0]['source'] == rows[-1]['source'], 'Original resource origin did not return')

    frames = read_frames(archive)
    problems = []

    def check(label, predicate):
        try:
            return predicate()
        except ValueError as err:
            problems.append(f'{label}: {err}')
            return None

    def same(a, b):
        c.require(a.rgb == b.rgb and a.depth == b.depth, 'ordinary RGB and depth must exactly match')

    def visibility(frame, visible):
        if visible:
            c.require(frame.covered >= MIN_WRITES and frame.count >= MIN_WRITES, f'missing visible color/depth {frame.counts()}')
        else:
            c.require(frame.covered == 0 and frame.count == 0, f'absent bone should have zero color/depth {frame.counts()}')

    base = frames['bundled', 'base']
    replacement = frames['bundled', 'remove-only']
    measurements = {}
    for row in rows:
        phase = row['phase']
        enabled = phase == 'enabled'
        f = {lane: frames[phase, lane] for lane in LANES}
        add, remove = f['add-only'], f['remove-only']
        drawn, missing = (add, remove) if enabled else (remove, add)
        active = 'add' if enabled else 'remove'
        inactive = 'remove' if enabled else 'add'
        counts = measurements[phase] = {lane: frame.counts() for lane, frame in f.items()}
        check(phase + '/base-visible', lambda: visibility(f['base'], True))
        check(phase + '/base-invariant', lambda: same(base, f['base']))
        check(phase + '/' + inactive + '-full', lambda: same(f['base'], f[inactive + '-full']))
        check(phase + '/' + active + '-only', lambda: visibility(drawn, True))
        check(phase + '/' + inactive + '-only', lambda: visibility(missing, False))
        counts['crystal_depth_delta'] = depth_delta(replacement, drawn)
        counts['material_loads'] = {kind: row[kind + '_loaded_atlas'] for kind in ('add', 'remove')}
        check(phase + '/replacement-depth', lambda: c.require(counts['crystal_depth_delta'] <= EDGE_TOLERANCE,
                                                              'the same seven cuboids should have the same depth'))
        check(phase + '/material-loads', lambda: c.require(row[active + '_loaded_atlas'] is True
                                                           and row[inactive + '_loaded_atlas'] is False,
                                                           'unexpected material lookup for the present or absent target'))
        counts['active_full_rgb_delta'] = check(phase + '/' + active + '-full',
                                                lambda: compare_material(f['base'], f[active + '-full'], drawn, active))
    return frames, measurements, problems


def read_frames(path):
    pixels = c.EDGE**2
    frame_bytes = 7 * pixels
    expected = frame_bytes * len(LANES) * len(PHASES)
    with gzip.open(path, 'rb') as stream:
        raw = stream.read(expected + 1)
    c.require(len(raw) == expected, 'Truncated/oversized RGB/depth readback')
    frames = {}
    for i, key in enumerate(itertools.product(PHASES, LANES)):
        offset = i * frame_bytes
        depth = array('f')
        depth.frombytes(raw[offset+3*pixels:offset+frame_bytes])
        if sys.byteorder == 'little':
            depth.byteswap()
        frames[key] = Frame(raw[offset:offset+3*pixels], depth, '/'.join(key))
    return frames


def contact_sheet(path, frames):
    def chunk(kind, payload):
        return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload))

    edge = c.EDGE
    width, height = edge * len(PHASES), edge * len(LANES)
    lines = (b'\0' + b''.join(frames[phase, lane].rgb[3*y*edge:3*(y+1)*edge] for phase in PHASES)
             for lane in LANES for y in range(edge))
    png = (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
           + chunk(b'IDAT', zlib.compress(b''.join(lines))) + chunk(b'IEND', b''))
    with path.open('xb') as output:
        output.write(png)
