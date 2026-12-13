"""Reproduce the water arithmetic offline and optionally compare the released Forge and 26.3 traces."""

import argparse
import json
import math
from pathlib import Path
import re
import runpy
import struct
import sys
from zipfile import BadZipFile, ZipFile

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import BUNDLE, INNER, require, sha

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parents[1] / 'honey-boating/stage-release.py'))
CASES = ('submerged', 'float_impulse', 'swim_input', 'weak_input', 'shallow_float', 'surface_contact',
         'surface_air', 'breach', 'lip_clear', 'lip_cap')
STEPS = 6
VECTOR_FIELDS = ('before', 'incoming', 'after', 'velocity')
BOOLEAN_FIELDS = ('wet', 'floatEligible', 'wetAfter', 'horizontalCollision', 'verticalCollision', 'ground')
COMPARE_FIELDS = ('before', 'wet', 'floatEligible', 'incoming', 'jumpDelta', 'after', 'velocity', *BOOLEAN_FIELDS[2:])
FRAME_FIELDS = (*COMPARE_FIELDS, 'sourceDepth', 'nativeDepth')
FRAME_KEYS = frozenset(FRAME_FIELDS)
POSITION_TOLERANCE = 1e-6
MOTION_TOLERANCE = 1e-7
INPUT_ERRORS = (OSError, ValueError, TypeError, KeyError, OverflowError, BadZipFile)


def float32(value):
    return struct.unpack('>f', struct.pack('>f', value))[0]


DRAG = float32(0.8)
SURFACE = float32(8 / 9)
LIP_KICK = float32(0.3)


def modern_y(before, clipped, gravity):
    damped = clipped * DRAG
    if not gravity:
        return damped
    falling = damped - gravity / 16
    return -0.003 if before <= 0 and abs(damped - 0.005) >= 0.003 and abs(falling) < 0.003 else falling


def legacy_y(clipped, gravity):
    return clipped * DRAG - (0.02 if gravity else 0)


def legacy_source_contact(feet):
    """The stock Forge Material.WATER scan for a centered 0.6-high bee and top source cell."""
    bounds = sorted((feet + float32(0.4), feet + float32(0.6) - float32(0.4)))
    return math.floor(bounds[0] + 0.001) <= 0 and math.ceil(bounds[1] - 0.001) >= SURFACE


def arithmetic():
    """Predictions at matched inputs from the fixed bytecode, with no world or JVM."""
    legacy_jump = float32(0.04)  # Default Forge SWIM_SPEED is 1.
    modern_stationary = modern_y(0, 0, 0.08)
    old_stationary = legacy_y(0, 0.08)
    require(modern_stationary == -0.005 and old_stationary == -0.02, 'Water gravity regression')
    require(modern_y(0, 0.00125, 0.01) == -0.003 and modern_y(0.0001, 0.00125, 0.01) > 0,
            'Near-zero falling guard regression')

    def contact(feet):
        return {'feet': feet, 'source_depth': max(0, SURFACE - feet),
                '26.3': feet + 0.001 < SURFACE, 'forge_stock_water': legacy_source_contact(feet)}

    near, above = contact(SURFACE - 0.01), contact(SURFACE + 0.01)
    shallow = contact(0.65)
    require(0 < shallow['source_depth'] < 0.4 and shallow['26.3'] and shallow['forge_stock_water'],
            'Shallow float goal setup regression')
    weak = float32(0.005) ** 2 + float32(0.006) ** 2
    require(1e-7 < weak < 1e-4, 'Weak input does not separate the dead zones')
    require(near['26.3'] and not near['forge_stock_water'] and not above['26.3'] and not above['forge_stock_water'],
            'Source contact boundary regression')
    require(contact(0.5)['26.3'] and contact(0.5)['forge_stock_water'], 'Both bees should touch the deeper source')
    breach_feet = 0.60 + 0.37
    require(not contact(breach_feet)['26.3'] and not contact(breach_feet)['forge_stock_water'], 'Breach setup regression')
    return {
        'type': 'fixed-bytecode arithmetic and stock-box prediction',
        'stationary_gravity_on': {'26.3': modern_stationary, 'forge': old_stationary},
        'single_float_request_gravity_off': {
            '26.3': {'jump_dy': 0.01, 'after_drag_vy': modern_y(0.01, 0.01, 0)},
            'forge': {'jump_dy': legacy_jump, 'after_drag_vy': legacy_y(legacy_jump, 0)},
        },
        'weak_input_length_squared': weak,
        'shallow_float': {**shallow, '26.3_float_eligible': False, 'forge_stock_float_eligible': True},
        'source_contact': near,
        'source_air': above,
        'breach': {'start_feet': 0.60, 'end_feet': breach_feet, 'end_vy_water': 0.37 * DRAG,
                   'end_feet_contact_on_refresh': contact(breach_feet)},
        'side_exit': {'open_expected_vy': LIP_KICK, 'capped_no_kick': True},
    }


