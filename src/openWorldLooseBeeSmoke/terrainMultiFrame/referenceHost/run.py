"""One fixed 26.3 terrain lane in the existing private slot; dry commands never stage or launch."""

import argparse
from dataclasses import dataclass
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
import sys
import time
from types import SimpleNamespace
from uuid import uuid4
from zipfile import BadZipFile

HERE = Path(__file__).resolve().parent
A = SimpleNamespace(**runpy.run_path(str(HERE.parent / 'reference/run.py')))
C, OLD, P = A.C, A.OLD, A.P
WORK, SLOT = A.WORK, A.SLOT
GAME, RECEIPTS = SLOT / 'game', WORK / 'receipts'
RAW = ('terrain.json', 'terrain-source.json', 'terrain-runtime.json')
JAVA_LOG, DESKTOP_LOG, PREFIX = 'jvm.log', 'desktop.txt', 'pre-init.log'
CUTOFF = b'RB_LOOSE_MULTI_TERRAIN COMPLETE '
HOST, INVENTORY = 'host-receipt.json', 'save-inventory.json'
HOST_SCHEMA, SAVE_SCHEMA = 'rb26-loose-multiframe-host/v1', 'rb26-loose-multiframe-save-inventory/v1'
PENDING = 'UNCONFIRMED_CHILD'
NATIVE_EXIT_LIMIT, WRAPPER_LIMIT = 420, 480  # audited launcher, also frozen in frame.json
POLL = 0.100
SAVE_ENTRIES, SAVE_DEPTH, SAVE_PATH_BYTES = 2048, 12, 240
SAVE_FILE_BYTES, SAVE_TOTAL_BYTES = 64 * 1024**2, 256 * 1024**2
SAVE_LIMITS = dict(entries=SAVE_ENTRIES, depth=SAVE_DEPTH, path_utf8_bytes=SAVE_PATH_BYTES,
                   file_bytes=SAVE_FILE_BYTES, total_bytes=SAVE_TOTAL_BYTES)
LIMITS = C.FILES | A.EXTRAS | {PREFIX: C.FILES[JAVA_LOG], INVENTORY: 2 * 1024**2,
                              'diagnostic-client-tail.log': 256 * 1024, 'diagnostic-desktop-tail.txt': 8192} | {
    'fence-' + key: (C.FILES | A.EXTRAS)[key] for key in RAW}
CAUGHT = (OSError, ValueError, IndexError, KeyError, TypeError, RuntimeError, BadZipFile,
          RecursionError, subprocess.SubprocessError, KeyboardInterrupt)


def locate(frame, lane_id):
    order = C.schedule(frame)
    for i, lane in enumerate(order):
        if lane['side'] == 'reference' and lane['lane_id'] == lane_id:
            return order, i, lane
    raise ValueError('Use one exact preregistered reference lane ID')


def describe(order, index, lane):
    return C.lane_ref(lane) | dict(frame_sha256=C.FRAME_SHA, schedule_ordinal=index + 1,
        preceding_lane=order[index - 1]['lane_id'] if index else None,
        next_lane=order[index + 1]['lane_id'] if index + 1 < len(order) else None,
        slot=str(SLOT), save_limits=SAVE_LIMITS, run_authorized=False)


def present(path):
    try:
        path.lstat()  # a broken link also claims the name
    except FileNotFoundError:
        return False
    return True


def campaign_dir(path):
    C.need(path.is_absolute() and path.parent == RECEIPTS and re.fullmatch('[A-Za-z0-9][A-Za-z0-9_-]{0,63}', path.name),
           'Expected an existing canonical validation receipts/<campaign> directory')
    for directory in (WORK, RECEIPTS, path):
        OLD.checked_path(directory, True)
    return path


def check_prefix(order, index, claimed, read):
    """Common schedule only; never asserts the other host's platform verdict."""
    ids = set()
    for i, spec in enumerate(order):
        lane_id = spec['lane_id']
        if i >= index:
            C.need(not claimed(lane_id), f'Current or later lane already claimed: {lane_id}')
            continue
        C.need(claimed(lane_id), f'Missing preceding lane: {lane_id}')
        receipt, result = read(spec)
        C.need(receipt['child_pid'] is None or receipt['child_exit_confirmed'] is True,
               f'Preceding lane has an unconfirmed child: {lane_id}')
        C.need(result['run_id'] not in ids, 'Duplicate preceding run UUID')
        ids.add(result['run_id'])
    return ids


def history(frame, order, index, campaign, pins):
    def read(spec):
        directory = campaign / spec['lane_id']
        OLD.checked_path(directory, True)
        path = directory / 'receipt.json'
        raw = C.read_file(path, C.RECEIPT_LIMIT)
        result = C.archive_replay(frame, spec, path, pins)
        C.need(result['receipt_sha256'] == C.sha(raw), 'Preceding receipt changed during sequence check')
        return C.decode(raw, C.RECEIPT_LIMIT, 'preceding common receipt'), result

    campaign_dir(campaign)
    return check_prefix(order, index, lambda lane_id: present(campaign / lane_id), read)


