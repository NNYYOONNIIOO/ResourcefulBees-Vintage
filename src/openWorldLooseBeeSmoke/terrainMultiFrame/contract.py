"""Read-only contract for the frozen phase-1 Plains multiframe. Never launch or mint a receipt."""

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import runpy
import stat
import sys

HERE = Path(__file__).resolve().parent
F = runpy.run_path(str(HERE.parent / 'contract.py'))
need, fields, integer, digest, uuid, decode = (F[k] for k in
    ('need', 'fields', 'integer', 'digest', 'canonical_uuid', 'decode'))
sha = F['sha']
FRAME_SHA = '2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89'
BASE_PROTOCOL_SHA = 'f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6'
REQUESTS_SHA = '4bf6441b760c12b4391afbed3217654d7c301486df69422d3b395775700364f0'
FRAME_ID = 'rb-wild-bee-next-frame/v1'
NS = 'rb-open-world-loose-bee-multiframe'
FRAME_SCHEMA = NS + '/v1'
TERRAIN_SCHEMA, SOURCE_SCHEMA, RECEIPT_SCHEMA, PINSET_SCHEMA = (NS + '-' + part + '/v1' for part in
    ('terrain', 'source', 'receipt', 'pinset'))
BANDS = (('N', 384, 640), ('M', 704, 1024), ('F', 1088, 1536))
SIDES = ('forge', 'reference')
SOURCE = dict(forge='forge_native_surface_and_column_biome', reference='reference_native_surface_and_zoomed_biome')
PHASE = dict(forge='pre_population_native_chunks', reference='pre_initialization_noise_column')
GRID = tuple(range(-112, 113, 32))
OFFSETS = tuple((dx, dz) for dz in GRID for dx in GRID if dx * dx + dz * dz <= 128**2)
CELLS, MIN_PLAINS, CANDIDATES = 52, 39, 12
READY, UNAVAILABLE, FAILED = 'ANCHOR_READY', 'UNAVAILABLE', 'FAILED'
ACCEPTED = (READY, UNAVAILABLE)
IDENTITY = ('frame_sha256', 'side', 'run_id', 'seed_index', 'seed', 'band')
FILES = {'terrain.json': 256 * 1024, 'terrain-source.json': 8192,
         'jvm.log': 16 * 1024 * 1024, 'platform-receipt.json': 128 * 1024}
RECEIPT_LIMIT = 32768
FRAME_LIMIT = 32768
REPARSE = getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400)
MARK = 'RB_LOOSE_MULTI_TERRAIN'


def plain(path, mode):
    st = path.lstat()
    need(mode(st.st_mode) and not (getattr(st, 'st_file_attributes', 0) & REPARSE),
         f'Expected ordinary local file or directory: {path}')
    return st


def read_file(path, limit):
    st = plain(path, stat.S_ISREG)
    need(0 < st.st_size <= limit, f'File size outside bounds: {path.name}')
    with path.open('rb') as stream:
        raw = stream.read(limit + 1)
    need(0 < len(raw) <= limit and len(raw) == st.st_size, f'File changed or exceeds byte limit: {path.name}')
    return raw


def canonical(value):
    return (json.dumps(value, indent=2, allow_nan=False) + '\n').encode('utf-8')


def draw(*parts):
    return hashlib.sha256('/'.join((FRAME_ID, *map(str, parts))).encode('ascii')).digest()


