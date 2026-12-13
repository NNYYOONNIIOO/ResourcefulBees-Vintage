"""Compare live Forge stair sweeps with the fixed Minecraft 26.3 block-shape reference."""

import argparse
import json
import math
from pathlib import Path

from flight_reference_runtime import INNER, require, run_reference, sha

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[4]
BASELINE_JAR = '31e1c3b002d1a4a8517d962a3594105de4f45e92a7f33b4739ea0dafc61463f6'
BASELINE = 'd0fe3f9d84094e2a689dc6d311d1aee51ef2e9fa'
FFD = 'farmers-future-delight-9963505.jar'
PROBE = 'rb-natural-offspring-persistence-probe.jar'
PORT = 'resourcefulbees-port.jar'
NATIVE = 'ffd_native'
FLOOR = {(x, -1, z, x + 1, 0, z + 1) for x in range(2) for z in range(2)}
SLAB = (1, 0, 0, 2, .5, 1)
SCENES = {
    'landing_slab': (False, (.66, .27, .5), (.64, -.43, 0), (SLAB,)),
    'landing_too_high': (False, (.66, .45, .5), (.64, -.55, 0), ((1, 0, 0, 2, .9375, 1),)),
    'grounded_slab': (True, (.66, 0, .5), (.64, 0, 0), (SLAB,)),
    'low_ceiling': (True, (.66, 0, .5), (.64, -.08, 0), (SLAB, (0, .5, 0, 1, 1, 1))),
    'multiple_heights': (True, (.66, 0, .66), (.64, -.08, .38), ((1, 0, 0, 2, .0625, 1), (1, 0, 1, 2, .5, 2))),
    'above_limit': (True, (.66, 0, .5), (.64, -.08, 0), ((1, 0, 0, 2, 1, 1),)),
    'airborne_no_retry': (False, (.66, .12, .5), (.64, 0, 0), (SLAB,)),
    'grounded_z_first': (True, (.70, 0, .70), (.22, -.08, .31), ((1, 0, 1, 2, 1, 2),)),
    NATIVE: (False, (.66, .45, .5), (.64, -.55, 0), ((1, 0, 0, 2, .9375, 1),)),
}
EXPECTED_DIFFERENCES = {'landing_too_high', 'grounded_z_first', 'multiple_heights'}


def close(a, b):
    return len(a) == len(b) and all(math.isclose(x, y, rel_tol=0, abs_tol=2e-7) for x, y in zip(a, b))


def read_rows(receipt):
    phases = receipt['phases']
    require(receipt['passed'] and receipt['flight_steps'] and receipt['ffd_curse_file'] == 9963505
            and set(phases) == {'write', 'reopen'}
            and all(p['jvm_exit'] == 0 and p['result']['passed'] and p['result']['integratedServerStopped']
                    for p in phases.values()), 'Expected a complete Forge 1.7.0 run with --flight-steps')
    rows = phases['write']['result']['flightStepResults']
    require(set(rows) == set(SCENES), 'Missing step evidence')
    for name, (grounded, start, motion, obstacles) in SCENES.items():
        row = rows[name]
        require(row['species'] == ('farmers_future_delight:bee' if name == NATIVE else 'resourcefulbees:wither_bee')
                and row['groundedBefore'] is grounded and close(start, row['start']) and close(motion, row['input'])
                and set(map(tuple, row['blocks'])) == FLOOR.union(obstacles)
                and (row['tickBefore'], row['tickAfter']) == (3, 4), f'{name}: invalid setup or timing')
        box = row['box']
        require(close((box[3] - box[0], box[4] - box[1], box[5] - box[2]), (.35, .30, .35))
                and math.isclose(row['legacyStepHeight'], .6, rel_tol=0, abs_tol=2e-7), f'{name}: incorrect dimensions or step')
        require(close(row['endBox'], [a + d for a, d in zip(box, travel(row) * 2)])
                and row['collided'] == (row['horizontal'] or row['vertical']), f'{name}: inconsistent position, box or flags')
    return rows


def travel(row):
    return [a - b for a, b in zip(row['end'], row['start'])]


def measured(row):
    return {'delta': travel(row), 'end_box': row['endBox'], 'velocity': row['velocity'],
            'horizontal': row['horizontal'], 'vertical': row['vertical'], 'on_ground': row['groundedAfter']}


