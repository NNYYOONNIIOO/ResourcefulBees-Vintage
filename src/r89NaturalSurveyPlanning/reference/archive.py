"""Seal one R89 reference request or structurally check its originals with the unchanged planner."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import stat
import sys


HERE = Path(__file__).resolve().parent
PLAN = runpy.run_path(str(HERE.parent / 'plan.py'))
PIN = '2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1'
CHECKPOINT = 'createLevels.after_overworld_load.before_is_initialized'
TRACE = ['about_to_start', 'overworld_load_event', CHECKPOINT, 'create_levels_cut', 'server_stop_returned',
         'server_thread_joined', 'save_unlocked', 'client_stop_requested']
QUIET = {'server_tick': 0, 'game_time': 0, 'players': 0, 'initialized': False, 'visible_holders': 0, 'chunk_work': False}
RUN_ID = re.compile(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', re.ASCII)
need, encode, sha = PLAN['need'], PLAN['encode'], PLAN['sha']


def request(lane, run_id):
    need(re.fullmatch(r's0[1-4]-reference', lane) and RUN_ID.fullmatch(run_id), 'Wrong reference lane or canonical run UUID')
    return {'schema': PLAN['schema']('reference-request'), 'design_sha256': PIN, 'lane': lane, 'run_id': run_id}


def raw_file(path, limit):
    info = path.lstat()
    need(stat.S_ISREG(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & 0x400,
         f'Expected ordinary archive file: {path.name}')
    with path.open('rb') as f:
        raw = f.read(limit + 1)
    need(0 < len(raw) <= limit, f'Missing or oversized artifact: {path.name}')
    return raw


def object_from(raw):
    obj = json.loads(raw.decode('utf-8'))
    need(type(obj) is dict and encode(obj) == raw, 'Wrong canonical envelope')
    return obj


def audit(archive):
    design = PLAN['frozen_design'](PIN)
    req_raw = raw_file(archive / 'request.json', 2048)
    req = object_from(req_raw)
    lane_id, run_id = req['lane'], req['run_id']
    need(req == request(lane_id, run_id), 'Wrong reference request')
    lane = next(row for row in design['lanes_in_order'] if row['lane'] == lane_id)
    cohort = design['cohorts'][lane['seed_index'] - 1]
    seed = lane['world_seed']
    start_raw = raw_file(archive / 'reference.start.json', 16 * 1024)
    stop_raw = raw_file(archive / 'reference.stop.json', 8192)
    terrain_raw = raw_file(archive / 'terrain.json', 512 * 1024)
    start, stop, terrain = map(object_from, (start_raw, stop_raw, terrain_raw))
    pid = start['pid']
    need(type(pid) is int and pid > 0, 'Invalid PID')
    identity = {'design_sha256': PIN, 'lane': lane_id, 'world_seed': seed, 'pid': pid}
    for part, row in [('start', start), ('stop', stop), ('preinit-terrain', terrain)]:
        need(encode({key: row[key] for key in identity}) == encode(identity)
             and row['schema'] == PLAN['schema'](f'reference-{part}'), f'Mismatched {part} identity')
        if part != 'preinit-terrain':
            need(row['request_sha256'] == sha(req_raw) and row['run_id'] == run_id and row['save_id'] == 'rb-r89-' + run_id,
                 f'Mismatched {part} request')
    versions = start['loaded_versions']
    sources = start['code_sources']
    need(type(versions) is dict and all(versions.get(k) == v for k, v in
         {'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1', 'olympus': '1.9.5'}.items())
         and type(sources) is dict and set(sources) == {'entry', 'minecraft', 'neoforge'}
         and all(type(v) is str and v for v in sources.values())
         and type(start['runtime_version']) is str and start['runtime_version'].startswith('25.'), 'Missing fixed runtime labels')
    need(terrain['phase'] == 'pre_initialization_noise_column' and terrain['checkpoint'] == CHECKPOINT
         and terrain['evidence'] == 'local_capture_requires_host_attestation' and terrain['observation'] == PLAN['NOT_OBSERVED'],
         'Wrong terrain phase/evidence')
    world = {'save': 'rb-r89-' + run_id, 'dimension': 'minecraft:overworld', 'preset': 'minecraft:normal',
             'structures': True, 'bonus_chest': False, 'height_bounds': [-64, 319],
             'seed_readback': {key: seed for key in ('options', 'level', 'random_state')}}
    need(encode(terrain['world']) == encode(world), 'Wrong native Normal settings/seed readback')
    need(stop['status'] == 'SERVER_STOPPED_CLIENT_STOP_REQUESTED' and stop['trace'] == TRACE
         and stop['checkpoint'] == CHECKPOINT and type(stop['forbidden_attempts']) is int and stop['forbidden_attempts'] == 0
         and stop['start_sha256'] == sha(start_raw) and stop['terrain_sha256'] == sha(terrain_raw), 'Missing or mismatched native stop')
    quiet = encode(QUIET)
    need(all(encode(row[key]) == quiet for row, key in ((terrain, 'before'), (terrain, 'after'),
                                                       (stop, 'before_stop'), (stop, 'after_stop'))), 'Nonquiescent native phase')

    screen, shortlist, exact = (raw_file(archive / f'{lane_id}.{part}.json', 256 * 1024)
                                for part in ('screen', 'shortlist', 'exact'))
    ranked, cache = PLAN['shortlist'](cohort, lane, screen)
    need(shortlist == encode(ranked) and all(terrain[f'{key}_sha256'] == sha(raw) for key, raw in
                                           [('screen', screen), ('shortlist', shortlist), ('exact', exact)]),
         'Wrong raw rank/hash binding')
    result = PLAN['confirm'](lane, ranked, cache, exact)
    rows = PLAN['decode'](exact)['candidates']
    need(encode(terrain['candidates']) == encode(rows)
         and terrain['qualified'] is (result['status'] == PLAN['ANCHOR']), 'Native rows disagree with parent replay')
    expected = [('SCREEN_SURFACE', list(p)) for p in cohort['screen_xz']]
    for pick in ranked['finalists'][:len(rows)]:
        expected.append(('EXACT_CENTER', list(pick['center_xz'])))
        expected.extend(('EXACT_SURFACE', list(p)) for p in pick['new_surface_xz'])
    reads = terrain['reads']
    need(type(reads) is list and len(reads) == len(expected) == result['expected_native_reads']
         and type(terrain['surface_reads']) is int and terrain['surface_reads'] == len(expected) - len(rows)
         and type(terrain['center_reads']) is int and terrain['center_reads'] == len(rows), 'Wrong actual prefix count')
    for row, (phase, point) in zip(reads, expected):
        need(encode(row) == encode({'phase': phase, 'xz': point, 'before': QUIET, 'after': QUIET}), 'Wrong actual native read or boundary')
    return {'status': 'REFERENCE_ARCHIVE_STRUCTURALLY_REPLAYED_NOT_ATTESTED', 'observation': PLAN['NOT_OBSERVED'],
            'pid': pid, 'lane': lane_id, 'run_id': run_id, 'request_sha256': sha(req_raw), 'terrain_sha256': sha(terrain_raw),
            'start_sha256': sha(start_raw), 'stop_sha256': sha(stop_raw), 'parent_projection': result}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    sub = cli.add_subparsers(dest='action', required=True)
    seal = sub.add_parser('request', help='exclusively create one request.json; no slot/engine access')
    seal.add_argument('--lane', required=True)
    seal.add_argument('--run-id', required=True)
    for cmd in (seal, sub.add_parser('audit', help='read-only single-lane replay, not host attestation')):
        cmd.add_argument('--archive', required=True, type=Path)
    args = cli.parse_args()
    try:
        archive = args.archive
        need(archive.is_absolute() and archive == archive.resolve(strict=True) and archive.is_dir(), 'Expected absolute canonical archive directory')
        if args.action == 'request':
            PLAN['frozen_design'](PIN)
            raw = encode(request(args.lane, args.run_id))
            with (archive / 'request.json').open('xb') as f:
                f.write(raw)
                f.flush()
                os.fsync(f.fileno())
            print(sha(raw))
        else:
            sys.stdout.buffer.write(encode(audit(archive)))
    except (OSError, ValueError, KeyError, TypeError, RecursionError) as error:
        print(f'R89 reference archive rejected: {error}', file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    sys.exit(main())
