"""R85 scout-to-window tests with synthetic archives and facsimile observers; no game boot."""

from contextlib import contextmanager, redirect_stderr
from io import BytesIO, StringIO
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import contract as C
import next_frame as N
import next_host as H
import next_window as W
from test_next_frame import Fixture, ORDER, PINS
from test_next_window_log import ABI, line

ROOT = H.archive_for_frame(W.FRAME)
FRAME = N.frozen_frame(W.FRAME)
REG = C.encode(N.registration(PINS, W.FRAME))
REG_SHA = C.sha(REG)
SEEDS = ('-4643745385026951088', '1496651921087552050')
OBSERVER_PINS = {'forge': '4' * 64, 'reference': '5' * 64}


def evidence(*hits, omit=()):
    blobs = {ROOT / 'registration.json': REG,
             W.OBSERVER / 'reference/protocol.json': (W.OBSERVER / 'reference/protocol.json').read_bytes()}
    for lane in ORDER:
        if lane in omit:
            continue
        f = Fixture(lane, hit=2 if lane in hits else None, frame_id=W.FRAME)
        receipt, read = f.evidence()
        folder = ROOT / lane
        audit = W.SCOUT_AUDIT[f.request['side']]
        platform_raw = C.encode({'test_fixture': lane})
        for name, raw in {'request.json': C.encode(f.request), 'receipt.json': receipt, audit: platform_raw,
                          'host.json': C.encode({'schema': N.schema('host'), 'lane': lane, 'common_sha256': C.sha(receipt),
                                                'command': [str(H.SCRATCH / 'fixture')], 'cwd': str(H.SCRATCH / H.slots.SLOT),
                                                'forced': False, 'launch_called': True, 'published': True,
                                                'platform_files_sha256': {audit: C.sha(platform_raw)}})}.items():
            blobs[folder / name] = raw
        for name, limit in N.FILES.items():
            blobs[folder / name] = read(name, limit)
    return blobs


@contextmanager
def archive(blobs):
    directories = {ROOT} | {p.parent for p in blobs if p.is_relative_to(ROOT)}

    def check_dir(path, _mode=None):
        if path not in directories:
            raise FileNotFoundError(path)

    def read(path, limit):
        if path not in blobs:
            raise FileNotFoundError(path)
        raw = blobs[path]
        assert 0 < len(raw) <= limit
        return raw

    def resolve(path, strict=False):
        if path not in blobs and path not in directories and strict:
            raise FileNotFoundError(path)
        return path

    with patch.object(N, 'read_file', read), patch.object(N, 'plain', check_dir), patch.object(Path, 'resolve', resolve):
        yield


def paired(blobs):
    with archive(blobs):
        return W.paired_terrain(REG_SHA, root=ROOT)


def observer_bytes(side, paired=True, host_markers=True):
    jar = BytesIO()
    forge = side == 'forge'
    prefix = 'com/teamresourceful/resourcefulbees/smoke/openworldloosebee/' if forge else 'rb26/openworldloose/'
    main = 'LooseBeeRecorder' if forge else 'LooseBeeObserver'
    header = b'\xca\xfe\xba\xbe\x00\x00\x00' + bytes([52 if forge else 69])
    tags = W.PLAN[side].encode('ascii') + b' world_seed terrain_pair_sha256' if paired else b'/v1'
    with ZipFile(jar, 'w') as z:
        z.writestr(prefix + 'NativeJoinPath.class', header)
        if forge:
            z.writestr(prefix + main + '.class', header + b'RB_LOOSE_WINDOW PLAN_FROZEN {} {} {}')
            z.writestr(prefix + 'ForgeObserverPlan.class', header + tags)
            z.writestr(prefix + main + '$Window.class', header + b'func_82737_E func_184103_al RB_LOOSE_WINDOW WINDOW_COMPLETE {} {}')
        else:
            start = b'RB26_LOOSE_WINDOW PLAN_FROZEN {} {}' + (b' {}' if host_markers else b'')
            end = b'RB26_LOOSE_WINDOW WINDOW_COMPLETE {}' + (b' {}' if host_markers else b'')
            z.writestr(prefix + main + '.class', header + tags + start)
            z.writestr(prefix + main + '$Window.class', header + end)
            z.writestr('META-INF/neoforge.mods.toml', 'rb26_open_world_loose_bee_smoke')
    return jar.getvalue()


