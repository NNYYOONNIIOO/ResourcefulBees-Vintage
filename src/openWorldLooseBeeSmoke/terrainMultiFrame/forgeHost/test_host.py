"""Synthetic host checks, never opening the global runtime or launching any child."""

from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import os
import runpy
import subprocess
import unittest

import host as h
import run as cli

C, A = h.C, h.A
SCRATCH = runpy.run_path(str(A['LOOSE'] / 'offline/check_java.py'))['owned_scratch']
RUN = '00000000-0000-4000-8000-000000000079'
PINS = dict(forge='a' * 64, reference='b' * 64)
PINSET_SHA = 'c' * 64
LOCK = (1234).to_bytes(8, 'big')


class Handle:
    """An inert Popen handle; in particular a successful kill is not natural exit."""
    pid = 5123

    def __init__(self, code=0, timeout=False, stubborn=False):
        self.normal_code = code
        self.stubborn, self.times_out = stubborn, timeout
        self.returncode = None
        self.killed = False
        self.waited = []

    def wait(self, timeout):
        self.waited.append(timeout)
        if self.times_out and (not self.killed or self.stubborn):
            raise subprocess.TimeoutExpired('inert', timeout)
        self.returncode = self.normal_code
        return self.returncode

    def poll(self):
        return self.returncode

    def kill(self):
        self.killed = True


