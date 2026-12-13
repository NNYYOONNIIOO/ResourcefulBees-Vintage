"""Offline contract exercises. These hand-authored traces are not runtime receipts."""
import io
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from contract import CATEGORY, FFD_GROUP, MATRIX, NETHER_GENERATOR, SEED, validate_witness

HERE = Path(__file__).resolve().parent
RELEASE = runpy.run_path(str(HERE / 'run-release.py'))
RUN_ID = '0af027af-58bd-4e26-af69-4134fb5d938b'
GOLDEN = {  # Actual attempt outcomes per pack, not selected row counts.
    'dungeon-4': ('AAAA',), 'gold-1': ('A', 'A', 'A'), 'gold-2': ('AA', 'A', 'A'),
    'gold-3': ('AAA', 'A'), 'gold-4': ('AAAA',), 'gold-math-draw': ('', 'AAA', 'A'),
    'gold-rejections': ('DCJA', 'A', 'A'), 'gold-chunk-limit-two': ('A', 'A'),
    'unsent-chunk': (), 'density-19': ('A', 'A', 'A'), 'density-20-plus-persistent': ('A', 'A', 'A'),
    'density-21': (), 'density-40-overlap': (), 'density-40-separated': ('A', 'A', 'A'),
}


def witness():
    report = dict(status='OBSERVED', run_id=RUN_ID, forge='14.23.5.2859', ffd='1.7.1:9983436',
                  port='resourcefulbees-port.jar', seed=SEED, map_features=False, world_time=0,
                  nether_generator=NETHER_GENERATOR, category=dict(CATEGORY), lanes=[], spawner_before_probe_sha256='e' * 64)
    for index, spec in enumerate(MATRIX):
        id_ = spec['id']
        ordinary = spec['ordinary']
        all_ids = ordinary + spec['persistent']
        scan, cap = {'density-40-overlap': (576, 39), 'density-40-separated': (578, 40)}.get(id_, (289, 20))
        lane = dict(id=id_, dimension=spec['dimension'], player_chunks=spec['players'], world_rng_seed=SEED + index,
                    cap=dict(before=ordinary, limit=cap, scan_count=scan, eligible=len(spec['rooms']) if spec['sent'] else 0),
                    before=dict(bee=ordinary, bee_all=all_ids, creature=ordinary, creature_all=all_ids),
                    chunks=[], added_rb_ids=[], spawner_return_not_births=0)
        report['lanes'].append(lane)
        if all_ids:
            lane['resident_chunk'] = [8, 9]
        next_id, next_group = 1000, 500
        for x, z in reversed(spec['rooms']) if GOLDEN[id_] else []:  # Reverse legal shuffle order.
            ox, oz = 16*x + 3, 16*z + 4
            chunk = dict(origin=[ox, 72, oz], ffd_sample=[ox+1, 11, oz+1], packs=[],
                         biome='minecraft:plains' if spec['dimension'] == 0 else 'farmers_future_delight:nether_wastes')
            lane['chunks'].append(chunk)
            chunk_count = 0
            for pi, outcomes in enumerate(GOLDEN[id_]):
                raw = (0, 3, 4)[pi] if id_ == 'gold-math-draw' else 4
                pack = dict(math_budget=raw, budget=raw if id_ == 'gold-math-draw' else spec['budgets'][pi], attempts=[])
                chunk['packs'].append(pack)
                if outcomes:
                    pack['row'] = dict(id=spec['species'], weight=8, min=1, max=1 if spec['dimension'] == 0 else 3)
                next_group += 1
                token = 0
                for ai, outcome in enumerate(outcomes):
                    next_id += 1
                    attempt = dict(pos=[ox + 2 + 2*ai, 72, oz + 2*pi], light=0, entity_id=next_id,
                                   check='DENY' if outcome == 'D' else 'ALLOW')
                    pack['attempts'].append(attempt)
                    if outcome == 'D':
                        continue
                    attempt.update(ffd_in=token, ffd_out=next_group, ffd_group_class=FFD_GROUP, post_init_clear=outcome != 'C')
                    token = next_group
                    if outcome != 'C':
                        chunk_count += 1
                        attempt['inserted'] = outcome == 'A'
                        if outcome == 'A':
                            lane['added_rb_ids'].append(next_id)
                    attempt.update(chunk_counter=chunk_count, chunk_limit=2 if id_ == 'gold-chunk-limit-two' else 4)
        n = len(lane['added_rb_ids'])
        lane['after'] = dict(bee=ordinary+n, bee_all=all_ids+n, creature=ordinary+n, creature_all=all_ids+n)
    return report


def make_zip(rows):
    data = io.BytesIO()
    with ZipFile(data, 'w') as jar:
        for name, contents in rows.items():
            jar.writestr(name, contents)
    data.seek(0)
    return data


