"""Orchestrate one authorized ForgeGradle dev-mapped dedicated TCP smoke (Windows)."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import time

from windows_job import WindowsJob

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / 'src/smoke/tools'))
from runtime_slot import SLOT, reserve_runtime

FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FFD_COORD = 'curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
FFD_STAGED = 'mods/farmers-future-delight-9983436-dev.jar'
ROLES = ('server', 'client')
PREPARED = '.dedicated-dev-prepared'
KIND = 'forgegradle-dev-mapped'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def plain(path, directory=False):
    info = path.lstat()
    kind = stat.S_ISDIR if directory else stat.S_ISREG
    require(kind(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
            and path.resolve(strict=True) == path, f'Use an unredirected {"directory" if directory else "file"}: {path}')
    return path


class Layout:
    prepared_marker = PREPARED

    def __init__(self, validation):
        self.root = plain(validation.absolute(), directory=True)
        require(self.root != REPO and REPO not in self.root.parents and self.root not in REPO.parents,
                'Use the existing validation root outside the checkout')
        self.scratch = plain(self.root / 'run', directory=True)
        self.slot = self.scratch / SLOT
        self.state = self.work('server') / 'state'
        self.eula = self.game('server') / 'eula.txt'

    def work(self, role):
        return self.slot / role

    def game(self, role):
        return self.work(role) / 'run' / role

    def prepare(self):
        reserve_runtime(self.scratch)
        self.eula.parent.mkdir(parents=True)
        (self.slot / self.prepared_marker).touch(exist_ok=False)
        return self.eula

    def authorize(self, supplied):
        require(supplied.is_absolute() and supplied == self.eula,
                f'Explicitly pass the in-place operator EULA file: {self.eula}')
        if not os.path.lexists(self.eula):
            raise ValueError(f'Operator EULA record missing: {self.eula} (not created or copied)')
        for directory, names in ((self.slot, {'server', self.prepared_marker}), (self.work('server'), {'run'}),
                                 (self.game('server').parent, {'server'}), (self.eula.parent, {'eula.txt'})):
            require({item.name for item in plain(directory, directory=True).iterdir()} == names,
                    f'Not a fresh, prepared dedicated slot: {directory}')
        plain(self.slot / self.prepared_marker)
        return accepted_bytes(self.eula)


def accepted_bytes(path):
    data = plain(path).read_bytes()
    # A deliberately narrow subset of Java Properties; never author or normalize the file.
    lines = [line.lstrip(b' \t\f') for line in data.splitlines()]
    entries = [line for line in lines if line and not line.startswith((b'#', b'!'))]
    require(entries == [b'eula=true'], f'Expected an operator-recorded eula=true (optional comments): {path}')
    return data


def sha(path):
    with plain(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def read_marker(path):
    try:
        return plain(path).read_text(encoding='utf-8').strip()
    except FileNotFoundError:
        return None


def await_ready(server, state, port, deadline, tick=time.monotonic, sleep=time.sleep, *, runner="Gradle"):
    while tick() < deadline:
        code = server.poll()
        require(code is None, f'Server {runner} exited before readiness (exit {code}); guest not started')
        result = read_marker(state / 'server-result.txt')
        require(result is None, f'Server wrote a result before readiness: {result!r}; guest not started')
        marker = read_marker(state / 'server-ready.txt')
        if marker is not None:
            lines = marker.splitlines()
            require(len(lines) == 2 and lines[0] == str(port) and bool(lines[1].strip()),
                    f'Malformed server-ready.txt or wrong port (expected {port}); guest not started')
            return {'port': port, 'server_jvm': lines[1]}
        sleep(min(0.25, max(0, deadline - tick())))
    raise TimeoutError('Timed out waiting for server-ready.txt; guest not started')


def await_exit(children, state, job, deadline, tick=time.monotonic, sleep=time.sleep, *, runner="Gradle"):
    while tick() < deadline:
        exits = {role: children[role].poll() for role in ROLES}
        for role, code in exits.items():
            result = read_marker(state / f'{role}-result.txt')
            require(code in (0, None), f'{role} {runner} exited {code} (result: {result!r})')
            require(result in (None, 'PASS'), f'{role} fixture reported {result!r}')
            require(code is None or result == 'PASS', f'{role} {runner} exited 0 without a PASS result')
        if all(code == 0 for code in exits.values()) and job.active() == 0:
            return
        sleep(min(0.25, max(0, deadline - tick())))
    raise TimeoutError(f'Timed out waiting for both PASS results and the {runner} job to exit')


def plan(layout, args):
    auth = layout.authorize(args.authorized_eula)
    dedicated_init = plain(REPO / 'src/dedicatedSmoke/dedicated.init.gradle')
    mirror_init = plain(layout.root / 'use-verified-ffd.init.gradle')
    mirror = plain(layout.root / 'inputs/maven', directory=True)
    require(sha(mirror / FFD_COORD) == FFD_SHA, 'Expected the official FFD 1.7.1 file 9983436')
    home, java_home = (directory.resolve(strict=True) for directory in (args.gradle_home, args.java_home))
    java = plain(java_home / 'bin/java.exe')
    require('JAVA_VERSION="1.8.' in (java_home / 'release').read_text(encoding='utf-8'), 'Use Java 8')
    launchers = list((home / 'wrapper/dists/gradle-4.9-bin').glob('*/gradle-4.9/lib/gradle-launcher-4.9.jar'))
    require(len(launchers) == 1, f'Expected one local Gradle 4.9 distribution under {home}; will not download it')
    launcher = plain(launchers[0])
    common = [str(java), '-Xmx2G', '-cp', str(launcher), 'org.gradle.launcher.GradleMain', '--offline',
              '--no-daemon', '--console=plain', '--max-workers=2', '-Dorg.gradle.jvmargs=',
              '-Dnet.minecraftforge.gradle.test_certs=false', f'-Drb.pinnedMaven={mirror}',
              '-I', str(mirror_init), '-I', str(dedicated_init)]
    extra = {'server': [f'-PdedicatedSmokeAuthorizedEula={layout.eula}', f'-PdedicatedSmokePort={args.port}'],
             'client': [f'-PdedicatedSmokeStateDir={layout.state}']}
    commands = {role: [*common, '--project-cache-dir', str(layout.work(role) / 'project-cache'),
                       f'-PportWorkDir={layout.work(role)}', f'-PdedicatedSmoke={role}', *extra[role],
                       'runServer' if role == 'server' else 'runClient'] for role in ROLES}
    return auth, commands, home, java_home


def environment(tmp, home, java_home):
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'CLASSPATH', 'JAVA_OPTS', 'GRADLE_OPTS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS'}}
    env.update(JAVA_HOME=str(java_home), GRADLE_USER_HOME=str(home), TEMP=str(tmp), TMP=str(tmp), TMPDIR=str(tmp),
               JAVA_TOOL_OPTIONS=(f'-Djava.io.tmpdir="{tmp}" -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 '
                                  '-Dsun.net.client.defaultConnectTimeout=3000 -Dsun.net.client.defaultReadTimeout=3000'))
    return env


def supervise(layout, args, start, *, runner='Gradle'):
    """Shared bounded two-process lifecycle; neither entry point claims the other's slot."""
    children, errors, ready = {}, [], None
    job, stopped = None, True
    try:
        job = WindowsJob()
        ready_deadline = time.monotonic() + args.ready_seconds
        children['server'] = start(job, 'server')
        ready = await_ready(children['server'], layout.state, args.port, ready_deadline, runner=runner)
        early_exit = children['server'].poll()
        require(early_exit is None, f'Server {runner} exited after readiness (exit {early_exit}); guest not started')
        session_deadline = time.monotonic() + args.session_seconds
        children['client'] = start(job, 'client')
        await_exit(children, layout.state, job, session_deadline, runner=runner)
    except (Exception, KeyboardInterrupt) as failure:
        errors.append(f'{type(failure).__name__}: {failure}')
    finally:
        if job is not None:
            for cleanup in (job.stop, job.close):
                try:
                    cleanup()
                except (Exception, KeyboardInterrupt) as failure:
                    stopped = False
                    errors.append(f'Job cleanup ({cleanup.__name__}): {type(failure).__name__}: {failure}')

    # Job accounting can drain slightly before the root process handles signal.
    exits = {}
    for role, child in children.items():
        try:
            exits[role] = child.wait(timeout=5) if stopped else child.poll()
        except (OSError, subprocess.TimeoutExpired) as failure:
            stopped = False
            errors.append(f'{role} exit not confirmed: {failure}')
    return ready, children, exits, stopped, errors


