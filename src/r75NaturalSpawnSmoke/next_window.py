"""Bind the R85 same-seed terrain pair to two native wild-bee observer plans. Offline only."""

import argparse
from io import BytesIO
from pathlib import Path
import runpy
import sys
from uuid import NAMESPACE_URL, uuid5
from zipfile import BadZipFile, ZipFile

import contract as C
import next_frame as N
import next_host as H
import next_window_log as L

FRAME = N.R85_FRAME
SCOUT_READY = 'TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED'
PAIR = 'rb-natural-wild-bee-terrain-pair/v1'
QUEUE = 'rb-natural-wild-bee-window-queue/v1'
PLAN = {'forge': 'rb-forge-open-world-loose-bee-plan/v2',
        'reference': 'rb26-open-world-loose-bee-plan/v2'}
SCOUT_AUDIT = {'forge': 'forge-audit.json', 'reference': 'reference-audit.json'}
OBSERVER = H.HERE.parent / 'openWorldLooseBeeSmoke'
OBSERVER_LIMIT = 8 * 1024 * 1024
ARC_FIELDS = ('run_id', 'status', 'request_sha256', 'receipt_sha256', 'terrain_sha256', 'source_sha256', 'log_sha256')


def paired_terrain(registration_sha256, *, root=None):
    """Recheck the four actual host bundles, without importing any launch adapter."""
    root = H.archive_for_frame(FRAME) if root is None else root
    H.ordinary_directory(root)
    frame = N.frozen_frame(FRAME)
    pins = N.read_registration(N.read_file(root / 'registration.json', N.REG_LIMIT), registration_sha256, FRAME)
    load = N.archive_reader(root)
    entries = {}

    def capture(lane):
        item = load(lane)
        if item is not None:
            entries[lane] = item
        return item

    replay = N.replay_matrix(frame, registration_sha256, pins, capture)
    audits = {}
    for lane in frame['scout_order']:
        row = replay['lanes'][lane]
        if row['status'] in H.SUCCESS:
            req = N.request(frame, registration_sha256, pins, lane)
            # The regular host validator checks its exact request, common receipt and every platform file.
            audits[lane] = H.check_archive_host(root, req, row, entries[lane][0], required=SCOUT_AUDIT[req['side']])
    if replay['status'] != SCOUT_READY:
        return replay, None

    protocol = N.read_file(OBSERVER / 'reference/protocol.json', 8192)
    C.need(C.sha(protocol) == C.PROTOCOL_SHA, 'Shared wild-bee protocol changed')
    selected = replay['terrain_pair']
    return replay, {
        'schema': PAIR, 'frame_sha256': replay['frame_sha256'], 'registration_sha256': registration_sha256,
        'protocol_sha256': C.PROTOCOL_SHA, 'world': frame['world'], 'world_seed': selected['seed'],
        'seed_index': selected['seed_index'], 'scout_inputs_sha256': pins, 'scout_order': frame['scout_order'],
        'lanes': {lane: {name: row[name] for name in ARC_FIELDS} | {'host_sha256': audits[lane]}
                  for lane, row in replay['lanes'].items()},
        'selected': {side: selected[side] | {'lane': f's{selected["seed_index"]:02d}-{side}'} for side in N.SIDES},
    }


def observed_artifact(path, expected, side):
    """Check a separate, pinned v2 observer, never a terrain scout or an old v1 JAR."""
    C.digest(expected, side + ' observer pin')
    C.need(path.is_absolute() and path.resolve(strict=True) == path and path.suffix.lower() == '.jar'
           and not path.is_relative_to(H.SCRATCH), 'Use a stable observer JAR outside the run slot')
    raw = N.read_file(path, OBSERVER_LIMIT)
    C.need(C.sha(raw) == expected, f'{side}: observer SHA-256 differs')
    stock = runpy.run_path(str(OBSERVER / 'windowNavigation/window_plan.py'))
    stock['probe_shape'](BytesIO(raw), side)
    with ZipFile(BytesIO(raw)) as jar:
        classes = [entry for entry in jar.infolist() if entry.filename.endswith('.class') and not entry.is_dir()]
        C.need(len(classes) <= 32 and sum(entry.file_size for entry in classes) <= 512 * 1024,
               'Observer class payload too large')
        parser = (stock['FORGE_PREFIX'] + 'ForgeObserverPlan.class' if side == 'forge'
                  else stock['REFERENCE_PREFIX'] + 'LooseBeeObserver.class')
        C.need(parser in jar.namelist(), f'{side}: v2 observer ABI absent')
        body = jar.read(parser)
        C.need(all(mark in body for mark in (PLAN[side].encode('ascii'), b'world_seed', b'terrain_pair_sha256')),
               f'{side}: v2 observer ABI absent')
        if side == 'reference':
            window_class = stock['REFERENCE_PREFIX'] + 'LooseBeeObserver$Window.class'
            C.need(window_class in jar.namelist() and b'RB26_LOOSE_WINDOW PLAN_FROZEN {} {} {}' in body
                   and b'RB26_LOOSE_WINDOW WINDOW_COMPLETE {} {}' in jar.read(window_class),
                   'Reference v2 requires PID and raw witness hash markers')


def observer_contract(side):
    name = 'contract.py' if side == 'forge' else 'reference/verify.py'
    return runpy.run_path(str(OBSERVER / name))


