import io
import json
from pathlib import Path
import re
import runpy
import subprocess
import sys
from types import SimpleNamespace
import unittest
import zipfile

import contract as C
import provision as P
from check_java import scratch


HERE = Path(__file__).resolve().parent


def digest(letter):
    return letter * 64


def plan_bytes():
    plan = {
        'schema': C.PLAN,
        'protocol_sha256': C.PROTOCOL_SHA,
        'pair_id': digest('a'),
        'run_id': '11111111-1111-4111-8111-111111111111',
        'world': 'r75-forge-a',
        'seed': C.SEED,
        'anchor': [0, 64, 0],
        'survey': {'cells': 52, 'focal_cells': 45},
        'port_sha256': digest('b'),
        'probe_sha256': digest('c'),
        'base': {'forge_plan_sha256': digest('d'), 'forge_scout_sha256': digest('e'),
                 'forge_binding_sha256': digest('f')},
        'reference': {'run_id': '22222222-2222-4222-8222-222222222222', 'world': 'r75-26-a',
                      'anchor': [0, 70, 0], 'survey': {'cells': 52, 'focal_cells': 44},
                      'plan_sha256': digest('1'), 'scout_sha256': digest('2'), 'probe_sha256': digest('3')},
        'pins': {'forge': C.FORGE, 'ffd_version': C.FFD_VERSION,
                 'ffd_curse_file': C.FFD_CURSE_FILE, 'ffd_sha256': C.FFD_SHA},
        'window': {'radius': C.RADIUS, 'warmup_ticks': C.WARMUP, 'observed_ticks': C.WINDOW,
                   'census_period': C.CENSUS, 'view_distance': C.VIEW_DISTANCE},
    }
    return C.encode(plan)


def witness_bytes(plan_raw=None, *, confirmed=True, native_stack=None):
    plan_raw = plan_raw or plan_bytes()
    plan = C.check_plan(plan_raw)
    ticks = [[1000 + i, 1001 + i] for i in range(C.WARMUP + C.WINDOW)]
    joins = []
    if confirmed:
        joins.append({'tick': ticks[C.WARMUP][0] + 4, 'uuid': '33333333-3333-4333-8333-333333333333',
                      'pos': [2, 65, 3], 'biome': 'minecraft:plains', 'species': 'resourcefulbees:orchard',
                      'stack': native_stack or C.STACK, 'cancelled': False, 'end': 'same_alive'})
    samples = []
    for observed in range(C.CENSUS, C.WINDOW + 1, C.CENSUS):
        samples.append({'observed_tick': observed, 'world_time': ticks[C.WARMUP + observed - 1][1],
                        'day_time': observed % 24000, 'raining': False, 'thundering': False, 'chunks': [[0, 0]],
                        'bees': ([{'uuid': '33333333-3333-4333-8333-333333333333',
                                   'species': 'resourcefulbees:orchard', 'pos': [2.25, 65.0, 3.75]}]
                                 if observed == C.CENSUS else []),
                        'nests': ([{'pos': [4, 66, 4], 'block': 'resourcefulbees:tiered_beehive',
                                    'occupants': [{'species': 'resourcefulbees:orchard', 'ticks_in_hive': 40,
                                                   'min_occupation_ticks': 1200}]}]
                                   if observed == C.CENSUS else [])})
    proof = {'schema': C.WITNESS, 'plan_sha256': C.sha(plan_raw), 'pair_id': plan['pair_id'],
             'run_id': plan['run_id'], 'world': plan['world'], 'status': 'COMPLETE', 'error': None,
             'runtime': {'forge': C.FORGE, 'ffd_version': C.FFD_VERSION, 'ffd_curse_file': C.FFD_CURSE_FILE,
                         'ffd_sha256': C.FFD_SHA, 'port_sha256': plan['port_sha256'],
                         'probe_sha256': plan['probe_sha256'], 'host': 'integrated', 'seed': C.SEED,
                         'dimension': 0, 'preset': 'normal', 'active_mods': sorted(C.REQUIRED_MODS | C.BUILTINS)},
             'player': {'uuid': '44444444-4444-4444-8444-444444444444', 'position': [0.5, 64.0, 0.5],
                        'view_distance': C.VIEW_DISTANCE, 'biome': 'minecraft:plains'},
             'start_day_tick': 100, 'warmup_residents': 0, 'ticks': ticks, 'joins': joins, 'samples': samples}
    return C.encode(proof)


