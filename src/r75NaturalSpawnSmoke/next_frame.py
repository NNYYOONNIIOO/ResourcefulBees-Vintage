"""R75 next Plains frame: reproduce, pin, and cold-replay. Never starts or writes anything."""

import argparse
import hashlib
from pathlib import Path
import stat
import sys

import contract as C

NS = 'rb-r75-natural-next-frame/v1'
FRAME_SHA = '24d87f3ffa64453b2412c0a4b34222d0af8622e8e876419868f6bf72de6d806e'
R85_FRAME = 'r85-spread'
FRAME_HASHES = {
    'next': FRAME_SHA,
    'bootstrap-followup': '00bf338f0ce06e120e0f6f2a1a7593a284b263983a8be8b7ab92001b3176a711',
    R85_FRAME: 'd3ae06284645960624e440fe5130eadd464243cda9140ff552c10444b312eb66',
}
FRAME_IDS = tuple(FRAME_HASHES)
SIDES = ('forge', 'reference')
SEEDS, CENTERS, CELLS, MIN_PLAINS = 2, 24, 52, 39
SPACING, INNER, OUTER = 64, 384, 768
R85_OUTER, R85_MIN_SEPARATION = 1536, 256
SCOUT_MS = 300_000  # per lane, including boot and normal shutdown
OFFSETS = tuple((x, z) for z in range(-112, 113, 32) for x in range(-112, 113, 32)
                if x*x + z*z <= C.RADIUS**2)
PLAINS = 'minecraft:plains'
R50_PORT = 'fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf'
PLATFORMS = {
    'forge': {'version': C.FORGE, 'ffd_version': C.FFD_VERSION, 'ffd_curse_file': C.FFD_CURSE_FILE,
              'fixed_sha256': {'forge': 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d',
                               'ffd': C.FFD_SHA}, 'phase': 'pre_population_native_chunks'},
    'reference': {'version': '26.3', 'neoforge_version': '26.3.0.46-beta', 'rb_version': '2.0.1-alpha.1',
                  'olympus_version': '1.9.5', 'baseline': 'source-rebuild-26.3',
                  'fixed_sha256': {'rb': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
                                   'olympus': 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e',
                                   'patched': 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c',
                                   'neoforge': 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b'},
                  'phase': 'pre_initialization_noise_column'},
}
WORLD = {'dimension': 'minecraft:overworld', 'preset': 'normal', 'structures': True, 'bonus_chest': False}
PINNED_ARTIFACTS = ('forge_port', 'forge_probe', 'reference_probe')
MARK = 'RB_R75_NEXT_SCOUT'
FILES = {'terrain.json': 512 * 1024, 'source.json': 8192, 'jvm.log': 16 * 1024 * 1024}
REG_LIMIT, RECEIPT_LIMIT, JAR_LIMIT = 8192, 16384, 256 * 1024 * 1024
EXIT = {'TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED': 0, 'SCOUT_REJECTED_OR_FAILED': 2,
        'FRAME_INCOMPLETE_NOT_OBSERVED': 3, 'FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED': 4}
REPARSE = getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400)


def schema(part):
    return NS.replace('/v1', f'/{part}/v1')


def frame_sha(frame_id='next'):
    C.need(frame_id in FRAME_IDS, 'Unknown frozen frame ID')
    return FRAME_HASHES[frame_id]


def frame_id_for_sha(digest):
    for frame_id in FRAME_IDS:
        if frame_sha(frame_id) == digest:
            return frame_id
    raise C.ContractError('Unregistered frame SHA-256')


def design_namespace(frame_id='next'):
    C.need(frame_id in FRAME_IDS, 'Unknown frozen frame ID')
    return NS if frame_id == 'next' else f'{NS}/{frame_id}'


def draw(*parts, frame_id='next'):
    return hashlib.sha256('/'.join((design_namespace(frame_id), *map(str, parts))).encode('ascii')).digest()


def columns(center):
    x, z = center
    return [(x + dx, z + dz) for dx, dz in OFFSETS]


