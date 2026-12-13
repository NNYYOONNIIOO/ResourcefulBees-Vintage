"""Bind future window plans to fully replayed terrain. Read-only; never launches or accepts a window."""

import argparse
import json
from pathlib import Path
import runpy
import stat
import sys
from types import SimpleNamespace

HERE = Path(__file__).resolve().parent
A = SimpleNamespace(**runpy.run_path(str(HERE.parent / 'pairingOffline' / 'audit.py')))
C, F = A.C, A.C.F
REF = runpy.run_path(str(HERE.parents[1] / 'reference' / 'verify.py'))
MANIFEST_SCHEMA = C.NS + '-window-manifest/v1'
PLAN_SCHEMA = C.NS + '-window-plan/v1'
REPLAY_LIMIT, MANIFEST_LIMIT, PLAN_LIMIT = 128 * 1024, 32 * 1024, F['MAX_PLAN_BYTES']
TOOL_LIMIT = {'observer': 32 * 1024 * 1024, 'verifier': 4 * 1024 * 1024}
SCOUT_KEYS = ('run_id', 'probe_sha256', 'receipt_sha256', 'terrain_sha256', 'source_sha256', 'platform_audit_sha256')
DIMENSION = {'forge': 0, 'reference': 'minecraft:overworld'}
STACK = {'forge': F['STACK'], 'reference': REF['STACK26']}


def exact(actual, expected, label):
    # Plain Python equality conflates bool/int/float in decoded JSON, including inside arrays.
    C.need(json.dumps(actual, sort_keys=True, allow_nan=False) == json.dumps(expected, sort_keys=True, allow_nan=False),
           f'{label} does not match the frozen identity')


def pinned(raw, limit, expected_sha, label):
    C.digest(expected_sha)
    obj = C.decode(raw, limit, label)
    C.need(C.sha(raw) == expected_sha, f'{label} does not match the externally pinned bytes')
    return obj


def check_terrain_replay(frame, raw, replay_sha, pinset_sha, probes):
    """Check the approved *export* of pairingOffline replay, not a replacement for replaying raw lanes."""
    report = pinned(raw, REPLAY_LIMIT, replay_sha, 'terrain replay export')
    C.digest(pinset_sha)
    C.need(type(report) is dict and report.get('schema') == A.AUDIT_SCHEMA, 'Require pairingOffline replay, not a plan or common matrix')
    rows, schedule = report.get('lanes'), C.schedule(frame)
    C.need(type(rows) is list and len(rows) == len(schedule), 'Require all 24 terrain lanes')
    for spec, row in zip(schedule, rows, strict=True):
        C.need(type(row) is dict and row.get('status') in C.ACCEPTED and row.get('platform_audit') == 'REPLAYED',
               'Require all 24 common and platform terrain replays')
        exact({key: row.get(key) for key in C.lane_ref(spec)}, C.lane_ref(spec), 'Terrain lane')
        C.uuid(row['run_id'])
        for key in SCOUT_KEYS[1:]:
            C.digest(row[key])
        side = spec['side']
        C.need(row['probe_sha256'] == probes[side], 'Terrain lane uses a different probe pin')
        count = C.integer(row['candidate_count'], 1, C.CANDIDATES, 'Terrain candidate prefix')
        C.integer(row['column_count'], count * C.CELLS, count * C.CELLS, 'Terrain column count')
        if row['status'] == C.READY:
            C.bounds_xyz(row['anchor'], side, True, 'promoted feet block')
            C.need(row['anchor'][::2] == spec['centers_xz'][count - 1], 'Anchor is not the reported candidate')
            C.fields(row['survey'], ('cells', 'focal_cells'), 'Terrain survey')
            C.integer(row['survey']['cells'], C.CELLS, C.CELLS, 'Terrain survey cells')
            C.integer(row['survey']['focal_cells'], C.MIN_PLAINS, C.CELLS, 'Terrain Plains cells')
        else:
            C.need(count == C.CANDIDATES and 'anchor' not in row and 'survey' not in row,
                   'Exhausted terrain cannot supply a window anchor')
    derived = C.aggregate(frame, rows)
    C.need(derived['status'] != 'FRAME_INCOMPLETE_NO_PROMOTION', 'Terrain not promotable (check reused scout run IDs)')
    exact(report, derived | dict(schema=A.AUDIT_SCHEMA, offline_plan_sha256=A.plan(frame)['offline_plan_sha256'],
                                 pinset_sha256=pinset_sha, observation_status='OUT_OF_SCOPE', archived_bytes_only=True),
          'Pairing replay and derived promotion')
    # Use the original selector/order only. No deduced pair for a one-sided or missing anchor.
    promoted = [pair['lanes'][side] for pair in derived['terrain_promotion_only'] for side in pair['side_order']]
    C.need(promoted, 'Complete terrain has no paired anchor; do not plan a window')
    return promoted, {row['run_id'] for row in rows}


