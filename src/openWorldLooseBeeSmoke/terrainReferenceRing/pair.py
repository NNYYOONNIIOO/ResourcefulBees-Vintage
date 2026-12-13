"""Replay outer-ring terrain receipts and check draft v2 window bindings; never launch."""

import argparse
from pathlib import Path
import re
import runpy
import sys
from zipfile import BadZipFile

import run_ring as modern

V, WORK, FRAME_SHA = modern.V, modern.WORK, modern.FRAME_SHA
F, need = V['F'], V['need']
NAV = runpy.run_path(str(modern.HERE.parent / 'windowNavigation/window_plan.py'))
FORGE_PROBE_SHA = '4c3adf10d43e3f2095c0848c2b119336d996086785c750d05f128902c5b40d23'
REFERENCE_PLAN = 'rb26-open-world-loose-bee-plan/v2'
PAIR_BINDING = 'rb-open-world-loose-bee-ring-window-pair-binding/v2'
READY = 'PAIR_TERRAIN_READY_NOT_OBSERVED'
UNAVAILABLE = 'PAIR_TERRAIN_UNAVAILABLE'


def archived(side, receipt):
    root = WORK / 'receipts'
    if side == 'forge':
        need(receipt.parent == root, 'Expected the canonical Forge ring receipt')
        terrain = receipt.with_suffix('.terrain.json')
        verifier = runpy.run_path(str(modern.HERE.parent / 'terrainForgeRing/ring_runner.py'))['adapter']()['verify']
        expected_probe = FORGE_PROBE_SHA
    else:
        need(side == 'reference' and receipt.parent.parent == root and receipt.name == 'receipt.json',
             'Expected the canonical modern ring receipt')
        terrain = receipt.with_name('terrain.json')
        verifier = modern.adapter()['verify']
        expected_probe = modern.PROBE_SHA
    read = modern.ORIGINAL['raw_file']
    receipt_raw = read(receipt, 128 * 1024)
    verified = verifier(receipt)
    proof = V['decode'](receipt_raw, 128 * 1024, f'{side} ring receipt')
    scout_probe = proof['inputs_sha256']['probe'] if side == 'forge' else proof['probe_sha256']
    need(scout_probe == expected_probe, f'{side}: unexpected terrain scout pin')
    raw = read(terrain, V['MAX_SCOUT_BYTES'])
    outcome = modern.RING['check_terrain'](raw, side, modern.frame()[1])
    need(verified == outcome and read(receipt, 128 * 1024) == receipt_raw, 'Receipt or archived terrain changed during replay')
    F['canonical_uuid'](proof['run_id'])
    return dict(selection=outcome, receipt_sha256=V['sha'](receipt_raw), scout_run_id=proof['run_id'],
                scout_probe_sha256=scout_probe, receipt=str(receipt), terrain=str(terrain))


def terrain_pair(forge, reference):
    for side, lane in (('forge', forge), ('reference', reference)):
        result = lane['selection']
        need(result['side'] == side and result['frame_sha256'] == FRAME_SHA
             and result['status'] in modern.ORIGINAL['STATUS'], 'Expected two verified lanes of the same ring')
    need(forge['scout_run_id'] != reference['scout_run_id'], 'Scout runs must be separate fresh worlds')
    missing = [side for side, lane in (('forge', forge), ('reference', reference))
               if lane['selection']['status'] != 'ANCHOR_READY']
    return dict(status=UNAVAILABLE if missing else READY, frame_sha256=FRAME_SHA,
                protocol_sha256=V['PROTOCOL_SHA'], world_seed=V['SEED'], unavailable_lanes=missing,
                forge=forge, reference=reference)


