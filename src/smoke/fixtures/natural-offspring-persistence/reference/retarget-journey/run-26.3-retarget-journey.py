"""One shared-slot, pinned Minecraft 26.3 default coal-bee retarget witness."""

import argparse
from datetime import datetime, timedelta, timezone
import json
from math import dist
from pathlib import Path
import re
import runpy
import subprocess
import sys

sys.dont_write_bytecode = True
TOOLS = Path(__file__).resolve().parent
REFS = TOOLS.parent
REPO = REFS.parents[4]
sys.path.insert(0, str(REFS))
from flight_reference_runtime import BUNDLE, INNER, require, run_reference, sha
from runtime_slot import receipt_directory
PHASES = ('initial', 'tick', 'order')
WINDOW = 1749
SEED = 109
PREFIX = 'RETARGET_JOURNEY '
IDS = {'even_id': 100000, 'odd_id': 100001}
COMPLETION = 'RETARGET_JOURNEY_COMPLETE'
LEGACY_COMPLETION = 'RETARGET_JOURNEY COMPLETE'
LEGACY_ERROR = 'ValueError: Matched journey did not reach its completion sentinel'
FIXTURE_INPUTS = ('id', 'age', 'cooldown', 'pos', 'motion', 'pitch', 'onGround', 'flower', 'home', 'nectar', 'visiting')
OPENING_SIGNALS = ('yaw', 'headYaw', 'noGravity', 'verticalCollision', 'horizontalCollision')
CLIENT_TIMEZONE = timezone(timedelta(hours=8), 'Asia/Shanghai')


def now():
    return datetime.now(CLIENT_TIMEZONE).isoformat(timespec='milliseconds')


def first(rows, predicate):
    return next((row for row in rows if predicate(row)), None)


def reduced(row):
    if row is None:
        return None
    keys = ('tick', 'phase', 'pos', 'motion', 'yaw', 'pitch', 'noGravity', 'verticalCollision', 'flower',
            'cooldown', 'dwell', 'elapsed', 'pathTarget', 'pathIndex', 'pathLength', 'moveGoal')
    return {key: row[key] for key in keys if key in row}


def summarize(rows, require):
    require(rows, 'No reference frames for case')
    initial = rows[0]
    ticks = [row for row in rows if row['phase'] == 'tick']
    orders = [row for row in rows if row['phase'] == 'order']
    require(initial['phase'] == 'initial' and len(orders) == 1, 'Expected one live assignment replacement')
    require([row['tick'] for row in ticks] == list(range(1, len(ticks) + 1)), 'Dropped/duplicated reference frames')
    require(all(row['age'] == row['tick'] and row['id'] == initial['id'] and row['home'] == initial['home']
                and row['worldTick'] == initial['worldTick'] + row['tick'] for row in rows),
            'Reference entity, home or world tick continuity was lost')
    order = orders[0]
    before = first(ticks, lambda row: row['visiting'])
    require(before is not None and before['tick'] == order['tick'] and not before['nectar'] and not order['visiting']
            and before['flower'] == initial['flower'] and order['flower'] == [969, 65, 29]
            and before['pos'] == order['pos'] and before['motion'] == order['motion'], 'Invalid first visit/retarget sequence')
    retry = [row for row in ticks if row['tick'] > order['tick']]
    stopped = first(retry, lambda row: not row['visiting'] and row['cooldown'] > 0)
    second = first(retry, lambda row: row['visiting'])
    require(stopped is not None and stopped['cooldown'] == 199 and second is not None
            and stopped['tick'] < second['tick'] and second['flower'] == order['flower'], 'Expected real cooldown and replacement visit')
    idle = [row for row in retry if stopped['tick'] <= row['tick'] < second['tick']]
    # The first visit is stopped externally only by the order. The second runs unassisted to its own outcome.
    replacement = [row for row in retry if row['tick'] >= second['tick']]
    end = first(replacement, lambda row: not row['visiting'])
    visit = [row for row in replacement if end is None or row['tick'] <= end['tick']]
    dwell = first(visit, lambda row: row['dwell'] > 0)
    clear = first(visit, lambda row: row['flower'] is None)
    nectar = first(visit, lambda row: row['nectar'])
    require((nectar is None and len(ticks) == WINDOW) or nectar == ticks[-1], 'Reference stopped short of outcome/window')
    require(end is not None and (clear is not None or nectar is not None), 'Replacement did not reach a terminal outcome')
    require(idle and any(row['moveGoal'] == 'BeeWanderGoal' for row in idle), 'No native donor wander during cooldown')
    return {key: reduced(row) for key, row in {
        'firstMoved': first(ticks, lambda row: dist(row['pos'], initial['pos']) > 1e-8),
        'firstVerticalCollision': first(ticks, lambda row: row['verticalCollision']),
        'firstWander': first(ticks, lambda row: row['moveGoal'] == 'BeeWanderGoal'),
        'firstVisit': before, 'retargeted': order, 'cooldownFirst': stopped,
        'firstPostOrderWander': first(idle, lambda row: row['moveGoal'] == 'BeeWanderGoal'),
        'cooldownZero': first(retry, lambda row: row['tick'] > stopped['tick'] and row['cooldown'] == 0),
        'secondVisit': second, 'firstDwell': dwell,
        'firstDwellOver400': first(visit, lambda row: row['dwell'] > 400), 'addressCleared': clear,
        'secondStopped': end, 'nectar': nectar,
    }.items()} | {
        'id': initial['id'], 'initialCooldown': initial['cooldown'], 'startTick': initial['worldTick'],
        'peakDwell': max(row['dwell'] for row in visit), 'finalTick': ticks[-1]['tick'],
        'outcome': 'nectar_at_replacement' if nectar else 'cleared_then_stopped',
    }


