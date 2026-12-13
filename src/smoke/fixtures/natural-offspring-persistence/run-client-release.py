"""Two sequential stock Forge clients on private Windows desktops, sharing only a scratch profile."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[3]
sys.path.insert(0, str(HERE.parents[1] / 'tools'))
from runtime_slot import discard_runtime, log_tail, receipt_directory, reserve_runtime

WORLD = 'RBNaturalOffspringPersistence'
MARKER = '.rb-natural-offspring-persistence'
PREFIX = 'resourcefulbees.smoke.naturalOffspringPersistence.'
PROBE_PACKAGE = 'com/teamresourceful/resourcefulbees/smoke/offspringpersistence/'
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
LAUNCHER_SHA = '7de97e7699830251e64e43cb5dd36f4b06bdb6154c7fce65ea1f0e0bca083c21'
JAVA = '1.8.0_202'
FORGE = '14.23.5.2859'
INTERRUPTED_EXIT = 86
STOCK = runpy.run_path(str(HERE.parent / 'honey-boating' / 'stage-release.py'))
HOST = 'a8fb2f3d07bf324882a1a47e36c3a899'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(stock, path):
    return stock['sha'](path, 'sha256')


def check_private_files(scratch):
    forbidden = {'eula.txt', 'server.properties', 'crash-reports'}
    require(not any(path.name.lower() in forbidden for path in scratch.rglob('*')),
            'Unexpected crash report or dedicated-server file in the private run')


def world_files(stock, world):
    level = world / 'level.dat'
    regions = sorted(world.glob('**/region/r.*.*.mca'))
    require(level.is_file() and any(path.parent == world / 'region' for path in regions),
            'Writer did not make level.dat and overworld Anvil regions')
    require(all(path.stat().st_size > 8192 for path in regions), 'Empty Anvil region')
    return {path.relative_to(world).as_posix(): digest(stock, path) for path in [level, *regions]}


def phase(stock, opt, root, profile, run_id, phase_name, organized, phases):
    cp, natives, assets, index, forge = organized
    work = root / phase_name
    work.mkdir()
    home, tmp = work / 'home', work / 'tmp'
    for path in (home, tmp, home / 'appdata', home / 'localappdata'):
        path.mkdir()
    spec, log, desktop = (work / name for name in ('spec.json', 'client.log', 'desktop.txt'))
    result = profile / f'offspring-persistence-{phase_name}.json'
    require(not result.exists(), 'Refusing stale per-phase result')
    args = ['-Xmx2G', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-Dfile.encoding=UTF-8',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Dforge.logging.console.level=info',
            '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
            f'-D{PREFIX}phase={phase_name}', f'-D{PREFIX}runId={run_id}',
            f'-D{PREFIX}controls={str(opt.controls).lower()}', f'-D{PREFIX}despawn={str(opt.despawn).lower()}',
            f'-D{PREFIX}hurt={str(opt.hurt).lower()}', f'-D{PREFIX}age={str(opt.age).lower()}',
            f'-D{PREFIX}growthParticles={str(opt.growth_particles).lower()}', f'-D{PREFIX}ageLock={str(opt.age_lock).lower()}',
            f'-D{PREFIX}lifecycle={str(opt.lifecycle).lower()}', f'-D{PREFIX}storageClocks={str(opt.storage_clocks).lower()}',
            f'-D{PREFIX}courierClock={str(opt.courier_clock).lower()}',
            f'-D{PREFIX}flightCorners={str(opt.flight_corners).lower()}',
            f'-D{PREFIX}flightSteps={str(opt.flight_steps).lower()}',
            f'-D{PREFIX}flightNavigation={str(opt.flight_navigation).lower()}',
            f'-D{PREFIX}waterTravel={str(opt.water_travel).lower()}',
            f'-D{PREFIX}flightNodeTypes={str(opt.flight_node_types).lower()}',
            f'-D{PREFIX}flightClocks={str(opt.flight_clocks).lower()}',
            f'-D{PREFIX}pollinationApproach={str(opt.pollination_approach).lower()}',
            f'-D{PREFIX}pollinationClocks={str(opt.pollination_clocks).lower()}',
            f'-D{PREFIX}interruptAfterFlush={str(opt.interrupt_after_flush).lower()}',
            '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBOffspringSave', '--version', forge['id'], '--gameDir', str(profile),
            '--assetsDir', str(assets), '--assetIndex', index, '--uuid', HOST, '--accessToken', '0',
            '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
            '--versionType', 'Forge']
    stock['write_json'](spec, {'executable': str(opt.java), 'cwd': str(profile), 'args': args,
                              'environment': {'TMP': str(tmp), 'TEMP': str(tmp), 'TMPDIR': str(tmp), 'HOME': str(home),
                                              'USERPROFILE': str(home), 'APPDATA': str(home / 'appdata'),
                                              'LOCALAPPDATA': str(home / 'localappdata'), '_JAVA_OPTIONS': '',
                                              'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false '
                                              '-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                                              '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    row = phases[phase_name] = {'spec': str(spec), 'client_log': str(log), 'desktop_log': str(desktop),
                               'result_path': str(result), 'jvm_exit': None}
    interrupted = opt.interrupt_after_flush and phase_name == 'write'
    launcher = [sys.executable, '-B', str(opt.private_launcher), str(spec), str(log)]
    if interrupted:
        launcher[2:2] = [str(HERE / 'interrupt-private-writer.py')]
        launcher.append(run_id)
    try:
        with desktop.open('wb') as output:
            # The existing launcher waits 420s, then terminates only its own private child on timeout.
            row['jvm_exit'] = subprocess.run(launcher, cwd=work, stdin=subprocess.DEVNULL, stdout=output,
                                             stderr=subprocess.STDOUT, timeout=460).returncode
    finally:
        witness = desktop.read_text(encoding='utf-8', errors='replace') if desktop.is_file() else ''
        exit_code = row['jvm_exit']
        row['child_exit_confirmed'] = (exit_code not in (None, 259)
                                       and f'Private child exit: {exit_code}' in witness.splitlines())
        row['sha256'] = {path.name: digest(stock, path) for path in (spec, log, desktop, result) if path.is_file()}
        row['result'] = json.loads(result.read_text(encoding='utf-8')) if result.is_file() else None

    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', witness, re.MULTILINE)
    pid = re.search(r'^Private child PID: (\d+)$', witness, re.MULTILINE)
    require(layout and pid and layout[1].casefold() != layout[2].split('\\')[-1].casefold()
            and layout[2].split('\\')[-1].startswith('RBJeiSmoke-'), f'{phase_name}: no private desktop witness')
    row.update(pid=int(pid[1]), input_desktop=layout[1], private_desktop=layout[2])
    data = row['result']
    expected_exit = INTERRUPTED_EXIT if interrupted else 0
    require(row['jvm_exit'] == expected_exit and f'Private child exit: {expected_exit}' in witness,
            f'{phase_name}: JVM exit {row["jvm_exit"]}, expected {expected_exit}; see {log}')
    expected_save = profile / 'saves' / WORLD
    require(isinstance(data, dict) and data.get('schema') == 1 and data.get('phase') == phase_name
            and data.get('runId') == run_id and data.get('javaVersion') == JAVA
            and data.get('controls', False) == opt.controls and data.get('despawn', False) == opt.despawn
            and data.get('hurt', False) == opt.hurt and data.get('age', False) == opt.age
            and data.get('growthParticles', False) == opt.growth_particles and data.get('ageLock', False) == opt.age_lock
            and data.get('lifecycle', False) == opt.lifecycle and data.get('storageClocks', False) == opt.storage_clocks
            and data.get('courierClock', False) == opt.courier_clock
            and data.get('flightCorners', False) == opt.flight_corners
            and data.get('flightSteps', False) == opt.flight_steps
            and data.get('flightNavigation', False) == opt.flight_navigation
            and data.get('waterTravel', False) == opt.water_travel
            and data.get('flightNodeTypes', False) == opt.flight_node_types
            and data.get('flightClocks', False) == opt.flight_clocks
            and data.get('pollinationApproach', False) == opt.pollination_approach
            and data.get('pollinationClocks', False) == opt.pollination_clocks
            and data.get('interruptAfterFlush', False) == opt.interrupt_after_flush
            and data.get('ffdVersion') == STOCK['FFD_VERSION']
            and Path(data.get('savePath') or '').resolve() == expected_save.resolve()
            and data.get('passed') is True and data.get('integratedServerStopped') is (not interrupted)
            and data.get('interruptArmed', False) is interrupted and data.get('error') is None,
            f'{phase_name}: no passing in-world receipt: {data.get("error") if isinstance(data, dict) else None}; see {log}')
    if opt.despawn and phase_name == 'write':
        result_data = data.get('despawnResult') or {}
        cases = ('wild_at_128', 'wild_beyond_128', 'wild_at_32', 'wild_within_32',
                 'idle_at_600', 'idle_601_hit', 'idle_601_miss', 'persistent', 'riding', 'dismounted', 'leashed',
                 'leashed_within_32', 'unleashed', 'ffd_native', 'forge_deny')
        require(result_data.get('boundaries') == dict.fromkeys(cases, True)
                and result_data.get('removedByTick') is True
                and 0 < result_data.get('removalEntityTicks', 0) <= result_data.get('removalWorldTicks', 0) <= 6,
                f'{phase_name}: missing despawn boundary or natural despawn evidence')
    if opt.hurt and phase_name == 'write':
        hits = data.get('hurtResults') or {}
        require(set(hits) == {'partial_adult_hit', 'equal_hit_during_cooldown', 'stronger_hit_during_cooldown',
                              'active_love_hit', 'absorbed_hit', 'invulnerable', 'trait_fire_immunity', 'fire_resistance',
                              'canceled_attack', 'canceled_hurt'}, f'{phase_name}: missing breeding-damage evidence')
    if opt.age and phase_name == 'write':
        age = data.get('ageResult') or {}
        require(age.get('entityTicks') == 1 and age.get('survivalServings') == 2 and len(age.get('samples', {})) == 10
                and isinstance(age.get('maturationEnd'), list) and age['maturationEnd'] == age.get('maturationExpected')
                and age.get('maturationStart') != age['maturationEnd'],
                f'{phase_name}: missing tick, feeding, or age transition samples')
    if opt.growth_particles and phase_name == 'write':
        growth = data.get('growthParticleResult') or {}
        require(growth.get('entityTicks') == 90 and growth.get('fedAges') == [-2161, -1951, -1]
                and [p['tick'] for p in growth.get('packets', [])] == [*range(1, 41, 4), *range(46, 86, 4)]
                and growth.get('maturationEndY') != growth.get('maturationStartY'),
                f'{phase_name}: missing natural-tick growth feedback packet samples')
    if opt.age_lock and phase_name == 'write':
        locked = data.get('ageLockResult') or {}
        require(locked.get('entityTicks') == 41 and set(locked.get('interactions', {})) == {
            'locked_diamond_food', 'skeleton_golden_food', 'locked_skeleton_golden_food', 'coal_golden_lock',
            'ffd_golden_lock', 'ffd_locked_food', 'coal_golden_unlock', 'ffd_golden_unlock',
        } and set(locked.get('afterFirstTick', {})) == set(locked.get('afterUnlockTick', {})) == {
            'locked_diamond', 'skeleton', 'locked_skeleton', 'coal', 'ffd',
        }, f'{phase_name}: missing live FFD age-lock evidence')
    if opt.courier_clock:
        if phase_name == 'write':
            stored = data.get('courierAtSave') or {}
            require(stored.get('ticks') == 24 and stored.get('threshold') == 150
                    and stored.get('bee', {}).get('inLove') == 600, 'Writer did not save a courting occupant')
        else:
            courier = data.get('courierRelease') or {}
            stored = data.get('anvil', {}).get('courier') or {}
            bee = courier.get('bee') or {}
            require(courier.get('confirmedLive') is True and courier.get('joinCount') == 1
                    and courier.get('openedAt') == 148 and courier.get('heldAt') == 149
                    and courier.get('joinedAt') == stored.get('threshold') == 150
                    and bee.get('uuid') == stored.get('bee', {}).get('uuid')
                    and bee.get('ticksExisted') == 0 and bee.get('inLove') == 450,
                    'Reopener did not release the same courier once at the stored threshold')
    if opt.storage_clocks and phase_name == 'write':
        clocks = data.get('storageClockResult') or {}
        cases = clocks.get('cases', {})
        expected = {f'{path}_{state}' for path in ('nest', 'box', 'jar', 'apiary', 'flow')
                    for state in ('locked', 'unlocked', 'courting')} | {'ffd_jar_locked', 'ffd_jar_courting', 'ffd_nest_courting'}
        require(clocks.get('worldTicks') == 300 and set(cases) == expected
                and all(row['confirmedLive'] and row['after']['age'] == row['expectedAge']
                        and row['after']['love'] == row['expectedLove'] for row in cases.values()),
                'write: missing released age/lock/courtship observations')
    if opt.flight_steps and phase_name == 'write':
        steps = data.get('flightStepResults') or {}
        require(set(steps) == {'landing_slab', 'landing_too_high', 'grounded_slab', 'low_ceiling',
                               'multiple_heights', 'above_limit', 'airborne_no_retry', 'grounded_z_first', 'ffd_native'}
                and all((row['tickBefore'], row['tickAfter']) == (3, 4) for row in steps.values()),
                'Incomplete controlled step results')
    if opt.flight_node_types and phase_name == 'write':
        samples = data.get('flightNodeTypeResults') or []
        require(len({sample['name'] for sample in samples}) == len(samples) >= 25
                and all('volume' in sample['rb'] and 'volume' in sample['ffd'] for sample in samples),
                'write: missing node classifications from the installed resourceful and native evaluators')
    if opt.flight_clocks and phase_name == 'write':
        clocks = data.get('flightClockResults') or {}
        require(set(clocks) == {'rb', 'ffd'} and len(clocks['rb']) == len(clocks['ffd']) == 24,
                'write: incomplete stalled path and replanning samples')
    if opt.pollination_approach and phase_name == 'write':
        visits = data.get('pollinationApproachResults') or {}
        require(set(visits) == {'open', 'pillar'} and all(
            [frame['tick'] for frame in visit] == list(range(1, 33))
            and [frame['entityTick'] for frame in visit] == list(range(visit[0]['entityTick'], visit[0]['entityTick'] + 32))
            for visit in visits.values()), 'write: missing consecutive natural pollination observations')
    if opt.pollination_clocks and phase_name == 'write':
        visits = data.get('pollinationClockResults') or {}
        require(set(visits) == {'open', 'resolve', 'blocked'} and all(
            v['stoppedAt'] > 0 and v['updates'] > 0 for v in visits.values()), 'write: missing completed pollination clock trials')
    if opt.water_travel and phase_name == 'write':
        water = data.get('waterTravelResults') or {}
        require(set(water) == {'rb', 'ffd'} and all(len(trials) == 10
                and all(len(frames) == 6 for frames in trials.values()) for trials in water.values()),
                'write: incomplete RB and FFD water travel traces')
    if opt.flight_navigation and phase_name == 'write':
        routes = data.get('flightNavigationResults') or {}
        require(set(routes) == {'rb_wall', 'rb_gap', 'rb_open', 'ffd_wall'}
                and all(row.get('finishedTick') == 160
                        and [sample['cursor']['tick'] for sample in row.get('trace', [])] == list(range(161))
                        for row in routes.values())
                and all(routes[name].get('reachedAt', -1) > 0 for name in ('rb_gap', 'rb_open'))
                and all(routes[name].get('reachedAt') == -1 for name in ('rb_wall', 'ffd_wall')),
                'write: missing actual waypoint-following observations')
    if opt.flight_corners and phase_name == 'write':
        rows = data.get('flightCornerResults') or {}
        require(set(rows) == {'z_positive', 'z_negative', 'x_dominant', 'tie', 'slab_side', 'slab_over', 'ffd_native'}
                and all(row['tickBefore'] == 3 and row['tickAfter'] == 4 and not row['onGround']
                        and row['start'] != row['end'] for row in rows.values()),
                'write: missing live airborne-corner observations')
    if opt.lifecycle and phase_name == 'reopen':
        verify_lifecycle(data, phases['write']['result'])
    if opt.controls:
        require(data.get('clientFeeds') == {'partialCoal': 3, 'loveWither': 12},
                f'{phase_name}: client did not receive both nonzero feeding counters')
    text = log.read_text(encoding='utf-8', errors='replace')
    markers = [f'Forge Mod Loader version {FORGE} for Minecraft 1.12.2', 'Starting integrated minecraft server',
               f"Saving chunks for level '{WORLD}'/overworld"]
    shutdown = ('Stopping server', 'Saving players', 'Saving worlds', 'Stopping!')
    if interrupted:
        require(not any(marker in text for marker in shutdown), 'Writer ran a normal shutdown before interruption')
        require('Interrupted the owned private writer after its flush ticket' in witness,
                'No owned-process interruption witness')
        markers.append('[offspring persistence] Awaiting private launcher interruption after the confirmed Anvil flush')
    else:
        markers.extend(shutdown)
    if phase_name == 'write':
        markers.append('[offspring persistence] Explicit overworld save and Anvil flush completed')
        require(data.get('fixtureSpawns') == (4 if opt.controls else 2)
                and data.get('babyEvents') == 1 and data.get('explicitSaveEvents') == 1,
                'Writer did not record seeded adults, exactly one birth and one explicit save')
    else:
        markers.append('[offspring persistence] Verified the saved brood after 32 loaded world ticks')
        require(data.get('fixtureSpawns') == data.get('babyEvents') == data.get('explicitSaveEvents') == 0,
                'Verifier must not seed a brood, witness a birth or explicitly save')
        if opt.interrupt_after_flush:
            require(data['anvil']['snapshot']['worldTick'] == phases['write']['result']['explicitSave']['worldTick'],
                    'Reopen did not read the exact explicit pre-interruption checkpoint')
    require(all(marker in text for marker in markers), f'{phase_name}: missing Forge run or shutdown witness; see {log}')
    check_private_files(root)
    return row


def verify_lifecycle(data, writer):
    result = data.get('lifecycleResult') or {}
    brood = result.get('brood', {})
    expected = {'resourcefulbees:coal_bee': 6000, 'resourcefulbees:skeleton_bee': 6000,
                'resourcefulbees:wither_bee': -24000}
    require(result.get('completed') is True and set(brood) == set(expected),
            'reopen: missing complete natural-lifecycle evidence')
    for role, initial in expected.items():
        row = brood[role]
        prior, boundary = row['beforeBoundary'], row['atBoundary']
        start, before, end = row['start'], prior['bee'], boundary['bee']
        saved = data['anvil']['snapshot']['bees'][role]
        born = writer['birthEnd']['bees'][role]
        age_tick = -1 if initial < 0 else 1
        remaining = row['remainingTicks']
        require(start['uuid'] == before['uuid'] == end['uuid'] == saved['uuid'] == born['uuid']
                and row['configuredAge'] == writer['configuredAges'][role] == initial
                and born['age'] in (initial, initial - age_tick) and abs(born['age']) >= abs(saved['age']) > remaining
                and remaining == abs(start['age']) and prior['elapsed'] == remaining - 1
                and boundary['elapsed'] == remaining and end['ticksExisted'] == start['ticksExisted'] + remaining
                and before['age'] == age_tick and end['age'] == 0 and row['totalAgeTicks'] == abs(initial)
                and row['airborneMovementTicks'] > 0 and row['firstAdultInteraction'] == 'SUCCESS'
                and row['afterFood']['feedCount'] == 1 and row['afterFood']['inLove'] == 0,
                f'reopen: invalid tick or transition evidence for {role}')
        if initial > 0:
            require(row['lastCooldownInteraction'] == 'PASS' and prior['width'] == boundary['width'],
                    f'reopen: adult cooldown interaction or dimensions changed for {role}')
        else:
            juvenile, adult = data['lifecycleClientJuvenile'], data['lifecycleClientAdult']
            require(result['worldTicks'] == remaining and juvenile['uuid'] == adult['uuid'] == end['uuid']
                    and juvenile['child'] is True and adult['child'] is False
                    and all(abs(adult[k] - 2 * juvenile[k]) < 1e-5 for k in ('width', 'height')),
                    'reopen: client did not mature the same tracked child')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    paths = ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar')
    for arg in paths:
        parser.add_argument('--' + arg, type=Path, required=True)
    parser.add_argument('--scratch', type=Path, required=True, help='reusable validation directory outside the checkout')
    parser.add_argument('--receipt-dir', type=Path, help='separate sibling receipt directory (defaults to ../receipts)')
    parser.add_argument('--receipt', default='verified-results.json', help='new JSON filename in the receipt directory')
    parser.add_argument('--keep-scratch', action='store_true', help='retain the full private runtime for debugging')
    parser.add_argument('--private-launcher', type=Path,
                        default=REPO / 'src/smoke/tools/win_private_desktop.py')
    parser.add_argument('--controls', action='store_true', help='include real partial and full feed save controls')
    parser.add_argument('--despawn', action='store_true', help='check wild and protected bee despawn on the write server')
    parser.add_argument('--hurt', action='store_true', help='verify that hit resolution resets or preserves feeding on the write server')
    parser.add_argument('--age', action='store_true', help='test live maturation/cooldown boundaries and juvenile growth food')
    parser.add_argument('--growth-particles', action='store_true', help='capture real forced-growth particle packets')
    parser.add_argument('--age-lock', action='store_true', help='verify RB food priority and unchanged FFD age-lock controls')
    parser.add_argument('--lifecycle', action='store_true', help='continue natural brood through full cooldown and maturity')
    parser.add_argument('--storage-clocks', action='store_true', help='check actual released bees for age lock and courtship timing')
    parser.add_argument('--courier-clock', action='store_true', help='reopen one saved courting controller occupant')
    parser.add_argument('--flight-corners', action='store_true', help='record controlled airborne corner motion for A/B comparison')
    parser.add_argument('--flight-steps', action='store_true', help='measure dry landing and step geometry for A/B comparison')
    parser.add_argument('--flight-navigation', action='store_true', help='observe multi-tick path following around a wall')
    parser.add_argument('--water-travel', action='store_true', help='trace water travel for the registered Coal and FFD bees')
    parser.add_argument('--flight-node-types', action='store_true', help='compare installed evaluator classification and costs')
    parser.add_argument('--flight-clocks', action='store_true', help='observe stalled paths, waypoint clocks and replanning')
    parser.add_argument('--pollination-approach', action='store_true', help='observe the first natural Coal Bee visit in two arenas')
    parser.add_argument('--pollination-clocks', action='store_true', help='observe natural block visits through nectar or timeout')
    parser.add_argument('--interrupt-after-flush', action='store_true',
                        help='abruptly halt only the private writer after Anvil flush, then reopen normally')
    parser.add_argument('--ffd-runtime-file', type=int, choices=(STOCK['FFD_FILE_ID'],), default=STOCK['FFD_FILE_ID'],
                        help='verified original FFD file for this release')
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument('--port-commit', help='full source commit for the reobfuscated release')
    source.add_argument('--port-candidate', help='human-readable batch label for an uncommitted release')
    parser.add_argument('--port-sha256', required=True, help='known SHA-256 of the same release')
    opt = parser.parse_args()
    port_commit, port_candidate, port_sha = opt.port_commit, opt.port_candidate, opt.port_sha256
    if port_commit is not None and not re.fullmatch('[0-9a-f]{40}', port_commit):
        parser.error('--port-commit must be a full lowercase source commit')
    if port_candidate is not None and (not port_candidate.strip() or not port_candidate.isprintable()):
        parser.error('--port-candidate must be a non-blank, printable batch label')
    if not re.fullmatch('[0-9a-f]{64}', port_sha):
        parser.error('--port-sha256 must be the lowercase SHA-256 of the release JAR')
    for name in (*paths, 'scratch', 'private-launcher'):
        key = name.replace('-', '_')
        setattr(opt, key, getattr(opt, key).resolve())
    scratch = opt.scratch
    if os.name != 'nt':
        parser.error('This fixture needs the known Windows private desktop launcher')
    if scratch.is_relative_to(REPO) or REPO.is_relative_to(scratch):
        parser.error('Scratch must be separate from the checkout')
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*\.json', opt.receipt):
        parser.error('--receipt must be a single JSON filename')
    try:
        receipts = receipt_directory(scratch, opt.receipt_dir)
        receipts.mkdir(exist_ok=True)
    except (OSError, ValueError) as error:
        parser.error(f'Cannot use receipt directory: {error}')
    output = receipts / opt.receipt
    stock = STOCK
    try:
        scratch.mkdir(exist_ok=True)
        if os.path.lexists(output):
            parser.error(f'Refusing to overwrite a receipt: {output}')
        root, identity = reserve_runtime(scratch)
    except OSError as error:
        parser.error(f'Cannot create a fresh runtime inside --scratch: {error}')
    run_id = uuid4().hex
    profile = root / 'client'
    world = profile / 'saves' / WORLD
    receipt = {'schema': 1, 'run_id': run_id, 'passed': False, 'error': None, 'port_commit': port_commit,
               'forge': FORGE, 'java': JAVA, 'ffd_curse_file': opt.ffd_runtime_file,
               'ffd_version': stock['FFD_VERSION'], 'controls': opt.controls,
               'despawn': opt.despawn, 'hurt': opt.hurt, 'age': opt.age, 'growth_particles': opt.growth_particles,
               'age_lock': opt.age_lock, 'lifecycle': opt.lifecycle, 'storage_clocks': opt.storage_clocks,
               'courier_clock': opt.courier_clock, 'flight_corners': opt.flight_corners, 'flight_steps': opt.flight_steps,
               'flight_navigation': opt.flight_navigation, 'flight_node_types': opt.flight_node_types,
               'water_travel': opt.water_travel,
               'flight_clocks': opt.flight_clocks,
               'pollination_approach': opt.pollination_approach,
               'pollination_clocks': opt.pollination_clocks,
               'interrupt_after_flush': opt.interrupt_after_flush,
               'world': str(world), 'phases': {}}
    if port_candidate is not None:
        receipt['port_candidate'] = port_candidate
    try:
        ffd_name = stock['FFD_FILE']
        ffd_version, ffd_hash = stock['FFD_VERSION'], stock['FFD_SHA256']
        artifacts = {'resourcefulbees-port.jar': opt.port_jar, ffd_name: opt.ffd_jar,
                     'rb-natural-offspring-persistence-probe.jar': opt.probe_jar}
        hashes = receipt['artifact_sha256'] = {name: digest(stock, jar) for name, jar in artifacts.items()}
        receipt['inputs_sha256'] = {
            'forge_installer': digest(stock, opt.installer), 'private_launcher': digest(stock, opt.private_launcher),
            'java_executable': digest(stock, opt.java),
        }
        require(hashes['resourcefulbees-port.jar'] == port_sha,
                f'Unexpected packaged hash for {port_candidate if port_commit is None else port_commit}')
        with ZipFile(opt.port_jar) as jar:
            require(b'func_73863_a' in jar.read('com/teamresourceful/resourcefulbees/client/GuiBeepedia.class')
                    and not any(entry.startswith(PROBE_PACKAGE) for entry in jar.namelist()),
                    'Expected a reobfuscated port without the test probe')
        require(hashes[ffd_name] == ffd_hash, f'FFD is not the pinned runtime file {opt.ffd_runtime_file}')
        with ZipFile(opt.ffd_jar) as jar:
            meta = json.loads(jar.read('mcmod.info'))
            require(any(row.get('modid') == 'farmers_future_delight' and row.get('version') == ffd_version
                        and row.get('mcversion') == '1.12.2' for row in meta), 'Unexpected FFD metadata')
        require(receipt['inputs_sha256']['forge_installer'] == INSTALLER_SHA, 'Expected the pinned Forge installer')
        require(receipt['inputs_sha256']['private_launcher'] == LAUNCHER_SHA, 'Expected the known private desktop launcher')
        if opt.interrupt_after_flush:
            receipt['inputs_sha256']['interrupt_launcher'] = digest(stock, HERE / 'interrupt-private-writer.py')
        with ZipFile(opt.probe_jar) as jar:
            classes = [entry for entry in jar.namelist() if entry.endswith('.class')]
            keys = jar.read(PROBE_PACKAGE + 'NaturalOffspringPersistenceProbe.class')
            require(all(entry.startswith(PROBE_PACKAGE) for entry in classes)
                    and b'func_71410_x' in keys and b'func_71371_a' in keys, 'Expected only the test-only SRG classes')
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        for name, jar in artifacts.items():
            staged = stock['stage'](jar, mods, name, reuse_input=name == ffd_name)
            require(digest(stock, staged) == hashes[name], f'Different staged bytes for {name}')
            if name == ffd_name:
                receipt['ffd_input_linked'] = staged.samefile(jar)
        (profile / MARKER).write_text(run_id + '\n', encoding='utf-8')
        if (opt.storage_clocks or opt.courier_clock or opt.flight_corners
                or opt.flight_steps or opt.flight_navigation or opt.flight_clocks or opt.water_travel
                or opt.pollination_approach or opt.pollination_clocks or opt.interrupt_after_flush):
            # Prevent background nest bees from entering the controlled arenas. The actual test nests remain enabled.
            config = profile / 'config/resourcefulbees/worldgen.cfg'
            config.parent.mkdir(parents=True)
            config.write_text('general {\n    B:generateBeeNests=false\n}\n', encoding='utf-8')
            receipt['fixture_config_sha256'] = {config.relative_to(profile).as_posix(): digest(stock, config)}
        (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\noverrideWidth:854\noverrideHeight:480\n'
                                            'fullscreen:false\nmaxFps:30\nrealmsNotifications:false\n', encoding='utf-8')
        organized = stock['organize'](opt.gradle_home, opt.installer, profile)
        written = phase(stock, opt, root, profile, run_id, 'write', organized, receipt['phases'])
        receipt['world_after_writer_exit_sha256'] = world_files(stock, world)
        status = 'WRITE HALT VERIFIED' if opt.interrupt_after_flush else 'WRITE PASS'
        print(f'{status} (JVM {written["pid"]}): {world}', flush=True)
        receipt['world_before_reopen_sha256'] = world_files(stock, world)
        require(receipt['world_before_reopen_sha256'] == receipt['world_after_writer_exit_sha256'],
                'The saved world changed between the two processes')
        require({jar.name: digest(stock, jar) for jar in mods.iterdir()} == hashes, 'Mods changed between phases')
        reopened = phase(stock, opt, root, profile, run_id, 'reopen', organized, receipt['phases'])
        require(reopened['pid'] != written['pid'] and reopened['private_desktop'] != written['private_desktop'],
                'Reopen did not use a separate JVM on a fresh private desktop')
        receipt['passed'] = True
        print(f'REOPEN PASS (JVM {reopened["pid"]}): {world}', flush=True)
    except (OSError, ValueError, KeyError, AssertionError, subprocess.SubprocessError) as error:
        receipt['error'] = f'{type(error).__name__}: {error}'
        print(receipt['error'], file=sys.stderr, flush=True)
    cleanup = not opt.keep_scratch and all(row.get('child_exit_confirmed') for row in receipt['phases'].values())
    receipt['runtime'] = {'path': str(root), 'policy': ('discard_after_receipt' if cleanup else 'retain')}
    if not receipt['passed']:
        # Keep the error and bounded diagnostics, not another copy of the run's JARs and world.
        for row in receipt['phases'].values():
            row['diagnostic_tails'] = {name: log_tail(row[name]) for name in ('client_log', 'desktop_log')}
    try:
        # Successful persistence precedes cleanup. Exclusive creation also protects a racing receipt.
        with output.open('x', encoding='utf-8', newline='\n') as saved:
            json.dump(receipt, saved, indent=2, ensure_ascii=False)
            saved.write('\n')
        if cleanup:
            discard_runtime(scratch, root, identity)
    except (OSError, ValueError) as error:
        print(f'Could not persist the receipt or clean up the runtime: {error}; runtime: {root}',
              file=sys.stderr, flush=True)
        return 1
    if not cleanup:
        print(f'Private runtime retained: {root}', flush=True)
    print(f'{"PASS" if receipt["passed"] else "FAIL"}: {output}', flush=True)
    return 0 if receipt['passed'] else 1


if __name__ == '__main__':
    sys.exit(main())
