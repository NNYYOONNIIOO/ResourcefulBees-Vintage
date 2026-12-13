"""Offline contract tests; no Minecraft instance, native save, or system temporary directory."""

from copy import deepcopy
import hashlib
import io
import json
from pathlib import Path
import stat
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import check_location as checker

BEE = 'resourcefulbees:r74_location_bee'
WORLD = 'rb112-r74-worldgen'
MODIFIER = f'saves/{WORLD}/datapacks/rb-r74-location/data/r74_fixture/neoforge/biome_modifier/r74_location.json'
BOOTSTRAP = {'resourcefulbees:core/v1': {'maxTimeInHive': 12000},
             'resourcefulbees:rendering/v1': {'texture': 'ores/coal/coal_bee'}}
DRY, WATER = {'values': ['minecraft:empty']}, {'values': ['minecraft:water', 'minecraft:flowing_water']}
VANILLA_ROWS = [['resourcefulbees:coal_bee', 8, 1, 3], ['resourcefulbees:diamond_bee', 8, 1, 3]]


def modifier(weight, block, fluids, x=5239):
    return dict(type='resourcefulbees:spawns', whitelist='#minecraft:is_overworld',
                spawn=dict(type=BEE, weight=weight, count=dict(type='minecraft:uniform', min_inclusive=2, max_inclusive=4)),
                spawnPredicate=dict(dimension='minecraft:overworld', position=dict(x=x, y={'min': 224, 'max': 224}, z=5227),
                                    block={'blocks': ['minecraft:' + block]}, fluid={'fluids': fluids}))


def fixture_bytes(document):
    return (json.dumps(document, indent=2) + '\n').encode('utf-8')


def pool(weight, biome, base):
    return dict(biome='minecraft:' + biome, base=deepcopy(base), effective=deepcopy(base) + [[BEE, weight, 2, 4]],
                base_after=deepcopy(base), native_membership=True)