def chunks(centers):
    return {(x >> 4, z >> 4) for center in centers for x, z in [center, *columns(center)]}


def design(frame_id='next'):
    """Geometry only: no process, cache, receipt, biome lookup, or previous anchor as an input."""
    spread = frame_id == R85_FRAME
    outer = R85_OUTER if spread else OUTER
    min_separation = R85_MIN_SEPARATION if spread else 0
    lattice = range(-outer, outer + 1, SPACING)
    pool = [(x, z) for z in lattice for x in lattice if INNER <= max(abs(x), abs(z)) <= outer]
    cohorts, order = [], []
    for i in range(1, SEEDS + 1):
        seed = int.from_bytes(draw('world-seed', i, frame_id=frame_id)[:8], 'big', signed=True)

        def rank(p):
            x, z = p
            return draw('center', i, x, z, frame_id=frame_id), z, x

        picked, quota = [], {}
        for x, z in sorted(pool, key=rank):
            q = (x >= 0, z >= 0)
            if quota.get(q, 0) == CENTERS // 4:
                continue
            if min_separation and any(max(abs(x - a), abs(z - b)) < min_separation for a, b in picked):
                continue
            picked.append((x, z))
            quota[q] = quota.get(q, 0) + 1
            if len(picked) == CENTERS:
                break
        footprint = chunks(picked)
        C.need(len(OFFSETS) == CELLS and len(set(picked)) == CENTERS and
               all((x & 1) == (z & 1) for x, z in footprint), 'Unexpected pre-population geometry')
        if spread:
            C.need(len(footprint) == CENTERS * (CELLS + 1), 'R85 survey footprints must not share native chunks')
        cohorts.append({'seed_index': i, 'seed': str(seed), 'centers_xz': [list(p) for p in picked],
                        'forge_chunk_limit': len(footprint)})
        order += [f's{i:02d}-{side}' for side in (SIDES if i % 2 else SIDES[::-1])]
    geometry = {'spacing': SPACING, 'chebyshev_min': INNER, 'chebyshev_max': outer,
                'survey_offsets_xz': [list(p) for p in OFFSETS], 'plains_at_least': MIN_PLAINS}
    if spread:
        geometry['min_center_chebyshev_separation'] = min_separation
    return {'schema': NS, 'status': 'PAPER_ONLY_NOT_SCOUTED', 'base_protocol_sha256': C.PROTOCOL_SHA,
            'world': WORLD, 'platforms': PLATFORMS, 'cohorts': cohorts, 'scout_order': order,
            'geometry': geometry,
            'budget': {'simultaneous_slots': 1, 'attempts_per_lane': 1, 'scout_processes': len(order),
                       'ms_per_scout': SCOUT_MS, 'total_scout_active_ms': len(order) * SCOUT_MS,
                       'candidates_per_lane': CENTERS, 'survey_columns_per_lane': CENTERS * CELLS,
                       'total_centers': len(order) * CENTERS, 'total_survey_columns': len(order) * CENTERS * CELLS,
                       'max_player_pairs': 1, 'max_player_processes': 2},
            'future_player_protocol': {'input': 'human-visible', 'radius': C.RADIUS, 'view_distance': C.VIEW_DISTANCE,
                                       'reference_simulation_distance': 10, 'clear_morning': [0, 1000],
                                       'warmup_ticks': C.WARMUP, 'observed_ticks': C.WINDOW,
                                       'wall_seconds': [300, 600, 1500, 600, 120],
                                       'zero_control': 'confirmed_same_window_native_bat'}}


def frozen_frame(frame_id='next'):
    frame = design(frame_id)
    C.need(C.sha(C.encode(frame)) == frame_sha(frame_id), 'Frozen frame does not reproduce; do not scout')
    return frame


