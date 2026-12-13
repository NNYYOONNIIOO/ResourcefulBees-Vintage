"""Private Windows desktop and direct Java handle; import does not create either."""

from hashlib import sha256
import math
import os
from pathlib import Path
import stat
import subprocess
from uuid import uuid4

LAUNCHER = Path(__file__).resolve().parents[2] / 'smoke/tools/win_private_desktop.py'
LAUNCHER_SHA = '7de97e7699830251e64e43cb5dd36f4b06bdb6154c7fce65ea1f0e0bca083c21'
DESKTOP_PREFIX = 'RBR75Next-'
WAIT_TIMEOUT, WAIT_SIGNALED = 258, 0
INFINITE = 0xffffffff
TERMINATED = 124


def launcher_source():
    info = LAUNCHER.lstat()
    if (not stat.S_ISREG(info.st_mode) or getattr(info, 'st_file_attributes', 0) & 0x400
            or LAUNCHER.resolve(strict=True) != LAUNCHER or not 0 < info.st_size < 16384):
        raise ValueError('Expected the fixed private desktop launcher source')
    with LAUNCHER.open('rb') as stream:
        raw = stream.read(16384)
    if len(raw) != info.st_size or sha256(raw).hexdigest() != LAUNCHER_SHA:
        raise ValueError('Fixed private desktop launcher changed')
    return raw


def launcher_api():
    # Reuse the pinned launcher bindings, not its CLI (which has a different timeout
    # and exposes the Python wrapper PID to Popen). Execute exactly the bytes checked.
    api = {'__file__': str(LAUNCHER), '__name__': '_r75_fixed_private_desktop'}
    exec(compile(launcher_source(), str(LAUNCHER), 'exec'), api)
    return api


def timeout_ms(timeout):
    if timeout is None:
        return INFINITE
    if timeout <= 0:
        return 0
    return min(INFINITE - 1, math.ceil(timeout * 1000))


class PrivateChild:
    """Direct child handle. No output polling or exit inferred from a log marker."""

    def __init__(self, api, argv, process, desktop, input_name, desktop_path):
        self._api = api
        self.args = tuple(argv)
        self._process, self._desktop = process, desktop
        self.input_desktop, self.private_desktop = input_name, desktop_path
        self.returncode = None
        self.kill_requested = False

    @property
    def pid(self):
        return self._process.pid

    def wait(self, timeout=None):
        if self.returncode is not None:
            return self.returncode
        a = self._api
        rc = a['wait'](self._process.process, timeout_ms(timeout))
        if rc == WAIT_TIMEOUT:
            raise subprocess.TimeoutExpired(self.args, timeout)
        ct, w = a['ct'], a['w']
        if rc != WAIT_SIGNALED:
            raise ct.WinError(ct.get_last_error())
        code = w.DWORD()
        if not a['get_exit'](self._process.process, ct.byref(code)):
            raise ct.WinError(ct.get_last_error())
        if code.value == 259:
            raise RuntimeError('Refusing ambiguous Java STILL_ACTIVE exit code')
        self.returncode = code.value
        a['close_handle'](self._process.process)
        a['close_desktop'](self._desktop)
        return self.returncode

    def poll(self):
        try:
            return self.wait(0)
        except subprocess.TimeoutExpired:
            return None

    def kill(self):
        if self.poll() is None:
            self.kill_requested = True
            a = self._api
            if not a['terminate'](self._process.process, TERMINATED) and self.poll() is None:
                raise a['ct'].WinError(a['ct'].get_last_error())


def start(argv, cwd, env, log_stream):
    a = launcher_api()
    ct, w, bind, kernel = a['ct'], a['w'], a['bind'], a['k']

    class StartupEx(ct.Structure):
        _fields_ = [('startup', a['Startup']), ('attributes', ct.c_void_p)]

    initialize = bind(kernel, 'InitializeProcThreadAttributeList', w.BOOL, ct.c_void_p, w.DWORD,
                      w.DWORD, ct.POINTER(ct.c_size_t))
    update = bind(kernel, 'UpdateProcThreadAttribute', w.BOOL, ct.c_void_p, w.DWORD, ct.c_size_t,
                  ct.c_void_p, ct.c_size_t, ct.c_void_p, ct.c_void_p)
    delete = bind(kernel, 'DeleteProcThreadAttributeList', None, ct.c_void_p)
    size = ct.c_size_t()
    initialize(None, 1, 0, ct.byref(size))
    if not size.value:
        raise ct.WinError(ct.get_last_error())
    attributes = ct.create_string_buffer(size.value)
    if not initialize(attributes, 1, 0, ct.byref(size)):
        raise ct.WinError(ct.get_last_error())

    desktop, created = None, False
    proc = a['Process']()
    try:
        desktop_name = DESKTOP_PREFIX + uuid4().hex
        desktop = a['create_desktop'](desktop_name, None, None, 0, 0x01ff, None)
        if not desktop:
            raise ct.WinError(ct.get_last_error())
        current = a['input_desktop'](0, False, 0x0001)
        if not current:
            raise ct.WinError(ct.get_last_error())
        try:
            input_name = a['name'](current)
            private_name = a['name'](desktop)
        finally:
            a['close_desktop'](current)
        if private_name != desktop_name or private_name.casefold() == input_name.casefold():
            raise RuntimeError('Refusing to launch on the input desktop')
        desktop_path = a['name'](a['window_station']()) + '\\' + private_name
        out_fd = os.dup(log_stream.fileno())
        try:
            with open(os.devnull, 'rb', buffering=0) as null:
                output = a['msvcrt'].get_osfhandle(out_fd)
                input_handle = a['msvcrt'].get_osfhandle(null.fileno())
                for handle in (output, input_handle):
                    os.set_handle_inheritable(handle, True)
                handles = (w.HANDLE * 2)(input_handle, output)
                # PROC_THREAD_ATTRIBUTE_HANDLE_LIST: inherit only these two handles.
                if not update(attributes, 0, 0x00020002, ct.byref(handles), ct.sizeof(handles), None, None):
                    raise ct.WinError(ct.get_last_error())
                info = StartupEx()
                info.startup.cb = ct.sizeof(info)
                info.startup.lpDesktop = desktop_path
                info.startup.dwFlags = 0x0100  # STARTF_USESTDHANDLES
                info.startup.hStdInput = input_handle
                info.startup.hStdOutput = info.startup.hStdError = output
                info.attributes = ct.cast(attributes, ct.c_void_p)
                command = ct.create_unicode_buffer(subprocess.list2cmdline(argv))
                block = ct.create_unicode_buffer('\0'.join(f'{k}={v}' for k, v in sorted(env.items(),
                    key=lambda pair: pair[0].casefold())) + '\0\0')
                child = PrivateChild(a, argv, proc, desktop, input_name, desktop_path)
                flags = 0x08000000 | 0x00000400 | 0x00080000  # no console, Unicode env, STARTUPINFOEX
                created = a['create_process'](argv[0], command, None, None, True, flags, block, str(cwd),
                                              ct.byref(info.startup), ct.byref(proc))
                if not created:
                    raise ct.WinError(ct.get_last_error())
        finally:
            os.close(out_fd)
    finally:
        delete(attributes)
        if created:
            a['close_handle'](proc.thread)
        elif desktop:
            a['close_desktop'](desktop)
    return child