def reference(bundle, java, rows, scratch):
    tsv = ''.join('\t'.join(map(str, (name, str(row['groundedBefore']).lower(), *row['box'], *row['input'],
                  *(c for box in row['blocks'] for c in box)))) + '\n'
                  for name, row in rows.items() if name != NATIVE)
    lines, log_hash = run_reference(bundle, java, HERE / 'FlightStepReference.java', tsv, scratch)
    result = {}
    for line in lines:
        name, x, y, z, h, v, grounded, vx, vy, vz, max_step, selected, tried = line.split('\t')
        d = list(map(float, (x, y, z)))
        result[name] = {'delta': d, 'end_box': [a + b for a, b in zip(rows[name]['box'], d * 2)],
                        'horizontal': h == 'true', 'vertical': v == 'true', 'on_ground': grounded == 'true',
                        'velocity_at_move_end': list(map(float, (vx, vy, vz))), 'max_step': float(max_step),
                        'selected_height': float(selected) if selected != 'none' else None,
                        'tried_heights': [float(height) for height in tried.split(',')] if tried else []}
    require(set(result) == set(rows) - {NATIVE} and all(r['max_step'] == .6 for r in result.values()), 'Incomplete 26.3 output')
    return result, log_hash


def aligned(forge, reference, grounded_before):
    # Forge observations are after FFD/1.12.2 travel applies its native drag. The fixed
    # block fixtures have standard 0.6 ground friction. This is not an assertion about
    # travel or AI on arbitrary terrain; it checks that contacts update carried velocity.
    drag = .546000063419342 if grounded_before else .9100000262260437
    expected = [reference['velocity_at_move_end'][i] * drag if i != 1 else reference['velocity_at_move_end'][i]
                for i in range(3)]
    return (all(close(forge[key], reference[key]) for key in ('delta', 'end_box'))
            and all(forge[key] == reference[key] for key in ('horizontal', 'vertical', 'on_ground'))
            and close(forge['velocity'], expected))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('before', 'java', 'bundle', 'scratch'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--after', type=Path, help='candidate receipt; omit to report baseline differences only')
    parser.add_argument('--report', type=Path, help='write the comparison here instead of inside --scratch')
    args = parser.parse_args()
    old = json.loads(args.before.read_text(encoding='utf-8'))
    require(old['port_commit'] == BASELINE and old['artifact_sha256'][PORT] == BASELINE_JAR,
            'Expected the pinned pre-step Forge build')
    before = read_rows(old)
    scratch = args.scratch.resolve()
    require(not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch), 'Use an external scratch directory')
    scratch.mkdir(exist_ok=True)
    modern, log_hash = reference(args.bundle.resolve(strict=True), args.java.resolve(strict=True), before, scratch)
    prior = {name: measured(row) for name, row in before.items()}
    differences = {name for name, row in modern.items() if not aligned(prior[name], row, before[name]['groundedBefore'])}
    if not args.after:
        print(json.dumps({'baseline_differences': sorted(differences), 'reference': modern}, indent=2))
        return
    require(differences == EXPECTED_DIFFERENCES, f'Unexpected baseline differences: {differences}')
    new = json.loads(args.after.read_text(encoding='utf-8'))
    require(new['artifact_sha256'][PORT] != BASELINE_JAR
            and all(old['artifact_sha256'][a] == new['artifact_sha256'][a] for a in (FFD, PROBE)),
            'Candidate must use the same fixed FFD and SRG probe')
    after = read_rows(new)
    cases = {}
    for name, row in after.items():
        require(all(close(row[k], before[name][k]) for k in ('box', 'start', 'input')), f'{name}: unequal A/B inputs')
        final = measured(row)
        if name == NATIVE:
            require(prior[name] == final, 'Native FFD must retain exact position, flags and velocity')
        else:
            require(aligned(final, modern[name], row['groundedBefore']), f'{name}: still differs from 26.3: {final}')
        cases[name] = {'requested': row['input'], 'grounded_before': row['groundedBefore'],
                       'before': prior[name], 'after': final, 'reference_26_3': modern.get(name),
                       'corrected': name in differences, 'forge_ticks': [row['tickBefore'], row['tickAfter']]}
    result = {'passed': True, 'cases': cases, 'baseline': old['port_commit'], 'candidate': new['port_commit'],
              'minecraft_sha256': INNER, 'reference_log_sha256': log_hash, 'probe_sha256': old['artifact_sha256'][PROBE],
              'ffd_sha256': old['artifact_sha256'][FFD], 'port_sha256': {'before': BASELINE_JAR, 'after': new['artifact_sha256'][PORT]},
              'receipts_sha256': {'before': sha(args.before), 'after': sha(args.after)},
              'jvm_exit': {label: {phase: row['jvm_exit'] for phase, row in data['phases'].items()}
                           for label, data in (('before', old), ('after', new))}}
    output = args.report or scratch / 'flight-step-comparison.json'
    with output.open('x', encoding='utf-8') as dest:
        json.dump(result, dest, indent=2)
        dest.write('\n')
    print(f'PASS: {len(cases)} Forge scenes, {len(differences)} corrected: {output}')


if __name__ == '__main__':
    main()