def registration(pins, frame_id='next'):
    C.fields(pins, PINNED_ARTIFACTS, 'release/probe pins')
    for name, value in pins.items():
        C.digest(value, name)
    C.need(pins['forge_port'] != R50_PORT, 'The R50 terrain Port is not a next-frame production binding')
    C.need(len(set(pins.values())) == len(pins), 'The two native adapters and Forge Port must be distinct')
    return {'schema': schema('registration'), 'status': 'PINNED_NOT_SCOUTED', 'frame_sha256': frame_sha(frame_id),
            'forge_ffd_sha256': C.FFD_SHA, 'inputs_sha256': pins}


def read_registration(raw, expected, frame_id='next'):
    C.digest(expected, 'independently registered SHA-256')
    C.need(C.sha(raw) == expected, 'Registration SHA-256 mismatch')
    record = C.decode(raw, REG_LIMIT, 'registration')
    C.fields(record, ('schema', 'status', 'frame_sha256', 'forge_ffd_sha256', 'inputs_sha256'), 'registration')
    C.need(raw == C.encode(registration(record['inputs_sha256'], frame_id)),
           'Wrong registration frame, FFD or canonical bytes')
    return record['inputs_sha256']


def request(frame, registration_sha, pins, lane):
    C.need(lane in frame['scout_order'], 'Unknown lane')
    digest = C.sha(C.encode(frame))
    frame_id_for_sha(digest)
    prefix, side = lane.split('-', 1)
    cohort = frame['cohorts'][int(prefix[1:]) - 1]
    platform = frame['platforms'][side]
    runtime = dict(platform['fixed_sha256'], probe=pins[side + '_probe'])
    if side == 'forge':
        runtime['rb'] = pins['forge_port']
    tag = f'r75nf-{digest[:12]}-{registration_sha[:12]}-{lane}'
    return {'schema': schema('request'), 'frame_sha256': digest, 'registration_sha256': registration_sha,
            'lane': lane, 'side': side, 'seed': cohort['seed'], 'world': frame['world'],
            'scout_save': tag + '-scout', 'candidate_xz': cohort['centers_xz'],
            'survey_offsets_xz': frame['geometry']['survey_offsets_xz'], 'inputs_sha256': runtime,
            'phase': platform['phase'], 'max_wall_ms': SCOUT_MS, 'attempts': 1,
            'plains_at_least': MIN_PLAINS, 'max_candidates': CENTERS,
            'max_chunks': cohort['forge_chunk_limit'] if side == 'forge' else 0}


def plain(path, predicate):
    info = path.lstat()
    C.need(predicate(info.st_mode) and not (getattr(info, 'st_file_attributes', 0) & REPARSE),
           f'Expected ordinary local file or directory: {path}')
    return info


def read_file(path, limit):
    size = plain(path, stat.S_ISREG).st_size
    C.need(0 < size <= limit, f'Invalid size: {path}')
    with path.open('rb') as source:
        raw = source.read(limit + 1)
    C.need(size == len(raw), f'File changed during read: {path}')
    return raw


def check_jar(path, expected, label):
    C.digest(expected, label)
    C.need(path.is_absolute() and path.suffix.lower() == '.jar' and path.resolve(strict=True) == path,
           f'{label}: expected a stable absolute JAR path')
    size = plain(path, stat.S_ISREG).st_size
    C.need(0 < size <= JAR_LIMIT, f'{label}: JAR size outside bounds')
    with path.open('rb') as source:
        digest = hashlib.sha256()
        for block in iter(lambda: source.read(1024 * 1024), b''):
            C.need(source.tell() <= size, f'{label}: JAR grew during read')
            digest.update(block)
        C.need(source.tell() == size and digest.hexdigest() == expected, f'{label}: JAR SHA-256 mismatch')


def check_identity(value, req_sha, run):
    C.need(value['request_sha256'] == req_sha and value['run_id'] == run,
           'Wrong request/run identity (old, foreign-side and cross-seed evidence do not bind)')


