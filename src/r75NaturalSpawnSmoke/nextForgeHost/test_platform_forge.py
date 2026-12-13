"""Offline synthetic host-boundary tests; no JVM, active slot, game assets, or system temp."""

import os
from pathlib import Path
import stat
from struct import pack
import sys
import unittest
from unittest.mock import patch
from uuid import uuid4
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from nextForgeHost import platform_forge as F

N, C = F.N, F.C
RUN = 'f67c905c-c1a8-4f93-af3d-70569510162a'
PID = 4470
LOCK = (1_791_282_000_000).to_bytes(8, 'big', signed=True)


def request(lane='s01-forge', frame_id='next'):
    pins = dict(forge_port='1' * 64, forge_probe='2' * 64, reference_probe='3' * 64)
    reg_sha = C.sha(C.encode(N.registration(pins, frame_id)))
    return N.request(N.frozen_frame(frame_id), reg_sha, pins, lane)


def scout(req, *, pid=PID):
    """Synthetic only: one qualifying row, with real contract geometry."""
    req_sha = C.sha(C.encode(req))
    x, z = req['candidate_xz'][0]
    row = {'feet': [x, 70, z], 'biome': N.PLAINS, 'standing': 'dry_clear',
           'cells': [{'pos': [xx, 69, zz], 'biome': N.PLAINS} for xx, zz in N.columns((x, z))]}
    terrain = C.encode({'schema': N.schema('terrain'), 'request_sha256': req_sha, 'run_id': RUN,
                        'candidates': [row]})
    before, after = N.boundary(req, 1)
    source = C.encode({'schema': N.schema('source'), 'request_sha256': req_sha, 'run_id': RUN,
                       'world': req['world'], 'save': req['scout_save'], 'seed': req['seed'], 'phase': req['phase'],
                       'inputs_sha256': req['inputs_sha256'], 'before': before, 'after': after,
                       'terrain_sha256': C.sha(terrain)})
    log = ('\r\n'.join(N.markers(req, req_sha, {'run_id': RUN, 'pid': pid}, C.sha(terrain), C.sha(source))) + '\r\n').encode()
    raw = {'terrain.json': terrain, 'source.json': source, 'jvm.log': log}
    receipt = C.encode({'schema': N.schema('receipt'), 'request_sha256': req_sha, 'run_id': RUN,
                        'save': req['scout_save'], 'status': 'COMPLETE', 'error': None, 'pid': pid,
                        'jvm_exit': 0, 'normal_exit': True, 'start_ms': 100, 'stop_ms': 120,
                        'fresh_save': True, 'files_sha256': {name: C.sha(data) for name, data in raw.items()}})
    return raw, N.replay_lane(req, receipt, lambda name, limit: raw[name])


class RequestTest(unittest.TestCase):
    def test_forge_requests_preserve_signed_seed_and_both_frozen_prefixes(self):
        expected = {'next': (('-1151017447876414305', 1009), ('-491713486115090787', 1033)),
                    'bootstrap-followup': (('8726176195244733575', 869), ('4034332639544219306', 1113)),
                    N.R85_FRAME: (('-4643745385026951088', 1272), ('1496651921087552050', 1272))}
        for frame_id, lanes in expected.items():
            for i, (seed, chunks) in enumerate(lanes, 1):
                with self.subTest(frame=frame_id, i=i):
                    req = request(f's{i:02d}-forge', frame_id)
                    self.assertEqual(F.checked_request(req), C.encode(req))
                    self.assertEqual((req['seed'], req['max_chunks']), (seed, chunks))

    def test_request_sha_selects_frame_and_rejects_other_frame_geometry(self):
        req = request(frame_id=N.R85_FRAME)
        for bad_sha in (N.frame_sha('next'), N.frame_sha('bootstrap-followup'), 'f' * 64):
            with self.subTest(bad_sha=bad_sha), self.assertRaises(ValueError):
                F.checked_request(req | {'frame_sha256': bad_sha})
        with self.assertRaisesRegex(ValueError, 'Request changed from the frozen'):
            F.checked_request(req | {'candidate_xz': request(frame_id='bootstrap-followup')['candidate_xz']})

    def test_rejects_unfrozen_seed_ffd_and_old_port(self):
        for change in (lambda req: req.update(seed=1313166164),
                       lambda req: req['inputs_sha256'].update(ffd='4' * 64),
                       lambda req: req['inputs_sha256'].update(rb=N.R50_PORT),
                       lambda req: req.update(scout_save='..\\foreign'),
                       lambda req: req.update(side='reference')):
            with self.subTest(change=change):
                req = request()
                change(req)
                with self.assertRaises(ValueError):
                    F.checked_request(req)


