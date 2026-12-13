"""Compare automatic block-pollination clocks using the live installed Forge and donor goals."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha


THRESHOLDS = {'open': 400, 'resolve': 200, 'blocked': 400}
COMMON = ('minUpdateGap', 'maxUpdateGap', 'awarded', 'flowerRetained', 'resolveSeen',
          'searchAtStart', 'searchAtStop', 'cooldownAtStop')
BLOCKED = ('updates', 'dwell', 'clearedAt', 'stoppedAt', 'hitWall')


def validate(cases):
    require(set(cases) == THRESHOLDS.keys(), 'Missing live pollination clock cases')
    for name, visit in cases.items():
        require(visit['stoppedAt'] > 0 and visit['threshold'] == THRESHOLDS[name] and visit['updates'] > 0,
                f'Invalid completed clock case {name}')
    return cases


def differences(cases, reference):
    result = {}
    for name, actual in cases.items():
        expected = reference[name]
        fields = COMMON + (BLOCKED if name == 'blocked' else ())
        result[name] = [key for key in fields if actual[key] != expected[key]]
        if name != 'blocked':
            # Independent ambient RNG and entity-ID phase need not pick the same hover offsets or final 20% roll.
            threshold = THRESHOLDS[name]
            if not (actual['dwell'] > threshold and 0 < actual['firstDwellAt'] <= actual['thresholdAt'] < actual['stoppedAt']
                    and actual['thresholdAt'] - actual['firstDwellAt'] >= 2 * threshold
                    and (actual['stoppedAt'] - actual['thresholdAt']) % 2 == 0):
                result[name].append('dwell-or-next-selection-boundary')
    return result


def read_forge(path, reference):
    receipt = json.loads(path.read_text(encoding='utf-8'))
    write, reopen = (receipt['phases'][p] for p in ('write', 'reopen'))
    data = write['result']
    require(receipt['passed'] and receipt['pollination_clocks'] and data['pollinationClocks']
            and all(p['child_exit_confirmed'] and p['jvm_exit'] == 0 and p['result']['integratedServerStopped'] for p in (write, reopen))
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected a completed and disposable Forge run')
    cases = validate(data['pollinationClockResults'])
    return dict(port_commit=receipt['port_commit'], ffd=receipt['ffd_version'], forge=receipt['forge'],
                jar_sha256=receipt['artifact_sha256']['resourcefulbees-port.jar'],
                probe_sha256=receipt['artifact_sha256']['rb-natural-offspring-persistence-probe.jar'],
                receipt_sha256=sha(path), cases=cases, differences=differences(cases, reference))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--forge', type=Path, required=True, action='append')
    parser.add_argument('--verify-commit')
    args = parser.parse_args()
    lines, provenance = run_navigation_reference('PollinationClockReference.java', args.donor_root, args.annotations,
                                                 args.java, args.bundle, args.scratch)
    require(len(lines) == 1, 'Expected a single GameTest result')
    reference = validate(json.loads(lines[0]))
    require(not any(differences(reference, reference).values()) and all(v['minUpdateGap'] == v['maxUpdateGap'] == 2
            for v in reference.values()), f'Reference did not observe consecutive alternate-tick updates: {reference}')
    require(all(reference[name]['awarded'] and reference[name]['flowerRetained'] for name in ('open', 'resolve'))
            and reference['resolve']['resolveSeen'] and not reference['open']['resolveSeen'], 'Reference did not exercise both dwell thresholds')
    blocked = reference['blocked']
    require((blocked['updates'], blocked['clearedAt'], blocked['stoppedAt'], blocked['dwell'], blocked['awarded'],
             blocked['flowerRetained']) == (601, 1201, 1203, 0, False, False), f'Reference did not witness a blocked timeout: {blocked}')
    report = dict(schema=1, scope='Natural automatic block pollination in two live game loops. The 26.3 donor goal and navigator '
                  'are unchanged; the Resolve predicate and completion callback use narrow adapters, not the full NeoForge mod.',
                  reference_26_3=provenance, reference_cases=reference, forge=[read_forge(path, reference) for path in args.forge])
    if args.verify_commit:
        candidates = [row for row in report['forge'] if row['port_commit'] == args.verify_commit]
        require(len(candidates) == 2 and {row['ffd'] for row in candidates} == {'1.7.0', '1.7.1'}
                and len({(row['jar_sha256'], row['probe_sha256']) for row in candidates}) == 1,
                'Expected identical candidate and probe packages with both FFD versions')
        require(any(row not in candidates and 'minUpdateGap' in row['differences']['blocked'] for row in report['forge']),
                'Missing a differing baseline')
        report['verification'] = dict(commit=args.verify_commit, passed=not any(
            any(row['differences'].values()) for row in candidates))
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, ensure_ascii=False)
        out.write('\n')
    print('26.3 stop ticks: ' + str({name: row['stoppedAt'] for name, row in reference.items()}))
    for row in report['forge']:
        print(f"{row['port_commit'][:7]} FFD {row['ffd']}: {row['differences']}")
    print(f'Recorded pollination clocks: {args.report}')
    return int(not report.get('verification', {}).get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
