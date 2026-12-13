"""Compile/replay offline, or collect one pre-registered 26.3 Plains census in the authorized shared slot."""
from __future__ import annotations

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

if __name__ == '__main__':
    sys.dont_write_bytecode = True  # Keep CLI imports read-only even without python -B.

import contract as c

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[1]
P = runpy.run_path(str(SRC / 'colonyGuiSmoke/reference/preflight.py'))  # Read-only input audit, never Controller staging.
RUNTIME = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
SLOT, WORK = P['SLOT'], P['WORK']
SOURCES = sorted((HERE / 'java').rglob('*.java'))
RESOURCES = HERE / 'resources'
SIDECAR = 'rb26-open-world-census.jar'
OFFLINE_RECEIPT = 'rb26-open-world-plains-compile-only.json'
RECEIPT = 'rb26-open-world/plains-run-v1'


def timestamp():
    return datetime.now(UTC).isoformat(timespec='seconds')


def encoded(value):
    return (json.dumps(value, indent=2, ensure_ascii=False, allow_nan=False) + '\n').encode('utf-8')


def write(path, raw):
    with path.open('xb') as file:
        file.write(raw)
        file.flush()
        os.fsync(file.fileno())


def receipt_name(value):
    if not re.fullmatch(r'rb26-open-world-[a-z0-9][a-z0-9-]{0,54}', value):
        raise argparse.ArgumentTypeError('Use a fresh rb26-open-world-<name> directory basename')
    return value


def child_exited(path, code):
    if code is None or code == 259 or not path.is_file():  # STILL_ACTIVE is not a confirmed exit.
        return False
    log = path.read_text(encoding='utf-8', errors='replace')
    return (re.findall(r'^Private child exit: (\d+)$', log, re.M) == [str(code)]
            and len(re.findall(r'^Private child PID: [1-9]\d*$', log, re.M)) == 1)


def audit(args):
    return P['audit'](P['default_build'](P['REBUILD']), WORK / 'inputs/mc-26.3.json', args.client_jar,
                      args.java_home, 'compact', baseline=P['REBUILD'])


def launch_inputs(plan, run_id, world_seed=c.SEED):
    # Parse only the JSON-style quoted lines emitted by the verified preflight's argfile formatter.
    args = [json.loads(line) for line in plan['files']['java.args'].splitlines()]
    controller = [arg for arg in args if arg.startswith('-Drb26.controller.')]
    c.need({arg.split('=')[0] for arg in controller} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}
        and len(controller) == 3 and args.count(P['DEV_MAIN']) == 1
        and not any(arg.startswith('-Drb26.openworld.') for arg in args), 'unexpected pinned client launch template')
    args = [arg for arg in args if arg not in controller]
    main = args.index(P['DEV_MAIN'])
    args[main:main] = [f'-Drb26.openworld.game={(SLOT / "game").as_posix()}',
                       f'-Drb26.openworld.id={run_id}', f'-Drb26.openworld.protocol={c.protocol_pin(world_seed)}',
                       f'-Drb26.openworld.seed={world_seed}']
    args[args.index('--username') + 1] = 'RB26_Plains'
    return P['argfile'](args).encode('utf-8')


def check_launch_input(raw, run_id, world_seed, *, legacy_pilot):
    args = [json.loads(line) for line in raw.decode('utf-8').splitlines()]
    c.need(all(isinstance(arg, str) for arg in args) and args.count(P['DEV_MAIN']) == 1, 'malformed archived Java launch')
    expected = {'-Drb26.openworld.id': run_id, '-Drb26.openworld.protocol': c.protocol_pin(world_seed)}
    if not legacy_pilot:
        expected['-Drb26.openworld.seed'] = str(world_seed)
    keys = expected.keys() | {'-Drb26.openworld.seed'}
    indices = [i for i, arg in enumerate(args) if arg.split('=', 1)[0] in keys]
    c.need(len(indices) == len(expected) and max(indices) < args.index(P['DEV_MAIN'])
           and {args[i] for i in indices} == {f'{k}={v}' for k, v in expected.items()}, 'archived Java launch seed/SHA mismatch')