class FixtureTest(unittest.TestCase):
    def make_directory(self, path):
        path.mkdir()
        self.addCleanup(path.rmdir)
        return path

    def allow_stage_entries(self, root):
        # Cleanup only fixture-owned known paths; no recursively deleting a computed tree.
        for rel in ('profile', 'profile/mods', 'home', 'home/appdata', 'home/localappdata', 'tmp'):
            path = root / rel
            self.addCleanup(lambda p=path: p.rmdir() if not F.absent(p) else None)
        for rel in ('profile/mods/' + F.PORT_JAR, 'profile/mods/' + F.FFD_JAR, 'profile/' + F.PROBE_JAR,
                    'profile/request.json', 'profile/log4j2.xml'):
            self.addCleanup((root / rel).unlink, missing_ok=True)

    def sample(self, path, data, *, jar=False):
        if jar:
            with ZipFile(path, 'x') as archive:
                archive.writestr('fixture.txt', data)
        else:
            with path.open('xb') as stream:
                stream.write(data)
        self.addCleanup(path.unlink, missing_ok=True)
        return path

    def setUp(self):
        scratch = F.stable_input(F.VALIDATION / 'tmp', stat.S_ISDIR) / 'r85-naturals'
        scratch.mkdir(exist_ok=True)
        F.stable_input(scratch, stat.S_ISDIR)
        self.root = self.make_directory(scratch / ('r75-forge-host-test-' + uuid4().hex))
        self.slot = self.make_directory(self.root / 'slot-shape')
        self.allow_stage_entries(self.slot)
        source = self.make_directory(self.root / 'fake-inputs')
        self.req = request()
        self.req_raw = C.encode(self.req)
        self.req_sha = C.sha(self.req_raw)
        self.profile = self.slot / 'profile'
        self.world = self.profile / self.req['scout_save']
        self.pin = lambda name: F.fingerprint(self.sample(source / name, name.encode(), jar=name.endswith('.jar')))
        self.prepared = F.Prepared(self.req_sha, source, (self.pin('java.exe'),),
                                   (self.pin('fake-forge.jar'), self.pin('fake-server.jar')),
                                   self.pin('fake-rb.jar'), self.pin('fake-ffd.jar'), self.pin('fake-probe.jar'),
                                   self.pin('log4j2.xml'))

    def stage(self):
        # The module checks its only absolute slot. Redirect this constant only for the synthetic fixture.
        with patch.object(F, 'SLOT', self.slot):
            return F.stage(self.slot, self.prepared, self.req, self.req_raw, self.req_sha, RUN)

    def verify(self, staged, raw, replay, pid=PID):
        with patch.object(F, 'SLOT', self.slot):
            return F.verify(self.prepared, staged, self.req, RUN, pid, raw, replay)

    def add_witness(self, world=None):
        self.make_directory(world or self.world)
        self.sample((world or self.world) / 'session.lock', LOCK)
        raw, replay = scout(self.req)
        for name, data in raw.items():
            self.sample((self.slot if name == 'jvm.log' else self.profile) / name, data)
        return raw, replay

    def test_only_empty_held_slot_and_canonical_request(self):
        with self.assertRaisesRegex(ValueError, 'canonical shared'):
            F.stage(self.slot, self.prepared, self.req, self.req_raw, self.req_sha, RUN)
        with patch.object(F, 'SLOT', self.slot):
            with self.assertRaisesRegex(ValueError, 'Request bytes'):
                F.stage(self.slot, self.prepared, self.req, self.req_raw + b'\n', self.req_sha, RUN)
        self.assertEqual(list(self.slot.iterdir()), [])
        sentinel = self.sample(self.slot / 'existing', b'untouched')
        with self.assertRaisesRegex(ValueError, 'empty slot'):
            self.stage()
        self.assertEqual(sentinel.read_bytes(), b'untouched')

    def test_stages_exclusive_copies_with_new_native_abi_and_no_log_or_save(self):
        with patch.dict(os.environ, {'JAVA_TOOL_OPTIONS': '-agentlib:old', 'CLASSPATH': 'old.jar',
                                     'JDK_JAVA_OPTIONS': '-Dold=true', 'TEMP': 'other'}):
            staged = self.stage()
        self.assertEqual(staged['cwd'], self.profile)
        self.assertEqual(staged['raw_dir'], self.profile)
        self.assertTrue(staged['fresh_save'])
        self.assertTrue(F.absent(staged['log']))
        self.assertTrue(F.absent(self.world))
        self.assertEqual((self.profile / 'request.json').read_bytes(), self.req_raw)
        self.assertEqual(staged['argv'][0], str(self.prepared.java[0].path))
        self.assertIn(f'-Drb.r75.next.requestSha={self.req_sha}', staged['argv'])
        self.assertIn(f'-Drb.r75.next.run={RUN}', staged['argv'])
        self.assertEqual(staged['argv'][-5:], [F.JVM_MAIN, '--tweakClass', F.TWEAKER, '--gameDir', str(self.profile)])
        cp = staged['argv'][staged['argv'].index('-cp') + 1].split(os.pathsep)
        self.assertEqual(cp, [str(self.profile / F.PROBE_JAR), *(str(x.path) for x in self.prepared.engine)])
        self.assertEqual(staged['env']['TEMP'], str(self.slot / 'tmp'))
        self.assertNotIn('CLASSPATH', staged['env'])
        self.assertNotIn('JAVA_TOOL_OPTIONS', staged['env'])
        self.assertNotIn('JDK_JAVA_OPTIONS', staged['env'])
        self.assertTrue(all(item.stat.st_nlink == 1 for _, item in staged['_forge'].files))
        rb_stage = self.profile / 'mods' / F.PORT_JAR
        self.assertFalse(os.path.samestat(rb_stage.stat(), self.prepared.rb.path.stat()))

    def test_stage_failure_preserves_partial_slot(self):
        stock_stage = F.STOCK['stage']

        def not_second(jar, dest, name):
            if name == F.FFD_JAR:
                raise ValueError('sample stage failure')
            return stock_stage(jar, dest, name)

        with patch.dict(F.STOCK, {'stage': not_second}):
            with self.assertRaisesRegex(ValueError, 'sample stage failure'):
                self.stage()
        self.assertTrue(self.slot.is_dir())
        self.assertTrue((self.profile / 'mods' / F.PORT_JAR).is_file())
        self.assertTrue(F.absent(self.world))

    def test_audit_accepts_the_raw_prefix_and_zero_headers_only(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        directory = self.make_directory(self.world / 'region')
        acceptable = sorted({(x >> 5, z >> 5) for x, z in N.chunks(self.req['candidate_xz'][:1])})
        x, z = acceptable[0]
        header = self.sample(directory / f'r.{x}.{z}.mca', F.EMPTY_ANVIL)
        audits = self.verify(staged, raw, replay)
        self.assertEqual(set(audits), {F.AUDIT_JSON})
        audit = C.decode(audits[F.AUDIT_JSON], F.AUDIT_LIMIT, 'Forge audit')
        self.assertEqual(bytes.fromhex(audit['world']['session_lock_raw_hex']), LOCK)
        self.assertEqual(C.encode(audit), audits[F.AUDIT_JSON])
        self.assertEqual(audit['candidate_count'], replay['candidate_count'])
        self.assertEqual(audit['pid'], PID)
        self.assertEqual(audit['requested_chunks'], len(N.chunks(self.req['candidate_xz'][:1])))
        self.assertTrue(audit['world']['absent_at_stage'])
        self.assertEqual(audit['world']['files_sha256'], {'session.lock': C.sha(LOCK),
                                                          'region/' + header.name: C.sha(F.EMPTY_ANVIL)})
        header.write_bytes(b'\x01' + F.EMPTY_ANVIL[1:])
        with self.assertRaisesRegex(ValueError, 'not an empty lookup header'):
            self.verify(staged, raw, replay)

    def test_rejects_regions_from_unread_candidates_even_inside_full_budget(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        first = {(x >> 5, z >> 5) for x, z in N.chunks(self.req['candidate_xz'][:1])}
        whole = {(x >> 5, z >> 5) for x, z in N.chunks(self.req['candidate_xz'])}
        x, z = sorted(whole - first)[0]
        directory = self.make_directory(self.world / 'region')
        self.sample(directory / f'r.{x}.{z}.mca', F.EMPTY_ANVIL)
        with self.assertRaisesRegex(ValueError, 'out-of-prefix'):
            self.verify(staged, raw, replay)

    def test_rejects_missing_or_incorrect_session_lock(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        lock = self.world / 'session.lock'
        lock.unlink()
        with self.assertRaisesRegex(ValueError, 'Missing native session.lock'):
            self.verify(staged, raw, replay)
        lock.write_bytes(bytes(8))
        with self.assertRaisesRegex(ValueError, 'Invalid native session.lock'):
            self.verify(staged, raw, replay)

    def test_rejects_saved_world_and_stock_server_start_indicators(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        disk = self.sample(self.world / 'level.dat', b'forbidden')
        with self.assertRaisesRegex(ValueError, 'native save file'):
            self.verify(staged, raw, replay)
        disk.unlink()
        self.sample(self.slot / 'home' / 'eula.txt', b'forbidden')
        with self.assertRaisesRegex(ValueError, 'stock server entry outside'):
            self.verify(staged, raw, replay)

    def test_rejects_wrong_child_pid_changed_raw_or_replay(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        with self.assertRaisesRegex(ValueError, 'native scout marker'):
            self.verify(staged, raw, replay, pid=PID + 1)
        with self.assertRaisesRegex(ValueError, 'prefix differs'):
            self.verify(staged, raw, replay | {'candidate_count': 2})
        with self.assertRaisesRegex(ValueError, 'Replay does not bind'):
            self.verify(staged, raw, replay | {'log_sha256': 'a' * 64})
        staged['log'].write_bytes(raw['jvm.log'] + b'different bytes\n')
        with self.assertRaisesRegex(ValueError, 'Raw artifact changed: jvm.log'):
            self.verify(staged, raw, replay)

    def test_rejects_changed_or_swapped_staged_request_and_source_artifact(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        request_path = self.profile / 'request.json'
        request_path.write_bytes(self.req_raw[:-1] + b' ')
        with self.assertRaisesRegex(ValueError, 'Wrong artifact digest'):
            self.verify(staged, raw, replay)
        # Source mutation must also be detected even though the staged mod copy is unchanged.
        self.prepared.ffd.path.write_bytes(b'tampered FFD')
        with self.assertRaisesRegex(ValueError, 'Wrong artifact digest'):
            self.verify(staged, raw, replay)

    def test_rejects_hardlinked_world_lock(self):
        staged = self.stage()
        raw, replay = self.add_witness()
        alias = self.root / 'lock-alias'
        alias.hardlink_to(self.world / 'session.lock')
        self.addCleanup(alias.unlink)
        with self.assertRaisesRegex(ValueError, 'hard link'):
            self.verify(staged, raw, replay)

    def test_rejects_foreign_bootstrap_and_development_probe_payloads(self):
        malformed = self.root / 'invalid-probe.jar'
        with ZipFile(malformed, 'x') as archive:
            archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nPremain-Class: Unexpected\n\n')
        self.addCleanup(malformed.unlink)
        with self.assertRaisesRegex(ValueError, 'manifest bootstrap'):
            F.check_probe(malformed)
        just_tweak = self.root / 'development-probe.jar'
        with ZipFile(just_tweak, 'x') as archive:
            archive.writestr(F.PROBE_PACKAGE + F.PROBE_TWEAKER + '.class', b'not-SRG')
        self.addCleanup(just_tweak.unlink)
        with self.assertRaisesRegex(ValueError, 'Missing next-frame Forge probe classes'):
            F.check_probe(just_tweak)


class ClassPinTest(unittest.TestCase):
    def test_reads_field_value_not_an_unrelated_sha_in_the_constant_pool(self):
        utf = lambda s: pack('>BH', 1, len(s)) + s
        old, new = (N.frame_sha(frame).encode('ascii') for frame in ('bootstrap-followup', N.R85_FRAME))
        # Minimal classfile fields: both SHAs are present, but the declared pin refers to the old one.
        pool = b''.join(map(utf, (b'FRAME_SHA', b'Ljava/lang/String;', b'ConstantValue', new, old))) + pack('>BH', 8, 5)
        header = F.JAVA_8_CLASS + pack('>H', 7) + pool + bytes(8)  # class header and no interfaces
        field = pack('>HHHHHHIH', 1, 0x001a, 1, 2, 1, 3, 2, 6)
        self.assertEqual(F.java_string_constants(header + field, {b'FRAME_SHA'}), {b'FRAME_SHA': old})
        with self.assertRaisesRegex(ValueError, 'Truncated Forge probe class'):
            F.java_string_constants(header + field[:-1], {b'FRAME_SHA'})


if __name__ == '__main__':
    unittest.main()
