"""Offline contract tests only: fabricated edge cases never become receipts or manifests on disk."""
from contextlib import redirect_stderr
from functools import cache
from hashlib import sha256
from io import StringIO
import json
from pathlib import Path, PureWindowsPath
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import contract as c

RUN = '84f52a17-2cc0-4ab9-84e4-9c7c6fcd919a'
SOURCES = {key: f'D:/pinned/{key}' for key in ('sidecar', 'engine', 'neoforge', 'rb')}
RUNNER = runpy.run_path(str(Path(__file__).with_name('run-reference.py')))
ARTIFACTS = c.D['PINS'][c.D['REFERENCE']] | {'patched': c.PATCHED_SHA}
MULTISEED = (
    (0, '919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc'),
    (-7046029254386353131, '7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d'),
)
DEV_MAIN = RUNNER['P']['DEV_MAIN']


def raw(value):
    return (json.dumps(value) + '\n').encode()


def snapshot(**groups):
    state = dict(clock=dict.fromkeys(c.CLOCK, 0), holders=dict.fromkeys(c.HOLDERS, 0), events=dict.fromkeys(c.EVENTS, 0), provider_visible=0)
    for group, values in groups.items():
        state[group].update(values)
    state['provider_visible'] = state['holders']['visible']
    return state


@cache
def fixture_plan(mode, eligible_count=130, world_seed=c.SEED):
    order = [(x, z) for z in range(-48, 48) for x in range(-48, 48)]
    eligible = set(order[:eligible_count - 1] + [order[-1]]) if eligible_count else set()
    exactly_twelve = [0] * 11 + [1, 2, 3, 4, 0]
    observations = [dict(chunk=list(cell), layers=[exactly_twelve, exactly_twelve,
                         exactly_twelve if cell in eligible else [0] * 11 + [1] * 5],
                         wastes_masks=[0x87FF, 0x87FF, 0x87FF if cell in eligible else 0x07FF]) for cell in order]
    frame = sorted(eligible, key=lambda p: (p[1], p[0]))
    ranked = sorted(frame, key=lambda p: (sha256(f'rb-world-distribution/v1/census/23153817885429061/{p[0]}/{p[1]}'.encode('ascii')).digest(), p))
    chosen = ranked[:128] if len(ranked) >= 128 and mode == 'census' else []
    halo = sorted({(x + dx, z + dz) for x, z in chosen for dz in (-1, 0, 1) for dx in (-1, 0, 1)}, key=lambda p: p[::-1])
    return raw(dict(schema=c.PLAN, run_id=RUN, world_seed=world_seed, protocol_sha256=c.protocol_pin(world_seed), mode=mode,
                    scout_source=c.SCOUT, xyz_queries=442368, palette=c.PALETTE, draw_seed=23153817885429061, draw_count=128,
                    rows=observations, frame=frame, selected=chosen, provider_requests=halo)), chosen, halo


def base(mode, status, world_seed=c.SEED):
    return dict(schema=c.SOURCE, run_id=RUN, mode=mode, status=status, protocol_sha256=c.protocol_pin(world_seed),
                world_seed=world_seed, world='rb26-nether-' + RUN, versions=dict(c.VERSIONS), effective_world=dict(c.WORLD),
                code_sources=dict(SOURCES))


def close_line(source):
    return f'RB26NETHER CLOSED {RUN} {source["mode"]} {source["status"]}'


