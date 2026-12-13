"""Verify generic and natural offspring on stock Forge 1.12.2, on a private Windows desktop."""

import argparse
import json
import math
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
MARKER = '.rb-natural-offspring-release'
RESULT = 'natural-offspring-result.json'
PROBE = 'com/teamresourceful/resourcefulbees/smoke/naturaloffspring/'
BASELINE_SHA256 = 'b1ce0b45d505540b7b7e0ceb2a8528b72ce4464251c6e7310fc7c656e8256c00'
ABSOLUTE_PLACEMENT_SHA256 = '4b045cbd118ffedcacf7c0600d939e8bf40fffe1dc610ef491c654c1ea3103b6'
PLACEMENTS = ('open_origin', 'open_replacement', 'wall_replacement', 'corner_replacement', 'blocked_parent')
COAL, SKELETON, WITHER, ENDER, DRAGON = (f'resourcefulbees:{id}_bee' for id in ('coal', 'skeleton', 'wither', 'ender', 'dragon'))
OUTCOMES = ('dragon_equal', 'dragon_above', 'cancel', 'null_child', 'replace_child')
DRAGON_CHANCE = 0.25
CHILD_INPUTS = {
    'coal_with_skeleton': (COAL, SKELETON),
    'skeleton_with_coal': (SKELETON, COAL),
    'coal_with_unrelated_wither': (COAL, WITHER),
    'coal_with_vanilla_chicken': (COAL, 'minecraft:chicken'),
    'coal_with_null': (COAL, None),
}
FIXED_MATING = {'loved_compatible': True, 'loved_incompatible': True, 'self': False,
                'loved_vanilla': False, 'waiting': False}
OLD_MATING = {**FIXED_MATING, 'loved_incompatible': False}
WEIGHTED_CONFIGS = tuple(f'Offspring_{name}.json' for name in ('01_Parent_A', '02_Parent_B', '03_Other', '04_Light', '05_Heavy', '06_Zero'))
A, B, LIGHT, HEAVY = (f'resourcefulbees:offspring_{name}_bee' for name in ('01_parent_a', '02_parent_b', '04_light', '05_heavy'))
WEIGHTED = {
    'weighted_below': (A, B, LIGHT, math.nextafter(0.25, 0), 0.25, -1234),
    'weighted_exact_chance_equal': (A, B, HEAVY, 0.25, 0.5, -2345),
    'weighted_above_reversed': (B, A, HEAVY, math.nextafter(0.25, 1), 0.25, -2345),
    'chance_just_above_reversed': (B, A, HEAVY, 0.25, 0.5 + 2**-24, None),
}


def generic_verdict(result):
    calls = result.get('createChild', {})
    if not (result.get('stockFamilyCompatible') and result.get('stockFamilyUnrelated') and calls.keys() == CHILD_INPUTS.keys()):
        return False, False
    for label, (initiator, mate) in CHILD_INPUTS.items():
        row = calls[label]
        if (row.get('initiator') != initiator or 'mate' not in row or row['mate'] != mate
                or not row.get('freshIfPresent') or 'result' not in row):
            return False, False
    offspring = [calls[label]['result'] for label in CHILD_INPUTS]
    mating = result.get('canMateWith')
    fixed = offspring == [parent for parent, _ in CHILD_INPUTS.values()] and mating == FIXED_MATING
    old = offspring == [WITHER, WITHER, None, None, None] and mating == OLD_MATING
    return fixed, old


def baby_event(row, parents, proposal, selection, *, cancelled=False, retries=False, held_near=False):
    if not row:
        return False
    ticks = row['callbackTicks']
    initial_distance_valid = 0 < row['initialDistanceSq'] < 9 if held_near else 9 < row['initialDistanceSq'] < 64
    return bool((len(ticks) >= 2 and ticks[-1] > ticks[0] if retries else len(ticks) == 1)
                and row['callbacks'] == len(ticks) and row['parentsMatched']
                and {row['initiator'], row['partner']} == parents and row['playerCause']
                and row['cancelled'] == cancelled and initial_distance_valid
                and 0 <= row['callbackDistanceSq'] < 9 and 1 <= ticks[0] <= row['worldTicks'] <= 126
                and row['proposed'] == proposal and row['selected'] == selection)


