"""Compile the fixed native 26.3 End scout offline, run it in the one slot, or replay a receipt."""

import argparse
from contextlib import contextmanager
from datetime import UTC, datetime
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import stat
import subprocess
import sys
import time
from uuid import uuid4
from zipfile import BadZipFile

sys.dont_write_bytecode = True
import contract as c

P = c.PREFLIGHT
WORK, SLOT = P['WORK'], P['SLOT']
RUNTIME = runpy.run_path(str(c.HERE.parents[1] / 'smoke/tools/runtime_slot.py'))
SOURCES = sorted((c.HERE / 'java').rglob('*.java'))
RESOURCES = c.HERE / 'resources'
ERRORS = (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError)
CLIENT = Path('D:/curseforge/minecraft/Install/versions/26.3/26.3.jar')


def utc():
    return datetime.now(UTC).isoformat(timespec='seconds')


def encoded(data):
    return (json.dumps(data, ensure_ascii=False, allow_nan=False, indent=2) + '\n').encode('utf-8')


def publish(path, data):
    with path.open('xb') as out:
        out.write(data)
        out.flush()
        os.fsync(out.fileno())


def directory(path):
    info = path.lstat()
    c.require(path.resolve(strict=True) == path and stat.S_ISDIR(info.st_mode)
              and not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT), f'Unsafe directory: {path}')
    return info


@contextmanager
def compiler_work():
    parent = WORK / 'tmp'
    directory(parent)
    path = parent / f'rb26-end-compile-{uuid4()}'
    path.mkdir()
    identity = directory(path)
    try:
        yield path
    finally:
        directory(parent)
        c.require(path.parent == parent and os.path.samestat(directory(path), identity), 'Owned compiler directory was replaced')
        shutil.rmtree(path)


def audit(args):
    report = P['audit'](P['default_build'](c.BASELINE), WORK / 'inputs/mc-26.3.json', args.client_jar,
                        args.java_home, 'compact', baseline=c.BASELINE)
    c.require(not report['blockers'], f"Fixed 26.3 input audit blocked: {report['blockers']}")
    plan = report.pop('plan')
    files = [*SOURCES, *(p for p in RESOURCES.rglob('*') if p.is_file()), c.HERE / 'contract.py', Path(__file__).resolve(),
             c.HERE.parent / 'scout_contract.py', c.HERE.parents[1] / 'smoke/tools/runtime_slot.py']
    report['end_sidecar_sources'] = {p.relative_to(c.HERE.parents[1]).as_posix(): P['digest'](p) for p in files}
    return report, plan, c.pinned_origins(report)


def env_for(overrides):
    return {key: value for key, value in os.environ.items() if key.upper() not in overrides} | overrides


def verify_selectors(javap, options, patched, log, flags):
    """Resolve the exact non-remapped selectors against this pinned patched JAR."""
    root = c.HERE / 'java/rb26/endscout/mixin'
    for file, owner, count in [('EndCacheObserver.java', 'ServerChunkCache', 8), ('EndHolderObserver.java', 'ChunkMap', 2)]:
        source = (root / file).read_text(encoding='utf-8')
        selectors = set(re.findall(r'"([\w$]+)(\([^" ]*?\)[^" ]+)"', source))
        argv = [str(javap), *flags, '-p', '-s', '-classpath', patched, f'net.minecraft.server.level.{owner}']
        result = subprocess.run(argv, **(options | {'stdout': subprocess.PIPE, 'text': True, 'encoding': 'utf-8', 'errors': 'replace'}))
        declarations = set(re.findall(r'^\s+[^\n]*?\b([\w$]+)\([^\n]*\);\n\s+descriptor: ([^\n]+)$', result.stdout, re.M))
        c.require(len(selectors) == count and selectors <= declarations, f'{owner}: missing native hook selector {selectors - declarations}')
        log.write(f'{owner}: {count} exact native hook selectors verified\n'.encode('ascii'))


