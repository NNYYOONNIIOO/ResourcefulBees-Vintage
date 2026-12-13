#!/usr/bin/env python3
"""Drive real-player advancement inventory and cold save checks on stock Forge 2859."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SCULK = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
SLOT, STOCK, sha = (SCULK[key] for key in ('SLOT', 'STOCK', 'sha'))
FFD_NAME, FFD_SHA = (SCULK[key] for key in ('FFD_NAME', 'FFD_SHA'))
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.advancement'
PREFIX = PACKAGE.replace('.', '/') + '/'
TWEAKER = PACKAGE + '.launch.AdvancementSmokeTweaker'


def validate_archives(port, probe):
    # Only validate artifact separation and the probe's SRG linkage, not advancement JSON content.
    with ZipFile(port) as release, ZipFile(probe) as witness:
        release.getinfo('com/teamresourceful/resourcefulbees/ResourcefulBees.class')
        if any(name.endswith('.class') and name.startswith(('xy177/', PREFIX)) for name in release.namelist()):
            raise ValueError('Release bundled FFD or the test fixture')
        if any(name.endswith('.class') and not name.startswith(PREFIX) for name in witness.namelist()):
            raise ValueError('Probe must not bundle game or production classes')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
        witness.getinfo(PREFIX + 'AdvancementSmokeProbe.class')
        if b'func_75142_b' not in witness.read(PREFIX + 'AdvancementChecks.class'):
            raise ValueError('Use the separate SRG probe JAR, not mapped development classes')


def run_phase(phase, java, base_cmd, profile, env, slot, state):
    log = slot / f'forge-{phase}.log'
    cmd = base_cmd[:1] + [f'-Dresourcefulbees.advancementSmoke={phase}'] + base_cmd[1:]
    status, error, proof = None, None, None
    try:
        status = SCULK['launch'](java, cmd, profile, env, log, state)
        result = profile / f'advancement-{phase}.json'
        if result.is_file():
            proof = json.loads(result.read_text(encoding='utf-8'))
        if (not isinstance(proof, dict) or proof.get('phase') != phase or not proof.get('jvm')
                or proof.get('effective_side') != 'SERVER'
                or type(proof.get('jvm_started_ms')) is not int or proof['jvm_started_ms'] <= 0
                or not isinstance(proof.get('players'), dict) or not proof['players']
                or (phase == 'read' and proof.get('cold_trigger') is not True)):
            raise ValueError(f'Missing or invalid {phase} witness')
    except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
        error = f'{type(ex).__name__}: {ex}'
    return {**state, 'passed': status == 0 and error is None and all(state.values()),
            'exit_code': status, 'error': error, 'proof': proof, 'log_tail': SLOT['log_tail'](log, 6000)}


def phases_match(phases):
    if not all(phases.get(name, {}).get('passed') is True for name in ('write', 'read')):
        return False
    write, read = (phases[name]['proof'] for name in ('write', 'read'))
    return (read['jvm_started_ms'] > write['jvm_started_ms'] and read['jvm'] != write['jvm']
            and read['players'] == write['players'])


def publish_failure_logs(slot, receipt, phases):
    for phase, result in phases.items():
        log = slot / f'forge-{phase}.log'
        if log.is_file():
            target = receipt.with_name(f'{receipt.stem}.{phase}.failed.log')
            target.hardlink_to(log)  # Exclusive: never overwrite an earlier diagnostic.
            result['failure_log'] = target.name


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--receipt-name', type=SCULK['receipt_name'], default='advancement-ffd171-release.json')
    args = parser.parse_args()
    scratch = args.scratch.resolve(strict=True)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    if receipt.exists() or receipt.is_symlink():
        parser.error(f'Receipt already exists: {receipt}. Supply a new --receipt-name.')
    java, cache, port, probe, ffd = (path.resolve(strict=True) for path in
                                    (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    if sha(ffd) != FFD_SHA:
        raise ValueError("Use the original Farmer's Future Delight 1.7.1 file 9983436")
    validate_archives(port, probe)
    classpath = SCULK['server_classpath'](cache, probe)
    hashes = {'resourcefulbees-port.jar': sha(port), FFD_NAME: FFD_SHA, 'probe': sha(probe),
              'forge': SCULK['FORGE_SHA'], 'minecraft_server': SCULK['SERVER_SHA']}

    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    states, phases = [], {}
    published = False
    try:
        profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        tmp.mkdir()
        home.mkdir()
        for installed in (STOCK['stage'](port, mods, 'resourcefulbees-port.jar'),
                          STOCK['stage'](ffd, mods, FFD_NAME, reuse_input=True)):
            if sha(installed) != hashes[installed.name]:
                raise ValueError(f'Staged input mismatch: {installed.name}')
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                   APPDATA=str(home), LOCALAPPDATA=str(home))
        cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-cp', os.pathsep.join(map(str, classpath)),
               'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
        for phase in ('write', 'read'):
            state = {'launch_attempted': False, 'child_exit_confirmed': False}
            states.append(state)
            phases[phase] = run_phase(phase, java, cmd, profile, env, slot, state)
            if not phases[phase]['passed']:
                break
        clean = not ((profile / 'eula.txt').exists() or (profile / 'server.properties').exists())
        matched = phases_match(phases)
        passed = clean and matched
        children = [state for state in states if state['launch_attempted']]
        discard = all(state['child_exit_confirmed'] for state in children)
        if discard and not passed:
            publish_failure_logs(slot, receipt, phases)
        SCULK['publish_receipt'](slot, receipt, {
            'probe': 'advancement-srg', 'passed': passed, 'exit_code': 0 if passed else 1,
            'cold_pair_matched': matched, 'no_eula_or_server_properties': clean, 'hashes': hashes, 'phases': phases,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        children = [state for state in states if state['launch_attempted']]
        if not children or (published and all(state['child_exit_confirmed'] for state in children)):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(receipt)
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
