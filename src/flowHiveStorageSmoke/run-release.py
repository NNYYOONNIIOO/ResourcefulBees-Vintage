#!/usr/bin/env python3
"""Run the existing native Flow Hive Anvil matrix in the reusable headless Forge slot."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SCULK = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
SLOT, STOCK, sha = (SCULK[key] for key in ('SLOT', 'STOCK', 'sha'))
FFD_NAME, FFD_SHA = (SCULK[key] for key in ('FFD_NAME', 'FFD_SHA'))
PORT_NAME = 'resourcefulbees-port.jar'
BASE = 'com.teamresourceful.resourcefulbees'
PACKAGE = BASE + '.smoke.flowstorage'
TWEAKER = PACKAGE + '.launch.FlowHiveStorageTweaker'
PULSE_SENTINEL = 'holder pulse tick=81 before_release=false released_flagged=apiary,flow_hive empty_house=true'
PHASES = ('write', 'deliver', 'verify')


def validate_archives(port, probe):
    base = BASE.replace('.', '/') + '/'
    witness = PACKAGE.replace('.', '/') + '/'
    with ZipFile(port) as release, ZipFile(probe) as fixtures:
        if any(name.startswith(('xy177/', base + 'smoke/')) for name in release.namelist()):
            raise ValueError('Release bundled test or dependency classes')
        if any(name.endswith('.class') and not name.startswith(witness) for name in fixtures.namelist()):
            raise ValueError('Probe bundled test-external classes')
        fixtures.getinfo(TWEAKER.replace('.', '/') + '.class')
        holder = release.read(base + 'beehouse/TileBeeHouse.class')
        check = fixtures.read(witness + 'BeeHouseFlagChecks.class')
        if b'func_73660_a' not in holder or b'func_175656_a' not in check:
            raise ValueError('Use the current SRG probe and SRG release, not mapped dev JARs')


def phase(java, classpath, slot, profile, home, tmp, env, kind, row):
    cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
           '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
           f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Drb.flowHiveStorage.phase={kind}',
           '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
           '--tweakClass', TWEAKER, '--gameDir', str(profile)]
    log = slot / (kind + '.log')
    row.update({'phase': kind, 'launch_attempted': False, 'child_exit_confirmed': False,
                'exit_code': None, 'error': None, 'passed': False})
    try:
        state = {'launch_attempted': False, 'child_exit_confirmed': False}
        try:
            row['exit_code'] = SCULK['launch'](java, cmd, profile, env, log, state)
        finally:
            row.update(state)
        verdict = profile / f'flowhive-storage-{kind}-result.txt'
        row['lines'] = verdict.read_text(encoding='utf-8').splitlines() if verdict.is_file() else []
        row['passed'] = (row['exit_code'] == 0 and all(state.values())
                         and row['lines'][-1:] == [f'PASS RB112 FLOW HIVE STORAGE: {kind}']
                         and (kind != 'write' or PULSE_SENTINEL in row['lines']))
    except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
        row['error'] = f'{type(ex).__name__}: {ex}'
    row['eula_present'] = (profile / 'eula.txt').exists()
    row['server_properties_present'] = (profile / 'server.properties').exists()
    row['passed'] = row['passed'] and not (row['eula_present'] or row['server_properties_present'])
    row['log_tail'] = SLOT['log_tail'](log)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--receipt-name', type=SCULK['receipt_name'], required=True)
    parser.add_argument('--write-only', action='store_true', help='Run the writer only for a targeted historical negative')
    args = parser.parse_args()
    scratch = args.scratch.resolve(strict=True)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    if receipt.exists() or receipt.is_symlink():
        parser.error(f'Receipt already exists: {receipt}')
    java, cache, port, probe, ffd = (path.resolve(strict=True) for path in
                                     (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    if sha(ffd) != FFD_SHA:
        parser.error("Use the original Farmer's Future Delight 1.7.1 file 9983436")
    validate_archives(port, probe)
    classpath = SCULK['server_classpath'](cache, probe)
    hashes = {PORT_NAME: sha(port), FFD_NAME: FFD_SHA, 'probe': sha(probe),
              'forge': SCULK['FORGE_SHA'], 'minecraft_server': SCULK['SERVER_SHA']}

    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    rows = []
    published = False
    try:
        profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        tmp.mkdir()
        home.mkdir()
        for installed in (STOCK['stage'](port, mods, PORT_NAME), STOCK['stage'](ffd, mods, FFD_NAME, reuse_input=True)):
            if sha(installed) != hashes[installed.name]:
                raise ValueError(f'Staged input mismatch: {installed.name}')
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                   APPDATA=str(home), LOCALAPPDATA=str(home))
        planned = PHASES[:1] if args.write_only else PHASES
        for kind in planned:
            row = {}
            rows.append(row)
            phase(java, classpath, slot, profile, home, tmp, env, kind, row)
            if not row['passed']:
                break
        passed = len(rows) == len(planned) and all(row['passed'] for row in rows)
        discard = all(not row['launch_attempted'] or row['child_exit_confirmed'] for row in rows)
        SCULK['publish_receipt'](slot, receipt, {
            'probe': 'flow-hive-storage-srg', 'passed': passed, 'complete_matrix': passed and not args.write_only,
            'write_only': args.write_only, 'hashes': hashes, 'phases': rows,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        if not any(row['launch_attempted'] for row in rows) or (
                published and all(not row['launch_attempted'] or row['child_exit_confirmed'] for row in rows)):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f"{'PASS' if passed else 'FAIL'}: {receipt}")
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
