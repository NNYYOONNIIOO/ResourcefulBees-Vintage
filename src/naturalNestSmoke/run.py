#!/usr/bin/env python3
"""Run a private natural-nest Anvil write / cold read in the existing Forge 2859 slot."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
HEADLESS = runpy.run_path(str(HERE / '../sculkSmoke/run-release.py'))
R60 = runpy.run_path(str(HERE / 'r60_contract.py'))
STOCK, SLOT = HEADLESS['STOCK'], HEADLESS['SLOT']
SHA = HEADLESS['sha']
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.naturalnest'
TWEAKER = PACKAGE + '.launch.NaturalNestTweaker'
PREFIX = PACKAGE.replace('.', '/') + '/'
WORLD = 'natural-nest-anvil-world'
PHASES = ('write', 'read')
SEED = 0x4e455354
TICK = 8921
WITNESSES = {
    'flat-natural': (0, 'south', 1, 2), 'wet-north': (0, 'north', 2, 2),
    'wet-east': (0, 'east', 1, 1), 'wet-south': (0, 'south', 0, 0), 'wet-west': (0, 'west', 1, 2),
    'water-roll': (0, None, 0, 2), 'rarity-miss': (0, None, 0, 2), 'polished-top': (0, None, 0, 2),
    'sealed': (0, None, 0, 2), 'empty-ocean-pool': (0, None, 0, 2), 'wrong-region': (0, None, 0, 2),
    'disabled': (0, None, 0, 2), 'nether-scan-256': (-1, 'west', 0, 0),
    'nether-third-attempt': (-1, 'west', 1, 1), 'end-second-attempt': (1, 'east', 1, 1),
}
TABLES = {'plains': 10, 'ocean': 0, 'end': 1, 'mushroom_island': 16}
NETHER_BASE = frozenset(('gold', 'pigman', 'nether_quartz'))
REPLAY = ('flat-natural', 'wet-north')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def preflight(args):
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and not any((p / '.git').exists() for p in (scratch, *scratch.parents)),
            'Use the existing external Forge validation run directory')
    for attr in ('java', 'gradle_home', 'port_jar', 'probe_jar', 'ffd_jar'):
        path = getattr(args, attr).resolve(strict=True)
        require(not path.is_relative_to(scratch), f'{attr} must be outside the slot tree')
        setattr(args, attr, path)
    require(args.java.is_file() and args.gradle_home.is_dir(), 'Expected Java 8 executable and local Gradle cache')
    STOCK['pinned_ffd'](args.ffd_jar)
    scope = getattr(args, 'scope', 'r16')
    expected_probe = getattr(args, 'expected_probe_sha256', None)
    if scope == R60['SCOPE']:
        require(expected_probe is not None, 'R60 requires --expected-probe-sha256 for the newly built SRG sidecar')
        require(SHA(args.probe_jar) == expected_probe, 'Wrong R60 sidecar SHA-256')
        R60['verify_release'](args.port_jar, SHA(args.port_jar))
        R60['load_plan']()
    else:
        require(scope == 'r16' and expected_probe is None, 'Unknown scope or unexpected R60 sidecar SHA for R16')
    with ZipFile(args.port_jar) as port, ZipFile(args.probe_jar) as probe:
        require(not any(n.startswith(('xy177/', PREFIX)) for n in port.namelist()), 'Release bundles FFD or this probe')
        port.getinfo('com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests.class')
        port.getinfo('com/teamresourceful/resourcefulbees/worldgen/BeeNaturalSpawns.class')
        bee = port.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        fixture = probe.read(PREFIX + 'NestFixtures.class')
        require(b'func_70636_d' in bee and b'func_180501_a' in fixture,
                'Use the reobfuscated release and naturalNestSrgProbeJar, not development artifacts')
        require(b'expected_scan_max_y_exclusive' in fixture, 'Rebuild naturalNestSrgProbeJar: missing Nether bounds evidence')
        require(b'spawner_control_at_7' in probe.read(PREFIX + 'SpawnWitness.class'),
                'Rebuild naturalNestSrgProbeJar: missing natural CheckSpawn fixture fix')
        require(b'net/minecraftforge/fml/common/thread/SidedThreadGroups' in probe.read(PREFIX + 'NaturalNestProbe.class'),
                'Rebuild naturalNestSrgProbeJar: missing SERVER thread-group bootstrap')
        probe.getinfo(TWEAKER.replace('.', '/') + '.class')
        if scope == R60['SCOPE']:
            require(b'r60-habitat-wax' in probe.read(PREFIX + 'R60NativeNest.class')
                    and b'func_180501_a' in probe.read(PREFIX + 'NaturalNestProbe$2.class')
                    and b'func_180501_a' in probe.read(PREFIX + 'NaturalNestProbe$3.class'),
                    'Rebuild naturalNestSrgProbeJar: missing R60 stock write observers')
        require(all(n.startswith(('META-INF/', PREFIX)) or n.endswith('/') for n in probe.namelist()),
                'Probe JAR must contain only the test launcher/witness')
    return scratch, HEADLESS['server_classpath'](args.gradle_home, args.probe_jar)


def nether_pool(biome):
    if biome == 'farmers_future_delight:crimson_forest':
        return NETHER_BASE | {'crimson_fungus'}
    if biome == 'farmers_future_delight:warped_forest':
        return NETHER_BASE | {'warped_fungus'}
    require(biome in ('minecraft:hell', 'farmers_future_delight:soul_sand_valley', 'farmers_future_delight:basalt_deltas'),
            f'Unmapped Nether biome in witness: {biome}')
    return NETHER_BASE


def validate_report(report, phase, run_id, writer):
    require(report.get('status') == 'PASS' and report.get('run_id') == run_id and report.get('phase') == phase,
            f'{phase}: missing fresh PASS: {report.get("error", "no error in report")}')
    require(report['forge'] == '14.23.5.2859' and report['ffd'] == '1.7.1:9983436'
            and report['world_seed'] == SEED and report['checkpoint_tick'] == TICK
            and report['disk_only'] is (phase == 'read') and report['no_loose_rb_bees'] is True
            and report['effective_side'] == 'SERVER'
            and isinstance(report['jvm'], str) and '@' in report['jvm'], f'{phase}: wrong runtime identity/world mode')
    registry = report['nether_range_registry']
    require(registry['block'] == 'resourcefulbees:nest/netherrack/1'
            and all(type(registry[k]) is int and registry[k] > 0 for k in ('before_level_id', 'after_level_id')),
            f'{phase}: missing numerical registry witness')
    if phase == 'read':
        require(registry['after_level_id'] == writer['nether_range_registry']['after_level_id'],
                'Native level.dat registry did not restore the writer block ID')
    fixtures = report['fixtures']
    require(set(fixtures) == set(WITNESSES), f'{phase}: incomplete or unexpected fixture set')
    for key, (dim, face, count, cap) in WITNESSES.items():
        row = fixtures[key]
        require(row['terrain_populated'] is True and row['dimension'] == dim and row['cap'] == cap
                and row['enabled'] is (key != 'disabled') and row.get('facing') == face
                and len(row['occupants']) == count and len(row['pos']) == 3 and all(type(v) is int for v in row['pos']),
                f'{phase}: malformed fixture {key}')
        if face is None:
            require(row['block'] == 'minecraft:air' and 'tile_id' not in row, f'{phase}: rejected site has a nest: {key}')
        else:
            require(row['block'].startswith('resourcefulbees:nest/') and row['block'].endswith('/1')
                    and row['tile_id'] == 'resourcefulbees:tiered_beehive', f'{phase}: not a tier-one nest: {key}')
        require('center' in row['support'], f'{phase}: missing support observation: {key}')
        for bee in row['occupants']:
            require(bee['species'].startswith('resourcefulbees:') and bee['species'].endswith('_bee')
                    and type(bee['elapsed']) is int and type(bee['minimum']) is int
                    and 0 <= bee['elapsed'] * 2 < bee['minimum'], f'{phase}: invalid live occupant: {key}')
    require(fixtures['end-second-attempt']['occupants'] == [
        {'species': 'resourcefulbees:ender_bee', 'elapsed': 34, 'minimum': 3600},
    ], f'{phase}: wrong exact Ender occupant or timing')
    heights = report['nether_height']
    shape = fixtures['nether-scan-256']
    high, low = shape['pos'], shape['empty_terrain_draw']
    require(heights['ffd_biome_source'] is True and heights['terrain_height'] == heights['provider_actual_height'] == 128
            and heights['world_actual_height'] == heights['rb_scope_world_actual_height'] == 256
            and heights['build_min_y'] == 0 and heights['build_max_y_inclusive'] == 255
            and heights['expected_scan_min_y'] == 10 and heights['expected_scan_max_y_exclusive'] == 245
            and heights['expected_scan_candidates'] == 235 and heights['terrain_control_candidates'] == 107
            and high == heights['build_draw_pos'] and low == heights['terrain_draw_pos']
            and len(low) == 3 and all(type(v) is int for v in low)
            and high[::2] == low[::2] and 132 <= high[1] < heights['expected_scan_max_y_exclusive'] and 24 <= low[1] <= 105,
            f'{phase}: missing Nether 128-vs-256 range witness')
    occupied = fixtures['nether-third-attempt']
    pool = nether_pool(occupied['placement_biome'])
    require(24 <= occupied['pos'][1] <= 105 and pool == nether_pool(occupied['origin_biome'])
            and occupied['occupants'][0]['species'] in {f'resourcefulbees:{bee}_bee' for bee in pool},
            f'{phase}: missing in-terrain matched-pool occupant')
    tables = report['spawn_tables']
    counts = {**TABLES, 'nether_origin': len(pool), 'nether_placement': len(pool)}
    require(set(tables) == {*counts, 'category_cap'} and tables['category_cap'] == 20
            and all(len(set(tables[k])) == len(tables[k]) == size for k, size in counts.items()),
            f'{phase}: missing or duplicate spawn rows')
    expected = {f'resourcefulbees:{bee}_bee:8:1:3' for bee in pool}
    require(set(tables['nether_origin']) == set(tables['nether_placement']) == expected,
            f'{phase}: mismatched Nether spawn rows')
    if phase == 'write':
        require(report['ender_light_gate'] == {'7': 'ALLOW', '8': 'DENY'}, 'Wrong Forge Ender CheckSpawn verdicts')
        cell = report['ender_spawn_cell']
        x, y, z = fixtures['end-second-attempt']['pos']
        require(cell['pos'] == [x + 3, y, z] and cell['loaded'] is True and cell['generator']
                and cell['species'] == 'resourcefulbees:ender_bee' and cell['biome'] == 'minecraft:sky'
                and cell['feet'] == cell['head'] == 'minecraft:air' and cell['substrate'] == 'minecraft:end_stone'
                and cell['liquid'] is False and cell['collision_free'] is True
                and cell['placement'] == 'ON_GROUND' and cell['placement_ok'] is True and cell['generator_eligible'] is True
                and cell['generator_rows'] == tables['end'] == ['resourcefulbees:ender_bee:8:1:3'],
                'Missing eligible dry Ender spawn cell or generator row')
        samples = cell['light_samples']
        require(set(samples) == {'7', '8'}
                and all(samples[k]['block'] == samples[k]['effective'] == int(k) for k in samples)
                and cell['spawner_control_at_7'] == 'DEFAULT', 'Wrong Ender light samples or spawner control')
    else:
        require(report['jvm'] != writer['jvm'] and fixtures == writer['fixtures'] and tables == writer['spawn_tables']
                and heights == writer['nether_height'],
                'Cold reader JVM, saved block/tile/occupant state, or spawn tables did not match')
        require(report['replay'] == {key: writer['fixtures'][key] for key in REPLAY},
                'Fresh same-seed population did not reproduce the unedited and wet rows')


def checkpoint(profile, report, *, all_regions=False):
    # Require each target region. R60 additionally pins every region in the whole shared save.
    paths = {Path('level.dat')}
    for row in report['fixtures'].values():
        dim = row['dimension']
        x, _, z = row['pos']
        paths.add((Path() if dim == 0 else Path(f'DIM{dim}')) / 'region' / f'r.{x >> 9}.{z >> 9}.mca')
    world = profile / WORLD
    if all_regions:
        paths.update(path.relative_to(world) for pattern in ('region/*.mca', 'DIM*/region/*.mca')
                     for path in world.glob(pattern))
    result = {}
    for relative in sorted(paths):
        path = world / relative
        require(path.is_file() and not path.is_symlink() and path.stat().st_size > (8192 if path.suffix == '.mca' else 0),
                f'Missing flushed Anvil checkpoint file {path}')
        result[relative.as_posix()] = SHA(path)
    return result


def run(args):
    scratch, classpath = preflight(args)
    r60 = getattr(args, 'scope', 'r16') == R60['SCOPE']
    plan_bytes, cases = R60['load_plan']() if r60 else (None, None)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    require(not receipt.exists() and not receipt.is_symlink(), f'Receipt already exists: {receipt}; use a new basename')
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    run_id = str(uuid4())
    states = {}
    proof = {'schema': 1, 'status': 'FAIL', 'run_id': run_id, 'phases': states}
    if r60:
        proof.update(schema=2, scope=R60['SCOPE'], plan_sha256=R60['PLAN_SHA'],
                     release_class_sha256=R60['PORT_CLASSES'])
    published = False
    try:
        try:
            profile, tmp, home = (slot / p for p in ('profile', 'tmp', 'home'))
            mods = profile / 'mods'
            mods.mkdir(parents=True)
            tmp.mkdir()
            home.mkdir()
            port = STOCK['stage'](args.port_jar, mods, 'resourcefulbees-port.jar')
            ffd = STOCK['stage'](args.ffd_jar, mods, STOCK['FFD_FILE'], reuse_input=True)
            staged = {port: R60['PORT_SHA'] if r60 else SHA(args.port_jar), ffd: STOCK['FFD_SHA256'],
                      args.probe_jar: args.expected_probe_sha256 if r60 else SHA(args.probe_jar)}
            extra = []
            if r60:
                plan = slot / 'r60-plan.json'
                with plan.open('xb') as out:
                    out.write(plan_bytes)
                staged[plan] = R60['PLAN_SHA']
                extra = [f'-Drb.naturalNest.scope={R60["SCOPE"]}', f'-Drb.naturalNest.plan={plan}',
                         f'-Drb.naturalNest.planSha={R60["PLAN_SHA"]}']
            proof['inputs_sha256'] = {'release': staged[port], 'ffd_1.7.1_9983436': staged[ffd],
                                      'srg_probe': staged[args.probe_jar], 'forge': HEADLESS['FORGE_SHA'],
                                      'minecraft_server': HEADLESS['SERVER_SHA']}
            log_config = slot / 'log4j2.xml'
            with log_config.open('xb') as out:
                out.write((HERE / 'log4j2-headless.xml').read_bytes())
            env = {k: v for k, v in os.environ.items() if k.upper() not in
                   {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                       HOME=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))
            common = ['-Xmx1500m', '-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
                      '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
                      '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                      f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Dlog4j.configurationFile={log_config.as_uri()}',
                      f'-Drb.naturalNest.id={run_id}', *extra, '-cp', os.pathsep.join(map(str, classpath)),
                      'net.minecraft.launchwrapper.Launch', '--tweakClass', TWEAKER, '--gameDir', str(profile)]
            writer = None
            for phase in PHASES:
                require(all(SHA(path) == digest for path, digest in staged.items()), 'Staged JAR or R60 plan changed')
                state = states[phase] = {'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
                log = slot / f'forge-{phase}.log'
                print(f'{phase}: {log}', flush=True)
                command = [str(args.java), f'-Drb.naturalNest.phase={phase}', *common]
                try:
                    state['jvm_exit'] = HEADLESS['launch'](args.java, command, profile, env, log, state)
                finally:
                    state['log_tail'] = SLOT['log_tail'](log, 12000)
                    path = profile / f'natural-nest-{phase}.json'
                    if path.is_file():
                        state['witness'] = json.loads(path.read_text(encoding='utf-8'))
                require(state['child_exit_confirmed'] and state['jvm_exit'] == 0,
                        f'{phase}: JVM failed or exit unconfirmed ({state["jvm_exit"]})')
                require(not any((profile / f).exists() for f in ('eula.txt', 'server.properties')),
                        'Unexpected standard dedicated server files')
                report = state['witness']
                if r60:
                    R60['validate'](report, phase, run_id, writer, cases)
                    require(not (profile / 'natural-nest-replay').exists(), 'R60 must not open a replay world')
                else:
                    validate_report(report, phase, run_id, writer)
                if phase == 'write':
                    writer = report
                    proof['checkpoint_sha256'] = checkpoint(profile, writer, all_regions=r60)
                else:
                    require(checkpoint(profile, report, all_regions=r60) == proof['checkpoint_sha256'], 'Cold reader changed the Anvil checkpoint')
                    proof['checkpoint_unchanged_on_read'] = True
            require(all(SHA(path) == digest for path, digest in staged.items()), 'A runtime JAR or R60 plan changed during the run')
            proof['status'] = 'PASS'
        except (OSError, ValueError, BadZipFile, KeyError, TypeError, AttributeError,
                subprocess.TimeoutExpired, KeyboardInterrupt) as exc:
            proof['error'] = f'{type(exc).__name__}: {exc}'
        safe = all(not item['launch_attempted'] or item['child_exit_confirmed'] for item in states.values())
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
        if safe and proof['status'] == 'FAIL':
            # Preserve diagnostics without overwriting older receipts or touching another owner's instance.
            for phase, state in states.items():
                log = slot / f'forge-{phase}.log'
                if log.is_file():
                    target = receipt.with_name(f'{receipt.stem}.{phase}.failed.log')
                    target.hardlink_to(log)
                    state['failure_log'] = target.name
        HEADLESS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and all(not item['launch_attempted'] or item['child_exit_confirmed'] for item in states.values()):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Retained unpublished diagnostics or unconfirmed JVM at {slot}', flush=True)
    print(f'{proof["status"]}: {receipt}', flush=True)
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--receipt-name', required=True, type=HEADLESS['receipt_name'],
                        help='New .json basename in the existing sibling receipts directory')
    parser.add_argument('--scope', choices=('r16', R60['SCOPE']), default='r16',
                        help='R60 habitat+wax uses the same slot and one save, not the R16/replay fixtures')
    parser.add_argument('--expected-probe-sha256', type=str.lower,
                        help='Required for R60: SHA-256 of the freshly reobfuscated sidecar')
    args = parser.parse_args()
    try:
        return run(args)
    except (OSError, ValueError, BadZipFile, KeyError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    raise SystemExit(main())
