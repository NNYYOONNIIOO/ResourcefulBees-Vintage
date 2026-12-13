#!/usr/bin/env python3
"""Replay only standing Bee Box harvests in the existing stock Forge headless slot."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import UUID, uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../../sculkSmoke/run-release.py'))
STOCK, SLOT, sha = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.beeboxrelease'
PREFIX = PACKAGE.replace('.', '/') + '/'
TWEAKER = PACKAGE + '.launch.BeeBoxReleaseTweaker'
PORT_NAME = 'resourcefulbees-port.jar'
FFD_NAME = STOCK['FFD_FILE']
FFD = 'farmers_future_delight:bee'
COAL = 'resourcefulbees:coal_bee'
BOX = 'resourcefulbees:bee_box'
TEMP = 'resourcefulbees:bee_box_temp'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(value):
    if not re.fullmatch(r'[0-9a-fA-F]{64}', value):
        raise argparse.ArgumentTypeError('Use the SHA-256 of the intended release JAR')
    return value.lower()


def validate_archives(port, probe):
    with ZipFile(port) as release, ZipFile(probe) as witness:
        require(not any(name.startswith(('xy177/', PREFIX)) for name in release.namelist()),
                'The release bundles FFD or this probe')
        require(all(not name.endswith('.class') or name.startswith(PREFIX) for name in witness.namelist()),
                'The probe bundles game or production classes')
        target = release.read('com/teamresourceful/resourcefulbees/beebox/TileBeeBox.class')
        check = witness.read(PREFIX + 'BeeBoxReleaseProbe$Box.class')
        command = witness.read(PREFIX + 'BeeBoxReleaseProbe.class')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
        require(b'func_175733_a' in target and b'func_180237_b' in check and b'func_71556_a' in command,
                'Use the reobfuscated production JAR and beeBoxReleaseSrgProbeJar')


def validate_witness(proof, mode, run_id):
    require(isinstance(proof, dict), 'No fresh witness JSON')
    require(proof.get('status') == 'PASS' and proof.get('run_id') == run_id and proof.get('mode') == mode,
            proof.get('error', 'Missing current witness PASS'))
    require(proof.get('forge') == '14.23.5.2859' and proof.get('ffd') == '1.7.1:9983436'
            and proof.get('port') == PORT_NAME and '@' in proof.get('jvm', ''), 'Wrong runtime identity')
    require(json.loads(proof['world_override']) == {'replace': True, 'values': ['minecraft:bee']}, 'Wrong world tag override')
    phases = proof['phases']
    require(set(phases) == {'default', 'ffd-only', 'restored'}, 'Missing an entire phase')
    require({FFD, COAL} <= set(phases['default']['tag']) and phases['ffd-only']['tag'] == [FFD]
            and phases['restored']['tag'] == phases['default']['tag'], 'Wrong published tag before/after /reload')
    seen = set()
    for phase, data in phases.items():
        require(type(data['reload_result']) is int and data['reload_result'] == (0 if phase == 'default' else 1),
                f'{phase}: wrong command result')
        require([case['block'] for case in data['boxes']] == [BOX, TEMP], f'{phase}: expected both box forms')
        for case in data['boxes']:
            label = f"{phase}/{case['block']}"
            require(case['removed'] is True, f'{label}: not harvested')
            stored = case['stored']
            require(set(stored) == {FFD, COAL}, f'{label}: missing a captured control')
            for bee_id in stored.values():
                require(str(UUID(bee_id)) == bee_id and bee_id not in seen, f'{label}: invalid or reused original UUID')
                seen.add(bee_id)
            expected = {FFD: stored[FFD]} if phase == 'ffd-only' and mode == 'fixed' else stored
            require(case['released'] == expected, f'{label}: wrong spawned UUIDs')
            empty = [{'item': BOX, 'count': 1, 'occupants': 0, 'has_tag': False}]
            require(case['drops'] == (empty if case['block'] == BOX else []), f'{label}: wrong item drops')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--expected-port-sha256', type=digest, required=True)
    parser.add_argument('--expect-old', action='store_true', help='Use an archived pre-fix JAR; require the old extra Coal release')
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'])
    args = parser.parse_args()
    mode = 'pre-fix' if args.expect_old else 'fixed'
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing external validation run directory')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / (args.receipt_name or f'bee-box-release-ffd171-{mode}.json')
    require(not receipt.exists() and not receipt.is_symlink(), f'Receipt already exists: {receipt}')
    java, cache, port, probe, ffd = (path.resolve(strict=True) for path in
                                    (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    require(not any(path.is_relative_to(scratch) for path in (java, cache, port, probe, ffd)),
            'Keep all inputs outside the runtime slot tree')
    require(sha(port) == args.expected_port_sha256, 'Wrong pinned release JAR')
    STOCK['pinned_ffd'](ffd)
    validate_archives(port, probe)
    classpath = HEADLESS['server_classpath'](cache, probe)
    hashes = {PORT_NAME: args.expected_port_sha256, FFD_NAME: STOCK['FFD_SHA256'], 'probe': sha(probe),
              'forge': HEADLESS['FORGE_SHA'], 'minecraft_server': HEADLESS['SERVER_SHA']}
    run_id = str(uuid4())

    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    published = False
    try:
        profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
        log = slot / 'forge.log'
        status, proof, error = None, None, None
        try:
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            for staged in (STOCK['stage'](port, mods, PORT_NAME), STOCK['stage'](ffd, mods, FFD_NAME, reuse_input=True)):
                require(sha(staged) == hashes[staged.name], f'Staged input mismatch: {staged.name}')
            require(sha(probe) == hashes['probe'], 'Probe changed before launch')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.beeBoxRelease.mode={mode}',
                   f'-Drb.beeBoxRelease.id={run_id}', '-cp', os.pathsep.join(map(str, classpath)),
                   'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
            status = HEADLESS['launch'](java, cmd, profile, env, log, state)
            result = profile / 'bee-box-release.json'
            if result.is_file():
                proof = json.loads(result.read_text(encoding='utf-8'))
            validate_witness(proof, mode, run_id)
            require(status == 0 and all(state.values()), f'Unclean Java exit: {status}')
            require(not any((profile / n).exists() for n in ('eula.txt', 'server.properties')), 'Unexpected normal dedicated startup')
        except (OSError, ValueError, TypeError, KeyError, AttributeError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        passed = error is None
        outcome = ('pre-fix-coal-leak' if args.expect_old else 'fixed-membership') if passed else None
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        HEADLESS['publish_receipt'](slot, receipt, {
            'probe': 'bee-box-release-srg', 'mode': mode, 'run_id': run_id, 'passed': passed, 'observed': outcome,
            'exit_code': status, 'error': error, 'hashes': hashes, 'inputs': {'release': str(port), 'probe': str(probe), 'ffd': str(ffd)},
            'witness': proof, 'log_tail': SLOT['log_tail'](log, 16384), **state,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f"{'PASS' if passed else 'FAIL'} ({mode}): {receipt}")
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
