#!/usr/bin/env python3
"""Capture the supported exit case or compare its receipts. Uses the pinned local inputs."""

import argparse
import json
import math
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import reference_runtime as R

CYCLE = runpy.run_path(str(HERE.parent / 'run-cycle.py'))
FORGE, SLOT, STOCK, SHA, P = (CYCLE[key] for key in ('FORGE', 'SLOT', 'STOCK', 'SHA', 'P'))
SCHEMA = 'coal-grounded-exit-v1'
WITNESS = 'coal-grounded-exit-result.txt'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.grounded'
PACKAGE_PATH = PACKAGE.replace('.', '/')
MAIN = 'CoalGroundedExitProbe'
TWEAKER = f'{PACKAGE}.launch.CoalGroundedExitTweaker'
PROGRAM = HERE / 'reference/CoalGroundedExitReference.java'
TRACE = HERE / 'common' / PACKAGE_PATH / 'GroundedExitTrace.java'
CASES = ('still-off', 'still-on', 'upward-off', 'upward-on')
ACTORS = {'reference': ('ref',), 'forge': ('rb', 'ffd')}
JUMP = 0.41999998688697815  # Widened 0.42F


def parse(rows, engine):
    keys = [(actor, case) for actor in ACTORS[engine] for case in CASES]
    P.require(len(rows) == len(keys) + 2 and rows[0] == f'{SCHEMA}\t{engine}'
              and rows[-1] == f'PASS\t{SCHEMA}', f'{engine}: incomplete grounded-exit frames')
    data = {}
    for row, key in zip(rows[1:-1], keys):
        actor, case = key
        want_jump = case.endswith('-on')
        incoming = 0.6 if case.startswith('upward-') else 0.0
        parts = row.split('\t')
        P.require(len(parts) == 15 and parts[:10] == ['sample', actor, case, '3', 'true', 'true', 'false', 'false',
                                                    str(actor != 'ffd').lower(), str(want_jump).lower()],
                  f'{actor}/{case}: wrong age, contact, goal or request')
        P.require(P.finite(parts[10]) == incoming and int(parts[11]) == int(want_jump),
                  f'{actor}/{case}: wrong incoming velocity or ground-jump count')
        impulse = P.finite(parts[12]) if want_jump else None
        P.require(want_jump or parts[12] == '-', f'{actor}/{case}: unexpected impulse sample')
        rise, velocity = map(P.finite, parts[13:])
        P.require(math.isclose(rise, incoming if impulse is None else impulse, rel_tol=0, abs_tol=1e-6),
                  f'{actor}/{case}: actual displacement contradicts the captured velocity')
        data[key] = dict(impulse=impulse, rise=rise, velocity=velocity, row=row)
    return data


def private_env(private_dir, private_profile):
    env = {key: value for key, value in os.environ.items() if key.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(private_dir), TEMP=str(private_dir), TMPDIR=str(private_dir), USERPROFILE=str(private_profile),
               APPDATA=str(private_profile), LOCALAPPDATA=str(private_profile))
    return env


def verified_rows(profile, engine):
    P.require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')),
              'Unexpected normal dedicated server files')
    rows = (profile / WITNESS).read_text(encoding='utf-8').splitlines()
    parse(rows, engine)
    return rows


