"""In-memory fixtures for the two-platform frame and the 26.3 launch evidence."""

from copy import deepcopy
import json
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import contract as c

RUN_ID = '71824178-70e8-4e25-be7c-09ce2f41b8b9'
PROTOCOL = c.COMMON['protocol_bytes']()
RULES = c.parse(PROTOCOL)
ORIGINS = {'engine': 'engine', 'rb': 'rb', 'neoforge': 'neoforge', 'sidecar': 'sidecar'}
APPROVED = {0: '022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148',
            -7046029254386353131: '4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59'}
PILOT_SEED_TOKEN = b'"world_seed": 1313166164'


def seeded_protocol(token):
    return PROTOCOL.replace(PILOT_SEED_TOKEN, b'"world_seed": ' + token, 1)


def encoded(value):
    return json.dumps(value).encode('utf-8')


def fixture(frame=64, seed=RULES['world']['world_seed'], digest=c.PROTOCOL):
    raw = {'schema': c.COMMON['RAW_SCHEMA'], 'platform': c.COMMON['REFERENCE'], 'run_id': RUN_ID,
           'protocol_sha256': digest, 'world_seed': seed}
    for name, layer in RULES['layers'].items():
        central = name == 'central_end'
        positions = list(c.COMMON['candidate_positions'](layer))
        rows = []
        for i, (x, z) in enumerate(positions):
            surface = [['minecraft:the_end', 63]] * (12 if i < frame else 11) if central else [['minecraft:end_midlands', 68]] * 12
            void = ['minecraft:the_end' if central else 'minecraft:end_barrens', -1]
            rows.append([x, z, surface + [void] * (16 - len(surface))])
        raw[name] = {'rows': rows}
        if central:
            raw[name]['frame'] = [list(pos) for pos in positions[:frame]]
    status = 'SCOUTED' if frame >= 64 else 'UNAVAILABLE'
    witness = {'schema': c.WITNESS, 'status': status, 'run_id': RUN_ID, 'protocol_sha256': digest,
               'world_seed': raw['world_seed'], 'versions': c.VERSIONS, 'code_sources': ORIGINS, 'world': c.WORLD,
               'raw_sha256': c.sha(encoded(raw)), 'central_frame_chunks': frame, 'native_column_reads': 19872,
               'before': dict.fromkeys(c.ZERO, 0), 'after': dict.fromkeys(c.ZERO, 0)}
    if frame < 64:
        witness['reason'] = 'short_central_frame'
    return raw, witness


def validate(raw, witness, log=None, *, protocol=PROTOCOL, digest=None):
    if log is None:
        log = f'RB26ENDSCOUT SCOUT_OPEN {RUN_ID}\nRB26ENDSCOUT SCOUT_CLOSED {RUN_ID} {witness["status"]} {c.sha(encoded(witness))}\n'
    return c.validate(protocol, encoded(raw), encoded(witness), RUN_ID, ORIGINS, log, digest)