def finite(number):
    return type(number) in (int, float) and math.isfinite(number)


def checked_traces(trials, *, modern=False, strict=False):
    if strict:
        require(isinstance(trials, dict), 'Expected a water trial object')
    require(set(trials) == set(CASES), 'Missing or unexpected water travel trials' if strict else 'Missing water travel trials')
    for name, frames in trials.items():
        require((not strict or isinstance(frames, list)) and len(frames) == STEPS, f'Incomplete trial {name}')
        for index, frame in enumerate(frames):
            if strict:
                require(isinstance(frame, dict), f'{name}: expected a row object at {index}')
                missing, extra = FRAME_KEYS - frame.keys(), frame.keys() - FRAME_KEYS
                require(not (missing or extra),
                        f'{name}: bad fields at {index} (missing {sorted(missing)}, unexpected {sorted(extra)})')
                require(all(isinstance(frame[key], list) for key in VECTOR_FIELDS), f'{name}: bad vectors at {index}')
                require(modern or frame['nativeDepth'] is None, f'{name}: expected null Forge nativeDepth at {index}')
            require(all(type(frame.get(key)) is bool for key in BOOLEAN_FIELDS), f'{name}: bad flags at {index}')
            require(all(len(frame[key]) == 3 and all(map(finite, frame[key])) for key in VECTOR_FIELDS),
                    f'{name}: bad vectors at {index}')
            require(finite(frame.get('sourceDepth')) and finite(frame.get('jumpDelta'))
                    and (not modern or finite(frame.get('nativeDepth'))), f'{name}: missing depth or jump at {index}')
            require(index == 0 or frame['before'] == frames[index - 1]['after'], f'{name}: discontinuous position at {index}')
    return trials


def check_exercise(trials, *, modern=False):
    submerged, impulse, weak, shallow, below, air, breach, clear, cap = (trials[name][0] for name in (
        'submerged', 'float_impulse', 'weak_input', 'shallow_float', 'surface_contact', 'surface_air',
        'breach', 'lip_clear', 'lip_cap'))
    require(submerged['wet'] and impulse['wet'] and impulse['jumpDelta'] > 0 and weak['wet'] and shallow['wet']
            and not air['wet'] and breach['wet'] and breach['before'][1] < SURFACE < breach['after'][1]
            and not trials['breach'][1]['wet'] and clear['wet'] and cap['wet']
            and clear['horizontalCollision'] and cap['horizontalCollision'], 'Pool did not exercise the requested boundaries')
    if modern:
        require(below['wet'] and below['nativeDepth'] > 0 and not below['floatEligible']
                and 0 < shallow['nativeDepth'] < 0.4 and not shallow['floatEligible'] and weak['velocity'][1] > 0
                and math.isclose(impulse['jumpDelta'], 0.01, abs_tol=1e-7)
                and math.isclose(clear['velocity'][1], LIP_KICK, abs_tol=1e-7)
                and not math.isclose(cap['velocity'][1], LIP_KICK, abs_tol=1e-7),
                '26.3 reference did not exercise the expected surface and ledge conditions')


