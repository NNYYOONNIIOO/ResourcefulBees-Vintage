"""Offline, read-only Plains multiframe pairing audit. No launcher, slot, or observation output."""

import argparse
from json import dumps
from pathlib import Path
import runpy
import stat
import subprocess
import sys
from types import SimpleNamespace

HERE = Path(__file__).resolve().parent
SHARED = HERE.parent
VALIDATION = SHARED.parents[4] / 'work' / 'forge-validation'
RECEIPTS = VALIDATION / 'receipts'
C = SimpleNamespace(**runpy.run_path(str(SHARED / 'contract.py')))
PLAN_SCHEMA = 'rb-open-world-loose-bee-multiframe-offline-plan/v1'
AUDIT_SCHEMA = 'rb-open-world-loose-bee-multiframe-offline-audit/v1'
ADAPTERS = {side: SHARED / side / 'run.py' for side in C.SIDES}
REFERENCE_PROBE = VALIDATION / 'tools/rb26-open-world-loose-bee-multiframe-terrain.jar'
DEFAULT_CLIENT = Path(r'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
DEFAULT_JAVA = Path(r'D:\java25')
OUTPUT_LIMIT = 128 * 1024
LANE_ERRORS = (OSError, ValueError, KeyError, TypeError, RecursionError, subprocess.SubprocessError)


def plan(frame):
    schedule = C.schedule(frame)
    lanes = [dict(ordinal=ordinal, **C.lane_ref(spec)) for ordinal, spec in enumerate(schedule, 1)]
    body = dict(schema=PLAN_SCHEMA, status='PREREGISTERED_NOT_SURVEYED', layer=frame['layer'], frame_sha256=C.FRAME_SHA,
                requests_sha256=C.REQUESTS_SHA, base_protocol_sha256=C.BASE_PROTOCOL_SHA, terrain_only=True,
                run_authorized=False, expected_lanes=len(lanes), expected_cohorts=len(lanes) // len(C.SIDES),
                survey=frame['survey'], stops=frame['stops'], lanes=lanes)
    return body | dict(offline_plan_sha256=C.sha(C.canonical(body)))


def verify_platform_result(spec, shared, platform, pinset_sha):
    C.need(type(platform) is dict and all(key in platform for key in shared), 'Platform result is missing the common raw-byte binding')
    # JSON encoding also distinguishes false/0, integer/float, and preserves types of nested fields.
    for key, value in shared.items():
        C.need(dumps(platform[key], sort_keys=True, allow_nan=False) == dumps(value, sort_keys=True, allow_nan=False),
               f'Common versus platform result mismatch: {key}')
    if spec['side'] == 'forge':
        C.need(platform.get('forge_platform_audit') == 'REPLAYED', 'Forge platform audit did not replay')
    else:
        C.need(platform.get('platform_replayed') is True and platform.get('pinset_sha256') == pinset_sha,
               '26.3 platform audit did not replay under the approved pinset')


def review(frame, pinset_sha, common_read, platform_read):
    """Read the frozen lanes once in review order and use the unchanged shared promotion selector."""
    rows = []
    for spec in C.schedule(frame):
        lane = C.lane_ref(spec)
        shared, phase = None, 'common'
        try:
            shared = common_read(spec)
            if shared is None:
                row = lane | dict(status='NOT_RUN')
            elif shared['status'] == C.FAILED:
                row = shared  # A recorded failure is not terrain exhaustion and needs no success adapter.
            else:
                C.need(shared['status'] in C.ACCEPTED, 'Unexpected common terrain outcome')
                phase = 'platform'
                verify_platform_result(spec, shared, platform_read(spec), pinset_sha)
                row = shared | dict(platform_audit='REPLAYED')
        except LANE_ERRORS as error:
            # Retain a common-verified UUID for the duplicate-ID check, but not success counts/anchor.
            run_id = {'run_id': shared['run_id']} if shared is not None and 'run_id' in shared else {}
            row = lane | run_id | dict(status='REJECTED', reason=f'{phase}: {error}'[:1024])
        rows.append(row)
    return C.aggregate(frame, rows) | dict(schema=AUDIT_SCHEMA, offline_plan_sha256=plan(frame)['offline_plan_sha256'],
            pinset_sha256=pinset_sha, observation_status='OUT_OF_SCOPE', archived_bytes_only=True)


def canonical_path(path, mode):
    C.need(path.is_absolute() and path == path.resolve(strict=True), f'Expected absolute canonical path: {path}')
    C.plain(path, mode)
    return path


def adapter_argv(spec, receipt, args):
    cmd = [sys.executable, '-B', str(ADAPTERS[spec['side']]), 'verify', '--receipt', str(receipt),
           '--pinset', str(args.pinset), '--pinset-sha256', args.pinset_sha256]
    if spec['side'] == 'reference':
        cmd.extend(('--probe-jar', str(args.reference_probe_jar), '--java-home', str(args.java_home),
                    '--client-jar', str(args.client_jar)))
    return cmd


def platform_verify(spec, receipt, args):
    command = adapter_argv(spec, receipt, args)
    result = subprocess.run(command, cwd=SHARED, stdin=subprocess.DEVNULL, capture_output=True, timeout=180)
    detail = result.stderr[-1024:].decode('utf-8', errors='replace').strip()
    C.need(result.returncode == 0, f'{spec["side"]} verify exit {result.returncode}: {detail}')
    return C.decode(result.stdout, OUTPUT_LIMIT, 'platform verifier stdout')


def audit_archive(frame, args):
    root = canonical_path(args.receipts_root, stat.S_ISDIR)
    canonical_path(RECEIPTS, stat.S_ISDIR)
    C.need(root.parent == RECEIPTS, 'Expected a main-owned campaign directly under validation receipts/')
    canonical_path(args.pinset, stat.S_ISREG)
    probes = C.read_pinset(args.pinset, args.pinset_sha256)
    checked_receipts = {}

    def read_common(spec):
        directory = root / spec['lane_id']
        try:
            directory.lstat()
        except FileNotFoundError:
            return None
        canonical_path(directory, stat.S_ISDIR)
        receipt = directory / 'receipt.json'
        common = C.archive_replay(frame, spec, receipt, probes)
        checked_receipts[spec['lane_id']] = (receipt, common['receipt_sha256'])
        return common

    def read_platform(spec):
        receipt, checked_sha = checked_receipts[spec['lane_id']]
        result = platform_verify(spec, receipt, args)
        C.need(C.sha(C.read_file(receipt, C.RECEIPT_LIMIT)) == checked_sha, 'Common receipt changed after adapter replay')
        return result

    result = review(frame, args.pinset_sha256, read_common, read_platform)
    C.need(C.read_pinset(args.pinset, args.pinset_sha256) == probes, 'External pinset changed during replay')
    return result


def audit_exit(result):
    counts = result.get('lane_counts', {})
    if counts.get('REJECTED') or counts.get(C.FAILED):
        return 2
    return 3 if result['status'] == 'FRAME_INCOMPLETE_NO_PROMOTION' else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='mode', required=True)
    commands.add_parser('plan', help='show preregistered lane order and denominators; never read receipts')
    replay = commands.add_parser('replay', help='audit an existing main-owned terrain campaign; never writes an archive')
    for name in ('receipts-root', 'pinset'):
        replay.add_argument('--' + name, type=Path, required=True)
    replay.add_argument('--pinset-sha256', required=True)
    replay.add_argument('--reference-probe-jar', type=Path, default=REFERENCE_PROBE)
    replay.add_argument('--java-home', type=Path, default=DEFAULT_JAVA)
    replay.add_argument('--client-jar', type=Path, default=DEFAULT_CLIENT)
    args = parser.parse_args(argv)
    try:
        frame = C.read_frame()
        result = plan(frame) if args.mode == 'plan' else audit_archive(frame, args)
        sys.stdout.buffer.write(C.canonical(result))
        return audit_exit(result)
    except LANE_ERRORS as error:
        print(f'Multiframe paired audit rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
