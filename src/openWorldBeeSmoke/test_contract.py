"""Synthetic offline checks of the Forge pilot contract and receipt handling; never launch or reserve the real slot."""
from contextlib import nullcontext, redirect_stderr, redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import stat
import subprocess
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import contract as c
import run as r
from offline.check_java import VALIDATION_TMP, owned_scratch

RUN = '2d813e1c-5fcb-4a99-817f-044bf3a125af'
BITS = 0b1111111101010101  # Exactly 12; tests the eligibility boundary.
WIDTH = 96
PROTOCOL = (c.HERE / 'protocol.json').read_bytes()
RELEASE = {**r.PINNED_ENGINE, 'rb': '4' * 64}
ABI = {**c.PORT_CLASS_PINS, c.VILLAGE_TEMPLATE: c.VILLAGE_TEMPLATE_SHA}
R56_ABI = c.release_abi(c.R56_PORT_SHA)
R55_SHA = 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'
EXTRA = ((0, '339c22a14b556367804fa0b33375506b05c883b4e61373adb8e6eb50f93c377f'),
         (-7046029254386353131, '73cb65b248220a11c06abdd55ad2ee14cbd7409efff2c14a6312d52e1ab59cba'))


def fixture(frame_size=160, include_hits=False, run_id=RUN, *, seed=c.WORLD_SEED, current_release=False):
    # Independent fixture arithmetic, deliberately north/west of origin. These invented biome masks
    # are only test data; no JSON produced by this module is published as a native result.
    frame = [[i % WIDTH - 48, i // WIDTH - 48] for i in range(frame_size)]
    masks = [BITS] * frame_size + [31] * (WIDTH * WIDTH - frame_size)
    draw = sorted(frame, key=lambda p: (c.sha(f'rb-world-distribution/v1/census/23153817885429061/{p[0]}/{p[1]}'.encode()), p))[:128]
    if frame_size < 128:
        draw = []
    halo = sorted({(z + dz, x + dx) for x, z in draw for dx in (-1, 0, 1) for dz in (-1, 0, 1)})
    requests = [[x, z] for z, x in halo]
    plan = dict(schema=c.PLAN_SCHEMA, run_id=run_id, protocol_sha256=c.protocol_pin(seed), world_seed=seed,
                scout_source='native_overworld_biome_index_without_chunk_load', plains_masks=masks, frame=frame,
                draw_seed=23153817885429061, draw_count=128, selected=draw, provider_requests=requests)
    witness = dict(c.IDENTITY, schema=c.WITNESS_SCHEMA, run_id=run_id, protocol_sha256=c.protocol_pin(seed),
                   world_seed=seed, world='forge-plains-' + run_id, jvm='faux@unit@451', settings=dict(c.SETTINGS),
                   active_mods=['FML', 'farmers_future_delight', 'forge', 'mcp', 'minecraft', 'resourcefulbees'],
                   trace_input_sha256='7' * 64, scout_loaded_before=0, scout_loaded_after=0,
                   plan_sha256=c.sha(r.encoded(plan)), provider_requests_completed=len(requests),
                   trace_event_count=3 * len(draw) + int(include_hits), loaded_chunks=deepcopy(requests), chunks=[],
                   status='OBSERVED' if draw else 'UNAVAILABLE')
    if current_release:
        witness.update(schema=c.R56_WITNESS_SCHEMA, write_provenance=dict(
            rb_jar_entry_sha256=R56_ABI[c.GENERATOR_CLASS], terrain_jar_entry_sha256=R56_ABI[c.TERRAIN_CLASS],
            terrain_trace_input_sha256='8' * 64))
    extra = 0
    for i, (x, z) in enumerate(draw):
        seq = i * 3 + extra
        row = dict(chunk=[x, z], terrain_populated=True, was_ticked=False, pre_seq=seq + 1, post_seq=seq + 2,
                   rb_generate_seq=seq + 3, plains_mask=BITS, examined_positions=65536, native_placement=None,
                   tier_one_blocks=[])
        if include_hits and i == 0:
            at = [16 * x + 15, 71, 16 * z + 2]
            block = 'resourcefulbees:nest/oak/1'
            row['native_placement'] = dict(pos=at.copy(), block=block, seq=seq + 4, retained=True)
            row['tier_one_blocks'].append(dict(pos=at, biome='minecraft:plains', block=block, facing='east',
                                               attribution='traced_natural', occupants=[dict(species='resourcefulbees:coal',
                                                   ticks_in_hive=199, min_occupation_ticks=400)]))
            extra += 1
        if include_hits and i == 1:
            row['tier_one_blocks'].append(dict(pos=[16 * x, 63, 16 * z], biome='minecraft:forest', facing='north',
                                               block='resourcefulbees:nest/oak/1', occupants=[],
                                               attribution='untraced_empty_village_template'))
        witness['chunks'].append(row)
    return plan, witness


def log_for(plan, witness):
    marker = '15:30:55 [Server thread/INFO] [FML] [open-world bee] '
    run_id, digest = plan['run_id'], witness['plan_sha256']
    order = []
    if witness['schema'] == c.R56_WITNESS_SCHEMA:
        provenance = witness['write_provenance']
        order.append('RB_TRACE %s input_sha256=%s jar_entry_sha256=%s terrain_input_sha256=%s terrain_entry_sha256=%s' % (
            run_id, witness['trace_input_sha256'], provenance['rb_jar_entry_sha256'], provenance['terrain_trace_input_sha256'],
            provenance['terrain_jar_entry_sha256']))
    order.append(f'PLAN_FROZEN {run_id} {digest} frame={len(plan["frame"])} draw={len(plan["selected"])} '
                 f'requests={len(plan["provider_requests"])} loaded=0')
    if plan['selected']:
        order.append(f'PROVIDER_BEGIN {run_id} {digest}')
    order.append(f'COMPLETE {run_id} {witness["status"]}')
    return 'unrelated boot log\n' + ''.join(marker + line + '\n' for line in order)


def validate(plan, witness, log=None, *, expected=c.PROTOCOL_SHA, current_release=False):
    return c.validate_capture(plan, witness, log_for(plan, witness) if log is None else log,
                              plan_sha=c.sha(r.encoded(plan)), run_id=RUN, protocol_sha=expected,
                              current_release=current_release)


class CensusContract(unittest.TestCase):
    def test_protocol_bytes_and_inputs(self):
        self.assertEqual(c.sha(PROTOCOL), c.PROTOCOL_SHA)
        data = json.loads(PROTOCOL)
        self.assertEqual(data['world_seed'], c.WORLD_SEED)
        self.assertEqual(data['nests']['draw_seed'], c.DRAW_SEED)
        self.assertEqual(data['nests']['draw_count'], c.DRAW_COUNT)
        self.assertEqual(data['nests']['scout_chunk_bounds_inclusive'], [c.LOW, c.HIGH])
        self.assertEqual(data['nests']['scout_min_plains'], c.MIN_PLAINS)

    def test_complete_true_zero_and_no_wild_bee_imputation(self):
        plan, witness = fixture()
        status, normalized, counts = validate(plan, witness)
        self.assertEqual(status, 'OBSERVED')
        self.assertEqual(counts['completed_target_chunks'], 128)
        self.assertEqual(counts['natural_nests'], 0)
        self.assertEqual(normalized, [dict(chunk=cell, nests=[]) for cell in plan['selected']])
        manifest = c.manifest(plan, witness, normalized, RELEASE, '3' * 64)
        nests, wild = manifest['samples']
        self.assertEqual(nests['status'], 'observed')
        self.assertEqual(nests['plan_sha256'], c.sha(r.encoded(plan)))
        self.assertEqual(wild['status'], 'unavailable')
        self.assertNotIn('data', wild)

    def test_native_attribution_excludes_pinned_village_form(self):
        plan, witness = fixture(include_hits=True)
        status, rows, counts = validate(plan, witness)
        self.assertEqual(status, 'OBSERVED')
        self.assertEqual([counts[k] for k in ('natural_nests', 'initial_occupants', 'untraced_village_compatible',
                                              'native_placements', 'not_retained')], [1, 1, 1, 1, 0])
        self.assertEqual(rows[0]['nests'][0]['occupants'], ['resourcefulbees:coal'])
        self.assertFalse(rows[1]['nests'])
        c.manifest(plan, witness, rows, RELEASE, '3' * 64)

    def test_r56_requires_separate_staged_entries_and_attached_trace_before_provider(self):
        for hits in (False, True):
            with self.subTest(hits=hits):
                plan, witness = fixture(include_hits=hits, current_release=True)
                log = log_for(plan, witness)
                status, rows, counts = validate(plan, witness, log, current_release=True)
                self.assertEqual((status, len(rows), counts['native_placements']), ('OBSERVED', 128, int(hits)))
                lines = log.splitlines()
                for bad in (lines[:1] + lines[2:], lines[:1] + lines[2:3] + lines[1:2] + lines[3:],
                            lines[:2] + lines[1:]):
                    with self.assertRaisesRegex(ValueError, 'JVM log'):
                        validate(plan, witness, '\n'.join(bad), current_release=True)
                with self.assertRaisesRegex(ValueError, 'JVM log'):
                    validate(plan, dict(witness, trace_input_sha256='a' * 64), log, current_release=True)
                with self.assertRaisesRegex(ValueError, 'JVM log'):
                    mismatch = deepcopy(witness)
                    mismatch['write_provenance']['terrain_trace_input_sha256'] = 'a' * 64
                    validate(plan, mismatch, log, current_release=True)

    def test_r56_does_not_infer_writes_or_accept_entry_digest_drift(self):
        plan, witness = fixture(current_release=True)
        with self.assertRaisesRegex(ValueError, 'write_provenance'):
            validate(plan, {key: v for key, v in witness.items() if key != 'write_provenance'}, '', current_release=True)
        for key, value, reason in (('rb_jar_entry_sha256', ABI[c.GENERATOR_CLASS], 'loaded R56 generator'),
                                   ('terrain_jar_entry_sha256', ABI[c.TERRAIN_CLASS], 'loaded R56 terrain'),
                                   ('terrain_trace_input_sha256', 'unknown', 'post-LaunchWrapper terrain')):
            with self.subTest(key=key):
                changed = deepcopy(witness)
                changed['write_provenance'][key] = value
                with self.assertRaisesRegex(ValueError, reason):
                    validate(plan, changed, current_release=True)
        plan, witness = fixture(include_hits=True, current_release=True)
        witness['chunks'][0]['native_placement'] = None  # A real-looking nest and occupants alone are not provenance.
        with self.assertRaisesRegex(ValueError, 'does not match the passive successful placement'):
            validate(plan, witness, current_release=True)

    def test_native_placement_not_retained_is_not_final_nest(self):
        plan, witness = fixture(include_hits=True)
        first = witness['chunks'][0]
        first['native_placement']['retained'] = False
        first['tier_one_blocks'].clear()
        _, rows, counts = validate(plan, witness)
        self.assertFalse(rows[0]['nests'])
        self.assertEqual((counts['native_placements'], counts['not_retained'], counts['natural_nests']), (1, 1, 0))

    def test_short_frame_has_no_draw_no_denominator_and_no_resample(self):
        plan, witness = fixture(frame_size=127)
        status, rows, counts = validate(plan, witness)
        self.assertEqual((status, rows, counts['frame_chunks'], counts['completed_target_chunks']), ('UNAVAILABLE', [], 127, 0))
        manifest = c.manifest(plan, witness, rows, RELEASE, '3' * 64)
        self.assertTrue(all(row['status'] == 'unavailable' and 'data' not in row for row in manifest['samples']))
        plan['selected'].append(plan['frame'][0])
        with self.assertRaisesRegex(ValueError, 'no partial draw'):
            validate(plan, witness)

    def test_short_or_forged_biome_frame(self):
        for mutation, reason in (
            (lambda p: p['plains_masks'].pop(), 'survey size'),
            (lambda p: p['plains_masks'].__setitem__(0, True), 'scout mask'),
            (lambda p: p['plains_masks'].__setitem__(0, 7), 'Frame does not exactly match'),
            (lambda p: p['frame'].__setitem__(1, p['frame'][0]), 'Frame does not exactly match'),
        ):
            with self.subTest(reason=reason):
                plan, witness = fixture()
                mutation(plan)
                with self.assertRaisesRegex(ValueError, reason):
                    validate(plan, witness)

    def test_altered_draw_halo_and_loaded_dependencies(self):
        for field, mutation, reason in (
            ('selected', lambda v: v.reverse(), 'frozen SHA-256 draw'),
            ('selected', lambda v: v.__setitem__(1, v[0]), 'frozen SHA-256 draw'),
            ('provider_requests', lambda v: v.pop(17), 'fixed minimal halo'),
            ('provider_requests', lambda v: v.reverse(), 'fixed minimal halo'),
            ('provider_requests', lambda v: v.append([100, 100]), 'fixed minimal halo'),
        ):
            with self.subTest(field=field, reason=reason):
                plan, witness = fixture()
                mutation(plan[field])
                with self.assertRaisesRegex(ValueError, reason):
                    validate(plan, witness)
        plan, witness = fixture()
        witness['loaded_chunks'].pop(0)
        with self.assertRaisesRegex(ValueError, 'Missing provider dependencies'):
            validate(plan, witness)

    def test_every_chunk_has_full_unticked_population_evidence(self):
        cases = [('terrain_populated', False, 'first unticked'), ('was_ticked', True, 'first unticked'),
                 ('post_seq', 0, 'post_seq'), ('rb_generate_seq', 2, 'out of order'),
                 ('examined_positions', 65535, 'complete block scan'), ('plains_mask', BITS << 1, 'Plains mask')]
        for key, value, reason in cases:
            with self.subTest(key=key):
                plan, witness = fixture()
                witness['chunks'][0][key] = value
                with self.assertRaisesRegex(ValueError, reason):
                    validate(plan, witness)
        plan, witness = fixture()
        witness['chunks'].pop()
        with self.assertRaisesRegex(ValueError, 'Incomplete target census'):
            validate(plan, witness)

    def test_event_sequence_cannot_omit_or_dupe_hooks(self):
        plan, witness = fixture(include_hits=True)
        witness['chunks'][1]['pre_seq'] = witness['chunks'][0]['native_placement']['seq']
        with self.assertRaisesRegex(ValueError, 'duplicate, or unbound'):
            validate(plan, witness)

    def test_world_settings_and_provenance_reject_drift(self):
        for key, value in [('world_tick', 1), ('players', 1), ('structures', False), ('dev_bees', False),
                           ('supporter_bees', False), ('nest_occupant_cap', 3), ('modern_villages', False)]:
            with self.subTest(key=key):
                plan, witness = fixture()
                witness['settings'][key] = value
                with self.assertRaisesRegex(ValueError, 'world settings.' + key):
                    validate(plan, witness)
        for key, value in [('ffd', '1.7.0:9983436'), ('trace_input_sha256', 'unobserved'), ('scout_loaded_after', 1),
                           ('plan_sha256', 'f' * 64), ('active_mods', ['farmers_future_delight', 'optifine', 'resourcefulbees'])]:
            with self.subTest(key=key):
                plan, witness = fixture()
                witness[key] = value
                with self.assertRaises(ValueError):
                    validate(plan, witness)

    def test_native_nest_position_census_link_and_occupants(self):
        for key, value, reason in (
            ('pos', [0, 12, 0], 'outside selected chunk'),
            ('occupants', [], 'initial cap'),
            ('occupants', [dict(species='minecraft:bee', ticks_in_hive=1, min_occupation_ticks=400)], 'species'),
            ('occupants', [dict(species='resourcefulbees:coal', ticks_in_hive=200, min_occupation_ticks=400)], 'initial elapsed'),
            ('occupants', [dict(species='resourcefulbees:coal', ticks_in_hive=1, min_occupation_ticks=401)], 'threshold'),
        ):
            with self.subTest(key=key, value=value):
                plan, witness = fixture(include_hits=True)
                witness['chunks'][0]['tier_one_blocks'][0][key] = value
                with self.assertRaisesRegex(ValueError, reason):
                    validate(plan, witness)
        plan, witness = fixture(include_hits=True)
        witness['chunks'][0]['tier_one_blocks'].clear()
        with self.assertRaisesRegex(ValueError, 'Traced survivor missing'):
            validate(plan, witness)

    def test_unknown_untraced_block_does_not_become_an_empty_village(self):
        plan, witness = fixture(include_hits=True)
        witness['chunks'][1]['tier_one_blocks'][0]['block'] = 'resourcefulbees:nest/birch/1'
        with self.assertRaisesRegex(ValueError, 'pinned empty village form'):
            validate(plan, witness)

    def test_log_must_freeze_before_provider_and_bind_raw_plan(self):
        plan, witness = fixture()
        lines = log_for(plan, witness).splitlines()
        for order in (lines[:1] + lines[1:3][::-1] + lines[3:], lines[:-1], lines + lines[2:3]):
            with self.subTest(order=order):
                with self.assertRaisesRegex(ValueError, 'JVM log'):
                    validate(plan, witness, '\n'.join(order))
        with self.assertRaisesRegex(ValueError, 'JVM log'):
            validate(plan, witness, '\n'.join(lines).replace(witness['plan_sha256'], '0' * 64))


class DiskAudit(unittest.TestCase):
    def test_scratch_is_unique_under_validation_tmp_and_reclaimed_on_error(self):
        with owned_scratch() as first:
            with self.assertRaisesRegex(RuntimeError, 'synthetic failure'):
                with owned_scratch() as second:
                    self.assertEqual(first.parent, VALIDATION_TMP)
                    self.assertEqual(second.parent, VALIDATION_TMP)
                    self.assertNotEqual(first, second)
                    (second / 'fixture.txt').write_bytes(b'test only')
                    raise RuntimeError('synthetic failure')
            self.assertTrue(first.is_dir())
            self.assertFalse(second.exists())
        self.assertFalse(first.exists())

    @staticmethod
    def fake_world(root):
        world = root / r.WORLD
        region = world / 'region'
        region.mkdir(parents=True)
        (world / 'session.lock').write_bytes((123).to_bytes(8, 'big'))
        return world, region

    def test_accept_only_exact_empty_stock_lookup_directories(self):
        with owned_scratch() as scratch:
            world, _ = self.fake_world(scratch)
            data = world / 'data'
            data.mkdir()
            for name in ('functions', 'advancements'):
                (data / name).mkdir()
            for observed in (False, True):
                with self.subTest(observed=observed):
                    # Initialization happens even for a short frame that requests no chunks.
                    self.assertEqual(set(r.audit_world(scratch, observed)), {'session.lock'})
            for name in ('functions', 'advancements'):
                with self.subTest(same_named_file=name):
                    path = data / name
                    path.rmdir()
                    path.write_bytes(b'')
                    with self.assertRaisesRegex(ValueError, f'Unexpected world file: data/{name}'):
                        r.audit_world(scratch, observed=True)
                    path.unlink()
                    path.mkdir()
            for name in ('functions_backup', 'loot_tables'):
                with self.subTest(unexpected_directory=name):
                    path = data / name
                    path.mkdir()
                    with self.assertRaisesRegex(ValueError, f'Unexpected world directory: data/{name}'):
                        r.audit_world(scratch, observed=True)
                    path.rmdir()

    def test_stock_lookup_directories_reject_all_contents(self):
        for name, leaf in (('functions', 'test.mcfunction'), ('advancements', 'test.json')):
            with self.subTest(directory=name), owned_scratch() as scratch:
                world, _ = self.fake_world(scratch)
                lookup = world / 'data' / name
                lookup.mkdir(parents=True)
                file = lookup / leaf
                error = f'Unexpected content in world directory: data/{name}'
                for raw in (b'', b'synthetic content not permitted'):
                    with self.subTest(raw=raw):
                        file.write_bytes(raw)
                        with self.assertRaisesRegex(ValueError, error):
                            r.audit_world(scratch, observed=True)
                file.unlink()
                (lookup / 'minecraft').mkdir()
                with self.assertRaisesRegex(ValueError, error):
                    r.audit_world(scratch, observed=True)

    def test_world_failure_inventory_is_metadata_only_and_bounded(self):
        with owned_scratch() as scratch:
            world, region = self.fake_world(scratch)
            deep = world / 'one' / 'two' / 'three' / 'four'
            deep.mkdir(parents=True)
            (deep / 'not_listed.txt').write_bytes(b'SECRET fixture')
            (world / 'level.dat').write_bytes(b'SECRET fixture')
            (region / 'name-over-the-test-limit.mca').touch()
            with patch.object(Path, 'open', side_effect=AssertionError('Read file payload')), \
                    patch('builtins.open', side_effect=AssertionError('Read file payload')), \
                    patch.object(r, 'WORLD_INVENTORY_NAME_LIMIT', 22):
                report = r.world_failure_inventory(scratch)
                with patch.object(r, 'WORLD_INVENTORY_LIMIT', 3):
                    capped = r.world_failure_inventory(scratch)
            kinds = {entry['path']: entry['type'] for entry in report['entries']}
            self.assertEqual(kinds['level.dat'], 'file')
            self.assertEqual(kinds['one/two/three/four'], 'directory')
            self.assertTrue(any(name.startswith('region/name-') and name.endswith('...') for name in kinds))
            self.assertNotIn('not_listed.txt', json.dumps(report))
            self.assertNotIn('SECRET', json.dumps(report))
            self.assertTrue(report['truncated'])
            self.assertTrue(capped['truncated'])
            self.assertEqual(len(capped['entries']), 3)
            self.assertTrue(all('/' not in entry['path'] for entry in capped['entries']))

    def test_world_failure_inventory_does_not_descend_links_or_reparse_points(self):
        with owned_scratch() as scratch:
            world, _ = self.fake_world(scratch)
            for info, kind in ((SimpleNamespace(st_mode=stat.S_IFLNK), 'symlink'),
                               (SimpleNamespace(st_mode=stat.S_IFDIR, st_file_attributes=stat.FILE_ATTRIBUTE_REPARSE_POINT),
                                'reparse_point')):
                with self.subTest(kind=kind):
                    def entry_stat(*, follow_symlinks):
                        self.assertFalse(follow_symlinks)
                        return info
                    child = SimpleNamespace(path=str(world / 'redirected'), stat=entry_stat)
                    with patch.object(r.os, 'scandir', return_value=nullcontext(iter([child]))) as scan:
                        report = r.world_failure_inventory(scratch)
                    scan.assert_called_once_with(world)
                    self.assertEqual(report['entries'][-1], {'path': 'redirected', 'type': kind})

    def test_only_exactly_two_zero_sectors_allowed_for_lookup(self):
        with owned_scratch() as scratch:
            world, region = self.fake_world(scratch)
            self.assertEqual(set(r.audit_world(scratch, observed=False)), {'session.lock'})
            good = region / 'r.0.-1.mca'
            good.write_bytes(bytes(8192))
            self.assertEqual(r.audit_world(scratch, observed=True)[f'region/{good.name}'], c.sha(bytes(8192)))
            with self.assertRaisesRegex(ValueError, 'Unexpected world file'):
                r.audit_world(scratch, observed=False)

    def test_reject_locations_timestamps_extra_and_short_sector(self):
        with owned_scratch() as scratch:
            _, region = self.fake_world(scratch)
            file = region / 'r.0.-1.mca'
            for offset, raw in [(0, b'\x01' + bytes(8191)), (4096, bytes(4096) + b'\x01' + bytes(4095)),
                                (8192, bytes(12288)), (8191, bytes(8191))]:
                with self.subTest(offset=offset):
                    file.write_bytes(raw)
                    with self.assertRaisesRegex(ValueError, 'canonical two-sector zero lookup header'):
                        r.audit_world(scratch, observed=True)

    def test_reject_noncanonical_regions_level_files_player_data_and_eula(self):
        with owned_scratch() as scratch:
            world, region = self.fake_world(scratch)
            for name in ['r.00.0.mca', 'r.-0.0.mca', 'r.67108864.0.mca', 'r.0.0.mcr']:
                with self.subTest(name=name):
                    f = region / name
                    f.write_bytes(bytes(8192))
                    with self.assertRaises(ValueError):
                        r.audit_world(scratch, observed=True)
                    f.unlink()
            (world / 'data').mkdir()
            (world / 'playerdata').mkdir()
            for f in [world / 'level.dat', world / 'level.dat_old', world / 'data' / 'Village.dat',
                      world / 'playerdata' / 'fake.dat', scratch / 'eula.txt']:
                with self.subTest(f=f.name):
                    f.write_bytes(b'world save')
                    with self.assertRaises(ValueError):
                        r.audit_world(scratch, observed=True)
                    f.unlink()

    def test_reject_missing_or_forged_session_lock(self):
        with owned_scratch() as scratch:
            world, _ = self.fake_world(scratch)
            lock = world / 'session.lock'
            for raw in [bytes(8), bytes(9), b'1']:
                with self.subTest(raw=raw):
                    lock.write_bytes(raw)
                    with self.assertRaisesRegex(ValueError, 'Invalid Anvil session lock'):
                        r.audit_world(scratch, observed=True)
            lock.unlink()
            with self.assertRaisesRegex(ValueError, 'Missing fresh Anvil session lock'):
                r.audit_world(scratch, observed=True)


class MultiSeedContract(unittest.TestCase):
    def test_plains_native_contract_for_both_frozen_seed_sha_pairs(self):
        for seed, pin in EXTRA:
            with self.subTest(seed=seed):
                protocol = c.protocol_bytes(seed)
                self.assertEqual(c.sha(protocol), pin)
                self.assertEqual(protocol.replace(f'  "world_seed": {seed},'.encode(), b'  "world_seed": 1313166164,', 1), PROTOCOL)
                plan, witness = fixture(seed=seed)
                status, rows, _ = validate(plan, witness, expected=pin)
                self.assertEqual(status, 'OBSERVED')
                self.assertEqual(len(rows), 128)
                self.assertTrue(all(row['nests'] == [] for row in rows))
                self.assertEqual(c.manifest(plan, witness, rows, RELEASE, '1' * 64)['world_seed'], seed)
                with self.assertRaisesRegex(ValueError, 'plan.world_seed'):
                    validate(plan | {'world_seed': c.WORLD_SEED}, witness, expected=pin)
                with self.assertRaisesRegex(ValueError, 'witness.world_seed'):
                    validate(plan, witness | {'world_seed': c.WORLD_SEED}, expected=pin)
                with self.assertRaises(ValueError):
                    validate(plan, witness | {'chunks': witness['chunks'][1:]}, expected=pin)
                short = fixture(frame_size=127, seed=seed)
                status, rows, _ = validate(*short, expected=pin)
                self.assertEqual((status, rows), ('UNAVAILABLE', []))

    def test_nonpilot_rejects_the_old_probe_before_any_slot_needed(self):
        with owned_scratch() as scratch:
            path = scratch / 'old-probe.jar'
            with ZipFile(path, 'x') as jar:
                jar.writestr(r.PREFIX + 'OpenWorldBeeProbe.class', 'rb.openWorldBee.protocolSha')
                jar.writestr(r.PREFIX + 'SurveyPlan.class', 'pilot only')
            r.check_multiseed_probe(path, c.WORLD_SEED)
            for seed, _ in EXTRA:
                with self.assertRaisesRegex(ValueError, 'predates the requested Plains seed pin'):
                    r.check_multiseed_probe(path, seed)

    def test_cli_rejects_half_pairs_and_mismatches_before_dispatch(self):
        argv = ['run', '--receipt-name', 'offline.json']
        for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
            argv += ['--' + name, 'D:/unused']
        with patch.object(r, 'run', side_effect=lambda a: a.world_seed) as dispatch:
            for args in (['--world-seed', '0'], ['--expected-protocol-sha256', EXTRA[0][1]],
                         ['--world-seed', '0', '--expected-protocol-sha256', EXTRA[1][1]]):
                with self.subTest(args=args), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as error:
                    r.main(argv + args)
                self.assertEqual(error.exception.code, 2)
            for seed, pin in EXTRA:
                with self.subTest(seed=seed), redirect_stderr(StringIO()) as text, self.assertRaises(SystemExit) as error:
                    r.main(argv + ['--world-seed', str(seed), '--expected-protocol-sha256', pin])
                self.assertEqual(error.exception.code, 1)
                self.assertIn('requires the frozen R56 --expected-port-sha256', text.getvalue())
            dispatch.assert_not_called()
            for seed, pin in EXTRA:
                self.assertEqual(r.main(argv + ['--world-seed', str(seed), '--expected-protocol-sha256', pin,
                                                '--expected-port-sha256', c.R56_PORT_SHA]), seed)


class RunnerReceipts(unittest.TestCase):
    def publish_fixture(self, case_root, *, include_hits=True, frame_size=160, explicit_seed=None, current_release=False):
        receipt = case_root / 'offline-test.json'
        files = r.outputs(receipt)
        seed = c.WORLD_SEED if explicit_seed is None else explicit_seed
        protocol_sha = c.protocol_pin(seed)
        plan, witness = fixture(include_hits=include_hits, frame_size=frame_size, seed=seed, current_release=current_release)
        status, rows, counts = validate(plan, witness, expected=protocol_sha, current_release=current_release)
        release = dict(RELEASE, rb=c.R56_PORT_SHA) if current_release else RELEASE
        files['protocol'].write_bytes(c.protocol_bytes(seed))
        files['plan'].write_bytes(r.encoded(plan))
        files['witness'].write_bytes(r.encoded(witness))
        files['log'].write_bytes(log_for(plan, witness).encode())
        proof = dict(schema=c.R56_RECEIPT_SCHEMA if current_release else c.RECEIPT_SCHEMA,
                     run_id=RUN, status=status, jvm_exit=0, child_exit_confirmed=True,
                     inputs_sha256=dict(release, probe='5' * 64, protocol=protocol_sha),
                     input_abi_sha256=R56_ABI if current_release else ABI,
                     runtime=dict(path=str(case_root / 'nonexistent' / r.SLOT['SLOT']), policy='discard_after_receipt'),
                     files={key: r.evidence(path, path) for key, path in files.items() if key != 'manifest'},
                     world_files={'session.lock': '6' * 64}, counts=counts, error=None)
        if current_release or explicit_seed is not None:
            proof['world_seed'] = seed
        if status == 'OBSERVED':
            proof['world_files']['region/r.1.-1.mca'] = c.sha(bytes(8192))
        raw = r.encoded(proof)
        receipt.write_bytes(raw)
        files['manifest'].write_bytes(r.encoded(c.manifest(plan, witness, rows, release, c.sha(raw))))
        return receipt, files, proof

    def test_verify_hash_bound_observed_and_unavailable_receipts(self):
        for count in (160, 0):
            with self.subTest(frame=count), owned_scratch() as scratch, redirect_stdout(StringIO()):
                receipt, _, _ = self.publish_fixture(scratch, include_hits=bool(count), frame_size=count)
                self.assertEqual(r.verify(receipt), 0)

    def test_nonpilot_replay_needs_explicit_pin_and_rejects_rehashed_archived_protocol(self):
        for seed, pin in EXTRA:
            with self.subTest(seed=seed), owned_scratch() as scratch, redirect_stdout(StringIO()):
                receipt, files, proof = self.publish_fixture(scratch, include_hits=False, explicit_seed=seed, current_release=True)
                self.assertEqual(r.verify(receipt, pin, c.R56_PORT_SHA), 0)
                with self.assertRaisesRegex(ValueError, 'requires the frozen R56'):
                    r.verify(receipt, pin)
                with self.assertRaisesRegex(ValueError, 'receipt seed for the requested protocol'):
                    r.verify(receipt)  # No selector always means pilot, not whatever the receipt claims.
                receipt.write_bytes(r.encoded({k: v for k, v in proof.items() if k != 'world_seed'}))
                with self.assertRaisesRegex(ValueError, 'world_seed'):
                    r.verify(receipt, pin, c.R56_PORT_SHA)
                modified = files['protocol'].read_bytes().replace(b'"draw_count": 128', b'"draw_count": 127', 1)
                self.assertNotEqual(c.sha(modified), pin)
                files['protocol'].write_bytes(modified)
                proof['files']['protocol'] = r.evidence(files['protocol'], files['protocol'])
                receipt.write_bytes(r.encoded(proof))
                with self.assertRaisesRegex(ValueError, 'Wrong common protocol bytes'):
                    r.verify(receipt, pin, c.R56_PORT_SHA)

    def test_r56_replay_rejects_same_abi_other_release_mixed_abi_and_legacy_fallback(self):
        with owned_scratch() as scratch, redirect_stdout(StringIO()):
            receipt, _, proof = self.publish_fixture(scratch, current_release=True)
            self.assertEqual(r.verify(receipt, c.PROTOCOL_SHA, c.R56_PORT_SHA), 0)
            with self.assertRaisesRegex(ValueError, 'receipt.schema'):
                r.verify(receipt)
            for release, abi, reason in ((R55_SHA, R56_ABI, 'R56 release SHA-256'),
                                         (c.R56_PORT_SHA, ABI, 'receipt attribution ABI')):
                changed = deepcopy(proof)
                changed['inputs_sha256']['rb'] = release
                changed['input_abi_sha256'] = abi
                receipt.write_bytes(r.encoded(changed))
                with self.assertRaisesRegex(ValueError, reason):
                    r.verify(receipt, c.PROTOCOL_SHA, c.R56_PORT_SHA)
            changed = deepcopy(proof)
            changed['schema'] = c.RECEIPT_SCHEMA
            changed['input_abi_sha256'] = ABI
            receipt.write_bytes(r.encoded(changed))
            with self.assertRaisesRegex(ValueError, 'R56 requires an explicit'):
                r.verify(receipt)

    def test_tamper_log_or_manifest_rejected(self):
        with owned_scratch() as scratch:
            receipt, files, _ = self.publish_fixture(scratch)
            raw = files['log'].read_bytes()
            files['log'].write_bytes(raw + b'tampered\n')
            with self.assertRaisesRegex(ValueError, 'Published log does not match'):
                r.verify(receipt)
            files['log'].write_bytes(raw)
            files['manifest'].write_bytes(r.encoded({}))
            with self.assertRaisesRegex(ValueError, 'normalized manifest bytes'):
                r.verify(receipt)

    def test_verify_rejects_wrong_pin_and_saved_region_claim(self):
        with owned_scratch() as scratch:
            receipt, _, proof = self.publish_fixture(scratch)
            proof['inputs_sha256']['ffd'] = '0' * 64
            receipt.write_bytes(r.encoded(proof))
            with self.assertRaisesRegex(ValueError, 'input ffd pin'):
                r.verify(receipt)
            proof['inputs_sha256']['ffd'] = r.PINNED_ENGINE['ffd']
            proof['world_files']['region/r.1.-1.mca'] = '0' * 64
            receipt.write_bytes(r.encoded(proof))
            with self.assertRaisesRegex(ValueError, 'region/write footprint'):
                r.verify(receipt)

    def run_fixture(self, root, fake_launch, discard):
        receipts, slot = root / 'receipt-fixtures', root / 'mock-child-files'
        receipts.mkdir()
        slot.mkdir()
        input_file = root / 'fake.bin'
        input_file.write_bytes(b'test only')
        args = SimpleNamespace(receipt_name='offline.json', port_jar=input_file, probe_jar=input_file, ffd_jar=input_file,
                               world_seed=c.WORLD_SEED, expected_port_sha256=None)
        artifacts = {name: r.FILE_SHA(input_file) for name in ('rb', 'ffd', 'forge', 'vanilla_server')}

        def fake_stage(src, mods, filename, **kwargs):
            path = mods / filename
            path.write_bytes(src.read_bytes())
            return path

        fake_slots = dict(receipt_directory=lambda *args: receipts, reserve_runtime=lambda *args: (slot, None),
                          discard_runtime=discard)
        with patch.object(r, 'preflight', return_value=(root, PROTOCOL, ABI, [], {}, artifacts)), \
                patch.object(r, 'SLOT', fake_slots), patch.object(r, 'STOCK', {'stage': fake_stage}), \
                patch.object(r, 'launch', fake_launch), redirect_stdout(StringIO()):
            self.assertEqual(r.run(args), 1)
        return receipts / 'offline.json', slot

    def test_failed_world_audit_records_multiple_findings_without_accepting_the_run(self):
        def fake_launch(args, held, profile, classpath, run_id, state):
            state.update(launch_attempted=True, child_exit_confirmed=True, jvm_exit=0)
            plan, witness = fixture(run_id=run_id)
            (profile / 'open-world.plan.json').write_bytes(r.encoded(plan))
            (profile / 'open-world.witness.json').write_bytes(r.encoded(witness))
            (held / 'forge.log').write_bytes(log_for(plan, witness).encode())
            world, region = DiskAudit.fake_world(profile)
            (world / 'level.dat').write_bytes(b'fixture level payload not for inventory')
            (region / 'r.0.0.mca').write_bytes(b'fixture chunk payload not for inventory')
            (world / 'data' / 'loot_tables').mkdir(parents=True)
            return 0

        with owned_scratch() as root:
            discarded = []
            receipt, slot = self.run_fixture(root, fake_launch, lambda *args: discarded.append(args[1]))
            proof = c.load(receipt.read_bytes())
            self.assertEqual(discarded, [slot])
            self.assertEqual((proof['status'], proof['jvm_exit'], proof['counts'], proof['world_files']), ('FAIL', 0, None, None))
            self.assertFalse(r.outputs(receipt)['manifest'].exists())
            error, inventory = proof['error'].split('; world inventory (metadata only): ', 1)
            self.assertRegex(error, r'^ValueError: (Unexpected world (file: level\.dat|directory: data/loot_tables)|'
                                    r'region/r\.0\.0\.mca: expected the canonical two-sector zero lookup header)')
            self.assertNotIn('payload', inventory)
            kinds = {entry['path']: entry['type'] for entry in json.loads(inventory)['entries']}
            self.assertEqual(kinds['level.dat'], 'file')
            self.assertEqual(kinds['region/r.0.0.mca'], 'file')
            self.assertEqual(kinds['data/loot_tables'], 'directory')

    def test_unconfirmed_child_leaves_only_failure_receipt_and_no_published_files(self):
        def fake_launch(args, held, profile, classpath, run_id, state):
            state['launch_attempted'] = True
            (held / 'forge.log').write_bytes(b'possibly still changing')
            (profile / 'open-world.witness.json').write_bytes(b'possibly still changing')
            raise subprocess.TimeoutExpired('mock child', 1)

        with owned_scratch() as root:
            with patch.object(r, 'evidence', side_effect=AssertionError('Mutable')), \
                    patch.object(r, 'world_failure_inventory', side_effect=AssertionError('Unconfirmed JVM')):
                receipt, slot = self.run_fixture(root, fake_launch, lambda *args: self.fail('Recycled unconfirmed child slot'))
            self.assertEqual([path.name for path in receipt.parent.iterdir()], ['offline.json'])
            proof = c.load(receipt.read_bytes())
            self.assertEqual(proof['runtime']['policy'], 'retain_unconfirmed_jvm')
            self.assertEqual(proof['files'], {})
            self.assertFalse(proof['child_exit_confirmed'])
            self.assertEqual((slot / 'forge.log').read_bytes(), b'possibly still changing')


if __name__ == '__main__':
    unittest.main()