def argv_capture(*args):
    raw, err = BytesIO(), StringIO()
    with patch.object(sys, 'stdout', SimpleNamespace(buffer=raw)), redirect_stderr(err):
        code = W.main(list(map(str, args)))
    return code, raw.getvalue(), err.getvalue()


def witness(side, plan_raw, *, bat=True):
    # Synthetic complete recorder window; it cannot certify human operation or pair acceptance.
    constants = W.observer_contract(side)
    plan = C.decode(plan_raw, 8192, 'fixture plan')
    seed = int(plan['world_seed'])
    forge = side == 'forge'
    if forge:
        runtime = {'forge': constants['FORGE'], 'ffd_sha256': constants['FFD_SHA'], 'port_sha256': plan['port_sha256'],
                   'probe_sha256': plan['probe_sha256'], 'host': 'integrated', 'seed': seed, 'dimension': 0,
                   'preset': 'normal', 'active_mods': sorted(constants['MODS'] | constants['BUILTINS'])}
    else:
        runtime = {'baseline': 'source-rebuild-26.3', 'seed': seed, 'dimension': 'minecraft:overworld',
                   'preset': 'normal', 'host': 'integrated', 'active_mods': constants['MODS26'],
                   'rb_code_source': 'file:/fixture/26/build/classes/java/main/',
                   'loaded_sha256': {k: constants['PINS26'][k] for k in ('patched', 'neoforge')} | {'probe': plan['probe_sha256']}}
    anchor = plan['anchor']
    player = {'uuid': '73ccb439-3e01-4e26-b788-dfef5bf41145', 'position': [anchor[0] + .25, anchor[1], anchor[2] + .75],
              'view_distance': 10, 'biome': N.PLAINS}
    sighting = {'uuid': 'f39f5ff8-1320-43c8-9aa0-faad49a3a13c', 'tick': 1400, 'pos': anchor, 'biome': N.PLAINS,
                'species': 'minecraft:bat', 'stack': constants['STACK' if forge else 'STACK26'],
                'cancelled': False, 'end': 'same_alive'}
    result = {'schema': constants['WITNESS' if forge else 'WITNESS26'], 'run_id': plan['run_id'], 'world': plan['world'],
              'plan_sha256': C.sha(plan_raw), 'status': 'COMPLETE', 'error': None, 'runtime': runtime, 'player': player,
              'start_day_tick': 112, 'warmup_residents': 0, 'ticks': [[n, n + 1] for n in range(200, 7400)],
              'joins': [sighting] if bat else []}
    if not forge:
        player['simulation_distance'] = 10
        result.update({k: plan[k] for k in ('protocol_sha256', 'scout_sha256')})
    return C.encode(result)