# Synthetic records exercise the checker, not the compiled Java / Forge implementation.
def trace():
    first = modifier(37, 'air', '#r74_fixture:dry')
    phases = (('startup', first, 37, 'target_air'),
              ('wet_only', modifier(37, 'air', '#r74_fixture:water'), 37, ''),
              ('changed', modifier(53, 'redstone_wire', '#r74_fixture:dry'), 53, 'target_wire'),
              ('malformed', modifier(97, 'air', {'values': ['minecraft:empty']}, 5240), 53, 'target_wire'),
              ('repaired', first, 37, 'target_air'))
    cells = {'target_air': (5239, 224, 5227, 'air', -1),
             'target_wire': (5239, 224, 5227, 'redstone_wire', -1),
             'target_water_source': (5239, 224, 5227, 'water', 0),
             'target_water_flowing': (5239, 224, 5227, 'flowing_water', 3),
             'outside_x_air': (5240, 224, 5227, 'air', -1),
             'outside_x_wire': (5240, 224, 5227, 'redstone_wire', -1),
             'outside_y_air': (5239, 225, 5227, 'air', -1),
             'outside_y_wire': (5239, 225, 5227, 'redstone_wire', -1),
             'outside_z_air': (5239, 224, 5228, 'air', -1),
             'outside_z_wire': (5239, 224, 5228, 'redstone_wire', -1)}
    steps = []
    for phase, document, weight, allow in phases:
        observations = {}
        for case, (x, y, z, foot, level) in cells.items():
            observations[case] = dict(pos=[x, y, z], entity_position=[x + 0.5, float(y), z + 0.5], entity=BEE,
                loaded=True, support='minecraft:stone', head='minecraft:air', feet='minecraft:' + foot, foot_meta=max(0, level),
                liquid_material=level >= 0, liquid_level=level, ffd_fluid_block='minecraft:' + (foot if level >= 0 else 'air'),
                ffd_fluid_level=level, contains_liquid=level >= 0, block_collision_free=True, entity_collision_free=True,
                inserted_before=False, inserted_after=False, check_spawn='ALLOW' if case == allow else 'DENY',
                pool=pool(weight, 'plains' if x == 5240 else 'ocean', VANILLA_ROWS if x == 5240 else []))
        step = dict(stage=phase, rule=deepcopy(document), observations=observations)
        if phase != 'startup':
            invalid = phase == 'malformed'
            path = 'D:/owned/client/' + MODIFIER
            feedback = {'kind': 'literal', 'value': 'Resourceful Bees kept the previous server resources: '
                        f'Invalid bee spawn modifier r74_fixture:r74_location at {path}: spawnPredicate.fluid.fluids must be a string'} \
                if invalid else {'kind': 'translation', 'value': 'commands.reload.success'}
            step['reload'] = dict(command='/reload', command_class='net.minecraft.command.CommandReload',
                                  manager_class='net.minecraft.server.integrated.IntegratedServerCommandManager', sender='rb-r74-location',
                                  feedback_enabled=True, dispatch_count=1,
                                  stats={} if invalid else {'AFFECTED_ENTITIES': 1, 'SUCCESS_COUNT': 1}, feedback=[feedback])
        steps.append(step)
    digest = hashlib.sha256(fixture_bytes(first)).hexdigest()
    early = dict(event='ChunkEvent.Load', before_server_starting=True, world=WORLD, dimension=0, server_thread=True,
                 rb_server_command_registered=False, chunk=[-11, 3], pos=[-168, 64, 56], loaded_chunks_before=1,
                 loaded_chunks_after=1, pool=pool(37, 'plains', VANILLA_ROWS))
    return dict(schema='rb-r74-location/v1', scope='native_potential_spawns_and_directed_check_spawn_not_births', world=WORLD,
                world_seed=9983436, world_type='default', dimension=0, registered_bee=BEE, hive_time=12000,
                category='RESOURCEFULBEES_BEE', forge_build=2859, ffd_version='1.7.1', java_specification='1.8',
                integrated=True, server_thread=True, early=early,
                pack=dict(modifier=MODIFIER, initial_sha256=digest, final_sha256=digest, bootstrap=deepcopy(BOOTSTRAP),
                          dry_tag=deepcopy(DRY), water_tag=deepcopy(WATER)), steps=steps)


