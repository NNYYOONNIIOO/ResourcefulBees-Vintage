"""Opt-in Win32 smoke: run isolated Python, never stage or start Minecraft."""

import json
import os
from pathlib import Path
import re
import stat
import sys
from uuid import uuid4

from platform_reference import WORK, canonical, clean_env, desktop, need, read_local

EXPECTED_EXIT = 37  # Deliberately nonzero: a wrapper/default 0 would not pass.
TIMEOUT = 5
MAX_LOG = 4096
CHILD = r'''
import ctypes as ct
from ctypes import wintypes as w
import json
import os
import sys

kernel = ct.WinDLL('kernel32', use_last_error=True)
user = ct.WinDLL('user32', use_last_error=True)

def bind(dll, label, restype, *argtypes):
    func = getattr(dll, label)
    func.restype = restype
    func.argtypes = argtypes
    return func

def label(handle):
    buf = ct.create_unicode_buffer(128)
    info = bind(user, 'GetUserObjectInformationW', w.BOOL, w.HANDLE, ct.c_int,
                ct.c_void_p, w.DWORD, ct.POINTER(w.DWORD))
    if not handle or not info(handle, 2, buf, ct.sizeof(buf), None):
        raise ct.WinError(ct.get_last_error())
    return buf.value

thread_id = bind(kernel, 'GetCurrentThreadId', w.DWORD)()
thread_desktop = bind(user, 'GetThreadDesktop', w.HANDLE, w.DWORD)(thread_id)
station = bind(user, 'GetProcessWindowStation', w.HANDLE)()
input_desktop = bind(user, 'OpenInputDesktop', w.HANDLE, w.DWORD, w.BOOL, w.DWORD)(0, False, 1)
try:
    visible_name = label(input_desktop)
finally:
    if input_desktop:
        bind(user, 'CloseDesktop', w.BOOL, w.HANDLE)(input_desktop)

pid, nonce = os.getpid(), sys.argv[1]
print('stdout ' + json.dumps({'pid': pid, 'nonce': nonce, 'thread_desktop': label(thread_desktop),
      'station': label(station), 'input_desktop': visible_name, 'isolated': sys.flags.isolated,
      'no_pyc': sys.dont_write_bytecode, 'stdin_eof': sys.stdin.buffer.read(1) == b'',
      'cwd': os.getcwd(), 'tmp': os.environ['TMP'], 'temp': os.environ['TEMP']}, sort_keys=True), flush=True)
print(f'stderr {pid} {nonce}', file=sys.stderr, flush=True)
sys.exit(int(sys.argv[2]))
'''


def run():
    need(os.name == 'nt', 'the private desktop smoke needs Windows')
    scratch = WORK / 'tmp'
    scratch_id = canonical(scratch, stat.S_ISDIR)
    nonce = uuid4().hex
    log = scratch / f'r75-next-reference-private-desktop-{nonce}.log'
    exe = Path(sys.executable).resolve(strict=True)
    canonical(exe, stat.S_ISREG)
    sandbox = {key: str(scratch) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA', 'TEMP', 'TMP', 'TMPDIR')}
    env = clean_env(sandbox, os.environ)
    argv = [str(exe), '-I', '-B', '-c', CHILD, nonce, str(EXPECTED_EXIT)]
    child, log_id = None, None
    try:
        with log.open('xb', buffering=0) as sink:
            log_id = canonical(log, stat.S_ISREG)
            need(log_id.st_size == 0 and log_id.st_nlink == 1 and os.path.samestat(log_id, os.fstat(sink.fileno())),
                 'expected the exclusively opened empty smoke log')
            child = desktop.start(argv, scratch, env, sink)
            try:
                code = child.wait(timeout=TIMEOUT)
                need(child.poll() == code == EXPECTED_EXIT and not child.kill_requested, 'unexpected process exit')
            finally:
                # Never remove a log if the child might still be writing it.
                if child.returncode is None:
                    child.kill()
                    child.wait(timeout=TIMEOUT)
                os.fsync(sink.fileno())
        raw = read_local(log, MAX_LOG, single_link=True)
        rows = raw.splitlines()
        need(len(rows) == 2 and rows[0].startswith(b'stdout '), 'expected distinct child stdout and stderr in one log')
        report = json.loads(rows[0].removeprefix(b'stdout '))
        pid = child.pid
        need(type(pid) is int and 0 < pid < 2**32 and pid != os.getpid() and report['pid'] == pid,
             'child self-reported PID did not match the direct process handle')
        need(report['nonce'] == nonce and rows[1] == f'stderr {pid} {nonce}'.encode('ascii'),
             'the same child must write both streams')
        desk = report['thread_desktop']
        need(re.fullmatch(re.escape(desktop.DESKTOP_PREFIX) + '[0-9a-f]{32}', desk)
             and report['station'] + '\\' + desk == child.private_desktop
             and report['input_desktop'].casefold() == child.input_desktop.casefold() != desk.casefold(),
             'the child did not independently report the expected private, non-input desktop')
        need(report['isolated'] == 1 and report['no_pyc'] is True and report['stdin_eof'] is True
             and all(Path(report[key]) == scratch for key in ('cwd', 'temp', 'tmp')),
             'unexpected Python mode, stdin, working directory or temporary environment')
        return {'status': 'PRIVATE_DESKTOP_NON_MINECRAFT_PASS', 'pid': pid, 'exit': code,
                'input_desktop': report['input_desktop'], 'child_desktop': child.private_desktop,
                'stdout_stderr_verified': True, 'log_bytes': len(raw)}
    finally:
        if log_id is not None and child is not None and child.returncode is not None:
            need(os.path.samestat(scratch_id, canonical(scratch, stat.S_ISDIR)) and log.parent == scratch
                 and os.path.samestat(log_id, canonical(log, stat.S_ISREG)), 'refusing to remove a replaced smoke log')
            log.unlink()
        elif log_id is not None:
            print(f'Preserved smoke log because child exit is unconfirmed: {log}', file=sys.stderr)


if __name__ == '__main__':
    print(json.dumps(run() | {'log_removed': True}, sort_keys=True))