def campaign_binding(replay_sha, pinset_sha):
    return dict(frame_sha256=C.FRAME_SHA, base_protocol_sha256=C.BASE_PROTOCOL_SHA,
                terrain_replay_sha256=replay_sha, terrain_pinset_sha256=pinset_sha)


def plan_binding(frame, campaign, row, tools):
    """Fields a future observer plan must agree with. No run UUID chosen here."""
    return (dict(schema=PLAN_SCHEMA) | campaign | C.lane_ref(row) |
            dict(anchor=row['anchor'], survey=row['survey'], scout={key: row[key] for key in SCOUT_KEYS},
                 inputs_sha256=frame['inputs_sha256'][row['side']], tools_sha256=tools[row['side']]))


def check_handoff(frame, *, replay_raw, replay_sha, pinset_sha, probes, manifest_raw, manifest_sha, read_plan, tool_sha):
    """Return frozen bindings after promotion; a successful check is not authorization or host evidence."""
    promoted, used_ids = check_terrain_replay(frame, replay_raw, replay_sha, pinset_sha, probes)
    campaign = campaign_binding(replay_sha, pinset_sha)
    manifest = pinned(manifest_raw, MANIFEST_LIMIT, manifest_sha, 'window manifest')
    fixed = dict(schema=MANIFEST_SCHEMA) | campaign
    C.fields(manifest, (*fixed, 'plans', 'tools_sha256'), 'window manifest')
    exact({key: manifest[key] for key in fixed}, fixed, 'Manifest campaign')
    tools, refs = manifest['tools_sha256'], manifest['plans']
    C.fields(tools, C.SIDES, 'window tools')
    for side in C.SIDES:
        C.fields(tools[side], TOOL_LIMIT, f'{side} window tools')
        for kind, pin in tools[side].items():
            C.digest(pin)
            C.need(tool_sha(side, kind) == pin, f'{side} {kind} bytes do not match the window manifest')
    observers = {tools[side]['observer'] for side in C.SIDES}
    C.need(len(observers) == len(C.SIDES) and not observers.intersection(probes.values()),
           'The two observers must be separate from each other and the terrain probes')
    C.need(type(refs) is list and len(refs) == len(promoted), 'Freeze all and only the promoted window plans together')
    windows = []
    for ref, row in zip(refs, promoted, strict=True):
        lane_id = row['lane_id']
        C.fields(ref, ('lane_id', 'plan_sha256'), 'manifest plan entry')
        C.need(ref['lane_id'] == lane_id, 'Missing, substituted or reordered promoted window')
        plan = pinned(read_plan(lane_id), PLAN_LIMIT, ref['plan_sha256'], f'{lane_id} plan')
        expected = plan_binding(frame, campaign, row, tools)
        C.fields(plan, (*expected, 'run_id', 'world'), f'{lane_id} plan')
        exact({key: plan[key] for key in expected}, expected, f'{lane_id} plan binding')
        run_id = plan['run_id']
        C.uuid(run_id)
        C.need(run_id not in used_ids, 'Window UUID reused across a scout or another window')
        C.need(plan['world'] == 'rb-loose-window-' + run_id, 'Window needs its own canonical save name')
        used_ids.add(run_id)
        windows.append(plan | dict(plan_sha256=ref['plan_sha256']))
    return dict(status='HANDOFF_MATCHED_NOT_OBSERVED', run_authorized=False, windows=windows,
                manifest_sha256=manifest_sha, **campaign)