def checked_plans(pair, forge_raw, ref_raw):
    need(pair['status'] == READY and pair['frame_sha256'] == FRAME_SHA, 'No pair of qualifying ring anchors')
    forge = F['check_plan'](forge_raw)
    reference = V['decode'](ref_raw, F['MAX_PLAN_BYTES'], 'draft modern ring plan')
    F['fields'](reference, ('schema', 'protocol_sha256', 'frame_sha256', 'scout_sha256', 'run_id', 'world',
                            'anchor', 'survey', 'probe_sha256'), 'draft modern ring plan')
    need(reference['schema'] == REFERENCE_PLAN and reference['protocol_sha256'] == V['PROTOCOL_SHA']
         and reference['frame_sha256'] == FRAME_SHA, 'Expected the outer-ring v2 draft; do not convert to legacy v1')
    F['canonical_uuid'](reference['run_id'])
    F['digest'](reference['probe_sha256'])
    F['digest'](reference['scout_sha256'])
    V['xyz'](reference['anchor'], 'reference', 'reference feet', feet=True)
    F['fields'](reference['survey'], ('cells', 'focal_cells'), 'reference survey')
    F['integer'](reference['survey']['cells'], 52, 52, 'reference survey cells')
    F['integer'](reference['survey']['focal_cells'], 39, 52, 'reference survey Plains cells')
    for side, plan in (('forge', forge), ('reference', reference)):
        need(type(plan['world']) is str and re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}', plan['world'])
             and not plan['world'].endswith('.'), f'{side}: invalid fresh save ID')
        selection = pair[side]['selection']
        need(plan['anchor'] == selection['anchor'] and plan['survey'] == selection['survey'],
             f'{side}: plan must use the side’s own first qualifying anchor and survey')
    need(forge['port_sha256'] == pair['forge']['selection']['artifacts']['rb'], 'Forge plan changed terrain-pinned Port')
    need(reference['scout_sha256'] == pair['reference']['selection']['terrain_sha256'],
         'Reference plan does not bind exact archived terrain bytes')
    need(len({forge['run_id'], reference['run_id'], pair['forge']['scout_run_id'], pair['reference']['scout_run_id']}) == 4,
         'Window and scout run IDs must all be distinct')
    need(forge['world'].casefold() != reference['world'].casefold()
         and all(not plan['world'].casefold().startswith('rb26-loose-terrain-') for plan in (forge, reference)),
         'Each window needs its own fresh save ID, not a scout save')
    return forge, reference


def binding(pair, forge_raw, ref_raw, port_jar, forge_observer):
    forge, reference = checked_plans(pair, forge_raw, ref_raw)
    port = NAV['checked_jar'](port_jar, forge['port_sha256'], 'Terrain-bound Forge Port')
    obs = NAV['checked_jar'](forge_observer, forge['probe_sha256'], 'Forge window observer')
    NAV['probe_shape'](forge_observer, 'forge')
    protocol = V['check_protocol']()
    result = dict(schema=PAIR_BINDING, status='PAIR_PLAN_BINDINGS_VALID_NOT_RUNNABLE', frame_sha256=FRAME_SHA,
                  protocol_sha256=V['PROTOCOL_SHA'], world_seed=V['SEED'], input_mode_intent='human-visible',
                  fresh_saves_required=True, settings=protocol['settings'], window=protocol['window'],
                  wall_budget_seconds=protocol['wall_budget_seconds'],
                  blocker='Reference v2 window observer and corresponding witness replay not implemented; not a launch or observation')
    for side, raw, plan in (('forge', forge_raw, forge), ('reference', ref_raw, reference)):
        lane = pair[side]
        result[side] = dict(receipt_sha256=lane['receipt_sha256'], terrain_sha256=lane['selection']['terrain_sha256'],
                            scout_probe_sha256=lane['scout_probe_sha256'], plan_sha256=V['sha'](raw),
                            window_probe_sha256=plan['probe_sha256'], anchor=plan['anchor'], survey=plan['survey'])
    result['forge']['checked_artifacts'] = dict(port=port, observer=obs)
    result['reference']['window_probe_verified'] = False
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='mode', required=True)
    for name in ('terrain', 'check-plans'):
        cmd = sub.add_parser(name)
        for side in ('forge', 'reference'):
            cmd.add_argument(f'--{side}-receipt', type=Path, required=True)
    for name in ('forge-plan', 'reference-plan', 'port-jar', 'forge-observer'):
        cmd.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        pair = terrain_pair(archived('forge', args.forge_receipt), archived('reference', args.reference_receipt))
        if args.mode == 'check-plans':
            read = modern.ORIGINAL['raw_file']
            pair = binding(pair, read(args.forge_plan, F['MAX_PLAN_BYTES']), read(args.reference_plan, F['MAX_PLAN_BYTES']),
                           args.port_jar, args.forge_observer)
        sys.stdout.buffer.write(V['encode'](pair))
        return 0
    except (ValueError, OSError, KeyError, TypeError, RecursionError, BadZipFile) as error:
        print(f'Ring pair rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
