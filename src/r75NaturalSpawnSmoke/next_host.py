"""Live host for the frozen R75 next terrain frame. One explicitly armed lane at a time."""

import argparse
import importlib
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import time
import uuid

import contract as C
import next_frame as N

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work' / 'forge-validation'
SCRATCH = VALIDATION / 'run'
ARCHIVE = VALIDATION / 'receipts' / 'r75-natural-next-frame'
FOLLOWUP_ARCHIVE = VALIDATION / 'receipts' / 'r75-natural-bootstrap-followup'
R85_ARCHIVE = VALIDATION / 'receipts' / 'r85-natural-spread'
TOOLS = HERE.parent / 'smoke' / 'tools'
HOST_LIMIT = 256 * 1024
EXTRA_LIMIT = 16 * 1024 * 1024
SUCCESS = ('ANCHOR_READY', 'UNAVAILABLE')
MODULES = {'forge': 'nextForgeHost.platform_forge', 'reference': 'nextReferenceHost.platform_reference'}

sys.path.insert(0, str(TOOLS))
import runtime_slot as slots


def archive_for_frame(frame_id):
    N.frame_sha(frame_id)
    return {'next': ARCHIVE, 'bootstrap-followup': FOLLOWUP_ARCHIVE, N.R85_FRAME: R85_ARCHIVE}[frame_id]


def ordinary_directory(path):
    C.need(path.is_absolute() and path.resolve(strict=True) == path, f'Redirected directory: {path}')
    return N.plain(path, stat.S_ISDIR)


def owned(path, identity):
    C.need(os.path.samestat(ordinary_directory(path), identity), f'Reserved directory replaced: {path}')


def absent(path):
    try:
        path.lstat()
    except FileNotFoundError:
        return True
    return False


def write_new(path, raw):
    C.need(type(raw) is bytes and raw, f'Expected nonempty raw bytes: {path.name}')
    with path.open('xb') as handle:
        handle.write(raw)
        handle.flush()
        os.fsync(handle.fileno())


def local_child(slot, path, *, directory=False, missing=False):
    C.need(isinstance(path, Path) and path.is_absolute() and path.is_relative_to(slot)
           and path != slot and '..' not in path.parts, f'Path must stay inside the one slot: {path}')
    if missing:
        ordinary_directory(path.parent)
        C.need(absent(path), f'Unexpected existing runtime path: {path}')
    elif directory:
        ordinary_directory(path)
    else:
        C.need(path.resolve(strict=True) == path, f'Redirected runtime file: {path}')
    return path


def record(req, request_sha, run_id, state, raw, error=None):
    return C.encode({'schema': N.schema('receipt'), 'request_sha256': request_sha, 'run_id': run_id,
                     'save': req['scout_save'], 'status': 'COMPLETE' if error is None else 'FAILED',
                     'error': error, 'pid': state['pid'], 'jvm_exit': state['exit'],
                     'normal_exit': state['exit'] == 0 and not state['forced'],
                     'start_ms': state['start_ms'], 'stop_ms': state['stop_ms'], 'fresh_save': state['fresh'],
                     'files_sha256': {name: C.sha(data) for name, data in raw.items()}})