def design():
    """Recompute the exact preregistered coordinates from index only; never a terrain search."""
    rows, seeds = [], []
    lattice = range(-1536, 1537, 64)
    for seed_index in range(1, 5):
        seed = int.from_bytes(draw('world-seed', seed_index)[:8], 'big', signed=True)
        strata = []
        for band, low, high in BANDS:
            def rank(p):
                x, z = p
                return draw('center', seed_index, band, x, z), z, x

            ranked = sorted(((x, z) for z in lattice for x in lattice if low <= max(abs(x), abs(z)) <= high), key=rank)
            chosen = []
            for qx in (False, True):
                for qz in (False, True):
                    chosen.extend([p for p in ranked if (p[0] >= 0, p[1] >= 0) == (qx, qz)][:3])
            centers = sorted(chosen, key=rank)
            need(len(centers) == len(set(centers)) == CANDIDATES, 'Incomplete quadrant draw')
            chunks = chunk_set(centers)
            need(558 <= len(chunks) <= 636 and all((x & 1) == (z & 1) and max(abs(x), abs(z)) <= 103
                   for x, z in chunks), 'Native geometry does not stay pre-population')
            strata.append(dict(band=band, forge_chunk_limit=len(chunks), centers_xz=[list(p) for p in centers]))
            rows.extend(f'{seed_index},{seed},{band},{i},{x},{z}\n' for i, (x, z) in enumerate(centers, 1))
        seeds.append(dict(seed_index=seed_index, seed=str(seed), strata=strata))
    values = {int(row['seed']) for row in seeds}
    need(len({v % 2**48 for v in values}) == 4 and not {0, 1313166164} & values, 'Bad seed set')
    need(len(rows) == 144 and len(OFFSETS) == CELLS, 'Wrong survey geometry')
    return seeds, ''.join(rows).encode('ascii')


def chunk_set(centers):
    return {((x + dx) >> 4, (z + dz) >> 4) for x, z in centers for dx, dz in ((0, 0), *OFFSETS)}


def columns(center):
    x, z = center
    return [[x + dx, z + dz] for dx, dz in OFFSETS]


def parse_frame(raw):
    need(sha(raw) == FRAME_SHA, 'Wrong frozen multiframe bytes')
    frame = decode(raw, FRAME_LIMIT, 'frame')
    expected, tape = design()
    need(frame['schema'] == FRAME_SCHEMA and frame['frame_id'] == FRAME_ID and
         frame['base_protocol_sha256'] == BASE_PROTOCOL_SHA and frame['seeds'] == expected and
         frame['requests_sha256'] == sha(tape) == REQUESTS_SHA, 'Frozen frame differs from preregistered draw')
    return frame


def read_frame():
    raw = read_file(HERE / 'frame.json', FRAME_LIMIT)
    pin = read_file(HERE / 'frame.sha256', 128)
    need(pin == f'{FRAME_SHA}  frame.json\n'.encode('ascii'), 'Frame checksum file mismatch')
    need(sha(read_file(HERE.parent / 'reference' / 'protocol.json', 8192)) == BASE_PROTOCOL_SHA,
         'Original exposure protocol differs')
    return parse_frame(raw)


def lane(frame, side, seed_index, band):
    need(side in SIDES, 'Unknown terrain side')
    integer(seed_index, 1, 4, 'seed index')
    row = frame['seeds'][seed_index - 1]
    group = next((item for item in row['strata'] if band == item['band']), None)
    need(group is not None, 'Unknown band')
    return dict(side=side, seed_index=seed_index, seed=row['seed'], band=band,
                lane_id=f's{seed_index:02d}-{band.lower()}-{side}', candidates=CANDIDATES,
                cells_per_center=CELLS, forge_chunk_limit=group['forge_chunk_limit'], centers_xz=group['centers_xz'])


def schedule(frame):
    return [lane(frame, side, i, band) for i in range(1, 5) for band, _, _ in BANDS
            for side in (SIDES if i % 2 else SIDES[::-1])]


def lane_ref(spec):
    return {k: spec[k] for k in ('lane_id', 'side', 'seed_index', 'seed', 'band')}


def identity(spec, run_id):
    uuid(run_id)
    return dict(frame_sha256=FRAME_SHA, side=spec['side'], run_id=run_id,
                seed_index=spec['seed_index'], seed=spec['seed'], band=spec['band'])


def check_identity(payload, spec, run_id):
    for k, expected in identity(spec, run_id).items():
        need(type(payload[k]) is type(expected) and payload[k] == expected, f'Wrong lane identity: {k}')