class WitnessTest(unittest.TestCase):
    def test_accepts_all_contrasts_and_command_feedback_paths(self):
        proof = trace()
        self.assertIs(checker.validate(json.loads(json.dumps(proof))), True)
        changed = proof['steps'][2]['reload']
        changed.update(feedback_enabled=False, feedback=[])
        proof['steps'][3]['reload']['feedback'][0]['value'] = proof['steps'][3]['reload']['feedback'][0]['value'].replace('/', '\\')
        self.assertIs(checker.validate(proof), True)

    def test_rejects_wrong_metadata_early_provenance_or_birth_claim(self):
        mutations = (('dimension', False), ('world_seed', '9983436'), ('forge_build', 2860), ('integrated', False),
                     ('world_type', 'flat'), ('scope', 'natural_spawn_frequency'))
        for key, value in mutations:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, '/' + key):
                checker.validate(dict(trace(), **{key: value}))
        for key, value in [('before_server_starting', False), ('rb_server_command_registered', True), ('pos', [-167, 64, 56]),
                           ('loaded_chunks_after', 2), ('pool', pool(53, 'plains', VANILLA_ROWS))]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'early/' + key):
                proof = trace()
                proof['early'][key] = value
                checker.validate(proof)

    def test_rejects_missing_block_fluid_or_axis_controls(self):
        mutations = [(0, 'target_wire', 'check_spawn', 'ALLOW'), (1, 'target_air', 'check_spawn', 'ALLOW'),
                     (2, 'target_wire', 'check_spawn', 'DENY'), (0, 'target_air', 'block_collision_free', False),
                     (0, 'target_air', 'entity_collision_free', False), (0, 'target_air', 'inserted_after', True),
                     (0, 'target_air', 'ffd_fluid_block', 'minecraft:water'), (0, 'target_water_flowing', 'ffd_fluid_level', 0),
                     (0, 'target_water_source', 'contains_liquid', False), (0, 'outside_y_air', 'pos', [5239, 224, 5227]),
                     (0, 'outside_z_air', 'entity_position', [5239.5, 224, 5228.5]),
                     (0, 'outside_x_air', 'check_spawn', 'ALLOW'), (2, 'outside_y_wire', 'check_spawn', 'ALLOW')]
        for stage, case, key, value in mutations:
            with self.subTest(stage=stage, case=case, key=key), self.assertRaisesRegex(ValueError, f'/{case}/{key}'):
                proof = trace()
                proof['steps'][stage]['observations'][case][key] = value
                checker.validate(proof)

    def test_rejects_a_biome_pool_that_leaks_duplicates_or_spoofs_weights(self):
        for which, row, label in [('base', [BEE, 37, 2, 4], 'leaked'), ('effective', [BEE, 37, 2, 4], 'duplicate')]:
            with self.subTest(which=which), self.assertRaisesRegex(ValueError, label):
                proof = trace()
                proof['steps'][0]['observations']['target_air']['pool'][which].append(row)
                checker.validate(proof)
        for key, value, label in [('effective', [[BEE, 97, 2, 4]], 'candidate'), ('effective', [[BEE, 53, 1, 4]], 'candidate'),
                                  ('native_membership', False, 'native_membership'), ('base_after', [[BEE, 53, 2, 4]], 'base_after')]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, label):
                proof = trace()
                proof['steps'][3]['observations']['target_air']['pool'][key] = value
                checker.validate(proof)

    def test_rejects_partial_rollback_or_partial_repair(self):
        # Moving a single row leaves each stage's local membership, weight, other rows and block
        # result valid, but not the full equality of the last published list (including order).
        for index, label in [(3, 'malformed/exact_previous'), (4, 'repaired/exact_startup')]:
            with self.subTest(index=index), self.assertRaisesRegex(ValueError, label):
                proof = trace()
                for key in ('outside_x_air', 'outside_x_wire'):
                    rows = proof['steps'][index]['observations'][key]['pool']['effective']
                    rows.insert(0, rows.pop())
                checker.validate(proof)
        proof = trace()
        proof['steps'][3]['observations']['target_wire']['check_spawn'] = 'DEFAULT'
        with self.assertRaisesRegex(ValueError, '/target_wire/check_spawn'):
            checker.validate(proof)

    def test_forge_dispatch_one_does_not_prove_the_bad_reload_succeeded(self):
        proof = trace()
        proof['steps'][3]['reload'] = proof['steps'][2]['reload']
        with self.assertRaisesRegex(ValueError, '/malformed/reload/stats'):
            checker.validate(proof)
        for old, new in [('r74_fixture:r74_location', 'r74_fixture:other'), ('neoforge', 'fake'), ('must be a string', 'is unsupported')]:
            with self.subTest(old=old), self.assertRaisesRegex(ValueError, '/malformed/reload/feedback'):
                proof = trace()
                note = proof['steps'][3]['reload']['feedback'][0]
                note['value'] = note['value'].replace(old, new)
                checker.validate(proof)
        proof = trace()
        del proof['steps'][4]
        with self.assertRaisesRegex(ValueError, 'incomplete reload sequence'):
            checker.validate(proof)

    def test_rejects_changed_pack_facts(self):
        for key, value in [('final_sha256', '0' * 64), ('water_tag', {'values': ['minecraft:water']}),
                           ('dry_tag', {'values': []})]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, '/pack/' + key):
                proof = trace()
                proof['pack'][key] = value
                checker.validate(proof)
        proof = trace()
        proof['steps'][1]['rule']['spawn']['weight'] = 53
        with self.assertRaisesRegex(ValueError, '/wet_only/rule/spawn/weight'):
            checker.validate(proof)


