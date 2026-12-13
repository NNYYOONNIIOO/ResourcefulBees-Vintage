"""Observe natural first flower selection through both live AI selectors."""

import argparse
from hashlib import sha256
import json
from pathlib import Path

from flight_navigation_inputs import HERE, REPO, run_navigation_reference
from flight_reference_runtime import require, sha
from manual_mode_regressions import matched_block_and_hive_regressions


PREFIX = 'POLLINATION_START '
FIELDS = ('age', 'cooldown', 'rolls', 'flower', 'running', 'updates')
MODES = {'default', 'manual'}
SCENARIOS = {
    # initial age, ID parity, initial cooldown, initial address
    'young_even': (0, 0, 0, 'none'),
    'young_even_retry': (0, 0, 0, 'none'),
    'mature_even': (18, 0, 6, 'none'),
    'mature_odd': (18, 1, 6, 'none'),
    'cached_valid_even': (18, 0, 6, 'candidate'),
    'stale_even': (18, 0, 0, 'stale'),
    'stale_odd': (18, 1, 0, 'stale'),
    'empty_even': (18, 0, 6, 'none'),
    'entity_even': (18, 0, 6, 'none'),
    'entity_odd': (18, 1, 6, 'none'),
}


def validate(cases):
    require(cases.keys() == SCENARIOS.keys(), 'Unexpected natural flower-start cases')
    for name, (start, parity, cooldown, flower) in SCENARIOS.items():
        trial = cases[name]
        frames = trial['frames']
        require(trial['id'] % 2 == parity and len(frames) == 20, f'{name}: wrong ID phase or missing world ticks')
        require(frames[0] == [start, cooldown, 0, flower, False, 0], f'{name}: wrong initial state')
        require(all(len(frame) == len(FIELDS) and frame[0] == start + index and frame[1] >= 0
                    and frame[3] in ('none', 'stale', 'candidate')
                    for index, frame in enumerate(frames)), f'{name}: malformed tick samples')
        require(all(new[2] - old[2] in (0, 1) for old, new in zip(frames, frames[1:])), f'{name}: repeated eligibility roll')
    return cases


def summary(trial):
    frames = trial['frames']
    pairs = list(zip(frames, frames[1:]))
    return dict(entity_id=trial['id'], frame_count=len(frames), frame_sha256=sha256(json.dumps(frames).encode()).hexdigest(),
                initial=frames[0], roll_ticks=[n[0] for o, n in pairs if n[2] != o[2]],
                updates=[n[0] for o, n in pairs if n[-1] != o[-1]],
                transitions=[n for o, n in pairs if n[3:5] != o[3:5] or n[1] > o[1]])


def compare(cases, reference):
    result = {}
    for name, trial in cases.items():
        actual = trial['frames']
        expected = reference[name]['frames']
        bad = [[a[0], [key for key, left, right in zip(FIELDS, a, e) if left != right]]
               for a, e in zip(actual, expected) if a != e]
        if bad:
            result[name] = dict(differing_frames=len(bad), first_age=bad[0][0], first_fields=bad[0][1],
                                expected=expected[bad[0][0] - expected[0][0]], actual=actual[bad[0][0] - actual[0][0]])
    return result


def forge(path, expected_sha, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    mode = receipt['phase']
    require(mode in MODES and receipt['passed'] and receipt['pollination_start'] and receipt['jvm_exit'] == 0
            and receipt['child_exit_confirmed'] and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt' and receipt['artifacts']['port'] == expected_sha,
            f'{path}: expected a completed isolated run on the specified port JAR')
    rows = [s.removeprefix(PREFIX) for s in receipt['checks'] if s.startswith(PREFIX)]
    require(len(rows) == 1, f'{path}: missing emitted post-tick samples')
    cases = validate(json.loads(rows[0]))
    return dict(ffd=receipt['ffd_version'], ffd_file=receipt['ffd_curse_file'], mode=mode, artifacts=receipt['artifacts'],
                receipt_sha256=sha(path), cases={name: summary(t) for name, t in cases.items()},
                differences=compare(cases, reference[mode]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch'):
        parser.add_argument('--' + name, type=Path)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--reference', type=Path, help='reuse a reference-only report from this program')
    parser.add_argument('--forge', type=Path, action='append', default=[])
    parser.add_argument('--regression', type=Path, action='append', default=[], help='exact-candidate regular Forge suite receipt')
    parser.add_argument('--expected-port-sha256')
    parser.add_argument('--require-match', action='store_true')
    args = parser.parse_args()
    with_reference = (args.donor_root, args.annotations, args.java, args.bundle, args.scratch)
    require(bool(args.reference) != any(with_reference), 'Supply a reference-only report or all runner inputs')
    if args.reference:
        previous = json.loads(args.reference.read_text(encoding='utf-8'))
        reference, provenance = previous['reference_frames'], previous['reference_26_3']
        sources = (HERE / 'PollinationStartReference.java', HERE / 'pollination/ResourcefulBee.java',
                   REPO / 'src/manualModeSmoke/shared/com/teamresourceful/resourcefulbees/smoke/pollination/PollinationStartTrace.java')
        require(all(provenance['probe_sha256'][source.name] == sha(source) for source in sources),
                'Reference witness has changed')
    else:
        require(all(with_reference), 'Missing reference runner inputs')
        lines, provenance = run_navigation_reference('PollinationStartReference.java', *with_reference)
        require(len(lines) == 1, 'Expected one live 26.3 result')
        reference = json.loads(lines[0])
    require(reference.keys() == MODES, 'Both reference modes are required')
    for mode in MODES:
        validate(reference[mode])
        for name, trial in reference[mode].items():
            for tick in summary(trial)['roll_ticks']:
                require(tick <= 1 or (tick + trial['id']) % 2 == 0, f'{mode}/{name}: roll was not on a donor full AI tick')
        require(all(any(frame[4] and frame[3] == 'stale' for frame in reference[mode][name]['frames'])
                    and any(not frame[4] and frame[3] == 'none' and frame[1] >= 199 for frame in reference[mode][name]['frames'])
                    for name in ('stale_even', 'stale_odd')), f'{mode}: no natural stale-address start and clear')
    report = dict(schema=1, columns=FIELDS, scope='Actual selector and living world ticks; isolated registered pollination goal, '
                  'controlled start rolls, no terrain/hover/sound parity claim.', reference_26_3=provenance,
                  reference={mode: {name: summary(t) for name, t in cases.items()} for mode, cases in reference.items()})
    if args.forge:
        require(bool(args.expected_port_sha256), 'Pin the port JAR SHA-256 when comparing Forge runs')
        report['forge'] = [forge(path, args.expected_port_sha256, reference) for path in args.forge]
        require({(r['mode'], r['ffd']) for r in report['forge']} == {(m, v) for m in MODES for v in ('1.7.0', '1.7.1')}
                and len(report['forge']) == 4 and len({r['artifacts']['probe'] for r in report['forge']}) == 1,
                'Expected the same fixture in both modes and both pinned FFD versions')
        report['passed'] = not any(r['differences'] for r in report['forge'])
        if args.regression:
            report['block_and_hive_regressions'] = matched_block_and_hive_regressions(report['forge'], args.regression)
        if args.require_match:
            require(report['passed'], f'Natural flower-start mismatches: {[r["differences"] for r in report["forge"]]}')
    else:
        require(not (args.require_match or args.regression), 'Provide Forge observations to assert parity or regressions')
        report['reference_frames'] = reference
    with args.report.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    print(f"Wrote {args.report}; " + ('all Forge frames match' if report.get('passed') else 'observations recorded'))


if __name__ == '__main__':
    main()
