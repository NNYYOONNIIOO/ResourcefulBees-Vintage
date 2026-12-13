"""Pure R89 Forge wire helpers. No registration, process, slot, or archive I/O."""

from pathlib import Path
import re
import runpy


PLAN = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'plan.py'))
DESIGN = '2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1'
FORGE = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
VANILLA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
LAUNCHWRAPPER = '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f'
FFD = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
NS = 'rb-r89-natural-survey/'
ARTIFACTS = ('screen.json', 'shortlist.json', 'exact.json', 'read-prefix.json')
CHILD = 'forge-child.json'
MARKER = b'RB_R89_FORGE '
encode, sha, decode, need = (PLAN[key] for key in ('encode', 'sha', 'decode', 'need'))


def pinned_design(raw):
    plan = PLAN['frozen_design'](DESIGN)
    need(type(raw) is bytes and raw == encode(plan), 'Need the exact frozen R89 design bytes')
    return plan


def forge_lane(plan, lane):
    for row in plan['lanes_in_order']:
        if row['lane'] == lane and row['side'] == 'forge':
            return row
    raise ValueError('Unknown frozen Forge lane')


def request_bytes(design_raw, *, lane, run_id, registration_sha256, port_sha256, sidecar_sha256):
    """Project one child request from independently authorized host inputs; do not mint a registration."""
    row = forge_lane(pinned_design(design_raw), lane)
    need(type(run_id) is str and re.fullmatch('[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}', run_id),
         'Need a canonical lowercase run UUID')
    for pin in (registration_sha256, port_sha256, sidecar_sha256):
        need(type(pin) is str and re.fullmatch('[0-9a-f]{64}', pin), 'Need independent lowercase SHA-256 pins')
    return encode(dict(schema=NS + 'forge-request/v1', design_sha256=DESIGN, registration_sha256=registration_sha256,
                       lane=lane, run_id=run_id, world_seed=row['world_seed'],
                       port_sha256=port_sha256, sidecar_sha256=sidecar_sha256))


def replay_prefix(plan, lane, artifacts):
    raw_screen, raw_shortlist, raw_exact, raw_prefix = (artifacts[name] for name in ARTIFACTS)
    cohort = plan['cohorts'][lane['seed_index'] - 1]
    shortlist, cache = PLAN['shortlist'](cohort, lane, raw_screen)
    need(raw_shortlist == encode(shortlist), 'Shortlist bytes do not match the frozen planner')
    result = PLAN['confirm'](lane, shortlist, cache, raw_exact)
    need(raw_screen == encode(decode(raw_screen)) and raw_exact == encode(decode(raw_exact)), 'Noncanonical projection')
    reads = []

    def read(coords, role):
        x, z = coords
        reads.append({'role': role, 'xz': [x, z], 'chunk': [x // 16, z // 16]})

    for coords in cohort['screen_xz']:
        read(coords, 'surface')
    for finalist in shortlist['finalists'][:result['candidates_checked']]:
        read(finalist['center_xz'], 'center')
        for coords in finalist['new_surface_xz']:
            read(coords, 'surface')
    chunks = {tuple(row['chunk']) for row in reads}
    need(len(chunks) == len(reads) == result['expected_native_reads'] <= plan['budget']['max_native_reads_per_lane']
         and all(cx % 2 == cz % 2 for cx, cz in chunks), 'Unexpected native prefix footprint')
    trace = PLAN['identity'](lane, 'forge-read-prefix') | {
        'screen_sha256': sha(raw_screen), 'shortlist_sha256': sha(raw_shortlist), 'exact_sha256': sha(raw_exact),
        'before_loaded_chunks': 0, 'after_loaded_chunks': len(reads), 'reads': reads,
    }
    need(type(raw_prefix) is bytes and raw_prefix == encode(trace), 'Read prefix bytes do not match the frozen planner')
    return result


def verify_complete(expected_request, *, pid, returncode, forced, originals, log):
    """Check a child bundle after observed exit; not a native admission or trusted host receipt."""
    need(type(pid) is int and 0 < pid <= 2147483647 and type(returncode) is int and returncode == 0 and forced is False,
         'No observed clean child exit')
    need(type(expected_request) is bytes and len(expected_request) <= 4096 and originals['request.json'] == expected_request,
         'Staged request is not the independently projected request')
    request = decode(expected_request)
    request_keys = ('lane', 'run_id', 'registration_sha256', 'port_sha256', 'sidecar_sha256')
    design_raw = originals['design.json']
    need(expected_request == request_bytes(design_raw, **{k: request[k] for k in request_keys}), 'Bad pinned request bytes')
    plan = pinned_design(design_raw)
    lane = forge_lane(plan, request['lane'])
    result = replay_prefix(plan, lane, originals)

    def boundary(count):
        return dict(server_ticks=0, world_time=0, total_world_time=0, server_players=0, world_players=0, loaded_chunks=count)

    files = {name: {'size': len(originals[name]), 'sha256': sha(originals[name])} for name in ARTIFACTS}
    request_sha = sha(expected_request)
    child = encode(dict(
        schema=NS + 'forge-child/v1', status='TERRAIN_COMPLETE_NOT_OBSERVED', observation=PLAN['NOT_OBSERVED'],
        phase='PUBLISH', pid=pid, registration_sha256=request['registration_sha256'], design_sha256=DESIGN,
        request_sha256=request_sha, lane=lane['lane'], run_id=request['run_id'], world_seed=lane['world_seed'],
        save_name='r89-forge-' + request['run_id'],
        loaded_sha256=dict(forge=FORGE, vanilla=VANILLA, launchwrapper=LAUNCHWRAPPER, ffd=FFD,
                           sidecar=request['sidecar_sha256'], port=request['port_sha256']),
        boundaries=dict(before=boundary(0), screen=boundary(plan['budget']['screen_surface_columns_per_lane']),
                        after=boundary(result['expected_native_reads'])), files=files,
    ))
    need(type(originals[CHILD]) is bytes and originals[CHILD] == child, 'Child receipt does not bind the original bundle')
    child_sha = sha(child)
    identity = f"{request_sha} {request['run_id']} {lane['lane']} {pid}"
    expected = [f'BEGIN {identity} {DESIGN}',
                f"SCREEN_SEALED {identity} {files['screen.json']['sha256']} {files['shortlist.json']['sha256']}",
                f'COMPLETE {identity} {child_sha}']
    need(type(log) is bytes and [line for line in log.splitlines() if line.startswith(MARKER)] ==
         [MARKER + line.encode('ascii') for line in expected], 'Missing, extra, or unbound child console transaction')
    return {'status': 'FORGE_CHILD_CONSISTENT_NOT_NATIVE_ADMISSION', 'terrain': result, 'child_sha256': child_sha}
