"""Offline packaging regression: python -B test_release_egg_models.py --port-jar <existing release JAR>."""
import argparse
from collections import Counter
from io import BytesIO
import json
from pathlib import Path
import unittest
from zipfile import ZipFile


ASSETS = 'assets/resourcefulbees/'
BEES = ('red_mushroom_bee', 'crimson_fungus_bee', 'warped_fungus_bee', 'nether_quartz_bee')
MODELS = tuple(f'{ASSETS}models/item/{bee}_spawn_egg.json' for bee in BEES)
LAYERS = {'layer0': 'resourcefulbees:item/bee_spawn_egg', 'layer1': 'resourcefulbees:item/bee_spawn_egg_wings'}
SPRITES = tuple(f'{ASSETS}textures/{sprite.split(":", 1)[1]}.png' for sprite in LAYERS.values())
COMMON_MODEL = f'{ASSETS}models/item/bee_spawn_egg.json'
PNG_IHDR = b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR'


def unique_keys(pairs):
    result = dict(pairs)
    if len(pairs) != len(result):
        raise ValueError('Duplicate JSON key')
    return result


def check_egg_models(jar):
    names = Counter(jar.namelist())

    def asset(path, limit):
        if names[path] != 1:
            raise ValueError(f'{path}: expected exactly one packaged entry')
        info = jar.getinfo(path)
        if not 0 < info.file_size <= limit:
            raise ValueError(f'{path}: invalid asset size')
        return jar.read(info)

    for path in MODELS:
        raw = asset(path, 16 * 1024)
        try:
            model = json.loads(raw.decode('utf-8'), object_pairs_hook=unique_keys)
        except ValueError as problem:
            raise ValueError(f'{path}: invalid model JSON ({problem})') from problem
        if (not isinstance(model, dict) or model.get('parent') not in ('item/generated', 'minecraft:item/generated')
                or model.get('textures') != LAYERS or model.get('overrides', []) != []):
            raise ValueError(f'{path}: expected generated body/wing layers without a model override')
    for path in SPRITES:
        if not asset(path, 256 * 1024).startswith(PNG_IHDR):
            raise ValueError(f'{path}: missing PNG header')


def in_memory_archive(entries):
    data = BytesIO()
    with ZipFile(data, 'w') as jar:
        for name, raw in entries.items():
            jar.writestr(name, raw)
    return ZipFile(data)


class ReleaseEggModelsTest(unittest.TestCase):
    port_jar = None

    @classmethod
    def setUpClass(cls):
        if cls.port_jar is None:
            raise unittest.SkipTest('Supply an existing --port-jar to check the published ZIP layout')
        with ZipFile(cls.port_jar) as jar:
            check_egg_models(jar)
            # Negative controls change only the relevant already packaged entries, in memory.
            cls.entries = {name: jar.read(name) for name in (*MODELS, *SPRITES, COMMON_MODEL)}

    def test_four_per_species_inventory_models_closure(self):
        with in_memory_archive(self.entries) as jar:
            check_egg_models(jar)

    def test_rejects_wing_layer_replaced_by_a_valid_but_wrong_sprite(self):
        for path in MODELS:
            with self.subTest(path=path):
                model = json.loads(self.entries[path])
                model['textures']['layer1'] = model['textures']['layer0']
                bad = self.entries | {path: json.dumps(model).encode('utf-8')}
                with in_memory_archive(bad) as jar, self.assertRaisesRegex(ValueError, 'generated body/wing layers'):
                    check_egg_models(jar)

    def test_generic_egg_is_not_a_substitute_for_a_missing_per_species_model(self):
        bad = self.entries.copy()
        del bad[MODELS[0]]
        with in_memory_archive(bad) as jar, self.assertRaisesRegex(ValueError, 'red_mushroom_bee_spawn_egg'):
            self.assertIn(COMMON_MODEL, jar.namelist())
            check_egg_models(jar)

    def test_rejects_missing_packaged_wing_sprite(self):
        bad = self.entries.copy()
        del bad[SPRITES[1]]
        with in_memory_archive(bad) as jar, self.assertRaisesRegex(ValueError, 'bee_spawn_egg_wings'):
            check_egg_models(jar)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--port-jar', required=True, type=Path)
    ReleaseEggModelsTest.port_jar = cli.parse_args().port_jar
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(ReleaseEggModelsTest)
    raise SystemExit(0 if unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful() else 1)