class WitnessChecks(unittest.TestCase):
    def setUp(self):
        self.raw = witness()
        self.rows = {r['id']: r for r in self.raw['lanes']}

    def packs(self, id_):
        return self.rows[id_]['chunks'][0]['packs']

    def accept(self):
        validate_witness(self.raw, RUN_ID)

    def reject(self, text):
        with self.assertRaisesRegex(ValueError, text):
            self.accept()

    def test_complete_trace_and_nonbirth_return(self):
        self.assertNotEqual(self.rows['gold-rejections']['spawner_return_not_births'], 3)
        self.accept()

    def test_live_binding_and_complete_matrix(self):
        with self.assertRaisesRegex(ValueError, 'run_id'):
            validate_witness(self.raw, 'stale')
        self.raw['lanes'].pop()
        self.reject('Complete ordered scenario matrix')

    def test_no_pre_ffd_instrumentation(self):
        self.raw['spawner_before_probe_sha256'] = ''
        self.reject('after FFD')

    def test_cannot_count_only_births_as_attempts(self):
        self.packs('gold-rejections')[0]['attempts'].pop(0)
        self.reject('candidate position')

    def test_deny_never_reaches_initializer(self):
        self.packs('gold-rejections')[0]['attempts'][0]['ffd_in'] = 0
        self.reject('DENY must skip FFD')

    def test_collision_not_an_insertion_attempt(self):
        self.packs('gold-rejections')[0]['attempts'][1]['inserted'] = False
        self.reject('Exact observed stages')

    def test_cancelled_join_advances_chunk_counter_but_not_births(self):
        self.packs('gold-rejections')[0]['attempts'][2]['chunk_counter'] = 0
        self.reject('Cumulative within-chunk counter')

    def test_success_ids_must_match_live_loaded_list(self):
        ids = self.rows['gold-rejections']['added_rb_ids']
        ids[0] = self.packs('gold-rejections')[0]['attempts'][2]['entity_id']
        self.reject('loaded-entity delta')

    def test_ffd_group_resumes_after_rejected_insert(self):
        self.packs('gold-rejections')[0]['attempts'][3]['ffd_in'] = 0
        self.reject('previous wrapper')

    def test_chunk_cap_does_not_reset_with_group(self):
        self.packs('gold-chunk-limit-two')[1]['attempts'][0]['chunk_counter'] = 1
        self.reject('Cumulative within-chunk counter')

    def test_group_data_not_reused_in_next_pack(self):
        first, second, *_ = self.packs('gold-1')
        second['attempts'][0]['ffd_out'] = first['attempts'][0]['ffd_out']
        self.reject('leaked across groups')

    def test_metadata_max_does_not_cap_dungeon_loop(self):
        self.packs('dungeon-4')[0]['budget'] = 1
        self.reject('Actual per-pack loop bound')

    def test_bool_is_not_raw_rng_integer(self):
        self.packs('gold-1')[0]['math_budget'] = True
        self.reject('expected integer')

    def test_unmodified_math_draw_validated_independently(self):
        self.packs('gold-math-draw')[0]['budget'] = 1
        self.reject('Actual per-pack loop bound')

    def test_equal_cap_is_not_closed(self):
        self.rows['density-20-plus-persistent']['chunks'].clear()
        self.reject('Actual visits')

    def test_above_cap_cannot_visit_a_room(self):
        self.rows['density-21']['chunks'] = self.rows['density-19']['chunks']
        self.reject('Actual visits')

    def test_eligible_scan_is_not_eligible_room_count(self):
        self.rows['unsent-chunk']['cap']['scan_count'] = 0
        self.reject('Operands of Forge cap branch')

    def test_overlap_is_not_union_or_two_disjoint_windows(self):
        self.rows['density-40-overlap']['cap']['scan_count'] = 578
        self.reject('Operands of Forge cap branch')

    def test_persistent_bee_does_not_count_and_creature_does(self):
        self.rows['density-20-plus-persistent']['before']['creature'] = 21
        self.reject('persistence exclusion')

    def test_vanilla_nether_does_not_pass(self):
        self.rows['gold-1']['chunks'][0]['biome'] = 'minecraft:hell'
        self.reject('Expected FFD 3D Nether biome')