def bounds_xyz(value, side, feet, label):
    need(type(value) is list and len(value) == 3, f'Expected XYZ: {label}')
    integer(value[0], -1648, 1648, label + ' X')
    integer(value[2], -1648, 1648, label + ' Z')
    low, high = (0, 255) if side == 'forge' else (-64, 319)
    integer(value[1], low, high - int(feet), label + ' Y')


def check_terrain(raw, spec, run_id):
    terrain = decode(raw, FILES['terrain.json'], 'raw multiframe terrain')
    fields(terrain, (*IDENTITY, 'schema', 'source', 'candidates'), 'raw multiframe terrain')
    side = spec['side']
    check_identity(terrain, spec, run_id)
    need(terrain['schema'] == TERRAIN_SCHEMA and terrain['source'] == SOURCE[side], 'Unexpected terrain schema/native source')
    rows = terrain['candidates']
    need(type(rows) is list and 1 <= len(rows) <= CANDIDATES, 'Empty or oversized terrain prefix')
    centers = spec['centers_xz'][:len(rows)]
    result = dict(status=UNAVAILABLE, candidate_count=len(rows), column_count=len(rows) * CELLS, terrain_sha256=sha(raw))
    if side == 'forge':
        count = len(chunk_set(centers))
        need(count <= spec['forge_chunk_limit'], 'Exceeds Forge native chunk footprint')
        result['forge_loaded_chunks'] = count
    for index, (row, xz) in enumerate(zip(rows, centers, strict=True), 1):
        fields(row, ('center', 'cells'), 'terrain candidate')
        center = row['center']
        fields(center, ('pos', 'biome', 'standing'), 'terrain center')
        bounds_xyz(center['pos'], side, True, 'feet')
        need(center['pos'][::2] == xz and F['resource'](center['biome']) and
             center['standing'] in ('dry_clear', 'unsafe'), 'Wrong requested center/standing/biome')
        cells = row['cells']
        need(type(cells) is list and len(cells) == CELLS, 'Must read all 52 columns even for a failing center')
        focal = 0
        for col, expected in zip(cells, columns(xz), strict=True):
            fields(col, ('pos', 'biome'), 'terrain column (no target data)')
            bounds_xyz(col['pos'], side, False, 'surface')
            need(col['pos'][::2] == expected and F['resource'](col['biome']), 'Wrong ordered terrain column/biome')
            focal += col['biome'] == F['PLAINS']
        if center['standing'] == 'dry_clear' and center['biome'] == F['PLAINS'] and focal >= MIN_PLAINS:
            need(index == len(rows), 'Read past first qualifying center')
            return result | dict(status=READY, anchor=center['pos'], survey={'cells': CELLS, 'focal_cells': focal})
    need(len(rows) == CANDIDATES, 'Incomplete terrain prefix is not exhaustion')
    return result


def read_pinset(path, expected_sha):
    digest(expected_sha)
    raw = read_file(path, 4096)
    need(sha(raw) == expected_sha, 'Unexpected approved pinset bytes')
    pins = decode(raw, 4096, 'pinset')
    fields(pins, ('schema', 'frame_sha256', 'base_protocol_sha256', 'probes_sha256'), 'pinset')
    need(pins['schema'] == PINSET_SCHEMA and pins['frame_sha256'] == FRAME_SHA and
         pins['base_protocol_sha256'] == BASE_PROTOCOL_SHA, 'Wrong pinset/frame/protocol')
    fields(pins['probes_sha256'], SIDES, 'pinset probes')
    for pin in pins['probes_sha256'].values():
        digest(pin)
    need(len(set(pins['probes_sha256'].values())) == 2, 'Expected distinct platform diagnostic JARs')
    return pins['probes_sha256']


