#!/usr/bin/env python3
"""Verify both player harvests through the published A-Pick-O handler on stock Forge 2859."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../../sculkSmoke/run-release.py'))
STOCK, SLOT, sha = (HEADLESS[key] for key in ('STOCK', 'SLOT', 'sha'))
RB = 'com/teamresourceful/resourcefulbees/'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.hivebreaknested'
PREFIX = PACKAGE.replace('.', '/') + '/'
TWEAKER = PACKAGE + '.launch.NestedHiveBreakTweaker'
PORT = 'resourcefulbees-port.jar'
FFD = STOCK['FFD_FILE']
TRACE = ['outer-break', 'destroy-item', 'neighbor-break', 'neighbor-drops', 'outer-drops']
LANES = (('neighbor-converts', 'resourcefulbees:nest/grass/1'), ('neighbor-misses', 'minecraft:air'),
         ('neighbor-canceled', 'minecraft:grass'))


def require(ok, error):
    if not ok:
        raise ValueError(error)


def digest(value):
    if not re.fullmatch(r'[0-9a-fA-F]{64}', value):
        raise argparse.ArgumentTypeError('Use the independent SHA-256 of the intended release')
    return value.lower()


def preflight(args):
    scratch, java, cache, port, probe, ffd = (p.resolve(strict=True) for p in
        (args.scratch, args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing external validation run directory')
    require(java.is_file() and cache.is_dir() and all(not p.is_relative_to(scratch) for p in (java, cache, port, probe, ffd)),
            'Inputs must exist and stay outside the slot tree')
    require(sha(port) == args.expected_port_sha256, 'Wrong pinned production release SHA-256')
    STOCK['pinned_ffd'](ffd)
    with ZipFile(port) as release, ZipFile(probe) as witness:
        require(not any(n.startswith(('xy177/', 'net/minecraft/', 'net/minecraftforge/', RB + 'smoke/'))
                        for n in release.namelist()), 'The production JAR bundles the game, FFD, or a probe')
        require(all(not n.endswith('.class') or n.startswith(PREFIX) for n in witness.namelist()),
                'The probe JAR bundles non-probe classes')
        witness.getinfo(TWEAKER.replace('.', '/') + '.class')
        trial = witness.read(PREFIX + 'NestedHiveBreakProbe$Trial.class')
        handler = release.read(RB + 'enchantment/HiveBreakHandler.class')
        require(b'func_180237_b' in trial and b'func_175623_d' in trial and b'func_175623_d' in handler,
                'Use separately remapped (SRG) production and nested probe JARs')
    classpath = HEADLESS['server_classpath'](cache, probe)
    hashes = {'port': args.expected_port_sha256, 'probe': sha(probe), 'ffd': STOCK['FFD_SHA256'],
              'forge': HEADLESS['FORGE_SHA'], 'minecraft_server': HEADLESS['SERVER_SHA']}
    return scratch, java, port, probe, ffd, classpath, hashes


def validate_witness(proof, mode, run_id):
    require(isinstance(proof, dict), 'No fresh nested harvest witness')
    require(proof.get('status') == 'PASS' and proof.get('run_id') == run_id and proof.get('mode') == mode,
            proof.get('error', 'Wrong run ID, mode, or witness verdict'))
    require(proof['forge'] == '14.23.5.2859' and proof['ffd'] == '1.7.1:9983436' and proof['port'] == PORT
            and re.fullmatch(r'[1-9][0-9]*@[^@\s]+', proof['jvm']), 'Wrong Forge/FFD/release/JVM identity')
    cases = proof['cases']
    require([row['lane'] for row in cases] == [lane for lane, _ in LANES], 'Missing or reordered lanes')
    outer = 'minecraft:air' if mode == 'pre-fix' else 'resourcefulbees:nest/netherrack/1'
    for (lane, neighbor), row in zip(LANES, cases):
        canceled = lane == 'neighbor-canceled'
        order = TRACE[:3] + (TRACE[4:] if canceled else TRACE[3:])
        loot = ([] if canceled else ['minecraft:dirt@0x1']) + ['minecraft:netherrack@0x1']
        require(row['outer_removed'] is True and row['outer_broken'] is True
                and row['neighbor_harvested'] is (not canceled) and type(row['neighbor_damage']) is int
                and row['neighbor_damage'] == (0 if canceled else 1) and row['order'] == order,
                lane + ': wrong event ordering, result or wear')
        require(row['neighbor_block'] == neighbor and row['outer_block'] == outer,
                lane + ': wrong independent conversion outcome')
        require(row['event_drops'] == loot == row['spawned_drops'], lane + ': wrong ordinary harvest drops')


def run(args):
    scratch, java, port, probe, ffd, classpath, hashes = preflight(args)
    if args.preflight_only:
        print(f'PASS (preflight only): {len(classpath)} cached classpath JARs; ' + json.dumps(hashes, sort_keys=True))
        return 0
    if not args.receipt_name:
        raise ValueError('Supply a fresh --receipt-name')
    mode = 'pre-fix' if args.expect_old else 'fixed'
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    failed_log = receipt.with_suffix('.forge.log')
    require(not any(p.exists() or p.is_symlink() for p in (receipt, failed_log)), 'Receipt or diagnostic already exists')
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    state = {'launch_attempted': False, 'child_exit_confirmed': False}
    published = False
    run_id = uuid4().hex
    try:
        profile, tmp, home = (slot / p for p in ('profile', 'tmp', 'home'))
        log = slot / 'forge.log'
        witness, status, error = None, None, None
        try:
            for path in (profile / 'mods', tmp, home):
                path.mkdir(parents=True)
            staged = {STOCK['stage'](port, profile / 'mods', PORT): hashes['port'],
                      STOCK['stage'](ffd, profile / 'mods', FFD, reuse_input=True): hashes['ffd'], probe: hashes['probe']}
            require(all(sha(p) == h for p, h in staged.items()), 'A staged input differs from its pin')
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home), JAVA_TOOL_OPTIONS='-XX:-UsePerfData')
            logging = slot / 'log4j2.xml'
            logging.write_bytes((HERE / '../../beekeeperSaveSmoke/log4j2-headless.xml').read_bytes())
            cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Dlog4j.configurationFile={logging.as_uri()}',
                   f'-Drb.hiveBreakNested.mode={mode}', f'-Drb.hiveBreakNested.id={run_id}', '-cp', os.pathsep.join(map(str, classpath)),
                   'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
            status = HEADLESS['launch'](java, cmd, profile, env, log, state)
            result = profile / 'hive-break-nested.json'
            if result.is_file():
                witness = json.loads(result.read_text(encoding='utf-8'))
            validate_witness(witness, mode, run_id)
            require(status == 0 and all(state.values()), f'Unclean Java exit: {status}')
            require(not any((profile / p).exists() for p in ('eula.txt', 'server.properties')), 'Normal dedicated startup')
            require(all(sha(p) == h for p, h in staged.items()), 'A JAR changed during launch')
        except (OSError, ValueError, KeyError, TypeError, AttributeError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        passed = error is None
        discard = not state['launch_attempted'] or state['child_exit_confirmed']
        diagnostic = None
        if not passed and discard and log.is_file():
            failed_log.hardlink_to(log)
            diagnostic = failed_log.name
        HEADLESS['publish_receipt'](slot, receipt, {
            'schema': 1, 'probe': 'hive-break-nested-srg', 'mode': mode, 'run_id': run_id, 'passed': passed,
            'observed': ('outer-snapshot-lost' if args.expect_old else 'independent-snapshots') if passed else None,
            'exit_code': status, 'error': error, 'sha256': hashes, 'witness': witness,
            'log_tail': SLOT['log_tail'](log, 16384), 'log_file': diagnostic, **state,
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('scratch', 'java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--expected-port-sha256', type=digest, required=True)
    parser.add_argument('--expect-old', action='store_true', help='Require all three outer snapshots to be lost on a known pre-f95358a7 SRG JAR')
    parser.add_argument('--receipt-name', type=HEADLESS['receipt_name'])
    parser.add_argument('--preflight-only', action='store_true', help='Check pinned artifacts without reserving the slot or calling Java')
    try:
        return run(parser.parse_args())
    except (OSError, ValueError, BadZipFile, KeyError) as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')


if __name__ == '__main__':
    raise SystemExit(main())