def bound_plans(pair, observer_sha256):
    """Return canonical emitted bytes; identity is stable for one pair and observer set."""
    C.fields(observer_sha256, N.SIDES, 'observer pins')
    for side, pin in observer_sha256.items():
        C.digest(pin, side + ' observer')
    scout_pins = pair['scout_inputs_sha256']
    C.need(len(set(observer_sha256.values())) == 2 and not (set(observer_sha256.values()) & set(scout_pins.values())),
           'Observation JARs must be distinct from each other and the frozen scout inputs')
    pair_raw = C.encode(pair)
    pair_sha = C.sha(pair_raw)
    payload = {'terrain-pair': pair_raw}
    runs = {}
    for side in N.SIDES:
        candidate = pair['selected'][side]
        uid = uuid5(NAMESPACE_URL, f'{QUEUE}/{pair_sha}/{observer_sha256[side]}/{side}')
        world = f'r85-window-{side}-{uid.hex}'
        plan = {'schema': PLAN[side], 'run_id': str(uid), 'world': world, 'world_seed': pair['world_seed'],
                'anchor': candidate['anchor'], 'survey': {'cells': N.CELLS, 'focal_cells': candidate['plains_columns']},
                'terrain_pair_sha256': pair_sha, 'probe_sha256': observer_sha256[side]}
        if side == 'forge':
            plan['port_sha256'] = scout_pins['forge_port']
        else:
            plan['protocol_sha256'] = pair['protocol_sha256']
            plan['scout_sha256'] = pair['lanes'][candidate['lane']]['terrain_sha256']
        raw = payload[side + '-plan'] = C.encode(plan)
        observer_contract(side)['check_paired_plan'](raw, pair['world_seed'], pair_sha)
        runs[side] = {'run_id': str(uid), 'world': world, 'plan_sha256': C.sha(raw),
                      'probe_sha256': observer_sha256[side], 'scout_lane': candidate['lane']}
    payload['queue'] = C.encode({'schema': QUEUE, 'status': 'PAIR_PLANS_BOUND_NOT_OBSERVED',
                                 'terrain_pair_sha256': pair_sha, 'world_seed': pair['world_seed'],
                                 'order': list(N.SIDES), 'input_mode': 'human-visible', 'runs': runs})
    return payload


def check_witness(pair, payload, side, plan_raw, witness_raw, *, console_raw=None, expected_pid=None):
    C.need(plan_raw == payload[side + '-plan'], 'Plan is not the canonical byte projection of the same-seed pair')
    pair_sha = C.sha(payload['terrain-pair'])
    result = observer_contract(side)['verify_paired'](plan_raw, witness_raw, pair['world_seed'], pair_sha)
    report = {'scope': 'RAW_RECORDER_ONLY', 'side': side, 'terrain_pair_sha256': pair_sha,
              'human_host_acceptance': False, 'paired_acceptance': False, 'recorder': result}
    C.need((console_raw is None) == (expected_pid is None), 'Supply both original console bytes and the retained JVM PID')
    if console_raw is not None:
        report['scope'] = 'RAW_RECORDER_AND_LOG_ONLY'
        report['log'] = L.verify_log(console_raw, plan_raw, witness_raw, side=side,
                                     expected_run_id=result['run_id'], expected_pid=expected_pid)
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    for mode in ('check', 'emit', 'check-witness'):
        child = modes.add_parser(mode)
        child.add_argument('--registration-sha256', required=True)
        if mode != 'check':
            child.add_argument('--forge-port-jar', type=Path, required=True)
            for side in N.SIDES:
                child.add_argument(f'--{side}-observer-jar', type=Path, required=True)
                child.add_argument(f'--{side}-observer-sha256', required=True)
        if mode == 'emit':
            child.add_argument('--part', choices=('queue', 'terrain-pair', 'forge-plan', 'reference-plan'), required=True)
        if mode == 'check-witness':
            child.add_argument('--side', choices=N.SIDES, required=True)
            child.add_argument('--plan', type=Path, required=True)
            child.add_argument('--witness', type=Path, required=True)
            child.add_argument('--console-log', type=Path)
            child.add_argument('--jvm-pid', type=int, help='actual PID from the retained JVM process handle')
    args = parser.parse_args(argv)
    try:
        if args.mode == 'check-witness':
            C.need((args.console_log is None) == (args.jvm_pid is None), 'Supply both --console-log and --jvm-pid')
        replay, pair = paired_terrain(args.registration_sha256)
        if args.mode == 'check' or pair is None:
            if pair is None and args.mode != 'check':
                # A caller redirecting output to a plan never gets a replay JSON instead.
                print(replay['status'] + ': no plan or observation', file=sys.stderr)
            else:
                sys.stdout.buffer.write(C.encode(replay))
            return N.EXIT[replay['status']]
        N.check_jar(args.forge_port_jar, pair['scout_inputs_sha256']['forge_port'], 'frozen Forge Port')
        pins = {}
        for side in N.SIDES:
            pins[side] = getattr(args, side + '_observer_sha256')
            observed_artifact(getattr(args, side + '_observer_jar'), pins[side], side)
        payload = bound_plans(pair, pins)
        if args.mode == 'emit':
            sys.stdout.buffer.write(payload[args.part])
        else:
            console = None if args.console_log is None else N.read_file(args.console_log, 32 * 1024 * 1024)
            result = check_witness(pair, payload, args.side, N.read_file(args.plan, 8192),
                                   N.read_file(args.witness, OBSERVER_LIMIT), console_raw=console, expected_pid=args.jvm_pid)
            sys.stdout.buffer.write(C.encode(result))
        return 0
    except (OSError, ValueError, KeyError, RuntimeError, BadZipFile) as failure:
        print(f'R85 paired window handoff stopped: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