class RunnerChecks(unittest.TestCase):
    def test_agent_manifest_srg_and_no_ffd_bundling(self):
        prefix = RELEASE['PREFIX']
        port = 'com/teamresourceful/resourcefulbees/'
        release = {port + 'worldgen/BeeNaturalSpawns.class': b'', port + 'entity/EntityResourcefulBee.class': b'func_70636_d'}
        probe = {prefix + 'BudgetFixture.class': b'func_77192_a', prefix + 'BudgetMain.class': b'',
                 prefix + 'BudgetTrace.class': b'', prefix + 'launch/BudgetAgent.class': b'', prefix + 'launch/BudgetTweaker.class': b'',
                 'META-INF/MANIFEST.MF': 'Premain-Class: ' + RELEASE['AGENT']}
        check = RELEASE['verify_jars']
        check(make_zip(release), make_zip(probe))
        with self.assertRaisesRegex(ValueError, 'bundles FFD'):
            check(make_zip(dict(release, **{'xy177/not-official.class': b''})), make_zip(probe))
        with self.assertRaisesRegex(ValueError, 'agent manifest'):
            check(make_zip(release), make_zip(dict(probe, **{'META-INF/MANIFEST.MF': 'Manifest-Version: 1.0'})))
        with self.assertRaisesRegex(ValueError, 'not MCP'):
            check(make_zip(release), make_zip(dict(probe, **{prefix + 'BudgetFixture.class': b'findChunksForSpawning'})))

    def test_launch_uses_one_agent_and_workspace_temp(self):
        probe = Path('drive workspace/probe.jar')
        cmd = RELEASE['java_command']('java', probe, [probe], Path('profile'), Path('home'), Path('slot/tmp'), RUN_ID)
        self.assertIn(f'-javaagent:{probe}', cmd)
        self.assertIn(f'-Djava.io.tmpdir={Path("slot/tmp")}', cmd)
        self.assertIn('net.minecraft.launchwrapper.Launch', cmd)
        self.assertNotIn('net.minecraft.server.MinecraftServer', cmd)


class ProfileAuditChecks(unittest.TestCase):
    def setUp(self):
        self.profile = Path(self.enterContext(TemporaryDirectory(prefix='.audit-test-', dir=HERE)))
        self.world = self.profile / RELEASE['WORLD']
        (self.world / 'data').mkdir(parents=True)
        (self.world / 'data/ffd_nether_generation.dat').write_bytes(b'ffd-mode')
        (self.world / 'session.lock').write_bytes(b'session-lock')
        self.region = self.world / 'region/r.0.-1.mca'
        self.region.parent.mkdir()
        self.audit = RELEASE['audit_profile']

    def test_accepts_required_initialization_files_without_a_region(self):
        self.assertEqual(self.audit(self.profile), ['data/ffd_nether_generation.dat', 'session.lock'])

    def test_accepts_exact_empty_lookup_header(self):
        self.region.write_bytes(bytes(8192))
        self.assertEqual(self.audit(self.profile), ['data/ffd_nether_generation.dat', 'region/r.0.-1.mca', 'session.lock'])

    def test_rejects_truncated_or_extended_region(self):
        for size in (0, 4096, 8191, 8193, 12288):
            with self.subTest(size=size):
                self.region.write_bytes(bytes(size))
                with self.assertRaisesRegex(ValueError, 'exactly 8192 zero bytes'):
                    self.audit(self.profile)

    def test_rejects_nonzero_locations_or_timestamps(self):
        for index, entry in ((0, b'\x00\x00\x02\x01'), (8188, b'\x00\x00\x00\x01')):
            with self.subTest(offset=index):
                header = bytearray(8192)
                header[index:index + 4] = entry
                self.region.write_bytes(header)
                with self.assertRaisesRegex(ValueError, 'exactly 8192 zero bytes'):
                    self.audit(self.profile)

    def test_rejects_region_with_allocated_chunk_sector(self):
        location = b'\x00\x00\x02\x01'  # One sector starting after the two headers.
        sector = b'\x00\x00\x00\x02\x02\x01' + bytes(4090)
        self.region.write_bytes(location + bytes(8188) + sector)
        with self.assertRaisesRegex(ValueError, 'no chunk sectors'):
            self.audit(self.profile)

    def test_rejects_other_regions_or_save_files_even_with_a_valid_placeholder(self):
        self.region.write_bytes(bytes(8192))
        for name in ('region/r.0.0.mca', 'DIM-1/region/r.0.-1.mca', 'level.dat', 'data/villages.dat'):
            with self.subTest(name=name):
                path = self.world / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(bytes(8192))
                try:
                    with self.assertRaisesRegex(ValueError, 'Unexpected fixture files'):
                        self.audit(self.profile)
                finally:
                    path.unlink()

    def test_rejects_directory_at_lookup_path(self):
        self.region.mkdir()
        with self.assertRaisesRegex(ValueError, 'regular fixture file'):
            self.audit(self.profile)

    def test_region_does_not_replace_a_required_file(self):
        self.region.write_bytes(bytes(8192))
        (self.world / 'session.lock').unlink()
        with self.assertRaisesRegex(ValueError, 'session.lock'):
            self.audit(self.profile)


if __name__ == '__main__':
    unittest.main()