def check_source(raw, spec, run_id, result, inputs):
    src = decode(raw, FILES['terrain-source.json'], 'raw multiframe source')
    side = spec['side']
    keys = (*IDENTITY, 'schema', 'world', 'dimension', 'preset', 'phase', 'terrain_sha256', 'loaded_sha256', 'before', 'after')
    fields(src, keys if side == 'forge' else (*keys, 'rb_code_source'), 'raw multiframe source')
    check_identity(src, spec, run_id)
    need(src['schema'] == SOURCE_SCHEMA and src['world'] == f'rb-loose-multi-{run_id}' and
         src['dimension'] == 'minecraft:overworld' and src['preset'] == 'normal' and src['phase'] == PHASE[side] and
         src['terrain_sha256'] == result['terrain_sha256'], 'Wrong source/native phase/world or terrain bytes')
    loaded = ('rb', 'forge', 'ffd', 'probe') if side == 'forge' else ('patched', 'neoforge', 'olympus', 'probe')
    need(src['loaded_sha256'] == {k: inputs[k] for k in loaded}, 'Loaded JAR pins mismatch')
    if side == 'forge':
        pre = dict(game_time=0, day_time=0, players=0, loaded_chunks=0, populated_chunks=0)
        post = pre | dict(loaded_chunks=result['forge_loaded_chunks'])
    else:
        pre = post = dict(game_time=0, server_tick=0, chunk_holders=0, initialized=False)
        path = src['rb_code_source']
        need(type(path) is str and len(path) <= 2048 and
             not any(ord(ch) < 32 for ch in path) and
             re.fullmatch(r'(?:[a-zA-Z]:/|file:/+(?:[a-zA-Z]:/)?)[^:]*?/classes/java/main/?', path.replace('\\', '/')) is not None,
             'Expected a reported absolute, exploded RB code source (host rechecks actual path)')
    for label, expected in (('before', pre), ('after', post)):
        boundary = src[label]
        fields(boundary, expected, f'{side} {label} boundary')
        need(all(type(boundary[k]) is type(v) and boundary[k] == v for k, v in expected.items()),
             f'Wrong {side} native {label} boundary')


def markers(spec, run_id, inputs, result, source_sha):
    common = f'{spec["side"]} {run_id} {FRAME_SHA}'
    return (f'{MARK} BEGIN {common} {inputs["probe"]} {spec["seed_index"]} {spec["seed"]} {spec["band"]}',
            f'{MARK} COMPLETE {common} {result["terrain_sha256"]} {source_sha} {result["status"]} '
            f'{result["candidate_count"]} {result["column_count"]}')


def check_markers(log_raw, expected):
    token = MARK.encode('ascii')
    lines = []
    for line in log_raw.splitlines():
        prefix, found, suffix = line.partition(token)
        if found:
            need(not prefix or prefix.endswith(b' '), 'Malformed or nested native marker')
            lines.append(found + suffix)
            need(len(lines) <= 2, 'Duplicate native marker')
    need(lines == [msg.encode('ascii') for msg in expected], 'Wrong/missing/out-of-order native markers')