def owned(path, original):
    C.need(os.path.samestat(OLD.checked_path(path, True), original), f'Owned directory replaced: {path}')


def read_raw(path, limit):
    return OLD.raw_file(path, limit)


def raw_paths():
    return {name: GAME / name for name in RAW} | {JAVA_LOG: SLOT / 'client.log', DESKTOP_LOG: SLOT / 'desktop.txt'}


def world_name(run_id):
    C.uuid(run_id)
    return 'rb-loose-multi-' + run_id


def validate_relative(name):
    C.need(type(name) is str and 0 < len(name.encode('utf-8')) <= SAVE_PATH_BYTES, 'Save path exceeds bound')
    bits = name.split('/')
    C.need(len(bits) <= SAVE_DEPTH and all(bit and not bit.endswith((' ', '.')) and
           not re.search(r'[<>:"\\|?*\x00-\x1f\x7f]', bit) for bit in bits), 'Unsafe or over-deep relative save path')
    return bits


def inventory(run_id, entries):
    """Pure budget/shape check; entries represent metadata only, never world contents."""
    world = world_name(run_id)
    rows, dirs, sizes = [], set(), 0
    for row in entries:
        C.need(len(rows) < SAVE_ENTRIES, 'Save entry count exceeds bound')
        C.fields(row, ('path', 'kind', 'bytes'), 'save inventory row')
        validate_relative(row['path'])
        if row['kind'] == 'directory':
            C.integer(row['bytes'], 0, 0, 'directory logical bytes')
            dirs.add(row['path'])
        else:
            C.need(row['kind'] == 'file', 'Unexpected save entry kind')
            C.integer(row['bytes'], 0, SAVE_FILE_BYTES, 'save file logical bytes')
            sizes += row['bytes']
            C.need(sizes <= SAVE_TOTAL_BYTES, 'Save total logical bytes exceed bound')
        rows.append(row)
    C.need(len({row['path'].casefold() for row in rows}) == len(rows) and all(
        '/' not in row['path'] or row['path'].rsplit('/', 1)[0] in dirs for row in rows),
        'Duplicate or orphaned save path')
    return dict(schema=SAVE_SCHEMA, phase='post_confirmed_child_exit_inventory_not_write_chronology',
                slot_relative_root=f'game/saves/{world}', contents_archived=False, limits=SAVE_LIMITS,
                entry_count=len(rows), directory_count=len(dirs), file_count=len(rows) - len(dirs),
                total_logical_bytes=sizes, entries=sorted(rows, key=lambda row: row['path']))


def node_kind(info, path):
    C.need(not (getattr(info, 'st_file_attributes', 0) & C.REPARSE) and not stat.S_ISLNK(info.st_mode),
           f'Redirected save entry: {path}')
    if stat.S_ISDIR(info.st_mode):
        return 'directory'
    C.need(stat.S_ISREG(info.st_mode) and info.st_nlink == 1, f'Nonordinary or linked save file: {path}')
    return 'file'


def walk_metadata(directory, relative=''):
    OLD.checked_path(directory, True)
    with os.scandir(directory) as children:
        for entry in children:
            path = directory / entry.name
            name = relative + entry.name
            validate_relative(name)
            info = path.lstat()  # DirEntry.stat on Windows need not fill st_nlink
            kind = node_kind(info, path)
            yield dict(path=name, kind=kind, bytes=info.st_size if kind == 'file' else 0)
            if kind == 'directory':
                yield from walk_metadata(path, name + '/')


def inspect_save(run_id):
    world = world_name(run_id)
    if not present(GAME):  # only possible on a failed stage before launch
        return None
    OLD.checked_path(GAME, True)
    saves = GAME / 'saves'
    if not present(saves):
        return None
    OLD.checked_path(saves, True)
    with os.scandir(saves) as children:
        first = next(children, None)
        if first is None:
            return None
        C.need(first.name == world and next(children, None) is None, 'Unexpected or extra world in the fresh save root')
    return inventory(run_id, walk_metadata(saves / world))


class FenceStream:
    """Read only the growing raw log up to a newline-terminated candidate COMPLETE row."""

    def __init__(self):
        self.body, self.cursor, self.file_id = bytearray(), 0, None

    def feed(self, raw):
        C.need(len(self.body) + len(raw) <= LIMITS[JAVA_LOG], 'JVM log exceeds capture bound')
        self.body.extend(raw)
        while (line_end := self.body.find(b'\n', self.cursor)) >= 0:
            start, self.cursor = self.cursor, line_end + 1
            if CUTOFF in self.body[start:self.cursor]:
                return bytes(self.body[:self.cursor])
        return None

    def poll(self, path):
        if not present(path):
            C.need(self.file_id is None, 'Live JVM log disappeared')
            return None
        info = OLD.checked_path(path, False)
        C.need(self.file_id is None or os.path.samestat(self.file_id, info), 'Live JVM log replaced')
        self.file_id = info
        size, offset = info.st_size, len(self.body)
        C.need(offset <= size <= LIMITS[JAVA_LOG], 'Live JVM log truncated or exceeds capture bound')
        if size == offset:
            return None
        with path.open('rb') as stream:
            C.need(os.path.samestat(info, os.fstat(stream.fileno())), 'Live JVM log changed while opening')
            stream.seek(offset)
            delta = stream.read(size - offset)
        C.need(len(delta) == size - offset, 'Live JVM log changed while reading')
        return self.feed(delta)