class NextWindowTests(unittest.TestCase):
    def test_distinct_projections_for_both_signed_seeds_and_only_earliest_dual_anchor(self):
        combinations = (ORDER, ORDER[2:])
        for index, hits in enumerate(combinations, 1):
            with self.subTest(index=index):
                blobs = evidence(*hits)
                replay, pair = paired(blobs)
                self.assertEqual(replay['status'], W.SCOUT_READY)
                self.assertEqual((pair['seed_index'], pair['world_seed']), (index, SEEDS[index - 1]))
                self.assertNotEqual(pair['selected']['forge']['anchor'], pair['selected']['reference']['anchor'])
                for lane, row in pair['lanes'].items():
                    self.assertEqual(row['host_sha256'], C.sha(blobs[ROOT / lane / 'host.json']))
                payload = W.bound_plans(pair, OBSERVER_PINS)
                self.assertEqual(payload, W.bound_plans(pair, dict(reversed(OBSERVER_PINS.items()))))
                pair_sha = C.sha(payload['terrain-pair'])
                queue = C.decode(payload['queue'], 8192, 'queue')
                self.assertEqual((queue['status'], queue['order'], queue['input_mode']),
                                 ('PAIR_PLANS_BOUND_NOT_OBSERVED', list(N.SIDES), 'human-visible'))
                self.assertNotEqual(queue['runs']['forge']['world'], queue['runs']['reference']['world'])
                for side in N.SIDES:
                    raw = payload[side + '-plan']
                    plan = W.observer_contract(side)['check_paired_plan'](raw, SEEDS[index - 1], pair_sha)
                    self.assertEqual(plan['anchor'], pair['selected'][side]['anchor'])
                    self.assertEqual(plan['probe_sha256'], OBSERVER_PINS[side])
                    self.assertEqual(plan['survey'], {'cells': 52, 'focal_cells': 39})
                    self.assertEqual(C.sha(raw), queue['runs'][side]['plan_sha256'])
                    if side == 'forge':
                        self.assertEqual(plan['port_sha256'], PINS['forge_port'])
                    else:
                        self.assertEqual(plan['scout_sha256'], C.sha(blobs[ROOT / f's{index:02d}-reference' / 'terrain.json']))

    def test_incomplete_matrices_and_two_hits_across_seeds_cannot_emit(self):
        for blobs, status, code in ((evidence(*ORDER[:2], omit=ORDER[2:]), 'FRAME_INCOMPLETE_NOT_OBSERVED', 3),
                                    (evidence(ORDER[0], ORDER[2]), 'FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED', 4)):
            with self.subTest(status=status), archive(blobs):
                run = ('--registration-sha256', REG_SHA)
                result, output, error = argv_capture('emit', *run, '--part', 'forge-plan', '--forge-port-jar', 'unused.jar',
                    '--forge-observer-jar', 'unused.jar', '--forge-observer-sha256', '0' * 64,
                    '--reference-observer-jar', 'unused.jar', '--reference-observer-sha256', '0' * 64)
                self.assertEqual((result, output), (code, b''))
                self.assertIn(status, error)

    def test_tampered_request_host_and_platform_audit_rejected_on_all_successful_lanes(self):
        for file, message in (('request.json', 'request bytes'), ('host.json', 'normal host audit'),
                              ('reference-audit.json', 'Changed side audit')):
            with self.subTest(file=file):
                blobs = evidence(*ORDER)
                path = ROOT / ORDER[2] / file  # Not selected: all four lanes remain bound.
                blobs[path] = (blobs[path].replace(b'"published": true', b'"published": false') if file == 'host.json'
                               else blobs[path] + b' ')
                with self.assertRaisesRegex(C.ContractError, message):
                    paired(blobs)
        blobs = evidence(*ORDER)
        path = ROOT / ORDER[0] / 'host.json'
        host = C.decode(blobs[path], H.HOST_LIMIT, 'host fixture')
        del host['platform_files_sha256'][W.SCOUT_AUDIT['forge']]
        blobs[path] = C.encode(host)
        with self.assertRaisesRegex(C.ContractError, 'Missing side-specific'):
            paired(blobs)

    def test_tampered_terrain_and_wrong_registration_never_promote(self):
        blobs = evidence(*ORDER)
        blobs[ROOT / ORDER[0] / 'terrain.json'] += b' '
        replay, pair = paired(blobs)
        self.assertEqual(replay['lanes'][ORDER[0]]['status'], 'REJECTED')
        self.assertIsNone(pair)
        with archive(blobs), self.assertRaisesRegex(C.ContractError, 'Registration SHA-256'):
            W.paired_terrain('0' * 64, root=ROOT)

    def test_observer_jar_hash_side_and_v2_payload_are_independent(self):
        path = H.VALIDATION / 'inputs/fixture.jar'
        for side in N.SIDES:
            other = 'reference' if side == 'forge' else 'forge'
            observer = observer_bytes(side)
            with archive({path: observer}):
                W.observed_artifact(path, C.sha(observer), side)
                with self.assertRaisesRegex(C.ContractError, 'observer SHA-256 differs'):
                    W.observed_artifact(path, 'f' * 64, side)
                with self.assertRaisesRegex(ValueError, 'observer payload'):
                    W.observed_artifact(path, C.sha(observer), other)
            legacy = observer_bytes(side, paired=False)
            with archive({path: legacy}), self.assertRaisesRegex(C.ContractError, 'v2 observer ABI absent'):
                W.observed_artifact(path, C.sha(legacy), side)
        wrong_markers = observer_bytes('reference', host_markers=False)
        with archive({path: wrong_markers}), self.assertRaisesRegex(C.ContractError, 'PID and raw witness hash'):
            W.observed_artifact(path, C.sha(wrong_markers), 'reference')
        _, pair = paired(evidence(*ORDER))
        for bad in (OBSERVER_PINS | {'forge': PINS['forge_probe']}, OBSERVER_PINS | {'reference': OBSERVER_PINS['forge']}):
            with self.assertRaisesRegex(C.ContractError, 'distinct'):
                W.bound_plans(pair, bad)

    def test_port_check_occurs_before_observer_or_plan_output(self):
        blobs = evidence(*ORDER)
        with archive(blobs), patch.object(N, 'check_jar', side_effect=C.ContractError('fixture: Port mismatch')) as check, \
                patch.object(W, 'observed_artifact') as observer:
            path = H.VALIDATION / 'inputs/wrong-port.jar'
            code, out, err = argv_capture('emit', '--part', 'queue', '--registration-sha256', REG_SHA, '--forge-port-jar', path,
                    '--forge-observer-jar', 'unused.jar', '--forge-observer-sha256', OBSERVER_PINS['forge'],
                    '--reference-observer-jar', 'unused.jar', '--reference-observer-sha256', OBSERVER_PINS['reference'])
            self.assertEqual((code, out), (2, b''))
            self.assertIn('Port mismatch', err)
            check.assert_called_once_with(path, PINS['forge_port'], 'frozen Forge Port')
            observer.assert_not_called()

    def test_synthetic_zero_with_positive_control_does_not_accept_host_or_pair(self):
        for index, hits in enumerate((ORDER, ORDER[2:]), 1):
            _, pair = paired(evidence(*hits))
            payload = W.bound_plans(pair, OBSERVER_PINS)
            for side in N.SIDES:
                with self.subTest(side=side, seed=SEEDS[index - 1]):
                    raw = payload[side + '-plan']
                    stream = witness(side, raw)
                    verdict = W.check_witness(pair, payload, side, raw, stream)
                    self.assertEqual(verdict['scope'], 'RAW_RECORDER_ONLY')
                    self.assertEqual(verdict['recorder']['status'], 'OBSERVED')
                    self.assertEqual(verdict['recorder']['data']['arrivals'], [])
                    self.assertEqual(verdict['recorder']['confirmed_native_bat_joins'], 1)
                    self.assertIs(verdict['human_host_acceptance'], False)
                    self.assertIs(verdict['paired_acceptance'], False)
                    with self.assertRaisesRegex(C.ContractError, 'canonical byte projection'):
                        W.check_witness(pair, payload, side, raw + b' ', stream)
                    control = W.check_witness(pair, payload, side, raw, witness(side, raw, bat=False))
                    self.assertEqual(control['recorder']['status'], 'UNAVAILABLE')
                    self.assertNotIn('data', control['recorder'])


    def test_same_frozen_run_can_bind_console_without_accepting_human_or_pair(self):
        _, pair = paired(evidence(*ORDER))
        payload = W.bound_plans(pair, OBSERVER_PINS)
        for side in N.SIDES:
            with self.subTest(side=side):
                raw = payload[side + '-plan']
                run = C.decode(raw, 8192, 'fixture plan')['run_id']
                stream = witness(side, raw)
                pid = 14232
                log = (line(side, f'PLAN_FROZEN {run} {C.sha(raw)} {pid}', thread=ABI[side][3])
                       + line(side, f'WINDOW_START {run} 200')
                       + line(side, f'WINDOW_COMPLETE {run} {C.sha(stream)}'))
                verdict = W.check_witness(pair, payload, side, raw, stream, console_raw=log, expected_pid=pid)
                self.assertEqual(verdict['scope'], 'RAW_RECORDER_AND_LOG_ONLY')
                self.assertEqual(verdict['log']['status'], 'OBSERVER_LOG_MATCHED_ONLY')
                self.assertIs(verdict['human_host_acceptance'], False)
                self.assertIs(verdict['paired_acceptance'], False)
                with self.assertRaisesRegex(ValueError, 'observer log marker'):
                    W.check_witness(pair, payload, side, raw, stream, console_raw=log, expected_pid=pid + 1)
                with self.assertRaisesRegex(C.ContractError, 'Supply both'):
                    W.check_witness(pair, payload, side, raw, stream, console_raw=log)


if __name__ == '__main__':
    unittest.main()
