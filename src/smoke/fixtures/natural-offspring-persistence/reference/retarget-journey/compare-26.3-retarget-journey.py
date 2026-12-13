"""Compare a default Forge trace with the pinned 26.3 anchor24 capture without Java."""

import argparse
import json
from math import dist
from pathlib import Path
import runpy
import sys

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
REFERENCE = runpy.run_path(str(HERE / 'run-26.3-retarget-journey.py'))
KINEMATICS = ('pos', 'motion', 'onGround', 'verticalCollision', 'horizontalCollision', 'noGravity')
OPENING_TICKS = 24


def opening_clock_witness(entity_id, captures):
    ages = range(1, OPENING_TICKS + 1)
    policies = {'forge3': [age for age in ages if (age - 1) % 3 == 0],
                'donor': [age for age in ages if age <= 1 or (age + entity_id) % 2 == 0]}
    observed = {}
    for name, frames in captures.items():
        opening = [row for row in frames if row['phase'] != 'order' and row['tick'] <= OPENING_TICKS]
        starts = [row['tick'] for previous, row in zip(opening, opening[1:])
                  if previous['moveGoal'] != 'BeeWanderGoal' and row['moveGoal'] == 'BeeWanderGoal']
        # New MOVE owners are observed; failed eligibility callbacks are not in the receipt.
        observed[name] = {'moveOwnershipStarts': starts,
                          'compatibleClocks': [clock for clock, expected in policies.items()
                                               if starts and all(age in expected for age in starts)]}
    return {'ageWindow': [1, OPENING_TICKS], 'expectedEligibleAges': policies, 'observed': observed}


def opening_conditions(frames):
    opening = [row for row in frames if row['phase'] != 'order' and row['tick'] <= OPENING_TICKS]
    init = opening[0]
    return {'frames': len(opening), 'cooldowns': [row['cooldown'] for row in opening],
            'flowerStable': all(row['flower'] == init['flower'] for row in opening),
            'homeStable': all(row['home'] == init['home'] for row in opening),
            'visitingTicks': [row['tick'] for row in opening if row['visiting']],
            'nectarTicks': [row['tick'] for row in opening if row['nectar']],
            'dwellTicks': [row['tick'] for row in opening if row['dwell'] > 0],
            'activeRouteTicks': [row['tick'] for row in opening if row['pathLength'] is not None and not row['pathDone']],
            'atWindowEnd': {key: opening[-1][key] for key in ('tick', *KINEMATICS, 'moveGoal', 'pathTarget')}}


def trace_agreement(forge, upstream):
    ref = {(row['tick'], row['phase']): row for row in upstream}
    pairs = [(port, ref[label]) for port in forge if (label := (port['tick'], port['phase'])) in ref]

    def max_distance(key):
        port, witness = max(pairs, key=lambda pair: dist(pair[0][key], pair[1][key]))
        return {'tick': port['tick'], 'phase': port['phase'], 'distance': dist(port[key], witness[key])}

    def active_path(row):
        if row['pathLength'] is not None and not row['pathDone']:
            return [row[key] for key in ('pathTarget', 'pathIndex', 'pathLength')]
        return None  # A null path and a retained completed path are both inactive.

    return {'pairedFrames': len(pairs), 'forgeOnlyFrames': len(forge) - len(pairs),
            'referenceOnlyFrames': len(upstream) - len(pairs),
            'maxPositionDistance': max_distance('pos'), 'maxMotionDistance': max_distance('motion'),
            'activePathMismatchCount': sum(active_path(port) != active_path(witness) for port, witness in pairs),
            'moveGoalMismatchCount': sum(REFERENCE['differs']('moveGoal', port['moveGoal'], witness['moveGoal'])
                                         for port, witness in pairs),
            'statusMismatchCounts': {key: sum(port[key] != witness[key] for port, witness in pairs)
                                     for key in REFERENCE['GROUPS']['status']}}


def opening_kinematics(forge, upstream, first_order):
    def opening(frames):
        return [row for row in frames if row['phase'] != 'order' and row['tick'] <= first_order]

    for port, ref in zip(opening(forge), opening(upstream), strict=True):
        changes = {key: {'forge': port[key], 'reference': ref[key]} for key in KINEMATICS
                   if REFERENCE['differs'](key, port[key], ref[key])}
        if changes:
            tick = port['tick']
            return {'matchedThroughTick': tick - 1 if tick else None, 'firstDifference': {'tick': tick, 'fields': changes}}
    return {'matchedThroughTick': first_order, 'firstDifference': None}


