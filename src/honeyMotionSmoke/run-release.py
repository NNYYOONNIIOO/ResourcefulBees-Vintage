"""Run the Honey SRG probe in the shared Forge 2859 / FFD 1.7.1 slot."""

import argparse
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE.parent / 'smoke/tools/runtime_slot.py'))
HEADLESS = runpy.run_path(str(HERE.parent / 'sculkSmoke/run-release.py'))
CONTACT = runpy.run_path(str(HERE / 'contact/verify.py'))
TWEAKER = 'com.teamresourceful.resourcefulbees.smoke.motion.launch.HoneyMotionTweaker'
LOG_CONFIG = '''<Configuration status="WARN"><Appenders><Console name="plain" target="SYSTEM_OUT">
<PatternLayout charset="UTF-8" pattern="%d{HH:mm:ss.SSS} [%t/%p] [%c] %m%n%ex{full}"/>
</Console></Appenders><Loggers><Root level="info"><AppenderRef ref="plain"/></Root></Loggers></Configuration>
'''


def require(condition, error):
    if not condition:
        raise ValueError(error)


def matrix(profile, name, sentinel, required_counts):
    path = profile / (name + '-result.txt')
    require(path.is_file(), f'Missing {name} matrix')
    rows = path.read_text(encoding='utf-8').splitlines()
    require(rows and rows[-1] == sentinel and all(sum(row.startswith(prefix) for row in rows) == count
            for prefix, count in required_counts.items()), f'Incomplete {name} matrix')
    return {'sentinel': sentinel, 'sha256': HEADLESS['sha'](path), 'rows': rows[:-1]}


def verify_matrices(profile, args):
    proof = {}
    if args.item_contact_expected:
        contact = matrix(profile, 'honey-contact', CONTACT['PASS'], {'contact=': 12})
        return {'contact': contact}
    if args.item_layer_expected:
        proof['item_layer'] = matrix(profile, 'honey-item-layer',
                                     f'PASS RB112 HONEY ITEM FLOW LAYER {args.item_layer_expected}: 14 ticks', {'layer=': 14})
        return proof
    if args.speed_expected:
        proof['horizontal'] = matrix(profile, 'honey-horizontal',
                                     f'PASS RB112 HONEY HORIZONTAL {args.speed_expected}: 28 moves', {'speed=': 28})
    if not args.speed_expected or args.item_expected:
        proof['motion'] = matrix(profile, 'honey-motion',
                                 f'PASS RB112 HONEY MOTION {args.expected}: 36 impulse samples; 6 natural drops; 3 item samples',
                                 {'impulse=': 36, 'drop=': 6, 'item=': 3})
    if args.item_expected:
        proof['item'] = matrix(profile, 'honey-item',
                               f'PASS RB112 HONEY ITEM {args.item_expected}: 96 still/shifts, 6 currents, 10 controls',
                               {'item=': 96, 'current=': 6, 'control=': 10})
    return proof