def probe_jar_bytes(*, modid='rb_r75_natural_spawn_smoke', classes=None, metadata='mcmod.info',
                    srg=True, manifest='Manifest-Version: 1.0\n'):
    prefix = P.PACKAGE_PATH
    classes = tuple(P.SRG_CLASSES) if classes is None else classes
    raw = io.BytesIO()
    with zipfile.ZipFile(raw, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(metadata, json.dumps([
            {'modid': modid, 'name': 'R75 Natural Spawn Observer', 'version': '1', 'mcversion': '1.12.2'}
        ]))
        archive.writestr('META-INF/', '')
        archive.writestr('com/', '')
        archive.writestr('com/teamresourceful/', '')
        archive.writestr('com/teamresourceful/resourcefulbees/', '')
        archive.writestr('com/teamresourceful/resourcefulbees/smoke/', '')
        archive.writestr(prefix, '')
        archive.writestr('META-INF/MANIFEST.MF', manifest)
        for name in classes:
            path = name if '/' in name else prefix + name
            markers = P.SRG_CLASSES.get(name, ())
            if not srg:
                markers = tuple(b'getEntityFromUuid' if token == b'func_175733_a' else token for token in markers)
            archive.writestr(path, b'\xca\xfe\xba\xbe\x00\x00\x00\x34' + b'\x00'.join(markers))
    return raw.getvalue()


class R75ContractTests(unittest.TestCase):
    def test_complete_trace_reports_observations_without_acceptance(self):
        plan_raw = plan_bytes()
        result = C.verify(plan_raw, witness_bytes(plan_raw))
        self.assertEqual(result['status'], 'REPLAYED_EVIDENCE_ONLY')
        self.assertEqual(result['interpretation'], 'OBSERVED_COUNTS_ONLY_NO_NATURAL_GENERATION_ACCEPTANCE')
        self.assertEqual(result['observed_ticks'], 6000)
        self.assertEqual(result['confirmed_direct_native_bee_insertion_count'], 1)
        self.assertEqual(result['counts']['sample_count'], 30)
        self.assertEqual(result['counts']['distinct_nest_positions'], 1)
        self.assertEqual(result['counts']['stored_occupant_sightings'], 1)

    def test_empty_join_window_is_still_observation_not_failure_or_success(self):
        raw = witness_bytes(confirmed=False)
        result = C.verify(plan_bytes(), raw)
        self.assertEqual(result['status'], 'REPLAYED_EVIDENCE_ONLY')
        self.assertEqual(result['confirmed_direct_native_bee_insertion_count'], 0)

    def test_census_radius_and_loaded_chunk_use_the_same_floored_feet(self):
        plan_raw = plan_bytes()
        proof = json.loads(witness_bytes(plan_raw))
        sample = proof['samples'][0]
        sample['chunks'].append([8, 0])
        sample['bees'][0]['pos'] = [128.5, 65.0, 0.75]
        self.assertEqual(C.verify(plan_raw, C.encode(proof))['counts']['live_bee_sightings'], 1)
        sample['bees'][0]['pos'] = [129.0, 65.0, 0.75]
        with self.assertRaisesRegex(C.ContractError, 'not inside'):
            C.verify(plan_raw, C.encode(proof))
        sample['bees'][0]['pos'] = [0.25, 65.0, -0.25]
        with self.assertRaisesRegex(C.ContractError, 'not inside'):
            C.verify(plan_raw, C.encode(proof))
        sample['chunks'].insert(0, [0, -1])
        self.assertEqual(C.verify(plan_raw, C.encode(proof))['counts']['live_bee_sightings'], 1)

    def test_pair_requires_distinct_case_insensitive_save_names(self):
        plan = json.loads(plan_bytes())
        plan['reference']['world'] = plan['world'].upper()
        with self.assertRaisesRegex(C.ContractError, 'distinct Windows save names'):
            C.check_plan(C.encode(plan))

    def test_wrong_stack_is_rejected(self):
        raw = witness_bytes(native_stack=['net.minecraftforge.event.ForgeEventFactory.checkSpawn'])
        with self.assertRaises(C.ContractError):
            C.verify(plan_bytes(), raw)

    def test_cancelled_or_missing_entity_cannot_be_counted_as_inserted(self):
        plan_raw = plan_bytes()
        proof = json.loads(witness_bytes(plan_raw))
        proof['joins'][0]['cancelled'] = True
        proof['joins'][0]['end'] = 'same_alive'
        with self.assertRaises(C.ContractError):
            C.verify(plan_raw, C.encode(proof))
        proof['joins'][0]['cancelled'] = False
        proof['joins'][0]['end'] = 'missing'
        result = C.verify(plan_raw, C.encode(proof))
        self.assertEqual(result['confirmed_direct_native_bee_insertion_count'], 0)
        self.assertEqual(result['unconfirmed_direct_native_bee_joins'], 1)

    def test_bad_window_or_duplicate_json_key_is_rejected(self):
        plan_raw = plan_bytes()
        proof = json.loads(witness_bytes(plan_raw))
        proof['ticks'][1500][0] += 1
        with self.assertRaises(C.ContractError):
            C.verify(plan_raw, C.encode(proof))
        with self.assertRaises(C.ContractError):
            C.decode(b'{"schema":"a","schema":"b"}', 128, 'duplicate')

    def test_fixture_provisioner_requires_a_dedicated_r75_jar(self):
        raw = probe_jar_bytes()
        self.assertEqual(P.validate_probe_jar(raw), C.sha(raw))
        with self.assertRaises(C.ContractError):
            P.validate_probe_jar(probe_jar_bytes(modid='resourcefulbees'))
        with self.assertRaises(C.ContractError):
            P.validate_probe_jar(probe_jar_bytes(metadata='META-INF/mcmod.info'))
        with self.assertRaisesRegex(C.ContractError, 'stock Java 8 SRG'):
            P.validate_probe_jar(probe_jar_bytes(srg=False))
        with self.assertRaisesRegex(C.ContractError, 'bootstrap or transformer'):
            P.validate_probe_jar(probe_jar_bytes(manifest='Manifest-Version: 1.0\nTweakClass: other.Launcher\n'))
        with self.assertRaisesRegex(C.ContractError, 'lacks the R75 observer payload'):
            P.validate_probe_jar(probe_jar_bytes(classes=('R75NaturalSpawnProbe.class', 'NativeJoinPath.class')))
        self.assertIn("include 'mcmod.info'", (HERE / 'build.init.gradle').read_text(encoding='utf-8'))
        self.assertTrue((HERE / 'probe/mcmod.info').is_file())
        for extra in ('com/teamresourceful/resourcefulbees/ProductionClass.class', 'Unrelated.class'):
            with self.assertRaisesRegex(C.ContractError, 'non-R75'):
                P.validate_probe_jar(probe_jar_bytes(classes=(*P.SRG_CLASSES, extra)))
        extra_resource = io.BytesIO()
        with zipfile.ZipFile(extra_resource, 'w') as archive:
            archive.writestr('mcmod.info', json.dumps([
                {'modid': 'rb_r75_natural_spawn_smoke', 'mcversion': '1.12.2'}]))
            archive.writestr('com/teamresourceful/resourcefulbees/smoke/r75/R75NaturalSpawnProbe.class', b'class')
            archive.writestr('com/teamresourceful/resourcefulbees/smoke/r75/NativeJoinPath.class', b'class')
            archive.writestr('assets/resourcefulbees/bee.json', b'production resource')
        with self.assertRaises(C.ContractError):
            P.validate_probe_jar(extra_resource.getvalue())

    def test_provision_verifies_the_existing_pair_and_binds_its_bytes(self):
        verifier = runpy.run_path(str(P.PAIR_CHECK))
        inputs = {'probe_jar': probe_jar_bytes()}
        for i, side in enumerate(('forge', 'reference'), 1):
            y = 63 + i
            column = 'minecraft:plains'
            candidate = {
                'center': {'pos': [0, y, 0], 'standing': 'dry_clear', 'biome': column},
                'cells': [{'pos': [x, y - 1, z], 'biome': column} for x, z in verifier['OFFSETS']],
            }
            artifacts = (dict(rb=digest('b'), forge=verifier['FORGE_SHA'], ffd=C.FFD_SHA)
                         if side == 'forge' else verifier['PINS26'])
            scout = C.encode(dict(schema=verifier['TERRAIN'], side=side, protocol_sha256=C.PROTOCOL_SHA,
                                  source=verifier['SCOUT_SOURCE'][side], world_seed=C.SEED,
                                  artifacts=artifacts, candidates=[candidate]))
            plan = C.encode(verifier['make_plan'](scout, side, f'{i:08d}-1234-4567-8901-000000000000',
                                                 f'r75-{side}', C.sha(inputs['probe_jar']) if side == 'forge' else digest('d')))
            inputs[f'{side}_scout'], inputs[f'{side}_plan'] = scout, plan
        inputs['forge_binding'] = C.encode(verifier['forge_binding'](inputs['forge_plan'], inputs['forge_scout']))
        with scratch() as root:
            paths = {name: root / name for name in inputs}
            for name, data in inputs.items():
                paths[name].write_bytes(data)
            args = SimpleNamespace(**paths, output_dir=root / 'fixture')
            result = P.provision(args)
            self.assertEqual(result['status'], 'FIXTURE_FILES_PREPARED_NOT_OBSERVED')
            self.assertEqual(result['existing_pair_check'], 'PAIR_PLANS_VALID_NOT_OBSERVED')
            plan = C.check_plan((args.output_dir / 'plan.json').read_bytes())
            manifest = json.loads((args.output_dir / 'pair.json').read_bytes())
            self.assertEqual(plan['pair_id'], manifest['pair_id'])
            self.assertEqual(plan['base']['forge_binding_sha256'], C.sha(inputs['forge_binding']))
            self.assertEqual(plan['probe_sha256'], C.sha(inputs['probe_jar']))
            self.assertNotEqual(plan['anchor'], plan['reference']['anchor'])
            with self.assertRaisesRegex(ValueError, 'Refusing to overwrite'):
                P.provision(args)
            args.output_dir = root / 'rejected'
            paths['forge_binding'].write_bytes(b'{}')
            with self.assertRaisesRegex(ValueError, 'bind the exact'):
                P.provision(args)
            self.assertFalse(args.output_dir.exists())
            old_plan = json.loads(inputs['forge_plan'])
            old_plan['probe_sha256'] = digest('d')
            wrong_plan = C.encode(old_plan)
            paths['forge_plan'].write_bytes(wrong_plan)
            paths['forge_binding'].write_bytes(C.encode(verifier['forge_binding'](wrong_plan, inputs['forge_scout'])))
            with self.assertRaisesRegex(C.ContractError, 'must name the supplied R75 SRG'):
                P.provision(args)
            self.assertFalse(args.output_dir.exists())

    def test_provision_cli_rejection_does_not_mask_the_original_error(self):
        with scratch() as root:
            missing = str(root / 'missing')
            command = [sys.executable, '-B', str(HERE / 'provision.py')]
            for name in ('forge-plan', 'forge-scout', 'forge-binding', 'reference-plan', 'reference-scout', 'probe-jar'):
                command.extend(('--' + name, missing))
            result = subprocess.run([*command, '--output-dir', str(root / 'fixture')], capture_output=True)
            self.assertEqual(result.returncode, 2, result.stderr)
            self.assertIn(b'R75 fixture provisioning rejected:', result.stderr)
            self.assertNotIn(b'Traceback', result.stderr)
            self.assertFalse((root / 'fixture').exists())

    def test_cold_replay_is_byte_deterministic_from_archived_inputs(self):
        with scratch() as root:
            plan = root / 'plan.json'
            witness = root / 'witness.json'
            plan.write_bytes(plan_bytes())
            witness.write_bytes(witness_bytes(plan.read_bytes()))
            command = [sys.executable, '-B', str(HERE / 'contract.py'), 'cold-replay',
                       '--plan', str(plan), '--witness', str(witness)]
            first = subprocess.run(command, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout
            second = subprocess.run(command, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout
            self.assertEqual(first, second)
            self.assertIn(b'REPLAYED_EVIDENCE_ONLY', first)

    def test_probe_is_passive_and_reads_loaded_chunks_only(self):
        source = (HERE / 'probe/com/teamresourceful/resourcefulbees/smoke/r75/R75NaturalSpawnProbe.java').read_text(encoding='utf-8-sig')
        path_source = (HERE / 'probe/com/teamresourceful/resourcefulbees/smoke/r75/NativeJoinPath.java').read_text(encoding='utf-8-sig')
        self.assertEqual(re.findall(r'"(net\.[A-Za-z0-9_.$]+)"', path_source), C.STACK)
        self.assertIn('EntityJoinWorldEvent', source)
        self.assertIn('WorldTickEvent', source)
        self.assertIn('NativeJoinPath.match', source)
        self.assertIn('getLoadedChunks()', source)
        self.assertIn('getTileEntityMap()', source)
        self.assertNotRegex(source, re.compile(r'\bCheckSpawn\b|ForgeEventFactory'))
        self.assertNotRegex(source, re.compile(r'\.(?:spawnEntity|provideChunk|loadChunk|getChunkFromChunkCoords)\s*\('))


if __name__ == '__main__':
    unittest.main()