class EndReferenceContractTest(unittest.TestCase):
    def test_approved_exact_seeds_include_zero_and_a_negative_long(self):
        for seed, digest in APPROVED.items():
            with self.subTest(seed=seed):
                protocol = seeded_protocol(str(seed).encode('ascii'))
                self.assertEqual(protocol, (c.HERE.parent / f'protocol-seed-{seed}.json').read_bytes())
                self.assertEqual(c.sha(protocol), digest)
                self.assertEqual(c.check_protocol(protocol, digest)['world']['world_seed'], seed)
                raw, witness = fixture(65, seed, digest)
                self.assertEqual(validate(raw, witness, protocol=protocol, digest=digest)[0], 'SCOUTED')
        protocol = seeded_protocol(b'0')
        self.assertEqual(validate(*fixture(63, 0, APPROVED[0]), protocol=protocol, digest=APPROVED[0])[0], 'UNAVAILABLE')

    def test_rules_cannot_change_even_with_a_new_sha(self):
        data = seeded_protocol(b'0')
        with self.assertRaisesRegex(ValueError, 'SHA-256 does not match'):
            c.check_protocol(data, c.PROTOCOL)
        for before, after in [(b'"minimum_frame_chunks": 64', b'"minimum_frame_chunks": 63'),
                              (b'"structures": true', b'"structures": 1'),
                              (b'"native_biome_y": 64', b'"native_biome_y": 64.0'),
                              (b'9983436', b'9983437')]:
            changed = data.replace(before, after, 1)
            self.assertNotEqual(changed, data)
            with self.subTest(after=after), self.assertRaisesRegex(ValueError, 'outside world_seed'):
                c.check_protocol(changed, c.sha(changed))

    def test_invalid_seed_or_duplicate_key_cannot_be_resigned(self):
        for token in (b'false', b'"0"', b'0.0', b'0e0', b'null', b'9223372036854775808', b'-9223372036854775809'):
            data = seeded_protocol(token)
            with self.subTest(token=token), self.assertRaisesRegex(ValueError, 'integer End world_seed|signed 64-bit range'):
                c.check_protocol(data, c.sha(data))
        data = seeded_protocol(b'0, "world_seed": 0')
        with self.assertRaisesRegex(ValueError, 'outside world_seed|Duplicate JSON key'):
            c.check_protocol(data, c.sha(data))

    def test_protocol_cli_pair_and_explicit_launch_argument(self):
        for path, digest in [(None, APPROVED[0]), (Path('fixture.json'), None)]:
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, 'supplied together'):
                c.requested_protocol(SimpleNamespace(protocol=path, expected_protocol_sha256=digest))
        arg = encoded(c.PROTOCOL_PROPERTY + APPROVED[0]) + b'\n'
        main = encoded(c.PREFLIGHT['DEV_MAIN']) + b'\n'
        c.check_launch_arg(arg + main, c.PROTOCOL_PROPERTY, APPROVED[0])
        for data in (arg + arg + main, encoded(c.PROTOCOL_PROPERTY + c.PROTOCOL) + b'\n' + main, main, main + arg):
            with self.assertRaisesRegex(ValueError, 'JVM arguments'):
                c.check_launch_arg(data, c.PROTOCOL_PROPERTY, APPROVED[0])

    def test_raw_witness_and_receipt_cannot_cross_seeds(self):
        other = -7046029254386353131
        protocol = seeded_protocol(b'0')
        raw, witness = fixture(65, other, APPROVED[other])
        with self.assertRaisesRegex(ValueError, 'Raw End scout identity'):
            validate(raw, witness, protocol=protocol, digest=APPROVED[0])
        raw, _ = fixture(65, 0, APPROVED[0])
        witness['raw_sha256'] = c.sha(encoded(raw))
        with self.assertRaisesRegex(ValueError, 'witness'):
            validate(raw, witness, protocol=protocol, digest=APPROVED[0])
        proof = {'schema': c.RECEIPT, 'baseline': c.BASELINE, 'protocol_sha256': APPROVED[other]}
        with self.assertRaisesRegex(ValueError, 'receipt schema or pins'):
            c.replay(Path('no-read'), proof, APPROVED[0])

    def test_exact_geometry_and_separate_outer_diagnostic(self):
        status, summary = validate(*fixture())
        self.assertEqual(status, 'SCOUTED')
        self.assertEqual(summary['central_end']['candidate_chunks'], 736)
        self.assertEqual(summary['central_end']['frame_chunks'], 64)
        self.assertEqual(summary['outer_geometry']['candidate_chunks'], 506)
        self.assertEqual(summary['outer_geometry']['end_stone_columns_by_native_biome'], {'minecraft:end_midlands': 6072})
        self.assertEqual(summary['outer_geometry']['void_columns'], 2024)
        self.assertNotIn('frame_chunks', summary['outer_geometry'])

    def test_truthful_short_frame(self):
        raw, witness = fixture(63)
        self.assertEqual(validate(raw, witness)[0], 'UNAVAILABLE')
        witness.pop('reason')
        with self.assertRaisesRegex(ValueError, 'witness'):
            validate(raw, witness)

    def test_qualifying_stone_must_also_be_central_native_biome(self):
        raw, witness = fixture()
        raw['central_end']['rows'][0][2][0] = ['minecraft:end_highlands', 63]
        witness['raw_sha256'] = c.sha(encoded(raw))
        with self.assertRaisesRegex(ValueError, 'Central frame'):
            validate(raw, witness)

    def test_forge_biome_and_fake_height_rejected(self):
        for point, message in [(['minecraft:sky', 64], 'native End biome'), (['minecraft:the_end', 128], 'base top Y')]:
            with self.subTest(point=point):
                raw, witness = fixture()
                raw['central_end']['rows'][0][2][0] = point
                witness['raw_sha256'] = c.sha(encoded(raw))
                with self.assertRaisesRegex(ValueError, message):
                    validate(raw, witness)

    def test_missing_or_nonzero_native_fence_rejected(self):
        raw, base = fixture()
        for phase, key, value in [('before', 'provider_entries', 1), ('after', 'holder_scheduling_entries', 1),
                                  ('after', 'end_game_time', 1), ('before', 'ticket_entries', False)]:
            with self.subTest(phase=phase, key=key):
                witness = deepcopy(base)
                witness[phase][key] = value
                with self.assertRaisesRegex(ValueError, 'End fence'):
                    validate(raw, witness)
        base['after'].pop('pending_generation')
        with self.assertRaisesRegex(ValueError, 'after'):
            validate(raw, base)

    def test_log_must_bind_both_markers_and_witness_hash(self):
        raw, witness = fixture()
        open_marker = f'RB26ENDSCOUT SCOUT_OPEN {RUN_ID}'
        for log in (open_marker, f'{open_marker}\nRB26ENDSCOUT SCOUT_CLOSED {RUN_ID} SCOUTED {"0" * 64}'):
            with self.subTest(log=log), self.assertRaisesRegex(ValueError, 'Client log'):
                validate(raw, witness, log)
        witness['code_sources'] = ORIGINS | {'engine': 'stand-in'}
        with self.assertRaisesRegex(ValueError, 'witness'):
            validate(raw, witness)

    def test_exit_must_confirm_one_pid_in_order(self):
        start = 'Private child PID: 37\n'
        stop = 'Private child exit: 0\n'
        self.assertEqual(c.child_exit(start + stop, 0), 37)
        self.assertEqual(c.child_exit((start + stop).replace('\n', '\r\n'), 0), 37)
        self.assertIsNone(c.child_exit(stop + start, 0))
        self.assertIsNone(c.child_exit(start + start + stop, 0))
        self.assertIsNone(c.child_exit(start, 0))
        self.assertIsNone(c.child_exit(start + stop, 124))
        self.assertIsNone(c.child_exit(start + 'Private child exit: 259\n', 259))

    def test_replay_rejects_altered_archive_bytes(self):
        proof = {'schema': c.RECEIPT, 'baseline': c.BASELINE, 'protocol_sha256': c.PROTOCOL,
                 'files': dict.fromkeys(c.REQUIRED_FILES, c.sha(b'unchanged'))}
        evidence = Path('rb26-end-scout-fake')

        def read(path):
            return b'changed' if path.name == 'end-raw.json' else b'unchanged'

        with patch.object(Path, 'resolve', lambda p, strict: p), patch.object(Path, 'read_bytes', read):
            with self.assertRaisesRegex(ValueError, 'SHA-256 mismatch for end-raw.json'):
                c.replay(evidence, proof)


if __name__ == '__main__':
    unittest.main()