def fixture_run(mode, eligible=130, *, nests=True, world_seed=c.SEED):
    plan, chosen, halo = fixture_plan(mode, eligible, world_seed)
    is_census = bool(chosen)
    source = base(mode, 'unavailable' if eligible < 128 else 'observed' if is_census else 'scouted', world_seed)
    if eligible < 128:
        source['reason'] = 'short_frame'
    source.update(plan_sha256=c.sha(plan), **{phase: snapshot() for phase in c.BOOTSTRAP})
    lines = [f'RB26NETHER PLAN_FROZEN {RUN} {c.sha(plan)} eligible={eligible} targets={len(chosen)} requests={len(halo)}']
    if is_census:
        lines.append(f'RB26NETHER NATIVE_REQUESTS_BEGIN {RUN} {c.sha(plan)}')
        full = set(chosen)
        requests = []
        for cell in halo:
            status = 'minecraft:full' if cell in full else 'minecraft:features'
            requests.append(dict(chunk=list(cell), requested=status, returned=status))
        before = dict(events=dict(provider_entries=len(halo), holder_entries=len(halo) + 1, chunk_load_events=128),
                      holders=dict(visible=128, updating=len(halo) + 1, has_tickets=1))
        rows = [dict(chunk=list(cell), nests=[]) for cell in chosen]
        origins, structures = [], []
        if nests:
            for row, biome in zip(rows[:2], ('nether_wastes', 'crimson_forest'), strict=True):
                x, z = row['chunk']
                pos = [16 * x + 15, 64, 16 * z]
                row['nests'].append(dict(pos=pos.copy(), biome='minecraft:' + biome, material='resourcefulbees:netherrack_bee_nest',
                                         occupants=['resourcefulbees:example_bee']))
                origins.append(dict(pos=pos.copy(), feature_chunk=row['chunk']))
            x, z = chosen[0]
            structures.append(dict(pos=[16 * x + 1, 65, 16 * z], material='resourcefulbees:netherrack_bee_nest', writer_chunk=[x, z]))
        source.update(requests=requests, fresh_full_events=[list(cell) for cell in chosen], native_dependencies=[[-52, -52]],
                      before_read=snapshot(**before), after_read=snapshot(**before),
                      population_witness=dict(covered_halo_holders=len(halo), missing_halo_holders=[], region_write_observed=True,
                                              native_nest_feature=dict(placed_registered=True, configured_id='resourcefulbees:configured_nether_nests',
                                                                       biome_bindings=dict.fromkeys(c.PALETTE, True))),
                      native_write_trace=dict(observer_ran=True, feature_writes=len(origins), structure_writes=len(structures), origins=origins),
                      excluded_structures=structures, unattributed=[], chunks=rows)
    lines.append(close_line(source))
    return plan, source, lines


def replay(plan, source, lines, *, world_seed=c.SEED):
    return c.runtime_result(plan, source, RUN, source['mode'], '\n'.join(lines), SOURCES, world_seed=world_seed)


def raw_args(*args):
    return b''.join(map(raw, args))


def archived(plan, source, lines, java_args):
    data = dict.fromkeys(RUNNER['REPLAY_FILES'], b'')
    data.update({'protocol.json': c.protocol_bytes(source['world_seed']), 'nether-plan.json': plan, 'nether-source.json': raw(source),
                 'client.log': ('\r\n'.join(lines) + '\r\n').encode(), 'java.args': java_args,
                 'desktop.txt': b'Private child PID: 27\r\nPrivate child exit: 0\r\n'})
    proof = dict(files={k: c.sha(v) for k, v in data.items()}, exit_code=0, run_id=RUN, mode=source['mode'],
                 code_sources=SOURCES, protocol_sha256=source['protocol_sha256'])
    return data, proof