def validate_fence(lane, run_id, inputs, raw, prefix):
    observed = C.check_terrain(raw['terrain.json'], lane, run_id)
    src = raw['terrain-source.json']
    C.check_source(src, lane, run_id, observed, inputs)
    marks = C.markers(lane, run_id, inputs, observed, C.sha(src))
    C.check_markers(prefix, marks)
    A.check_runtime_markers(prefix, raw['terrain-runtime.json'], run_id)
    C.need(prefix.endswith(b'\n') and prefix.splitlines()[-1].endswith(marks[-1].encode('ascii')),
           'Capture must end on the flushed COMPLETE line, without a shutdown suffix')
    return observed


def same_capture(captured, final):
    C.need(all(captured[name] == final[name] for name in RAW) and final[JAVA_LOG].startswith(captured[PREFIX]),
           'Raw pre-init evidence or log prefix changed before child exit')


DESKTOP = re.compile(rb'Input desktop: ([^;\r\n]{1,127}); private child desktop: [^\\\r\n]{1,127}\\'
                     rb'(RBJeiSmoke-[0-9a-f]{32})\r?\nPrivate child PID: ([1-9][0-9]{0,9})\r?\n'
                     rb'Private child exit: (0|[1-9][0-9]{0,9})\r?\n')


def desktop_exit(raw, wrapper_exit):
    match = DESKTOP.fullmatch(raw)
    C.need(match is not None and match[1].lower() != match[2].lower(), 'Missing exact private-desktop banner/PID/exit transcript')
    pid, code = int(match[3]), int(match[4])
    C.integer(pid, 1, 2**32 - 1, 'private JVM PID')
    C.integer(code, 0, 2**32 - 1, 'private JVM exit')
    C.integer(wrapper_exit, -(2**31), 2**32 - 1, 'private wrapper exit')
    C.need(code != 259 and code == (wrapper_exit & 0xffffffff), 'Child exit is STILL_ACTIVE or differs from the wrapper exit')
    return pid, code


@dataclass
class Process:
    attempted: bool = False
    wrapper_pid: int | None = None
    wrapper_exit: int | None = None
    elapsed_ms: int | None = None
    child_pid: int | None = None
    jvm_exit: int | None = None
    desktop: bytes | None = None

    @property
    def confirmed(self):
        return self.child_pid is not None and self.jvm_exit is not None

    @property
    def normal(self):
        return (self.confirmed and self.wrapper_exit == self.jvm_exit == 0 and self.elapsed_ms is not None
                and self.elapsed_ms < NATIVE_EXIT_LIMIT * 1000)

    def fields(self):
        return dict(child_pid=self.child_pid, child_exit_confirmed=self.confirmed, jvm_exit=self.jvm_exit)

    def audit(self):
        return self.fields() | dict(attempted=self.attempted, wrapper_pid=self.wrapper_pid, wrapper_exit=self.wrapper_exit,
                                    wrapper_elapsed_ms=self.elapsed_ms)


def authorized(args):
    C.need(args.execute and args.allow_transient_native_save, 'run needs --execute and --allow-transient-native-save')


def stage(args, frame_raw, protocol, lane, run_id, ref_pin, probe, report):
    C.need(args.probe_jar == A.PROBE, 'Live staging uses only the existing canonical tools probe')
    C.need(next(SLOT.iterdir(), None) is None, 'Reserved slot is not empty')
    planned = A.staged_files(report, lane, run_id, ref_pin, frame_raw, protocol)
    for directory in (GAME, GAME / 'mods', SLOT / 'home', SLOT / 'tmp'):
        directory.mkdir()
    immutable = {SLOT / name: planned[name] for name in ('java.args', 'spec.json', 'frame.json', 'protocol.json')}
    immutable.update({GAME / A.GUARD: planned[A.GUARD], GAME / 'mods' / A.NAME: probe})
    for path, raw in (immutable | {GAME / 'options.txt': planned['options.txt']}).items():
        OLD.write_new(path, raw)
    C.need(not present(GAME / 'saves'), 'Host must not stage or reuse any save')
    return planned, immutable


