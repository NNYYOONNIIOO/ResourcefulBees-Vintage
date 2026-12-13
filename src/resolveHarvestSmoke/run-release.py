#!/usr/bin/env python3
"""Verify Resolve harvest against a reobfuscated release JAR in the shared headless Forge slot."""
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
PACKAGE = 'com.teamresourceful.resourcefulbees'
SMOKE = PACKAGE.replace('.', '/') + '/smoke/'
TWEAKER = PACKAGE + '.smoke.resolveharvest.launch.ResolveHarvestTweaker'


def validate_archives(port, probe):
    hive = PACKAGE.replace('.', '/') + '/hive/'
    with ZipFile(port) as release, ZipFile(probe) as witness:
        if any(name.startswith(('xy177/', SMOKE)) for name in release.namelist()):
            raise ValueError('Release bundled FFD or test classes')
        if any(name.endswith('.class') and not name.startswith(SMOKE) for name in witness.namelist()):
            raise ValueError('Probe must not bundle game or production classes')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
        witness.getinfo(SMOKE + 'ResolveHarvestProbe.class')
        target = release.read(hive + 'BlockResourcefulNest.class')
        checks = witness.read(SMOKE + 'ResolveHarvestChecks.class')
        if any(b'func_180639_a' not in cls for cls in (target, checks)):
            raise ValueError('Build separate SRG (not mapped development) production and probe JARs')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--receipt-name', type=SCULK['receipt_name'], default='resolve-harvest-ffd171-release.json')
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
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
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
        status, error, result = None, None, None
        log = slot / 'forge.log'
        try:
            status = SCULK['launch'](java, cmd, profile, env, log, state)
            verdict = profile / 'resolve-harvest-result.txt'
            if verdict.is_file():
                result = verdict.read_text(encoding='utf-8').strip()
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        eula = (profile / 'eula.txt').exists()
        server_properties = (profile / 'server.properties').exists()
        passed = (status == 0 and result == 'PASS' and error is None and all(state.values())
                  and not eula and not server_properties)
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        SCULK['publish_receipt'](slot, receipt, {
            'probe': 'resolve-harvest-srg', 'passed': passed, 'exit_code': status, 'result': result,
            'error': error, 'eula_present': eula, 'server_properties_present': server_properties,
            'hashes': hashes, 'log_tail': SLOT['log_tail'](log), **state,
            'runtime': {'path': str(slot), 'policy': 'discard_after_receipt' if discard else 'retain'},
        })
        published = True
    finally:
        if not state['launch_attempted'] or (published and state['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f"{'PASS' if passed else 'FAIL'}: {receipt}")
    return 0 if passed else 1


if __name__ == '__main__':
    raise SystemExit(main())
