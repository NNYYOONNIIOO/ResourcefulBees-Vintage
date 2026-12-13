"""Coal-only fixed 26.3 launch: persist complete diagnostics and optionally reuse an existing reference cache."""

import os
from pathlib import Path
import subprocess
from zipfile import ZipFile

import cycle_protocol as P


def prepare_classpath(bundle, slot, extract_verified):
    library = slot / 'libs'
    library.mkdir()
    inner = slot / 'minecraft.jar'
    jars = [inner]
    with ZipFile(bundle) as source:
        extract_verified(inner, source, 'META-INF/versions/26.3/server-26.3.jar', P.INNER_SHA)
        for row in source.read('META-INF/libraries.list').decode('utf-8').splitlines():
            expected, _, entry = row.split('\t')
            jar = library / entry.rsplit('/', 1)[-1]
            P.require(jar not in jars, f'Duplicate bundled library: {entry}')
            extract_verified(jar, source, 'META-INF/libraries/' + entry, expected)
            jars.append(jar)
    return jars


def cached_classpath(bundle, slot, sha):
    entries = [Path(entry) for entry in (slot / 'modern.cp').read_text(encoding='utf-8-sig').strip().split(os.pathsep)]
    P.require(all(entry.is_absolute() for entry in entries), 'Cached classpath must contain absolute paths')
    inner, *jars = (entry.resolve(strict=True) for entry in entries)
    P.require(sha(inner) == P.INNER_SHA, 'Wrong cached 26.3 inner JAR')
    library = (slot / 'libs').resolve(strict=True)
    with ZipFile(bundle) as source:
        manifest = [row.split('\t') for row in source.read('META-INF/libraries.list').decode('utf-8').splitlines()]
    expected = {entry.rsplit('/', 1)[-1]: checksum for checksum, _, entry in manifest}
    P.require(len(expected) == len(manifest) and [jar.name for jar in jars] == list(expected)
              and all(jar.parent == library for jar in jars), 'Cached classpath does not match the bundled library list')
    for jar in jars:
        P.require(sha(jar) == expected[jar.name], f'Wrong cached library: {jar.name}')
    return [inner, *jars]


def run_child(cmd, name, profile, env, log, children):
    child = dict(stage=name, started=False, child_exit_confirmed=False, exit_code=None)
    children.append(child)
    with log.open('ab') as console:
        console.write(f'\n=== {name} ===\n'.encode('utf-8'))
        console.flush()
        with subprocess.Popen(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=console,
                              stderr=subprocess.STDOUT, creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0)) as process:
            child['started'] = True
            try:
                process.wait(timeout=100)
            finally:
                try:
                    if process.poll() is None:
                        process.kill()
                        process.wait()
                finally:
                    child.update(exit_code=process.returncode, child_exit_confirmed=process.returncode is not None)
    P.require(child['exit_code'] == 0, f'{name} exited {child["exit_code"]}')


def preserve_diagnostics(profile, log, output, sha):
    sidecars = {'console': (log, '.reference.log'),
                'minecraft_latest': (profile / 'logs/latest.log', '.reference-latest.log')}
    for i, crash in enumerate(sorted((profile / 'crash-reports').glob('crash-*.txt')), start=1):
        sidecars[f'crash_{i}'] = (crash, f'.reference-crash-{i}.txt')
    saved = {}
    for name, (source, suffix) in sidecars.items():
        if not source.is_file():
            continue
        target = output.with_suffix(suffix)
        # The receipt directory is a sibling of the managed slot. Atomically publish bytes,
        # including first/nested exceptions even if they are not in the final shutdown tail.
        target.hardlink_to(source)
        saved[name] = dict(path=str(target), sha256=sha(target), bytes=target.stat().st_size)
    return saved


def fresh_receipt_artifacts(receipts, output):
    for previous in receipts.glob(output.stem + '.reference*'):
        raise FileExistsError(f'Existing diagnostic artifact: {previous}; choose a new receipt name')
    receipts.mkdir(exist_ok=True)


def capture(bundle, java, program, trace, scratch, receipts, output, hashes, *,
            slot_tools, extract_verified, sha, publish_receipt):
    fresh_receipt_artifacts(receipts, output)
    slot, identity = slot_tools['reserve_runtime'](scratch)
    profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))

    def prepare():
        for directory in (profile, tmp, home):
            directory.mkdir()
        return prepare_classpath(bundle, slot, extract_verified)

    return capture_run(java, program, trace, slot, profile, tmp, home, output, hashes, prepare,
                       log_tail=slot_tools['log_tail'], sha=sha, publish_receipt=publish_receipt,
                       cleanup=lambda: slot_tools['discard_runtime'](scratch, slot, identity))