def compile_probe(preflight, work):
    verified = preflight['verified']
    tmp, classes = work / 'tmp', work / 'classes'
    tmp.mkdir()
    classes.mkdir()
    jar, args = work / c.SIDECAR, work / 'javac.args'
    cp = ';'.join(Path(p).as_posix() for p in verified['client_classpath_paths'])
    publish(args, P['argfile'](['-classpath', cp, '--release', '25', '-proc:none', '-encoding', 'UTF-8',
                                '-d', classes.as_posix(), *(p.as_posix() for p in SOURCES)]).encode('utf-8'))
    binary = Path(verified['java_25']['home']) / 'bin'
    flags = ['-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp)]
    env = env_for(dict.fromkeys(('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'), '')
                  | dict.fromkeys(('TMP', 'TEMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(tmp)))
    with (work / 'build.log').open('xb') as log:
        opts = dict(cwd=work, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                    creationflags=subprocess.CREATE_NO_WINDOW, timeout=90, check=True)
        subprocess.run([str(binary / 'javac.exe'), *flags, '@' + str(args)], **opts)
        subprocess.run([str(binary / 'jar.exe'), *flags, '--create', '--date=2000-01-01T00:00:00Z', '--file', str(jar),
                        '-C', str(classes), '.', '-C', str(RESOURCES), '.'], **opts)
        verify_selectors(binary / 'javap.exe', opts, verified['patched_dev_jar']['path'], log, flags)
    c.check_jar(jar, require_protocol=True)
    return jar


def launch_args(plan, run_id, origins, protocol_sha=c.PROTOCOL):
    args = [json.loads(line) for line in plan['files']['java.args'].splitlines()]
    controller = [arg for arg in args if arg.startswith('-Drb26.controller.')]
    c.require(len(controller) == 3 and {arg.split('=')[0] for arg in controller} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'} and args.count(P['DEV_MAIN']) == 1,
        'Unexpected pinned launch template')
    args = [arg for arg in args if arg not in controller]
    index = args.index(P['DEV_MAIN'])
    prefix = '-Drb26.endscout.'
    args[index:index] = [prefix + 'game=' + (SLOT / 'game').as_posix(), prefix + 'id=' + run_id,
                         c.PROTOCOL_PROPERTY + protocol_sha,
                         *(prefix + f'source.{key}=' + Path(value).as_posix() for key, value in origins.items())]
    args[args.index('--username') + 1] = 'RB26_EndScout'
    return P['argfile'](args).encode('utf-8')


def compile_only(args, expected_protocol_sha256):
    with compiler_work() as work:
        try:
            report, _, _ = audit(args)
            jar = compile_probe(report, work)
        finally:
            text = RUNTIME['log_tail'](work / 'build.log')
            if text:
                print(text.rstrip(), file=sys.stderr)
        print(f'COMPILED_OFFLINE_NOT_LAUNCHED protocol_sha256={expected_protocol_sha256 or c.PROTOCOL} probe_sha256={P["digest"](jar)}')
    return 0


def archive(runtime, evidence):
    names = {name: name for name in ('desktop.txt', 'client.log', 'java.args', 'spec.json')}
    names.update({f'game/{name}': name for name in ('end-witness.json', 'end-raw.json')})
    names.update({'game/logs/latest.log': 'latest.log', f'game/mods/{c.SIDECAR}': c.SIDECAR})
    for path in (*runtime.glob('game/crash-reports/crash-*.txt'), *runtime.glob('hs_err_pid*.log')):
        names[path.relative_to(runtime).as_posix()] = path.name
    for name, dest in names.items():
        path = runtime / name
        if path.is_file():
            publish(evidence / dest, path.read_bytes())


def collect(args, protocol, expected_protocol_sha256):
    digest = expected_protocol_sha256 or c.PROTOCOL
    directory(WORK / 'receipts')
    evidence = WORK / 'receipts' / args.receipt_name
    evidence.mkdir()  # Refuse to overwrite existing captures.
    receipt = evidence / 'receipt.json'
    run_id = str(uuid4())
    started = time.monotonic()
    proof = {'schema': c.RECEIPT, 'baseline': c.BASELINE, 'protocol_sha256': digest, 'run_id': run_id, 'status': 'FAIL',
             'start_utc': utc(), 'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False}
    runtime = identity = None
    try:
        publish(evidence / 'protocol.json', protocol)
        report, plan, origins = audit(args)
        publish(evidence / 'preflight.json', encoded(report))
        with compiler_work() as work:
            try:
                jar = compile_probe(report, work)
                proof['probe_sha256'] = P['digest'](jar)
                runtime, identity = RUNTIME['reserve_runtime'](SLOT.parent)
                c.require(runtime == SLOT and os.path.samestat(directory(runtime), identity), 'Wrong shared runtime')
                for name in ('game/mods', 'home', 'tmp'):
                    (runtime / name).mkdir(parents=True)
                publish(runtime / 'game/mods' / c.SIDECAR, jar.read_bytes())
            finally:
                log = work / 'build.log'
                if log.is_file():
                    publish(evidence / 'build.log', log.read_bytes())
        publish(runtime / 'java.args', launch_args(plan, run_id, origins, digest))
        publish(runtime / 'spec.json', plan['files']['spec.json'].encode('utf-8'))
        publish(runtime / 'game/options.txt', plan['files']['game/options.txt'].encode('utf-8'))
        publish(runtime / 'game/.rb26-end-scout', (run_id + '\n').encode('ascii'))
        publish(runtime / 'game/protocol.json', protocol)
        print(f'{utc()} starting {SLOT}; receipt {receipt}', flush=True)
        with (runtime / 'desktop.txt').open('xb') as log:
            proof.update(launch_attempted=True, java_start_utc=utc())
            proof['exit_code'] = subprocess.run(plan['private_desktop_argv'], cwd=runtime, env=env_for(plan['environment']),
                                                stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                                creationflags=subprocess.CREATE_NO_WINDOW, timeout=480).returncode
    except (*ERRORS, KeyboardInterrupt) as error:
        proof['error'] = f'{type(error).__name__}: {error}'
    finally:
        if runtime is not None:
            try:
                archive(runtime, evidence)
            except ERRORS as error:
                proof.update(error=f'Archive error: {error}', runtime_policy='retain_archive_failed')
            if (evidence / 'desktop.txt').is_file():
                desktop = (evidence / 'desktop.txt').read_text(encoding='utf-8', errors='replace')
                proof['child_pid'] = c.child_exit(desktop, proof['exit_code'])
                proof['child_exit_confirmed'] = proof['child_pid'] is not None
        safe = runtime is not None and 'runtime_policy' not in proof and (not proof['launch_attempted'] or proof['child_exit_confirmed'])
        proof.setdefault('runtime_policy', 'discard_after_receipt' if safe else 'retain_if_unconfirmed' if runtime else 'not_reserved')
        proof['files'] = {p.name: P['digest'](p) for p in sorted(evidence.iterdir())}
        if 'error' not in proof:
            try:
                c.require(proof['child_exit_confirmed'] and proof['exit_code'] == 0, 'No confirmed exit-zero JVM; see desktop/client logs')
                artifact = (evidence / 'end-witness.json').read_bytes()
                proof['status'], proof['summary'] = c.validate(protocol, (evidence / 'end-raw.json').read_bytes(), artifact,
                                                               run_id, origins, (evidence / 'client.log').read_text(encoding='utf-8', errors='replace'),
                                                               expected_protocol_sha256)
                c.replay(evidence, proof, expected_protocol_sha256)
            except ERRORS as error:
                proof.update(status='FAIL', error=f'{type(error).__name__}: {error}')
                proof.pop('summary', None)
        proof.update(end_utc=utc(), elapsed_seconds=round(time.monotonic() - started, 3))
        publish(receipt, encoded(proof))
        if safe:
            RUNTIME['discard_runtime'](SLOT.parent, runtime, identity)
        elif runtime is not None:
            print(f'Retained {runtime}; see {receipt}', file=sys.stderr, flush=True)
    print(f'{proof["end_utc"]} {proof["status"]} {receipt}', flush=True)
    if 'error' in proof:
        print(proof['error'], file=sys.stderr, flush=True)
    return int(proof['status'] == 'FAIL')


def receipt_name(value):
    if not re.fullmatch(r'rb26-end-scout-[a-z0-9][a-z0-9-]{0,49}', value):
        raise argparse.ArgumentTypeError('Use a fresh rb26-end-scout-<name> directory basename')
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client-jar', type=Path, default=CLIENT, help='fixed, installed official 26.3 client JAR for the input audit')
    parser.add_argument('--java-home', type=Path, default=Path('D:/java25'))
    c.add_protocol_options(parser)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--compile-only', action='store_true')
    mode.add_argument('--receipt-name', type=receipt_name, help='start one authorized client in rb-active-instance')
    mode.add_argument('--verify-receipt', type=Path, help='read-only replay of an archived receipt.json')
    args = parser.parse_args()
    try:
        protocol, expected = c.requested_protocol(args)
        if args.verify_receipt is not None:
            receipt = args.verify_receipt.resolve(strict=True)
            status, summary = c.replay(receipt.parent, c.parse(receipt.read_bytes()), expected)
            print(json.dumps({'status': status, 'summary': summary}, indent=2))
            return 0
        c.require(os.name == 'nt', 'The fixed Java 25 reference client is for Windows')
        return compile_only(args, expected) if args.compile_only else collect(args, protocol, expected)
    except ERRORS as error:
        print(f'26.3 End scout: {type(error).__name__}: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    raise SystemExit(main())