def env_for(overrides):
    return {k: v for k, v in os.environ.items() if k.upper() not in overrides} | overrides


def compile_probe(verified, work, tmp, jar, log, env):
    classes = work / 'classes'
    classes.mkdir()
    argfile = work / 'javac.args'
    write(argfile, P['argfile'](['-classpath', ';'.join(verified['client_classpath_paths']), '--release', '25',
                                '-proc:none', '-encoding', 'UTF-8', '-d', str(classes), *map(str, SOURCES)]).encode('utf-8'))
    bin_dir = Path(verified['java_25']['home']) / 'bin'
    flags = ['-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp)]
    with log.open('xb') as output:
        print(f'Compiling {len(SOURCES)} isolated 26.3 probe sources', file=sys.stderr, flush=True)
        options = {'cwd': work, 'env': env, 'stdin': subprocess.DEVNULL, 'stdout': output, 'stderr': subprocess.STDOUT,
                   'creationflags': subprocess.CREATE_NO_WINDOW, 'timeout': 90, 'check': True}
        subprocess.run([str(bin_dir / 'javac.exe'), *flags, '@' + str(argfile)], **options)
        subprocess.run([str(bin_dir / 'jar.exe'), *flags, '--create', '--date=2000-01-01T00:00:00Z', '--file', str(jar),
                        '-C', str(classes), '.', '-C', str(RESOURCES), '.'], **options)
    return P['digest'](jar)


def checked_directory(path):
    info = path.lstat()
    c.need(path.is_absolute() and path.resolve(strict=True) == path and stat.S_ISDIR(info.st_mode)
           and not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
           f'expected a real validation directory: {path}')
    return info


@contextmanager
def offline_directory(path):
    parent = WORK / 'tmp'
    c.need(parent in path.parents, f'offline workspace must be a child of {parent}')
    checked_directory(path.parent)
    path.mkdir()  # Exclusive: never adopt or clear a pre-existing directory.
    identity = checked_directory(path)
    try:
        yield path
    finally:
        checked_directory(path.parent)
        c.need(os.path.samestat(checked_directory(path), identity), f'offline workspace was replaced: {path}')
        shutil.rmtree(path)


def compile_only(args):
    started = time.monotonic()
    receipt = WORK / OFFLINE_RECEIPT
    proof = {'schema': 'rb26-open-world/plains-compile-only-v1', 'baseline': P['REBUILD'],
             'started_utc': timestamp(), 'status': 'failed', 'launch_attempted': False, 'build_log_tail': None}
    code = 0
    with offline_directory(WORK / 'tmp' / f'rb26-plains-compile-{uuid4()}') as attempt:
        try:
            report = audit(args)
            c.need(not report['blockers'], f"Fixed input audit blocked: {report['blockers']}")
            world_seed = getattr(args, 'world_seed', c.SEED)
            proof.update(world_seed=world_seed, protocol_sha256=c.sha(c.protocol_bytes(world_seed)))
            with offline_directory(attempt / 'build') as work:
                tmp = work / 'tmp'
                tmp.mkdir()
                env = env_for(dict.fromkeys(('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS',
                                             '_JAVA_OPTIONS', 'CLASSPATH'), '')
                              | dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)))
                log = work / 'build.log'
                try:
                    digest = compile_probe(report['verified'], work, tmp, work / SIDECAR, log, env)
                finally:
                    proof['build_log_tail'] = RUNTIME['log_tail'](log)
            proof.update(status='compiled_offline_not_launched', probe_sha256=digest)
        except (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'[:2048]
            code = 130 if isinstance(error, KeyboardInterrupt) else 2
        proof.update(ended_utc=timestamp(), elapsed_seconds=round(time.monotonic() - started, 3))
        draft = attempt / 'receipt.json'
        write(draft, encoded(proof))
        checked_directory(WORK)
        c.need(receipt.resolve() == receipt, f'offline receipt must not link out of the validation root: {receipt}')
        os.replace(draft, receipt)  # Single latest short receipt, not one retained build per compiler invocation.
    if code:
        print(f'OFFLINE_COMPILE_FAILED {proof["error"]}; receipt={receipt}', file=sys.stderr, flush=True)
    else:
        print(f'COMPILED_OFFLINE_NOT_LAUNCHED sha256={digest} elapsed={proof["elapsed_seconds"]:.1f}s receipt={receipt}',
              flush=True)
    return code


def archive(runtime, evidence):
    names = {'build.log': 'build.log', 'desktop.txt': 'desktop.txt', 'client.log': 'client.log',
             'java.args': 'java.args', 'spec.json': 'spec.json', 'game/logs/latest.log': 'latest.log',
             'game/plains-plan.json': 'plains-plan.json', 'game/plains-source.json': 'plains-source.json'}
    for path in (*runtime.glob('game/crash-reports/*.txt'), *runtime.glob('hs_err_pid*.log')):
        names[path.relative_to(runtime).as_posix()] = path.name
    result = {}
    for src, name in names.items():
        path = runtime / src
        if path.is_file():
            dest = evidence / name
            with path.open('rb') as source, dest.open('xb') as output:
                shutil.copyfileobj(source, output)
            result[name] = P['digest'](dest)
    return result


def artifact_hashes(report):
    pins = report['required_pins']['fixed_jars_sha256']  # Verified by the fixed rebuild audit.
    return {key: pins[P[name]] for key, name in [('rb', 'RB_JAR'), ('neoforge', 'UNIVERSAL'),
                                                  ('olympus', 'OLYMPUS'), ('patched', 'PATCHED')]}


def evidence_file(path):
    info = path.lstat()
    c.need(stat.S_ISREG(info.st_mode) and not (getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
           f'expected an ordinary evidence file: {path}')
    return path


def replay(evidence, proof, world_seed):
    legacy = 'world_seed' not in proof  # Historical pilot had protocol SHA in java.args but no seed flag.
    seed = proof.get('world_seed', c.SEED)
    c.need(type(seed) is int and seed == world_seed and proof['protocol_sha256'] == c.protocol_pin(world_seed),
           'receipt seed/SHA does not match the requested Plains protocol')
    c.need(evidence_file(evidence / 'protocol.json').read_bytes() == c.protocol_bytes(world_seed), 'wrong archived Plains protocol bytes')
    files = proof['files']
    c.need(isinstance(files, dict) and {'java.args', 'desktop.txt', 'client.log', 'plains-plan.json', 'plains-source.json'} <= files.keys(),
           'missing bound archive members for Plains replay')
    for name, digest in files.items():
        c.need(name == Path(name).name and ':' not in name and name not in ('.', '..'), 'nonlocal archive filename')
        c.need(P['digest'](evidence_file(evidence / name)) == digest, f'changed archive {name}')
    c.need(P['digest'](evidence_file(evidence / 'preflight.json')) == proof['preflight_sha256'], 'changed preflight archive')
    c.need(proof['launch_attempted'] is True and proof['child_exit_confirmed'] is True and type(proof['exit_code']) is int
           and proof['exit_code'] == 0 and child_exited(evidence / 'desktop.txt', 0), 'no confirmed exit-zero Plains client')
    check_launch_input((evidence / 'java.args').read_bytes(), proof['run_id'], world_seed, legacy_pilot=legacy)
    return c.normalized_sample((evidence / 'plains-plan.json').read_bytes(), c.D['load']((evidence / 'plains-source.json').read_bytes()),
                               proof['run_id'], (evidence / 'client.log').read_text(encoding='utf-8', errors='replace'), world_seed=world_seed)


def verify(receipt, expected_pin=c.PROTOCOL_SHA):
    world_seed = c.seed_for_pin(expected_pin)
    raw = evidence_file(receipt).read_bytes()
    proof = c.D['load'](raw)
    c.need(proof['schema'] == RECEIPT and proof['baseline'] == P['REBUILD'] and proof['status'] in ('observed', 'unavailable'),
           'wrong receipt schema/baseline or census did not complete')
    expected = {key: P['PINS'][P[name]] for key, name in [('rb', 'RB_JAR'), ('neoforge', 'UNIVERSAL'), ('olympus', 'OLYMPUS')]}
    c.exact(proof['artifacts'], expected | {'patched': P['REBUILT_PATCHED_SHA']}, 'fixed reference artifacts')
    c.digest(proof['probe_sha256'], 'compiled probe SHA-256')
    sample = replay(receipt.parent, proof, world_seed)
    c.need(sample['status'] == proof['status'], 'receipt outcome mismatch')
    manifest = c.D['load'](evidence_file(receipt.with_name('manifest.json')).read_bytes())
    c.D['parse_manifest'](manifest, c.PLATFORM)
    c.need(manifest == c.manifest(sample, c.sha(raw), proof['artifacts'], world_seed=world_seed), 'changed normalized manifest')
    print(json.dumps(dict(status=sample['status'], world_seed=world_seed, protocol_sha256=expected_pin,
                          receipt_sha256=c.sha(raw), plan_sha256=sample.get('plan_sha256')), indent=2))
    return 0


def collect(args):
    started = time.monotonic()
    world_seed = args.world_seed
    raw_protocol = c.protocol_bytes(world_seed)
    receipts = RUNTIME['receipt_directory'](SLOT.parent, None)
    c.need(receipts == WORK / 'receipts' and receipts.is_dir(), 'expected the existing validation receipts directory')
    evidence = receipts / args.receipt_name
    evidence.mkdir()  # Never overwrite an earlier attempt, even if it failed.
    receipt = evidence / 'receipt.json'
    run_id = str(uuid4())
    proof = {'schema': RECEIPT, 'run_id': run_id, 'started_utc': timestamp(), 'world_seed': world_seed,
             'baseline': P['REBUILD'], 'runtime': str(SLOT), 'status': 'failed', 'launch_attempted': False,
             'exit_code': None, 'runner_sha256': P['digest'](Path(__file__)), 'contract_sha256': P['digest'](Path(c.__file__))}
    runtime, identity, sample, artefacts = None, None, None, None
    try:
        write(evidence / 'protocol.json', raw_protocol)
        proof['protocol_sha256'] = c.sha(raw_protocol)
        audit_report = audit(args)
        write(evidence / 'preflight.json', encoded({k: v for k, v in audit_report.items() if k != 'plan'}))
        proof['preflight_sha256'] = P['digest'](evidence / 'preflight.json')
        c.need(not audit_report['blockers'], f"Fixed input audit blocked: {audit_report['blockers']}")
        artefacts = artifact_hashes(audit_report)
        proof['artifacts'] = artefacts
        plan = audit_report['plan']
        runtime, identity = RUNTIME['reserve_runtime'](SLOT.parent)
        c.need(runtime == SLOT and runtime.resolve(strict=True) == SLOT, 'unexpected canonical client slot')
        for path in ('game/mods', 'tmp', 'home', 'compile'):
            (runtime / path).mkdir(parents=True)
        write(runtime / 'java.args', launch_inputs(plan, run_id, world_seed))
        write(runtime / 'game/plains.protocol.json', raw_protocol)
        write(runtime / 'spec.json', plan['files']['spec.json'].encode('utf-8'))
        write(runtime / 'game/options.txt', plan['files']['game/options.txt'].encode('utf-8'))
        write(runtime / 'game/.rb26-open-world', (run_id + '\n').encode('ascii'))
        env = env_for(plan['environment'])
        proof['probe_sha256'] = compile_probe(audit_report['verified'], runtime / 'compile', runtime / 'tmp',
                                               runtime / 'game/mods' / SIDECAR, runtime / 'build.log', env)
        print(f'{timestamp()} starting {SLOT}; receipt: {receipt}', flush=True)
        with (runtime / 'desktop.txt').open('xb') as log:
            proof['launch_attempted'] = True
            proof['java_start_utc'] = timestamp()
            proof['exit_code'] = subprocess.run(plan['private_desktop_argv'], cwd=runtime, env=env,
                                                 stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                                 creationflags=subprocess.CREATE_NO_WINDOW, timeout=480).returncode
    except (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError, KeyboardInterrupt) as error:
        proof['error'] = f'{type(error).__name__}: {error}'
    finally:
        confirmed = runtime is not None and child_exited(runtime / 'desktop.txt', proof['exit_code'])
        proof['child_exit_confirmed'] = confirmed
        safe = runtime is not None and (not proof['launch_attempted'] or confirmed)
        proof['runtime_policy'] = 'not_reserved' if runtime is None else 'retain_if_unconfirmed' if not safe else 'discard_after_receipt'
        if runtime is not None:
            try:
                proof['files'] = archive(runtime, evidence)
                c.need('error' not in proof, 'capture failed; see original error and archived logs')
                sample = replay(evidence, proof, world_seed)
                c.manifest(sample, '0' * 64, artefacts, world_seed=world_seed)  # Check the real aggregator schema before publication.
                proof['status'] = sample['status']
            except (OSError, ValueError, KeyError, TypeError) as error:
                sample = None
                proof.setdefault('error', f'{type(error).__name__}: {error}')
                if 'files' not in proof:
                    safe = False  # Do not discard the only diagnostic artifacts on archive failure.
                    proof['runtime_policy'] = 'retain_archive_failed'
        proof.update(ended_utc=timestamp(), elapsed_seconds=round(time.monotonic()-started, 3))
        write(receipt, encoded(proof))
        if sample is not None:
            write(evidence / 'manifest.json', encoded(c.manifest(sample, P['digest'](receipt), artefacts, world_seed=world_seed)))
        if safe:
            RUNTIME['discard_runtime'](SLOT.parent, runtime, identity)
        elif runtime is not None:
            print(f'Retained {runtime}: inspect before clearing', file=sys.stderr, flush=True)
    print(f'{proof["ended_utc"]} {proof["status"]}: {receipt}', flush=True)
    return 0 if sample is not None else 1


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client-jar', type=Path, help='official installed 26.3 client JAR (identity only)')
    parser.add_argument('--java-home', type=Path, help='cached Java 25 (default: D:/java25)')
    parser.add_argument('--world-seed', type=int, help='pre-registered seed; supply with --expected-protocol-sha256')
    parser.add_argument('--expected-protocol-sha256', type=str.lower, help='pre-registered SHA-256; required to run/replay a non-pilot seed')
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--compile-only', action='store_true', help='only pinned offline audit and javac/jar; never takes a slot')
    mode.add_argument('--receipt-name', type=receipt_name, help='authorized native client run in the canonical slot')
    mode.add_argument('--verify-receipt', type=Path, help='offline replay of archived native evidence')
    args = parser.parse_args(argv)
    expected = args.expected_protocol_sha256
    if expected is not None and expected not in c.INPUT['PROTOCOL_PINS'].values():
        parser.error('--expected-protocol-sha256 must be a pre-registered Plains SHA-256')
    if args.verify_receipt is not None:
        if any(v is not None for v in (args.client_jar, args.java_home, args.world_seed)):
            parser.error('--verify-receipt accepts only optional --expected-protocol-sha256')
    else:
        if args.client_jar is None:
            parser.error('compile/run requires --client-jar')
        if (args.world_seed is None) != (expected is None):
            parser.error('--world-seed and --expected-protocol-sha256 must be supplied together')
        if args.world_seed is None:
            args.world_seed = c.SEED
        elif c.INPUT['PROTOCOL_PINS'].get(args.world_seed) != expected:
            parser.error('--world-seed does not match --expected-protocol-sha256')
    try:
        if args.verify_receipt is not None:
            return verify(args.verify_receipt, expected or c.PROTOCOL_SHA)
        c.need(os.name == 'nt', 'requires the fixed Windows Java 25 client inputs')
        args.java_home = args.java_home or Path('D:/java25')
        return compile_only(args) if args.compile_only else collect(args)
    except (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError) as error:
        print(f'26.3 Plains census: {type(error).__name__}: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