class HostCases(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.frame = C['read_frame']()
        cls.ordered, _, cls.spec = h.pick(cls.frame, 's01-n-forge')
        cls.inputs = cls.frame['inputs_sha256']['forge'] | {'probe': PINS['forge']}
        cls.cache = Path(os.environ.get('RB_FORGE_TEST_GRADLE_HOME', str(Path.home() / '.gradle'))).resolve(strict=True)
        cls.cp = h.BASE['HEADLESS']['server_classpath'](cls.cache, h.PROFILE / A['JAR'])
        cls.header = A['forge_manifest'](cls.cp[1])
        cls.protocol = h.BASE['PROTOCOL'].read_bytes()

    def prepared(self, campaign=None):
        return h.Prepared(self.frame, self.ordered, 0, self.spec, campaign, Path('synthetic-only'), PINSET_SHA, PINS,
                          {}, self.cp, self.header, Path(r'C:\Java\jdk8\bin\java.exe'), self.cache)

    def raw(self, cutoff):
        ready = cutoff < 12
        no, yes = 'minecraft:forest', 'minecraft:plains'
        identity = C['identity'](self.spec, RUN)
        rows = []
        for idx, center in enumerate(self.spec['centers_xz'][:cutoff], 1):
            x, z = center
            rows.append(dict(center=dict(pos=[x, 64, z], biome=yes, standing='dry_clear'),
                             cells=[dict(pos=[cx, 63, cz], biome=yes if ready and idx == cutoff else no)
                                    for cx, cz in C['columns'](center)]))
        terrain = C['canonical'](identity | dict(schema=C['TERRAIN_SCHEMA'], source=C['SOURCE']['forge'], candidates=rows))
        result = C['check_terrain'](terrain, self.spec, RUN)
        before = dict(game_time=0, day_time=0, players=0, loaded_chunks=0, populated_chunks=0)
        source = C['canonical'](identity | dict(schema=C['SOURCE_SCHEMA'], world=f'rb-loose-multi-{RUN}',
            dimension='minecraft:overworld', preset='normal', phase=C['PHASE']['forge'], terrain_sha256=C['sha'](terrain),
            loaded_sha256={k: self.inputs[k] for k in ('rb', 'forge', 'ffd', 'probe')}, before=before,
            after=before | {'loaded_chunks': result['forge_loaded_chunks']}))
        markers = C['markers'](self.spec, RUN, self.inputs, result, C['sha'](source))
        return {'terrain.json': terrain, 'terrain-source.json': source, h.LOG: ('\n'.join(markers) + '\n').encode('ascii')}

    def test_plan_respects_global_odd_and_even_order(self):
        for lane, ordinal, previous, following in (
            ('s01-n-forge', 1, None, 's01-n-reference'),
            ('s02-n-forge', 8, 's02-n-reference', 's02-m-reference'),
            ('s04-f-forge', 24, 's04-f-reference', None),
        ):
            row = h.describe(*h.pick(self.frame, lane))
            self.assertEqual((row['schedule_ordinal'], row['preceding_lane'], row['next_lane']), (ordinal, previous, following))
        for bad in ('s01-n-reference', 's05-n-forge', 's01-N-forge', 's01-n-forge/../s02-n-forge'):
            with self.assertRaisesRegex(ValueError, 'exact preregistered Forge lane'):
                h.pick(self.frame, bad)

    def test_default_plan_and_check_do_not_call_live_entry(self):
        argv = ['--lane-id', 's01-n-forge', '--java', 'synthetic', '--gradle-home', 'synthetic', '--port-jar', 'synthetic',
                '--ffd-jar', 'synthetic', '--probe-jar', 'synthetic', '--pinset', 'synthetic', '--pinset-sha256', PINSET_SHA]
        with patch.object(h, 'prepare', return_value=self.prepared()) as pre, patch.object(h, 'run_lane') as live, \
                redirect_stdout(StringIO()) as stdout, redirect_stderr(StringIO()):
            self.assertEqual(cli.main([]), 0)
            self.assertEqual(cli.main(['plan', '--lane-id', 's01-n-forge']), 0)
            pre.assert_not_called()
            self.assertEqual(cli.main(['check', *argv]), 0)
            with self.assertRaises(SystemExit) as error:
                cli.main(['run', *argv, '--receipts-root', 'synthetic'])  # no --execute
            self.assertEqual(error.exception.code, 2)
            self.assertEqual(pre.call_count, 1)
            self.assertIn('INPUTS_CHECKED_NOT_LAUNCHED', stdout.getvalue())
            live.assert_not_called()
        with self.assertRaisesRegex(ValueError, 'explicit authorization'):
            h.run_lane(self.prepared())

    def prior(self, campaign, index, run_id=None, *, child=None, done=True):
        spec = self.ordered[index]
        path = campaign / spec['lane_id']
        path.mkdir()
        run_id = run_id or f'00000000-0000-4000-8000-{index + 1:012x}'
        rec = C['identity'](spec, run_id) | dict(schema=C['RECEIPT_SCHEMA'], status=C['FAILED'], error='synthetic settled failure',
            inputs_sha256=self.frame['inputs_sha256'][spec['side']] | {'probe': PINS[spec['side']]},
            child_pid=child, child_exit_confirmed=child is not None and done,
            jvm_exit=1 if child is not None and done else None, files={})
        (path / 'receipt.json').write_bytes(C['canonical'](rec))
        return rec

    def test_history_requires_peer_and_rejects_current_or_future_claim(self):
        with SCRATCH() as campaign:
            self.prior(campaign, 0, child=543)
            with self.assertRaisesRegex(ValueError, 'Missing preceding lane: s01-n-reference'):
                h.history(self.frame, self.ordered, 2, campaign, PINS)
            self.prior(campaign, 1)
            self.assertEqual(len(h.history(self.frame, self.ordered, 2, campaign, PINS)), 2)
            (campaign / self.ordered[3]['lane_id']).mkdir()
            with self.assertRaisesRegex(ValueError, 'later lane already claimed: s01-m-reference'):
                h.history(self.frame, self.ordered, 2, campaign, PINS)
        with SCRATCH() as campaign:
            (campaign / self.spec['lane_id']).mkdir()
            with self.assertRaisesRegex(ValueError, 'already claimed: s01-n-forge'):
                h.history(self.frame, self.ordered, 0, campaign, PINS)

    def test_history_rejects_unconfirmed_child_duplicate_uuid_and_wrong_pin(self):
        with SCRATCH() as campaign:
            self.prior(campaign, 0, child=23, done=False)
            with self.assertRaisesRegex(ValueError, 'unconfirmed child: s01-n-forge'):
                h.history(self.frame, self.ordered, 1, campaign, PINS)
        with SCRATCH() as campaign:
            first = self.prior(campaign, 0)
            self.prior(campaign, 1, first['run_id'])
            with self.assertRaisesRegex(ValueError, 'Duplicate preceding run UUID'):
                h.history(self.frame, self.ordered, 2, campaign, PINS)
            with self.assertRaisesRegex(ValueError, 'fixed input/probe hashes'):
                h.history(self.frame, self.ordered, 2, campaign, PINS | {'forge': 'd' * 64})

    def test_actual_handle_normal_nonzero_and_kill_are_distinct(self):
        state = h.Child(attempted=True)
        native = Handle()
        h.wait_child(native, state, 900)
        self.assertEqual(state.fields(), dict(child_pid=5123, child_exit_confirmed=True, jvm_exit=0))
        state.normal()
        self.assertFalse(state.can_reclaim(claimed=True, persisted=False))
        self.assertTrue(state.can_reclaim(claimed=True, persisted=True))
        for handle, error in ((Handle(code=3), None), (Handle(code=0, timeout=True), subprocess.TimeoutExpired),
                              (Handle(code=0, timeout=True, stubborn=True), subprocess.TimeoutExpired)):
            state = h.Child(attempted=True)
            if error is None:
                h.wait_child(handle, state, 900)
            else:
                with self.assertRaises(error):
                    h.wait_child(handle, state, 900)
                self.assertEqual(handle.waited, [900, h.KILL_SECONDS])
                self.assertTrue(handle.killed)
            with self.assertRaisesRegex(ValueError, 'normal exit 0'):
                state.normal()
            self.assertEqual(state.can_reclaim(claimed=True, persisted=True), not handle.stubborn)
        self.assertFalse(h.Child(attempted=True).can_reclaim(claimed=False, persisted=True))

    def test_one_fake_launch_merges_output_and_isolates_java_environment(self):
        with SCRATCH() as slot, patch.dict(os.environ, JAVA_TOOL_OPTIONS='injected', CLASSPATH='wrong'):
            profile = slot / 'fixture-profile'
            profile.mkdir()
            env = h.runtime_env(slot)
            self.assertEqual(env['TEMP'], str(slot / 'tmp'))
            self.assertEqual(env['USERPROFILE'], str(slot / 'home'))
            self.assertNotIn('JAVA_TOOL_OPTIONS', env)
            self.assertNotIn('CLASSPATH', env)
            actual = Handle()
            state = h.Child()
            command = ['inert-java', 'lane-arguments']

            def fake_spawn(args, **options):
                self.assertTrue(state.attempted)
                self.assertEqual(args, command)
                self.assertEqual(options['cwd'], profile)
                self.assertIs(options['env'], env)
                self.assertEqual(options['stderr'], subprocess.STDOUT)
                self.assertEqual(options['stdin'], subprocess.DEVNULL)
                options['stdout'].write(b'fixture log merged\n')
                return actual

            with patch.multiple(h, RUNTIME=slot, PROFILE=profile), patch.object(subprocess, 'Popen', side_effect=fake_spawn) as spawn:
                h.launch(command, env, 900, state)
            self.assertEqual(spawn.call_count, 1)
            self.assertEqual((slot / h.LOG).read_bytes(), b'fixture log merged\n')
            self.assertTrue(state.confirmed)
            self.assertEqual(state.pid, actual.pid)

    def test_pinned_snapshot_rejects_a_changed_staged_file(self):
        with SCRATCH() as root:
            paths = {key: root / key for key in h.WATCHED}
            for key, path in paths.items():
                path.write_bytes(key.encode('ascii'))
            pins = {key: C['sha'](key.encode('ascii')) for key in paths}
            self.assertEqual(h.snapshot(paths, pins), pins)
            paths['probe'].write_bytes(b'other fixture')
            with self.assertRaisesRegex(ValueError, 'probe input digest changed'):
                h.snapshot(paths, pins)

    def world(self, slot):
        profile = slot / 'profile'
        world = profile / f'rb-loose-multi-{RUN}'
        (world / 'region').mkdir(parents=True)
        (world / 'data/functions').mkdir(parents=True)
        (profile / 'config').mkdir()
        (profile / 'config' / 'ffd.cfg').write_bytes(b'fixture')
        (world / 'session.lock').write_bytes(LOCK)
        region = world / sorted(A['world_regions'](self.spec, 1))[0]
        region.write_bytes(h.BASE['EMPTY_HEADER'])
        return profile, world, region

    def test_native_world_audit_accepts_only_session_lock_and_empty_prefix_headers(self):
        with SCRATCH() as slot:
            profile, world, region = self.world(slot)
            files, lock = h.audit_world(slot, profile, self.spec, RUN, 1)
            self.assertEqual(lock, LOCK)
            self.assertEqual(files, {'session.lock': C['sha'](LOCK),
                                     region.relative_to(world).as_posix(): C['sha'](h.BASE['EMPTY_HEADER'])})
            self.assertEqual(h.BASE['WORLD'], 'blind-plains-scout')
            region.write_bytes(b'\x01' + h.BASE['EMPTY_HEADER'][1:])  # exact size; tested by old reader
            with self.assertRaisesRegex(ValueError, 'empty Anvil lookup header'):
                h.audit_world(slot, profile, self.spec, RUN, 1)
            region.write_bytes(h.BASE['EMPTY_HEADER'] + b'\0')
            with self.assertRaisesRegex(ValueError, 'world file/size'):
                h.audit_world(slot, profile, self.spec, RUN, 1)

    def test_world_audit_rejects_alternate_saves_wrong_region_and_bounded_walk(self):
        for relative, pattern in (('world', 'outside the exact scout world'), ('level.dat', 'outside the exact scout world'),
                                  (f'rb-loose-multi-{RUN}/region/r.999.999.mca', 'world file/size'),
                                  (f'rb-loose-multi-{RUN}/data/structures.dat', 'world file/size'),
                                  ('server.properties', 'Unexpected normal server startup or save')):
            with self.subTest(relative=relative), SCRATCH() as slot:
                profile, _, _ = self.world(slot)
                (profile / relative).write_bytes(h.BASE['EMPTY_HEADER'])
                with self.assertRaisesRegex(ValueError, pattern):
                    h.audit_world(slot, profile, self.spec, RUN, 1)
        with SCRATCH() as slot:
            profile, _, _ = self.world(slot)
            with patch.object(h, 'SCAN_ENTRIES', 2), self.assertRaisesRegex(ValueError, 'entry/depth budget'):
                h.audit_world(slot, profile, self.spec, RUN, 1)
            with patch.object(h, 'SCAN_DEPTH', 2), self.assertRaisesRegex(ValueError, 'entry/depth budget'):
                h.audit_world(slot, profile, self.spec, RUN, 1)

    def test_marker_cannot_replace_a_confirmed_pid_exit_or_raw_source(self):
        raw = self.raw(1)
        for state in (h.Child(attempted=True, pid=12), h.Child(attempted=True, pid=12, code=1, natural_wait=True),
                      h.Child(attempted=True, pid=True, code=0, natural_wait=True)):
            with self.assertRaisesRegex(ValueError, 'normal exit 0'):
                h.capture(raw, self.spec, RUN, self.inputs, state)
        raw['terrain-source.json'] += b'\n'
        with self.assertRaisesRegex(ValueError, 'native markers'):
            h.capture(raw, self.spec, RUN, self.inputs, h.Child(True, 12, 0, True))

    def test_host_success_uses_frozen_forge_replay_for_anchor_and_exhaustion(self):
        plan = self.prepared()
        state = h.Child(True, 5123, 0, True)
        paths = A['staged_paths'](self.cp)
        hashes = self.inputs | {'protocol': C['BASE_PROTOCOL_SHA']}
        command = A['argv'](plan.java, self.cp, self.spec, RUN, PINS['forge'], h.BASE['REPO'] / 'src/openWorldBeeSmoke/log4j2.xml')
        for count, status in ((1, C['READY']), (12, C['UNAVAILABLE'])):
            with self.subTest(count=count):
                raw = self.raw(count)
                measured = h.capture(raw, self.spec, RUN, self.inputs, state)
                regions = A['world_regions'](self.spec, count)
                world = {'session.lock': C['sha'](LOCK), sorted(regions)[0]: C['sha'](h.BASE['EMPTY_HEADER'])}
                encoded, blobs = h.success(plan, RUN, raw, state, measured, command, paths, hashes, hashes, world, LOCK, self.protocol)
                result = A['replay'](self.frame, self.spec, encoded, lambda k, n: blobs[k], PINS, PINSET_SHA)
                self.assertEqual(result['status'], status)
                self.assertEqual(result['candidate_count'], count)
                self.assertEqual(blobs.keys(), {*C['FILES'], *A['AUDIT_FILES']})
                self.assertEqual(blobs[h.LOG], raw[h.LOG])
                self.assertEqual(blobs['session.lock'], LOCK)

    def test_bounded_failed_evidence_does_not_archive_active_files(self):
        with SCRATCH() as slot:
            raw = self.raw(1)
            locations = h.raw_paths(slot, slot)
            for key in locations:
                locations[key].write_bytes(raw[key])
            for code, count in ((None, 0), (7, 3)):
                encoded, blobs = h.failure(self.prepared(), RUN, h.Child(True, 5123, code), ValueError('synthetic failure'), locations)
                rec = C['decode'](encoded, C['RECEIPT_LIMIT'], 'failure')
                self.assertEqual(rec['status'], C['FAILED'])
                self.assertEqual(len(blobs), count)
                self.assertNotIn('platform-receipt.json', blobs)
            locations[h.LOG].write_bytes(b'')
            encoded, blobs = h.failure(self.prepared(), RUN, h.Child(True, 5123, 7), ValueError('no log yet'), locations)
            self.assertNotIn(h.LOG, blobs)
            self.assertEqual(C['decode'](encoded, C['RECEIPT_LIMIT'], 'empty log case')['jvm_exit'], 7)

    def test_publish_lands_exact_flushed_bytes_and_never_overwrites(self):
        with SCRATCH() as root:
            slot, lane = root / 'draft-fixture', root / 'archive-fixture'
            slot.mkdir()
            lane.mkdir()
            token = lane.lstat()
            original = b'this is synthetic, not a receipt\n'
            receipt = h.publish(slot, lane, token, original, {h.LOG: b'fixture\n'})
            self.assertEqual(receipt.read_bytes(), original)
            self.assertTrue(os.path.samefile(receipt, slot / 'receipt.json'))
            self.assertEqual((lane / h.LOG).read_bytes(), b'fixture\n')
            with self.assertRaises(FileExistsError):
                h.publish(slot, lane, token, b'must not replace', {h.LOG: b'not original'})
            self.assertEqual(receipt.read_bytes(), original)

    def test_reclaim_order_with_mocked_slot_and_no_real_process(self):
        for attempted, pid, code, break_archive, reclaim in (
            (False, None, None, False, True),  # definitely no spawn, settled failure
            (True, 5123, 4, False, True),
            (True, 5123, None, False, False),
            (True, None, None, False, False),  # uncertain spawn, no canonical receipt
            (True, 5123, 4, True, False),
        ):
            with self.subTest(attempted=attempted, pid=pid, code=code, break_archive=break_archive), SCRATCH() as root:
                slot, campaign = root / 'inert-slot', root / 'fixture-archive'
                slot.mkdir()
                campaign.mkdir()
                manager = dict(reserve_runtime=lambda path: (slot, slot.lstat()), discard_runtime=lambda *args: None)
                original_publish = h.publish
                events = []

                def invoke(plan, run_id, token, state):
                    events.append('inert attempt')
                    state.attempted, state.pid, state.code = attempted, pid, code
                    raise ValueError('synthetic failure')

                def publish(*args):
                    events.append('publish')
                    if break_archive:
                        raise OSError('synthetic persistence failure')
                    return original_publish(*args)

                def discard(*args):
                    self.assertTrue((campaign / self.spec['lane_id'] / 'receipt.json').is_file())
                    events.append('discard')

                manager['discard_runtime'] = discard
                with patch.multiple(h, SLOT=manager, RUNTIME=slot, PROFILE=slot / 'profile', invoke=invoke, publish=publish), \
                        patch.object(h, 'campaign_dir', return_value=campaign), redirect_stderr(StringIO()):
                    if attempted and pid is None:
                        with self.assertRaisesRegex(ValueError, 'without a usable child PID'):
                            h.run_lane(self.prepared(campaign), execute=True)
                        lane = campaign / self.spec['lane_id']
                        self.assertTrue(lane.is_dir())
                        self.assertFalse((lane / 'receipt.json').exists())
                    elif break_archive:
                        with self.assertRaisesRegex(OSError, 'synthetic persistence failure'):
                            h.run_lane(self.prepared(campaign), execute=True)
                    else:
                        self.assertEqual(h.run_lane(self.prepared(campaign), execute=True)['status'], C['FAILED'])
                self.assertEqual(events, ['inert attempt'] + ([] if attempted and pid is None else ['publish'])
                                 + (['discard'] if reclaim else []))


if __name__ == '__main__':
    unittest.main()
