"""Synthetic contract tests; no JVM or slot; compile fixture uses disposable validation tmp."""
from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import runpy
import subprocess
import unittest
from unittest.mock import patch
from uuid import uuid4

import contract as c

HERE = Path(__file__).resolve().parent
R = runpy.run_path(str(HERE / 'run-reference.py'))
ID = 'c1f126c0-7ce8-4ab1-b2da-eb9f12ee8a03'
PINS = c.D['PINS'][c.PLATFORM] | {'patched': next(key for key, value in c.D['PATCHED'].items()
                                               if value == 'source-rebuild-26.3')}


EXTRA = ((0, '339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f'),
         (-7046029254386353131, '73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba'))


def fixture(eligible=128, *, seed=c.SEED):
    side = c.HIGH - c.LOW + 1
    full = [(x, z) for z in range(c.LOW, c.HIGH + 1) for x in range(c.LOW, c.HIGH + 1)]
    frame = [list(pos) for pos in full[:eligible]]
    selected = c.D['selected_chunks'](frame, c.DRAW, c.COUNT) if eligible >= c.COUNT else []
    requests = sorted({(x + dx, z + dz) for x, z in selected for dx in (-1, 0, 1) for dz in (-1, 0, 1)},
                      key=lambda pos: (pos[1], pos[0]))
    plan = {'schema': c.PLAN, 'scout_source': c.SCOUT_SOURCE, 'draw_seed': c.DRAW, 'draw_count': c.COUNT, 'run_id': ID,
            'world_seed': seed, 'protocol_sha256': c.protocol_pin(seed), 'plains_masks': [4095]*eligible + [0]*(side*side-eligible),
            'frame': frame, 'selected': list(map(list, selected)), 'provider_requests': list(map(list, requests))}
    raw = R['encoded'](plan)
    source = {'schema': c.SOURCE, 'run_id': ID, 'world_seed': seed, 'world': 'rb26-plains-' + ID,
              'protocol_sha256': c.protocol_pin(seed), 'plan_sha256': c.sha(raw), 'versions': c.VERSIONS.copy(),
              'code_sources': {name: 'file:/synthetic/' + name for name in ('population', 'rb_feature', 'neoforge', 'sidecar')},
              'before': c.ZERO_CLOCK.copy(), 'after': c.ZERO_CLOCK.copy(), 'effective_world': c.WORLD.copy()}
    if not selected:
        return plan, source | {'status': 'unavailable', 'reason': 'short_frame'}
    target_set = set(selected)
    source |= {'status': 'observed', 'chunks': [{'chunk': list(cell), 'nests': []} for cell in selected],
               'requests': [{'chunk': list(cell), 'requested': name, 'returned': name}
                            for cell in requests if (name := 'minecraft:full' if cell in target_set else 'minecraft:features')],
               'new_full_events': list(map(list, selected)), 'excluded_structures': [], 'unattributed': [],
               'native_write_trace': {'observer_ran': True, 'feature_writes': 0, 'structure_writes': 0, 'origins': []}}
    return plan, source


def position(source, dx):
    x, z = source['chunks'][0]['chunk']
    return [16*x+dx, 68, 16*z+5]


def add_native(source):
    pos = position(source, 8)
    source['chunks'][0]['nests'].append({'pos': pos, 'biome': 'minecraft:plains', 'material': 'resourcefulbees:nest/oak/1',
                                         'occupants': ['resourcefulbees:coal_bee', 'resourcefulbees:coal_bee']})
    trace = source['native_write_trace']
    trace['feature_writes'] += 1
    trace['origins'].append({'pos': pos, 'feature_chunk': source['chunks'][0]['chunk']})


def log_for(plan, source, sha):
    return (f'RB26OPENWORLD PLAN_FROZEN {sha} eligible={len(plan["frame"])} '
            f'targets={len(plan["selected"])} requests={len(plan["provider_requests"])}\n'
            f'RB26OPENWORLD CENSUS_CLOSED {source["status"]}\n')


def normalize(plan, source, altered_log=None, *, seed=c.SEED):
    raw = R['encoded'](plan)
    source = source | {'plan_sha256': c.sha(raw)}
    log = log_for(plan, source, source['plan_sha256'])
    return c.normalized_sample(raw, source, ID, altered_log(log) if altered_log else log, world_seed=seed)