def cooled_down(row):
    return (row['expectedFirstCooldown'] - 1 <= row['firstAge'] <= row['expectedFirstCooldown']
            and row['expectedSecondCooldown'] - 1 <= row['secondAge'] <= row['expectedSecondCooldown']
            and row['firstAge'] > 0 and row['secondAge'] > 0 and not row['firstInLove'] and not row['secondInLove']
            and row['firstFeedBefore'] > 0 and row['secondFeedBefore'] > 0
            and row['firstFeedCount'] == row['secondFeedCount'] == 0)


def hatched(row, *, original):
    return (row['spawned'] and row['proposedSpawned'] == original and row['newAgeables'] == 1
            and row['child'] and row['persistent'] and row['childAge'] is not None and row['expectedChildAge'] is not None
            and row['expectedChildAge'] <= row['childAge'] <= row['expectedChildAge'] + 1 and row['childAge'] < 0
            and row['statDelta'] == 1 and row['xpOrbs'] == 1 and 1 <= row['xpValue'] <= 7)


def no_hatch(row, stat):
    return (not row['spawned'] and not row['proposedSpawned'] and row['newAgeables'] == 0
            and not row['child'] and not row['persistent'] and row['statDelta'] == stat and row['xpOrbs'] == row['xpValue'] == 0)


def natural_control(row):
    return (baby_event(row, {COAL, SKELETON}, WITHER, WITHER) and cooled_down(row)
            and hatched(row, original=True) and row['rollScopes'] == row['rollRestores'] == 0)


def rolled(row, expected):
    return row['worldDraws'] == expected and row['rollScopes'] == row['rollRestores'] == len(set(row['callbackTicks']))


def optional_verdicts(outcomes):
    dragon = {WITHER, ENDER}
    coal = {COAL, SKELETON}
    eq, above, cancel, null, replaced = (outcomes.get(id) for id in OUTCOMES)
    return {
        'dragon_equal': (baby_event(eq, dragon, DRAGON, DRAGON) and cooled_down(eq)
                         and hatched(eq, original=True) and rolled(eq, [DRAGON_CHANCE])),
        'dragon_above': (baby_event(above, dragon, DRAGON, DRAGON) and cooled_down(above)
                         and no_hatch(above, 1) and rolled(above, [DRAGON_CHANCE + 2**-24])),
        'cancel': (baby_event(cancel, coal, WITHER, WITHER, cancelled=True) and cooled_down(cancel)
                   and no_hatch(cancel, 0) and rolled(cancel, [])),
        'null_child': (baby_event(null, coal, WITHER, None, retries=True) and no_hatch(null, 0) and rolled(null, [])
                       and null['firstInLove'] and null['secondInLove'] and null['firstAge'] == null['secondAge'] == 0
                       and null['firstFeedCount'] == null['firstFeedBefore'] > 0
                       and null['secondFeedCount'] == null['secondFeedBefore'] > 0),
        'replace_child': (baby_event(replaced, coal, WITHER, 'minecraft:chicken') and cooled_down(replaced)
                          and hatched(replaced, original=False) and rolled(replaced, [0.5])),
    }


def birth_hearts(row, initiator_count):
    return (row.get('bothParentsTracked') and row.get('birthPacketsDrained')
            and row.get('initiatorHearts') == initiator_count and row.get('partnerHearts') == 0)


def join_verdict(row):
    if not (baby_event(row, {COAL, SKELETON}, WITHER, WITHER) and cooled_down(row) and rolled(row, [0.5])
            and row['joinAttempts'] == 1 and not row['joinInitiallyCancelled'] and row['joinCancelled']
            and not row['proposedSpawned'] and not row['spawned'] and row['newAgeables'] == 0
            and row['child'] and row['persistent'] and row['childAge'] == row['expectedChildAge'] < 0
            and row['statDelta'] == 1 and row['bothParentsTracked'] and row['birthPacketsDrained']):
        return 'invalid'
    if birth_hearts(row, 1) and row['xpOrbs'] == 1 and 1 <= row['xpValue'] <= 7:
        return 'preserved'
    if birth_hearts(row, 0) and row['xpOrbs'] == row['xpValue'] == 0:
        return 'early-return'
    return 'other'


