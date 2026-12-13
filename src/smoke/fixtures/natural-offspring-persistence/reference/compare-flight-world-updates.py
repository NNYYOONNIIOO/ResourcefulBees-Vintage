"""Compare tracked bee block-update receipts with the pinned 26.3 GameTest in the shared slot."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import ANNOTATIONS_SHA256, HERE, PINNED_SOURCES, REPO
from flight_reference_runtime import BUNDLE, INNER, require, run_reference, sha

FIELDS = ('active', 'delayed', 'replaced')
EXPECTED = {
    'idle': (False, False, False), 'far': (True, False, False), 'same_shape': (True, False, False),
    'finished': (False, False, False), 'center_only': (True, False, True), 'corner_only': (True, False, False),
    'immediate': (True, False, True), 'queued': (True, True, False), 'still_queued_20': (True, True, False),
    'update_before_tick_21': (True, True, False), 'recomputed_21': (True, False, True),
    'no_repeat_42': (True, False, False), 'removed_hazard_42': (True, False, True),
}
NATIVE = {**EXPECTED, 'center_only': (True, False, False), 'corner_only': (True, False, True)}
# The native navigator can follow/shortcut different nodes; only assert its known dispatch and clock controls.
del NATIVE['removed_hazard_42']
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'


def reference(args):
    donor = args.donor_root.resolve(strict=True)
    scratch = args.scratch.resolve(strict=True)
    require(not scratch.is_relative_to(REPO) and not REPO.is_relative_to(scratch), 'Use the external shared runtime slot')
    pins = {name: sha(donor / name) for name in PINNED_SOURCES}
    require(pins == PINNED_SOURCES, 'Expected the pinned navigation source inputs')
    require(sha(args.annotations) == ANNOTATIONS_SHA256, 'Expected pinned JetBrains annotations')
    program = HERE / 'FlightWorldUpdateReference.java'
    shared = HERE.parent / 'java/com/teamresourceful/resourcefulbees/smoke/offspringpersistence/FlightWorldUpdateScenarios.java'
    support = (shared, HERE / 'FlightTravelReference.java', HERE / 'FlightNavigationReference.java', HERE / 'LevelUtils.java')
    sources = tuple(donor / name for name in pins if '/pathfinding/' in name)
    lines, log_hash = run_reference(args.bundle.resolve(strict=True), args.java.resolve(strict=True), program, '', scratch,
                                    extra_sources=(*support, *sources), extra_jars=(args.annotations.resolve(strict=True),))
    frames = {}
    for line in lines:
        name, active, delayed, replaced, route = line.split('\t')
        require(name not in frames, f'Duplicate donor frame {name}')
        flags = tuple({'true': True, 'false': False}[part] for part in (active, delayed, replaced))
        frames[name] = {**dict(zip(FIELDS, flags)), 'route': route}
    return frames, {'bundle_sha256': BUNDLE, 'inner_sha256': INNER, 'donor_sha256': pins,
                    'probe_sha256': {path.name: sha(path) for path in (program, *support)}, 'log_sha256': log_hash}


def verify(samples, expected, label):
    require(samples.keys() == EXPECTED.keys(), f'{label}: missing or extra checkpoints')
    issues = []
    for name, flags in expected.items():
        if tuple(samples[name][key] for key in FIELDS) != flags:
            issues.append(f'{label}/{name}: path activity, pending flag or replacement disagrees')
    if label == 'ffd':
        return issues

    clear = samples['immediate']['route']
    detour = samples['recomputed_21']['route']
    if ('4,0,0' not in clear.split(';') or '4,0,0' in detour.split(';') or not all(
            nodes.split(';')[-1] == '8,0,0' for nodes in (clear, detour))):
        issues.append(f'{label}: the actual installed route did not avoid the exposed node and reach the original target')
    for name in ('queued', 'still_queued_20', 'update_before_tick_21', 'removed_hazard_42'):
        if samples[name]['route'] != clear:
            issues.append(f'{label}/{name}: expected the unchanged or restored clear route')
    if samples['no_repeat_42']['route'] != detour:
        issues.append(f'{label}/no_repeat_42: expected the installed detour to remain')
    return issues


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('forge', 'donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    require(not args.report.exists(), 'Choose a new report filename')
    receipt = json.loads(args.forge.read_text(encoding='utf-8'))
    phase = receipt['phases']['write']
    jars = receipt['artifact_sha256']
    require(receipt['passed'] and receipt['flight_clocks'] and receipt['ffd_curse_file'] == 9983436
            and receipt['ffd_version'] == '1.7.1' and jars['farmers-future-delight-9983436.jar'] == FFD_SHA
            and phase['child_exit_confirmed'] and phase['jvm_exit'] == 0 and phase['result']['integratedServerStopped'],
            'Expected the completed pinned FFD 1.7.1 release run')
    forge = phase['result']['flightWorldUpdateResults']
    require(forge.keys() == {'rb', 'ffd'} and all(rows.keys() == EXPECTED.keys() for rows in forge.values()),
            'Missing resourceful or native world-update results; see docs/FLIGHT_WORLD_UPDATES.md')
    modern, provenance = reference(args)
    issues = verify(modern, EXPECTED, '26.3') + verify(forge['rb'], EXPECTED, 'rb') + verify(forge['ffd'], NATIVE, 'ffd')
    report = {'schema': 1, 'passed': not issues, 'failures': issues, 'reference_26_3': provenance, 'donor': modern,
              'forge': {'receipt_sha256': sha(args.forge), 'port_commit': receipt['port_commit'],
                        'artifact_sha256': jars, 'samples': forge},
              'identical_rb_routes': {name: modern[name]['route'] == forge['rb'][name]['route'] for name in EXPECTED}}
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2)
        out.write('\n')
    print(f"{'PASS' if not issues else 'FAIL'}: {args.report}")
    for issue in issues:
        print(issue)
    return 1 if issues else 0


if __name__ == '__main__':
    raise SystemExit(main())