def execute(layout, args, run_plan, receipt, logs):
    original, commands, home, java_home = run_plan
    scratch = layout.slot / 'dedicated-runner'
    scratch.mkdir()  # Exclusive claim. No runner ever deletes the slot or the operator file.
    mapped, unchanged = {}, False

    def start(job, role):
        tmp = scratch / f'{role}-tmp'
        tmp.mkdir()
        if role == 'server':
            require(accepted_bytes(layout.eula) == original, 'EULA record changed since preflight')
        return job.start(commands[role], REPO, environment(tmp, home, java_home), logs[role])

    ready, children, exits, stopped, errors = supervise(layout, args, start)
    sides = {}
    for role in ROLES:
        child = children.get(role)
        sides[role] = {'launcher_pid': None if child is None else child.pid,
                       'exit_code': exits.get(role), 'result': None, 'console': None}
        try:
            sides[role]['result'] = read_marker(layout.state / f'{role}-result.txt')
            if os.path.lexists(logs[role]):
                sides[role]['console'] = {'name': logs[role].name, 'sha256': sha(logs[role]) if stopped else None}
            staged = layout.game(role) / FFD_STAGED
            if stopped and os.path.lexists(staged):
                mapped[role] = sha(staged)
        except (OSError, ValueError) as failure:
            errors.append(f'{role} evidence: {failure}')
    try:
        unchanged = accepted_bytes(layout.eula) == original
        require(unchanged, 'Operator EULA bytes changed during the run')
    except (OSError, ValueError) as failure:
        errors.append(str(failure))
    if not errors:
        if set(mapped) != set(ROLES) or mapped['server'] != mapped['client'] or mapped['server'] == FFD_SHA:
            errors.append('Expected matching staged mapped FFD on both sides, not the official SRG bytes')
        elif not all(side['exit_code'] == 0 and side['result'] == 'PASS' and side['console']
                     for side in sides.values()):
            errors.append('Missing final exit, PASS, or console evidence')
    passed = not errors
    evidence = {'schema': 1, 'status': 'PASS' if passed else 'FAIL', 'acceptance': KIND,
                'standard_dedicated_tcp': passed, 'stock_srg_acceptance': False,
                'slot': str(layout.slot), 'loopback_port': args.port, 'ready': ready,
                'all_children_exited': stopped, 'errors': errors,
                'operator_eula': {'path': str(layout.eula), 'input_sha256': hashlib.sha256(original).hexdigest(),
                                  'unchanged': unchanged},
                'ffd': {'version': '1.7.1', 'file_id': 9983436, 'official_srg_input_sha256': FFD_SHA,
                        'staged_mapped_sha256': mapped}, **sides}
    publish(scratch, receipt, evidence)
    print(f'{evidence["status"]} ({KIND}): {receipt}')
    for error in errors:
        print(error, file=sys.stderr)
    return 0 if passed else 1