def weighted_verdict(registry, cases):
    checks = {}
    for label, (initiator, partner, proposal, _, probability, age) in WEIGHTED.items():
        row = cases.get(label)
        cooldowns = (1301, 1709) if initiator == A else (1709, 1301)
        checks[label] = bool(baby_event(row, {A, B}, proposal, proposal, held_near=True)
                             and row['initiator'] == initiator and row['partner'] == partner
                             and row['weightDrawsBeforeCallback'] == 1 and row['weightedFirstActiveTick'] > 0
                             and row['callbackTicks'][0] - row['weightedFirstActiveTick'] == 58
                             and (row['expectedFirstCooldown'], row['expectedSecondCooldown']) == cooldowns
                             and cooled_down(row) and rolled(row, [probability])
                             and (no_hatch(row, 1) if age is None else
                                  row['expectedChildAge'] == age and hatched(row, original=True)))
    if (not registry or cases.keys() != checks.keys() or not all(checks.values()) or not registry.get('reversedSameKey')
            or registry.get('unrelatedKey') is not False
            or registry.get('buckets') != [{'upperExclusive': 1.0, 'child': LIGHT}, {'upperExclusive': 4.0, 'child': HEAVY}]):
        return 'invalid', checks

    def generic(expected_a, expected_b):
        return registry['generic'] == [{'label': 'generic_a', 'child': expected_a, 'fresh': True},
                                       {'label': 'generic_b', 'child': expected_b, 'fresh': True}]

    def selection_draws(donor):
        return [{'label': label, 'donor': donor, 'roll': expected[3]} for label, expected in WEIGHTED.items()]

    if (registry['poolKind'] == 'pair-random' and registry['javaRandom'] and registry['independentRandoms']
            and registry['zeroKey'] and registry['zeroEntries'] == 0 and generic(A, B)
            and registry['draws'] == selection_draws('pair')):
        return 'pair-random', checks
    if (registry['poolKind'] == 'legacy-list' and not registry['zeroKey'] and registry['zeroEntries'] is None
            and generic(HEAVY, HEAVY) and registry['draws'] == [
                {'label': label, 'donor': 'initiator', 'roll': 0.25} for label in ('generic_a', 'generic_b')
            ] + selection_draws('initiator')):
        return 'legacy-initiator', checks
    return 'invalid', checks


