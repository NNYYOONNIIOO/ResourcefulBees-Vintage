"""Synthetic contract tests only; these records are not release/runtime evidence."""

from contextlib import redirect_stderr, redirect_stdout
import gzip
from io import BytesIO, StringIO
import json
from pathlib import Path
import runpy
import stat
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from uuid import UUID

import census_contract as c
import verify as v
from census_contract import cell


RUNNER = runpy.run_path(str(Path(__file__).with_name('run-census.py')))


def wire(obj):
    return (json.dumps(obj, separators=(',', ':')) + '\n').encode('utf-8')


class CensusContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.protocol = v.load_protocol()
        cls.run_id = str(UUID(int=7))
        cls.rb_sha = 'b' * 64
        cls.rb_trace_sha = 'e' * 64
        cls.raw = cls.scout()
        cls.plan = cls.make_plan(cls.raw)

    @classmethod
    def identity(cls, schema):
        return dict(schema=schema, run_id=cls.run_id, protocol_sha256=c.PROTOCOL_SHA256)

    def bound(self, schema):
        return self.identity(schema) | {'protocol_sha256': c.protocol_pin(self.protocol['world_seed'])}

    def use_seed(self, seed):
        pin = c.protocol_pin(seed)
        self.protocol = c.parse_protocol(c.protocol_bytes(seed), pin)
        self.raw = self.raw | {'protocol_sha256': pin}
        self.plan = self.plan | {'protocol_sha256': pin, 'scout': self.raw}

    @classmethod
    def scout(cls):
        rows, frame = [], []
        for z in range(-48, 48):
            for x in range(-48, 48):
                eligible = (x + 2 * z) % 13 == 0
                values = [0] * 12 + [1, 2, 3, 4] if eligible else [4] * 16
                rows.append(dict(chunk=[x, z], layers=[values] * 3, wastes_masks=[4095] * 3 if eligible else [0] * 3))
                if eligible:
                    frame.append([x, z])
        return dict(cls.identity('rb-open-world-forge/nether-scout-raw-v1'), rows=rows, frame=frame,
                    xyz_queries=442368, palette=[dict(ffd_id=ffd, legacy='minecraft:hell') for ffd in c.PALETTE])

    @classmethod
    def make_plan(cls, raw):
        def rank(pair):
            x, z = pair
            return c.sha(f'rb-world-distribution/v1/census/23153817885429061/{x}/{z}'.encode()), pair
        targets = sorted(raw['frame'], key=rank)[:128] if len(raw['frame']) >= 128 else []
        halo = sorted({(x + dx, z + dz) for x, z in targets for dx in (-1, 0, 1) for dz in (-1, 0, 1)},
                      key=lambda p: (p[1], p[0]))
        return dict(cls.identity(c.PREFIX + 'plan-v1'), scout=raw, targets=targets, provider_requests=[list(p) for p in halo],
                    draw_seed=23153817885429061, draw_count=128, halo=1)

    def bundle(self, plan=None):
        plan = self.plan if plan is None else plan
        provider_count = len(plan['provider_requests'])
        stable = dict(provider_entries=provider_count * 3 + 4, chunk_load_events=provider_count + 1,
                      disk_load_events=0, population_events=len(plan['targets']))
        settings = {k: v for k, v in self.protocol['world'].items() if k not in ('players', 'world_ticks_through_census')}
        settings.update(dimension=-1, same_as_generator_source=True, api_world_is_null=True, ffd_mode='AUTO', min_y=0,
                        provider_terrain_height=128, world_build_height=256,
                        attached_xyz_source='xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource')
        witness = dict(self.bound(c.PREFIX + 'witness-v1'), status='OBSERVED', world_seed=self.protocol['world_seed'],
                       rb_jar_entry_sha256=self.rb_sha, rb_trace_input_sha256=self.rb_trace_sha,
                       active_mods=['FML', 'farmers_future_delight', 'forge', 'mcp', 'minecraft', 'resourcefulbees'],
                       forge='14.23.5.2859', ffd='1.7.1:9983436', generator=self.protocol['forge']['generator'], effective_settings=settings,
                       frame_chunks=len(plan['scout']['frame']), xyz_queries=442368)
        for phase in ('before_scout', 'after_scout', 'frozen_before_requests'):
            witness[phase] = dict.fromkeys(c.COUNTERS | c.WORLD_COUNTERS, 0)
        for phase in ('before_read', 'after_read', 'shutdown'):
            witness[phase] = stable.copy()
        witness['after_census_worlds'] = dict(dict.fromkeys(c.WORLD_COUNTERS, 0), nether_loaded=provider_count + 1)
        if plan['provider_requests']:
            witness['last_direct_request'] = plan['provider_requests'][-1]
        rows = dict(self.bound(c.PREFIX + 'rows-v1'), direct_requests=provider_count, loaded_request_chunks=provider_count,
                    loaded_chunks=provider_count + 1, native_requests=stable['provider_entries'], provider_entry_order=c.KINDS,
                    native_outside_plan=[dict(chunk=[-60, 53], work_entries=[1, 1, 1, 1], resident_hits=[0] * 4,
                                              loaded=True, load_seq=1)], native_in_plan=[], rows=[])
        seq = 1
        for i, (x, z) in enumerate(plan['targets']):
            row = dict(chunk=[x, z], terrain_populated=True, was_ticked=False, load_seq=seq + 1, ffd_pre_seq=seq + 2,
                       ffd_post_seq=seq + 3, rb_enter_seq=seq + 4, rb_return_seq=seq + 6,
                       examined_positions=65536, nests=[], transient_placements=[])
            if i < 3:
                row['nests' if i < 2 else 'transient_placements'].append(dict(
                    pos=[16 * x, 166, 16 * z], block='resourcefulbees:nest/crimson/1', facing='north',
                    ffd_biome=c.PALETTE[0 if i != 1 else 2], biome='minecraft:hell', attribution='traced_natural',
                    placement_seq=seq + 5, occupants=[dict(species='resourcefulbees:gold_bee', ticks_in_hive=17,
                                                           hive_time=1800, min_occupation_ticks=3600)]))
            seq += 6
            rows['rows'].append(row)
        target_loads = {cell(row['chunk']): row['load_seq'] for row in rows['rows']}
        for coord in plan['provider_requests']:
            load_seq = target_loads.get(cell(coord))
            if load_seq is None:
                seq += 1
                load_seq = seq
            rows['native_in_plan'].append(dict(chunk=coord, work_entries=[1, 1, 1, 0], resident_hits=[0] * 4,
                                               loaded=True, load_seq=load_seq))
        rows['last_event_seq'] = seq
        self.bind_budget(witness, rows)
        return witness, rows

    @staticmethod
    def bind_budget(witness, rows):
        ledger = rows['native_in_plan'] + rows['native_outside_plan']
        work = sum(sum(entry['work_entries']) for entry in ledger)
        hits = sum(sum(entry['resident_hits']) for entry in ledger)
        witness['provider_budget'] = dict(work_entries=work, resident_hits=hits, coordinates=len(ledger),
                                          started_direct_requests=len(rows['native_in_plan']))
        rows['native_requests'] = work + hits
        for phase in ('before_read', 'after_read', 'shutdown'):
            witness[phase]['provider_entries'] = rows['native_requests']

    def evidence(self, witness, rows, plan=None):
        plan_bytes = wire(self.plan if plan is None else plan)
        witness['plan_sha256'] = c.sha(plan_bytes)
        if rows is not None:
            rows['plan_sha256'] = witness['plan_sha256']
            row_bytes = wire(rows)
            witness['rows_sha256'] = c.sha(row_bytes)
        else:
            row_bytes = None
        return plan_bytes, row_bytes

    def validate(self, witness, rows, plan=None):
        plan_bytes, row_bytes = self.evidence(witness, rows, plan)
        return c.validate_capture(self.protocol, self.run_id, witness, plan_bytes, row_bytes, self.rb_sha)

    def test_complete_counts_exclude_transient_and_nonwastes_from_focal(self):
        status, counts = self.validate(*self.bundle())
        self.assertEqual(status, 'OBSERVED')
        self.assertEqual((counts['denominator'], counts['nests_nether_wastes'], counts['nests_all_landings'],
                          counts['initial_occupants'], counts['transient_placements'], counts['outside_plan_loaded_chunks']),
                         (128, 1, 2, 2, 1, 1))

    def test_resident_hits_can_pass_the_old_total_cap_but_work_cannot(self):
        witness, rows = self.bundle()
        dep = rows['native_in_plan'][0]
        dep['resident_hits'] = [800_000, 800_000, 800_000, 0]
        self.bind_budget(witness, rows)
        _, counts = self.validate(witness, rows)
        self.assertEqual(counts['native_resident_hits'], 2_400_000)
        self.assertGreater(counts['native_entries'], c.MAX_WORK_ENTRIES)
        dep.update(work_entries=[800_001, 800_001, 800_001, 0], resident_hits=[0] * 4)
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'budget totals'):
            self.validate(witness, rows)

    def test_resident_budget_still_has_a_hard_ceiling(self):
        witness, rows = self.bundle()
        rows['native_in_plan'][0]['resident_hits'] = [65_000_000] * 3 + [0]
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'budget totals'):
            self.validate(witness, rows)

    def test_cannot_exempt_a_disk_lookup_or_a_never_loaded_coordinate(self):
        witness, rows = self.bundle()
        dep = rows['native_outside_plan'][0]
        dep['resident_hits'][-1] = 1
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'provider budget'):
            self.validate(witness, rows)
        dep.update(loaded=False, load_seq=0, resident_hits=[1, 1, 1, 0])
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'without a retained fresh load'):
            self.validate(witness, rows)

    def test_every_in_plan_coordinate_requires_direct_work_and_a_fresh_load(self):
        witness, rows = self.bundle()
        dep = rows['native_in_plan'][0]
        dep['work_entries'][0] = 0
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'wrapper or direct work'):
            self.validate(witness, rows)
        dep['work_entries'][0] = 1
        target = rows['rows'][0]
        target['load_seq'] = target['load_seq'] + 1
        self.bind_budget(witness, rows)
        with self.assertRaisesRegex(ValueError, 'fresh load disagrees'):
            self.validate(witness, rows)

    def test_independent_total_and_budget_witness_must_reconcile(self):
        witness, rows = self.bundle()
        witness['provider_budget']['resident_hits'] += 1
        with self.assertRaisesRegex(ValueError, 'Witness native budget'):
            self.validate(witness, rows)
        self.bind_budget(witness, rows)
        rows['native_requests'] += 1
        for phase in ('before_read', 'after_read', 'shutdown'):
            witness[phase]['provider_entries'] += 1
        with self.assertRaisesRegex(ValueError, 'budget totals'):
            self.validate(witness, rows)

    def test_only_the_staged_rb_entry_matches_the_release_pin(self):
        witness, rows = self.bundle()
        self.assertEqual(self.validate(witness, rows)[0], 'OBSERVED')
        witness['rb_jar_entry_sha256'] = self.rb_trace_sha
        with self.assertRaisesRegex(ValueError, 'JAR entry SHA'):
            self.validate(witness, rows)
        witness['rb_jar_entry_sha256'] = self.rb_sha
        witness['rb_trace_input_sha256'] = 'missing'
        with self.assertRaisesRegex(ValueError, 'transform input SHA'):
            self.validate(witness, rows)

    def test_a_complete_observed_zero_requires_every_empty_row(self):
        witness, rows = self.bundle()
        for row in rows['rows']:
            row['nests'] = []
            row['transient_placements'] = []
        self.assertEqual(self.validate(witness, rows)[1]['nests_all_landings'], 0)
        rows['rows'].pop()
        with self.assertRaisesRegex(ValueError, 'complete census row'):
            self.validate(witness, rows)

    def test_rotated_direct_order_is_not_the_plan(self):
        plan = dict(self.plan, provider_requests=self.plan['provider_requests'][1:] + self.plan['provider_requests'][:1])
        with self.assertRaisesRegex(ValueError, 'Z-major'):
            self.validate(*self.bundle(plan), plan=plan)

    def test_tampered_frame_mask_is_rejected_even_when_rehashed(self):
        raw = dict(self.raw, rows=self.raw['rows'][:])
        raw['rows'][0] = dict(raw['rows'][0], wastes_masks=[65535, 65535, 65535])
        with self.assertRaisesRegex(ValueError, 'Wrong mask'):
            self.validate(*self.bundle(), plan=dict(self.plan, scout=raw))

    def test_disk_or_read_phase_extra_request_disqualifies(self):
        for phase, key in (('after_read', 'provider_entries'), ('before_read', 'disk_load_events')):
            with self.subTest(phase=phase, key=key):
                witness, rows = self.bundle()
                witness[phase][key] += 1
                with self.assertRaisesRegex(ValueError, 'Unstable native ledger'):
                    self.validate(witness, rows)

    def test_preexisting_chunk_stops_observed_result(self):
        witness, rows = self.bundle()
        witness['frozen_before_requests']['nether_loaded'] = 1
        with self.assertRaisesRegex(ValueError, 'zero-load/no-tick'):
            self.validate(witness, rows)

    def test_ffd_post_without_rb_return_is_incomplete(self):
        witness, rows = self.bundle()
        rows['rows'][11]['rb_return_seq'] = 0
        with self.assertRaisesRegex(ValueError, 'event index'):
            self.validate(witness, rows)

    def test_projection_does_not_make_a_warped_landing_wastes(self):
        witness, rows = self.bundle()
        rows['rows'][0]['nests'][0]['ffd_biome'] = c.PALETTE[3]
        self.assertEqual(self.validate(witness, rows)[1]['nests_nether_wastes'], 0)
        rows['rows'][0]['nests'][0]['biome'] = 'minecraft:forest'
        with self.assertRaisesRegex(ValueError, 'Unattributable nest'):
            self.validate(witness, rows)

    def test_block_id_alone_is_not_structure_or_native_evidence(self):
        witness, rows = self.bundle()
        rows['rows'][0]['nests'][0]['attribution'] = 'guessed_structure'
        with self.assertRaisesRegex(ValueError, 'Unattributable nest'):
            self.validate(witness, rows)

    def test_occupant_must_have_native_seed_timing(self):
        witness, rows = self.bundle()
        rows['rows'][0]['nests'][0]['occupants'][0]['min_occupation_ticks'] = 600
        with self.assertRaisesRegex(ValueError, 'initial native resident'):
            self.validate(witness, rows)

    def test_byte_gate_is_not_replaced_by_semantic_similarity(self):
        witness, rows = self.bundle()
        self.validate(witness, rows)
        with self.assertRaisesRegex(ValueError, 'Frozen plan byte SHA'):
            c.validate_capture(self.protocol, self.run_id, witness, wire(self.plan) + b'\n', wire(rows), self.rb_sha)
        with self.assertRaisesRegex(ValueError, 'Census rows byte SHA'):
            c.validate_capture(self.protocol, self.run_id, witness, wire(self.plan), wire(rows) + b'\n', self.rb_sha)

    def test_short_frame_no_draw_no_denominator(self):
        raw = dict(self.raw, rows=[dict(row, layers=[[4] * 16] * 3, wastes_masks=[0, 0, 0]) for row in self.raw['rows']], frame=[])
        plan = self.make_plan(raw)
        witness, _ = self.bundle(plan)
        witness.update(status='UNAVAILABLE', reason='short_frame')
        self.assertEqual(self.validate(witness, None, plan), ('UNAVAILABLE', None))
        witness['last_direct_request'] = [0, 0]
        with self.assertRaisesRegex(ValueError, 'Short frame must not'):
            self.validate(witness, None, plan)

    def test_unattributable_never_returns_partial_counts(self):
        witness, rows = self.bundle()
        witness.update(status='UNAVAILABLE', reason='unattributable')
        self.assertEqual(self.validate(witness, None), ('UNAVAILABLE', None))
        with self.assertRaisesRegex(ValueError, 'never a census row'):
            self.validate(witness, rows)

    def test_preloaded_without_plan_has_no_result(self):
        witness, _ = self.bundle()
        witness.update(status='UNAVAILABLE', reason='preloaded_or_requested')
        self.assertEqual(c.validate_capture(self.protocol, self.run_id, witness, None, None, self.rb_sha), ('UNAVAILABLE', None))


    def archived(self, status='OBSERVED', *, empty=False):
        # A synthetic in-memory archive exercising the same byte gates as --verify-receipt.
        receipt = Path('synthetic-nether-census.json')
        paths = RUNNER['path_for'](receipt)
        hashes = dict(RUNNER['PINNED_ENGINE'], rb='a' * 64, probe='c' * 64)
        witness, rows = self.bundle()
        retained = rows['rows'][0]['nests'][0]
        retained['occupants'].insert(0, dict(retained['occupants'][0], species='resourcefulbees:magma_bee'))
        other = rows['rows'][1]['nests'][0]
        other.update(block='resourcefulbees:nest/warped/1', ffd_biome=c.PALETTE[3])
        other['occupants'].append(other['occupants'][0].copy())
        if empty:
            for row in rows['rows']:
                row.update(nests=[], transient_placements=[])
        proof = dict(self.bound(RUNNER['RECEIPT']), status=status, reason=None, counts=None, footprint=None,
                     inputs_sha256=hashes, expected_port_sha256=hashes['rb'], rb_generate_class_sha256=self.rb_sha,
                     child_exit_confirmed=True, jvm_exit=0, error=None, files={})
        payloads = {}
        sample = None
        if status == 'OBSERVED':
            plan_bytes, row_bytes = self.evidence(witness, rows)
            _, proof['counts'] = c.validate_capture(self.protocol, self.run_id, witness, plan_bytes, row_bytes, self.rb_sha)
            sample = c.observed_sample(witness, plan_bytes, row_bytes)
            freeze = f'[nether census] FROZEN {self.run_id} {witness["plan_sha256"]} eligible={witness["frame_chunks"]}\n'
            payloads.update(plan=plan_bytes, rows=row_bytes, log=freeze.encode('ascii'))
            packed = gzip.compress(v.MARKER_NBT, compresslevel=6, mtime=0)
            marker = packed[:9] + b'\xff' + packed[10:]
            boot = {v.LOCK: (1).to_bytes(8, 'big'), v.MARKER: marker}
            footprint_hashes = {name: c.sha(raw) for name, raw in boot.items()}
            footprint_hashes.update({name: c.sha(v.EMPTY_HEADER) for name in proof['counts']['native_lookup_regions']})
            proof['footprint'] = dict(phase='census', engine_marker=v.ENGINE,
                                      empty_region_headers=len(proof['counts']['native_lookup_regions']),
                                      native_bootstrap_hex={name: raw.hex() for name, raw in boot.items()},
                                      files_sha256=footprint_hashes)
        elif status == 'UNAVAILABLE':
            witness.update(status=status, reason='preloaded_or_requested')
            proof['reason'] = witness['reason']
        else:
            proof.update(jvm_exit=1, error='synthetic failure')
        if status != 'FAIL':
            terminal = f'[nether census] COMPLETE {self.run_id} {status}\n'
            trace = f'[nether census] RB_TRACE {self.run_id} input_sha256={self.rb_trace_sha} jar_entry_sha256={self.rb_sha}\n'
            payloads.update(protocol=c.protocol_bytes(self.protocol['world_seed']), witness=wire(witness),
                            log=trace.encode('ascii') + payloads.get('log', b'') + terminal.encode('ascii'))
        files = {paths[key]: payload for key, payload in payloads.items()}
        proof['files'] = {key: dict(file=paths[key].name, sha256=c.sha(payload)) for key, payload in payloads.items()}
        receipt_raw = RUNNER['encoded'](proof)
        files[receipt] = receipt_raw
        if sample is not None:
            manifest = c.manifest(sample, self.protocol['world_seed'], hashes, c.sha(receipt_raw))
            files[receipt.with_suffix('.manifest.json')] = RUNNER['encoded'](manifest)
        return receipt, files

    @staticmethod
    def replay(receipt, files, expected=c.PROTOCOL_SHA256):
        def payload(path):
            if path not in files:
                raise FileNotFoundError(path)
            return files[path]

        def regular_stat(path):
            payload(path)
            return SimpleNamespace(st_mode=stat.S_IFREG)

        def open_bytes(path, mode):
            if mode != 'rb':
                raise AssertionError('Offline replay must only read')
            return BytesIO(payload(path))

        with (patch.object(Path, 'open', open_bytes), patch.object(Path, 'lstat', regular_stat),
              patch.object(Path, 'exists', lambda path: path in files), patch.object(Path, 'is_symlink', return_value=False),
              redirect_stdout(StringIO())):
            return RUNNER['replay'](receipt, expected)

    def test_manifest_keeps_draw_order_material_and_ordered_residents(self):
        receipt, files = self.archived()
        manifest = json.loads(files[receipt.with_suffix('.manifest.json')])
        sample, = manifest['samples']
        data = sample['data']
        self.assertEqual((manifest['schema'], manifest['platform'], sample['generator'], data['source']),
                         ('rb-world-distribution/v1', 'forge-2859-ffd171', 'ffd_modern_nether', 'native_population_census'))
        self.assertEqual(sample['receipt_sha256'], c.sha(files[receipt]))
        self.assertEqual(sample['plan_sha256'], c.sha(files[receipt.with_suffix('.plan.json')]))
        self.assertEqual((data['frame'], data['draw_seed'], data['draw_count']), (self.raw['frame'], self.plan['draw_seed'], 128))
        self.assertEqual([row['chunk'] for row in data['chunks']], self.plan['targets'])
        self.assertTrue(all(row == dict(chunk=row['chunk'], nests=[]) for row in data['chunks'][2:]))
        for row, ffd, material, residents in zip(
                data['chunks'], ('nether_wastes', 'warped_forest'), ('crimson', 'warped'),
                (['magma_bee', 'gold_bee'], ['gold_bee', 'gold_bee'])):
            x, z = row['chunk']
            self.assertEqual(row['nests'], [dict(pos=[16 * x, 166, 16 * z], biome='minecraft:hell', ffd_biome=ffd,
                                                 material=f'resourcefulbees:nest/{material}/1',
                                                 occupants=['resourcefulbees:' + name for name in residents])])
        _, _, _, groups, _ = c.DISTRIBUTION['parse_manifest'](manifest, c.PLATFORM)
        summary = c.DISTRIBUTION['habitat_summary']('nests', groups['nests', 'nether', 'nether_wastes'])
        self.assertEqual((summary['units'], summary['count'], summary['focal_count'], summary['initial_occupants']), (128, 2, 1, 4))
        self.assertEqual(self.replay(receipt, files), 0)

    def test_observed_zero_manifest_keeps_all_empty_chunks(self):
        receipt, files = self.archived(empty=True)
        data = json.loads(files[receipt.with_suffix('.manifest.json')])['samples'][0]['data']
        self.assertEqual(data['chunks'], [dict(chunk=chunk, nests=[]) for chunk in self.plan['targets']])
        self.assertEqual(self.replay(receipt, files), 0)

    def test_frozen_protocol_is_an_exact_seed_only_edit(self):
        pilot = v.PROTOCOL.read_bytes()
        self.assertEqual(c.protocol_bytes(c.PILOT_SEED), pilot)
        for seed in (0, -7046029254386353131):
            with self.subTest(seed=seed):
                pin, raw = c.protocol_pin(seed), c.protocol_bytes(seed)
                self.assertEqual(raw, pilot.replace(b'"world_seed": 1313166164,', f'"world_seed": {seed},'.encode('ascii')))
                self.assertEqual(c.parse_protocol(raw, pin), self.protocol | {'world_seed': seed})
                edited = raw.replace(b'"draw_count": 128', b'"draw_count": 127')
                for payload, expected in ((raw, c.PROTOCOL_SHA256), (edited, pin), (edited, c.sha(edited))):
                    with self.assertRaisesRegex(ValueError, 'frozen Nether protocol SHA-256'):
                        c.parse_protocol(payload, expected)
        for seed in (False, 1, '0'):
            with self.assertRaisesRegex(ValueError, 'Not a frozen Nether world seed'):
                c.protocol_bytes(seed)

    def test_cli_needs_the_selected_seed_and_sha_together(self):
        args = ['--java', 'java', '--gradle-home', 'gradle', '--port-jar', 'rb.jar', '--probe-jar', 'probe.jar',
                '--ffd-jar', 'ffd.jar', '--scratch', 'run', '--receipt-name', 'nether-test.json', '--expected-port-sha256', 'a' * 64]
        main = RUNNER['main']
        pin0, pin_negative = c.protocol_pin(0), c.protocol_pin(-7046029254386353131)
        with patch.dict(main.__globals__, {'run': lambda ns: (ns.world_seed, ns.expected_protocol_sha256)}):
            self.assertEqual(main(args), (c.PILOT_SEED, c.PROTOCOL_SHA256))
            self.assertEqual(main(args + ['--world-seed', '0', '--expected-protocol-sha256', pin0]), (0, pin0))
            self.assertEqual(main(args + ['--world-seed=-7046029254386353131', '--expected-protocol-sha256', pin_negative]),
                             (-7046029254386353131, pin_negative))
            for extra in (['--world-seed', '0'], ['--expected-protocol-sha256', pin0],
                          ['--world-seed', '0', '--expected-protocol-sha256', pin_negative]):
                with self.subTest(extra=extra), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as refused:
                    main(args + extra)
                self.assertEqual(refused.exception.code, 2)

    def test_each_extra_seed_replays_all_128_empty_rows_only_under_its_pin(self):
        for seed in (0, -7046029254386353131):
            with self.subTest(seed=seed):
                self.use_seed(seed)
                pin = c.protocol_pin(seed)
                receipt, files = self.archived(empty=True)
                manifest = json.loads(files[receipt.with_suffix('.manifest.json')])
                proof = json.loads(files[receipt])
                self.assertEqual((manifest['world_seed'], manifest['protocol_sha256']), (seed, pin))
                self.assertEqual(manifest['samples'][0]['data']['chunks'], [dict(chunk=chunk, nests=[]) for chunk in self.plan['targets']])
                self.assertEqual((proof['counts']['denominator'], proof['counts']['nests_all_landings']), (128, 0))
                self.assertEqual(self.replay(receipt, files, pin), 0)
                with self.assertRaisesRegex(ValueError, 'schema/run/protocol identity'):
                    self.replay(receipt, files)
                # Even re-archiving the pilot bytes with their correct outer file SHA is not the selected protocol.
                protocol_path = receipt.with_suffix('.protocol.json')
                pilot = c.protocol_bytes(c.PILOT_SEED)
                proof['files']['protocol']['sha256'] = c.sha(pilot)
                with self.assertRaisesRegex(ValueError, 'Wrong frozen Nether protocol SHA-256'):
                    self.replay(receipt, files | {receipt: RUNNER['encoded'](proof), protocol_path: pilot}, pin)

    def test_selected_pin_is_required_for_witness_plan_raw_scout_and_rows(self):
        self.use_seed(0)
        stale = {'protocol_sha256': c.PROTOCOL_SHA256}
        for evidence in ('witness', 'plan', 'scout', 'rows'):
            witness, rows = self.bundle()
            plan = self.plan.copy()
            if evidence == 'scout':
                plan['scout'] = self.raw | stale
            else:
                {'witness': witness, 'plan': plan, 'rows': rows}[evidence].update(stale)
            with self.subTest(evidence=evidence), self.assertRaisesRegex(ValueError, 'schema/run/protocol identity'):
                self.validate(witness, rows, plan)
        witness, rows = self.bundle()
        witness['world_seed'] = False
        with self.assertRaisesRegex(ValueError, 'Wrong census world seed'):
            self.validate(witness, rows)

    def test_replay_rejects_changed_manifest_even_with_unchanged_counts(self):
        receipt, files = self.archived()
        path = receipt.with_suffix('.manifest.json')
        for field in ('occupants', 'material', 'plan_sha256'):
            with self.subTest(field=field):
                changed = json.loads(files[path])
                sample = changed['samples'][0]
                nest = sample['data']['chunks'][0]['nests'][0]
                if field == 'occupants':
                    nest['occupants'].reverse()
                elif field == 'material':
                    nest['material'] = 'resourcefulbees:nest/warped/1'
                else:
                    sample[field] = 'd' * 64
                c.DISTRIBUTION['parse_manifest'](changed, c.PLATFORM)
                with self.assertRaisesRegex(ValueError, 'manifest bytes changed'):
                    self.replay(receipt, files | {path: RUNNER['encoded'](changed)})

    def test_footprint_allows_only_empty_observed_nether_lookup_headers(self):
        receipt, files = self.archived()
        self.assertEqual(self.replay(receipt, files), 0)
        proof = json.loads(files[receipt])
        audit = proof['footprint']
        witnessed = proof['counts']['native_lookup_regions']
        self.assertIn('DIM-1/region/r.-2.1.mca', witnessed)
        region = witnessed[0]
        original = audit['files_sha256'].pop(region)
        for path, digest, error in (
                ('region/r.-2.1.mca', original, 'mislocated'),
                ('DIM-1/region/r.9.9.mca', original, 'outside witnessed'),
                (region, c.sha(b'nonzero' + v.EMPTY_HEADER), 'non-empty'),
                ('DIM-1/data/Fortress.dat', original, 'mislocated')):
            with self.subTest(path=path):
                audit['files_sha256'][path] = digest
                with self.assertRaisesRegex(ValueError, error):
                    self.replay(receipt, files | {receipt: RUNNER['encoded'](proof)})
                del audit['files_sha256'][path]

    def test_replay_requires_the_live_trace_marker_with_both_hashes(self):
        receipt, files = self.archived()
        log = receipt.with_suffix('.forge.log')
        changed = files[log].replace(self.rb_trace_sha.encode('ascii'), self.rb_sha.encode('ascii'))
        proof = json.loads(files[receipt])
        proof['files']['log']['sha256'] = c.sha(changed)
        with self.assertRaisesRegex(ValueError, 'live RB trace'):
            self.replay(receipt, files | {log: changed, receipt: RUNNER['encoded'](proof)})

    def test_replay_binds_the_exact_receipt_and_requires_its_manifest(self):
        receipt, files = self.archived()
        with self.assertRaisesRegex(ValueError, 'manifest bytes changed'):
            self.replay(receipt, files | {receipt: files[receipt] + b'\n'})
        del files[receipt.with_suffix('.manifest.json')]
        with self.assertRaises(FileNotFoundError):
            self.replay(receipt, files)

    def test_replay_rejects_manifest_for_every_non_observed_status(self):
        receipt, observed = self.archived()
        path = receipt.with_suffix('.manifest.json')
        for status, exit_code in (('UNAVAILABLE', 0), ('FAIL', 1)):
            with self.subTest(status=status):
                receipt, files = self.archived(status)
                self.assertEqual(self.replay(receipt, files), exit_code)
                with self.assertRaisesRegex(ValueError, 'Unexpected manifest for non-observed'):
                    self.replay(receipt, files | {path: observed[path]})
                with self.assertRaisesRegex(ValueError, 'Only an observed'):
                    c.observed_sample({'status': status}, None, None)


if __name__ == '__main__':
    unittest.main()