def select(raw, req, req_sha, run):
    terrain = C.decode(raw, FILES['terrain.json'], 'raw terrain')
    C.fields(terrain, ('schema', 'request_sha256', 'run_id', 'candidates'), 'raw terrain')
    C.need(terrain['schema'] == schema('terrain'), 'Wrong terrain schema')
    check_identity(terrain, req_sha, run)
    samples = terrain['candidates']
    C.need(type(samples) is list and 1 <= len(samples) <= CENTERS, 'Unexpected candidate prefix size')
    modern = req['side'] == 'reference'
    result = {'candidate_count': len(samples), 'survey_columns': len(samples) * CELLS,
              'terrain_sha256': C.sha(raw)}
    for index, row in enumerate(samples):
        center = req['candidate_xz'][index]
        C.fields(row, ('feet', 'biome', 'standing', 'cells'), 'terrain candidate')
        C.xyz(row['feet'], 'scout foot block', modern=modern, feet=True)
        C.resource(row['biome'], 'scout center biome')
        C.need(row['feet'][::2] == center and row['standing'] in ('dry_clear', 'unsafe'),
               'Off-grid or out-of-order center')
        C.need(type(row['cells']) is list and len(row['cells']) == CELLS, 'Need all 52 cells even for a bad center')
        plains = 0
        for cell, xz in zip(row['cells'], columns(center)):
            C.fields(cell, ('pos', 'biome'), 'terrain column (terrain only)')
            C.xyz(cell['pos'], 'survey surface', modern=modern)
            C.resource(cell['biome'], 'survey biome')
            C.need(tuple(cell['pos'][::2]) == xz, 'Incorrect surface-column order or X/Z')
            plains += cell['biome'] == PLAINS
        if row['standing'] == 'dry_clear' and row['biome'] == PLAINS and plains >= MIN_PLAINS:
            C.need(index + 1 == len(samples), 'Read past first qualifying candidate')
            return result | {'status': 'ANCHOR_READY', 'anchor': row['feet'], 'plains_columns': plains}
    C.need(len(samples) == CENTERS, 'Truncated scout is not terrain exhaustion')
    return result | {'status': 'UNAVAILABLE'}


def boundary(req, count):
    if req['side'] == 'forge':
        native_chunks = len(chunks(req['candidate_xz'][:count]))
        C.need(native_chunks <= req['max_chunks'], 'Forge chunk budget exceeded')
        pre = {'game_time': 0, 'day_time': 0, 'players': 0, 'loaded_chunks': 0, 'populated_chunks': 0}
        return pre, pre | {'loaded_chunks': native_chunks}
    pre = {'game_time': 0, 'server_tick': 0, 'chunk_holders': 0, 'initialized': False}
    return pre, pre.copy()


def check_source(raw, req, req_sha, run, terrain):
    native = C.decode(raw, FILES['source.json'], 'native source')
    pre, post = boundary(req, terrain['candidate_count'])
    expected = {'schema': schema('source'), 'request_sha256': req_sha, 'run_id': run,
                'world': req['world'], 'save': req['scout_save'], 'seed': req['seed'], 'phase': req['phase'],
                'inputs_sha256': req['inputs_sha256'], 'before': pre, 'after': post,
                'terrain_sha256': terrain['terrain_sha256']}
    # Canonical re-encoding compares JSON types as well as values (e.g. false is not 0).
    C.need(C.encode(native) == C.encode(expected), 'Native world, source, input pin or phase boundary mismatch')


def markers(req, req_sha, rec, terrain_sha, source_sha):
    stem = f'{req["lane"]} {rec["run_id"]} {rec["pid"]}'
    return [f'{MARK} BEGIN {stem} {req_sha}', f'{MARK} COMPLETE {stem} {terrain_sha} {source_sha}']


def check_log(raw, expected):
    marker = MARK.encode('ascii')
    found = []
    for line in raw.split(b'\n'):
        prefix, match, tail = line.removesuffix(b'\r').partition(marker)
        if match:
            C.need((not prefix or prefix.endswith(b' ')) and len(found) < 2, 'Malformed/duplicate scout marker')
            found.append(match + tail)
    C.need(found == [v.encode('ascii') for v in expected], 'Missing, reordered or foreign native scout marker')


