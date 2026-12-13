"""Offline tests of the strict water gate. The real R0/R8 replay is described in the usage note."""

from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import importlib.util
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location('water_compare', HERE / 'compare-bee-water-travel.py')
WATER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(WATER)


def trace(*, modern):
    trials = {}
    for name in WATER.CASES:
        frames = []
        for step in range(WATER.STEPS):
            before_y = {'shallow_float': .65, 'surface_contact': WATER.SURFACE - .01,
                        'surface_air': WATER.SURFACE + .01, 'breach': .60 if step == 0 else .97}.get(name, .3)
            after_y = .97 if name == 'breach' else before_y
            wet = name != 'surface_air' and (name != 'breach' or step == 0)
            depth = max(0, WATER.SURFACE - before_y)
            lift = {'weak_input': .001, 'lip_clear': WATER.LIP_KICK}.get(name, 0) if step == 0 else 0
            frames.append({'before': [.5, before_y, .5], 'after': [.5, after_y, .5], 'incoming': [0, 0, 0],
                           'velocity': [0, lift, 0], 'jumpDelta': .01 if name == 'float_impulse' and step == 0 else 0,
                           'wet': wet, 'wetAfter': wet and name != 'breach', 'floatEligible': False,
                           'horizontalCollision': name in ('lip_clear', 'lip_cap') and step == 0,
                           'verticalCollision': False, 'ground': False, 'sourceDepth': depth,
                           'nativeDepth': depth if modern else None})
        trials[name] = frames
    return trials


def receipt(digit):
    run_id = digit * 32
    result = {'phase': 'write', 'passed': True, 'runId': run_id, 'waterTravel': True,
              'integratedServerStopped': True, 'ffdVersion': WATER.STOCK['FFD_VERSION'],
              'waterTravelResults': {engine: trace(modern=False) for engine in ('rb', 'ffd')}}
    return {'schema': 1, 'passed': True, 'water_travel': True, 'forge': '14.23.5.2859', 'run_id': run_id,
            'port_commit': digit * 40 if digit == '0' else None,
            'port_candidate': None if digit == '0' else 'final-build',
            'ffd_curse_file': WATER.STOCK['FFD_FILE_ID'], 'ffd_version': WATER.STOCK['FFD_VERSION'],
            'artifact_sha256': {'resourcefulbees-port.jar': digit * 64,
                                WATER.STOCK['FFD_FILE']: WATER.STOCK['FFD_SHA256']},
            'phases': {'write': {'child_exit_confirmed': True, 'jvm_exit': 0, 'result': result}}}


def traces(payload):
    return payload['phases']['write']['result']['waterTravelResults']


def save(path, payload):
    path.write_text(json.dumps(payload), encoding='utf-8')