def check_archive_host(root, req, replay, common, *, required=None):
    # The cold gate proves selection and common bytes; also check that this is a published host bundle,
    # not a bare receipt copied from elsewhere. It is not a signature or a substitute for live review.
    directory = root / req['lane']
    request_raw = N.read_file(directory / 'request.json', N.REG_LIMIT)
    C.need(request_raw == C.encode(req), 'Archived request bytes are different')
    host_raw = N.read_file(directory / 'host.json', HOST_LIMIT)
    report = C.decode(host_raw, HOST_LIMIT, 'host audit')
    C.fields(report, ('schema', 'lane', 'common_sha256', 'command', 'cwd', 'forced', 'launch_called',
                      'published', 'platform_files_sha256'), 'host audit')
    C.need(report['schema'] == N.schema('host') and report['lane'] == req['lane']
           and report['common_sha256'] == C.sha(common) == replay['receipt_sha256']
           and report['forced'] is False and report['launch_called'] is True and report['published'] is True,
           'Previous lane lacks a final normal host audit')
    check_command(report['command'])
    C.need(type(report['cwd']) is str and Path(report['cwd']).is_relative_to(SCRATCH / slots.SLOT),
           'Unexpected command working directory')
    files = report['platform_files_sha256']
    C.need(type(files) is dict and files and (required is None or required in files), 'Missing side-specific host audit')
    for name, pin in files.items():
        check_extra_name(name)
        C.digest(pin, name)
        C.need(C.sha(N.read_file(directory / name, EXTRA_LIMIT)) == pin, f'Changed side audit: {name}')
    return C.sha(host_raw)


def history(root, frame, reg_sha, pins, lane):
    previous = []
    load = N.archive_reader(root)
    order = frame['scout_order']
    index = order.index(lane)
    for i, prior in enumerate(order):
        if i >= index:
            C.need(absent(root / prior), f'{prior}: a lane was already claimed; do not retry or replace it')
            continue
        entry = load(prior)
        C.need(entry is not None, f'Wait for the earlier lane: {prior}')
        req = N.request(frame, reg_sha, pins, prior)
        common, read = entry
        row = N.replay_lane(req, common, read)
        C.need(row['status'] in SUCCESS, f'{prior}: previous attempt failed; stop the frame')
        C.need(not any(row['run_id'] == seen['run_id'] for seen in previous)
               and (not previous or row['start_ms'] >= previous[-1]['stop_ms']),
               'Repeated process identity or overlapped time across lanes')
        check_archive_host(root, req, row, common)
        previous.append(row)
    return previous


def check_command(argv):
    C.need(type(argv) is list and argv and all(type(x) is str and '\x00' not in x for x in argv)
           and Path(argv[0]).is_absolute(), 'Expected a command with an absolute executable, not a shell string')


def check_stage(slot, staged, request_raw):
    local_child(slot, staged['cwd'], directory=True)
    local_child(slot, staged['log'], missing=True)
    raw_dir = local_child(slot, staged['raw_dir'], directory=True)
    check_command(staged['argv'])
    for name in ('TEMP', 'TMP'):
        local_child(slot, Path(staged['env'][name]), directory=True)
    request_path = local_child(slot, raw_dir / 'request.json')
    C.need(N.read_file(request_path, N.REG_LIMIT) == request_raw, 'Staging changed the request bytes')
    for name in ('terrain.json', 'source.json'):
        local_child(slot, raw_dir / name, missing=True)


def direct_spawn(staged, sink):
    return subprocess.Popen(staged['argv'], cwd=staged['cwd'], env=staged['env'], stdin=subprocess.DEVNULL,
                            stdout=sink, stderr=subprocess.STDOUT, shell=False)


def now_ns():
    # Monotonic's Windows QPC timebase is shared by all invocations of this host.
    return time.monotonic_ns()


