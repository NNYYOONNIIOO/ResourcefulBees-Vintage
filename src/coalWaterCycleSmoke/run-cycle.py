#!/usr/bin/env python3
"""Capture or compare the coal breathing and FloatGoal witness; never builds production."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import ZipFile

import cycle_protocol as P
import reference_runtime

HERE = Path(__file__).resolve().parent
FORGE = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
REFERENCE = runpy.run_path(str(HERE / '../smoke/fixtures/natural-offspring-persistence/reference/flight_reference_runtime.py'))
SLOT, STOCK, SHA = FORGE['SLOT'], FORGE['STOCK'], FORGE['sha']
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.watercycle'
PKG_ENTRY = PACKAGE.replace('.', '/') + '/'
TWEAKER = f'{PACKAGE}.launch.CoalWaterCycleTweaker'
TRACE = HERE / 'common' / PKG_ENTRY / 'WaterCycleTrace.java'
PROGRAM = HERE / 'reference/CoalWaterCycleReference.java'


def output_for(args, run_parent=None):
    scratch = (run_parent if run_parent is not None else args.scratch).resolve(strict=True)
    directory = SLOT['receipt_directory'](scratch, None)
    receipt = directory / args.receipt_name
    P.require(not receipt.exists() and not receipt.is_symlink(), f'Receipt already exists: {receipt}')
    return scratch, directory, receipt


def write_json(path, value):
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(value, stream, indent=2, allow_nan=False)
        stream.write('\n')


def forge_capture(args):
    scratch, receipts, output = output_for(args)
    java, cache, port, ffd, probe = (p.resolve(strict=True) for p in
                                     (args.java, args.gradle_home, args.port_jar, args.ffd_jar, args.probe_jar))
    port_hash, probe_hash = SHA(port), SHA(probe)
    P.require(SHA(ffd) == P.FFD_SHA, 'Expected the original FFD 1.7.1 mod file 9983436')
    P.require(port_hash == args.port_sha256, 'Port JAR does not match --port-sha256')
    if args.port_commit is not None:
        P.require(re.fullmatch(r'[0-9a-f]{40}', args.port_commit), 'Supply the actual 40-character release commit')
    else:
        P.require(re.fullmatch(r'[A-Za-z0-9_.-]{1,80}', args.port_candidate), 'Supply a simple candidate batch ID')
    with ZipFile(port) as release, ZipFile(probe) as witness:
        P.require(not any(n.startswith(('xy177/', PKG_ENTRY)) for n in release.namelist()),
                  'Unexpected probe or FFD classes in production')
        P.require(all(n.startswith(PKG_ENTRY) for n in witness.namelist() if n.endswith('.class')),
                  'Probe JAR must not bundle production or dependencies')
        bee = release.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        observed = witness.read(PKG_ENTRY + 'CoalWaterCycleProbe.class')
        P.require(b'func_70636_d' in bee and b'func_72870_g' in observed and b'updateEntity' not in observed,
                  'Expected separate SRG production and probe JARs')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
    cp = FORGE['server_classpath'](cache, probe)  # Verifies stock server and Forge universal hashes.
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    published = False
    try:
        profile, home, tmp = (slot / folder for folder in ('profile', 'home', 'tmp'))
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        home.mkdir()
        tmp.mkdir()
        staged_port = STOCK['stage'](port, mods, 'resourcefulbees-port.jar')
        staged_ffd = STOCK['stage'](ffd, mods, FORGE['FFD_NAME'], reuse_input=True)
        P.require(SHA(staged_port) == port_hash and SHA(staged_ffd) == P.FFD_SHA, 'Staged input hash changed')
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                   APPDATA=str(home), LOCALAPPDATA=str(home))
        cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-Drb.coalWaterCycle.release=true',
               '-cp', os.pathsep.join(map(str, cp)), 'net.minecraft.launchwrapper.Launch',
               '--tweakClass', TWEAKER, '--gameDir', str(profile)]
        log = slot / 'forge.log'
        rows, rc, error = [], None, None
        try:
            rc = FORGE['launch'](java, cmd, profile, env, log, state)
            P.require(rc == 0 and state['child_exit_confirmed'], f'Forge child exited {rc}')
            P.require(not any((profile / name).exists() for name in ('eula.txt', 'server.properties')),
                      'Normal dedicated-server startup detected')
            P.require(SHA(staged_port) == port_hash and SHA(staged_ffd) == P.FFD_SHA and SHA(probe) == probe_hash,
                      'Runtime input changed during capture')
            rows = (profile / P.WITNESS).read_text(encoding='utf-8').splitlines()
            P.parse(rows, 'forge')
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        proof = dict(schema=P.RECEIPT_SCHEMA, engine='forge', capture='forge-srg-registered-bees',
                     source=dict(port_commit=args.port_commit, port_candidate=args.port_candidate),
                     inputs=dict(forge=P.FORGE, ffd_file=P.FFD, ffd_sha256=P.FFD_SHA, port_sha256=port_hash,
                                 probe_sha256=probe_hash, universal_sha256=FORGE['FORGE_SHA'], server_sha256=FORGE['SERVER_SHA']),
                     passed=error is None, error=error, exit_code=rc, **state,
                     witness_name=P.WITNESS, witness_sha256=P.digest(rows) if rows else None, rows=rows,
                     log_sha256=SHA(log) if log.is_file() else None, log_tail=SLOT['log_tail'](log),
                     runtime=dict(path=str(slot), policy=('discard_after_receipt'
                                  if not state['launch_attempted'] or state['child_exit_confirmed'] else 'retain')))
        FORGE['publish_receipt'](slot, output, proof)
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept runtime with unpublished or unconfirmed diagnostics: {slot}')
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {output}')
    return 0 if proof['passed'] else 1


def reference_capture(args):
    scratch, receipts, output = output_for(args, args.existing_slot)
    donor = args.donor.resolve(strict=True)
    audited = {rel: SHA(donor / rel) for rel in P.DONOR}
    P.require(audited == P.DONOR, 'Donor Bee/Coal sources do not match the audited snapshot')
    bundle, java = args.bundle.resolve(strict=True), args.java25.resolve(strict=True)
    P.require(SHA(bundle) == REFERENCE['BUNDLE'] == P.BUNDLE_SHA and REFERENCE['INNER'] == P.INNER_SHA,
              'Wrong fixed 26.3 server bundle')
    hashes = dict(bundle_sha256=P.BUNDLE_SHA, inner_sha256=P.INNER_SHA, donor_sha256=audited,
                  fixture_sha256=SHA(PROGRAM), trace_source_sha256=SHA(TRACE))
    if args.existing_slot is not None:
        return reference_runtime.capture_cached(bundle, java, PROGRAM, TRACE, scratch, receipts, output, hashes,
                                                log_tail=SLOT['log_tail'], sha=SHA,
                                                publish_receipt=FORGE['publish_receipt'])
    return reference_runtime.capture(bundle, java, PROGRAM, TRACE, scratch, receipts, output, hashes,
                                     slot_tools=SLOT, extract_verified=REFERENCE['extract_verified'], sha=SHA,
                                     publish_receipt=FORGE['publish_receipt'])


def compare(args):
    def read(path, engine):
        path = path.resolve(strict=True)
        data = json.loads(path.read_text(encoding='utf-8'))
        parsed = P.verified_receipt(data, engine)
        identity = dict(path=str(path), receipt_sha256=SHA(path), witness_sha256=data['witness_sha256'],
                        inputs=data['inputs'], source=data.get('source'), capture=data['capture'])
        return parsed, identity

    ref, proof_ref = read(args.reference, 'reference')
    base, proof_base = read(args.baseline, 'forge')
    cand, proof_cand = read(args.candidate, 'forge') if args.candidate else (None, None)
    if proof_cand:
        a, b = proof_base['inputs'], proof_cand['inputs']
        P.require(a['port_sha256'] != b['port_sha256'] and all(a[k] == b[k] for k in a if k != 'port_sha256')
                  and a.keys() == b.keys(), 'A/B needs different port JARs and identical Forge/FFD/probe inputs')
    result = P.exact_regression(ref, base, cand) if args.exact_regression else P.comparison(ref, base, cand)
    report = dict(schema=P.REPORT_SCHEMA, inputs=dict(reference=proof_ref, baseline=proof_base, candidate=proof_cand),
                  **result)
    write_json(args.report, report)
    print(f'{"PASS" if report["passed"] else "FAIL"}: {args.report.resolve()}')
    return 0 if report['passed'] else 1


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    forge = modes.add_parser('forge', help='capture both registered Forge bees in one dedicated batch')
    reference = modes.add_parser('reference', help='capture inherited behavior in the fixed 26.3 GameTest')
    forge.add_argument('--scratch', type=Path, required=True, help='existing shared validation run parent')
    ref_runtime = reference.add_mutually_exclusive_group(required=True)
    ref_runtime.add_argument('--scratch', type=Path, help='existing shared validation run parent (stages the bundle)')
    ref_runtime.add_argument('--existing-slot', type=Path, help='reuse verified 26.3 jars via modern.cp in an independent slot')
    for command in (forge, reference):
        command.add_argument('--receipt-name', required=True, type=FORGE['receipt_name'], help='unused .json basename in sibling receipts')
    for name in ('java', 'gradle-home', 'port-jar', 'ffd-jar', 'probe-jar'):
        forge.add_argument('--' + name, type=Path, required=True)
    forge.add_argument('--port-sha256', required=True)
    source = forge.add_mutually_exclusive_group(required=True)
    source.add_argument('--port-commit')
    source.add_argument('--port-candidate')
    forge.set_defaults(run=forge_capture)
    for name in ('java25', 'bundle', 'donor'):
        reference.add_argument('--' + name, type=Path, required=True)
    reference.set_defaults(run=reference_capture)
    comparator = modes.add_parser('compare', help='inspect baseline vs fixed reference, or gate a candidate A/B offline')
    comparator.add_argument('--reference', type=Path, required=True)
    comparator.add_argument('--baseline', type=Path, required=True)
    comparator.add_argument('--candidate', type=Path)
    comparator.add_argument('--exact-regression', action='store_true',
                            help='require all Forge frames to match an already fixed baseline, and air to match 26.3')
    comparator.add_argument('--report', type=Path, required=True)
    comparator.set_defaults(run=compare)
    args = parser.parse_args(argv)
    if args.mode == 'compare' and args.exact_regression and args.candidate is None:
        comparator.error('--exact-regression requires --candidate')
    try:
        return args.run(args)
    except (OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')


if __name__ == '__main__':
    raise SystemExit(main())