def replay_lane(req, receipt_raw, artifact):
    rec = C.decode(receipt_raw, RECEIPT_LIMIT, 'host receipt')
    C.fields(rec, ('schema', 'request_sha256', 'run_id', 'save', 'status', 'error', 'pid', 'jvm_exit', 'normal_exit',
                   'start_ms', 'stop_ms', 'fresh_save', 'files_sha256'), 'host receipt')
    req_sha = C.sha(C.encode(req))
    run = rec['run_id']
    C.canonical_uuid(run, 'scout run ID')
    check_identity(rec, req_sha, run)
    C.need(rec['schema'] == schema('receipt') and rec['save'] == req['scout_save'], 'Wrong receipt schema or scout save')
    start = C.integer(rec['start_ms'], 0, 2**53 - 2, 'host start')
    stop = C.integer(rec['stop_ms'], start + 1, 2**53 - 1, 'host stop')
    if rec['pid'] is not None:
        C.integer(rec['pid'], 1, 2**32 - 1, 'child PID')
    if rec['jvm_exit'] is not None:
        C.need(rec['pid'] is not None, 'JVM exit without process identity')
        C.integer(rec['jvm_exit'], -(2**31), 2**32 - 1, 'JVM exit')
    C.need(type(rec['normal_exit']) is bool and (not rec['normal_exit'] or rec['jvm_exit'] == 0),
           'Normal exit needs confirmed process exit zero')
    C.need(type(rec['fresh_save']) is bool, 'Missing fresh-save audit state')
    ledger = rec['files_sha256']
    C.need(type(ledger) is dict and ledger.keys() <= FILES.keys(), 'Unknown host archive artifact')
    blobs = {}
    for name, pin in ledger.items():
        C.digest(pin, name)
        raw = artifact(name, FILES[name])
        C.need(type(raw) is bytes and 0 < len(raw) <= FILES[name] and C.sha(raw) == pin, f'{name}: SHA-256 mismatch')
        blobs[name] = raw
    identity = {'run_id': run, 'request_sha256': req_sha, 'receipt_sha256': C.sha(receipt_raw),
                'start_ms': start, 'stop_ms': stop}
    if rec['status'] == 'FAILED':
        C.need(type(rec['error']) is str and 0 < len(rec['error']) <= 512 and rec['error'].strip(), 'Missing failure reason')
        return identity | {'status': 'FAILED', 'reason': rec['error']}
    C.need(rec['status'] == 'COMPLETE' and rec['error'] is None and rec['fresh_save']
           and rec['normal_exit'] and ledger.keys() == FILES.keys(),
           'Successful terrain requires a fresh save, complete files and confirmed normal exit')
    C.need(stop - start <= req['max_wall_ms'], 'Scout wall budget exceeded, not a completed lane')
    result = select(blobs['terrain.json'], req, req_sha, run)
    check_source(blobs['source.json'], req, req_sha, run, result)
    source_sha = C.sha(blobs['source.json'])
    check_log(blobs['jvm.log'], markers(req, req_sha, rec, result['terrain_sha256'], source_sha))
    return identity | result | {'source_sha256': source_sha, 'log_sha256': ledger['jvm.log']}


