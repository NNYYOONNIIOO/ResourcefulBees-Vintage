"""Compare the same live SRG Forge corner probe against the pinned Minecraft 26.3 sweep."""

import argparse
import json
import math
from pathlib import Path
from flight_reference_runtime import INNER, require, run_reference, sha

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[4]
BASELINE = 'feaa138303597910d0382c0884c98833658042fc'
BASELINE_JAR = 'bb9341573aaef083291004f1c56016da9c2183c8eb717d103a808efdb0f51d52'
PROBE = 'rb-natural-offspring-persistence-probe.jar'
SCENES = {
    # Each row fixes the starting point, requested velocity, and obstacle top relative to the arena.
    'z_positive': ((.70, 0, .70), (.22, 0, .31), 1),
    'z_negative': ((2.30, 0, 2.30), (-.22, 0, -.31), 1),
    'x_dominant': ((.70, 0, .70), (.31, 0, .22), 1),
    'tie': ((.70, 0, .70), (.25, 0, .25), 1),
    'slab_side': ((.70, .29, .70), (.22, .04, .31), .5),
    'slab_over': ((.70, .42, .70), (.22, .11, .31), .5),
    'ffd_native': ((.70, 0, .70), (.22, 0, .31), 1),
}
EXPECTED_DIFFERENCES = {'z_positive', 'z_negative', 'slab_side'}


def close(a, b):
    return len(a) == len(b) and all(math.isclose(x, y, rel_tol=0, abs_tol=2e-7) for x, y in zip(a, b))


def read_rows(data):
    phases = data['phases']
    require(data['passed'] and data['flight_corners'] and set(phases) == {'write', 'reopen'}
            and all(p['jvm_exit'] == 0 and p['result']['passed'] and p['result']['integratedServerStopped']
                    for p in phases.values()), 'Expected a complete two-JVM run with --flight-corners')
    rows = phases['write']['result']['flightCornerResults']
    require(set(rows) == set(SCENES), 'Missing corner evidence')
    for name, (start, motion, top) in SCENES.items():
        row = rows[name]
        require(row['species'] == ('farmers_future_delight:bee' if name == 'ffd_native' else 'resourcefulbees:wither_bee')
                and close(start, row['start']) and close(motion, row['input'])
                and close((1, 0, 1, 2, top, 2), row['obstacle'])
                and (row['tickBefore'], row['tickAfter']) == (3, 4)
                and not row['onGround'] and not row['collidedVertically'], f'{name}: invalid setup or timing')
        box = row['box']
        require(close((box[3] - box[0], box[4] - box[1], box[5] - box[2]), (.35, .30, .35)),
                f'{name}: expected juvenile dimensions')
        delta = tuple(a - b for a, b in zip(row['end'], row['start']))
        horizontal_hits = [not close((delta[i],), (motion[i],)) for i in (0, 2)]
        require(row['collidedHorizontally'] == any(horizontal_hits), f'{name}: expected native collision flag')
        require(all(not hit or abs(row['velocity'][i]) <= 2e-7 for i, hit in zip((0, 2), horizontal_hits)),
                f'{name}: velocity was not cleared on the blocked axis')
    return rows


def reference(bundle, java, rows, scratch):
    tsv = ''.join('\t'.join(map(str, (name, *row['box'], *row['obstacle'], *row['input']))) + '\n'
                  for name, row in rows.items())
    lines, log_hash = run_reference(bundle, java, HERE / 'AirCornerReference.java', tsv, scratch)
    return {row[0]: [float(n) for n in row[1:]] for row in (line.split('\t') for line in lines)}, log_hash


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('before', 'after', 'java', 'bundle', 'scratch'):
        parser.add_argument('--' + arg, type=Path, required=True)
    parser.add_argument('--report', type=Path, help='write the comparison here instead of inside --scratch')
    args = parser.parse_args()
    old_path, new_path = args.before.resolve(strict=True), args.after.resolve(strict=True)
    old, new = (json.loads(p.read_text(encoding='utf-8')) for p in (old_path, new_path))
    require(old['port_commit'] == BASELINE and old['artifact_sha256']['resourcefulbees-port.jar'] == BASELINE_JAR
            and new['artifact_sha256']['resourcefulbees-port.jar'] != BASELINE_JAR
            and old['ffd_curse_file'] == new['ffd_curse_file'] == 9963505
            and old['artifact_sha256'][PROBE] == new['artifact_sha256'][PROBE],
            'Expected the pinned legacy release and an updated release with the same probe and FFD')
    before, after = read_rows(old), read_rows(new)
    scratch = args.scratch.resolve()
    require(not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch), 'Use an external scratch directory')
    scratch.mkdir(exist_ok=True)
    modern, log_sha = reference(args.bundle.resolve(strict=True), args.java.resolve(strict=True), before, scratch)
    require(set(modern) == set(before), 'Missing 26.3 rows')
    comparison, differences = {}, set()
    for name in SCENES:
        a, b = before[name], after[name]
        require(all(close(a[k], b[k]) for k in ('start', 'box', 'obstacle', 'input')), f'{name}: unequal inputs')
        prior, fixed = ([e - s for e, s in zip(row['end'], row['start'])] for row in (a, b))
        changed = not close(prior, fixed)
        if changed:
            differences.add(name)
        if name == 'ffd_native':
            require(not changed and close(a['velocity'], b['velocity']) and a['collidedHorizontally'],
                    'Native FFD flight must retain its legacy collision order and velocity')
        else:
            require(close(fixed, modern[name]) and (close(prior, modern[name]) != changed),
                    f'{name}: unexpected 26.3 comparison')
        comparison[name] = {'requested': a['input'], 'before': prior, 'after': fixed,
                            'reference_26_3': modern[name] if name != 'ffd_native' else None,
                            'changed': changed, 'forge_ticks': [a['tickBefore'], a['tickAfter']]}
    require(differences == EXPECTED_DIFFERENCES, f'Unexpected changed cases: {differences}')
    result = {'passed': True, 'cases': comparison, 'baseline': old['port_commit'], 'candidate': new['port_commit'],
              'minecraft_sha256': INNER, 'reference_log_sha256': log_sha, 'probe_sha256': old['artifact_sha256'][PROBE],
              'receipts_sha256': {'before': sha(old_path), 'after': sha(new_path)},
              'jvm_exit': {label: {phase: row['jvm_exit'] for phase, row in data['phases'].items()}
                           for label, data in (('before', old), ('after', new))}}
    receipt = args.report or scratch / 'comparison.json'
    with receipt.open('x', encoding='utf-8') as dest:
        json.dump(result, dest, indent=2)
        dest.write('\n')
    print(f'PASS: {len(SCENES)} Forge scenes, {len(differences)} corrected, {receipt}', flush=True)


if __name__ == '__main__':
    main()
