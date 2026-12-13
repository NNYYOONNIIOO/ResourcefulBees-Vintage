"""Wait for a guarded Forge checkpoint and interrupt only the process this launcher owns."""

import ctypes
import json
from pathlib import Path
import re
import runpy
import sys
import time

WAIT_TIMEOUT = 258
INTERRUPTED_EXIT = 86


def main(launcher_path, spec_path, log_path, run_id):
    spec = json.loads(Path(spec_path).read_text(encoding='utf-8'))
    profile = Path(spec['cwd']).resolve(strict=True)
    work = Path.cwd().resolve()
    log = Path(log_path).resolve()
    prefix = '-Dresourcefulbees.smoke.naturalOffspringPersistence.'
    marker = profile / '.rb-natural-offspring-persistence'
    phase = profile / 'offspring-persistence-write.json'
    ticket = profile / '.rb-offspring-await-interrupt'
    if not (re.fullmatch('[0-9a-f]{32}', run_id) and work.name == 'write' and profile.name == 'client'
            and profile.parent == work.parent and log.parent == work
            and marker.is_file() and marker.read_text(encoding='utf-8').strip() == run_id
            and all(prefix + key in spec['args'] for key in ('phase=write', 'interruptAfterFlush=true', f'runId={run_id}'))
            and not phase.exists() and not ticket.exists()):
        raise ValueError('Refusing to arm an unmarked or reused writer profile')

    launcher = runpy.run_path(launcher_path)['run']
    api = launcher.__globals__
    wait = api['wait']

    def wait_for_ticket(owned_handle, milliseconds):
        # The existing private desktop launcher supplies its own open process handle; no PID lookup.
        if milliseconds != 420_000:
            return wait(owned_handle, milliseconds)
        deadline = time.monotonic() + milliseconds / 1000
        while (remaining := int(1000 * (deadline - time.monotonic()))) > 0:
            status = wait(owned_handle, min(remaining, 200))
            if status != WAIT_TIMEOUT:
                return status
            if not ticket.is_file():
                continue
            try:
                report = json.loads(phase.read_text(encoding='utf-8'))
                if not (report['passed'] and report['phase'] == 'write' and report['runId'] == run_id
                        and report['explicitSaveEvents'] == 1 and report['explicitSave'] and report['interruptArmed']
                        and not report['integratedServerStopped']):
                    raise ValueError('The private writer ticket lacks a confirmed flush')
                if not api['terminate'](owned_handle, INTERRUPTED_EXIT):
                    raise ctypes.WinError(ctypes.get_last_error())
            except (OSError, ValueError, KeyError, TypeError) as error:
                print(f'Rejected private writer flush ticket: {error}', file=sys.stderr, flush=True)
                return WAIT_TIMEOUT  # Let the owner clean up this process using its failure code.
            print('Interrupted the owned private writer after its flush ticket', flush=True)
            return wait(owned_handle, 30_000)
        return WAIT_TIMEOUT  # Fall back to the launcher's existing timeout cleanup, not an accepted interruption.

    api['wait'] = wait_for_ticket
    try:
        return launcher(spec, str(log))
    finally:
        api['wait'] = wait


if __name__ == '__main__':
    sys.exit(main(*sys.argv[1:]))