def forge_capture(args):
    scratch, receipts, out = CYCLE['output_for'](args)
    java, cache, port, ffd, probe = (p.resolve(strict=True) for p in
                                     (args.java, args.gradle_home, args.port_jar, args.ffd_jar, args.probe_jar))
    inputs = dict(forge=P.FORGE, universal_sha256=P.UNIVERSAL_SHA, server_sha256=P.SERVER_SHA, ffd_file=P.FFD,
                  ffd_sha256=SHA(ffd), port_sha256=SHA(port), probe_sha256=SHA(probe))
    P.require(inputs['ffd_sha256'] == P.FFD_SHA and inputs['port_sha256'] == args.port_sha256,
              'Expected pinned 9983436 FFD and the requested RB SHA-256')
    with ZipFile(port) as release, ZipFile(probe) as witness:
        P.require(not any(n.startswith(('xy177/', PACKAGE_PATH + '/')) for n in release.namelist())
                  and all(n.startswith(PACKAGE_PATH + '/') for n in witness.namelist() if n.endswith('.class')),
                  'Expected a standalone probe and clean release JAR')
        bee = release.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        test = witness.read(f'{PACKAGE_PATH}/{MAIN}.class')
        P.require(b'func_70636_d' in bee and b'func_72870_g' in test and b'updateEntity' not in test,
                  'Expected SRG production and SRG probe classes')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
    cp = FORGE['server_classpath'](cache, probe)
    saved_log = out.with_suffix('.forge.log')
    P.require(not saved_log.exists() and not saved_log.is_symlink(), f'Sidecar already exists: {saved_log}')
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = dict(launch_attempted=False, child_exit_confirmed=False)
    published = False
    try:
        profile, private_dir, private_profile = (slot / folder for folder in ('profile', 'tmp', 'home'))
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        private_dir.mkdir()
        private_profile.mkdir()
        staged_port = STOCK['stage'](port, mods, 'resourcefulbees-port.jar')
        staged_ffd = STOCK['stage'](ffd, mods, FORGE['FFD_NAME'], reuse_input=True)
        P.require(SHA(staged_port) == inputs['port_sha256'] and SHA(staged_ffd) == inputs['ffd_sha256'],
                  'Staged Forge input changed')
        env = private_env(private_dir, private_profile)
        cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               f'-Duser.home={private_profile}', f'-Djava.io.tmpdir={private_dir}', '-Drb.coalGroundedExit.release=true',
               '-cp', os.pathsep.join(map(str, cp)), 'net.minecraft.launchwrapper.Launch',
               '--tweakClass', TWEAKER, '--gameDir', str(profile)]
        log = slot / 'forge.log'
        rc, error, rows = None, None, []
        try:
            rc = FORGE['launch'](java, cmd, profile, env, log, state)
            P.require(rc == 0 and state['child_exit_confirmed'], f'Forge child exited {rc}')
            rows = verified_rows(profile, 'forge')
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        can_discard = not state['launch_attempted'] or state['child_exit_confirmed']
        if can_discard and log.is_file():
            saved_log.hardlink_to(log)
        proof = dict(schema=SCHEMA, engine='forge', inputs=inputs, passed=error is None, error=error,
                     exit_code=rc, rows=rows, witness_sha256=P.digest(rows) if rows else None,
                     log_path=str(saved_log) if saved_log.is_file() else str(log),
                     log_sha256=SHA(log) if log.is_file() else None, **state)
        FORGE['publish_receipt'](slot, out, proof)
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept runtime for diagnostics: {slot}')
    return verdict(out, proof['passed'])


def reference_capture(args):
    existing, receipts, out = CYCLE['output_for'](args, args.existing_slot)
    java, bundle, donor = (p.resolve(strict=True) for p in (args.java25, args.bundle, args.donor))
    donor_sha = {rel: SHA(donor / rel) for rel in P.DONOR}
    P.require(SHA(bundle) == P.BUNDLE_SHA and donor_sha == P.DONOR, 'Wrong fixed 26.3 bundle or donor')
    inputs = dict(bundle_sha256=P.BUNDLE_SHA, inner_sha256=P.INNER_SHA, donor_sha256=donor_sha,
                  fixture_sha256=SHA(PROGRAM), trace_source_sha256=SHA(TRACE))
    modern, private_dir, private_profile = (existing / folder for folder in ('modern', 'tmp', 'home'))
    P.require(all(p.is_dir() and p.resolve() == p for p in (modern, private_dir, private_profile)),
              'Expected the existing independent 26.3 cache directories')
    jars = R.cached_classpath(bundle, existing, SHA)
    R.fresh_receipt_artifacts(receipts, out)
    attempt = modern / out.stem
    attempt.mkdir()
    classes = attempt / 'classes'
    classes.mkdir()
    cp = os.pathsep.join(map(str, (classes, *jars)))
    log = attempt / 'reference.log'
    children, rows, error = [], [], None
    env = private_env(private_dir, private_profile)
    vm = ['-Djava.awt.headless=true', f'-Duser.home={private_profile}', f'-Djava.io.tmpdir={private_dir}']
    try:
        R.run_child([str(java.with_name('javac' + java.suffix)), *('-J' + flag for flag in vm), '-proc:none',
                     '-encoding', 'UTF-8', '-cp', cp, '-d', str(classes), str(PROGRAM), str(TRACE)],
                    'javac', attempt, env, log, children)
        R.run_child([str(java), *vm, '-cp', cp, PROGRAM.stem, str(attempt / WITNESS)],
                    'gametest', attempt, env, log, children)
        rows = verified_rows(attempt, 'reference')
        P.require(SHA(PROGRAM) == inputs['fixture_sha256'] and SHA(TRACE) == inputs['trace_source_sha256'],
                  'Reference sources changed during capture')
    except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
        error = f'{type(ex).__name__}: {ex}'
    started = [child for child in children if child['started']]
    exited = bool(started) and all(child['child_exit_confirmed'] for child in started)
    diagnostics = R.preserve_diagnostics(attempt, log, out, SHA) if not started or exited else {}
    proof = dict(schema=SCHEMA, engine='reference', inputs=inputs, passed=error is None, error=error,
                 exit_code=children[-1]['exit_code'] if children else None, child_exit_confirmed=exited, processes=children,
                 witness_sha256=P.digest(rows) if rows else None, rows=rows, diagnostics=diagnostics,
                 log_sha256=SHA(log) if log.is_file() else None)
    FORGE['publish_receipt'](attempt, out, proof)
    return verdict(out, proof['passed'])