def event_ticks(frames):
    return {
        'first_wet': next((i for i, frame in enumerate(frames) if frame['wet']), None),
        'first_dry_after_wet': next((i for i in range(1, len(frames)) if frames[i - 1]['wet'] and not frames[i]['wet']), None),
        'first_surface_crossing_up': next((i for i, frame in enumerate(frames)
                                           if frame['before'][1] < SURFACE <= frame['after'][1]), None),
        'first_horizontal_collision': next((i for i, frame in enumerate(frames) if frame['horizontalCollision']), None),
        'first_lip_kick': next((i for i, frame in enumerate(frames) if frame['horizontalCollision']
                                and math.isclose(frame['velocity'][1], LIP_KICK, rel_tol=0, abs_tol=1e-7)), None),
    }


def differ(field, reference, forge):
    if field in VECTOR_FIELDS:
        tolerance = POSITION_TOLERANCE if field in {'before', 'after'} else MOTION_TOLERANCE
        return any(abs(a - b) > tolerance for a, b in zip(reference, forge, strict=True))
    if field == 'jumpDelta':
        return abs(reference - forge) > MOTION_TOLERANCE
    if field == 'sourceDepth':  # Native FFD A/B only: depth is derived from before[1].
        return abs(reference - forge) > POSITION_TOLERANCE
    return reference != forge


def compare(reference, forge):
    results = {}
    for name in CASES:
        first_by_field = {}
        for step, (donor, port) in enumerate(zip(reference[name], forge[name], strict=True)):
            for field in COMPARE_FIELDS:
                if field not in first_by_field and differ(field, donor[field], port[field]):
                    first_by_field[field] = {'step': step, '26.3': donor[field], 'forge': port[field]}
        first = min((row['step'] for row in first_by_field.values()), default=None)
        results[name] = {'first_step': first, 'first_fields': [field for field, row in first_by_field.items() if row['step'] == first],
                         'by_field': first_by_field, '26.3_events': event_ticks(reference[name]),
                         'forge_events': event_ticks(forge[name])}
    return results


def read_json(path, *, strict=False):
    if not strict:
        return json.loads(path.read_text(encoding='utf-8'))

    def invalid_number(token):
        raise ValueError(f'Non-finite JSON number: {token}')

    def finite_float(token):
        value = float(token)
        return value if math.isfinite(value) else invalid_number(token)

    def unique_keys(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, f'Duplicate JSON key: {key}')
            result[key] = value
        return result

    return json.loads(path.read_text(encoding='utf-8'), parse_constant=invalid_number,
                      parse_float=finite_float, object_pairs_hook=unique_keys)


def read_forge(path, *, strict=False):
    receipt = read_json(path, strict=strict)
    require(receipt['passed'] is True and receipt['water_travel'] is True and receipt['forge'] == '14.23.5.2859'
            and receipt['ffd_curse_file'] == STOCK['FFD_FILE_ID'] and receipt['ffd_version'] == STOCK['FFD_VERSION']
            and receipt['artifact_sha256'][STOCK['FFD_FILE']] == STOCK['FFD_SHA256'], 'Wrong Forge/FFD water receipt')
    commit, candidate = receipt['port_commit'], receipt.get('port_candidate')
    require((isinstance(commit, str) and re.fullmatch('[0-9a-f]{40}', commit) and candidate is None)
            or (commit is None and isinstance(candidate, str) and candidate.strip() and candidate.isprintable()),
            'Expected exactly one port source: full commit or printable candidate label')
    port_sha = receipt['artifact_sha256'].get('resourcefulbees-port.jar')
    require(isinstance(port_sha, str) and re.fullmatch('[0-9a-f]{64}', port_sha), 'Missing or invalid port JAR SHA-256')
    writer = receipt['phases']['write']
    result = writer['result']
    if strict:
        run_id = receipt['run_id']
        require(isinstance(run_id, str) and re.fullmatch('[0-9a-f]{32}', run_id), 'Invalid Forge run ID')
        require(type(writer['jvm_exit']) is int, 'Invalid writer exit status')
    require(writer['child_exit_confirmed'] is True and writer['jvm_exit'] == 0
            and result['passed'] is True and result['phase'] == 'write' and result['runId'] == receipt['run_id']
            and result['waterTravel'] is True and result['integratedServerStopped'] is True
            and result['ffdVersion'] == STOCK['FFD_VERSION'], 'Expected a completed in-world water writer')
    trials = result['waterTravelResults']
    require((not strict or isinstance(trials, dict)) and set(trials) == {'rb', 'ffd'},
            'Keep the RB and native FFD traces separate')
    for engine, trace in trials.items():
        try:
            checked_traces(trace, strict=strict)
            if not strict:
                check_exercise(trace)
        except INPUT_ERRORS as exc:
            if not strict:
                raise
            raise ValueError(f'{engine}: {exc}') from exc
    evidence = {'receipt_sha256': sha(path), 'port_commit': commit,
                'artifact_sha256': receipt['artifact_sha256'], 'trials': trials}
    if candidate is not None:
        evidence['port_candidate'] = candidate
    if strict:
        evidence['run_id'] = run_id
    return evidence