def placement_verdict(cases, expected):
    if tuple(cases) != PLACEMENTS:
        return dict.fromkeys(PLACEMENTS, False)

    def near(a, b):
        return math.isclose(a, b, abs_tol=1e-7, rel_tol=0)

    def pose(row, xyz, rotation):
        return (row is not None and all(near(row[k], v) for k, v in zip('xyz', xyz))
                and (row['yaw'], row['pitch']) == rotation)

    def centered(row):
        return (near(row['minY'], row['y']) and all(near((row['min' + axis] + row['max' + axis]) / 2, row[axis.lower()])
                                                    for axis in 'XZ'))

    checks = {}
    for label, row in cases.items():
        wall, corner, blocked = (label == name for name in PLACEMENTS[2:])
        original = label == 'open_origin' or blocked
        blocks = [[7, 8, z] for z in range(-1, 11)] if wall else [[1, 8, 1]] if corner else [[8, 8, 9]] if blocked else []
        data = row['placement'] or {}
        parent, proposed, selected, join, tick = (data.get(k) for k in ('parent', 'original', 'selected', 'join', 'firstTick'))
        ok = (baby_event(row, {COAL, SKELETON}, WITHER, WITHER, held_near=True)
              and cooled_down(row) and rolled(row, [0.5]) and hatched(row, original=original)
              and row['initiator'] == COAL and all((parent, proposed, selected, join, tick))
              and data['joinAttempts'] == 1 and not data['joinInitiallyCancelled']
              and data['blocks'] == blocks
              and near(join['maxX'] - join['minX'], 0.35) and near(join['maxY'] - join['minY'], 0.3)
              and all(near(parent[k], v) for k, v in zip('xyz', (8.5, 8, 9.5)))
              and 0 <= proposed['yaw'] < 2 * math.pi and pose(proposed, (0, 0, 0), (proposed['yaw'], 0))
              and pose(selected, (0 if original else 1, 0, 0), (proposed['yaw'], 0) if original else (37, -19))
              and (expected == 'absolute' or centered(proposed) and centered(selected))
              and not proposed['added'] and not selected['added'] and not join['added'] and tick['added']
              and join['ticks'] == 0 and tick['ticks'] == 1 and not join['onGround']
              and not join['verticalCollision'])
        if not ok:
            checks[label] = False
            continue
        rotation = (0, 0) if expected == 'absolute' else (selected['yaw'], selected['pitch'])
        horizontal = False
        if expected == 'absolute':
            xyz = (8.5, 8, 9.5)
        else:
            half = (join['maxX'] - join['minX']) / 2
            xyz = (8.5 if original else 9.5, 8, 9.5)
            if wall:
                xyz = (7 - half, 8, 9.5)
            elif corner:
                xyz = (9.5, 8, 1 - half)
            elif blocked:
                xyz = (8 - half, 8, 9.5)
            horizontal = wall or corner or blocked
        unscoped = data.get('unscoped')
        checks[label] = (pose(join, xyz, rotation) and pose(tick, xyz, rotation)
                         and join['horizontalCollision'] == tick['horizontalCollision'] == horizontal
                         and data['sweeps'] == (0 if expected == 'absolute' else 1)
                         and data['sweepCollisionBoxes'] == (0 if expected == 'absolute' else
                                                           11 if wall else int(corner or blocked))
                         and (pose(unscoped, (9.5, 8, 9.5), (37, -19)) and not unscoped['horizontalCollision']
                              if corner else unscoped is None))
    return checks


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--expect', choices=('pass', 'baseline'), default='pass',
                        help='baseline requires the exact e5a760b release and observed mismatches, not arbitrary failures')
    parser.add_argument('--include-outcomes', action='store_true', help='also verify chance, cancellation, null and replacement')
    parser.add_argument('--include-join-rejection', action='store_true',
                        help='also reject only the selected child in EntityJoinWorldEvent and count real heart packets')
    parser.add_argument('--include-weighted', action='store_true',
                        help='also stage the fixed upstream 1:3 custom family and test real weighted breeding')
    parser.add_argument('--include-placement', action='store_true', help='verify newborn position and collision at real join')
    parser.add_argument('--expect-placement', choices=('relative', 'absolute'),
                        help='default: relative; absolute requires the pinned 206eb8e release and old coordinates')
    parser.add_argument('--expect-join', choices=('preserved', 'early-return'),
                        help='default: preserved, or early-return for the pinned baseline')
    opt = parser.parse_args()
    if opt.expect_join and not opt.include_join_rejection:
        parser.error('--expect-join requires --include-join-rejection')
    if opt.expect_placement and not opt.include_placement:
        parser.error('--expect-placement requires --include-placement')
    expected_placement = (opt.expect_placement or 'relative') if opt.include_placement else None
    expected_join = None
    if opt.include_join_rejection:
        expected_join = opt.expect_join or ('early-return' if opt.expect == 'baseline' else 'preserved')
    scratch = opt.scratch.resolve()
    if scratch.exists() or any((parent / '.git').exists() for parent in scratch.parents):
        parser.error('--scratch must be a new directory outside Git')
    for key in vars(opt).keys() - {'scratch', 'expect', 'include_outcomes', 'include_join_rejection', 'expect_join', 'include_weighted', 'include_placement', 'expect_placement'}:
        setattr(opt, key, getattr(opt, key).resolve(strict=True))

    stock = runpy.run_path(str(HERE.parent / 'honey-boating' / 'stage-release.py'))
    sha, write_json = stock['sha'], stock['write_json']
    try:
        stock['pinned_ffd'](opt.ffd_jar)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    if opt.expect == 'baseline' and sha(opt.port_jar, 'sha256') != BASELINE_SHA256:
        parser.error('baseline requires the verified e5a760b release JAR')
    if expected_placement == 'absolute' and sha(opt.port_jar, 'sha256') != ABSOLUTE_PLACEMENT_SHA256:
        parser.error('old absolute placement requires the verified 206eb8e release JAR')
    with ZipFile(opt.port_jar) as jar:
        if (b'func_73863_a' not in jar.read('com/teamresourceful/resourcefulbees/client/GuiBeepedia.class')
                or any(name.startswith(PROBE) for name in jar.namelist())):
            parser.error('--port-jar must be the reobfuscated port without the probe')
    with ZipFile(opt.probe_jar) as jar:
        symbols = jar.read(PROBE + 'NaturalOffspringProbe.class')
        if not all(srg in symbols for srg in (b'func_71410_x', b'func_90011_a', b'func_70878_b')):
            parser.error('--probe-jar must be built by naturalOffspringSrgProbeJar')
        if opt.include_weighted and PROBE + 'WeightedFamilyProbe.class' not in jar.namelist():
            parser.error('--include-weighted requires the SRG probe with the weighted fixture')
        if opt.include_placement and PROBE + 'OffspringPlacementProbe.class' not in jar.namelist():
            parser.error('--include-placement requires the new SRG probe')

    scratch.mkdir(parents=True)
    client, home, tmp = (scratch / name for name in ('client', 'home', 'tmp'))
    mods = client / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    (client / MARKER).touch(exist_ok=False)
    artifacts = {}
    for name, original in (('resourcefulbees-port.jar', opt.port_jar),
                           (stock['FFD_FILE'], opt.ffd_jar),
                           ('rb-natural-offspring-probe.jar', opt.probe_jar)):
        staged = stock['stage'](original, mods, name, reuse_input=name == stock['FFD_FILE'])
        artifacts[name] = sha(staged, 'sha256')
        if artifacts[name] != sha(original, 'sha256'):
            raise RuntimeError(f'Staging changed {original}')
    fixtures = {}
    if opt.include_weighted:
        staging = client / 'config/resourcefulbees/bees'
        staging.mkdir(parents=True)
        for name in WEIGHTED_CONFIGS:
            original, staged = HERE / 'weighted-bees' / name, staging / name
            shutil.copyfile(original, staged)
            fixtures[name] = sha(staged, 'sha256')
            if fixtures[name] != sha(original, 'sha256'):
                raise RuntimeError(f'Staging changed {original}')
    (client / 'options.txt').write_text('lang:en_us\nguiScale:2\noverrideWidth:854\noverrideHeight:480\n'
                                        'fullscreen:false\nmaxFps:30\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = stock['organize'](opt.gradle_home, opt.installer, client)
    args = ['-Xmx2G', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Djava.library.path={natives}',
            f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}', '-Dfile.encoding=UTF-8',
            '-Dforge.logging.console.level=info', '-Dresourcefulbees.smoke.naturalOffspring=true', '-cp',
            os.pathsep.join(map(str, cp)), forge['mainClass'], '--version', forge['id'], '--username', 'RBOffspringTest',
            '--gameDir', str(client), '--assetsDir', str(assets), '--assetIndex', index,
            '--uuid', '5994c5cdee0447e83eb53bdaa565ebdd6', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    if opt.include_outcomes:
        args.insert(1, '-Dresourcefulbees.smoke.naturalOffspringOutcomes=true')
    if opt.include_join_rejection:
        args.insert(1, '-Dresourcefulbees.smoke.naturalOffspringJoinRejection=true')
    if opt.include_weighted:
        args.insert(1, '-Dresourcefulbees.smoke.naturalOffspringWeighted=true')
    if opt.include_placement:
        args.insert(1, '-Dresourcefulbees.smoke.naturalOffspringPlacement=true')
    spec, log, desktop = (scratch / name for name in ('spec.json', 'client.log', 'desktop.txt'))
    write_json(spec, {'executable': str(opt.java), 'cwd': str(client), 'args': args, 'environment': {
        'TMP': str(tmp), 'TEMP': str(tmp),
        'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                             '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    env = {k: v for k, v in os.environ.items() if k.upper() not in {'_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS'}}
    with desktop.open('wb') as output:
        rc = subprocess.run([sys.executable, '-B', str(opt.private_launcher), str(spec), str(log)],
                            stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT, env=env, timeout=460).returncode

    result_path = client / RESULT
    result = json.loads(result_path.read_text(encoding='utf-8')) if result_path.is_file() else {}
    generic_fixed, generic_old = generic_verdict(result)
    natural = result.get('natural')
    control_passed = natural_control(natural) and (not opt.include_join_rejection or birth_hearts(natural, 1))
    reject = result.get('joinRejection')
    join = join_verdict(reject) if opt.include_join_rejection else None
    join_matched = join == expected_join if opt.include_join_rejection else reject is None
    weighted_registry, weighted_cases = result.get('weightedRegistry'), result.get('weightedCases', {})
    weighted, weight_cases_ok = weighted_verdict(weighted_registry, weighted_cases) if opt.include_weighted else (None, {})
    expected_weighted = ('legacy-initiator' if opt.expect == 'baseline' else 'pair-random') if opt.include_weighted else None
    weighted_matched = weighted == expected_weighted and (opt.include_weighted or (not weighted_registry and not weighted_cases))
    private_witness = desktop.read_text(encoding='utf-8', errors='replace')
    outcomes = result.get('outcomes', {})
    optional = optional_verdicts(outcomes) if opt.include_outcomes else {}
    outcomes_valid = (set(outcomes) == set(OUTCOMES) and all(optional.values())) if opt.include_outcomes else not outcomes
    placement_cases = result.get('placementCases', {})
    placement = placement_verdict(placement_cases, expected_placement) if opt.include_placement else {}
    placement_matched = all(placement.values()) if opt.include_placement else not placement_cases
    valid = (rc == 0 and 'private child desktop:' in private_witness and not result.get('error')
             and control_passed and outcomes_valid and weighted_matched and placement_matched)
    passed = (valid and generic_fixed and (not opt.include_join_rejection or join == 'preserved')
              and expected_placement in (None, 'relative'))
    reproduced = valid and generic_old and artifacts['resourcefulbees-port.jar'] == BASELINE_SHA256
    matched = valid and (generic_fixed if opt.expect == 'pass' else reproduced) and join_matched
    receipt = {'forge': forge['id'], 'jvm_exit': rc, 'expected': opt.expect, 'passed': passed,
               'generic_api_aligned': generic_fixed, 'natural_control_passed': control_passed,
               'optional_outcomes_enabled': opt.include_outcomes, 'optional_outcomes_passed': optional,
               'join_rejection_enabled': opt.include_join_rejection, 'expected_join_rejection': expected_join,
               'join_rejection_result': join, 'join_rejection_matched': join_matched,
               'weighted_enabled': opt.include_weighted, 'expected_weighted': expected_weighted,
               'weighted_result': weighted, 'weighted_matched': weighted_matched, 'weighted_cases_passed': weight_cases_ok,
               'placement_enabled': opt.include_placement, 'expected_placement': expected_placement,
               'placement_matched': placement_matched, 'placement_cases_passed': placement,
               'custom_fixture_sha256': fixtures,
               'baseline_defect_reproduced': reproduced, 'matches_expected': matched,
               'artifact_sha256': artifacts, 'result': result,
               'result_sha256': sha(result_path, 'sha256') if result_path.is_file() else None,
               'client_log_sha256': sha(log, 'sha256') if log.is_file() else None,
               'client_log': str(log), 'desktop': str(desktop)}
    write_json(scratch / 'verified-results.json', receipt)
    for label, row in result.get('createChild', {}).items():
        print(f"{label}: {row['result']}")
    print(f"canMateWith: {result.get('canMateWith')}; stock natural Wither birth: {control_passed}")
    for id, valid_outcome in optional.items():
        row = outcomes.get(id, {})
        print(f"{id}: {'PASS' if valid_outcome else 'FAIL'}; rolls={row.get('worldDraws')}, "
              f"spawned={row.get('spawned')}, stat={row.get('statDelta')}, XP={row.get('xpOrbs')}")
    if opt.include_join_rejection:
        row = reject or {}
        print(f"join rejection: {join}, expected {expected_join}; attempts={row.get('joinAttempts')}, "
              f"spawned={row.get('spawned')}, stat={row.get('statDelta')}, XP={row.get('xpOrbs')}, "
              f"birth hearts={row.get('initiatorHearts')}/{row.get('partnerHearts')}")
    if opt.include_weighted:
        for label, ok in weight_cases_ok.items():
            row = weighted_cases.get(label, {})
            print(f"{label}: {'PASS' if ok else 'FAIL'}; proposed={row.get('proposed')}, "
                  f"spawned={row.get('spawned')}, stat={row.get('statDelta')}, XP={row.get('xpOrbs')}")
        print(f'weight donor: {weighted}, expected {expected_weighted}')
    for label, ok in placement.items():
        data = placement_cases.get(label, {}).get('placement') or {}
        print(f"{label}: {'MATCH' if ok else 'MISMATCH'}; join={data.get('join')}")
    verdict = ('FAIL' if not matched else 'BASELINE DEFECT' if opt.expect == 'baseline' else
               'KNOWN PLACEMENT DEFECT' if expected_placement == 'absolute' else 'PASS' if passed else 'KNOWN JOIN DEFECT')
    print(f'{verdict} (JVM {rc}, expected {opt.expect}): {scratch / "verified-results.json"}')
    return 0 if matched else 1


if __name__ == '__main__':
    sys.exit(main())