def run(args):
    require(not (args.item_expected or args.speed_expected or args.item_layer_expected) or args.expected == 'parity',
            'Item, speed, and layer checks require the production honey current')
    require(not args.item_contact_expected or (args.expected == 'parity'
            and not (args.item_expected or args.speed_expected or args.item_layer_expected)),
            '--item-contact-expected runs alone with --expected parity')
    require(not args.item_layer_expected or not (args.item_expected or args.speed_expected),
            '--item-layer-expected runs alone; do not combine it with --item-expected or --speed-expected')
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing external --scratch validation root')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    failure_log = receipts / f'{receipt.stem}-failed.log'
    require(not any(p.exists() or p.is_symlink() for p in (receipt, failure_log)), 'Use a fresh receipt name')
    paths = [p.resolve(strict=True) for p in (args.java, args.gradle_home, args.port_jar, args.ffd_jar, args.probe_jar)]
    require(not any(p.is_relative_to(scratch) for p in paths), 'Inputs must be outside the run directory')
    java, cache, port_jar, ffd_jar, probe_jar = paths
    STOCK['pinned_ffd'](ffd_jar)
    with ZipFile(port_jar) as port, ZipFile(probe_jar) as probe:
        require(b'FMLCorePluginContainsFMLMod: true' in port.read('META-INF/MANIFEST.MF')
                and b'func_70636_d' in port.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class'),
                'Expected the reobfuscated production JAR')
        probe.getinfo(TWEAKER.replace('.', '/') + '.class')
        if args.item_contact_expected:
            probe.getinfo('com/teamresourceful/resourcefulbees/smoke/motion/HoneyContactProbe.class')
    classpath = HEADLESS['server_classpath'](cache, probe_jar)
    hashes = {key: HEADLESS['sha'](path) for key, path in
              (('release', port_jar), ('ffd_1.7.1_9983436', ffd_jar), ('srg_probe', probe_jar),
               ('forge', classpath[1]), ('minecraft_server', classpath[2]))}
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 1, 'status': 'FAIL', 'sha256': hashes, 'launch_attempted': False,
             'child_exit_confirmed': False, 'jvm_exit': None}
    log = slot / 'forge.log'
    published = False
    try:
        try:
            profile, home, tmp = (slot / k for k in ('profile', 'home', 'tmp'))
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            home.mkdir()
            tmp.mkdir()
            config = slot / 'log4j2.xml'
            config.write_text(LOG_CONFIG, encoding='utf-8')
            (profile / '.rb-honey-motion-probe').write_text('release\n', encoding='utf-8')
            if not args.item_contact_expected:
                shutil.copytree(HERE / 'honey', profile / 'config/resourcefulbees/honey')
            staged_ffd = STOCK['stage'](ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True)
            staged_port = STOCK['stage'](port_jar, mods, 'resourcefulbees-port.jar')
            require(HEADLESS['sha'](staged_port) == hashes['release']
                    and HEADLESS['sha'](staged_ffd) == hashes['ffd_1.7.1_9983436'], 'Staged input changed')
            settings = {'rb.motion.expected': args.expected, 'rb.item.expected': args.item_expected,
                        'rb.speed.expected': args.speed_expected, 'rb.item.flow.layer': args.item_layer_expected}
            if args.item_contact_expected:
                settings['rb.item.contact'] = args.item_contact_expected
            cmd = [str(java), '-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                   '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
                   '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Duser.home={home}',
                   f'-Djava.io.tmpdir={tmp}', f'-Dlog4j.configurationFile={config.as_uri()}',
                   *(f'-D{k}={v}' for k, v in settings.items() if v is not None),
                   '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
                   '--tweakClass', TWEAKER, '--gameDir', str(profile)]
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home), HOME=str(home),
                       APPDATA=str(home), LOCALAPPDATA=str(home))
            proof.update(settings=settings, command=cmd)
            proof['jvm_exit'] = HEADLESS['launch'](java, cmd, profile, env, log, proof)
            proof['eula_or_server_properties_found'] = any(p.name.lower() in {'eula.txt', 'server.properties'}
                                                          for p in profile.rglob('*'))
            require(proof['child_exit_confirmed'] and proof['jvm_exit'] == 0
                    and not proof['eula_or_server_properties_found'], f'Honey probe exited {proof["jvm_exit"]}; see the log')
            proof['matrices'] = verify_matrices(profile, args)
            if args.item_contact_expected:
                CONTACT['validate_matrix'](proof['matrices']['contact'], args.item_contact_expected)
            proof['status'] = 'PASS'
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['log_tail'] = SLOT['log_tail'](log, 16000)
        safe = not proof['launch_attempted'] or proof['child_exit_confirmed']
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain'}
        if proof['status'] != 'PASS' and log.is_file():
            with log.open('rb') as source, failure_log.open('xb') as target:
                shutil.copyfileobj(source, target)
            proof['failure_log'] = str(failure_log)
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not proof['launch_attempted'] or proof['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f'{proof["status"]}: {receipt}')
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'ffd-jar', 'port-jar', 'probe-jar', 'scratch'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--receipt-name', required=True, type=HEADLESS['receipt_name'])
    parser.add_argument('--expected', choices=('baseline', 'parity'), required=True)
    parser.add_argument('--item-expected', choices=('legacy', 'parity'))
    parser.add_argument('--speed-expected', choices=('baseline', 'parity'))
    parser.add_argument('--item-layer-expected', choices=('baseline', 'parity'))
    parser.add_argument('--item-contact-expected', choices=('legacy', 'parity'))
    try:
        return run(parser.parse_args())
    except (OSError, ValueError, KeyError, BadZipFile, StopIteration) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
