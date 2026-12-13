"""Keep the two Gradle workers and all their JVM descendants in one Windows job."""

from contextlib import contextmanager
import ctypes as ct
from ctypes import wintypes as w
import subprocess
import sys
import time


# JobObjectExtendedLimitInformation. All handles are non-inheritable.
class BasicLimits(ct.Structure):
    _fields_ = [('times', ct.c_int64 * 2), ('flags', w.DWORD),
                ('working_set', ct.c_size_t * 2), ('process_limit', w.DWORD),
                ('affinity', ct.c_size_t), ('priority_and_scheduling', w.DWORD * 2)]


class Limits(ct.Structure):
    _fields_ = [('basic', BasicLimits), ('io', ct.c_uint64 * 6), ('memory', ct.c_size_t * 4)]


class Accounting(ct.Structure):
    _fields_ = [('times', ct.c_int64 * 4), ('faults', w.DWORD), ('total', w.DWORD),
                ('active', w.DWORD), ('terminated', w.DWORD)]


# Popen has no pre-exec hook on Windows. Do not let this child spawn Gradle
# until its job membership is set; it exits without spawning on pipe EOF.
GATED_CHILD = '''
import subprocess, sys
if sys.stdin.buffer.read(1) != b'G':
    sys.exit(125)
sys.exit(subprocess.call(sys.argv[1:], stdin=subprocess.DEVNULL,
                         creationflags=subprocess.CREATE_NO_WINDOW))
'''


def checked(result):
    if not result:
        raise ct.WinError(ct.get_last_error())
    return result


class WindowsJob:
    def __init__(self):
        kernel = ct.WinDLL('kernel32', use_last_error=True)

        def bind(name, result, *parameters):
            fn = getattr(kernel, name)
            fn.restype, fn.argtypes = result, parameters
            return fn

        create = bind('CreateJobObjectW', w.HANDLE, ct.c_void_p, w.LPCWSTR)
        configure = bind('SetInformationJobObject', w.BOOL, w.HANDLE, ct.c_int, ct.c_void_p, w.DWORD)
        self.query = bind('QueryInformationJobObject', w.BOOL, w.HANDLE, ct.c_int, ct.c_void_p,
                          w.DWORD, ct.c_void_p)
        self.open_process = bind('OpenProcess', w.HANDLE, w.DWORD, w.BOOL, w.DWORD)
        self.assign = bind('AssignProcessToJobObject', w.BOOL, w.HANDLE, w.HANDLE)
        self.terminate = bind('TerminateJobObject', w.BOOL, w.HANDLE, w.UINT)
        self.close_handle = bind('CloseHandle', w.BOOL, w.HANDLE)
        self.handle = checked(create(None, None))
        limits = Limits()
        limits.basic.flags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        try:
            checked(configure(self.handle, 9, ct.byref(limits), ct.sizeof(limits)))
        except BaseException:
            self.close()
            raise

    def start(self, command, cwd, env, log):
        with log.open('xb') as output:
            child = subprocess.Popen([sys.executable, '-I', '-B', '-c', GATED_CHILD, *map(str, command)],
                                     cwd=cwd, env=env, stdin=subprocess.PIPE, stdout=output,
                                     stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
        try:
            with child.stdin:
                handle = checked(self.open_process(0x0101, False, child.pid))  # SET_QUOTA | TERMINATE
                try:
                    checked(self.assign(self.handle, handle))
                finally:
                    self.close_handle(handle)
                child.stdin.write(b'G')
            return child
        except BaseException:
            # Assignment failure never releases the gate. If already assigned,
            # the caller's job cleanup also covers any descendants.
            child.kill()
            child.wait(timeout=5)
            raise

    def active(self):
        counts = Accounting()
        checked(self.query(self.handle, 1, ct.byref(counts), ct.sizeof(counts), None))
        return counts.active

    def stop(self):
        if self.active():
            checked(self.terminate(self.handle, 124))
        end = time.monotonic() + 10
        while self.active():
            if time.monotonic() >= end:
                raise TimeoutError('Windows job did not drain; do not reclaim the slot')
            time.sleep(0.05)

    def close(self):
        checked(self.close_handle(self.handle))


@contextmanager
def read_only_file(path):
    """Allow readers (including Java), deny writers and deletion until the run ends."""
    kernel = ct.WinDLL('kernel32', use_last_error=True)
    create = kernel.CreateFileW
    create.argtypes = (w.LPCWSTR, w.DWORD, w.DWORD, ct.c_void_p, w.DWORD, w.DWORD, w.HANDLE)
    create.restype = w.HANDLE
    close = kernel.CloseHandle
    close.argtypes, close.restype = (w.HANDLE,), w.BOOL
    # GENERIC_READ, FILE_SHARE_READ, OPEN_EXISTING, FILE_FLAG_OPEN_REPARSE_POINT.
    handle = create(str(path), 0x80000000, 1, None, 3, 0x00200000, None)
    if not handle or handle == ct.c_void_p(-1).value:
        raise ct.WinError(ct.get_last_error())
    try:
        yield
    finally:
        checked(close(handle))