class NetherContractTest(unittest.TestCase):
    def test_frozen_protocol_and_mask_edges(self):
        protocol = c.D['load'](c.protocol_bytes())
        self.assertEqual(protocol['nests']['scout_offsets_xz'], [2, 6, 10, 14])
        self.assertEqual(protocol['nests']['scout_y'], [32, 64, 96])
        plan, _, _ = fixture_plan('census')
        p, chosen, halo = c.replay_plan(plan, RUN, 'census')
        self.assertEqual(p['frame'][0], [-48, -48])
        self.assertEqual(p['frame'][-1], [47, 47])
        self.assertEqual(p['rows'][-2]['wastes_masks'][-1], 0x07FF)  # 35/48 excluded
        self.assertEqual(p['rows'][-1]['wastes_masks'][-1], 0x87FF)  # 36/48 included
        self.assertEqual(len(chosen), 128)
        self.assertIn((-49, -49), halo)
        self.assertLessEqual(len(halo), 1152)

    def test_bad_scout_order_mask_palette_and_truncation(self):
        plan, _, _ = fixture_plan('scout')
        cases = [
            (lambda p: p['rows'].reverse(), 'wrong scout cell/order'),
            (lambda p: p['rows'][0]['wastes_masks'].__setitem__(2, 0x07FF), 'mask disagrees'),
            (lambda p: p['rows'][0]['layers'][0].__setitem__(0, 5), 'palette value'),
            (lambda p: p['rows'].pop(), 'incomplete XYZ scout'),
        ]
        for alter, error in cases:
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                data = json.loads(plan)
                alter(data)
                c.replay_plan(raw(data), RUN, 'scout')

    def test_scout_does_not_draw_or_publish_manifest(self):
        plan, source, lines = fixture_run('scout')
        report, sample = replay(plan, source, lines)
        self.assertEqual((report['status'], report['frame_chunks'], report['xyz_queries']), ('scouted', 130, 442368))
        self.assertIsNone(sample)
        with self.assertRaisesRegex(ValueError, 'plan header'):
            c.replay_plan(plan, RUN, 'census')
        data = json.loads(plan)
        data['mode'] = 'census'
        with self.assertRaisesRegex(ValueError, 'wrong ranked targets'):
            c.replay_plan(raw(data), RUN, 'census')
        source['chunks'] = []
        with self.assertRaisesRegex(ValueError, 'unexpected fields'):
            replay(plan, source, lines)

    def test_zero_visible_does_not_excuse_holders_requests_or_ticks(self):
        cases = [('before', 'holders', 'updating'), ('before', 'holders', 'pending_unloads'),
                 ('before', 'holders', 'pending_generation'), ('after_scout', 'holders', 'has_tickets'),
                 ('after_scout', 'events', 'provider_entries'), ('after_freeze', 'events', 'holder_entries'),
                 ('after_freeze', 'events', 'disk_load_events'), ('after_freeze', 'clock', 'overworld_game_time')]
        for phase, group, field in cases:
            plan, source, lines = fixture_run('scout')
            source[phase][group][field] = 1
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, field):
                replay(plan, source, lines)

    def test_early_unavailable_requires_the_measured_rejection(self):
        early = base('scout', 'unavailable') | dict(reason='preloaded_or_requested', before=snapshot(holders=dict(updating=1)))
        self.assertEqual(replay(None, early, [close_line(early)]), (dict(status='unavailable', reason='preloaded_or_requested'), None))
        early['before']['holders']['updating'] = 0
        with self.assertRaisesRegex(ValueError, 'lacks measured activity'):
            replay(None, early, [close_line(early)])
        early.update(reason='missed_zero_tick_window', after_scout=snapshot(clock=dict(server_tick=1)))
        self.assertIsNone(replay(None, early, [close_line(early)])[1])
        plan, source, lines = fixture_run('census')
        source = {k: source[k] for k in base('census', 'observed').keys() | set(c.BOOTSTRAP) | {'plan_sha256'}}
        source.update(status='unavailable', reason='preloaded_or_requested', after_freeze=snapshot(holders=dict(updating=1)))
        self.assertIsNone(replay(plan, source, [lines[0], close_line(source)])[1])

    def test_short_frame_is_unavailable_without_redraw(self):
        for mode in ('scout', 'census'):
            plan, source, lines = fixture_run(mode, 127)
            report, sample = replay(plan, source, lines)
            self.assertIsNone(sample)
            self.assertEqual((report['status'], report['reason'], report['frame_chunks']), ('unavailable', 'short_frame', 127))
            data = json.loads(plan)
            data['selected'] = data['frame']
            with self.assertRaisesRegex(ValueError, 'wrong ranked targets'):
                c.replay_plan(raw(data), RUN, mode)

    def test_native_requests_must_follow_exact_same_run_freeze(self):
        plan, source, lines = fixture_run('census')
        cases = [[lines[1], lines[0], lines[2]], lines[1:], lines[:1] + lines[2:],
                 [lines[0], lines[1] + 'unbound-suffix', lines[2]], [*lines, lines[2]],
                 [lines[0], lines[1].replace(RUN, 'other-run'), lines[2]]]
        for markers in cases:
            with self.subTest(markers=markers), self.assertRaisesRegex(ValueError, 'sentinels|no complete scout'):
                replay(plan, source, markers)
        source['plan_sha256'] = 'f' * 64
        with self.assertRaisesRegex(ValueError, 'frozen plan digest mismatch'):
            replay(plan, source, lines)

    def test_native_dependency_halo_and_same_instance_full_are_required(self):
        cases = [
            (lambda p: p['requests'][0].__setitem__('returned', 'minecraft:biomes'), 'wrong requested or returned'),
            (lambda p: p['requests'].reverse(), 'wrong requested or returned'),
            (lambda p: p['fresh_full_events'].pop(), 'missing same-instance native FULL event'),
            (lambda p: p['native_dependencies'].append(p['requests'][0]['chunk']), 'wrong native dependency audit'),
            (lambda p: p['after_read']['events'].__setitem__('disk_load_events', 1), 'unexpected activity'),
            (lambda p: p['after_read']['events'].__setitem__('provider_entries', 9999), 'unexpected activity'),
        ]
        for alter, error in cases:
            plan, source, lines = fixture_run('census')
            alter(source)
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                replay(plan, source, lines)

    def test_population_gate_requires_each_live_witness(self):
        for failure in ('provider_entries', 'halo_holders', 'region_write'):
            plan, source, lines = fixture_run('census')
            witness = source['population_witness']
            if failure == 'provider_entries':
                source['before_read']['events']['provider_entries'] -= 1
            elif failure == 'halo_holders':
                witness['covered_halo_holders'] -= 1
                witness['missing_halo_holders'] = [source['requests'][0]['chunk']]
            else:
                witness['region_write_observed'] = False
            source['after_read'] = source['before_read']
            with self.subTest(failure=failure), self.assertRaisesRegex(ValueError, 'missing native census witness: ' + failure):
                replay(plan, source, lines)
            for field in ('after_read', 'native_write_trace', 'chunks', 'excluded_structures', 'unattributed'):
                del source[field]
            source.update(status='unavailable', reason='unwitnessed_native_population')
            lines[-1] = close_line(source)
            outcome, sample = replay(plan, source, lines)
            self.assertIsNone(sample)
            self.assertEqual(outcome['population_failures'], [failure])

    def test_population_diagnostics_cannot_claim_unmeasured_coverage(self):
        plan, source, lines = fixture_run('census')
        witness = source['population_witness']
        witness['missing_halo_holders'] = [source['requests'][0]['chunk']]
        with self.assertRaisesRegex(ValueError, 'inconsistent halo holder witness'):
            replay(plan, source, lines)
        witness['missing_halo_holders'].clear()
        native = witness['native_nest_feature']
        native['placed_registered'] = False
        with self.assertRaisesRegex(ValueError, 'inconsistent native nest feature registration'):
            replay(plan, source, lines)
        native['placed_registered'] = True
        for field in ('after_read', 'native_write_trace', 'chunks', 'excluded_structures', 'unattributed'):
            del source[field]
        source.update(status='unavailable', reason='unwitnessed_native_population')
        lines[-1] = close_line(source)
        with self.assertRaisesRegex(ValueError, 'lacks a measured population failure'):
            replay(plan, source, lines)

    def test_legacy_archive_preserves_unmeasured_region_write_state(self):
        plan, source, lines = fixture_run('census')
        for field in ('population_witness', 'after_read', 'native_write_trace', 'chunks', 'excluded_structures', 'unattributed'):
            del source[field]
        source.update(status='unavailable', reason='unwitnessed_native_population', native_dependencies=[])
        source['before_read']['events']['holder_entries'] = 0
        lines[-1] = close_line(source)
        with self.assertRaisesRegex(ValueError, 'population_witness'):
            replay(plan, source, lines)
        outcome, sample = c.runtime_result(plan, source, RUN, 'census', '\n'.join(lines), SOURCES, legacy_population=True)
        self.assertIsNone(sample)
        self.assertNotIn('population_failures', outcome)
        self.assertEqual(outcome['reason'], 'unwitnessed_native_population')

    def test_provenance_must_agree_with_final_landing(self):
        cases = [
            (lambda p: p['native_write_trace'].__setitem__('observer_ran', False), 'native write observer'),
            (lambda p: p['native_write_trace']['origins'].pop(), 'final rows differ'),
            (lambda p: p['native_write_trace']['origins'][0].__setitem__('feature_chunk', [200, 200]), 'unwitnessed feature writer'),
            (lambda p: p['chunks'][0]['nests'][0]['pos'].__setitem__(1, 256), 'not a selected landing'),
            (lambda p: p['chunks'][0]['nests'][0].__setitem__('biome', 'minecraft:plains'), 'missing native Nether landing biome'),
        ]
        for alter, error in cases:
            plan, source, lines = fixture_run('census')
            alter(source)
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                replay(plan, source, lines)

    def test_unattributed_nest_never_yields_census_counts(self):
        plan, source, lines = fixture_run('census')
        row = source.pop('chunks')[0]['nests'][0]
        source['native_write_trace']['origins'].pop(0)
        source.update(status='unavailable', reason='unattributed_tier_one_nest', unattributed=[dict(pos=row['pos'], material=row['material'])])
        lines[-1] = close_line(source)
        self.assertIsNone(replay(plan, source, lines)[1])
        source['unattributed'].clear()
        with self.assertRaisesRegex(ValueError, 'missing or ambiguous native provenance'):
            replay(plan, source, lines)

    def test_only_complete_rows_include_true_empty_targets(self):
        for active in (False, True):
            plan, source, lines = fixture_run('census', nests=active)
            outcome, sample = replay(plan, source, lines)
            self.assertEqual(outcome['status'], 'observed')
            self.assertEqual(len(sample['data']['chunks']), 128)
            self.assertEqual(sum(bool(row['nests']) for row in sample['data']['chunks']), 2 if active else 0)
            manifest = c.manifest(sample, '1' * 64, ARTIFACTS)
            self.assertEqual(manifest['samples'][0]['receipt_sha256'], '1' * 64)
            source['chunks'].pop()
            with self.assertRaisesRegex(ValueError, 'missing, extra or reordered target rows'):
                replay(plan, source, lines)

    def test_shared_summary_preserves_native_nether_landing_labels(self):
        plan, source, lines = fixture_run('census')
        source['chunks'][1]['nests'][0]['occupants'] = []
        _, modern_sample = replay(plan, source, lines)
        modern = c.manifest(modern_sample, '1' * 64, ARTIFACTS)

        # Exercise the common consumer with an independent frame and the Forge row shape.
        forge_frame = [[x, z] for z in range(16, 29) for x in range(16, 26)]
        forge_draw = c.D['selected_chunks'](forge_frame, c.DRAW, c.COUNT)
        forge_rows = [dict(chunk=list(cell), nests=[]) for cell in forge_draw]
        for row, ffd_id in zip(forge_rows[:2], ('nether_wastes', 'crimson_forest'), strict=True):
            x, z = row['chunk']
            row['nests'].append(dict(pos=[16 * x, 64, 16 * z], biome='minecraft:hell', ffd_biome=ffd_id,
                                     material='resourcefulbees:nest/netherrack/1', occupants=['resourcefulbees:example_bee']))
        forge_sample = modern_sample | dict(id='offline-forge', world='offline-forge-world', plan_sha256='2' * 64,
                                            receipt_sha256='3' * 64, generator='ffd_modern_nether',
                                            data=modern_sample['data'] | dict(frame=forge_frame, chunks=forge_rows))
        forge_platform = c.D['FORGE']
        forge = dict(schema=c.D['SCHEMA'], platform=forge_platform, world_seed=c.SEED, protocol_sha256=c.PROTOCOL_SHA,
                     artifacts=c.D['PINS'][forge_platform] | {'rb': '4' * 64,
                     'vanilla_server': c.D['FORGE_HOST_JARS']['vanilla_server']}, samples=[forge_sample])
        stratum, = c.D['summarize'](forge, modern)['strata']
        self.assertEqual(stratum['comparison'], 'descriptive_pair')
        for value in (stratum['forge'], stratum['reference']):
            self.assertEqual((value['units'], value['count'], value['focal_count'], value['rate_per']), (128, 2, 1, 100))
        self.assertEqual(stratum['forge']['by_observed_biome'], {'minecraft:hell [nether_wastes]': 1, 'minecraft:hell [crimson_forest]': 1})
        self.assertEqual(stratum['reference']['by_observed_biome'], {'minecraft:nether_wastes': 1, 'minecraft:crimson_forest': 1})
        self.assertEqual(stratum['reference']['empty_nests'], 1)
        self.assertEqual(stratum['reference']['initial_occupants'], 1)
        forge_rows[0]['nests'][0]['biome'] = 'minecraft:nether_wastes'
        with self.assertRaisesRegex(ValueError, 'FFD wastes must project to minecraft:hell'):
            c.D['summarize'](forge, modern)
        forge_rows[0]['nests'][0]['biome'] = 'minecraft:hell'
        source['chunks'][0]['nests'][0]['ffd_biome'] = 'nether_wastes'
        with self.assertRaisesRegex(ValueError, 'unexpected fields'):
            replay(plan, source, lines)

    def test_child_exit_requires_one_complete_ordered_ascii_pair(self):
        check = RUNNER['child_exit_record']
        pid = b'Private child PID: 27\r\n'
        exited = b'Private child exit: 0\r\n'
        self.assertTrue(check(b'Input desktop: Default\r\n' + pid + exited, 0))
        self.assertTrue(check((pid + exited).replace(b'\r\n', b'\n'), 0))
        self.assertTrue(check(pid + b'Private child exit: 124\n', 124))
        for logfile, code in (
            (exited, 0), (pid, 0), (pid + exited, None), (pid + exited, False),
            (pid + exited, 124), (pid + b'Private child exit: 259\r\n', 259),
            (pid + pid + exited, 0), (pid + exited + exited, 0), (exited + pid, 0),
            (pid + exited + b'Private child exit: invalid\r\n', 0),
            (b'Private child PID: 0\r\n' + exited, 0), (b'Private child PID: 4294967296\r\n' + exited, 0),
            (pid + b'Private child exit: 00\n', 0), (pid + b'Private child exit: 0 \n', 0),
            (pid + b'Private child exit: 0\r', 0), (pid + b'Private child exit: 0', 0),
        ):
            with self.subTest(logfile=logfile, code=code):
                self.assertFalse(check(logfile, code))

    def test_bound_archives_and_pins_only_in_memory(self):
        plan, source, lines = fixture_run('scout')
        data, proof = archived(plan, source, lines, raw_args(DEV_MAIN))  # Historical pilot had no seed property or receipt field.
        files = proof['files']
        runner_replay = RUNNER['replay']
        with patch.dict(runner_replay.__globals__, read=lambda path: data[path.name]):
            path = PureWindowsPath('D:/mock')
            self.assertTrue(RUNNER['child_exited'](path / 'desktop.txt', proof['exit_code']))
            self.assertEqual(runner_replay(path, proof)[0]['status'], 'scouted')
            for name in ('protocol.json', 'java.args', 'nether-source.json', 'client.log', 'nether-plan.json', 'desktop.txt'):
                with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'changed bound evidence'):
                    runner_replay(PureWindowsPath('D:/mock'), proof | {'files': files | {name: '9' * 64}})
            for name in ('protocol.json', 'nether-source.json', 'client.log'):
                with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'missing bound archive members'):
                    runner_replay(PureWindowsPath('D:/mock'), proof | {'files': {k: v for k, v in files.items() if k != name}})
        RUNNER['check_artifacts'](ARTIFACTS)
        for name in ARTIFACTS:
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'wrong pinned native artifacts'):
                RUNNER['check_artifacts'](ARTIFACTS | {name: '9' * 64})


    def test_multiseed_protocol_has_only_the_frozen_decimal_bytes_changed(self):
        pilot = c.protocol_bytes()
        pilot_json = c.D['load'](pilot)
        self.assertEqual(pilot_json['world_seed'], 1313166164)
        for seed, pin in MULTISEED:
            with self.subTest(seed=seed):
                payload = c.protocol_bytes(seed)
                marker = f'  "world_seed": {seed},'.encode('ascii')
                self.assertEqual(payload.count(marker), 1)
                self.assertEqual(payload.replace(marker, b'  "world_seed": 1313166164,', 1), pilot)
                self.assertEqual(c.sha(payload), pin)
                self.assertEqual(c.D['load'](payload), pilot_json | {'world_seed': seed})
        for unsupported in (False, 0.0, 1, '0'):
            with self.subTest(unsupported=unsupported), self.assertRaisesRegex(ValueError, 'not a pre-registered'):
                c.protocol_bytes(unsupported)

    def test_cli_requires_an_explicit_matching_seed_sha_pair_and_nonpilot_replay_pin(self):
        calls = []
        main = RUNNER['main']
        runtime = ['--compile-only', '--client-jar', 'D:/fixed.jar']
        verify = ['--verify-receipt', 'D:/mock/receipt.json']
        _, wrong_pin = MULTISEED[1]
        with patch.dict(main.__globals__, os=SimpleNamespace(name='nt'),
                        compile_only=lambda args: calls.append(args.world_seed) or 0,
                        verify=lambda path, expected: calls.append(expected) or 0):
            for args in (runtime + ['--world-seed', '0'], runtime + ['--expected-protocol-sha256', wrong_pin],
                         runtime + ['--world-seed', '0', '--expected-protocol-sha256', wrong_pin],
                         runtime + ['--world-seed', '1', '--expected-protocol-sha256', wrong_pin],
                         verify + ['--expected-protocol-sha256', '9' * 64], verify + ['--world-seed', '0'],
                         verify + ['--java-home', 'D:/mock']):
                with self.subTest(args=args), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as error:
                    main(args)
                self.assertEqual(error.exception.code, 2)
            self.assertEqual(calls, [])
            self.assertEqual(main(runtime), 0)
            for seed, pin in MULTISEED:
                self.assertEqual(main(runtime + ['--world-seed', str(seed), '--expected-protocol-sha256', pin]), 0)
                self.assertEqual(main(verify + ['--expected-protocol-sha256', pin]), 0)
            self.assertEqual(main(verify), 0)
        self.assertEqual(calls, [c.SEED, *MULTISEED[0], *MULTISEED[1], c.PROTOCOL_SHA])

    def test_modern_multiseed_still_needs_a_native_frame_zero_fence_and_all_128_rows(self):
        for seed, pin in MULTISEED:
            with self.subTest(seed=seed):
                plan, source, lines = fixture_run('census', nests=False, world_seed=seed)
                outcome, sample = replay(plan, source, lines, world_seed=seed)
                self.assertEqual(outcome['status'], 'observed')  # Synthetic zero; this is not a game receipt.
                manifest = c.manifest(sample, '1' * 64, ARTIFACTS, world_seed=seed)
                self.assertEqual((manifest['world_seed'], manifest['protocol_sha256']), (seed, pin))
                chunks = manifest['samples'][0]['data']['chunks']
                self.assertEqual(len(chunks), 128)
                self.assertTrue(all(row['nests'] == [] for row in chunks))
                with self.assertRaisesRegex(ValueError, 'missing, extra or reordered target rows'):
                    replay(plan, source | {'chunks': chunks[1:]}, lines, world_seed=seed)
                with self.assertRaisesRegex(ValueError, 'missing, extra or reordered target rows'):
                    replay(plan, source | {'chunks': [chunks[1], chunks[0], *chunks[2:]]}, lines, world_seed=seed)
                with self.assertRaises(ValueError):
                    replay(plan, source | {'before': snapshot(clock={'server_tick': 1})}, lines, world_seed=seed)
                short = fixture_run('census', eligible=127, world_seed=seed)
                outcome, sample = replay(*short, world_seed=seed)
                self.assertEqual((outcome['status'], outcome['reason'], sample), ('unavailable', 'short_frame', None))

    def test_rehashed_evidence_cannot_swap_protocol_java_plan_or_live_identity(self):
        seed, pin = MULTISEED[0]
        other, other_pin = MULTISEED[1]
        plan, source, lines = fixture_run('census', nests=False, world_seed=seed)
        seed_arg = f'-Drb26.nether.world_seed={seed}'
        pin_arg = f'-Drb26.nether.protocol_sha256={pin}'
        args = raw_args(seed_arg, pin_arg, DEV_MAIN)
        data, proof = archived(plan, source, lines, args)
        proof['world_seed'] = seed
        runner_replay = RUNNER['replay']
        path = PureWindowsPath('D:/mock')
        other_plan, _, _ = fixture_plan('census', world_seed=other)
        relinked = raw(source | {'plan_sha256': c.sha(other_plan)})
        relogged = data['client.log'].replace(c.sha(plan).encode(), c.sha(other_plan).encode())
        changed_rule = data['protocol.json'].replace(b'"draw_count": 128', b'"draw_count": 127', 1)
        self.assertNotEqual(changed_rule, data['protocol.json'])
        with patch.dict(runner_replay.__globals__, read=lambda p: data[p.name]):
            self.assertEqual(runner_replay(path, proof, world_seed=seed)[0]['status'], 'observed')
            with self.assertRaisesRegex(ValueError, 'receipt seed/SHA'):
                runner_replay(path, proof)  # Replay defaults to the pilot, never to whatever is in the receipt.
            for changed in ({'world_seed': other}, {'world_seed': False}, {'protocol_sha256': other_pin}):
                with self.subTest(changed=changed), self.assertRaisesRegex(ValueError, 'receipt seed/SHA'):
                    runner_replay(path, proof | changed, world_seed=seed)
            with self.assertRaisesRegex(ValueError, 'receipt seed/SHA'):
                runner_replay(path, {k: v for k, v in proof.items() if k != 'world_seed'}, world_seed=seed)
        for changes, why in (
            ({'protocol.json': c.protocol_bytes(other)}, 'archived protocol does not match'),
            ({'protocol.json': changed_rule}, 'archived protocol does not match'),
            ({'java.args': raw_args(DEV_MAIN)}, 'archived Java launch seed/SHA'),
            ({'java.args': raw_args(seed_arg, f'-Drb26.nether.protocol_sha256={other_pin}', DEV_MAIN)}, 'archived Java launch seed/SHA'),
            ({'java.args': raw_args(seed_arg, seed_arg, pin_arg, DEV_MAIN)}, 'archived Java launch seed/SHA'),
            ({'java.args': raw_args(seed_arg, DEV_MAIN, pin_arg)}, 'archived Java launch seed/SHA'),
            ({'nether-plan.json': other_plan, 'nether-source.json': relinked, 'client.log': relogged}, 'wrong plan header'),
            ({'nether-source.json': raw(source | {'world_seed': other, 'protocol_sha256': other_pin})}, 'wrong JVM evidence identity'),
        ):
            altered = data | changes
            hashes = proof['files'] | {k: c.sha(v) for k, v in changes.items()}
            with self.subTest(members=tuple(changes), why=why), patch.dict(runner_replay.__globals__, read=lambda p: altered[p.name]):
                with self.assertRaisesRegex(ValueError, why):
                    runner_replay(path, proof | {'files': hashes}, world_seed=seed)


if __name__ == '__main__':
    unittest.main()