class PlainsContractTest(unittest.TestCase):
    def test_shared_protocol_pin(self):
        raw = (HERE.parent / 'protocol.json').read_bytes()
        self.assertEqual(c.sha(raw), c.PROTOCOL_SHA)
        protocol = json.loads(raw)
        self.assertEqual(protocol['world'], c.WORLD)
        self.assertEqual(protocol['nests']['draw_count'], c.COUNT)
        self.assertEqual(protocol['nests']['draw_seed'], c.DRAW)

    def test_valid_complete_zero(self):
        plan, source = fixture()
        result = c.manifest(normalize(plan, source), '2'*64, PINS)
        self.assertEqual(len(result['samples'][0]['data']['chunks']), 128)
        self.assertTrue(all(not row['nests'] for row in result['samples'][0]['data']['chunks']))
        self.assertEqual(result['samples'][0]['receipt_sha256'], '2'*64)

    def test_native_and_separate_structure_rows(self):
        plan, source = fixture()
        add_native(source)
        source['excluded_structures'] = [{'pos': position(source, 10), 'writer_chunk': source['chunks'][0]['chunk'],
                                          'material': 'resourcefulbees:nest/oak/1'}]
        source['native_write_trace']['structure_writes'] = 1
        rows = c.manifest(normalize(plan, source), '2'*64, PINS)['samples'][0]['data']['chunks']
        self.assertEqual(sum(len(chunk['nests']) for chunk in rows), 1)
        self.assertEqual(rows[0]['nests'][0]['occupants'], ['resourcefulbees:coal_bee']*2)

    def test_short_frame_is_unavailable_without_denominator(self):
        plan, source = fixture(127)
        result = c.manifest(normalize(plan, source), '2'*64, PINS)['samples'][0]
        self.assertEqual(result['status'], 'unavailable')
        self.assertNotIn('data', result)
        self.assertNotIn('receipt_sha256', result)  # Kept in its evidence bundle; aggregator schema has no such field.

    def test_unattributed_is_unavailable_not_zero(self):
        plan, source = fixture()
        pos = position(source, 0)
        source['unattributed'] = [{'pos': pos, 'material': 'resourcefulbees:nest/oak/1'}]
        with self.assertRaisesRegex(ValueError, 'ambiguous'):
            normalize(plan, source)
        del source['chunks']
        source.update(status='unavailable', reason='unattributed_tier_one_nest')
        self.assertEqual(normalize(plan, source)['status'], 'unavailable')

    def test_frame_selected_order_halo_and_empty_rows_are_mandatory(self):
        for name, text in [('frame', 'frame differs'), ('selected', 'frozen draw'), ('provider_requests', 'request halo')]:
            with self.subTest(name=name):
                plan, source = fixture(150)
                plan[name].reverse()
                with self.assertRaisesRegex(ValueError, text):
                    normalize(plan, source)
        plan, source = fixture()
        source['chunks'].pop()
        with self.assertRaisesRegex(ValueError, 'census rows'):
            normalize(plan, source)

    def test_tick_and_artifact_mismatches(self):
        plan, source = fixture()
        source['after']['server_tick'] = 1
        with self.assertRaisesRegex(ValueError, 'after clock'):
            normalize(plan, source)
        plan, source = fixture()
        with self.assertRaisesRegex(ValueError, 'unknown patched'):
            c.manifest(normalize(plan, source), '2'*64, PINS | {'patched': '1'*64})

    def test_actual_full_and_feature_status(self):
        plan, source = fixture()
        source['new_full_events'].pop()
        with self.assertRaisesRegex(ValueError, 'new FULL'):
            normalize(plan, source)
        plan, source = fixture()
        source['requests'][0]['returned'] = 'minecraft:terrain'
        with self.assertRaisesRegex(ValueError, 'request status/order'):
            normalize(plan, source)

    def test_origin_must_be_native_and_within_write_radius(self):
        plan, source = fixture()
        add_native(source)
        missing = deepcopy(source)
        missing['native_write_trace']['origins'].clear()
        with self.assertRaisesRegex(ValueError, 'native origins'):
            normalize(plan, missing)
        source['native_write_trace']['origins'][0]['feature_chunk'] = [0, 5]
        with self.assertRaisesRegex(ValueError, 'write radius'):
            normalize(plan, source)

    def test_invalid_occupants_and_observer(self):
        plan, source = fixture()
        add_native(source)
        source['chunks'][0]['nests'][0]['occupants'].append('resourcefulbees:a')
        with self.assertRaisesRegex(ValueError, 'cap exceeded'):
            normalize(plan, source)
        source['native_write_trace']['observer_ran'] = False
        with self.assertRaisesRegex(ValueError, 'observer not demonstrated'):
            normalize(plan, source)

    def test_log_must_correlate_before_census(self):
        plan, source = fixture()
        for alteration in [lambda log: ''.join(reversed(log.splitlines(keepends=True))), lambda log: log*2]:
            with self.assertRaisesRegex(ValueError, 'log does not corroborate'):
                normalize(plan, source, alteration)

    def test_reuses_base_launch_without_controller(self):
        p = R['P']
        seed = ['-classpath', 'D:/fake/main.jar', '-Drb26.controller.game=old', '-Drb26.controller.profile=compact',
                '-Drb26.controller.scenes=01', p['DEV_MAIN'], p['CLIENT_MAIN'], '--username', 'RB26_Controller']
        result = [json.loads(line) for line in R['launch_inputs']({'files': {'java.args': p['argfile'](seed)}}, ID).splitlines()]
        self.assertFalse(any('controller' in value.lower() for value in result))
        self.assertIn('-Drb26.openworld.protocol=' + c.PROTOCOL_SHA, result)
        self.assertLess(result.index('-Drb26.openworld.id=' + ID), result.index(p['DEV_MAIN']))
        self.assertEqual(result[-1], 'RB26_Plains')