def launch_plan(frame, report):
    plan = report['plan']
    C.need(plan['private_desktop_argv'] == [sys.executable, '-B', str(P.launcher_path()),
           str(SLOT / 'spec.json'), str(SLOT / 'client.log')], 'Preflight does not use the existing private desktop launcher')
    stops = frame['stops']
    C.need((stops['reference_jvm_seconds'], stops['reference_wrapper_seconds']) == (NATIVE_EXIT_LIMIT, WRAPPER_LIMIT),
           'Expected frozen private-child time limits')
    return plan


def observe(frame, lane, run_id, inputs, report, runtime_id, proc, captured):
    plan = launch_plan(frame, report)
    paths, stream, capture_error = raw_paths(), FenceStream(), None
    owned(SLOT, runtime_id)
    started = time.monotonic()
    with paths[DESKTOP_LOG].open('x+b', buffering=0) as log:
        proc.attempted = True  # Never assume an interrupted Popen could not create a process.
        child = subprocess.Popen(plan['private_desktop_argv'], cwd=SLOT, env=OLD.environment(plan['environment']), stdin=subprocess.DEVNULL,
                                 stdout=log, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
        proc.wrapper_pid = child.pid
        deadline = started + WRAPPER_LIMIT
        while (code := child.poll()) is None:
            left = deadline - time.monotonic()
            C.need(left > 0, 'Private desktop wrapper timeout; JVM exit unconfirmed')
            if not captured and capture_error is None:
                try:
                    prefix = stream.poll(paths[JAVA_LOG])
                    if prefix is not None:
                        raw = {name: read_raw(paths[name], LIMITS[name]) for name in RAW}
                        # A host observation while the wrapper was still pending, not a second engine boundary.
                        if child.poll() is None:
                            validate_fence(lane, run_id, inputs, raw, prefix)
                            captured.update(raw | {PREFIX: prefix})
                except CAUGHT as error:
                    if isinstance(error, KeyboardInterrupt):
                        raise
                    capture_error = f'{type(error).__name__}: {error}'
            time.sleep(min(POLL, max(0, deadline - time.monotonic())))
        proc.wrapper_exit = code
        proc.elapsed_ms = int((time.monotonic() - started) * 1000)
        owned(SLOT, runtime_id)
        # Confirm the exact transcript from the stdout handle actually passed to the wrapper.
        info = OLD.checked_path(paths[DESKTOP_LOG], False)
        C.need(os.path.samestat(info, os.fstat(log.fileno())) and 0 < info.st_size <= LIMITS[DESKTOP_LOG],
               'Private desktop transcript replaced or exceeds its bound')
        log.seek(0)
        proc.desktop = log.read(LIMITS[DESKTOP_LOG] + 1)
        C.need(len(proc.desktop) == info.st_size, 'Private desktop transcript changed after wrapper exit')
        pid, jvm_exit = desktop_exit(proc.desktop, code)
        C.need(pid != proc.wrapper_pid, 'Wrapper PID cannot be the private JVM PID')
        proc.child_pid, proc.jvm_exit = pid, jvm_exit
    if captured:
        C.need(os.path.samestat(stream.file_id, OLD.checked_path(paths[JAVA_LOG], False)), 'JVM log replaced after capture')
    return capture_error


def require_capture(proc, captured, capture_error):
    C.need(proc.normal, 'No matching normal exit within 420 s (nonzero/forced/late child is not terrain)')
    C.need(not capture_error, f'Live pre-init capture failed: {capture_error}')
    C.need(captured, 'No validated pre-init snapshot while the private wrapper was pending')


def tail(path, limit):
    info = OLD.checked_path(path, False)
    with path.open('rb') as stream:
        C.need(os.path.samestat(info, os.fstat(stream.fileno())), 'Changed failure log')
        offset = max(0, info.st_size - limit)
        stream.seek(offset)
        return stream.read(info.st_size - offset)


def diagnostics(proc, captured):
    data = ({'fence-' + name: captured[name] for name in RAW} | {PREFIX: captured[PREFIX]}) if captured else {}
    paths = raw_paths()
    for actual, fallback in ((JAVA_LOG, 'diagnostic-client-tail.log'), (DESKTOP_LOG, 'diagnostic-desktop-tail.txt')):
        if proc.confirmed:
            try:
                raw = read_raw(paths[actual], LIMITS[actual])
                if raw:
                    data[actual] = raw
                    continue
            except (OSError, ValueError):
                pass
        try:
            raw = tail(paths[actual], LIMITS[fallback])
            if raw:
                data[fallback] = raw  # potentially still growing, diagnostic only
        except (OSError, ValueError):
            pass
    if proc.confirmed:
        # Keep the exact bytes from the confirmation, even when a later read changes or fails.
        data[DESKTOP_LOG] = proc.desktop
    return data


def process_replay(process, files):
    C.fields(process, ('child_pid', 'child_exit_confirmed', 'jvm_exit', 'attempted', 'wrapper_pid', 'wrapper_exit',
                       'wrapper_elapsed_ms'), 'host process record')
    pid, confirmed, code = (process[key] for key in ('child_pid', 'child_exit_confirmed', 'jvm_exit'))
    attempted, wrapper, wrap_exit, elapsed = (process[key] for key in ('attempted', 'wrapper_pid', 'wrapper_exit', 'wrapper_elapsed_ms'))
    C.need(type(attempted) is bool and type(confirmed) is bool and confirmed == (pid is not None and code is not None)
           and (confirmed or pid is code is None), 'Invalid archived private process state')
    C.need(attempted or wrapper is wrap_exit is elapsed is None, 'Unattempted launch has a wrapper observation')
    if wrapper is not None:
        C.integer(wrapper, 1, 2**32 - 1, 'wrapper PID')
    C.need((wrap_exit is None) == (elapsed is None) and (wrap_exit is None or wrapper is not None), 'Incomplete wrapper record')
    if elapsed is not None:
        C.integer(elapsed, 0, 2**31 - 1, 'wrapper elapsed ms')
        C.integer(wrap_exit, -(2**31), 2**32 - 1, 'wrapper exit')
    if confirmed:
        C.need(attempted and wrapper is not None and pid != wrapper, 'Private child and wrapper must be distinct managed processes')
        C.integer(pid, 1, 2**32 - 1, 'private child PID')
        C.integer(code, 0, 2**32 - 1, 'archived child exit')
        C.need(desktop_exit(files[DESKTOP_LOG], wrap_exit) == (pid, code), 'Mismatch in original private child exit record')
    return confirmed and wrap_exit == code == 0 and elapsed < NATIVE_EXIT_LIMIT * 1000


def fence_info(files):
    if PREFIX not in files:
        return None
    return dict(phase=C.PHASE['reference'], observed_while_private_wrapper_pending=True,
                prefix_bytes=len(files[PREFIX]), prefix_sha256=C.sha(files[PREFIX]),
                raw_sha256={name: C.sha(files[name if name in files else 'fence-' + name]) for name in RAW})


def may_reclaim(claimed, published, proc, unsafe):
    return (not proc.attempted or proc.confirmed) and (not claimed or (published and not unsafe))


def common_receipt(lane, run_id, inputs, status, proc, error, files):
    return C.canonical(C.identity(lane, run_id) | proc.fields() | dict(schema=C.RECEIPT_SCHEMA, status=status,
        inputs_sha256=inputs, error=error, files={name: C.sha(files[name]) for name in C.FILES if name in files}))


def host_record(lane, run_id, pinset_sha, status, proc, error, save_state, files, receipt):
    return C.canonical(C.identity(lane, run_id) | dict(schema=HOST_SCHEMA, status=status, pinset_sha256=pinset_sha,
        common_receipt_sha256=None if receipt is None else C.sha(receipt), error=error, process=proc.audit(),
        fence=fence_info(files), save_audit=save_state,
        slot_policy='retain' if receipt is None or save_state in ('rejected', 'stage_rejected') else 'discard_after_published_replay',
        files={name: C.sha(raw) for name, raw in files.items()}))


def replay_host(frame, frame_raw, protocol, lane, pins, pinset_sha, host_raw, receipt, artifact, load_report):
    host = C.decode(host_raw, C.RECEIPT_LIMIT, 'reference host receipt')
    C.fields(host, (*C.IDENTITY, 'schema', 'status', 'pinset_sha256', 'common_receipt_sha256', 'error', 'process',
                    'fence', 'save_audit', 'slot_policy', 'files'), 'reference host receipt')
    run_id, status, error = (host[key] for key in ('run_id', 'status', 'error'))
    C.check_identity(host, lane, run_id)
    C.need(host['schema'] == HOST_SCHEMA and host['pinset_sha256'] == pinset_sha, 'Wrong host schema or independent pinset')
    C.need(status in (*C.ACCEPTED, C.FAILED, PENDING) and (receipt is None) == (status == PENDING), 'Wrong host status/settlement')
    C.need(host['common_receipt_sha256'] == (None if receipt is None else C.sha(receipt)), 'Host is not bound to the original common receipt')
    accepted = status in C.ACCEPTED
    success_files = {*C.FILES, *A.EXTRAS, PREFIX, INVENTORY}
    failure_files = {JAVA_LOG, DESKTOP_LOG, PREFIX, INVENTORY, 'diagnostic-client-tail.log', 'diagnostic-desktop-tail.txt',
                     *('fence-' + name for name in RAW)}
    tree = host['files']
    C.need(type(tree) is dict and (tree.keys() == success_files if accepted else tree.keys() <= failure_files), 'Wrong host evidence ledger')
    data = {}
    for name, pin in tree.items():
        C.digest(pin)
        raw = artifact(name, LIMITS[name])
        C.need(type(raw) is bytes and 0 < len(raw) <= LIMITS[name] and C.sha(raw) == pin, f'Wrong host archive bytes: {name}')
        data[name] = raw
    process = host['process']
    normal = process_replay(process, data)
    if accepted:
        C.need(normal and error is None, 'Accepted terrain requires a timely confirmed private JVM exit')
    else:
        C.need(type(error) is str and 0 < len(error) <= 4096 and error.strip(), 'Host failure needs a reason')
    C.need((process['attempted'] and not process['child_exit_confirmed']) == (status == PENDING), 'Unconfirmed launch cannot settle the lane')
    save_state = host['save_audit']
    C.need(save_state in ('after_exit', 'absent', 'rejected', 'not_launched', 'stage_rejected', 'unconfirmed')
           and (INVENTORY in data) == (save_state == 'after_exit') and (not accepted or save_state == 'after_exit')
           and process['child_exit_confirmed'] == (save_state in ('after_exit', 'absent', 'rejected'))
           and (not process['attempted']) == (save_state in ('not_launched', 'stage_rejected')), 'Save audit does not match process interval')
    C.need(host['slot_policy'] == ('retain' if status == PENDING or save_state in ('rejected', 'stage_rejected') else 'discard_after_published_replay'),
           'Unsafe slot policy in host receipt')
    if INVENTORY in data:
        report = C.decode(data[INVENTORY], LIMITS[INVENTORY], 'post-exit save inventory')
        C.need(A.strict_json(report) == A.strict_json(inventory(run_id, report['entries'])), 'Save inventory counts/schema differ')
    expected_fence = fence_info(data)
    C.need(A.strict_json(host['fence']) == A.strict_json(expected_fence), 'Host capture-phase/prefix accounting differs')
    if accepted or expected_fence is not None:
        C.need(PREFIX in data, 'Missing pre-init capture')
        snapshot = {name: data[name if accepted else 'fence-' + name] for name in RAW} | {PREFIX: data[PREFIX]}
        inputs = frame['inputs_sha256']['reference'] | {'probe': pins['reference']}
        validate_fence(lane, run_id, inputs, snapshot, snapshot[PREFIX])
        if accepted:
            same_capture(snapshot, data)
    else:
        C.need(not any('fence-' + name in data for name in RAW), 'Unbound pre-init failure diagnostics')
    if receipt is None:
        # No common receipt whose null PID could be misread as "never launched" and advance the campaign.
        outcome = C.lane_ref(lane) | dict(status=PENDING, reason=error, run_id=run_id, platform_replayed=False, run_authorized=False)
    else:
        rec = C.decode(receipt, C.RECEIPT_LIMIT, 'common terrain receipt')
        C.need(rec['run_id'] == run_id and rec['status'] == status and rec['error'] == error and
               A.strict_json({key: rec[key] for key in ('child_pid', 'child_exit_confirmed', 'jvm_exit')}) ==
               A.strict_json({key: process[key] for key in ('child_pid', 'child_exit_confirmed', 'jvm_exit')}),
               'Host and common outcomes/process records differ')
        outcome = A.replay_artifacts(frame, frame_raw, protocol, lane, receipt, lambda name, _: data[name], pins['reference'], load_report)
    return outcome | dict(host_replayed=True, host_receipt_sha256=C.sha(host_raw), save_audit=save_state,
                          slot_policy=host['slot_policy'], pinset_sha256=pinset_sha)


def verify_archive(path, frame, frame_raw, protocol, lane, pins, pinset_sha, load_report):
    C.need(path.name == 'receipt.json' and path.parent.name == lane['lane_id'], 'Expected canonical reference lane receipt path')
    campaign_dir(path.parent.parent)
    OLD.checked_path(path.parent, True)
    host_path = path.with_name(HOST)
    raw = read_raw(host_path, C.RECEIPT_LIMIT)
    receipt = read_raw(path, C.RECEIPT_LIMIT) if present(path) else None
    result = replay_host(frame, frame_raw, protocol, lane, pins, pinset_sha, raw, receipt,
                         lambda name, limit: read_raw(path.with_name(name), limit), load_report)
    C.need(read_raw(host_path, C.RECEIPT_LIMIT) == raw and (not present(path) if receipt is None else
           read_raw(path, C.RECEIPT_LIMIT) == receipt), 'Published receipt changed during reference replay')
    return result


def publish(directory, directory_id, runtime_id, files, host, receipt):
    owned(directory, directory_id)
    owned(SLOT, runtime_id)
    for name, raw in files.items():
        C.need(name in LIMITS and 0 < len(raw) <= LIMITS[name], f'Non-evidence file or size: {name}')
        OLD.write_new(directory / name, raw)
    # Flush bytes before publishing an exclusive link. The common receipt (if any) is linked last.
    for name, raw in ((HOST, host), ('receipt.json', receipt)):
        if raw is not None:
            draft = SLOT / name
            OLD.write_new(draft, raw)
            (directory / name).hardlink_to(draft)


def acceptance(args, frame, frame_raw, lane, run_id, pins, proc, captured, capture_error,
               save, planned, immutable, report):
    require_capture(proc, captured, capture_error)
    C.need(save is not None, 'Expected the one fresh native save tree after normal child exit')
    crashes = GAME / 'crash-reports'
    if present(crashes):
        OLD.checked_path(crashes, True)
        with os.scandir(crashes) as entries:
            C.need(next(entries, None) is None, 'Native client produced a crash report')
    C.need(not present(SLOT / f'hs_err_pid{proc.child_pid}.log'), 'Private JVM produced a fatal error report')
    for path, raw in immutable.items():
        C.need(read_raw(path, len(raw)) == raw, f'Staged immutable launch input changed: {path.name}')
    C.need(C.read_pinset(args.pinset, args.pinset_sha256) == pins, 'External pinset changed during execution')
    A.probe_bytes(args.probe_jar, pins['reference'], frame_raw)
    after_report = A.audit(args, frame)
    C.need(A.strict_json(report) == A.strict_json(after_report), 'Pinned stock preflight changed during execution')
    final = {name: read_raw(path, LIMITS[name]) for name, path in raw_paths().items()}
    same_capture(captured, final)
    C.need(final[DESKTOP_LOG] == proc.desktop, 'Private desktop transcript changed after confirmation')
    inputs = frame['inputs_sha256']['reference'] | {'probe': pins['reference']}
    observed = validate_fence(lane, run_id, inputs, captured, captured[PREFIX])
    extras = planned | {RAW[-1]: final[RAW[-1]], DESKTOP_LOG: final[DESKTOP_LOG], 'preflight.json': C.canonical(report)}
    # options.txt is deliberately the staged input, not the stock rewrite on shutdown.
    common = {name: final[name] for name in (*RAW[:2], JAVA_LOG)}
    common[A.PLATFORM] = C.canonical(C.identity(lane, run_id) | dict(schema=A.PLATFORM_SCHEMA,
        child_pid=proc.child_pid, jvm_exit=proc.jvm_exit, files={name: C.sha(extras[name]) for name in A.EXTRAS}))
    return observed['status'], common | extras | {PREFIX: captured[PREFIX], INVENTORY: C.canonical(save)}


def failure_reason(error):
    return f'{type(error).__name__}: {error}'[:1800]


def run_lane(args, frame, frame_raw, protocol, order, index, lane, pins, probe, report):
    authorized(args)
    campaign = campaign_dir(args.receipts_root)
    OLD.checked_path(SLOT.parent, True)
    C.need(OLD.S['receipt_directory'](SLOT.parent, None) == RECEIPTS, 'Unexpected receipt/slot arrangement')
    slot, runtime_id = OLD.S['reserve_runtime'](SLOT.parent)
    proc, captured = Process(), {}
    claimed = persisted = unsafe = False
    result = None
    try:
        C.need(slot == SLOT, 'Shared helper did not reserve the one active slot')
        owned(slot, runtime_id)
        used = history(frame, order, index, campaign, pins)  # recheck inside the global slot lock
        run_id = str(uuid4())
        C.need(run_id not in used, 'Run UUID duplicates an archived lane')
        directory = campaign / lane['lane_id']
        directory.mkdir()
        claimed = True
        directory_id = OLD.checked_path(directory, True)
        receipt_path = directory / 'receipt.json'
        print(f'START reference terrain {lane["lane_id"]} / {run_id} | {receipt_path}', file=sys.stderr, flush=True)
        inputs = frame['inputs_sha256']['reference'] | {'probe': pins['reference']}
        error, capture_error, save, save_state = None, None, None, 'stage_rejected'
        try:
            planned, immutable = stage(args, frame_raw, protocol, lane, run_id, pins['reference'], probe, report)
            save_state = 'not_launched'
            capture_error = observe(frame, lane, run_id, inputs, report, runtime_id, proc, captured)
        except CAUGHT as exc:
            error = failure_reason(exc)
            unsafe = save_state == 'stage_rejected'
        owned(slot, runtime_id)
        if proc.confirmed:
            try:
                save = inspect_save(run_id)
                save_state = 'after_exit' if save is not None else 'absent'
            except CAUGHT as exc:
                save_state, unsafe = 'rejected', True
                error = (f'{error}; ' if error else '') + 'Post-exit save audit: ' + failure_reason(exc)
        elif proc.attempted:
            save_state = 'unconfirmed'
        if error is None:
            try:
                status, files = acceptance(args, frame, frame_raw, lane, run_id, pins, proc, captured,
                                           capture_error, save, planned, immutable, report)
                # Replay the whole frozen adapter before publishing a successful common receipt.
                encoded = common_receipt(lane, run_id, inputs, status, proc, None, files)
                A.replay_artifacts(frame, frame_raw, protocol, lane, encoded, lambda name, _: files[name],
                                   pins['reference'], lambda: report)
            except CAUGHT as exc:
                error = failure_reason(exc)
        if error is not None:
            status = PENDING if proc.attempted and not proc.confirmed else C.FAILED
            files = diagnostics(proc, captured)
            if save is not None:
                files[INVENTORY] = C.canonical(save)
            encoded = None if status == PENDING else common_receipt(lane, run_id, inputs, status, proc, error, files)
        host_raw = host_record(lane, run_id, args.pinset_sha256, status, proc, error, save_state, files, encoded)
        replay_host(frame, frame_raw, protocol, lane, pins, args.pinset_sha256, host_raw, encoded,
                    lambda name, _: files[name], lambda: report)
        publish(directory, directory_id, runtime_id, files, host_raw, encoded)
        result = verify_archive(receipt_path, frame, frame_raw, protocol, lane, pins, args.pinset_sha256, lambda: report)
        C.need(result['host_receipt_sha256'] == C.sha(host_raw) and result.get('receipt_sha256') ==
               (None if encoded is None else C.sha(encoded)), 'Published captures differ from the original owned-slot bytes')
        persisted = True
    finally:
        reclaim = slot == SLOT and may_reclaim(claimed, persisted, proc, unsafe)
        if reclaim:
            OLD.S['discard_runtime'](SLOT.parent, slot, runtime_id)
        else:
            print(f'Retained unconfirmed, unsafe, or unpublished slot: {slot}', file=sys.stderr, flush=True)
    if result is not None:
        print(f'END reference terrain {result["status"]} | {directory / HOST} | reclaimed={reclaim}', file=sys.stderr, flush=True)
    return result | dict(receipt=str(receipt_path) if encoded is not None else None, host_receipt=str(directory / HOST), slot_reclaimed=reclaim)


def parser():
    root = argparse.ArgumentParser(description=__doc__)
    commands = root.add_subparsers(dest='mode', required=True)
    for mode in ('inspect', 'check', 'verify', 'run'):
        cmd = commands.add_parser(mode)
        if mode != 'verify':
            cmd.add_argument('--lane-id', required=True)
        if mode == 'inspect':
            continue
        cmd.add_argument('--pinset', type=Path, required=True)
        cmd.add_argument('--pinset-sha256', required=True)
        cmd.add_argument('--java-home', type=Path, default=A.DEFAULT_JAVA)
        cmd.add_argument('--client-jar', type=Path, default=A.DEFAULT_CLIENT)
        cmd.add_argument('--probe-jar', type=Path, default=A.PROBE)
        if mode == 'verify':
            cmd.add_argument('--receipt', type=Path, required=True)
        else:
            cmd.add_argument('--receipts-root', type=Path, required=mode == 'run')
        if mode == 'run':
            cmd.add_argument('--execute', action='store_true', help='explicit live execution (external main-window authorization still required)')
            cmd.add_argument('--allow-transient-native-save', action='store_true', help='accept bounded audit of the one disposable native save after exit')
    return root


def dispatch(args):
    if args.mode == 'run':
        authorized(args)  # reject before cache/receipt/slot handling
        C.need(args.probe_jar == A.PROBE, 'Live launch requires the canonical tools probe path')
    frame, frame_raw, protocol = A.frozen_inputs()
    lane_id = args.receipt.parent.name if args.mode == 'verify' else args.lane_id
    order, index, lane = locate(frame, lane_id)
    details = describe(order, index, lane)
    if args.mode == 'inspect':
        return details | dict(status='REFERENCE_HOST_INSPECTED_NOT_LAUNCHED')
    pins = C.read_pinset(args.pinset, args.pinset_sha256)

    def load_report():
        A.probe_bytes(args.probe_jar, pins['reference'], frame_raw)
        return A.audit(args, frame)

    if args.mode == 'verify':
        return verify_archive(args.receipt, frame, frame_raw, protocol, lane, pins, args.pinset_sha256, load_report)
    probe = A.probe_bytes(args.probe_jar, pins['reference'], frame_raw)
    report = A.audit(args, frame)
    A.template_args(report)
    launch_plan(frame, report)
    if args.mode == 'check':
        campaign = args.receipts_root
        if campaign is not None:
            history(frame, order, index, campaign, pins)
        return details | dict(status='REFERENCE_HOST_INPUTS_CHECKED_NOT_LAUNCHED', pinset_sha256=args.pinset_sha256,
            probe_sha256=pins['reference'], code_sources=A.expected_sources(report, frame),
            preceding_prefix_checked=campaign is not None)
    return run_lane(args, frame, frame_raw, protocol, order, index, lane, pins, probe, report)


def main(argv=None):
    args = parser().parse_args(argv)
    try:
        result = dispatch(args)
    except CAUGHT as error:
        print(f'26.3 reference terrain host rejected: {failure_reason(error)}', file=sys.stderr)
        return 2
    sys.stdout.buffer.write(C.canonical(result))
    return 2 if result['status'] in (C.FAILED, PENDING) else 0


if __name__ == '__main__':
    sys.exit(main())