def read_forge(path, *, allow_legacy_marker=False):
    result = json.loads(path.read_text(encoding='utf-8-sig'))
    rows, mode = result['checks'], result['retarget_journey']
    runner = runpy.run_path(str(REPO / 'src/manualModeSmoke/forge/run.py'))
    require(str(result['ffd_curse_file']) == '9983436' and result['ffd_version'] == '1.7.1'
            and result['artifacts']['ffd'] == runner['SETUP']['FFD_SHA256']
            and 'Forge loaded FFD 1.7.1 from pinned file 9983436' in rows,
            'Expected the pinned FFD 1.7.1 / 9983436 load')
    require(result['phase'] == 'default' and result['child_exit_confirmed'] is True and result['jvm_exit'] == 0
            and result['result'] == 'PASS RB112 MANUAL MODE DEFAULT' and 'unseeded Forge config loaded false' in rows,
            'Expected the default in-game pass and a confirmed clean JVM exit')
    require(mode['seed'] == SEED and mode['initialCooldown'] == 24 and mode['ids'] == IDS, 'Expected both anchor24 inputs')
    marker = COMPLETION
    if result['passed'] is True:
        require(rows.count(marker) == 1 and LEGACY_COMPLETION not in rows, 'Expected exactly one current journey marker')
    else:
        marker = LEGACY_COMPLETION
        require(allow_legacy_marker and result['passed'] is False and result.get('error') == LEGACY_ERROR
                and rows.count(marker) == 1 and COMPLETION not in rows,
                'Receipt did not pass; only the documented legacy-marker mismatch may be accepted explicitly')
    # The old marker shares the frame prefix. Reuse the live runner's continuity
    # checks after normalizing just that row in memory.
    normalized = [COMPLETION if row == marker else row for row in rows]
    summaries = runner['read_retarget_journeys'](normalized)
    frames = {name: [] for name in IDS}
    for row in normalized:
        if row.startswith(PREFIX):
            frame = json.loads(row[len(PREFIX):])
            frames[frame['case']].append(frame)
    for sequence in frames.values():
        validate_dense(sequence, require)
    return frames, {'receipt': str(path), 'receiptSha256': sha(path), 'artifacts': result['artifacts'],
                    'ffdFile': 9983436, 'profile': 'default', 'seed': SEED, 'receiptPassed': result['passed'],
                    'inGameResult': result['result'], 'jvmExit': result['jvm_exit'], 'marker': marker,
                    'receiptError': result.get('error'), 'legacyMarkerNormalizedInMemory': marker == LEGACY_COMPLETION,
                    'validatedCaseSummaries': summaries}