def replay(frame, spec, receipt_raw, artifact, probe_sha):
    """Common bytes/provenance envelope replay; platform audit is independent and still required."""
    rec = decode(receipt_raw, RECEIPT_LIMIT, 'multiframe receipt')
    fields(rec, (*IDENTITY, 'schema', 'status', 'inputs_sha256', 'child_pid', 'child_exit_confirmed', 'jvm_exit', 'error', 'files'),
           'multiframe receipt')
    run_id = rec['run_id']
    check_identity(rec, spec, run_id)
    inputs = frame['inputs_sha256'][spec['side']] | {'probe': probe_sha}
    need(rec['schema'] == RECEIPT_SCHEMA and rec['inputs_sha256'] == inputs, 'Wrong receipt schema or fixed input/probe hashes')
    pid, exited, code = (rec[k] for k in ('child_pid', 'child_exit_confirmed', 'jvm_exit'))
    if pid is not None:
        integer(pid, 1, (1 << 32) - 1, 'JVM PID')
    need(type(exited) is bool and exited == (code is not None) and (not exited or pid is not None), 'Invalid exit accounting')
    if code is not None:
        integer(code, -(1 << 31), (1 << 32) - 1, 'JVM exit code')
    status = rec['status']
    need(status in (*ACCEPTED, FAILED) and type(rec['files']) is dict and rec['files'].keys() <= FILES.keys(), 'Invalid receipt status/archive ledger')
    if status == FAILED:
        need(type(rec['error']) is str and 1 <= len(rec['error']) <= 4096 and rec['error'].strip(), 'Failure needs a reason')
    else:
        need(rec['error'] is None and exited and code == 0 and rec['files'].keys() == FILES.keys(),
             'Accepted terrain needs a complete archive and actual normal JVM exit')
    blobs = {}
    for name, pin in rec['files'].items():
        digest(pin)
        raw = artifact(name, FILES[name])
        need(type(raw) is bytes and 0 < len(raw) <= FILES[name] and sha(raw) == pin, f'Wrong archived file bytes: {name}')
        blobs[name] = raw
    binding = lane_ref(spec) | dict(run_id=run_id, receipt_sha256=sha(receipt_raw), probe_sha256=probe_sha)
    if status == FAILED:
        return binding | dict(status=FAILED, reason=rec['error'])
    platform = decode(blobs['platform-receipt.json'], FILES['platform-receipt.json'], 'adapter platform audit')
    need(type(platform) is dict and platform, 'Missing original adapter platform audit')
    result = check_terrain(blobs['terrain.json'], spec, run_id)
    need(status == result['status'], 'Receipt result is not the first qualifying center or true exhaustion')
    source = blobs['terrain-source.json']
    check_source(source, spec, run_id, result, inputs)
    check_markers(blobs['jvm.log'], markers(spec, run_id, inputs, result, sha(source)))
    return binding | result | dict(source_sha256=sha(source), platform_audit_sha256=sha(blobs['platform-receipt.json']))


def archive_replay(frame, spec, receipt, probes):
    need(receipt.name == 'receipt.json' and receipt.parent.name == spec['lane_id'], 'Wrong canonical lane receipt path')
    plain(receipt.parent.parent, stat.S_ISDIR)
    plain(receipt.parent, stat.S_ISDIR)
    raw = read_file(receipt, RECEIPT_LIMIT)
    result = replay(frame, spec, raw, lambda name, limit: read_file(receipt.parent / name, limit), probes[spec['side']])
    need(read_file(receipt, RECEIPT_LIMIT) == raw, 'Receipt changed during replay')
    return result


def aggregate(frame, lanes):
    """Deterministic promotion only after every lane has accepted raw terrain."""
    planned = schedule(frame)
    need(len(lanes) == len(planned) and all(lane_ref(spec) == lane_ref(actual) for spec, actual in zip(planned, lanes, strict=True)),
         'Matrix needs every canonical lane exactly once in schedule order')
    run_counts = Counter(rec['run_id'] for rec in lanes if 'run_id' in rec)
    lanes = [rec if run_counts[rec.get('run_id')] <= 1 else lane_ref(rec) | dict(status='REJECTED', reason='Run ID reused across lanes')
             for rec in lanes]
    index = {(row['seed_index'], row['band'], row['side']): row for row in lanes}
    complete = all(row['status'] in ACCEPTED for row in lanes)
    pairs, promotion = [], []
    for i in range(1, 5):
        for band, _, _ in BANDS:
            pair = {side: index[i, band, side] for side in SIDES}
            statuses = tuple(pair[side]['status'] for side in SIDES)
            status = ('PAIR_TERRAIN_INCOMPLETE' if not all(s in ACCEPTED for s in statuses) else
                      'PAIR_TERRAIN_READY_NOT_OBSERVED' if all(s == READY for s in statuses) else 'PAIR_TERRAIN_UNAVAILABLE')
            pairs.append(dict(seed_index=i, seed=pair['forge']['seed'], band=band, status=status,
                              sides={side: pair[side]['status'] for side in SIDES}))
    if complete:
        for band, _, _ in BANDS:
            chosen = next((p for p in pairs if p['band'] == band and p['status'] == 'PAIR_TERRAIN_READY_NOT_OBSERVED'), None)
            if chosen:
                i = chosen['seed_index']
                order = SIDES if i % 2 else SIDES[::-1]
                promotion.append(dict(seed_index=i, seed=chosen['seed'], band=band, side_order=order,
                                      lanes={side: index[i, band, side] for side in order}))
    status = ('FRAME_INCOMPLETE_NO_PROMOTION' if not complete else
              'FRAME_COMPLETE_TERRAIN_PAIRS_NOT_OBSERVED' if promotion else 'FRAME_COMPLETE_NO_PAIR')
    return dict(status=status, frame_sha256=FRAME_SHA, terrain_only=True, run_authorized=False, expected_lanes=len(planned),
                lane_counts=dict(sorted(Counter(row['status'] for row in lanes).items())), lanes=lanes, pairs=pairs,
                terrain_promotion_only=promotion)


