import ctypes as ct
from ctypes import wintypes as w
from pathlib import Path
import json, msvcrt, os, subprocess, sys, uuid

k = ct.WinDLL('kernel32', use_last_error=True)
u = ct.WinDLL('user32', use_last_error=True)
class Startup(ct.Structure):
    _fields_ = [('cb', w.DWORD), ('lpReserved', w.LPWSTR), ('lpDesktop', w.LPWSTR), ('lpTitle', w.LPWSTR),
                ('dwX', w.DWORD), ('dwY', w.DWORD), ('dwXSize', w.DWORD), ('dwYSize', w.DWORD),
                ('dwXCountChars', w.DWORD), ('dwYCountChars', w.DWORD), ('dwFillAttribute', w.DWORD),
                ('dwFlags', w.DWORD), ('wShowWindow', w.WORD), ('cbReserved2', w.WORD),
                ('lpReserved2', ct.c_void_p), ('hStdInput', w.HANDLE), ('hStdOutput', w.HANDLE), ('hStdError', w.HANDLE)]
class Process(ct.Structure):
    _fields_ = [('process', w.HANDLE), ('thread', w.HANDLE), ('pid', w.DWORD), ('tid', w.DWORD)]

def bind(dll, name, restype, *argtypes):
    call = getattr(dll, name)
    call.restype = restype
    call.argtypes = argtypes
    return call

create_desktop = bind(u, 'CreateDesktopW', w.HANDLE, w.LPCWSTR, w.LPCWSTR, ct.c_void_p, w.DWORD, w.DWORD, ct.c_void_p)
close_desktop = bind(u, 'CloseDesktop', w.BOOL, w.HANDLE)
input_desktop = bind(u, 'OpenInputDesktop', w.HANDLE, w.DWORD, w.BOOL, w.DWORD)
window_station = bind(u, 'GetProcessWindowStation', w.HANDLE)
user_info = bind(u, 'GetUserObjectInformationW', w.BOOL, w.HANDLE, ct.c_int, ct.c_void_p, w.DWORD, ct.POINTER(w.DWORD))
create_process = bind(k, 'CreateProcessW', w.BOOL, w.LPCWSTR, w.LPWSTR, ct.c_void_p, ct.c_void_p, w.BOOL, w.DWORD,
                      ct.c_void_p, w.LPCWSTR, ct.POINTER(Startup), ct.POINTER(Process))
wait = bind(k, 'WaitForSingleObject', w.DWORD, w.HANDLE, w.DWORD)
get_exit = bind(k, 'GetExitCodeProcess', w.BOOL, w.HANDLE, ct.POINTER(w.DWORD))
terminate = bind(k, 'TerminateProcess', w.BOOL, w.HANDLE, w.UINT)
close_handle = bind(k, 'CloseHandle', w.BOOL, w.HANDLE)

def name(handle):
    buf = ct.create_unicode_buffer(128)
    if not user_info(handle, 2, buf, ct.sizeof(buf), None):
        raise ct.WinError(ct.get_last_error())
    return buf.value

def run(spec, logfile):
    desktop_name = 'RBJeiSmoke-' + uuid.uuid4().hex
    desktop = create_desktop(desktop_name, None, None, 0, 0x01ff, None)
    if not desktop:
        raise ct.WinError(ct.get_last_error())
    try:
        current = input_desktop(0, False, 0x0001)
        if not current:
            raise ct.WinError(ct.get_last_error())
        try:
            input_name = name(current)
        finally:
            close_desktop(current)
        if input_name.lower() == name(desktop).lower():
            raise RuntimeError('Refusing to launch on the visible input desktop')
        desktop_path = name(window_station()) + '\\' + desktop_name
        print(f'Input desktop: {input_name}; private child desktop: {desktop_path}', flush=True)
        startup = Startup()
        startup.cb = ct.sizeof(startup)
        startup.lpDesktop = desktop_path
        startup.dwFlags = 0x0100 # STARTF_USESTDHANDLES
        proc = Process()
        env = dict(os.environ, **spec.get('environment', {}))
        env_block = ct.create_unicode_buffer('\0'.join(f'{key}={value}' for key, value in sorted(env.items())) + '\0\0')
        command = ct.create_unicode_buffer(subprocess.list2cmdline([spec['executable']] + spec['args']))
        with open(logfile, 'wb', buffering=0) as log, open(os.devnull, 'rb', buffering=0) as null:
            output = msvcrt.get_osfhandle(log.fileno())
            input_handle = msvcrt.get_osfhandle(null.fileno())
            for handle in [output, input_handle]:
                os.set_handle_inheritable(handle, True)
            startup.hStdOutput = startup.hStdError = output
            startup.hStdInput = input_handle
            if not create_process(spec['executable'], command, None, None, True, 0x08000400,
                                  env_block, spec['cwd'], ct.byref(startup), ct.byref(proc)):
                raise ct.WinError(ct.get_last_error())
            try:
                print(f'Private child PID: {proc.pid}', flush=True)
                if wait(proc.process, 420_000) == 258:
                    terminate(proc.process, 124)
                    wait(proc.process, 30_000)
                code = w.DWORD()
                if not get_exit(proc.process, ct.byref(code)):
                    raise ct.WinError(ct.get_last_error())
                print(f'Private child exit: {code.value}', flush=True)
                return code.value
            finally:
                close_handle(proc.thread)
                close_handle(proc.process)
    finally:
        close_desktop(desktop)

if __name__ == '__main__':
    sys.exit(run(json.loads(Path(sys.argv[1]).read_text(encoding='utf-8')), sys.argv[2]))
