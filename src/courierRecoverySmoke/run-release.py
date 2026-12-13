"""Run stock Forge courier recovery, energy ports, or live fluid pickup (FFD 1.7.1)."""

import argparse
from hashlib import file_digest
import json
import math
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
SMOKE = REPO / 'src/smoke'
BASELINE_DIR = SMOKE / 'fixtures/natural-offspring-persistence'
BASELINE = runpy.run_path(str(BASELINE_DIR / 'run-client-release.py'))
STOCK = BASELINE['STOCK']
SLOT = runpy.run_path(str(SMOKE / 'tools/runtime_slot.py'))
PRIVATE = SMOKE / 'tools/win_private_desktop.py'
INTERRUPTER = BASELINE_DIR / 'interrupt-private-writer.py'
PREFIX, MARKER = BASELINE['PREFIX'], BASELINE['MARKER']
WORLD = 'RBCourierRecovery'
HOST = 'ad9241fb55b14276910267473cd0ba2e'
CLASS = 'com/teamresourceful/resourcefulbees/smoke/courierrecovery/'
WORKER = '67d24dea-3cb6-436e-89f1-64c5b93a662f'
ROUTE = 'cde0d075-166f-456c-8a54-7637186d50ef'
DOSES = {'ITEM': (13, 4), 'FLUID': (731, 211), 'ENERGY': (661, 193)}
HOLD_TICKS, QUIET_TICKS = 32, 64
ENERGY_PHASE, FLUID_PHASE = 'energy-ports', 'fluid-pickup'
SINGLE_PHASES = (ENERGY_PHASE, FLUID_PHASE)
ENERGY_ROWS = {  # source FE, sink FE, carried FE, source extracts, sink inserts
    'partial_probe': [900, 0, 0, 0, 0],
    'partial_pickup': [250, 0, 650, 1, 0],
    'partial_wrong_face': [250, 0, 650, 1, 0],
    'partial_delivery': [250, 250, 400, 1, 1],
    'partial_retry': [250, 650, 0, 1, 2],
    'full_probe': [1400, 0, 0, 0, 0],
    'full_after_fill': [1400, 500, 0, 0, 1],
    'full_pickup': [400, 500, 1000, 1, 1],
    'full_delivery': [400, 500, 1000, 1, 1],
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def stock_args(opt, profile, phase, run_id, home, tmp, organized):
    cp, natives, assets, index, forge = organized
    prop = f'-D{PREFIX}'
    flush = 'false' if phase in SINGLE_PHASES else 'true'
    return ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-Dfile.encoding=UTF-8',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Dforge.logging.console.level=info',
            '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
            f'{prop}phase={phase}', f'{prop}runId={run_id}', f'{prop}interruptAfterFlush={flush}',
            f'{prop}courierRecoveryMode={opt.mode}', f'{prop}courierRecoveryResource={opt.resource}',
            '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBCourierSave', '--version', forge['id'], '--gameDir', str(profile),
            '--assetsDir', str(assets), '--assetIndex', index, '--uuid', HOST, '--accessToken', '0',
            '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
            '--versionType', 'Forge']