def landmarks(frames, summary):
    ticks = [row for row in frames if row['phase'] == 'tick']
    order = next(row for row in frames if row['phase'] == 'order')
    first = REFERENCE['first']
    start = frames[0]
    after = [row for row in ticks if row['tick'] > order['tick']]
    cooldown = first(after, lambda row: row['cooldown'] > 0 and not row['visiting'])
    second = first(after, lambda row: row['visiting'])
    final = ticks[-1]
    visit = [row for row in ticks if second['tick'] <= row['tick'] <= summary['secondStoppedTick']]
    min_y = min(ticks, key=lambda row: row['pos'][1])
    pre_order_wander = [row for row in ticks if row['tick'] < order['tick'] and row['moveGoal'] == 'BeeWanderGoal']
    early_route = first(pre_order_wander, lambda row: row['pathLength'] is not None and not row['pathDone'])
    checks = {
        'firstVerticalMotionDown': first(ticks, lambda row: row['motion'][1] < 0),
        'firstGroundContact': first(ticks, lambda row: row['onGround'] and row['verticalCollision']),
        'firstPositionChange': first(ticks, lambda row: REFERENCE['differs']('pos', row['pos'], start['pos'])),
        'firstWander': first(ticks, lambda row: row['moveGoal'] == 'BeeWanderGoal'),
        'firstWanderWithPath': first(ticks, lambda row: row['moveGoal'] == 'BeeWanderGoal' and row['pathTarget'] is not None),
        'retarget': order,
        'cooldownFirst': cooldown,
        'firstWanderAfterRetarget': first(after, lambda row: cooldown['tick'] <= row['tick'] < second['tick']
                                        and row['moveGoal'] == 'BeeWanderGoal'),
        'cooldownZero': first(after, lambda row: row['tick'] > cooldown['tick'] and row['cooldown'] == 0),
        'secondVisit': second,
        'firstDwell': first(visit, lambda row: row['dwell'] > 0),
        'firstDwell401': first(visit, lambda row: row['dwell'] >= 401),
        'addressCleared': first(visit, lambda row: row['flower'] is None),
        'secondStopped': first(visit, lambda row: not row['visiting']),
        'nectar': first(visit, lambda row: row['nectar']),
    }
    keys = ('tick', 'pos', 'motion', 'onGround', 'verticalCollision', 'noGravity', 'flower', 'cooldown',
            'dwell', 'elapsed', 'moveGoal', 'pathTarget', 'pathLength')
    opening_wander = {
        'firstMoveOwnershipTick': pre_order_wander[0]['tick'] if pre_order_wander else None,
        'moveOwnershipWithNoActivePathTicks': [row['tick'] for row in pre_order_wander
                                               if row['pathLength'] is None or row['pathDone']],
        'firstActiveRoute': None if early_route is None else {
            key: early_route[key] for key in ('tick', 'pos', 'pathTarget', 'pathLength')},
    }
    return {'frames': len(frames), 'finalTick': final['tick'], 'outcome': summary['outcome'], 'openingWander': opening_wander,
            'openingConditions': opening_conditions(frames),
            'minY': {'y': min_y['pos'][1], 'firstTick': min_y['tick']}, 'peakDwell': max(row['dwell'] for row in visit),
            'events': {name: None if row is None else {key: row[key] for key in keys} for name, row in checks.items()}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True, help='External shared validation root')
    parser.add_argument('--forge', type=Path, required=True)
    parser.add_argument('--previous-forge', type=Path, help='Add an earlier Forge build from the same two-case fixture')
    parser.add_argument('--expect-port-sha256', help='Require the candidate Forge port JAR fingerprint')
    parser.add_argument('--reference', type=Path, help='Existing full 26.3 receipt under the validation root')
    parser.add_argument('--allow-legacy-marker', action='store_true', help='Accept only the documented old-marker failure')
    parser.add_argument('--receipt-name', required=True)
    args = parser.parse_args()

    require, sha = (REFERENCE[key] for key in ('require', 'sha'))
    validation = args.validation_root.resolve(strict=True)
    output = REFERENCE['receipt_path'](validation, args.receipt_name)
    ref_path = args.reference or validation / 'receipts/natural-retarget-26.3-anchor24-rerun.json'
    forge_path, ref_path = (path.resolve(strict=True) for path in (args.forge, ref_path))
    reference = json.loads(ref_path.read_text(encoding='utf-8-sig'))
    require(reference['passed'] is True and reference['seed'] == REFERENCE['SEED']
            and reference['schema'] == 'rb-natural-retarget-journey-reference-v1'
            and reference['pins']['bundle'] == REFERENCE['BUNDLE'] and reference['pins']['inner'] == REFERENCE['INNER']
            and reference['gameSession']['privateGameTest'] is True, 'Expected a completed pinned 26.3 GameTest receipt')
    forge, metadata = REFERENCE['read_forge'](forge_path, allow_legacy_marker=args.allow_legacy_marker)
    require(args.expect_port_sha256 is None or metadata['artifacts']['port'] == args.expect_port_sha256.lower(),
            'Unexpected candidate Forge port SHA-256')
    ids = REFERENCE['IDS']
    require(reference['cases'].keys() == ids.keys(), 'Expected both reference anchor24 cases')
    report = {'schema': 'rb-natural-retarget-journey-comparison-v1', 'evidence': reference['evidence'],
              'forge': metadata, 'reference': str(ref_path), 'referenceSha256': sha(ref_path),
              'alignment': {'seed': REFERENCE['SEED'], 'cooldown': 24, 'ids': ids,
                            'openingYaw': 'The reference calls snapTo with yaw=0. Forge retains constructor yaw.',
                            'openingNoGravity': 'Native state on both sides. See unmatchedOpeningSignals.',
                            'worldTime': 'Paired on relative entity tick and phase; excluded absolute game time.'},
              'cases': {}}
    previous = None
    if args.previous_forge:
        previous, previous_metadata = REFERENCE['read_forge'](args.previous_forge.resolve(strict=True),
                                                              allow_legacy_marker=args.allow_legacy_marker)
        report['previousForge'] = previous_metadata
    for name, entity_id in ids.items():
        upstream = reference['cases'][name]['frames']
        require(upstream[0]['id'] == entity_id and upstream[0]['cooldown'] == 24, f'Unexpected reference anchor: {name}')
        summary = REFERENCE['summarize'](upstream, require)
        require(summary == reference['cases'][name]['summary'], f'Reference summary does not match frames: {name}')
        port_summary = metadata['validatedCaseSummaries'][name]
        case = REFERENCE['compare_dense'](forge[name], upstream, require)
        case['forgeMilestones'] = landmarks(forge[name], port_summary)
        case['referenceMilestones'] = landmarks(upstream, {'secondStoppedTick': summary['secondStopped']['tick'],
                                                            'outcome': summary['outcome']})
        first_order = min(port_summary['firstOrderTick'], summary['retargeted']['tick'])
        case['openingKinematics'] = opening_kinematics(forge[name], upstream, first_order)
        captures = {'forge': forge[name], 'reference': upstream}
        case['traceAgreement'] = trace_agreement(forge[name], upstream)
        if previous is not None:
            captures['previousForge'] = previous[name]
            prior_summary = previous_metadata['validatedCaseSummaries'][name]
            prior = REFERENCE['compare_dense'](previous[name], upstream, require)
            case['previousForge'] = {'unmatchedOpeningSignals': prior['unmatchedOpeningSignals'],
                                     'firstCommonFrameDifference': prior['firstCommonFrameDifference'],
                                     'milestones': landmarks(previous[name], prior_summary),
                                     'traceAgreement': trace_agreement(previous[name], upstream)}
        case['openingClockWitness'] = opening_clock_witness(entity_id, captures)
        report['cases'][name] = case

    output.parent.mkdir(exist_ok=True)
    with output.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(report, stream, indent=2, allow_nan=False)
        stream.write('\n')
    print(output)
    for name, case in report['cases'].items():
        port, upstream = case['forgeMilestones'], case['referenceMilestones']
        print(f"{name}: first post-spawn difference {case['firstCommonFrameDifference']}; "
              f"opening kinematics match through tick {case['openingKinematics']['matchedThroughTick']}; "
              f"Forge {port['outcome']} ({port['events']['secondStopped']['tick']}), "
              f"reference {upstream['outcome']} ({upstream['events']['secondStopped']['tick']})")


if __name__ == '__main__':
    main()
