"""Offline contracts only: no fixture directories, slots, archives, JVMs, or launch."""

import argparse
import ctypes
from io import BytesIO
import json
import os
from pathlib import Path
import subprocess
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from nextReferenceHost import platform_reference as P
from nextReferenceHost import private_desktop as D

C, N = P.C, P.N
RUN = '98765432-aaaa-4bbb-8ccc-112233445566'
PID = 32109


def request(lane='s01-reference', probe='d' * 64, *, frame_id='next'):
    return N.request(N.frozen_frame(frame_id), 'a' * 64, {'reference_probe': probe}, lane)


def fixture(req):
    raw = C.encode(req)
    game = P.SLOT / 'game'
    tokens = ['-classpath', 'cached', '-Drb26.controller.game=' + game.as_posix(),
              '-Drb26.controller.profile=compact', '-Drb26.controller.scenes=01',
              'dev.test.Main', '--gameDir', game.as_posix(), '--offlineDeveloperMode', '--username', 'RB26_Controller']
    sources = {'rb_classes': P.BUILD / 'classes/java/main', 'rb_resources': P.BUILD / 'resources/main',
               'patched': P.BUILD / 'patched.jar', 'neoforge': P.BUILD / 'neoforge.jar',
               'olympus': P.BUILD / 'olympus.jar', 'probe': game / 'mods' / P.PROBE_NAME}
    plan = {'files': {'java.args': ''.join(json.dumps(token) + '\n' for token in tokens)},
            'environment': {'TMP': str(P.SLOT / 'tmp'), 'TEMP': str(P.SLOT / 'tmp')}}
    return P.Prepared(P.JAVA, P.CLIENT, P.PROBE, raw, b'synthetic-test-probe', N.PLATFORMS['reference']['fixed_sha256'],
                      b'{"synthetic":true}\n', sources, plan,
                      lambda args: ''.join(json.dumps(token) + '\n' for token in args), 'dev.test.Main')


def probe_zip(mod=P.PROBE_MOD, version='1.0.0', *, frame_id='next', embedded=None):
    out = BytesIO()
    with ZipFile(out, 'w') as jar:
        jar.writestr('META-INF/neoforge.mods.toml', f'[[mods]]\nmodId="{mod}"\nversion="{version}"\n')
        jar.writestr('test/Diagnostic.class', b'synthetic test bytes')
        if frame_id is not None:
            jar.writestr(P.FRAME_ENTRY, C.encode(N.frozen_frame(frame_id)) if embedded is None else embedded)
    return out.getvalue()


def native_fixture(prepared, req):
    req_sha = C.sha(prepared.request_raw)
    x, z = req['candidate_xz'][0]
    terrain = C.encode({'schema': N.schema('terrain'), 'request_sha256': req_sha, 'run_id': RUN,
        'candidates': [{'feet': [x, 67, z], 'biome': 'minecraft:plains', 'standing': 'dry_clear',
                         'cells': [{'pos': [px, 66, pz], 'biome': 'minecraft:plains'} for px, pz in N.columns((x, z))]}]})
    before, after = N.boundary(req, 1)
    source = C.encode({'schema': N.schema('source'), 'request_sha256': req_sha, 'run_id': RUN,
        'world': req['world'], 'save': req['scout_save'], 'seed': req['seed'], 'phase': req['phase'],
        'inputs_sha256': req['inputs_sha256'], 'before': before, 'after': after, 'terrain_sha256': C.sha(terrain)})
    log = b'\r\n'.join(marker.encode('ascii') for marker in N.markers(req, req_sha, {'run_id': RUN, 'pid': PID},
                                                                       C.sha(terrain), C.sha(source))) + b'\r\n'
    raw = {'terrain.json': terrain, 'source.json': source, 'jvm.log': log}
    rec = C.encode({'schema': N.schema('receipt'), 'request_sha256': req_sha, 'run_id': RUN, 'save': req['scout_save'],
        'status': 'COMPLETE', 'error': None, 'pid': PID, 'jvm_exit': 0, 'normal_exit': True, 'start_ms': 1, 'stop_ms': 2,
        'fresh_save': True, 'files_sha256': {name: C.sha(data) for name, data in raw.items()}})
    replay = N.replay_lane(req, rec, lambda name, _: raw[name])
    native = {'schema': N.schema('reference-runtime'), 'request_sha256': req_sha, 'run_id': RUN, 'pid': PID,
              'terrain_sha256': C.sha(terrain), 'source_sha256': C.sha(source), 'active_mods': P.MODS.copy(),
              'code_sources': {name: str(path) for name, path in prepared.sources.items()},
              'seed_readback': {'level': req['seed'], 'options': req['seed']}, 'reader_counts': {'centers': 1, 'columns': 52}}
    return raw, replay, native