def phase(opt, root, profile, run_id, name, organized, rows):
    interrupted = name == 'write'
    work = root / name
    work.mkdir()
    home, tmp = work / 'home', work / 'tmp'
    for path in (home, tmp, home / 'appdata', home / 'localappdata'):
        path.mkdir()
    spec, log, desktop = (work / file for file in ('spec.json', 'client.log', 'desktop.txt'))
    result = profile / f'offspring-persistence-{name}.json'  # existing guarded interruption protocol
    require(not result.exists(), f'Refusing a stale {name} proof')
    STOCK['write_json'](spec, {'executable': str(opt.java), 'cwd': str(profile),
                              'args': stock_args(opt, profile, name, run_id, home, tmp, organized),
                              'environment': {'TMP': str(tmp), 'TEMP': str(tmp), 'TMPDIR': str(tmp), 'HOME': str(home),
                                              'USERPROFILE': str(home), 'APPDATA': str(home / 'appdata'),
                                              'LOCALAPPDATA': str(home / 'localappdata'), '_JAVA_OPTIONS': '',
                                              'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false '
                                              '-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                                              '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    row = rows[name] = {'spec': str(spec), 'client_log': str(log), 'desktop_log': str(desktop),
                        'result_path': str(result), 'launch_attempted': False, 'child_exit_confirmed': False,
                        'jvm_exit': None}
    command = [sys.executable, '-B']
    if interrupted:
        command += [str(INTERRUPTER)]
    command += [str(opt.private_launcher), str(spec), str(log)]
    if interrupted:
        command += [run_id]
    try:
        with desktop.open('xb') as output:
            row['launch_attempted'] = True
            row['jvm_exit'] = subprocess.run(command, cwd=work, stdin=subprocess.DEVNULL, stdout=output,
                                         stderr=subprocess.STDOUT, timeout=460).returncode
    finally:
        witness = desktop.read_text(encoding='utf-8', errors='replace') if desktop.is_file() else ''
        pid = re.search(r'^Private child PID: (\d+)$', witness, re.MULTILINE)
        layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', witness, re.MULTILINE)
        code = row['jvm_exit']
        row['child_exit_confirmed'] = (pid is not None and code not in (None, 259)
                                       and f'Private child exit: {code}' in witness.splitlines())
        row['sha256'] = {path.name: digest(path) for path in (spec, log, desktop, result) if path.is_file()}
        row['result'] = json.loads(result.read_text(encoding='utf-8')) if result.is_file() else None
    require(pid and layout and layout[2].split('\\')[-1].startswith('RBJeiSmoke-')
            and layout[1].casefold() != layout[2].split('\\')[-1].casefold(), f'{name}: no private desktop witness; see {desktop}')
    row.update(pid=int(pid[1]), input_desktop=layout[1], private_desktop=layout[2])
    require(row['child_exit_confirmed'] and row['jvm_exit'] == (BASELINE['INTERRUPTED_EXIT'] if interrupted else 0),
            f'{name}: owned JVM did not exit as expected; see {desktop}')
    if interrupted:
        require('Interrupted the owned private writer after its flush ticket' in witness.splitlines(),
                'Writer exit was not the guarded handle-based interruption')
    data = row['result']
    require(isinstance(data, dict) and data.get('schema') == 1 and data.get('runId') == run_id and data.get('phase') == name
            and data.get('javaVersion') == BASELINE['JAVA'] and data.get('ffdVersion') == STOCK['FFD_VERSION']
            and data.get('resource') == opt.resource and data.get('mode') == opt.mode
            and Path(data.get('savePath') or '').resolve() == (profile / 'saves' / WORLD).resolve()
            and data.get('interruptAfterFlush') is (name not in SINGLE_PHASES) and data.get('interruptArmed') is interrupted
            and data.get('integratedServerStopped') is (not interrupted)
            and data.get('passed') is True and data.get('error') is None,
            f'{name}: no matching in-world phase proof; see {log}')
    BASELINE['check_private_files'](root)
    return row


def validate_energy_ports(data):
    rows = data.get('energyPorts')
    require(isinstance(rows, dict) and rows == ENERGY_ROWS
            and all(type(n) is int for row in rows.values() for n in row),
            'Energy port witness did not conserve the exact partial/full batches or touched the wrong face')
    require(data.get('explicitSaveEvents') == 0 and data.get('reopenJoins') == 0
            and all(data.get(key) is None for key in ('explicitSave', 'anvil', 'joined', 'settled')),
            'Energy port witness must not run a recovery checkpoint')


def validate_fluid_pickup(data):
    cases = data.get('fluidPickup')
    require(isinstance(cases, dict) and set(cases) == {'partial', 'filled_after_dispatch'},
            'Expected both live fluid-pickup trips, not a direct-port or recovery receipt')
    require(data.get('explicitSaveEvents') == 0 and data.get('reopenJoins') == 0
            and all(data.get(key) is None for key in ('energyPorts', 'pickup', 'explicitSave', 'anvil', 'joined',
                                                     'first', 'held', 'delivered', 'settled')),
            'Fluid pickup must not run a recovery or energy checkpoint')
    for name, case in cases.items():
        full = name == 'filled_after_dispatch'
        worker = '00000000-0000-0000-0000-000000000066' if full else WORKER
        route = '00000000-0000-0000-0000-000000000067' if full else ROUTE
        require(isinstance(case, dict) and case.get('worker') == worker and case.get('route') == route
                and case.get('face') == 'WEST' and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', str(case.get('colony'))),
                f'{name}: wrong live worker, route, colony, or face')
        rows = case.get('rows')
        phases = ['ready', 'assigned', 'after_fill' if full else 'first_delivery', 'pickup',
                  'first_reject', 'full_retry', 'room_reopened', 'delivered']
        require(isinstance(rows, dict) and set(rows) == set(phases), f'{name}: missing or unexpected observations')
        for key, row in rows.items():
            require(isinstance(row, dict) and type(row.get('tick')) is int and row['tick'] >= 0
                    and isinstance(row.get('counts'), list) and len(row['counts']) == 6
                    and all(type(n) is int and n >= 0 for n in row['counts'])
                    and all(type(row.get(k)) in (float, int) and 0 <= row[k] < 1e6 and math.isfinite(row[k])
                            for k in ('sourceDistanceSq', 'sinkDistanceSq')),
                    f'{name}/{key}: invalid world tick, amount/count, or distance')
        rejected = rows['full_retry']['counts'][5]
        remainder = 1000 if full else 500
        expected = {
            'ready': ([1500, 3596, 0, 0, 1, 0], 'IDLE'),
            'assigned': ([1500, 3596, 0, 0, 1, 0], 'TRAVELING_TO_SOURCE'),
            'pickup': ([500, 4096 if full else 3596, 1000, 1, 2 if full else 1, 0], 'TRAVELING_TO_DESTINATION'),
            'first_reject': ([500, 4096, remainder, 1, 2, 1], 'BLOCKED'),
            'full_retry': ([500, 4096, remainder, 1, 2, rejected], 'BLOCKED'),
            'room_reopened': ([500, 4096 - remainder, remainder, 1, 2, rejected], 'BLOCKED'),
            'delivered': ([500, 4096, 0, 1, 3, rejected], 'RETURNING'),
        }
        if full:
            expected['after_fill'] = ([1500, 4096, 0, 0, 2, 0], 'TRAVELING_TO_SOURCE')
        else:
            expected['first_delivery'] = ([500, 4096, 500, 1, 2, 0], 'DELIVERING')
        for key, (counts, state) in expected.items():
            row = rows[key]
            require(row['counts'] == counts and row.get('state') == state and row.get('assigned') is (key != 'ready'),
                    f'{name}/{key}: wrong quantity, positive commit count, trip state, or assignment')
        require(all(rows[key]['sourceDistanceSq'] > 4 for key in ('ready', 'assigned', *(('after_fill',) if full else ())))
                and rows['pickup']['sourceDistanceSq'] <= 4
                and all(rows[key]['sinkDistanceSq'] <= 4 for key in
                        ('first_reject', 'full_retry', 'room_reopened', 'delivered', *(('first_delivery',) if not full else ()))),
                f'{name}: not an in-range live pickup/transfer or dispatch was observed too late')
        ticks = {key: row['tick'] for key, row in rows.items()}
        require(ticks['ready'] < ticks['assigned'] < ticks['pickup'] < ticks['first_reject']
                and (ticks['after_fill'] == ticks['assigned'] if full else
                     ticks['pickup'] < ticks['first_delivery'] < ticks['first_reject'])
                and ticks['full_retry'] == ticks['room_reopened'] < ticks['delivered']
                and HOLD_TICKS <= ticks['full_retry'] - ticks['first_reject']
                and 2 <= rejected <= 1 + ticks['full_retry'] - ticks['first_reject'],
                f'{name}: incorrect ordering or no repeated, real full-port fill failure')
    partial, full = cases['partial'], cases['filled_after_dispatch']
    require(partial['colony'] != full['colony'] and partial['rows']['delivered']['tick'] <= full['rows']['ready']['tick'],
            'Expected two distinct sequential first trips in the same world process')


def validate_pair(write, reopen, resource, mode):
    """Reject incomplete proofs before publishing a two-process verdict."""
    dose, partial = DOSES[resource]
    precount = partial if mode == 'PARTIAL' else 0
    old_inserts = int(precount > 0)
    remaining = dose - precount
    pickup, save = write['pickup'], write['explicitSave']
    require(all(p['dose'] == dose and p['preAccepted'] == precount for p in (write, reopen)), 'Wrong typed load or partial gate')
    require(write['explicitSaveEvents'] == 1 and pickup['worldTick'] >= 0 and save['worldTick'] > pickup['worldTick'],
            'No single explicit flush after actual pickup')
    require(save == reopen['anvil'], 'Raw Anvil snapshot did not equal the writer checkpoint')
    bee = save['bee']
    require(bee['uuid'] == WORKER and bee['route'] == ROUTE and bee['cargo'] == remaining
            and bee['colony'] == save['colony']['id'] and bee['dimension'] == 0,
            'Writer had no live expected assigned shipment')
    px, py, pz = pickup['bee']['position']
    require((px - 12.5) ** 2 + (py - 100.5) ** 2 + (pz - 12.5) ** 2 <= 4
            and all(pickup['bee'][key] == bee[key] for key in ('uuid', 'route', 'colony', 'controller', 'dimension'))
            and pickup['bee']['cargo'] == dose and pickup['source'] == save['source']
            and pickup['oldPort'] == {'amount': 0, 'allowance': dose, 'inserts': 0, 'extracts': 0}
            and pickup['colony'] == dict(save['colony'], pending=False),
            'Missing a real in-range pickup witness before closing the gate and queueing the edit')
    x, y, z = bee['position']
    source_square = (x - 12.5) ** 2 + (y - 100.5) ** 2 + (z - 12.5) ** 2
    old_square = (x - 22.5) ** 2 + (y - 100.5) ** 2 + (z - 12.5) ** 2
    require((bee['state'] == 'TRAVELING_TO_DESTINATION' and 14.5 < x < 20.5 and min(source_square, old_square) > 4)
            if mode == 'IN_FLIGHT' else (bee['state'] == 'BLOCKED' and old_square <= 4),
            'Saved courier was not at the selected moving or partial-delivery boundary')
    require(reopen['reopenJoins'] == 1 and reopen['joined'] == dict(bee, state='TRAVELING_TO_DESTINATION'),
            'No single natural join with the same UUID, position, order and resumed loaded state')
    first, held, delivered, settled = (reopen[key] for key in ('first', 'held', 'delivered', 'settled'))
    require(first['worldTick'] > save['worldTick'] and held['worldTick'] - first['worldTick'] >= HOLD_TICKS
            and delivered['worldTick'] > held['worldTick'] and settled['worldTick'] - delivered['worldTick'] >= QUIET_TICKS,
            'Missing hold ticks or post-delivery quiet watch')
    hx, hy, hz = held['bee']['position']
    require(held['bee']['state'] == 'BLOCKED' and (hx - 22.5) ** 2 + (hy - 100.5) ** 2 + (hz - 12.5) ** 2 <= 4,
            'The restored bee did not actually retry against the closed old port')
    full_source = {'amount': 0, 'allowance': 0, 'inserts': 0, 'extracts': 1}
    empty_edited = {'amount': 0, 'allowance': dose, 'inserts': 0, 'extracts': 0}
    for sample in (save, first, held, delivered, settled):
        require(sample['source'] == full_source and sample['edited'] == empty_edited and sample['colony']['id'] == bee['colony'],
                'Source re-extracted, new endpoint received, or controller changed')
    for sample in (save, first, held):
        require(sample['oldPort'] == {'amount': precount, 'allowance': 0, 'inserts': old_inserts, 'extracts': 0}
                and sample['colony'] == save['colony']
                and sample['colony']['assignment'] == ROUTE and sample['colony']['ready'] is False
                and sample['colony']['occupants'] == 0 and sample['colony']['original'] is True and sample['colony']['pending'] is True
                and all(sample['bee'][key] == bee[key] for key in ('uuid', 'route', 'colony', 'cargo', 'controller', 'dimension')),
                'Saved/reopened active assignment, old and pending routes, or conserved cargo changed while held')
    require(delivered['bee'] is not None and delivered['bee']['uuid'] == WORKER, 'First commit lost its live courier')
    for sample in (delivered, settled):
        require(sample['oldPort'] == {'amount': dose, 'allowance': dose + precount, 'inserts': old_inserts + 1, 'extracts': 0}
                and (sample['bee'] is None or sample['bee']['cargo'] == 0),
                'The old endpoint did not accept exactly one restored remainder with room for duplicates')
    require(settled['colony']['pending'] is False and settled['colony']['original'] is False,
            'Queued edit failed to apply after the old shipment drained')


def validate_inputs(opt):
    hashes = {name: digest(getattr(opt, name)) for name in ('installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher')}
    STOCK['pinned_ffd'](opt.ffd_jar)
    require(hashes['installer'] == BASELINE['INSTALLER_SHA'] and hashes['private_launcher'] == BASELINE['LAUNCHER_SHA'],
            'Expected the pinned Forge installer and known private launcher')
    require(hashes['port_jar'] == opt.port_sha256, 'Not the named candidate release bytes')
    with ZipFile(opt.probe_jar) as jar:
        classes = [entry for entry in jar.namelist() if entry.endswith('.class')]
        keys = jar.read(CLASS + 'CourierRecoveryProbe.class')
        scenario = jar.read(CLASS + 'CourierRecoveryScenario.class')
        ports = jar.read(CLASS + 'CourierRecoveryPort.class')
        require(all(entry.startswith(CLASS) for entry in classes) and CLASS + 'CourierCheckpointAnvil.class' in classes
                and b'func_71410_x' in keys and b'func_71371_a' in keys
                and b'func_189515_b' in scenario and b'func_189515_b' in ports and b'func_145839_a' in ports,
                'Expected only the isolated SRG courier recovery probe with mapped tile serialization')
        if opt.energy_port_contract:
            name = CLASS + 'CourierEnergyPortWitness.class'
            require(name in classes, 'Sidecar lacks the --energy-port-contract entry; rebuild courierRecoverySrgProbeJar')
            witness = jar.read(name)
            require(b'energy-ports' in keys and b'CourierEnergyPortWitness' in keys
                    and all(token in witness for token in (b'func_180501_a', b'func_175625_s', b'func_189515_b')),
                    'Expected the reobfuscated single-JVM energy port witness')
        if opt.fluid_pickup:
            path = CLASS + 'CourierFluidPickupWitness'
            require(path + '.class' in classes and path + '$Trial.class' in classes,
                    'Sidecar lacks the --fluid-pickup entry; rebuild courierRecoverySrgProbeJar')
            trial = jar.read(path + '$Trial.class')
            require(b'fluid-pickup' in keys and b'CourierFluidPickupWitness' in keys
                    and all(token in trial for token in (b'func_175733_a', b'func_174831_c', b'func_175625_s', b'func_189515_b'))
                    and b'rejectedFullFluidCommits' in ports, 'Expected the reobfuscated live, tick-driven fluid witness')
    if not (opt.energy_port_contract or opt.fluid_pickup):
        hashes['interrupt_launcher'] = digest(INTERRUPTER)
    return hashes


def run(opt):
    scratch = opt.scratch.resolve(strict=True)
    require(os.name == 'nt' and not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch),
            'Use Windows and the external shared validation scratch')
    output_dir = SLOT['receipt_directory'](scratch, opt.receipt_dir)
    output_dir.mkdir(exist_ok=True)
    output = output_dir / opt.receipt
    require(not os.path.lexists(output), f'Refusing an existing receipt: {output}')
    hashes = validate_inputs(opt)
    root, identity = SLOT['reserve_runtime'](scratch)
    profile, run_id = root / 'client', uuid4().hex
    world = profile / 'saves' / WORLD
    receipt = {'schema': 1, 'run_id': run_id, 'passed': False, 'port_commit': opt.port_commit,
               'port_candidate': opt.port_candidate, 'forge': BASELINE['FORGE'], 'ffd_version': STOCK['FFD_VERSION'],
               'ffd_file': STOCK['FFD_FILE_ID'], 'resource': opt.resource, 'mode': opt.mode, 'inputs_sha256': hashes, 'phases': {}}
    try:
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        inputs = {'port_jar': ('resourcefulbees.jar', opt.port_jar), 'probe_jar': ('rb-courier-recovery-probe.jar', opt.probe_jar),
                  'ffd_jar': (STOCK['FFD_FILE'], opt.ffd_jar)}
        staged_hashes = {}
        for key, (name, source) in inputs.items():
            staged = STOCK['stage'](source, mods, name, reuse_input=key == 'ffd_jar')
            staged_hashes[name] = digest(staged)
            require(staged_hashes[name] == hashes[key], f'Different staged bytes for {name}')
        (profile / MARKER).write_text(run_id + '\n', encoding='utf-8')
        config = profile / 'config/resourcefulbees/worldgen.cfg'
        config.parent.mkdir(parents=True)
        config.write_text('general {\n    B:generateBeeNests=false\n}\n', encoding='utf-8')
        (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\noverrideWidth:854\noverrideHeight:480\n'
                                             'fullscreen:false\nmaxFps:30\nrealmsNotifications:false\n', encoding='utf-8')
        organized = STOCK['organize'](opt.gradle_home, opt.installer, profile)
        if opt.energy_port_contract:
            checked = phase(opt, root, profile, run_id, ENERGY_PHASE, organized, receipt['phases'])
            require({jar.name: digest(jar) for jar in mods.iterdir()} == staged_hashes, 'Mods changed during energy port witness')
            validate_energy_ports(checked['result'])
        elif opt.fluid_pickup:
            checked = phase(opt, root, profile, run_id, FLUID_PHASE, organized, receipt['phases'])
            require({jar.name: digest(jar) for jar in mods.iterdir()} == staged_hashes, 'Mods changed during live fluid pickup')
            validate_fluid_pickup(checked['result'])
        else:
            written = phase(opt, root, profile, run_id, 'write', organized, receipt['phases'])
            receipt['world_after_writer_exit_sha256'] = BASELINE['world_files'](STOCK, world)
            print(f'WRITER FLUSH AND INTERRUPTION (JVM {written["pid"]})', flush=True)
            require({jar.name: digest(jar) for jar in mods.iterdir()} == staged_hashes, 'Mods changed between phases')
            receipt['world_before_reopen_sha256'] = BASELINE['world_files'](STOCK, world)
            require(receipt['world_before_reopen_sha256'] == receipt['world_after_writer_exit_sha256'],
                    'Save changed before the second process opened it')
            reopened = phase(opt, root, profile, run_id, 'reopen', organized, receipt['phases'])
            require(reopened['pid'] != written['pid'] and reopened['private_desktop'] != written['private_desktop'],
                    'Reopen was not a separate JVM on a fresh private desktop')
            require({jar.name: digest(jar) for jar in mods.iterdir()} == staged_hashes, 'Mods changed during reopen')
            validate_pair(written['result'], reopened['result'], opt.resource, opt.mode)
        receipt['passed'] = True
    except (OSError, ValueError, KeyError, TypeError, AssertionError, subprocess.SubprocessError) as error:
        receipt['error'] = f'{type(error).__name__}: {error}'
        print(receipt['error'], file=sys.stderr, flush=True)
    rows = receipt['phases'].values()
    cleanup = not opt.keep_scratch and all(not row['launch_attempted'] or row['child_exit_confirmed'] for row in rows)
    receipt['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if cleanup else 'retain'}
    if not receipt['passed']:
        for row in rows:
            row['diagnostic_tails'] = {key: SLOT['log_tail'](row[key], limit=8192) for key in ('client_log', 'desktop_log')}
    with output.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(receipt, stream, indent=2, ensure_ascii=False)
        stream.write('\n')
        stream.flush()
        os.fsync(stream.fileno())
    if cleanup:
        SLOT['discard_runtime'](scratch, root, identity)
    else:
        print(f'Private runtime retained: {root}', flush=True)
    print(f'{"PASS" if receipt["passed"] else "FAIL"}: {output}', flush=True)
    return 0 if receipt['passed'] else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    paths = ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch')
    for name in paths:
        parser.add_argument(f'--{name}', required=True, type=Path)
    parser.add_argument('--private-launcher', default=PRIVATE, type=Path)
    parser.add_argument('--receipt-dir', type=Path)
    parser.add_argument('--receipt', required=True)
    parser.add_argument('--resource', choices=DOSES)
    parser.add_argument('--mode', choices=('IN_FLIGHT', 'PARTIAL'))
    witness = parser.add_mutually_exclusive_group()
    witness.add_argument('--energy-port-contract', action='store_true',
                         help='one normal JVM and no interruption/reopen; incompatible with --resource or --mode')
    witness.add_argument('--fluid-pickup', action='store_true',
                         help='two live fluid first trips in one normal JVM; incompatible with --resource or --mode')
    parser.add_argument('--keep-scratch', action='store_true', help='retain the only owned slot for diagnosis')
    origin = parser.add_mutually_exclusive_group(required=True)
    origin.add_argument('--port-commit', help='full commit only for a clean build from that commit')
    origin.add_argument('--port-candidate', help='name the particular uncommitted release candidate')
    parser.add_argument('--port-sha256', required=True)
    opt = parser.parse_args()
    if opt.energy_port_contract or opt.fluid_pickup:
        if opt.resource is not None or opt.mode is not None:
            parser.error('Single-JVM witnesses do not run recovery --resource or --mode')
        opt.resource, opt.mode = ('FLUID', 'FLUID_PICKUP') if opt.fluid_pickup else ('ENERGY', 'PORT_CONTRACT')
    else:
        opt.resource, opt.mode = opt.resource or 'ITEM', opt.mode or 'IN_FLIGHT'
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*\.json', opt.receipt):
        parser.error('--receipt must be a single new JSON basename')
    if not re.fullmatch(r'[a-f0-9]{64}', opt.port_sha256):
        parser.error('--port-sha256 must be the lower-case SHA-256 of the candidate JAR')
    if opt.port_commit is not None and not re.fullmatch(r'[a-f0-9]{40}', opt.port_commit):
        parser.error('--port-commit must be a full lower-case SHA-1')
    if opt.port_candidate is not None and (not opt.port_candidate.strip() or not opt.port_candidate.isprintable()):
        parser.error('--port-candidate must be a non-blank printable label')
    try:
        for name in (*paths, 'private-launcher'):
            key = name.replace('-', '_')
            setattr(opt, key, getattr(opt, key).resolve(strict=True))
        return run(opt)
    except (OSError, ValueError, KeyError) as error:
        print(f'{type(error).__name__}: {error}', file=sys.stderr, flush=True)
        return 1


if __name__ == '__main__':
    sys.exit(main())