def selected_forge(path, role):
    try:
        return read_forge(path, strict=True)
    except INPUT_ERRORS as exc:
        raise ValueError(f'{role} Forge receipt {path}: {exc}') from exc


def acceptance(baseline, candidate):
    rb_failures = [name for name in CASES if candidate['first_differences']['rb'][name]['first_step'] is not None]
    changed_rows = []
    for name in CASES:
        before, after = baseline['trials']['ffd'][name], candidate['trials']['ffd'][name]
        for step, (old, new) in enumerate(zip(before, after, strict=True)):
            fields = {field: {'baseline': old[field], 'candidate': new[field]}
                      for field in FRAME_FIELDS if differ(field, old[field], new[field])}
            if fields:
                changed_rows.append({'trial': name, 'step': step, 'fields': fields})
    # Coverage failures in well-formed captures still get a report. Check the baseline
    # separately; any loss of exercised behavior in the candidate shows up in the A/Bs.
    baseline_coverage = {}
    for engine, trials in baseline['trials'].items():
        try:
            check_exercise(trials)
        except ValueError as exc:
            baseline_coverage[engine] = str(exc)
    return {
        'passed': not (rb_failures or changed_rows or baseline_coverage),
        'baseline_coverage_failures': baseline_coverage,
        'baseline_receipt_sha256': baseline['receipt_sha256'],
        'candidate_receipt_sha256': candidate['receipt_sha256'],
        'rb_vs_26_3': {'matched_trials': len(CASES) - len(rb_failures), 'total_trials': len(CASES),
                       'failed_trials': rb_failures},
        'native_ffd_vs_baseline': {'unchanged_rows': len(CASES) * STEPS - len(changed_rows),
                                   'total_rows': len(CASES) * STEPS, 'changed_rows': changed_rows},
    }