class Contract(unittest.TestCase):
    def test_platform_arguments_and_both_requests(self):
        parser = argparse.ArgumentParser()
        P.add_arguments(parser)
        args = parser.parse_args([])
        self.assertIsNone(args.reference_probe_jar)  # derived from the registered request in prepare()
        self.assertEqual(args.reference_client_jar, P.CLIENT)
        for frame_id in N.FRAME_IDS:
            for lane in ('s01-reference', 's02-reference'):
                with self.subTest(frame_id=frame_id, lane=lane):
                    req = request(lane, frame_id=frame_id)
                    raw, fixed = P.check_request(req)
                    self.assertEqual(raw, C.encode(req))
                    self.assertEqual(fixed, N.PLATFORMS['reference']['fixed_sha256'])

    def test_request_rejects_legacy_seed_or_changed_device_pin(self):
        req = request(frame_id='bootstrap-followup')
        changes = [req | {'seed': '1313166164'}, req | {'max_wall_ms': 420000},
                   req | {'frame_sha256': N.frame_sha()}, req | {'frame_sha256': 'f' * 64},
                   req | {'candidate_xz': request()['candidate_xz']},
                   req | {'world': req['world'] | {'bonus_chest': True}},
                   req | {'inputs_sha256': req['inputs_sha256'] | {'rb': '9' * 64}}]
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                P.check_request(change)

    def test_requires_registered_new_mod(self):
        raw = probe_zip()
        frame_sha = N.frame_sha()
        with patch.object(P, 'read_local', return_value=raw):
            self.assertEqual(P.registered_probe(P.PROBE, C.sha(raw), frame_sha), raw)
            self.assertEqual(P.registered_probe(P.WORK / 'inputs' / P.PROBE_NAME, C.sha(raw), frame_sha), raw)
            with self.assertRaisesRegex(ValueError, 'registered SHA-256'):
                P.registered_probe(P.PROBE, '0' * 64, frame_sha)
            with self.assertRaisesRegex(ValueError, 'canonical reference probe'):
                P.registered_probe(P.PROBE.with_name('rb26-old.jar'), C.sha(raw), frame_sha)
        old = probe_zip('rb26_loose_bee_multiframe')
        with patch.object(P, 'read_local', return_value=old), self.assertRaisesRegex(ValueError, 'new reference'):
            P.registered_probe(P.PROBE, C.sha(old), frame_sha)

    def test_probe_is_bound_to_distinct_path_and_embedded_bytes(self):
        frame_id = 'bootstrap-followup'
        frame_sha = N.frame_sha(frame_id)
        followup = probe_zip(frame_id=frame_id)
        with patch.object(P, 'read_local', return_value=followup) as read:
            self.assertEqual(P.registered_probe(P.FOLLOWUP_PROBE, C.sha(followup), frame_sha), followup)
            for path, digest in ((P.PROBE, frame_sha), (P.FOLLOWUP_PROBE, N.frame_sha()),
                                 (P.FOLLOWUP_PROBE.parent / 'nested' / P.PROBE_NAME, frame_sha),
                                 (P.FOLLOWUP_PROBE.parent / '..' / P.FOLLOWUP_PROBE.parent.name / P.PROBE_NAME, frame_sha)):
                with self.subTest(path=path, digest=digest), self.assertRaisesRegex(ValueError, 'canonical reference probe'):
                    P.registered_probe(path, C.sha(followup), digest)
            read.assert_called_once_with(P.FOLLOWUP_PROBE, P.PROBE_MAX)
        # Even a matching whole-jar registration digest cannot make the old, missing,
        # noncanonical, or oversized embedded frame acceptable for the follow-up request.
        frozen = C.encode(N.frozen_frame(frame_id))
        for raw in (probe_zip(), probe_zip(frame_id=None), probe_zip(embedded=frozen + b'\n'),
                    probe_zip(embedded=b'x' * (P.FRAME_MAX + 1))):
            with patch.object(P, 'read_local', return_value=raw), self.assertRaisesRegex(ValueError, 'probe frame'):
                P.registered_probe(P.FOLLOWUP_PROBE, C.sha(raw), frame_sha)
        with patch.object(P, 'read_local', return_value=followup), self.assertRaisesRegex(ValueError, 'probe frame'):
            P.registered_probe(P.PROBE, C.sha(followup), N.frame_sha())

    def test_r85_rejects_r80_probe_even_with_its_actual_digest(self):
        raw = probe_zip(frame_id='bootstrap-followup')
        frame_sha = N.frame_sha(N.R85_FRAME)
        with patch.object(P, 'read_local', return_value=raw) as read:
            with self.assertRaisesRegex(ValueError, 'canonical reference probe'):
                P.registered_probe(P.FOLLOWUP_PROBE, C.sha(raw), frame_sha)
            read.assert_not_called()
            with self.assertRaisesRegex(ValueError, 'embedded reference probe frame'):
                P.registered_probe(P.PROBES[N.R85_FRAME], C.sha(raw), frame_sha)

    def test_prepare_defaults_to_request_frame_without_changing_the_cache(self):
        parser = argparse.ArgumentParser()
        P.add_arguments(parser)
        args = parser.parse_args([])
        fixed = N.PLATFORMS['reference']['fixed_sha256']
        with (patch.object(P, 'registered_probe', return_value=b'probe') as registered,
              patch.object(P, 'check_cache', return_value=(b'preflight', {}, {}, None, 'dev.test.Main')) as check):
            paths = (('next', P.PROBE), ('bootstrap-followup', P.FOLLOWUP_PROBE),
                     (N.R85_FRAME, P.WORK / 'inputs/r85-natural-spread' / P.PROBE_NAME))
            for frame_id, path in paths:
                req = request(frame_id=frame_id)
                prepared = P.prepare(args, req)
                self.assertEqual(prepared.probe_jar, path)
                self.assertEqual(prepared.request_raw, C.encode(req))
                registered.assert_called_with(path, req['inputs_sha256']['probe'], req['frame_sha256'])
                check.assert_called_with(P.JAVA, P.CLIENT, fixed)

    def test_stock_launcher_fixed_byte_pin(self):
        self.assertEqual(C.sha(D.launcher_source()), D.LAUNCHER_SHA)

    def test_environment_strips_unapproved_overrides(self):
        win = Path(os.environ.get('SYSTEMROOT', r'C:\WINDOWS'))
        self.assertTrue(win.is_dir())
        env = P.clean_env({'TMP': str(P.SLOT / 'tmp'), 'JAVA_TOOL_OPTIONS': ''}, {
            'SystemRoot': str(win), 'Path': 'danger', 'userprofile': 'danger', 'HTTP_PROXY': 'danger',
            'java_tool_options': 'danger', 'LWJGL_DLL': 'danger', 'OS': 'Windows_NT'})
        self.assertEqual(env['TMP'], str(P.SLOT / 'tmp'))
        self.assertEqual(env['JAVA_TOOL_OPTIONS'], '')
        self.assertEqual(env['PATH'].split(os.pathsep), [str(win / 'System32'), str(win)])
        for key in ('USERPROFILE', 'HTTP_PROXY', 'LWJGL_DLL'):
            self.assertNotIn(key, env)

    def test_launch_exact_properties_and_new_paths(self):
        req = request()
        prepared = fixture(req)
        sha = C.sha(prepared.request_raw)
        argv, files = P.launch_files(prepared, prepared.request_raw, sha, RUN, prepared.plan['environment'])
        self.assertEqual(files.keys(), P.STAGED_NAMES)
        self.assertEqual(files['game/request.json'], prepared.request_raw)
        self.assertEqual(files['game/mods/' + P.PROBE_NAME], prepared.probe_raw)
        self.assertEqual(argv, [str(P.JAVA / 'bin/java.exe'), '@' + str(P.SLOT / 'java.args')])
        tokens = [json.loads(row) for row in files['java.args'].splitlines()]
        self.assertEqual([a for a in tokens if a.startswith('-Drb')],
                         ['-Drb.r75.next.requestSha=' + sha, '-Drb.r75.next.run=' + RUN])
        self.assertEqual(tokens[tokens.index(prepared.main_class) - 2:tokens.index(prepared.main_class)],
                         ['-Drb.r75.next.requestSha=' + sha, '-Drb.r75.next.run=' + RUN])
        self.assertIn('--offlineDeveloperMode', tokens)
        self.assertNotIn('RB26_Controller', tokens)
        with self.assertRaisesRegex(ValueError, 'request bytes'):
            P.launch_files(prepared, prepared.request_raw + b' ', sha, RUN, {})
        with self.assertRaises(ValueError):
            P.launch_files(prepared, prepared.request_raw, sha, 'not-a-uuid', {})

    def test_runtime_binds_native_paths_seeds_hashes_mods_and_counts(self):
        req = request('s02-reference')
        prepared = fixture(req)
        raw, replay, native = native_fixture(prepared, req)
        self.assertEqual(P.verify_runtime(prepared, req, RUN, PID, raw, replay, C.encode(native)), native)
        changes = [native | {'pid': PID + 1}, native | {'pid': str(PID)}, native | {'terrain_sha256': 'b' * 64},
                   native | {'active_mods': native['active_mods'] | {'legacy': '1'}},
                   native | {'seed_readback': {'level': req['seed'], 'options': int(req['seed'])}},
                   native | {'reader_counts': {'centers': True, 'columns': 52}},
                   native | {'code_sources': native['code_sources'] | {'rb_resources': native['code_sources']['rb_classes']}}]
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                P.verify_runtime(prepared, req, RUN, PID, raw, replay, C.encode(change))

    def test_runtime_binds_both_common_markers_to_handle_pid(self):
        req = request()
        prepared = fixture(req)
        raw, replay, native = native_fixture(prepared, req)
        log = raw['jvm.log'].replace(str(PID).encode('ascii'), str(PID + 10).encode('ascii'))
        with self.assertRaisesRegex(ValueError, 'marker'):
            P.verify_runtime(prepared, req, RUN, PID, raw | {'jvm.log': log},
                             replay | {'log_sha256': C.sha(log)}, C.encode(native))

    def test_save_inventory_limit_and_names(self):
        req = request()
        level = {'path': 'level.dat', 'kind': 'file', 'bytes': 50}
        folder = {'path': 'region', 'kind': 'directory', 'bytes': 0}
        region = {'path': 'region/r.0.0.mca', 'kind': 'file', 'bytes': 4096}
        audit = P.inventory(req['scout_save'], [level, region, folder])
        self.assertEqual(audit['logical_bytes'], 4146)
        self.assertFalse(audit['contents_archived'])
        for rows in ([level, region], [level, level | {'path': 'LEVEL.DAT'}], [folder],
                     [level, folder, region | {'bytes': P.SAVE_LIMITS['file_bytes'] + 1}]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                P.inventory(req['scout_save'], rows)
        for name in ('../../old', 'dims/../x', 'dims//x', 'C:x', 'dims/CON.json', 'r/COM¹.log', 'abc\\x'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                P.validate_relative(name)

    def test_verify_rejects_unconfirmed_or_killed_child_before_disk(self):
        req = request()
        prepared = fixture(req)
        for child in (None, SimpleNamespace(pid=PID, returncode=0, kill_requested=True),
                      SimpleNamespace(pid=PID + 1, returncode=0, kill_requested=False),
                      SimpleNamespace(pid=PID, returncode=None, kill_requested=False)):
            with self.assertRaisesRegex(ValueError, 'naturally exited direct Java handle'):
                P.verify(prepared, {'_child': child}, req, RUN, PID, {}, {})

    def test_post_exit_audit_binds_launch_snapshot_and_common_native(self):
        req = request()
        prepared = fixture(req)
        raw, replay, native = native_fixture(prepared, req)
        native_raw = C.encode(native)
        env = prepared.plan['environment']
        req_sha = C.sha(prepared.request_raw)
        argv, files = P.launch_files(prepared, prepared.request_raw, req_sha, RUN, env)
        game, log = P.SLOT / 'game', P.SLOT / 'jvm.log'
        child = SimpleNamespace(pid=PID, returncode=0, kill_requested=False, input_desktop='Default',
                                private_desktop='WinSta0\\' + D.DESKTOP_PREFIX + '0' * 32, args=tuple(argv))
        file_id = SimpleNamespace(st_dev=1, st_ino=2)
        staged = {'_child': child, '_log_id': file_id, 'raw_dir': game, 'log': log, 'env': env, 'argv': argv, '_files': files}
        blobs = {game / 'terrain.json': raw['terrain.json'], game / 'source.json': raw['source.json'],
                 log: raw['jvm.log'], game / 'runtime.json': native_raw}
        save = P.inventory(req['scout_save'], [{'path': 'level.dat', 'kind': 'file', 'bytes': 4}])
        with (patch.object(P, 'check_staged_bytes') as checked,
              patch.object(P, 'canonical', return_value=file_id), patch.object(P, 'exists', return_value=False),
              patch.object(P, 'read_local', side_effect=lambda path, *a, **k: blobs[path]),
              patch.object(P, 'registered_probe', return_value=prepared.probe_raw) as registered,
              patch.object(P, 'inspect_save', return_value=save),
              patch.object(P, 'check_cache', return_value=(prepared.preflight_raw, prepared.sources))):
            extras = P.verify(prepared, staged, req, RUN, PID, raw, replay)
            checked.assert_called_once_with(staged, prelaunch=False)
            registered.assert_called_once_with(prepared.probe_jar, req['inputs_sha256']['probe'], req['frame_sha256'])
        self.assertEqual(extras.keys(), P.ARCHIVE.keys())
        self.assertEqual(extras['reference-runtime.json'], native_raw)
        self.assertEqual(extras['reference-options.txt'], P.OPTIONS)
        audit = C.decode(extras['reference-audit.json'], P.PREFLIGHT_MAX, 'audit test')
        self.assertEqual(audit['pid'], PID)
        self.assertEqual(audit['staged_files_sha256']['game/request.json'], req_sha)
        self.assertEqual(audit['common_files_sha256']['jvm.log'], C.sha(raw['jvm.log']))
        self.assertEqual(audit['files_sha256']['reference-runtime.json'], C.sha(native_raw))


class KernelHandle(unittest.TestCase):
    def child(self, codes, exit_code=0):
        state = SimpleNamespace(closed=[], timeouts=[], kills=[])
        def wait(handle, timeout):
            self.assertEqual(handle, 987)
            state.timeouts.append(timeout)
            return next(codes)
        def get_exit(handle, code):
            self.assertEqual(handle, 987)
            code._obj.value = exit_code
            return True
        def terminate(handle, code):
            state.kills.append((handle, code))
            return True
        api = {'wait': wait, 'get_exit': get_exit, 'terminate': terminate,
               'close_handle': lambda h: state.closed.append(h), 'close_desktop': lambda h: state.closed.append(h),
               'ct': ctypes, 'w': SimpleNamespace(DWORD=ctypes.c_uint32)}
        process = SimpleNamespace(pid=PID, process=987)
        return D.PrivateChild(api, ['java.exe'], process, 654, 'Default', 'private'), state

    def test_poll_timeout_then_confirmed_signaled_exit(self):
        child, state = self.child(iter((258, 258, 0)))
        self.assertIsNone(child.poll())
        with self.assertRaises(subprocess.TimeoutExpired):
            child.wait(0.125)
        self.assertEqual(child.wait(), 0)
        self.assertEqual(child.poll(), 0)
        self.assertEqual(state.timeouts, [0, 125, D.INFINITE])
        self.assertEqual(state.closed, [987, 654])

    def test_termination_is_distinct_from_normal_exit(self):
        child, state = self.child(iter((258, 0)), exit_code=124)
        child.kill()
        self.assertTrue(child.kill_requested)
        self.assertEqual(state.kills, [(987, 124)])
        self.assertEqual(child.wait(2), 124)

    def test_still_active_not_a_confirmed_exit(self):
        child, state = self.child(iter((0,)), exit_code=259)
        with self.assertRaisesRegex(RuntimeError, 'STILL_ACTIVE'):
            child.poll()
        self.assertIsNone(child.returncode)
        self.assertEqual(state.closed, [])


if __name__ == '__main__':
    unittest.main()