class WaterTravelGateTest(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(TemporaryDirectory(prefix='water-gate-test-')))
        self.bundle = root / 'bundle.jar'
        self.bundle.write_bytes(b'pinned bundle stand-in; only the hash is used')
        self.ffd = root / 'ffd.jar'
        with ZipFile(self.ffd, 'w') as jar:
            jar.writestr('mcmod.info', json.dumps([{'modid': 'farmers_future_delight', 'mcversion': '1.12.2',
                                                    'version': WATER.STOCK['FFD_VERSION']}]))
        self.enterContext(patch.object(WATER, 'BUNDLE', WATER.sha(self.bundle)))
        self.enterContext(patch.dict(WATER.STOCK, {'FFD_SHA256': WATER.sha(self.ffd)}))
        self.enterContext(patch.object(WATER, 'run_navigation_reference', side_effect=AssertionError('unexpected JVM')))

        self.reference = root / 'reference.json'
        contract = HERE.parent / 'java/com/teamresourceful/resourcefulbees/smoke/offspringpersistence/BeeWaterTravelTrace.java'
        self.modern = {'reference': {'trials': trace(modern=True), 'metadata': {
            'bundle_sha256': WATER.BUNDLE, 'inner_sha256': WATER.INNER, 'probe_sha256': {
                'BeeWaterTravelTrace.java': WATER.sha(contract),
                'BeeWaterTravelReference.java': WATER.sha(HERE / 'BeeWaterTravelReference.java')}}}}
        save(self.reference, self.modern)
        self.baseline, self.candidate, self.report = (root / f'{name}.json' for name in ('baseline', 'candidate', 'report'))
        self.r0, self.final = receipt('0'), receipt('8')
        # RB should improve from the baseline; native FFD need not match 26.3.
        traces(self.r0)['rb']['submerged'][0]['velocity'][1] = -.02
        for payload in (self.r0, self.final):
            traces(payload)['ffd']['submerged'][0]['velocity'][1] = -.02
        save(self.baseline, self.r0)
        save(self.candidate, self.final)

    def invoke(self, *options):
        argv = ['--bundle', self.bundle, '--ffd-jar', self.ffd, '--reference', self.reference, '--report', self.report,
                *options]
        stdout, stderr = StringIO(), StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            try:
                status = WATER.main(list(map(str, argv))) or 0
            except SystemExit as exc:
                status = exc.code
        return status, stdout.getvalue(), stderr.getvalue()

    def strict(self, *extra):
        return self.invoke('--strict', '--candidate', self.candidate, '--baseline', self.baseline, *extra)

    def result(self):
        return json.loads(self.report.read_bytes())

    def test_historical_compare_still_reports_differences_with_success(self):
        status, output, error = self.invoke('--forge', self.candidate, '--forge', self.baseline)
        self.assertEqual((status, output, error), (0, f'{self.report}\n', ''))
        result = self.result()
        self.assertNotIn('strict_acceptance', result)
        final, baseline = result['forge_comparisons']
        self.assertNotIn('run_id', final)
        self.assertEqual(final['receipt_sha256'], WATER.sha(self.candidate))
        self.assertEqual(baseline['first_differences']['rb']['submerged']['first_step'], 0)

    def test_accepts_independent_jvm_position_noise_in_all_native_rows(self):
        for frames in traces(self.final)['ffd'].values():
            for frame in frames:
                for key in ('before', 'after'):
                    frame[key][0] += 1e-14
        save(self.candidate, self.final)
        self.assertEqual(self.strict(), (0, f'{self.report}\n', ''))
        gate = self.result()['strict_acceptance']
        self.assertTrue(gate['passed'])
        self.assertEqual(gate['baseline_receipt_sha256'], WATER.sha(self.baseline))
        self.assertEqual(gate['candidate_receipt_sha256'], WATER.sha(self.candidate))
        self.assertEqual(gate['rb_vs_26_3'], {'matched_trials': 10, 'total_trials': 10, 'failed_trials': []})
        self.assertEqual(gate['native_ffd_vs_baseline'], {'unchanged_rows': 60, 'total_rows': 60, 'changed_rows': []})

    def test_rb_regression_keeps_report_even_when_candidate_loses_exercise(self):
        trials = traces(self.final)['rb']
        trials['submerged'][0]['wet'] = False
        trials['lip_cap'][5]['velocity'][0] = .001
        save(self.candidate, self.final)
        status, output, error = self.strict()
        self.assertEqual((status, output), (1, f'{self.report}\n'))
        self.assertIn('RB 8/10', error)
        report = self.result()
        self.assertFalse(report['strict_acceptance']['passed'])
        rb = report['forge_comparisons'][1]['first_differences']['rb']
        self.assertEqual(rb['submerged']['first_fields'], ['wet'])
        self.assertEqual(rb['lip_cap']['first_step'], 5)
        self.assertEqual(report['strict_acceptance']['native_ffd_vs_baseline']['unchanged_rows'], 60)

    def test_native_ffd_regression_checks_last_row_including_depth(self):
        last = traces(self.final)['ffd']['lip_cap'][5]
        last['after'][0] += .001
        last['sourceDepth'] += .01
        last['jumpDelta'] += 1e-5
        last['wetAfter'] = False
        save(self.candidate, self.final)
        status, output, error = self.strict()
        self.assertEqual((status, output), (1, f'{self.report}\n'))
        self.assertIn('native FFD 59/60', error)
        gate = self.result()['strict_acceptance']
        self.assertFalse(gate['passed'])
        self.assertEqual(gate['rb_vs_26_3']['matched_trials'], 10)
        changed, = gate['native_ffd_vs_baseline']['changed_rows']
        self.assertEqual((changed['trial'], changed['step']), ('lip_cap', 5))
        self.assertEqual(set(changed['fields']), {'after', 'sourceDepth', 'jumpDelta', 'wetAfter'})

    def test_baseline_boundary_coverage_failure_keeps_a_report(self):
        traces(self.r0)['ffd']['submerged'][0]['wet'] = False
        save(self.baseline, self.r0)
        status, _, error = self.strict()
        self.assertEqual(status, 1)
        self.assertIn('Baseline ffd: Pool did not exercise', error)
        self.assertIn('ffd', self.result()['strict_acceptance']['baseline_coverage_failures'])

    def test_nonfinite_absent_and_malformed_rows_do_not_pass(self):
        for expected, mutate in (
            ('Non-finite JSON number: NaN', lambda frames: frames[5]['velocity'].__setitem__(0, float('nan'))),
            ('Non-finite JSON number: Infinity', lambda frames: frames[5].update(sourceDepth=float('inf'))),
            ('Incomplete trial', lambda frames: frames.pop()),
            ('nativeDepth', lambda frames: frames[5].pop('nativeDepth')),
            ('row object', lambda frames: frames.__setitem__(5, None)),
            ('bad vectors', lambda frames: frames[5].update(after=[1, 2])),
            ('bad flags', lambda frames: frames[5].update(wet=1)),
        ):
            with self.subTest(expected=expected):
                candidate = deepcopy(self.final)
                mutate(traces(candidate)['ffd']['lip_cap'])
                save(self.candidate, candidate)
                status, output, error = self.strict()
                self.assertEqual((status, output), (2, ''))
                self.assertIn(expected, error)
                self.assertFalse(self.report.exists())

    def test_validates_reference_and_baseline_not_just_candidate(self):
        traces(self.r0)['ffd'].pop('lip_cap')
        save(self.baseline, self.r0)
        status, _, error = self.strict()
        self.assertEqual(status, 2)
        self.assertIn('baseline Forge receipt', error)
        self.modern['reference']['trials']['lip_cap'][5]['nativeDepth'] = float('nan')
        save(self.reference, self.modern)
        status, _, error = self.strict()
        self.assertEqual(status, 2)
        self.assertIn('Non-finite JSON number: NaN', error)
        self.assertFalse(self.report.exists())

    def test_rejects_bad_provenance_and_selection_without_overwriting_a_report(self):
        self.assertEqual(self.invoke('--strict', '--candidate', self.candidate)[0], 2)
        self.assertEqual(self.strict('--baseline', self.baseline)[0], 2)
        self.assertEqual(self.strict('--forge', self.candidate)[0], 2)
        self.assertEqual(self.invoke('--strict', '--candidate', self.baseline, '--baseline', self.baseline)[0], 2)
        self.final['phases']['write']['child_exit_confirmed'] = False
        save(self.candidate, self.final)
        status, _, error = self.strict()
        self.assertEqual(status, 2)
        self.assertIn('completed in-world water writer', error)
        self.assertFalse(self.report.exists())
        self.report.write_bytes(b'keep prior report')
        self.assertEqual(self.strict()[0], 2)
        self.assertEqual(self.report.read_bytes(), b'keep prior report')


if __name__ == '__main__':
    unittest.main()