class ProvisioningTest(unittest.TestCase):
    def test_exclusive_writes_of_only_the_owned_bootstrap_and_pack(self):
        profile = Path.cwd() / 'unused-mocked-profile'
        files = {}

        class Output(io.BytesIO):
            def __init__(self, path):
                super().__init__()
                self.path = path

            def __exit__(self, *exc):
                files[self.path.relative_to(profile).as_posix()] = self.getvalue()
                return super().__exit__(*exc)

        def open_path(path, mode):
            self.assertEqual(mode, 'xb')
            return Output(path)

        with patch.object(checker, '_directory', side_effect=lambda path, **_: path), \
                patch.object(checker.os.path, 'lexists', return_value=False), patch.object(Path, 'iterdir', return_value=()), \
                patch.object(Path, 'open', new=open_path):
            checker.prepare(profile)
        prefix = f'saves/{WORLD}/datapacks/rb-r74-location'
        self.assertEqual(files, {MODIFIER: fixture_bytes(modifier(37, 'air', '#r74_fixture:dry')),
            'config/resourcefulbees/bees/r74_location.json': fixture_bytes(BOOTSTRAP),
            f'{prefix}/pack.mcmeta': fixture_bytes({'pack': {'pack_format': 48, 'description': 'R74 native location witness'}}),
            f'{prefix}/data/r74_fixture/tags/fluid/dry.json': fixture_bytes(DRY),
            f'{prefix}/data/r74_fixture/tags/fluid/water.json': fixture_bytes(WATER)})

    def test_refuses_used_world_or_existing_fixture_without_writing(self):
        profile = Path.cwd() / 'unused-mocked-profile'
        world = profile / 'saves' / WORLD
        for existing in ('level.dat', 'region', 'session.lock', 'DIM-1'):
            with self.subTest(existing=existing), patch.object(checker, '_directory', side_effect=lambda path, **_: path), \
                    patch.object(Path, 'iterdir', return_value=(world / existing,)), patch.object(Path, 'open') as open_path:
                with self.assertRaisesRegex(ValueError, 'unused world'):
                    checker.prepare(profile)
                open_path.assert_not_called()
        for collision in ('r74_location.json', 'rb-r74-location'):
            with self.subTest(collision=collision), patch.object(checker, '_directory', side_effect=lambda path, **_: path), \
                    patch.object(Path, 'iterdir', return_value=(world / 'datapacks',)), patch.object(Path, 'open') as open_path, \
                    patch.object(checker.os.path, 'lexists', side_effect=lambda path: path.name == collision):
                with self.assertRaisesRegex(ValueError, 'already exists'):
                    checker.prepare(profile)
                open_path.assert_not_called()

    def test_directory_does_not_use_symlink_junction_or_alias(self):
        path = Path.cwd() / 'mocked-linked-fixture'
        for mode, attributes, target in [(stat.S_IFLNK, 0, path), (stat.S_IFDIR, 0x400, path),
                                         (stat.S_IFDIR, 0, path.with_name('unowned')), (stat.S_IFREG, 0, path)]:
            with self.subTest(mode=mode, attributes=attributes, target=target), \
                    patch.object(checker.os.path, 'lexists', return_value=True), \
                    patch.object(Path, 'lstat', return_value=SimpleNamespace(st_mode=mode, st_file_attributes=attributes)), \
                    patch.object(Path, 'resolve', return_value=target), patch.object(Path, 'mkdir') as mkdir:
                with self.assertRaisesRegex(ValueError, 'Not a private fixture directory'):
                    checker._directory(path)
                mkdir.assert_not_called()


if __name__ == '__main__':
    unittest.main()
