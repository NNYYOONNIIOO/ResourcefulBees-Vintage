"""Exercises the contract with in-memory synthetic columns, never a game capture."""

from contextlib import redirect_stderr
from copy import deepcopy
from io import BytesIO, StringIO
import json
from pathlib import Path
import runpy
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

import scout_contract as c

RUN = '5962b2c4-be9a-4b7b-8a28-55bb8706ccac'
SKY, END, MID = 'minecraft:sky', 'minecraft:the_end', 'minecraft:end_midlands'
RUNNER = runpy.run_path(str(c.HERE / 'run-scout.py'))
FROZEN_SEEDS = (
    (0, '022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148'),
    (-7046029254386353131, '4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59'),
)


def protocol_path(seed):
    return c.HERE / f'protocol-seed-{seed}.json'


def encode(item):
    return json.dumps(item).encode('utf-8')


def synthetic(protocol, platform=c.FORGE, central_count=64, *, protocol_sha=c.PROTOCOL_SHA):
    result = dict(schema=c.RAW_SCHEMA, platform=platform, run_id=RUN, protocol_sha256=protocol_sha,
                  world_seed=protocol['world']['world_seed'])
    for name, layer in protocol['layers'].items():
        positions = list(c.candidate_positions(layer))
        central = name == 'central_end'
        biome = (SKY if platform == c.FORGE else END if central else MID)
        rows = [[cx, cz, [[biome, -1] for _ in range(16)]] for cx, cz in positions]
        count = central_count if central else 0
        for row in rows[:count]:
            for i in range(12):
                row[2][i][1] = i  # incl. Y=0
        result[name] = {'rows': rows}
        if central:
            result[name]['frame'] = [list(pos) for pos in positions[:count]]
    return result


def witness_for(protocol, raw, status='SCOUTED', frame=64, *, protocol_sha=c.PROTOCOL_SHA):
    witness = dict(schema=c.WITNESS_SCHEMA, status=status, run_id=RUN, protocol_sha256=protocol_sha,
                   forge='14.23.5.2859', ffd='1.7.1:9983436', active_mods=sorted(c.MODS), dimension=1,
                   preset='normal', world_seed=protocol['world']['world_seed'], structures=True,
                   difficulty='normal', game_mode='survival', mob_spawning=True,
                   provider='net.minecraft.world.WorldProviderEnd', generator='net.minecraft.world.gen.ChunkGeneratorEnd',
                   biome_source='net.minecraft.world.biome.BiomeProviderSingle', counters='provider_4_end_generator_2',
                   dragon='manager_present_no_saved_fight_unknown_unticked', native_noise_calls=1242,
                   raw_sha256=c.sha(raw), central_frame_chunks=frame,
                   before=dict.fromkeys(c.ZERO_COUNTS | c.WORLD_COUNTS, 0), after=dict.fromkeys(c.ZERO_COUNTS | c.WORLD_COUNTS, 0),
                   shutdown=dict.fromkeys(c.ZERO_COUNTS, 0))
    if status == 'UNAVAILABLE':
        witness['reason'] = 'short_central_frame'
    log = (f'[FML] Loading dimension 1 (open-world-end-scout) server\r\n[FML] Unloading dimension 1\r\n'
           f'[FML] [end scout] COMPLETE {RUN} {status}\r\n').encode('ascii')
    return witness, log


class EndScoutContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.protocol_raw = c.protocol_bytes()
        cls.protocol = c.parse(cls.protocol_raw)

    def test_gradle_wrapped_agent_manifest_is_accepted_only_in_main_section(self):
        line = 'Premain-Class: ' + c.AGENT
        for attributes, expected in ((line[:68] + '\r\n ' + line[68:], True),
                                     (line + '\r\n' + line, False),
                                     ('Other: value\r\n\r\nName: sample\r\n' + line, False)):
            with self.subTest(attributes=attributes):
                probe = BytesIO()
                with ZipFile(probe, 'w') as archive:
                    archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\n' + attributes + '\r\n\r\n')
                    for cls in (c.AGENT, c.TWEAKER, c.PACKAGE + '.EndScoutProbe', c.PACKAGE + '.EndRequests'):
                        archive.writestr(cls.replace('.', '/') + '.class', b'')
                    archive.writestr(c.PREFIX + 'EndScoutSource.class', b'func_180518_a func_177499_m func_73152_e')
                if expected:
                    c.check_probe(probe)
                    with self.assertRaisesRegex(ValueError, 'Rebuild the SRG End probe'):
                        c.check_probe(probe, seeded=True)
                else:
                    with self.assertRaisesRegex(ValueError, 'Missing End counter agent'):
                        c.check_probe(probe)

    def test_optional_protocol_accepts_the_two_frozen_inputs_and_only_seed_bytes(self):
        self.assertEqual(c.validate_protocol(self.protocol_raw), self.protocol)
        token = b'"world_seed": 1313166164'
        for seed, expected_sha in FROZEN_SEEDS:
            raw = protocol_path(seed).read_bytes()
            self.assertEqual(raw, self.protocol_raw.replace(token, f'"world_seed": {seed}'.encode('ascii')))
            with self.subTest(seed=seed):
                self.assertEqual(c.validate_protocol(raw, expected_sha)['world']['world_seed'], seed)
                with self.assertRaisesRegex(ValueError, 'SHA-256.*expected pin'):
                    c.validate_protocol(raw)
        altered = self.protocol_raw.replace(b'"minimum_frame_chunks": 64', b'"minimum_frame_chunks": 63')
        with self.assertRaisesRegex(ValueError, 'outside world_seed'):
            c.validate_protocol(altered, c.sha(altered))
        for bad in (b'"0"', b'true', b'0.0', b'1e0', b'00', b'9223372036854775808', b'-9223372036854775809',
                    b'0, "world_seed": 0'):
            altered = self.protocol_raw.replace(token, b'"world_seed": ' + bad)
            with self.subTest(seed_token=bad), self.assertRaises(ValueError):
                c.validate_protocol(altered, c.sha(altered))

    def test_cli_requires_the_launch_pair_and_keeps_replay_archive_only(self):
        main = RUNNER['main']
        seed, pin = FROZEN_SEEDS[0]
        proto = ['--protocol', str(protocol_path(seed))]
        sha_arg = ['--expected-protocol-sha256', pin]
        replay_arg = ['--verify-receipt', 'archive.json']
        launch = Mock(return_value=0)
        replay = Mock(return_value=0)
        with patch.dict(main.__globals__, {'run': launch, 'verify_receipt': replay}):
            for flags in (proto, sha_arg, replay_arg + proto + sha_arg, replay_arg + [sha_arg[0], pin.upper()]):
                with self.subTest(flags=flags), patch('sys.argv', ['run-scout.py', *flags]), redirect_stderr(StringIO()):
                    with self.assertRaises(SystemExit) as error:
                        main()
                    self.assertEqual(error.exception.code, 2)
            launch.assert_not_called()
            replay.assert_not_called()
            for flags, expected in ((replay_arg, c.PROTOCOL_SHA), (replay_arg + sha_arg, pin)):
                with patch('sys.argv', ['run-scout.py', *flags]):
                    self.assertEqual(main(), 0)
                replay.assert_called_with(Path('archive.json'), protocol_sha=expected)

    def test_run_checks_frozen_protocol_before_preflight(self):
        run = RUNNER['run']
        stop = ValueError('stop before any runtime access')
        preflight = Mock(side_effect=stop)
        with patch.dict(run.__globals__, {'preflight': preflight}):
            for seed, pin in FROZEN_SEEDS:
                args = SimpleNamespace(protocol=protocol_path(seed), expected_protocol_sha256=c.PROTOCOL_SHA)
                with self.assertRaisesRegex(ValueError, 'SHA-256.*expected pin'):
                    run(args)
                preflight.assert_not_called()
                args.expected_protocol_sha256 = pin
                with self.assertRaisesRegex(ValueError, str(stop)):
                    run(args)
                passed_args, rules = preflight.call_args.args
                self.assertIs(passed_args, args)
                self.assertEqual(rules['world']['world_seed'], seed)
                preflight.reset_mock()

    def test_seeded_census_binds_raw_witness_and_the_complete_nonpilot_frame(self):
        for index, (seed, pin) in enumerate(FROZEN_SEEDS):
            other_seed, other_pin = FROZEN_SEEDS[1 - index]
            protocol = c.validate_protocol(protocol_path(seed).read_bytes(), pin)
            count = 65 + index
            sampled = synthetic(protocol, central_count=count, protocol_sha=pin)
            frame = sampled['central_end']['frame']
            requests = len({(x + dx, z + dz) for x, z in frame for dx in range(2) for dz in range(2)})
            raw = encode(sampled)
            witness, log = witness_for(protocol, raw, 'OBSERVED', count, protocol_sha=pin)
            totals = dict(provider_entries=requests, end_generate_or_populate_entries=requests + count,
                          chunk_load_events=requests, disk_load_events=0, population_events=count)
            witness.update(census=dict(requests=requests, loaded=requests, populated=count,
                                       rows=[{'chunk': cell, 'nests': []} for cell in frame]),
                           shutdown=totals, census_after=totals.copy())
            marker = f'[FML] [end census] REQUESTS_BEGIN {RUN} {c.sha(raw)} {requests}\r\n'.encode('ascii')
            log = log.replace(b'[FML] Unloading', marker + b'[FML] Unloading')
            with self.subTest(seed=seed):
                status, summary = c.validate_capture(protocol, RUN, witness, raw, log, True, protocol_sha=pin)
                self.assertEqual(status, 'OBSERVED')
                self.assertEqual(summary['census'], {'completed_chunks': count, 'nests': 0, 'occupants': {}})
                with self.assertRaisesRegex(ValueError, 'differs from replay'):
                    c.validate_capture(protocol, RUN, {**witness, 'world_seed': other_seed}, raw, log, True, protocol_sha=pin)
                with self.assertRaisesRegex(ValueError, 'Raw End scout identity'):
                    c.validate_capture(protocol, RUN, witness, encode({**sampled, 'protocol_sha256': other_pin}), log, True, protocol_sha=pin)
                with self.assertRaisesRegex(ValueError, 'Missing frozen End census request marker'):
                    c.validate_capture(protocol, RUN, witness, raw, log.replace(marker, b''), True, protocol_sha=pin)
                witness['census']['rows'].pop()
                with self.assertRaisesRegex(ValueError, 'including empty rows'):
                    c.validate_capture(protocol, RUN, witness, raw, log, True, protocol_sha=pin)

    def test_seeded_short_frame_never_yields_a_census(self):
        seed, pin = FROZEN_SEEDS[0]
        protocol = c.validate_protocol(protocol_path(seed).read_bytes(), pin)
        raw = encode(synthetic(protocol, central_count=63, protocol_sha=pin))
        witness, log = witness_for(protocol, raw, 'UNAVAILABLE', 63, protocol_sha=pin)
        status, summary = c.validate_capture(protocol, RUN, witness, raw, log, True, protocol_sha=pin)
        self.assertEqual(status, 'UNAVAILABLE')
        self.assertNotIn('census', summary)
        with self.assertRaisesRegex(ValueError, 'differs from replay'):
            c.validate_capture(protocol, RUN, {**witness, 'census': {}}, raw, log, True, protocol_sha=pin)

    def test_frozen_geometry_counts_and_boundaries(self):
        layers = self.protocol['layers']
        central = list(c.candidate_positions(layers['central_end']))
        outer = list(c.candidate_positions(layers['outer_geometry']))
        self.assertEqual((len(central), len(outer)), (736, 506))
        self.assertIn((15, 0), central)
        self.assertNotIn((-16, 0), central)  # z=15 on that edge crosses the circle
        self.assertNotIn((15, 15), central)
        self.assertIn((80, 0), outer)
        self.assertNotIn((-80, 0), outer)  # closest blocks lie inside the inner circle
        self.assertNotIn((81, 0), outer)  # off the fixed lattice
        self.assertNotIn((96, 0), outer)  # far corner crosses the outer circle

    def test_forge_base_columns_and_void_survive_replay(self):
        summary = c.validate_raw(synthetic(self.protocol), self.protocol, RUN, c.FORGE)
        central, outer = summary['central_end'], summary['outer_geometry']
        self.assertEqual(central['frame_chunks'], 64)
        self.assertEqual(central['end_stone_columns_by_native_biome'], {SKY: 768})
        self.assertEqual(central['native_biome_columns'], {SKY: 11776})
        self.assertEqual(outer['void_columns'], 8096)
        self.assertNotIn('frame_chunks', outer)

    def test_reference_requires_joint_central_match_and_keeps_actual_outer_names(self):
        raw = synthetic(self.protocol, platform=c.REFERENCE, central_count=1)
        raw['central_end']['rows'][0][2][11][0] = MID
        raw['central_end']['frame'].clear()
        for sample in raw['outer_geometry']['rows'][0][2][:12]:
            sample[1] = 63
        summary = c.validate_raw(raw, self.protocol, RUN, c.REFERENCE)
        self.assertEqual(summary['central_end']['frame_chunks'], 0)
        self.assertEqual(summary['outer_geometry']['end_stone_columns_by_native_biome'], {MID: 12})
        self.assertEqual(summary['outer_geometry']['terrain_coverage_chunks'], 1)

    def test_no_forge_biome_translation_in_either_geometry(self):
        for layer in self.protocol['layers']:
            raw = synthetic(self.protocol)
            raw[layer]['rows'][0][2][0][0] = MID
            with self.subTest(layer=layer), self.assertRaisesRegex(ValueError, 'Unexpected native End biome'):
                c.validate_raw(raw, self.protocol, RUN, c.FORGE)

    def test_missing_row_reordered_row_and_claimed_frame_rejected(self):
        for case in ('missing', 'swapped', 'claimed'):
            raw = synthetic(self.protocol)
            if case == 'missing':
                raw['central_end']['rows'].pop()
            if case == 'swapped':
                rows = raw['outer_geometry']['rows']
                rows[0], rows[1] = rows[1], rows[0]
            if case == 'claimed':
                raw['central_end']['rows'][0][2][11][1] = -1
            with self.subTest(case=case), self.assertRaises(ValueError):
                c.validate_raw(raw, self.protocol, RUN, c.FORGE)

    def test_out_of_range_or_noninteger_heights_rejected(self):
        raw = synthetic(self.protocol)
        for top in (128, -2, True, 1.0, None):
            raw['central_end']['rows'][0][2][0][1] = top
            with self.subTest(top=top), self.assertRaisesRegex(ValueError, 'Invalid base top Y'):
                c.validate_raw(raw, self.protocol, RUN, c.FORGE)

    def test_success_and_short_frame_are_distinct_exit_zero_observations(self):
        for status, frame in (('SCOUTED', 64), ('UNAVAILABLE', 63)):
            raw = encode(synthetic(self.protocol, central_count=frame))
            witness, log = witness_for(self.protocol, raw, status=status, frame=frame)
            with self.subTest(status=status):
                actual, _ = c.validate_capture(self.protocol, RUN, witness, raw, log)
                self.assertEqual(actual, status)
                with self.assertRaisesRegex(ValueError, 'Missing or misordered'):
                    c.validate_capture(self.protocol, RUN, witness, raw, log.splitlines()[-1])

    def test_zero_loaded_alone_does_not_prove_no_request(self):
        raw = encode(synthetic(self.protocol))
        witness, log = witness_for(self.protocol, raw)
        for stage, key in (('before', 'provider_entries'), ('after', 'end_generate_or_populate_entries'),
                           ('after', 'end_total_time'), ('shutdown', 'chunk_load_events')):
            checked = deepcopy(witness)
            checked[stage][key] = 1
            with self.subTest(stage=stage, key=key), self.assertRaisesRegex(ValueError, 'nonzero or missing'):
                c.validate_capture(self.protocol, RUN, checked, raw, log)
        witness['native_noise_calls'] -= 1
        with self.assertRaisesRegex(ValueError, 'differs from replay'):
            c.validate_capture(self.protocol, RUN, witness, raw, log)

    def test_footprint_allows_only_native_empty_directories_and_lock(self):
        audit = dict(directories=['DIM1', 'DIM1/data', 'data', 'data/advancements', 'data/functions', 'playerdata'],
                     session_lock_hex='000001abcdef6789')
        RUNNER['verify_footprint'](audit)
        for change in (dict(directories=['DIM1', 'DIM1/region', 'data', 'playerdata']),
                       dict(directories=['data', 'playerdata']), dict(session_lock_hex='0000000000000000')):
            with self.subTest(change=change), self.assertRaises(ValueError):
                RUNNER['verify_footprint']({**audit, **change})

    def test_census_requires_every_frozen_target_and_fresh_native_events(self):
        frame = [[-2, -5], [-1, -5]]
        record = {'chunk': frame[0], 'nests': [{'pos': [-32, 62, -80], 'material': 'resourcefulbees:nest/chorus/1',
                                               'occupants': ['resourcefulbees:ender_bee']}]}
        census = dict(requests=6, loaded=6, populated=2, rows=[record, {'chunk': frame[1], 'nests': []}])
        counts = dict(provider_entries=1000, end_generate_or_populate_entries=8,
                      chunk_load_events=6, disk_load_events=0, population_events=2)
        witness = dict(census=census, census_after=counts, shutdown=deepcopy(counts))
        self.assertEqual(c.validate_census(frame, witness),
                         {'completed_chunks': 2, 'nests': 1, 'occupants': {'resourcefulbees:ender_bee': 1}})
        altered = deepcopy(witness)
        altered['census']['rows'].pop()
        with self.assertRaisesRegex(ValueError, 'including empty rows'):
            c.validate_census(frame, altered)
        altered = deepcopy(witness)
        altered['census_after']['disk_load_events'] = altered['shutdown']['disk_load_events'] = 1
        with self.assertRaisesRegex(ValueError, 'Missing native End event counts'):
            c.validate_census(frame, altered)

    def test_census_does_not_accept_counts_from_another_chunk_or_nest(self):
        frame = [[-2, -5]]
        nest = {'pos': [-32, 62, -80], 'material': 'resourcefulbees:nest/chorus/1',
                'occupants': ['resourcefulbees:ender_bee']}
        counts = dict(provider_entries=99, end_generate_or_populate_entries=5,
                      chunk_load_events=4, disk_load_events=0, population_events=1)
        for change in ({'pos': [-16, 62, -80]}, {'material': 'resourcefulbees:nest/oak/1'}):
            data = dict(requests=4, loaded=4, populated=1, rows=[{'chunk': frame[0], 'nests': [{**nest, **change}]}])
            with self.subTest(change=change), self.assertRaisesRegex(ValueError, 'Invalid End nest position or material'):
                c.validate_census(frame, dict(census=data, census_after=counts, shutdown=counts))

    def test_census_allows_only_empty_cache_headers_inside_the_fixed_region(self):
        audit = dict(directories=['DIM1', 'DIM1/data', 'DIM1/region', 'data', 'playerdata'],
                     session_lock_hex='000001abcdef6789', empty_region_headers=['DIM1/region/r.-1.0.mca'])
        RUNNER['verify_footprint'](audit, census=True)
        with self.assertRaisesRegex(ValueError, 'Unexpected End region cache headers'):
            RUNNER['verify_footprint']({**audit, 'empty_region_headers': ['DIM1/region/r.1.0.mca']}, census=True)

    def scout_archive(self, protocol_raw, protocol_sha):
        receipt = Path('in-memory-only.json')
        outputs = RUNNER['outputs_for'](receipt)
        protocol = c.validate_protocol(protocol_raw, protocol_sha)
        raw = encode(synthetic(protocol, protocol_sha=protocol_sha))
        witness, log = witness_for(protocol, raw, protocol_sha=protocol_sha)
        status, summary = c.validate_capture(protocol, RUN, witness, raw, log, protocol_sha=protocol_sha)
        data = dict(raw=raw, witness=encode(witness), log=log, protocol=protocol_raw)
        proof = dict(schema=c.RECEIPT_SCHEMA, status=status, run_id=RUN, protocol_sha256=protocol_sha,
                     scope='scout_only_no_census', launch_attempted=True, child_exit_confirmed=True, jvm_exit=0, jvm_pid=123,
                     runtime=dict(path='rb-active-instance', policy='discard_after_receipt'), error=None, scout=summary,
                     inputs_sha256={**RUNNER['pins'](protocol), 'port': '1' * 64, 'probe': '2' * 64},
                     world_footprint=dict(directories=['DIM1', 'data', 'playerdata'], session_lock_hex='000001abcdef6789'),
                     files={key: dict(file=path.name, sha256=c.sha(data[key])) for key, path in outputs.items()})
        return receipt, proof, outputs, {receipt: encode(proof), **{path: data[key] for key, path in outputs.items()}}

    def test_archive_replay_rejects_mutated_siblings_before_validation(self):
        receipt, _, outputs, archived = self.scout_archive(self.protocol_raw, c.PROTOCOL_SHA)
        replay = RUNNER['verify_receipt']
        with patch.dict(replay.__globals__, {'read': lambda path, _: archived[path]}), patch('builtins.print'):
            self.assertEqual(replay(receipt), 0)
            archived[outputs['raw']] += b'\n'
            with self.assertRaisesRegex(ValueError, 'Archived raw differs'):
                replay(receipt)

    def test_seeded_replay_requires_the_external_pin_not_the_claimed_archive_hash(self):
        replay = RUNNER['verify_receipt']
        for index, (seed, pin) in enumerate(FROZEN_SEEDS):
            other_seed, other_pin = FROZEN_SEEDS[1 - index]
            receipt, proof, outputs, archived = self.scout_archive(protocol_path(seed).read_bytes(), pin)
            with self.subTest(seed=seed), patch.dict(replay.__globals__, {'read': lambda path, _: archived[path]}), patch('builtins.print'):
                self.assertEqual(replay(receipt, protocol_sha=pin), 0)
                with self.assertRaisesRegex(ValueError, 'Receipt protocol SHA-256'):
                    replay(receipt)
                with self.assertRaisesRegex(ValueError, 'Receipt protocol SHA-256'):
                    replay(receipt, protocol_sha=other_pin)
                archived[outputs['protocol']] = protocol_path(other_seed).read_bytes()
                proof['files']['protocol']['sha256'] = other_pin
                archived[receipt] = encode(proof)
                with self.assertRaisesRegex(ValueError, 'SHA-256.*expected pin'):
                    replay(receipt, protocol_sha=pin)

    def test_duplicate_json_keys_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Duplicate JSON key'):
            c.parse(b'{"schema": 0, "schema": 1}')


if __name__ == '__main__':
    unittest.main()