def inspect_native_sample(bound, sample):
    """Policy kernel for ONE plan-bound witness, after future platform/runtime replay; not a receipt verifier.

    The caller projects fields from one original witness, and independently validates source, host,
    weather/settings, player and process provenance. This kernel issues no accepted sample value.
    """
    identity = {key: bound[key] for key in ('plan_sha256', 'run_id', 'world', 'side', 'seed_index', 'seed', 'band', 'anchor')}
    side, anchor = identity['side'], identity['anchor']
    fixed = identity | dict(status='COMPLETE', dimension=DIMENSION[side])
    C.fields(sample, (*fixed, 'player_uuid', 'ticks', 'joins'), 'single native sample projection')
    exact({key: sample[key] for key in fixed}, fixed, 'Completed native window identity')
    player = sample['player_uuid']
    C.uuid(player)
    start, end = F['tick_window'](sample['ticks'])
    joins = sample['joins']
    C.need(type(joins) is list and len(joins) <= F['MAX_JOINS'], 'Native join limit')
    last, seen = start, {player}
    rb = bats = 0
    for row in joins:
        C.fields(row, ('tick', 'uuid', 'pos', 'biome', 'species', 'stack', 'cancelled', 'end'), 'native join')
        last = C.integer(row['tick'], last, end - 1, 'Join tick outside ordered observation window')
        uid = row['uuid']
        C.uuid(uid)
        C.need(uid not in seen, 'Duplicate join/player UUID')
        seen.add(uid)
        if side == 'forge':
            F['block'](row['pos'], 'Forge join position')
        else:
            REF['xyz'](row['pos'], side, '26.3 join position')
        C.need(sum((row['pos'][i] - anchor[i]) ** 2 for i in (0, 2)) <= F['RADIUS'] ** 2, 'Join outside anchor radius')
        species = row['species']
        C.need(F['resource'](row['biome']) and F['resource'](species) and
               (species == F['BAT'] or species.startswith('resourcefulbees:')), 'Unexpected join species/biome')
        C.need(row['stack'] == STACK[side], 'Wrong continuous native insertion stack for platform')
        C.need(type(row['cancelled']) is bool and row['end'] in ('same_alive', 'missing', 'different', 'not_live'),
               'Invalid tick-end evidence')
        if row['end'] == 'same_alive':
            C.need(not row['cancelled'], 'Cannot confirm a cancelled join')
            if species == F['BAT']:
                bats += 1
            else:
                rb += 1
    result = dict(status='ROW_REPLAY_ONLY', run_id=bound['run_id'], plan_sha256=bound['plan_sha256'],
                  observation_accepted=False)
    if rb or bats:
        return result | dict(control='NATIVE_RB' if rb else 'SAME_WINDOW_BAT',
                             confirmed_rb_rows=rb, confirmed_bat_rows=bats)
    return result | dict(control='NO_CONFIRMED_NATIVE_CONTROL')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('terrain-replay', 'terrain-pinset', 'manifest', *(f'{side}-{kind}' for side in C.SIDES for kind in TOOL_LIMIT)):
        parser.add_argument('--' + name, type=Path, required=True)
    for name in ('terrain-replay', 'terrain-pinset', 'manifest'):
        parser.add_argument('--' + name + '-sha256', required=True)
    args = parser.parse_args(argv)
    try:
        replay, pinset, manifest = (A.canonical_path(p, stat.S_ISREG) for p in (args.terrain_replay, args.terrain_pinset, args.manifest))
        probes = C.read_pinset(pinset, args.terrain_pinset_sha256)

        def read_regular(path, limit):
            return C.read_file(A.canonical_path(path, stat.S_ISREG), limit)

        result = check_handoff(C.read_frame(), replay_raw=C.read_file(replay, REPLAY_LIMIT), replay_sha=args.terrain_replay_sha256,
                               pinset_sha=args.terrain_pinset_sha256, probes=probes, manifest_raw=C.read_file(manifest, MANIFEST_LIMIT),
                               manifest_sha=args.manifest_sha256,
                               read_plan=lambda lane: read_regular(manifest.parent / (lane + '.plan.json'), PLAN_LIMIT),
                               tool_sha=lambda side, kind: C.sha(read_regular(getattr(args, f'{side}_{kind}'), TOOL_LIMIT[kind])))
        sys.stdout.buffer.write(C.canonical(result))
        return 0
    except (OSError, ValueError, KeyError, TypeError, RecursionError) as error:
        print(f'Window handoff rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