def capture_cached(bundle, java, program, trace, existing, receipts, output, hashes, *,
                   log_tail, sha, publish_receipt):
    modern, tmp, home = (existing / name for name in ('modern', 'tmp', 'home'))
    P.require((existing / 'modern.cp').is_file()
              and all(path.is_dir() and path.resolve() == path for path in (modern, tmp, home)),
              'Use an existing independent 26.3 cache (modern.cp, modern/, tmp/, home/)')
    fresh_receipt_artifacts(receipts, output)
    # This directory contains only fresh fixture classes, generated world and evidence.
    # Neither the cached jars nor shared Forge slot are copied, modified or reserved.
    attempt = modern / output.stem
    attempt.mkdir()
    return capture_run(java, program, trace, attempt, attempt, tmp, home, output, hashes,
                       lambda: cached_classpath(bundle, existing, sha), log_tail=log_tail, sha=sha,
                       publish_receipt=publish_receipt)


def capture_run(java, program, trace, slot, profile, tmp, home, output, hashes, prepare, *,
                log_tail, sha, publish_receipt, cleanup=None):
    log = slot / 'reference.log'
    witness = profile / 'reference.tsv'
    children, rows, error, published = [], [], None, False
    stage = 'prepare'
    try:
        try:
            jars = prepare()
            classes = slot / 'classes'
            classes.mkdir()
            classpath = os.pathsep.join(map(str, (classes, *jars)))
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TEMP=str(tmp), TMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            vm = ('-Djava.awt.headless=true', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}')
            compiler = java.with_name('javac' + java.suffix)
            stage = 'javac'
            run_child([str(compiler), *('-J' + flag for flag in vm), '-proc:none', '-encoding', 'UTF-8',
                       '-cp', classpath, '-d', str(classes), str(program), str(trace)], stage, profile, env, log, children)
            stage = 'gametest'
            run_child([str(java), *vm, '-cp', classpath, program.stem, str(witness)], stage, profile, env, log, children)
            stage = 'validate'
            P.require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')),
                      'Normal dedicated-server startup detected')
            P.require(sha(program) == hashes['fixture_sha256'] and sha(trace) == hashes['trace_source_sha256'],
                      'Reference fixture changed during capture')
            rows = witness.read_text(encoding='utf-8').splitlines()
            P.parse(rows, 'reference')
        except (OSError, ValueError, KeyError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'

        started = [child for child in children if child['started']]
        exited = bool(started) and all(child['child_exit_confirmed'] for child in started)
        can_discard = not started or exited
        artifacts = preserve_diagnostics(profile, log, output, sha) if can_discard and (error or cleanup is None) else {}
        proof = dict(schema=P.RECEIPT_SCHEMA, engine='reference', capture='26.3-coal-inheritance-proxy',
                     inputs=hashes, passed=error is None, error=error, failure_stage=stage if error else None,
                     exit_code=children[-1]['exit_code'] if children else None, processes=children,
                     launch_attempted=bool(started), child_exit_confirmed=exited,
                     witness_name='reference.tsv', witness_sha256=P.digest(rows) if rows else None, rows=rows,
                     log_sha256=sha(log) if log.is_file() else None, log_tail=log_tail(log),
                     diagnostics=artifacts, runtime=dict(path=str(slot), policy='discard_after_receipt'
                                                         if cleanup and can_discard else 'retain'))
        if cleanup is None and can_discard and witness.is_file():
            proof.update(witness_path=str(witness), witness_file_sha256=sha(witness))
        publish_receipt(slot, output, proof)
        published = True
    finally:
        started = [child for child in children if child['started']]
        if cleanup and published and all(child['child_exit_confirmed'] for child in started):
            cleanup()
        elif not published or not all(child['child_exit_confirmed'] for child in started):
            print(f'Kept runtime with unpublished or unconfirmed diagnostics: {slot}')
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {output}')
    for artifact in proof['diagnostics'].values():
        print(f'26.3 {"failure log" if error else "log"}: {artifact["path"]}')
    return 0 if proof['passed'] else 1