GROUPS = {
    'status': ('visiting', 'nectar', 'cooldown', 'flower', 'home', 'dwell', 'elapsed'),
    'flight': ('pos', 'motion', 'yaw', 'pitch', 'headYaw', 'onGround', 'verticalCollision', 'horizontalCollision', 'noGravity'),
    'navigation': ('pathTarget', 'pathIndex', 'pathLength', 'pathDone'),
    'scheduler': ('moveGoal',),
}


def differs(key, left, right):
    if key in {'pos', 'motion'}:
        return dist(left, right) > 1e-6
    if key == 'moveGoal':
        return ('ModBeePollinateGoal' if left == 'BeePollinationGoal' else left) != right
    if key in {'yaw', 'pitch', 'headYaw'}:
        return abs((left - right + 180) % 360 - 180) > 1e-4
    return left != right


def validate_dense(dense, require):
    require(dense and dense[0]['phase'] == 'initial' and dense[0]['tick'] == 0, 'Missing opening frame')
    expected = {'tick', 'phase', 'id', 'age', 'worldTick'} | {field for fields in GROUPS.values() for field in fields}
    require(all(expected <= row.keys() and row['phase'] in PHASES and type(row['tick']) is int for row in dense),
            'Incomplete or invalid journey frame')
    require(all(row['id'] == dense[0]['id'] and row['age'] == row['tick']
                and row['worldTick'] == dense[0]['worldTick'] + row['tick'] for row in dense),
            'Journey entity or tick continuity was lost')
    pairs = [(row['tick'], row['phase']) for row in dense]
    require(pairs == sorted(set(pairs), key=lambda pair: (pair[0], PHASES.index(pair[1])))
            and sum(phase == 'initial' for _, phase in pairs) == 1, 'Duplicated or out-of-order journey frames')
    ticks = [tick for tick, phase in pairs if phase == 'tick']
    require(ticks == list(range(1, len(ticks) + 1)), 'Dropped journey entity observations')
    order_ticks = [tick for tick, phase in pairs if phase == 'order']
    require(len(order_ticks) == 1 and order_ticks[0] in ticks, 'Missing live replacement frame')


def compare_dense(dense, reference, require):
    validate_dense(dense, require)
    validate_dense(reference, require)
    opening = {key: {'forge': dense[0][key], 'reference': reference[0][key]} for key in FIXTURE_INPUTS
               if dense[0][key] != reference[0][key]}
    require(not opening, f'Fixture inputs differ; not a behavior comparison: {opening}')
    spawn = {key: {'forge': dense[0][key], 'reference': reference[0][key]} for key in OPENING_SIGNALS
             if differs(key, dense[0][key], reference[0][key])}
    # A different starting yaw or gravity flag cannot be a new post-spawn difference.
    signals = {field: None for fields in GROUPS.values() for field in fields if field not in spawn}
    refs = {(row['tick'], row['phase']): row for row in reference}
    groups = {key: None for key in GROUPS}
    first_common = first_unpaired = None
    for port in dense[1:]:
        label = (port['tick'], port['phase'])
        witness = refs.get(label)
        if witness is None:
            if first_unpaired is None:
                first_unpaired = {'tick': label[0], 'phase': label[1]}
            continue
        for group, fields in GROUPS.items():
            mismatches = {field: {'forge': port[field], 'reference': witness[field]}
                          for field in fields if field in signals and differs(field, port[field], witness[field])}
            if mismatches:
                for field, values in mismatches.items():
                    if signals[field] is None:
                        signals[field] = {'tick': label[0], 'phase': label[1], **values}
                detail = {'tick': label[0], 'phase': label[1]}
                if groups[group] is None:
                    groups[group] = {**detail, 'fields': mismatches}
                if first_common is None:
                    first_common = {**detail, 'fields': dict(mismatches)}
                elif (first_common['tick'], first_common['phase']) == label:
                    first_common['fields'].update(mismatches)
    forge_keys = {(row['tick'], row['phase']) for row in dense}
    reference_only = first(reference, lambda row: (row['tick'], row['phase']) not in forge_keys)
    return {'matchedFixtureInputs': {key: dense[0][key] for key in FIXTURE_INPUTS}, 'unmatchedOpeningSignals': spawn,
            'firstCommonFrameDifference': first_common, 'byGroup': groups, 'firstPerSignal': signals,
            'firstForgeOnly': first_unpaired,
            'firstReferenceOnly': None if reference_only is None else {key: reference_only[key] for key in ('tick', 'phase')}}