def build_report(opt, live):
    require(not opt.report.exists(), 'Choose a fresh report path')
    require(sha(opt.bundle) == BUNDLE, 'Expected the fixed Minecraft 26.3 bundle')
    require(sha(opt.ffd_jar) == STOCK['FFD_SHA256'], 'Expected the original FFD 1.7.1 file 9983436')
    with ZipFile(opt.ffd_jar) as jar:
        meta = json.loads(jar.read('mcmod.info'))
    require(any(row.get('modid') == 'farmers_future_delight' and row.get('mcversion') == '1.12.2'
                and row.get('version') == STOCK['FFD_VERSION'] for row in meta), 'Unexpected FFD metadata')
    report = {'bundle_sha256': BUNDLE, 'inner_sha256': INNER, 'ffd_curse_file': STOCK['FFD_FILE_ID'],
              'ffd_sha256': STOCK['FFD_SHA256'], 'arithmetic': arithmetic()}
    if live or opt.reference:
        if live:
            lines, metadata = run_navigation_reference('BeeWaterTravelReference.java', opt.donor, opt.annotations,
                                                       opt.java25, opt.bundle, opt.scratch)
            require(len(lines) == 1, 'Expected one complete 26.3 water-trace row')
            reference = {'metadata': metadata, 'trials': json.loads(lines[0])}
        else:
            reference = read_json(opt.reference, strict=opt.strict)['reference']
            sources = reference['metadata']['probe_sha256']
            contract = HERE.parent / 'java/com/teamresourceful/resourcefulbees/smoke/offspringpersistence/BeeWaterTravelTrace.java'
            require(reference['metadata']['bundle_sha256'] == BUNDLE and reference['metadata']['inner_sha256'] == INNER
                    and sources['BeeWaterTravelTrace.java'] == sha(contract)
                    and sources['BeeWaterTravelReference.java'] == sha(HERE / 'BeeWaterTravelReference.java'),
                    'Saved reference jars or water probe sources do not match this runner')
        trace = checked_traces(reference['trials'], modern=True, strict=opt.strict)
        check_exercise(trace, modern=True)
        report['reference'] = reference
        if opt.strict:
            baseline = selected_forge(opt.baseline[0], 'baseline')
            candidate = selected_forge(opt.candidate[0], 'candidate')
            require(baseline['run_id'] != candidate['run_id'], 'Baseline and candidate must be distinct Forge runs')
            comparisons = [baseline, candidate]
        else:
            comparisons = [read_forge(path) for path in opt.forge]
        for evidence in comparisons:
            evidence['first_differences'] = {engine: compare(trace, trials) for engine, trials in evidence['trials'].items()}
        report['forge_comparisons'] = comparisons
        if opt.strict:
            report['strict_acceptance'] = acceptance(baseline, candidate)
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('bundle', 'ffd-jar', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--forge', type=Path, action='append', default=[], help='completed Forge release receipt, repeat for A/B')
    parser.add_argument('--reference', type=Path, help='reuse an earlier comparison containing the 26.3 trace')
    parser.add_argument('--strict', action='store_true', help='fail unless final RB matches 26.3 and native FFD matches baseline')
    parser.add_argument('--candidate', type=Path, action='append', default=[],
                        help='final completed Forge receipt (strict mode)')
    parser.add_argument('--baseline', type=Path, action='append', default=[],
                        help='completed Forge receipt for the native FFD control (strict mode)')
    for name in ('java25', 'donor', 'annotations', 'scratch'):
        parser.add_argument('--' + name, type=Path, help='required together only to capture 26.3 in the shared slot')
    opt = parser.parse_args(argv)
    runtime = (opt.java25, opt.donor, opt.annotations, opt.scratch)
    live = all(runtime)
    if opt.strict:
        if not opt.reference or len(opt.baseline) != 1 or len(opt.candidate) != 1 or opt.forge or any(runtime):
            parser.error('--strict needs --reference and exactly one --baseline and --candidate; '
                         'omit --forge and live reference arguments')
    elif opt.baseline or opt.candidate:
        parser.error('--baseline and --candidate require --strict')
    if (any(runtime) and not live) or (live and opt.reference) or (opt.forge and not (live or opt.reference)):
        parser.error('Forge comparisons need a previous --reference or all four 26.3 launch arguments')
    try:
        report = build_report(opt, live)
        with opt.report.open('x', encoding='utf-8', newline='\n') as out:
            json.dump(report, out, indent=2, allow_nan=False)
            out.write('\n')
    except INPUT_ERRORS as exc:
        if not opt.strict:
            raise
        parser.error(f'Strict water travel input/output error: {exc}')
    print(opt.report)
    if opt.strict and not report['strict_acceptance']['passed']:
        gate = report['strict_acceptance']
        rb, ffd = gate['rb_vs_26_3'], gate['native_ffd_vs_baseline']
        print(f"Strict water travel failed: RB {rb['matched_trials']}/{rb['total_trials']} trials matched 26.3; "
              f"native FFD {ffd['unchanged_rows']}/{ffd['total_rows']} rows unchanged vs baseline.", file=sys.stderr)
        for engine, reason in gate['baseline_coverage_failures'].items():
            print(f'Baseline {engine}: {reason}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