def replay_matrix(frame, reg_sha, pins, load):
    rows, seen = {}, set()
    last_stop, blocked = 0, False
    for lane in frame['scout_order']:
        req = request(frame, reg_sha, pins, lane)
        try:
            evidence = load(lane)
            if evidence is None:
                row = {'status': 'NOT_RUN'}
            else:
                C.need(not blocked, 'Archived lane follows a missing/failed/rejected predecessor')
                row = replay_lane(req, *evidence)
                C.need(row['run_id'] not in seen and row['start_ms'] >= last_stop,
                       'Duplicate run UUID or overlapping/out-of-order scout slot')
                seen.add(row['run_id'])
                last_stop = row['stop_ms']
        except (OSError, ValueError, KeyError, RecursionError) as failure:
            row = {'status': 'REJECTED', 'reason': str(failure)}
        rows[lane] = row
        blocked = blocked or row['status'] not in ('ANCHOR_READY', 'UNAVAILABLE')
    result = {'schema': schema('replay'), 'frame_sha256': C.sha(C.encode(frame)),
              'registration_sha256': reg_sha, 'lanes': rows,
              'terrain_pair': None, 'window_state': 'NOT_OBSERVED_NO_LAUNCH_PLAN'}
    statuses = {row['status'] for row in rows.values()}
    if statuses & {'FAILED', 'REJECTED'}:
        return result | {'status': 'SCOUT_REJECTED_OR_FAILED'}
    if 'NOT_RUN' in statuses:
        return result | {'status': 'FRAME_INCOMPLETE_NOT_OBSERVED'}
    for i in range(1, SEEDS + 1):
        cohort = {side: f's{i:02d}-{side}' for side in SIDES}
        if all(rows[key]['status'] == 'ANCHOR_READY' for key in cohort.values()):
            pair = {'seed': frame['cohorts'][i - 1]['seed'], 'seed_index': i}
            for side, key in cohort.items():
                row = rows[key]
                pair[side] = {name: row[name] for name in ('anchor', 'plains_columns', 'receipt_sha256', 'request_sha256')}
            return result | {'status': 'TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED', 'terrain_pair': pair}
    return result | {'status': 'FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED'}


def archive_reader(root):
    C.need(root.is_absolute() and root.resolve(strict=True) == root, 'Use an existing absolute archive path')
    plain(root, stat.S_ISDIR)

    def load(lane):
        path = root / lane
        try:
            plain(path, stat.S_ISDIR)
        except FileNotFoundError:
            return None
        return read_file(path / 'receipt.json', RECEIPT_LIMIT), lambda name, limit: read_file(path / name, limit)

    return load


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    modes.add_parser('frame', help='reproduce the source-frozen paper frame')
    seal = modes.add_parser('freeze', help='emit a pre-scout registration from independently pinned local JARs')
    seal.add_argument('--ffd-jar', required=True, type=Path)
    for name in PINNED_ARTIFACTS:
        option = '--' + name.replace('_', '-')
        seal.add_argument(option + '-jar', required=True, type=Path)
        seal.add_argument(option + '-sha256', required=True)
    for mode in ('request', 'replay'):
        sub = modes.add_parser(mode, help='emit one blind request' if mode == 'request' else 'cold-replay the ordered archive')
        sub.add_argument('--registration', required=True, type=Path)
        sub.add_argument('--registration-sha256', required=True)
        if mode == 'request':
            sub.add_argument('--lane', required=True)
        else:
            sub.add_argument('--archive', required=True, type=Path)
    for sub in modes.choices.values():
        sub.add_argument('--frame', choices=FRAME_IDS, default='next')
    args = parser.parse_args(argv)
    try:
        frame = frozen_frame(args.frame)
        if args.mode == 'frame':
            result = frame
        elif args.mode == 'freeze':
            pins = {name: getattr(args, name + '_sha256') for name in PINNED_ARTIFACTS}
            result = registration(pins, args.frame)
            check_jar(args.ffd_jar, C.FFD_SHA, 'official FFD 1.7.1 / 9983436')
            for name, expected in pins.items():
                check_jar(getattr(args, name + '_jar'), expected, name)
        else:
            reg_sha = args.registration_sha256
            pins = read_registration(read_file(args.registration, REG_LIMIT), reg_sha, args.frame)
            if args.mode == 'request':
                result = request(frame, reg_sha, pins, args.lane)
            else:
                result = replay_matrix(frame, reg_sha, pins, archive_reader(args.archive))
        sys.stdout.buffer.write(C.encode(result))
        return EXIT[result['status']] if args.mode == 'replay' else 0
    except (OSError, ValueError, KeyError, RecursionError) as failure:
        print(f'R75 next-frame gate rejected: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