def receipt_path(validation, name):
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*\.json', name), 'Expected a direct JSON receipt name')
    scratch = (validation / 'run').resolve(strict=True)
    require(scratch == validation / 'run', 'Use the shared run directory under --validation-root')
    directory = receipt_directory(scratch, validation / 'receipts')
    output = directory / name
    require(not output.exists() and not output.is_symlink(), f'Refusing to overwrite {output}')
    return output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True, help='External shared validation root')
    parser.add_argument('--donor', type=Path, required=True)
    parser.add_argument('--annotations', type=Path, required=True)
    parser.add_argument('--java', type=Path, required=True)
    parser.add_argument('--receipt-name', required=True)
    parser.add_argument('--forge-trace', type=Path, help='Default FFD 1.7.1 receipt with dense RETARGET_JOURNEY frames')
    parser.add_argument('--forge-case', choices=tuple(IDS), help='Select one case from a two-case Forge receipt')
    parser.add_argument('--allow-legacy-marker', action='store_true', help='Accept only the documented old-marker failure')
    parser.add_argument('--cooldown', type=int, default=24, help='Unmatched sensitivity anchor, ignored with --forge-trace')
    parser.add_argument('--align-initial-no-gravity', action='store_true', help='Add a diagnostic case, requires dense noGravity')
    args = parser.parse_args()

    from flight_navigation_inputs import (JAVA_ROOT, PINNED_SOURCES, POLLINATION_SOURCES, WANDER_SOURCES,
                                          WANDER_ACCESS, DIPPER_SOURCES, ANNOTATIONS_SHA256)

    validation = args.validation_root.resolve(strict=True)
    output = receipt_path(validation, args.receipt_name)
    require(20 <= args.cooldown <= 60, 'Cooldown must be in [20, 60]')
    java = args.java.resolve(strict=True)
    annotations = args.annotations.resolve(strict=True)
    donor = args.donor.resolve(strict=True)
    bundle = (validation / 'inputs/minecraft-server-26.3.jar').resolve(strict=True)
    pins = PINNED_SOURCES | POLLINATION_SOURCES | DIPPER_SOURCES | WANDER_ACCESS | WANDER_SOURCES | {
        JAVA_ROOT + 'registries/RegistryHandler.java': 'c0e141c6464e76f12e692531abecbc36d4cc627083f6b565e3fdfeb977084cf2',
        JAVA_ROOT + 'entities/entity/CustomBeeEntity.java': '310014066aaad92511de49811c8c05a9bd6b74809b5f2a10572588713465ef4a',
    }
    require({name: sha(donor / name) for name in pins} == pins, 'Donor source pins differ')
    require(sha(annotations) == ANNOTATIONS_SHA256, 'Expected pinned JetBrains annotations 26.1.0')
    source_names = [name for name in pins if '/pathfinding/' in name or '/entities/goals/' in name or name in WANDER_SOURCES]
    support = [REFS / name for name in ('FlightTravelReference.java', 'FlightNavigationReference.java', 'LevelUtils.java',
               'wander/UtilityClassException.java', 'pollination/BeeConfig.java', 'pollination/GeneralConfig.java',
               'pollination/BeeEntityAccessor.java', 'pollination/BeeInvoker.java')]
    program = TOOLS / 'RetargetJourneyReference.java'
    adapter = TOOLS / 'ResourcefulBee.java'
    preparer = TOOLS / 'JourneyReferenceAccess.java'
    if args.forge_trace is None:
        require(not args.align_initial_no_gravity and args.forge_case is None and not args.allow_legacy_marker,
                'Forge case selection/alignment needs --forge-trace')
        dense, source = [], None
        cases = [(name, entity_id, args.cooldown, 'native') for name, entity_id in IDS.items()]
        init_source = 'Reference sensitivity anchor; legacy batch-02 did not record the initial cooldown or ID.'
    else:
        require(args.forge_case is not None, '--forge-trace requires --forge-case')
        forge_cases, source = read_forge(args.forge_trace.resolve(strict=True), allow_legacy_marker=args.allow_legacy_marker)
        dense = forge_cases[args.forge_case]
        init = dense[0]
        require(init['tick'] == init['age'] == 0 and init['pos'] == [969.5, 66, 26.5] and init['motion'] == [0, 0, 0]
                and init['flower'] == [971, 65, 26] and init['home'] == [965, 65, 28] and init['pitch'] == 0
                and init['onGround'] is False, 'This runner models the fresh original Forge arena only')
        require(20 <= init['cooldown'] <= 60, 'Dense initial Forge cooldown is outside the expected constructor range')
        cases = [('matched_id_and_cooldown', init['id'], init['cooldown'], 'native')]
        if args.align_initial_no_gravity:
            require(type(init.get('noGravity')) is bool, 'Dense initial frame needs a boolean noGravity')
            cases.append(('diagnostic_initial_gravity_alignment', init['id'], init['cooldown'], str(init['noGravity']).lower()))
        init_source = 'Forge dense initial ID and cooldown; reference world time is its own actual server clock.'

    tsv = ''.join('\t'.join(map(str, case)) + '\n' for case in cases)
    output.parent.mkdir(exist_ok=True)
    sources = (Path(__file__).resolve(), program, adapter, preparer, *support,
               REFS / 'flight_reference_runtime.py', REFS / 'flight_navigation_inputs.py')
    receipt = {'schema': 'rb-natural-retarget-journey-reference-v1', 'evidence': 'vanilla 26.3 with unchanged donor goals and a scope-limited adapter',
               'parallelGames': False, 'seed': SEED, 'horizon': WINDOW, 'initialStateSource': init_source, 'inputs': cases,
               'pins': {'bundle': BUNDLE, 'inner': INNER, 'annotations': ANNOTATIONS_SHA256, 'donor': pins,
                        'compiledDonorPaths': source_names, 'source': {p.relative_to(REPO).as_posix(): sha(p) for p in sources}},
               'validationStartedAt': now()}
    print(f"Starting shared-slot Minecraft 26.3 witness at {receipt['validationStartedAt']}", flush=True)
    exc = None
    try:
        lines, log_hash = run_reference(bundle, java, program, tsv, validation / 'run',
                                        extra_sources=(*support, adapter, *(donor / name for name in source_names)),
                                        extra_jars=(annotations,), prepare_classes=preparer)
        receipt['logSha256'] = log_hash
        rows = [json.loads(line) for line in lines]
        require(rows, 'Empty reference GameTest receipt')
        receipt['gameSession'] = rows.pop()
        require(receipt['gameSession']['event'] == 'session' and receipt['gameSession']['privateGameTest'] is True,
                'Expected a completed private GameTest session')
        receipt['cases'] = {}
        for name, *_ in cases:
            selected = [r for r in rows if r['case'] == name]
            item = receipt['cases'][name] = {'frames': selected}
            item['summary'] = summarize(selected, require)
            if dense:
                item['matchedForgeComparison'] = compare_dense(dense, selected, require)
        if source is not None:
            receipt['forgeDenseSource'] = source
        receipt['passed'] = True
    except FileExistsError:
        # Never write an attempted-game receipt for an occupied slot; never interact with its contents.
        raise
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
        receipt.update(passed=False, error=str(error))
        exc = error
    receipt['validationEndedAt'] = now()
    with output.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(receipt, stream, ensure_ascii=False, allow_nan=False, separators=(',', ':'))
        stream.write('\n')
    print(f"Shared-slot witness finished at {receipt['validationEndedAt']}: {output}", flush=True)
    if exc is not None:
        raise SystemExit(str(exc))


if __name__ == '__main__':
    main()