def matrix(frame, root, probes):
    plain(root, stat.S_ISDIR)
    lanes = []
    for spec in schedule(frame):
        directory = root / spec['lane_id']
        try:
            try:
                directory.lstat()
            except FileNotFoundError:
                lanes.append(lane_ref(spec) | dict(status='NOT_RUN'))
                continue
            lanes.append(archive_replay(frame, spec, directory / 'receipt.json', probes))
        except (ValueError, OSError, RecursionError) as exc:
            lanes.append(lane_ref(spec) | dict(status='REJECTED', reason=str(exc)))
    return aggregate(frame, lanes)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='cmd', required=True)
    commands.add_parser('frame', help='verify the frozen bytes and the preregistered coordinates')
    commands.add_parser('schedule', help='list the 24 planned lane identities in fixed order')
    request = commands.add_parser('request', help='read one lane and its exact center/column requests')
    for name in ('verify', 'matrix'):
        cmd = commands.add_parser(name, help='common offline archive replay; no platform audit or authorization')
        cmd.add_argument('--pinset', type=Path, required=True)
        cmd.add_argument('--pinset-sha256', required=True)
        cmd.add_argument('--receipt' if name == 'verify' else '--receipts-root', type=Path, required=True)
    request.add_argument('--side', choices=SIDES, required=True)
    request.add_argument('--seed-index', type=int, required=True)
    request.add_argument('--band', choices=[b[0] for b in BANDS], required=True)
    args = parser.parse_args(argv)
    try:
        frame = read_frame()
        base = dict(frame_sha256=FRAME_SHA, base_protocol_sha256=BASE_PROTOCOL_SHA, requests_sha256=REQUESTS_SHA, run_authorized=False)
        if args.cmd == 'frame':
            result = base | dict(status='REQUESTS_CHECKED_NOT_SURVEYED', frame=frame)
        elif args.cmd == 'schedule':
            result = base | dict(status='SCHEDULE_NOT_LAUNCHED', lanes=[lane_ref(spec) for spec in schedule(frame)])
        elif args.cmd == 'request':
            spec = lane(frame, args.side, args.seed_index, args.band)
            rows = [dict(rank=i, center_xz=center, columns_xz=columns(center))
                    for i, center in enumerate(spec['centers_xz'], 1)]
            result = base | spec | dict(status='REQUEST_ONLY_NOT_SURVEYED', requests=rows)
        else:
            probes = read_pinset(args.pinset, args.pinset_sha256)
            if args.cmd == 'matrix':
                result = matrix(frame, args.receipts_root, probes)
            else:
                spec = next((s for s in schedule(frame) if s['lane_id'] == args.receipt.parent.name), None)
                need(spec is not None, 'Unknown canonical receipt lane')
                result = archive_replay(frame, spec, args.receipt, probes)
            result = base | result | dict(pinset_sha256=args.pinset_sha256, platform_replay_required=True)
    except (ValueError, OSError, RecursionError) as exc:
        print(f'Multiframe input rejected: {exc}', file=sys.stderr)
        return 2
    sys.stdout.buffer.write(canonical(result))
    return 2 if result['status'] in (FAILED, 'REJECTED') or result.get('lane_counts', {}).get('REJECTED') else 0


if __name__ == '__main__':
    sys.exit(main())