def read_receipt(path, engine):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    rows, inputs = receipt['rows'], receipt['inputs']
    P.require(receipt['schema'] == SCHEMA and receipt['engine'] == engine and receipt['passed'] is True
              and receipt['exit_code'] == 0 and receipt['child_exit_confirmed'] is True
              and receipt['witness_sha256'] == P.digest(rows), f'Incomplete or invalid receipt: {path}')
    if engine == 'reference':
        P.require(inputs['bundle_sha256'] == P.BUNDLE_SHA and inputs['inner_sha256'] == P.INNER_SHA
                  and inputs['donor_sha256'] == P.DONOR, f'Unpinned 26.3 receipt: {path}')
    else:
        P.require(inputs['forge'] == P.FORGE and inputs['universal_sha256'] == P.UNIVERSAL_SHA
                  and inputs['server_sha256'] == P.SERVER_SHA and inputs['ffd_file'] == P.FFD
                  and inputs['ffd_sha256'] == P.FFD_SHA, f'Unpinned Forge/FFD receipt: {path}')
    identity = dict(path=str(path.resolve()), sha256=SHA(path), inputs=inputs)
    return parse(rows, engine), identity


def compare(args):
    ref, ref_id = read_receipt(args.reference, 'reference')
    base, base_id = read_receipt(args.baseline, 'forge')
    cand, cand_id = read_receipt(args.candidate, 'forge') if args.candidate else (None, None)
    witnessed = (all(frames[(actor, 'still-on')]['impulse'] == JUMP for frames, actor in
                     ((ref, 'ref'), (base, 'rb'), (base, 'ffd')))
                 and ref[('ref', 'upward-on')]['impulse'] == 0.6
                 and all(base[(actor, 'upward-on')]['impulse'] == JUMP for actor in ACTORS['forge']))
    report = dict(schema=SCHEMA + '/comparison', reference=ref_id, baseline=base_id, candidate=cand_id,
                  baseline_difference_measured=witnessed, passed=witnessed)
    if cand is not None:
        before, after = (item['inputs'].copy() for item in (base_id, cand_id))
        P.require(before.pop('port_sha256') != after.pop('port_sha256') and before == after,
                  'A/B requires different RB JARs and identical probe/Forge/FFD inputs')
        ffd_identical = all(base[('ffd', case)] == cand[('ffd', case)] for case in CASES)
        controls_identical = all(base[('rb', case)] == cand[('rb', case)] for case in CASES if case != 'upward-on')
        corrected = cand[('rb', 'upward-on')]['impulse'] == ref[('ref', 'upward-on')]['impulse']
        report.update(ffd_identical=ffd_identical, rb_controls_identical=controls_identical, corrected=corrected,
                      passed=witnessed and ffd_identical and controls_identical and corrected)
    report['samples'] = {name: {f'{actor}/{case}': value for (actor, case), value in frames.items()}
                         for name, frames in [('reference', ref), ('baseline', base), ('candidate', cand)] if frames is not None}
    CYCLE['write_json'](args.report, report)
    return verdict(args.report, report['passed'])


def verdict(path, passed):
    print(f'{"PASS" if passed else "FAIL"}: {path}')
    return 0 if passed else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='mode', required=True)
    forge = commands.add_parser('forge')
    for key in ('java', 'gradle-home', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        forge.add_argument('--' + key, required=True, type=Path)
    forge.add_argument('--port-sha256', required=True)
    forge.set_defaults(run=forge_capture)
    reference = commands.add_parser('reference')
    for key in ('java25', 'bundle', 'donor', 'existing-slot'):
        reference.add_argument('--' + key, required=True, type=Path)
    reference.set_defaults(run=reference_capture)
    for capture in (forge, reference):
        capture.add_argument('--receipt-name', required=True, type=FORGE['receipt_name'])
    comparator = commands.add_parser('compare')
    for key in ('reference', 'baseline', 'report', 'candidate'):
        comparator.add_argument('--' + key, required=key != 'candidate', type=Path)
    comparator.set_defaults(run=compare)
    args = parser.parse_args()
    try:
        return args.run(args)
    except (OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')


if __name__ == '__main__':
    raise SystemExit(main())
