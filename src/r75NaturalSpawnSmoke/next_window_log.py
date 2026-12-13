"""Bind the R86 observer's console transaction to a supplied plan, witness and JVM PID."""

from hashlib import sha256
from io import BytesIO
import json
import re


_MAX_LOG, _MAX_PLAN, _MAX_WITNESS = 32 * 1024 * 1024, 8192, 8 * 1024 * 1024
_RUN = re.compile(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}')
_LOG_LINE = re.compile(rb'\[[0-9]{2}:[0-9]{2}:[0-9]{2}\] \[([^\]/]+)/([A-Z]+)\] \[([^\]]+)\]: (.*)')
_SERVER = re.compile(rb'Server thread')
# Java sources: 45f26de3 (named Forge logger) and 9c7e81b0 (LogUtils caller class).
# Fixed ModDev console abbreviates %c{2.} and appends /%markerSimpleName (empty here).
_SOURCES = {
    'forge': ('rb-forge', b'RB_LOOSE_WINDOW', b'rb_open_world_loose_bee_smoke', re.compile(rb'Client thread')),
    'reference': ('rb26', b'RB26_LOOSE_WINDOW', b'rb.op.LooseBeeObserver/',
                  re.compile(rb'modloading-worker-(?:0|[1-9][0-9]*)')),
}
_OBSERVER_LOGGERS = {source[2] for source in _SOURCES.values()}
_OBSERVER_TAGS = tuple(b' [' + logger + b']:' for logger in _OBSERVER_LOGGERS)


def _need(ok, reason):
    if not ok:
        raise ValueError(reason)


def _bounded(raw, limit, label):
    _need(type(raw) is bytes and 0 < len(raw) <= limit, f'{label}: expected nonempty bounded bytes')


def _unique_keys(pairs):
    result = {}
    for key, value in pairs:
        _need(key not in result, 'Duplicate JSON key in observer evidence')
        result[key] = value
    return result


def _bad_constant(_):
    raise ValueError('Nonfinite JSON constant in observer evidence')


def _object(raw, limit, label):
    _bounded(raw, limit, label)
    try:
        value = json.loads(raw.decode('utf-8'), object_pairs_hook=_unique_keys, parse_constant=_bad_constant)
    except RecursionError as error:
        raise ValueError(f'{label}: excessive JSON nesting') from error
    _need(type(value) is dict, f'{label}: expected a JSON object')
    return value


def _arm_tick(witness):
    ticks = witness.get('ticks')
    _need(type(ticks) is list and ticks and type(ticks[0]) is list and len(ticks[0]) == 2,
          'Witness lacks the first START/END tick span')
    start, end = ticks[0]
    _need(type(start) is int and type(end) is int and 0 <= start < (1 << 63) - 1 and end == start + 1,
          'Invalid first witness tick span')
    return start


def verify_log(log_raw, plan_raw, witness_raw, *, side, expected_run_id, expected_pid):
    """Return log-only bindings or raise ValueError. PID must come from a retained JVM handle."""
    _need(type(side) is str and side in _SOURCES, 'Unknown observer side')
    _need(type(expected_run_id) is str and _RUN.fullmatch(expected_run_id), 'Expected a frozen canonical run ID')
    _need(type(expected_pid) is int and 1 <= expected_pid < (1 << 32), 'Expected the actual Windows child JVM PID')
    _bounded(log_raw, _MAX_LOG, 'console log')
    _need(log_raw.endswith(b'\n'), 'Console log has an unterminated last line')

    schema, prefix, logger, freeze_thread = _SOURCES[side]
    plan = _object(plan_raw, _MAX_PLAN, 'plan')
    _need(plan.get('schema') == f'{schema}-open-world-loose-bee-plan/v2', 'Expected the selected side v2 observer plan')
    _need(plan.get('run_id') == expected_run_id, 'Plan run ID does not match the frozen run')
    plan_sha = sha256(plan_raw).hexdigest()
    witness = _object(witness_raw, _MAX_WITNESS, 'witness')
    _need(witness.get('schema') == f'{schema}-open-world-loose-bee-witness/v1', 'Wrong raw observer witness schema')
    _need(witness.get('status') == 'COMPLETE' and 'error' in witness and witness['error'] is None,
          'Witness is not a completed observer window')
    _need(witness.get('run_id') == expected_run_id and witness.get('plan_sha256') == plan_sha,
          'Witness does not bind the frozen run and exact plan bytes')
    tick = _arm_tick(witness)
    witness_sha = sha256(witness_raw).hexdigest()
    messages = tuple(prefix + b' ' + marker.encode('ascii') for marker in (
        f'PLAN_FROZEN {expected_run_id} {plan_sha} {expected_pid}',
        f'WINDOW_START {expected_run_id} {tick}',
        f'WINDOW_COMPLETE {expected_run_id} {witness_sha}',
    ))
    threads = (freeze_thread, _SERVER, _SERVER)

    count = 0
    for raw_line in BytesIO(log_raw):
        line = raw_line.removesuffix(b'\n').removesuffix(b'\r')
        row = _LOG_LINE.fullmatch(line)
        if row is None:
            _need(not any(tag in line for tag in _OBSERVER_TAGS), 'Malformed observer console line')
            continue
        thread, level, origin, message = row.groups()
        # Unrelated chatter cannot count. On either observer logger every line must be part
        # of this transaction: foreign run/side, malformed, extra, and failure markers fail closed.
        if origin not in _OBSERVER_LOGGERS:
            continue
        _need(origin == logger and level == b'INFO' and count < len(messages)
              and threads[count].fullmatch(thread) and message == messages[count],
              'Unexpected, failed, out-of-order or repeated observer log marker')
        count += 1
    _need(count == len(messages), 'Missing observer freeze, start or complete log marker')
    return {'status': 'OBSERVER_LOG_MATCHED_ONLY', 'side': side, 'run_id': expected_run_id, 'pid': expected_pid,
            'arm_tick': tick, 'plan_sha256': plan_sha, 'witness_sha256': witness_sha,
            'log_sha256': sha256(log_raw).hexdigest()}
