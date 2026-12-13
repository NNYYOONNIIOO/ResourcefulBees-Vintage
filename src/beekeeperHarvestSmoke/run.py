"""Verify beekeeper harvesting on Forge 2859 with FFD 1.7.1 in the shared client slot."""
import argparse
import json
import math
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import UUID
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SMOKE = HERE.parent / 'smoke'
STOCK = runpy.run_path(str(SMOKE / 'fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SMOKE / 'tools/runtime_slot.py'))
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
CONFIG = 'config/farmers_future_delight/workstations/profession_workstations.json'
EXAMPLE = 'assets/farmers_future_delight/workstations/_example_profession_workstations.json'
CLASSES = 'com/teamresourceful/resourcefulbees/'
GOAL = CLASSES + 'trade/BeekeeperHarvestGoal.class'
WORK = CLASSES + 'trade/FfdBeekeeperWork.class'
PROBE = CLASSES + 'smoke/harvest/BeekeeperHarvestProbe.class'
REPLACEMENT_WITNESS = CLASSES + 'smoke/harvest/ReplacementDeliveryWitness.class'
REPLACEMENT = 'replacement-delivery'
PROBE_JAR = 'rb-beekeeper-harvest-probe.jar'
VERDICT = 'beekeeper-harvest.json'
SHEAR = 'farmers_future_delight:block.beehive.shear'


def sha(path):
    return STOCK['sha'](path, 'sha256')


def check_inputs(args):
    if sys.platform != 'win32':
        raise ValueError('Use the shared Windows private-desktop launcher')
    args.scratch = args.scratch.resolve(strict=True)
    if args.scratch.name != 'run' or any((p / '.git').exists() for p in (args.scratch, *args.scratch.parents)):
        raise ValueError('Use the existing validation run directory outside the checkout')
    for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher'):
        path = getattr(args, name).resolve(strict=True)
        if path.is_relative_to(args.scratch):
            raise ValueError(f'{name} must be outside the shared runtime')
        setattr(args, name, path)
    inputs = {
        'installer.jar': args.installer,
        'resourcefulbees.jar': args.port_jar,
        STOCK['FFD_FILE']: args.ffd_jar,
        PROBE_JAR: args.probe_jar,
    }
    hashes = {name: sha(path) for name, path in inputs.items()}
    if hashes['installer.jar'] != INSTALLER_SHA or hashes[STOCK['FFD_FILE']] != STOCK['FFD_SHA256']:
        raise ValueError(f'Expected the pinned Forge 2859 installer and FFD {STOCK["FFD_FILE_ID"]}')
    with ZipFile(args.port_jar) as jar:
        names = set(jar.namelist())
        if (not {GOAL, WORK} <= names or {PROBE, REPLACEMENT_WITNESS} & names
                or b'onVillagerJoin' not in jar.read(GOAL)):
            raise ValueError('Expected the production JAR with installed harvest and workstation hooks')
    with ZipFile(args.probe_jar) as jar:
        probe = jar.read(PROBE)
        if b'func_71410_x' not in probe or GOAL in jar.namelist():
            raise ValueError('Expected the separate SRG harvest probe')
        # The r1 probe was SRG for vanilla classes but left its nest NBT calls in MCP.
        if (not all(name in probe for name in (b'func_189515_b', b'func_145839_a', b'func_70296_d'))
                or any(name in probe for name in (b'writeToNBT', b'readFromNBT', b'markDirty'))):
            raise ValueError('Reobfuscate the harvest probe with mapped TileEntity NBT and dirty calls')
        if args.scenario == REPLACEMENT:
            if REPLACEMENT_WITNESS not in jar.namelist() or REPLACEMENT.encode() not in jar.read(REPLACEMENT_WITNESS):
                raise ValueError('This probe predates the replacement-delivery scenario')
            witness = jar.read(REPLACEMENT_WITNESS)
            if b'func_189515_b' not in witness or any(name in witness for name in (b'writeToNBT', b'readFromNBT')):
                raise ValueError('Expected replacement witness with SRG read-only tile observations')
    with ZipFile(args.ffd_jar) as jar:
        expected_config = jar.read(EXAMPLE)
    return inputs, hashes, expected_config


def verify_evidence(report):
    if (report['status'] != 'PASS' or report['saw_pending'] is not True or report['goal_priority'] != 4
            or report['idle_ticks'] < 35 or report['approach_start_distance_sq'] < 4
            or report['negative_ticks'] < 120 or report['decoy_honey'] != 5 or report['librarian_work_tick'] <= 0
            or report['disabled_ticks'] < 120 or report['disabled_honey'] != 5):
        raise ValueError('Missing claim, approach, idle, native, or switch evidence')
    harvests = report['scrapes']
    expected = ('coal', 'iron', 'gold', 'diamond', 'coal')
    if len(harvests) != len(expected):
        raise ValueError('Expected four FIFO scrapes and one resumed scrape')
    for index, (row, comb) in enumerate(zip(harvests, expected)):
        queue_index = index % 4
        if (row['stack'] != f'resourcefulbees:{comb}_honeycomb' or row['count'] != queue_index + 1
                or row['queue_remaining'] != 3 - queue_index or row['honey'] != (0 if queue_index == 3 else 5)
                or row['occupants'] != 2 or row['sound'] != SHEAR or row['sound_tick'] != row['tick']
                or not 0 <= row['distance_sq'] < 4):
            raise ValueError(f'Wrong output, sound, or arrival on scrape {index + 1}')
    ticks = [row['tick'] for row in harvests]
    if (report['work_armed_tick'] - report['claim_tick'] < 35
            or not 0 < ticks[0] - report['work_armed_tick'] < 300
            or any(not 40 <= now - then <= 102 for then, now in zip(ticks[:3], ticks[1:4]))
            or report['resumed_armed_tick'] - ticks[3] < report['negative_ticks'] + report['disabled_ticks']
            or ticks[4] <= report['resumed_armed_tick']):
        raise ValueError('Invalid normal or resumed scrape cadence')


def verify_replacement_evidence(report):
    def tick(row, name):
        value = row[name]
        if type(value) is not int or value <= 0:
            raise ValueError(f'Invalid tick: {name}')
        return value

    def distance(row, name):
        value = row[name]
        if type(value) not in (int, float) or not math.isfinite(value) or value < 0:
            raise ValueError(f'Invalid distance: {name}')
        return value

    def canonical_uuid(text):
        if not isinstance(text, str) or str(UUID(text)) != text:
            raise ValueError('Expected a canonical entity UUID')
        return text

    if (report['status'] != 'PASS' or report['scenario'] != REPLACEMENT
            or report['initial_block'] != 'resourcefulbees:apiary/1'
            or report['replacement_block'] != 'resourcefulbees:nest/oak/1'):
        raise ValueError('Missing replacement journey')
    initial, work, invalid, lost, pending, confirmed, full, armed, quiet = (
        tick(report, key) for key in ('initial_claim_tick', 'initial_work_tick', 'invalidated_tick', 'released_tick',
                                      'pending_tick', 'confirmed_tick', 'full_tick', 'work_armed_tick', 'quiet_until_tick'))
    if (not initial < work <= invalid < lost < pending < confirmed < full or armed - full < 35
            or distance(report, 'pending_distance_sq') < 4 or distance(report, 'confirmed_distance_sq') >= 4
            or type(report['empty_queue_at_confirmation']) is not int or report['empty_queue_at_confirmation'] != 0
            or type(report['full_honey']) is not int or report['full_honey'] != 5):
        raise ValueError('Wrong replacement timeline, arrival, or full/empty witnesses')
    deliveries, scrapes = report['deliveries'], report['scrapes']
    if not isinstance(deliveries, list) or not isinstance(scrapes, list) or len(deliveries) != 4 or len(scrapes) != 4:
        raise ValueError('Expected four normal deliveries and four scrapes')
    uuids = {canonical_uuid(report['villager'])}
    previous_exit, previous_scrape = 0, 0
    spawns, stacks = [], set()
    for index, (delivery, scrape) in enumerate(zip(deliveries, scrapes)):
        spawned, entered, exited = (tick(delivery, key) for key in ('spawn_tick', 'entered_tick', 'exited_tick'))
        item = delivery['stack']
        entity = canonical_uuid(delivery['uuid'])
        if not (confirmed <= spawned < entered < exited <= full and exited >= previous_exit and entity not in uuids):
            raise ValueError('Missing distinct live entry/exit evidence')
        uuids.add(entity)
        stacks.add(item)
        spawns.append(spawned)
        scrape_tick = tick(scrape, 'tick')
        if (scrape_tick <= armed or (previous_scrape and scrape_tick - previous_scrape < 40)
                or scrape['stack'] != item or type(scrape['count']) is not int or scrape['count'] != 1
                or type(scrape['remaining']) is not int or scrape['remaining'] != 3 - index
                or type(scrape['honey']) is not int or scrape['honey'] != (0 if index == 3 else 5)
                or scrape['sound'] != SHEAR or tick(scrape, 'sound_tick') != scrape_tick or distance(scrape, 'distance_sq') >= 4):
            raise ValueError('Wrong FIFO drop, work timing, or sound after replacement')
        previous_exit, previous_scrape = exited, scrape_tick
    if (stacks != {f'resourcefulbees:{species}_honeycomb' for species in ('coal', 'iron', 'gold', 'diamond')}
            or spawns[0] != spawns[1] or spawns[2] != spawns[3] or spawns[2] < deliveries[1]['exited_tick']
            or previous_exit != full or quiet - previous_scrape < 120):
        raise ValueError('Wrong delivery waves, full tick, or empty control')


def launch(args, root, inputs, proof, expected_config):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    for directory in (mods, home, tmp):
        directory.mkdir(parents=True)
    local = {'USERPROFILE': str(home), 'APPDATA': str(home), 'LOCALAPPDATA': str(home),
             'TMP': str(tmp), 'TEMP': str(tmp), 'TMPDIR': str(tmp)}
    blocked = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}
    env = {key: value for key, value in os.environ.items() if key.upper() not in blocked}
    env.update(local)
    version = subprocess.run([str(args.java), f'-Djava.io.tmpdir={tmp}', '-XX:-UsePerfData', '-version'],
                             cwd=root, env=env, capture_output=True, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    proof['java'] = version.stderr.decode('utf-8', errors='replace')
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')

    for name, source in inputs.items():
        if name == 'installer.jar':
            continue
        stage = STOCK['stage'](source, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        if sha(stage) != proof['sha256'][name]:
            raise ValueError(f'Staged input changed: {name}')
    (profile / 'options.txt').write_text('fullscreen:false\npauseOnLostFocus:false\nrenderDistance:3\nmaxFps:30\n'
                                         'clouds:false\nsoundCategory_master:0.0\nlang:en_us\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](args.gradle_home, args.installer, profile)
    proof['forge'] = forge['id']
    scenario = ['-Dresourcefulbees.smoke.beekeeperHarvest.replacementDelivery=true'] if args.scenario == REPLACEMENT else []
    command = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info', '-Dresourcefulbees.smoke.beekeeperHarvest=true',
               *scenario, '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBHarvestProbe',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index,
               '--uuid', 'ceec03dcf851459395b93186b6944056', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
               '--width', '854', '--height', '480']
    spec, log, desktop = (root / name for name in ('launch.json', 'client.log', 'desktop.txt'))
    proxy = ('-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
             '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dsun.net.client.defaultConnectTimeout=3000 '
             '-Dsun.net.client.defaultReadTimeout=4000')
    STOCK['write_json'](spec, {'executable': str(args.java), 'cwd': str(profile), 'args': command,
                               'environment': {**local, 'JAVA_TOOL_OPTIONS': proxy}})
    print(f'Running beekeeper {args.scenario}: {log}', flush=True)
    try:
        with desktop.open('wb') as out:
            proof['launch_attempted'] = True
            proof['jvm_exit'] = subprocess.run([sys.executable, '-B', str(args.private_launcher), str(spec), str(log)],
                                              cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out,
                                              stderr=subprocess.STDOUT, timeout=420,
                                              creationflags=subprocess.CREATE_NO_WINDOW).returncode
    finally:
        proof['desktop_tail'] = SLOT['log_tail'](desktop)
        exit_code = proof['jvm_exit']
        proof['child_exit_confirmed'] = (exit_code not in (None, 259)
                                         and f'Private child exit: {exit_code}' in (proof['desktop_tail'] or '').splitlines())
    if proof['jvm_exit'] != 0 or not proof['child_exit_confirmed']:
        raise ValueError('Private client did not exit cleanly')
    proof['integrated_save'] = (profile / 'saves/RBBeekeeperHarvest/level.dat').is_file()
    config = profile / CONFIG
    proof['config_byte_identical'] = config.is_file() and config.read_bytes() == expected_config
    proof['no_eula_or_server_properties'] = not any(p.name.lower() in {'eula.txt', 'server.properties'} for p in root.rglob('*'))
    if not all(proof[key] for key in ('integrated_save', 'config_byte_identical', 'no_eula_or_server_properties')):
        raise ValueError('Unexpected fixture storage or FFD workstation config changed')
    evidence = json.loads((profile / VERDICT).read_bytes())
    json.dumps(evidence, allow_nan=False)  # A malformed probe report must still produce a failure receipt.
    proof['evidence'] = evidence
    (verify_replacement_evidence if args.scenario == REPLACEMENT else verify_evidence)(evidence)


def run(args):
    inputs, hashes, expected = check_inputs(args)
    receipts = SLOT['receipt_directory'](args.scratch, args.receipt_dir)
    output = receipts / args.receipt
    if os.path.lexists(output):
        raise FileExistsError(f'Refusing to overwrite {output}')
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](args.scratch)
    proof = dict(schema=1, status='FAIL', sha256=hashes, ffd_version=STOCK['FFD_VERSION'],
                 ffd_curse_file=STOCK['FFD_FILE_ID'], launch_attempted=False, child_exit_confirmed=False, jvm_exit=None)
    if args.scenario == REPLACEMENT:
        proof['scenario'] = REPLACEMENT
    try:
        launch(args, root, inputs, proof, expected)
        proof['status'] = 'PASS'
    except (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError) as error:
        proof['error'] = f'{type(error).__name__}: {error}'
        proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 8192)
    disposable = not proof['launch_attempted'] or proof['child_exit_confirmed']
    proof['runtime'] = dict(path=str(root), policy='discard_after_receipt' if disposable else 'retain')
    with output.open('x', encoding='utf-8', newline='\n') as receipt:
        json.dump(proof, receipt, indent=2, ensure_ascii=False, allow_nan=False)
        receipt.write('\n')
    if disposable:
        SLOT['discard_runtime'](args.scratch, root, identity)
    print(f'{proof["status"]}: {output}', flush=True)
    if proof['status'] != 'PASS':
        print(proof['error'], file=sys.stderr, flush=True)
        return 1
    return 0


def receipt_name(value):
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a new .json filename, without any directory')
    return value


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for flag in ('java', 'gradle-home', 'installer', 'ffd-jar', 'port-jar', 'probe-jar', 'scratch'):
        cli.add_argument('--' + flag, type=Path, required=True)
    cli.add_argument('--receipt', type=receipt_name, required=True)
    cli.add_argument('--scenario', choices=('harvest', REPLACEMENT), default='harvest')
    cli.add_argument('--receipt-dir', type=Path, help='Separate sibling receipt directory, defaults to ../receipts')
    cli.add_argument('--private-launcher', type=Path, default=SMOKE / 'tools/win_private_desktop.py')
    return run(cli.parse_args())


if __name__ == '__main__':
    sys.exit(main())
