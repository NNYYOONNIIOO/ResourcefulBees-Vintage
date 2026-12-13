"""Compare two batched Forge receipts against fixed 26.3 witnesses, on FFD 1.7.1 only."""

import argparse
import json
from pathlib import Path
import re
import runpy

from flight_navigation_inputs import HERE
from flight_reference_runtime import BUNDLE, INNER, require, sha

MODES = ('default', 'manual')
EVIDENCE = HERE.parent / 'evidence'
FFD = runpy.run_path(str(HERE.parent.parent / 'honey-boating/stage-release.py'))


def module(name):
    return runpy.run_path(str(HERE / f'compare-{name}.py'))


def load(path):
    return json.loads(path.read_text(encoding='utf-8'))


def reference(path, key):
    data = load(path)
    pin = data['reference_26_3']
    require((pin['version'], pin['bundle_sha256'], pin['inner_sha256']) == ('2.0.1-alpha.1', BUNDLE, INNER),
            f'{path}: wrong 26.3 reference')
    return data[key]


def matching_fields(got, expected, fields):
    return {case: mismatch for case, row in got.items()
            if (mismatch := [k for k in fields if row.get(k) != expected[case].get(k)])}


def read_visited(checks, prefix):
    return [json.loads(row.removeprefix(prefix)) for row in checks if row.startswith(prefix)]


def journey(checks):
    labels = {'retarget': 'world-ticked active block visit stops when the Dipper replaces its order',
              'nectar': 'world-ticked replacement visit earns nectar at the ordered block',
              'entry': 'world-ticked bee carries nectar into the Dipper-assigned RB nest'}
    ticks = {}
    for key, label in labels.items():
        seen = [m for row in checks if (m := re.fullmatch(re.escape(label) + r' \(tick (\d+)\)', row))]
        require(len(seen) <= 1, f'duplicate journey {key}')
        ticks[key] = int(seen[0][1]) if seen else None
    order = [tick for tick in ticks.values() if tick is not None]
    require(order == sorted(set(order)), 'out-of-order journey events')
    return dict(ticks=ticks, complete=all(t is not None for t in ticks.values()),
                native_discovery='native FFD autonomous block flower scan remains functional' in checks,
                native_dipper='native FFD Dipper flower order remains functional' in checks)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('default', 'manual', 'replay-reference', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--port-sha256', required=True)
    args = parser.parse_args()
    sections = {'entity-flower': 'entity-flower-dual-ffd', 'block-retarget': 'block-retarget-scheduled',
                'pollination-start': 'pollination-start-dual-ffd', 'wander-selection': 'wander-selection-dual-ffd',
                'wander-arrival': 'wander-arrival-radius-dual-ffd', 'pollination-replay': None}
    modules = {name: module(name) for name in sections}
    refs = {name: args.replay_reference if stem is None else EVIDENCE / (stem + '.json') for name, stem in sections.items()}
    controls = {name: reference(path, 'cases' if sections[name] is None else 'reference') for name, path in refs.items()}
    modules['pollination-replay']['validate_reference'](load(args.replay_reference)['reference_26_3'])
    report = dict(schema=1, ffd=FFD['FFD_VERSION'], ffd_curse_file=FFD['FFD_FILE_ID'],
                  port_sha256=args.port_sha256, reference_sha256={k: sha(v) for k, v in refs.items()}, modes={})
    probe_hash = None
    for mode in MODES:
        path, expected_status = getattr(args, mode), f'Forge loaded FFD {FFD["FFD_VERSION"]} from pinned file {FFD["FFD_FILE_ID"]}'
        receipt = load(path)
        artifacts, checks = receipt['artifacts'], receipt['checks']
        require(receipt['phase'] == mode and receipt['natural_batch'] and receipt['ffd_version'] == FFD['FFD_VERSION']
                and receipt['ffd_curse_file'] == FFD['FFD_FILE_ID'] and artifacts['ffd'] == FFD['FFD_SHA256']
                and artifacts['port'] == args.port_sha256 and expected_status in checks
                and receipt['child_exit_confirmed'] and receipt['jvm_exit'] == 0 and receipt['no_eula_or_server_properties']
                and receipt['runtime']['policy'] == 'discard_after_receipt', f'{path}: not a confirmed run on this build')
        require(probe_hash is None or artifacts['probe'] == probe_hash, 'mixed smoke probe builds')
        probe_hash = artifacts['probe']
        result = dict(receipt_sha256=sha(path), result=receipt['result'], passed=receipt['passed'], comparisons={},
                      missing=[], journey=journey(checks))
        report['modes'][mode] = result
        for name, m in modules.items():
            if mode == 'manual' and name.startswith('wander-'):
                continue
            rows = read_visited(checks, m['PREFIX'])
            if not rows:
                result['missing'].append(name)
                continue
            expected = controls[name]
            if name == 'block-retarget':
                got = m['traces'](rows, (mode,))
                differences = {}
                for case, frames in got.items():
                    for row, ref in zip(frames, expected[case]):
                        fields = m['FIELDS'] + (('pathRetained',) if case.endswith('-early') and row['offset'] in (0, 3) else ())
                        if mismatch := [k for k in fields if row[k] != ref[k]]:
                            differences[f'{case}@{row["offset"]}'] = mismatch
            elif name.startswith('wander-'):
                differences = matching_fields(m['index'](rows), expected, m.get('FIELDS', ('started', 'requests', 'nextRandom')))
            else:
                require(len(rows) == 1, f'{mode}: duplicate {name} samples')
                got = m['validate'](rows[0])
                if name == 'pollination-start':
                    differences = matching_fields({k: m['summary'](trial) for k, trial in got.items()},
                                                  expected[mode], ('frame_sha256',))
                elif name == 'pollination-replay':
                    expected = m['validate'](expected[mode])
                    differences = {}
                    for k, trial in got.items():
                        comparison = m['differences'](expected[k], trial)
                        if comparison['first'] or len(set(comparison['last_ticks'])) != 1:
                            differences[k] = dict(comparison, reference=m['summarize'](expected[k]), forge=m['summarize'](trial))
                else:
                    require(rows[0]['mode'] == mode, 'mixed entity flower modes')
                    differences = matching_fields(got, expected[mode], m['FIELDS'])
            result['comparisons'][name] = differences
    report['probe_sha256'] = probe_hash
    report['passed'] = all(r['passed'] and not r['missing'] and not any(r['comparisons'].values())
                           for r in report['modes'].values())
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')
    for mode, row in report['modes'].items():
        print(f'{mode}: {row["result"]}; comparisons with differences: '
              f'{[k for k, v in row["comparisons"].items() if v]}; missing: {row["missing"]}')
    return int(not report['passed'])


if __name__ == '__main__':
    raise SystemExit(main())