class MultiSeedTest(unittest.TestCase):
    def test_each_frozen_seed_only_changes_decimal_bytes_and_still_needs_128_native_rows(self):
        pilot = c.protocol_bytes()
        for seed, pin in EXTRA:
            with self.subTest(seed=seed):
                raw = c.protocol_bytes(seed)
                self.assertEqual(c.sha(raw), pin)
                self.assertEqual(raw.replace(f'  "world_seed": {seed},'.encode(), b'  "world_seed": 1313166164,', 1), pilot)
                plan, source = fixture(seed=seed)
                sample = normalize(plan, source, seed=seed)
                self.assertEqual(len(sample['data']['chunks']), 128)
                self.assertTrue(all(row['nests'] == [] for row in sample['data']['chunks']))
                manifest = c.manifest(sample, '1' * 64, PINS, world_seed=seed)
                self.assertEqual((manifest['world_seed'], manifest['protocol_sha256']), (seed, pin))
                with self.assertRaisesRegex(ValueError, 'missing, extra or reordered census rows'):
                    normalize(plan, source | {'chunks': source['chunks'][1:]}, seed=seed)
                with self.assertRaisesRegex(ValueError, 'wrong before clock'):
                    normalize(plan, source | {'before': c.ZERO_CLOCK | {'server_tick': 1}}, seed=seed)
                self.assertNotIn('data', normalize(*fixture(eligible=127, seed=seed), seed=seed))
                with self.assertRaisesRegex(ValueError, 'wrong plan header'):
                    normalize(plan | {'world_seed': c.SEED, 'protocol_sha256': c.PROTOCOL_SHA}, source, seed=seed)
                with self.assertRaisesRegex(ValueError, 'wrong source identity'):
                    normalize(plan, source | {'world_seed': c.SEED, 'protocol_sha256': c.PROTOCOL_SHA}, seed=seed)
        with self.assertRaisesRegex(ValueError, 'not a pre-registered'):
            c.protocol_bytes(False)

    def test_replay_requires_the_pinned_receipt_protocol_and_jvm_arguments_even_if_rehashed(self):
        seed, sha = EXTRA[0]
        _, wrong_sha = EXTRA[1]
        plan, source = fixture(seed=seed)
        p = R['P']
        args = p['argfile']([f'-Drb26.openworld.id={ID}', f'-Drb26.openworld.protocol={sha}', '-Drb26.openworld.seed=0', p['DEV_MAIN']]).encode()
        with R['offline_directory'](R['WORK'] / 'tmp' / f'rb26-plains-contract-{uuid4()}') as root:
            members = {'plains-plan.json': R['encoded'](plan), 'plains-source.json': R['encoded'](source), 'java.args': args,
                       'desktop.txt': b'Private child PID: 12\r\nPrivate child exit: 0\r\n',
                       'client.log': log_for(plan, source, source['plan_sha256']).encode()}
            for name, raw in (members | {'preflight.json': b'{}', 'protocol.json': c.protocol_bytes(seed)}).items():
                (root / name).write_bytes(raw)
            proof = dict(world_seed=seed, protocol_sha256=sha, run_id=ID, preflight_sha256=c.sha(b'{}'),
                         files={k: c.sha(v) for k, v in members.items()}, launch_attempted=True, child_exit_confirmed=True, exit_code=0)
            self.assertEqual(R['replay'](root, proof, seed)['status'], 'observed')
            with self.assertRaisesRegex(ValueError, 'receipt seed/SHA'):
                R['replay'](root, proof | {'world_seed': False}, seed)
            with self.assertRaisesRegex(ValueError, 'receipt seed/SHA'):
                R['replay'](root, proof, c.seed_for_pin(wrong_sha))
            (root / 'protocol.json').write_bytes(c.protocol_bytes(EXTRA[1][0]))
            with self.assertRaisesRegex(ValueError, 'wrong archived Plains protocol'):
                R['replay'](root, proof, seed)
            (root / 'protocol.json').write_bytes(c.protocol_bytes(seed))
            changed = args.replace(sha.encode(), wrong_sha.encode())
            (root / 'java.args').write_bytes(changed)
            with self.assertRaisesRegex(ValueError, 'Java launch seed/SHA'):
                R['replay'](root, proof | {'files': proof['files'] | {'java.args': c.sha(changed)}}, seed)

    def test_cli_mismatch_refused_before_compile_or_running(self):
        argv = ['--compile-only', '--client-jar', 'D:/unused.jar']
        for extra in (['--world-seed', '0'], ['--expected-protocol-sha256', EXTRA[0][1]],
                      ['--world-seed', '0', '--expected-protocol-sha256', EXTRA[1][1]]):
            with self.subTest(extra=extra), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as err:
                R['main'](argv + extra)
            self.assertEqual(err.exception.code, 2)


