"""Validate the frozen pilot selection and the census contract without starting the client."""

from contextlib import contextmanager
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch
from zipfile import ZipFile

R = runpy.run_path(str(Path(__file__).with_name('run-census.py')))
C = R['C']
SCOUT_FIXTURE = runpy.run_path(str(C.HERE / 'test_contract.py'))
APPROVED, SCOUT_ID, scout_encoded, fixture, seeded_protocol = (
    SCOUT_FIXTURE[key] for key in ('APPROVED', 'RUN_ID', 'encoded', 'fixture', 'seeded_protocol'))
RUN_ID = '2f619bde-f38b-44c7-b3ac-f409c7daa9fd'
ORIGINS = {'engine': 'engine', 'rb': 'rb', 'neoforge': 'neoforge', 'sidecar': 'sidecar'}


def source_for(plan_bytes, origins):
    plan = R['parse'](plan_bytes)
    targets, requests = plan['targets'], plan['requests']
    zero = dict.fromkeys(C.ZERO, 0)
    counters = zero | {'provider_entries': len(requests), 'chunk_load_events': len(targets), 'holder_scheduling_entries': len(requests)}
    versions = {key: value for key, value in C.VERSIONS.items() if key != C.MOD} | {R['MOD']: '1.0.0'}
    return {'schema': 'rb26-end-central-nest-source/v1', 'status': 'OBSERVED', 'run_id': plan['run_id'],
            'world_seed': plan['world_seed'], 'dimension': 'minecraft:the_end', 'plan_sha256': R['sha'](plan_bytes),
            'code_sources': origins, 'versions': versions,
            'native_binding': {'biome': 'minecraft:the_end', 'placed': 'resourcefulbees:end_nests',
                               'configured': 'resourcefulbees:configured_end_nests', 'end_stone_placeable': True},
            'before': zero, 'before_read': counters, 'after_read': dict(counters), 'new_full_targets': targets,
            'returned_statuses': [row[2] for row in requests], 'native_feature_writes': 0,
            'chunks': [{'chunk': cell, 'count': 0, 'nests': []} for cell in targets],
            'unattributed': [], 'excluded_structures': []}


def census_log(plan_bytes, source):
    plan = R['parse'](plan_bytes)
    return (f'RB26ENDCENSUS PLAN_FROZEN {plan["run_id"]} {R["sha"](plan_bytes)} '
            f'targets={len(plan["targets"])} requests={len(plan["requests"])}\n'
            f'RB26ENDCENSUS CLOSED {plan["run_id"]} OBSERVED {R["sha"](R["encoded"](source))}\n')


def with_fixture_protocol_class(pilot):
    # Synthetic ZIP for Python replay only. javac checks real sidecar classes separately.
    data = BytesIO()
    with ZipFile(pilot) as old, ZipFile(data, 'w') as fixture_jar:
        for entry in old.infolist():
            fixture_jar.writestr(entry.filename, old.read(entry))
        fixture_jar.writestr('rb26/endscout/EndProtocol.class', b'\xca\xfe\xba\xbe\x00\x00\x00\x45')
    return data.getvalue()


def java_args(*properties):
    return R['P']['argfile']([*properties, R['P']['DEV_MAIN']]).encode('utf-8')


@contextmanager
def archive_bytes(files):
    read = Path.read_bytes
    resolve = Path.resolve
    with patch.object(Path, 'read_bytes', lambda path: files[path] if path in files else read(path)), \
            patch.object(Path, 'resolve', lambda path, strict=False: path if path in files else resolve(path, strict=strict)):
        yield


def archive_files(contents, proof):
    return contents | {'receipt.json': R['encoded'](proof | {'files': {name: R['sha'](data) for name, data in contents.items()}})}


class EndCensusContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.plan_bytes = R['frozen_plan'](R['SCOUT_RECEIPT'], RUN_ID)
        cls.plan = R['parse'](cls.plan_bytes)

    def test_sole_denominator_is_the_unchanged_central_frame(self):
        targets = self.plan['targets']
        self.assertEqual(len(targets), 113)
        self.assertEqual([p[:2] for p in self.plan['requests'] if p[2] == R['FULL']], targets)
        self.assertEqual(sum(p[2] == R['FEATURES'] for p in self.plan['requests']), 58)
        with self.assertRaisesRegex(ValueError, 'central frame order'):
            R['plan_for'](targets[::-1], RUN_ID)

    def source(self):
        return source_for(self.plan_bytes, ORIGINS)

    def summarize(self, source):
        return R['summarize'](self.plan_bytes, R['encoded'](source), ORIGINS, census_log(self.plan_bytes, source))

    def test_all_zero_is_a_complete_observation(self):
        self.assertEqual(self.summarize(self.source()), {'targets': 113, 'zero_targets': 113, 'targets_with_nests': 0,
                                                       'native_nests': 0, 'excluded_structure_nests': 0})

    def test_native_row_is_counted_and_off_target_nest_is_rejected(self):
        src = self.source()
        row = src['chunks'][0]
        cx, cz = row['chunk']
        nest = {'pos': [16 * cx + 2, 63, 16 * cz + 6], 'biome': 'minecraft:the_end', 'material': 'resourcefulbees:sample_nest',
                'occupants': ['resourcefulbees:ender_bee'], 'feature_chunk': row['chunk']}
        row.update(count=1, nests=[nest])
        src['native_feature_writes'] = 1
        self.assertEqual(self.summarize(src)['zero_targets'], 112)
        self.assertEqual(self.summarize(src)['native_nests'], 1)
        nest['pos'][0] += 16
        with self.assertRaisesRegex(ValueError, 'native nest row'):
            self.summarize(src)

    def test_missing_or_reordered_zero_rows_and_nonfresh_targets_fail(self):
        src = self.source()
        src['chunks'].pop()
        with self.assertRaisesRegex(ValueError, 'every ordered target'):
            self.summarize(src)
        src = self.source()
        src['chunks'].reverse()
        with self.assertRaisesRegex(ValueError, 'every ordered target'):
            self.summarize(src)
        src = self.source()
        src['new_full_targets'] = src['new_full_targets'][1:]
        with self.assertRaisesRegex(ValueError, 'fresh FULL targets'):
            self.summarize(src)

    def test_provider_before_plan_or_during_read_fails(self):
        for phase in ('before', 'after_read'):
            with self.subTest(phase=phase):
                src = self.source()
                src[phase]['provider_entries'] += 1
                with self.assertRaisesRegex(ValueError, 'fence|activity changed'):
                    self.summarize(src)


class EndExplicitCensusContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scout = R['SCOUT_RECEIPT'].parent
        census = R['WORK'] / 'receipts/rb26-end-census-pilot-01'
        cls.preflight = (scout / 'preflight.json').read_bytes()
        cls.scout_jar = with_fixture_protocol_class(scout / C.SIDECAR)
        cls.census_jar = with_fixture_protocol_class(census / R['PROBE'])
        cls.origins = C.pinned_origins(R['parse'](cls.preflight))
        cls.census_origins = R['census_origins'](R['parse'](cls.preflight))
        cls.desktop = b'Private child PID: 314\nPrivate child exit: 0\n'
        args = [*(f'-Drb26.controller.{key}=fixture' for key in ('game', 'profile', 'scenes')),
                R['P']['DEV_MAIN'], '--username', 'fixture']
        cls.template = {'files': {'java.args': R['P']['argfile'](args)}}

    def scout(self, seed, frame):
        protocol, digest = seeded_protocol(str(seed).encode('ascii')), APPROVED[seed]
        raw, witness = fixture(frame, seed, digest)
        witness['code_sources'] = self.origins
        # Keep the fixture's own serialization for the already-bound raw hash.
        raw_bytes, witness_bytes = scout_encoded(raw), scout_encoded(witness)
        status = witness['status']
        log = (f'RB26ENDSCOUT SCOUT_OPEN {SCOUT_ID}\n'
               f'RB26ENDSCOUT SCOUT_CLOSED {SCOUT_ID} {status} {C.sha(witness_bytes)}\n')
        _, summary = C.validate(protocol, raw_bytes, witness_bytes, SCOUT_ID, self.origins, log, digest)
        contents = {name: b'fixture' for name in C.REQUIRED_FILES}
        contents.update({'protocol.json': protocol, 'end-raw.json': raw_bytes, 'end-witness.json': witness_bytes,
                         'preflight.json': self.preflight, C.SIDECAR: self.scout_jar, 'client.log': log.encode(),
                         'java.args': R['S']['launch_args'](self.template, SCOUT_ID, self.origins, digest), 'desktop.txt': self.desktop})
        return archive_files(contents, {'schema': C.RECEIPT, 'baseline': C.BASELINE, 'protocol_sha256': digest,
                                        'run_id': SCOUT_ID, 'status': status, 'summary': summary, 'launch_attempted': True,
                                        'child_exit_confirmed': True, 'child_pid': 314, 'exit_code': 0,
                                        'runtime_policy': 'discard_after_receipt', 'probe_sha256': R['sha'](self.scout_jar)})

    def test_full_explicit_replay_with_seed_own_scout_and_archive(self):
        scout, census = Path('scout-fixture'), Path('census-fixture')
        for seed, digest in APPROVED.items():
            with self.subTest(seed=seed):
                scout_files = self.scout(seed, 65)
                files = {scout / name: data for name, data in scout_files.items()}
                with archive_bytes(files):
                    plan_bytes = R['frozen_plan'](scout / 'receipt.json', RUN_ID, digest)
                plan = R['parse'](plan_bytes)
                self.assertEqual(plan['world_seed'], seed)
                self.assertEqual(plan['targets'], R['parse'](scout_files['end-raw.json'])['central_end']['frame'])
                self.assertEqual(plan['scout_receipt_sha256'], R['sha'](scout_files['receipt.json']))
                self.assertEqual(plan['scout_raw_sha256'], R['sha'](scout_files['end-raw.json']))
                self.assertEqual([row[:2] for row in plan['requests'] if row[2] == R['FULL']], plan['targets'])
                self.assertNotEqual(len(plan['requests']), 171)
                source = source_for(plan_bytes, self.census_origins)
                log = census_log(plan_bytes, source)
                summary = R['summarize'](plan_bytes, R['encoded'](source), self.census_origins, log)
                self.assertEqual(summary['zero_targets'], 65)
                contents = {R['PLAN']: plan_bytes, R['SOURCE']: R['encoded'](source), R['PROBE']: self.census_jar,
                            'preflight.json': self.preflight, 'desktop.txt': self.desktop, 'client.log': log.encode(),
                            'protocol.json': scout_files['protocol.json'],
                            'java.args': R['launch_args'](self.template, plan_bytes, self.census_origins)}
                proof = {'schema': R['RECEIPT'], 'run_id': RUN_ID, 'status': 'OBSERVED', 'exit_code': 0,
                         'child_exit_confirmed': True, 'child_pid': 314, 'runtime_policy': 'discard_after_receipt',
                         'probe_sha256': R['sha'](self.census_jar), 'summary': summary}
                good = archive_files(contents, proof)
                with archive_bytes(files | {census / name: data for name, data in good.items()}):
                    self.assertEqual(R['replay'](census / 'receipt.json', scout / 'receipt.json', digest), summary)
                    with self.assertRaisesRegex(ValueError, 'frozen rb26-end-scout-pilot-01'):
                        R['replay'](census / 'receipt.json', scout / 'receipt.json')
                other = next(n for n in APPROVED if n != seed)
                for corrupt, message in [({'protocol.json': seeded_protocol(str(other).encode())}, 'protocol SHA-256 does not match'),
                                         ({'java.args': java_args(C.PROTOCOL_PROPERTY + digest, R['PLAN_PROPERTY'] + '0' * 64)}, 'JVM arguments')]:
                    bad = archive_files(contents | corrupt, proof)
                    with archive_bytes(files | {census / name: data for name, data in bad.items()}):
                        with self.assertRaisesRegex(ValueError, message):
                            R['replay'](census / 'receipt.json', scout / 'receipt.json', digest)

    def test_cross_seed_scout_and_short_scout_cannot_plan(self):
        directory = Path('scout-fixture')
        for seed, frame, expected, message in [(-7046029254386353131, 65, APPROVED[0], 'receipt schema or pins'),
                                               (0, 63, APPROVED[0], 'UNAVAILABLE')]:
            files = {directory / name: data for name, data in self.scout(seed, frame).items()}
            with archive_bytes(files), self.assertRaisesRegex(ValueError, message):
                R['frozen_plan'](directory / 'receipt.json', RUN_ID, expected)

    def test_exact_geometry_order_and_halo_required(self):
        targets = [list(cell) for cell in sorted(R['CENTRAL_CELLS'], key=lambda p: (p[1], p[0]))[:65]]
        plan = R['plan_for'](targets, RUN_ID, seed=0, digest=APPROVED[0])
        for changed, message in [(targets[:63], 'target count'), (targets[::-1], 'central frame order'),
                                 (targets[:-1] + [targets[0]], 'central frame order'),
                                 (targets[:-1] + [[15, 15]], 'central geometry'),
                                 (targets[:-1] + [[True, 0]], 'central geometry')]:
            with self.subTest(message=message), self.assertRaisesRegex(ValueError, message):
                R['request_rows'](changed)
        requests = plan['requests']
        x, z, status = requests[0]
        bad = [[x, z, R['FULL'] if status == R['FEATURES'] else R['FEATURES']], *requests[1:]]
        for changed in (requests[:-1], requests[::-1], bad, [[30, 30, status], *requests[1:]]):
            data = R['encoded'](plan | {'requests': changed})
            with self.assertRaisesRegex(ValueError, 'ordered End target/halo'):
                R['summarize'](data, R['encoded'](source_for(data, ORIGINS)), ORIGINS, '')

    def test_explicit_zero_seed_identity_and_zero_rows_are_typed(self):
        targets = [list(cell) for cell in sorted(R['CENTRAL_CELLS'], key=lambda p: (p[1], p[0]))[:65]]
        data = R['encoded'](R['plan_for'](targets, RUN_ID, seed=0, digest=APPROVED[0]))
        source = source_for(data, ORIGINS)
        source['world_seed'] = False
        with self.assertRaisesRegex(ValueError, 'native census identity'):
            R['summarize'](data, R['encoded'](source), ORIGINS, census_log(data, source))
        source['world_seed'] = 0
        source['chunks'].pop()
        with self.assertRaisesRegex(ValueError, 'every ordered target'):
            R['summarize'](data, R['encoded'](source), ORIGINS, census_log(data, source))


if __name__ == '__main__':
    unittest.main()