def publish(scratch, receipt, evidence):
    # Same-volume Windows rename publishes the complete receipt without overwriting one.
    pending = scratch / 'pending-receipt.json'
    with pending.open('x', encoding='utf-8') as file:
        file.write(json.dumps(evidence, ensure_ascii=False, indent=2) + '\n')
    pending.rename(receipt)


def bounded(left, right):
    def parse(value):
        number = int(value)
        if not left <= number <= right:
            raise argparse.ArgumentTypeError(f'Expected {left} through {right}')
        return number
    return parse


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    actions = parser.add_subparsers(dest='action', required=True)
    actions.add_parser('prepare', help='reserve the existing shared slot without writing any EULA')
    run = actions.add_parser('run', help='run the isolated dev-mapped pair after explicit authorization')
    run.add_argument('--authorized-eula', type=Path, required=True)
    run.add_argument('--receipt-name', required=True)
    run.add_argument('--dry-run', action='store_true', help='read-only preflight and command preview; no launch')
    run.add_argument('--java-home', type=Path, default=Path(r'C:\Program Files\Java\jdk1.8.0_202'))
    run.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    run.add_argument('--port', type=bounded(1, 65535), default=25567)
    run.add_argument('--ready-seconds', type=bounded(1, 3600), default=300)
    run.add_argument('--session-seconds', type=bounded(1, 3600), default=420)
    args = parser.parse_args()
    try:
        layout = Layout(args.validation_root)
        if args.action == 'prepare':
            print(f'Slot reserved; nothing accepted. Operator-supplied EULA path: {layout.prepare()}')
            return 0
        require(re.fullmatch(r'dedicated-[a-z0-9][a-z0-9-]{0,79}\.json', args.receipt_name),
                'Use a fresh dedicated-<lowercase-run-id>.json receipt name')
        receipts = plain(layout.root / 'receipts', directory=True)
        receipt = receipts / args.receipt_name
        logs = {role: receipt.with_suffix(f'.{role}.log') for role in ROLES}
        for path in (receipt, *logs.values()):
            require(not os.path.lexists(path), f'Receipt/log already exists: {path}')
        run_plan = plan(layout, args)
        if args.dry_run:
            print(json.dumps({'status': 'PLAN_ONLY', 'acceptance': KIND, 'stock_srg_acceptance': False,
                              'runtime': str(layout.slot), 'commands': run_plan[1]}, indent=2))
            return 0
        require(os.name == 'nt', 'The live launcher requires Windows job containment')
        return execute(layout, args, run_plan, receipt, logs)
    except (OSError, ValueError) as failure:
        print(f'Dedicated smoke refused: {failure}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