class OfflineBuildTest(unittest.TestCase):
    def test_success_and_partial_compile_failure_leave_only_latest_short_receipt(self):
        directory = R['WORK'] / 'tmp' / f'rb26-plains-contract-{uuid4()}'
        with R['offline_directory'](directory) as validation:
            scratch = validation / 'tmp'
            scratch.mkdir()
            receipt = validation / R['OFFLINE_RECEIPT']

            def compile_probe(verified, work, tmp, jar, log, env):
                self.assertEqual(list(scratch.iterdir()), [work.parent])
                self.assertEqual(tmp, work / 'tmp')
                for key in ('TEMP', 'TMP', 'TMPDIR'):
                    self.assertEqual(env[key], str(tmp))
                (work / 'classes').mkdir()
                (work / 'classes' / 'Probe.class').write_bytes(b'class')
                jar.write_bytes(b'jar')
                (work / 'javac.args').write_bytes(b'args')
                (tmp / 'compiler-tmp').write_bytes(b'disposable')
                log.write_bytes(b'x' * 5000 + b'\ndiagnostic tail')
                if fail:
                    raise subprocess.TimeoutExpired('javac', 90)
                return 'a' * 64

            for fail in (False, True):
                with self.subTest(compile_failed=fail):
                    overrides = {'WORK': validation, 'compile_probe': compile_probe,
                                 'audit': lambda _: {'blockers': {}, 'verified': {}}}
                    with patch.dict(R['compile_only'].__globals__, overrides), redirect_stdout(StringIO()), redirect_stderr(StringIO()):
                        self.assertEqual(R['compile_only'](None), 2 if fail else 0)
                    self.assertEqual(list(scratch.iterdir()), [])
                    self.assertEqual(set(validation.iterdir()), {scratch, receipt})
                    proof = json.loads(receipt.read_bytes())
                    self.assertFalse(proof['launch_attempted'])
                    self.assertEqual(len(proof['build_log_tail']), 4096)
                    self.assertTrue(proof['build_log_tail'].endswith('diagnostic tail'))
                    if fail:
                        self.assertEqual(proof['status'], 'failed')
                        self.assertIn('TimeoutExpired', proof['error'])
                        self.assertNotIn('probe_sha256', proof)
                    else:
                        self.assertEqual(proof['status'], 'compiled_offline_not_launched')
                        self.assertEqual(proof['probe_sha256'], 'a' * 64)

    def test_missing_validation_tmp_never_falls_back(self):
        directory = R['WORK'] / 'tmp' / f'rb26-plains-contract-{uuid4()}'
        with R['offline_directory'](directory) as validation:
            with patch.dict(R['compile_only'].__globals__, {'WORK': validation}), self.assertRaises(FileNotFoundError):
                R['compile_only'](None)
            self.assertEqual(list(validation.iterdir()), [])


if __name__ == '__main__':
    unittest.main()