def close_state(state):
    if state['stop_ms'] is None:
        state['stop_ms'] = max(state['start_ms'] + 1, (now_ns() + 999_999) // 1_000_000)


def run_child(staged, state, adapter, max_ms):
    spawn = getattr(adapter, 'spawn', direct_spawn)
    with staged['log'].open('xb', buffering=0) as sink:
        started = now_ns()
        state.update(launch_called=True, start_ms=started // 1_000_000)
        child = spawn(staged, sink)
        try:
            state['pid'] = C.integer(child.pid, 1, 2**32 - 1, 'actual Java PID')
            left = max(0, (started + max_ms * 1_000_000 - now_ns()) / 1_000_000_000)
            exit_code = child.wait(timeout=left)
            C.need(child.poll() == exit_code, 'Inconsistent Java wait and poll result')
            state['exit'] = C.integer(exit_code, -(2**31), 2**32 - 1, 'actual Java exit')
            close_state(state)
            C.need(state['stop_ms'] - state['start_ms'] <= max_ms, 'Java exceeded the full wall limit')
        except BaseException:
            if state['exit'] is None:
                # Even if a raced wait later yields 0, a timed-out/interrupted run cannot count.
                state['forced'] = True
                try:
                    if child.poll() is None:
                        child.kill()
                    code = child.wait(timeout=15)
                    if state['pid'] is not None and child.poll() == code:
                        state['exit'] = C.integer(code, -(2**31), 2**32 - 1, 'reaped Java exit')
                except Exception:
                    pass  # Preserve the slot and unknown-exit state; never touch a guessed PID.
            raise
        finally:
            close_state(state)
            os.fsync(sink.fileno())
        C.need(state['exit'] == 0, f'Java exited {state["exit"]}')


def captured(slot, staged, partial=False):
    if not staged:
        return {}
    result = {}
    for name, limit in N.FILES.items():
        path = staged['log'] if name == 'jvm.log' else staged['raw_dir'] / name
        try:
            result[name] = N.read_file(local_child(slot, path), limit)
        except (OSError, ValueError):
            if not partial:
                raise
    return result


def check_extra_name(name):
    C.need(type(name) is str and re.fullmatch(r'[a-z][a-z0-9._-]{0,62}\.(json|txt|log|args)', name)
           and name not in {'host.json', 'receipt.json', 'request.json', *N.FILES},
           f'Invalid side-specific evidence name: {name}')


def host_record(req, staged, state, common, extras, complete):
    return C.encode({'schema': N.schema('host'), 'lane': req['lane'], 'common_sha256': C.sha(common),
                     'command': staged['argv'] if staged else [], 'cwd': str(staged['cwd']) if staged else None,
                     'forced': state['forced'], 'launch_called': state['launch_called'], 'published': complete,
                     'platform_files_sha256': {name: C.sha(raw) for name, raw in extras.items()}})


def publish(directory, identity, req, staged, state, common, raw, extras, complete):
    owned(directory, identity)
    for name, data in (raw | extras).items():
        write_new(directory / name, data)
    host = host_record(req, staged, state, common, extras, complete)
    C.need(len(host) <= HOST_LIMIT, 'Oversized host audit')
    write_new(directory / 'host.json', host)
    pending = directory / 'receipt.pending'
    write_new(pending, common)
    os.link(pending, directory / 'receipt.json')  # Publish complete bytes, without replacing a receipt.
    pending.unlink()
    final = N.read_file(directory / 'receipt.json', N.RECEIPT_LIMIT)
    replay = N.replay_lane(req, final, lambda name, limit: N.read_file(directory / name, limit))
    if complete:
        C.need(replay['status'] in SUCCESS, 'Published lane failed cold replay')
        check_archive_host(directory.parent, req, replay, final)
    return replay


def run_lane(adapter, prepared, frame, reg_sha, pins, req, reg_path):
    frame_id = N.frame_id_for_sha(req['frame_sha256'])
    archive = archive_for_frame(frame_id)
    C.need(reg_path == archive / 'registration.json', 'Wrong canonical registration path for this frame')
    ordinary_directory(SCRATCH)
    history(archive, frame, reg_sha, pins, req['lane'])
    slot, slot_id = slots.reserve_runtime(SCRATCH)
    # If anything after exclusive ownership is uncertain, leave the slot and any claim in place.
    owned(slot, slot_id)
    C.need(C.sha(N.read_file(reg_path, N.REG_LIMIT)) == reg_sha, 'Registration changed after slot acquisition')
    earlier = history(archive, frame, reg_sha, pins, req['lane'])
    directory = archive / req['lane']
    directory.mkdir()
    directory_id = ordinary_directory(directory)
    request_raw = C.encode(req)
    request_sha = C.sha(request_raw)
    write_new(directory / 'request.json', request_raw)
    run_id = str(uuid.uuid4())
    state = {'start_ms': now_ns() // 1_000_000, 'stop_ms': None, 'pid': None, 'exit': None,
             'fresh': False, 'forced': False, 'launch_called': False}
    staged = None
    try:
        C.need(not earlier or state['start_ms'] >= earlier[-1]['stop_ms'], 'Inconsistent host monotonic timebase')
        C.need(not any(run_id == row['run_id'] for row in earlier), 'Repeated run UUID')
        staged = adapter.stage(slot, prepared, req, request_raw, request_sha, run_id)
        check_stage(slot, staged, request_raw)
        run_child(staged, state, adapter, req['max_wall_ms'])
        owned(slot, slot_id)
        raw = captured(slot, staged)
        # For the in-memory check, freshness is provisional and not published until the platform verifies it.
        state['fresh'] = True
        common = record(req, request_sha, run_id, state, raw)
        result = N.replay_lane(req, common, lambda name, limit: raw[name])
        state['fresh'] = False
        extras = adapter.verify(prepared, staged, req, run_id, state['pid'], raw, result)
        C.need(type(extras) is dict and extras, 'No side-specific audit to archive')
        for name, data in extras.items():
            check_extra_name(name)
            C.need(type(data) is bytes and 0 < len(data) <= EXTRA_LIMIT, f'Invalid side audit size: {name}')
        C.need(raw == captured(slot, staged), 'Raw JVM artifacts changed after platform replay')
    except (Exception, KeyboardInterrupt) as failure:
        state['fresh'] = False
        close_state(state)
        reason = (' '.join(str(failure).split()) or type(failure).__name__)[:512]
        raw = captured(slot, staged, partial=True) if staged and 'raw_dir' in staged and 'log' in staged else {}
        common = record(req, request_sha, run_id, state, raw, reason)
        return publish(directory, directory_id, req, staged, state, common, raw, {}, False)
    result = publish(directory, directory_id, req, staged, state, common, raw, extras, True)
    slots.discard_runtime(SCRATCH, slot, slot_id)
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('check', 'run'))
    parser.add_argument('--frame', choices=N.FRAME_IDS, default='next')
    parser.add_argument('--lane', choices=N.frozen_frame()['scout_order'], required=True)
    parser.add_argument('--registration-sha256', required=True)
    parser.add_argument('--execute', action='store_true', help='required for a live, irreversible lane claim')
    lead, _ = parser.parse_known_args(argv)
    side = lead.lane.split('-', 1)[1]
    adapter = importlib.import_module(MODULES[side])
    adapter.add_arguments(parser)
    args = parser.parse_args(argv)
    try:
        C.need(args.execute == (args.mode == 'run'), 'Only a live run requires and accepts --execute')
        frame = N.frozen_frame(args.frame)
        archive = archive_for_frame(args.frame)
        ordinary_directory(archive)
        reg_path = archive / 'registration.json'
        pins = N.read_registration(N.read_file(reg_path, N.REG_LIMIT), args.registration_sha256, args.frame)
        req = N.request(frame, args.registration_sha256, pins, args.lane)
        prepared = adapter.prepare(args, req)
        if args.mode == 'check':
            summary = getattr(adapter, 'summary', lambda prepared: {})(prepared)
            result = {'status': 'INPUTS_CHECKED_NOT_LAUNCHED', 'request_sha256': C.sha(C.encode(req)),
                      'lane': req['lane'], 'prepared': summary}
        else:
            result = run_lane(adapter, prepared, frame, args.registration_sha256, pins, req, reg_path)
        sys.stdout.buffer.write(C.encode(result))
        return 0 if result['status'] in ('INPUTS_CHECKED_NOT_LAUNCHED', *SUCCESS) else 2
    except (OSError, ValueError, KeyError, RuntimeError) as failure:
        print(f'R75 next-frame host stopped: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
