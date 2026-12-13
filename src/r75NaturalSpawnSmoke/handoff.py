"""Gate and freeze the manual R75 single-slot queue from archived blind terrain. Never launches."""

import argparse
from pathlib import Path
import re
import runpy
import sys
from uuid import uuid4
from zipfile import BadZipFile

import contract as C
import provision as P

HERE = Path(__file__).resolve().parent
NAV = runpy.run_path(str(HERE.parent / 'openWorldLooseBeeSmoke/windowNavigation/window_plan.py'))
REF, WORK = NAV['REF'], NAV['WORK']
READY = 'PAIR_INPUTS_READY_NOT_OBSERVED'
BLOCKED = 'PAIR_BLOCKED_NOT_OBSERVED'
LANES = ('forge', 'reference')
FFD_JAR = (WORK / 'inputs/maven/curse/maven/farmers-future-delight-1637097'
           / C.FFD_CURSE_FILE / f'farmers-future-delight-1637097-{C.FFD_CURSE_FILE}.jar')


def status(archives, port):
    """An exhausted scout or a stale Port pin is a blocker, not a window with zero arrivals."""
    blockers = [f'{side.upper()}_NO_QUALIFYING_ANCHOR' for side in LANES
                if archives[side]['selection']['status'] != 'ANCHOR_READY']
    if archives['forge']['selection']['artifacts']['rb'] != port['sha256']:
        blockers.append('FORGE_TERRAIN_PORT_SHA_MISMATCH')
    return (BLOCKED if blockers else READY), blockers


def checked_archives(args):
    result, scouts = {}, {}
    for side in LANES:
        expected = getattr(args, side + '_receipt_sha256')
        C.digest(expected, side + ' receipt SHA-256')
        receipt = getattr(args, side + '_receipt')
        NAV['real_file'](receipt)
        C.need(NAV['file_sha'](receipt) == expected, f'{side} terrain receipt differs from the independently recorded hash')
        result[side], scouts[side] = NAV['archive'](side, receipt)
        C.need(result[side]['receipt_sha256'] == expected, f'{side} receipt changed during preflight')
    return result, scouts


def checked_inputs(args):
    archives, scouts = checked_archives(args)
    ffd = NAV['checked_jar'](FFD_JAR, C.FFD_SHA, 'official FFD 1.7.1 / 9983436')
    port = NAV['checked_jar'](args.port_jar, args.port_sha256, 'Forge release Port')
    probe = NAV['checked_jar'](args.probe_jar, args.probe_sha256, 'R75 SRG observer')
    raw_probe = P.read(args.probe_jar, 8 * 1024 * 1024, 'R75 SRG observer')
    C.need(P.validate_probe_jar(raw_probe) == probe['sha256'], 'R75 observer changed during preflight')
    check_status, blockers = status(archives, port)
    return {'status': check_status, 'blockers': blockers, 'seed': C.SEED, 'protocol_sha256': C.PROTOCOL_SHA,
            'order': list(LANES), 'input_mode_intent': 'human-visible', 'slot': str(WORK / 'run/rb-active-instance'),
            'terrain': archives, 'forge_port': port, 'forge_probe': probe, 'ffd': ffd}, scouts, raw_probe


def pair_files(inputs, scouts, raw_probe, reference_probe):
    """Freeze only the existing two plan ABIs, with the archive hashes alongside."""
    C.need(inputs['status'] == READY, 'Cannot freeze the queue: ' + ', '.join(inputs['blockers']))
    files = {'protocol.json': P.read(REF['PROTOCOL'], 8192, 'frozen protocol'), 'reference-scout.json': scouts['reference'],
             'forge-scout.json': scouts['forge']}
    C.need(C.sha(files['protocol.json']) == C.PROTOCOL_SHA, 'Shared protocol changed during planning')
    provision_inputs = dict(forge_scout=scouts['forge'], reference_scout=scouts['reference'], probe_jar=raw_probe)
    for side, probe in (('forge', inputs['forge_probe']), ('reference', reference_probe)):
        uid = uuid4()
        raw = REF['encode'](REF['make_plan'](scouts[side], side, str(uid), f'r75-{side}-{uid.hex}', probe['sha256']))
        files[f'{side}-plan.json'] = provision_inputs[f'{side}_plan'] = raw
    files['forge-binding.json'] = provision_inputs['forge_binding'] = REF['encode'](
        REF['forge_binding'](provision_inputs['forge_plan'], scouts['forge']))
    files['plan.json'], pair = P.fixture_files(provision_inputs)
    files['pair.json'] = C.encode(pair)
    queue = inputs | {'schema': 'rb-r75-natural-spawn-single-slot-queue/v1',
                      'status': 'QUEUE_FROZEN_NOT_OBSERVED', 'reference_probe': reference_probe,
                      'pair_id': pair['pair_id'], 'files_sha256': {name: C.sha(raw) for name, raw in files.items()}}
    return files, queue


def publish(directory, files, queue):
    # No runtime or save directories here: the only writes are new archive inputs.
    C.need(directory.parent == WORK / 'receipts' and re.fullmatch(r'r75-[a-z0-9][a-z0-9-]{0,74}', directory.name)
           and directory.parent.resolve(strict=True) == directory.parent,
           'Use a new absolute r75-* child of the existing validation receipts directory')
    directory.mkdir()
    for name, raw in (*files.items(), ('queue.json', C.encode(queue))):
        with (directory / name).open('xb') as dest:
            dest.write(raw)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='mode', required=True)
    for mode in ('check', 'prepare'):
        p = sub.add_parser(mode)
        for side in LANES:
            p.add_argument(f'--{side}-receipt', type=Path, required=True)
            p.add_argument(f'--{side}-receipt-sha256', required=True)
        for kind in ('port', 'probe'):
            p.add_argument(f'--{kind}-jar', type=Path, required=True)
            p.add_argument(f'--{kind}-sha256', required=True)
        if mode == 'prepare':
            p.add_argument('--reference-probe-jar', type=Path, required=True)
            p.add_argument('--reference-probe-sha256', required=True)
            p.add_argument('--output-dir', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        result, scouts, raw_probe = checked_inputs(args)
        if args.mode == 'prepare':
            C.need(result['status'] == READY, 'Cannot freeze the queue: ' + ', '.join(result['blockers']))
            reference_probe = NAV['checked_jar'](args.reference_probe_jar, args.reference_probe_sha256, '26.3 window observer')
            NAV['probe_shape'](args.reference_probe_jar, 'reference')
            C.need(NAV['file_sha'](args.reference_probe_jar) == reference_probe['sha256'],
                   '26.3 observer changed during preflight')
            files, result = pair_files(result, scouts, raw_probe, reference_probe)
            publish(args.output_dir, files, result)
        sys.stdout.buffer.write(C.encode(result))
        return 0
    except (OSError, ValueError, KeyError, RecursionError, BadZipFile) as failure:
        print(f'R75 single-slot queue rejected: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
