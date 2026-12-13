"""Compare the pinned waxed-fence inventory cuboids; no Gradle, game or output files."""
import argparse
from contextlib import ExitStack
import hashlib
import json
from pathlib import Path
import struct
from zipfile import BadZipFile, ZipFile

SHA256 = {
    'donor': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
    'donor_client': '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d',
    'forge_client': '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f',
    'baseline': '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b',
    'ffd': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
}
ASSETS = 'assets/resourcefulbees/'
ITEM = ASSETS + 'models/item/waxed_fence.json'
MODEL = ASSETS + 'models/block/waxed_fence_inventory.json'
VANILLA = 'assets/minecraft/models/block/fence_inventory.json'
PNG = ASSETS + 'textures/block/waxed_planks.png'
PNG_SHA = 'fd087802b121da49986a9f5e423d4b4b625e9ea8db90dc593cd3c80311782d34'
MODEL_ID = 'resourcefulbees:block/waxed_fence_inventory'
SOURCE = Path(__file__).resolve().parents[1] / 'main/resources' / MODEL
UNCHANGED = ('blockstates/waxed_fence.json', 'models/block/waxed_fence_post.json',
             'models/block/waxed_fence_side.json', 'recipes/waxed_fence.json')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as source:
        for data in iter(lambda: source.read(1 << 20), b''):
            digest.update(data)
    return digest.hexdigest()


def unique(zipfile, name):
    require(zipfile.namelist().count(name) == 1, f'{zipfile.filename}: missing or duplicated {name}')
    return zipfile.read(name)


def effective(mod, client, model_id, seen=()):
    namespace, sep, path = model_id.rpartition(':')
    namespace = namespace if sep else 'minecraft'
    name = f'assets/{namespace}/models/{path}.json'
    require(name not in seen, f'Cyclic model reference: {name}')
    model = json.loads(unique(client, name) if namespace == 'minecraft' else mod(name))
    parent = model.pop('parent', None)
    inherited = effective(mod, client, parent, (*seen, name)) if parent else {}
    for key in ('textures', 'display'):
        if key in model:
            model[key] = {**inherited.get(key, {}), **model[key]}
    return {**inherited, **model}


def inventory(mod, client):
    model = effective(mod, client, MODEL_ID)
    # ModelBlock in 1.12 has no ON_SHELF context nor separate gui_light tag;
    # the sided lighting of a 3-D inventory model is the default in both clients.
    require(model.pop('gui_light', 'side') == 'side', 'Unexpected GUI lighting intent')
    model['display'].pop('on_shelf', None)
    textures = model['textures']
    planks = 'resourcefulbees:block/waxed_planks'
    require(textures.get('texture') == planks and textures.get('particle') in ('#texture', planks)
            and set(textures) == {'texture', 'particle'}, 'Inventory face or particle material changed')
    # Flattened 1.12 JSON must spell out the same particle sprite: the old
    # parser treats a same-model #particle -> #texture alias as an upward reference.
    textures['particle'] = planks
    require(all(face['texture'] == '#texture' for cube in model['elements'] for face in cube['faces'].values()),
            'A face no longer samples the opaque waxed planks')
    return model


def opaque_planks(donor, old):
    png = unique(donor, PNG)
    require(unique(old, PNG) == png and hashlib.sha256(png).hexdigest() == PNG_SHA, 'Waxed planks PNG changed')
    require(struct.unpack_from('>IIBBBBB', png, 16) == (16, 16, 4, 3, 0, 0, 0), 'Unexpected waxed-planks PNG shape')
    at = 8
    while at < len(png):
        size, kind = struct.unpack_from('>I4s', png, at)
        require(kind != b'tRNS', 'Waxed-planks palette must be opaque for the silhouette witness')
        at += size + 12
    return png


def yz_extent(model):
    """One sample per unit square looking toward the east faces, before camera transforms."""
    covered = set()
    for cube in model['elements']:
        require('rotation' not in cube and 'east' in cube['faces'], 'Only the axis-aligned fence template is supported')
        _, y0, z0 = cube['from']
        _, y1, z1 = cube['to']
        covered.update((y, z) for y in range(y0, y1) for z in range(z0, z1))
    return covered


def describe(model):
    elements = model['elements']
    by_name = {p['__comment']: p for p in elements}
    rails = tuple((by_name[k]['from'][1], by_name[k]['to'][1]) for k in ('Top bar', 'Lower bar'))
    return len(elements), sum(len(part['faces']) for part in elements), rails


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in SHA256:
        parser.add_argument('--' + name.replace('_', '-'), required=True, type=Path)
    parser.add_argument('--source', type=Path, default=SOURCE, help='model JSON to check; defaults to the checked-in source')
    parser.add_argument('--candidate-jar', type=Path, help='also verify a rebuilt packaged release')
    args = parser.parse_args()
    try:
        with ExitStack() as stack:
            jars = {}
            for key, digest in SHA256.items():
                path = getattr(args, key)
                require(sha(path) == digest, f'{key}: unexpected SHA-256 for {path}')
                jars[key] = stack.enter_context(ZipFile(path))
            donor, old, legacy = jars['donor'], jars['baseline'], jars['forge_client']
            require(json.loads(unique(donor, ASSETS + 'items/waxed_fence.json')) ==
                    {'model': {'type': 'minecraft:model', 'model': MODEL_ID}}, 'Unexpected donor item definition')
            require(json.loads(unique(old, ITEM)) == {'parent': MODEL_ID}, 'Wrong R56 inventory entry')
            require(not (set(jars['ffd'].namelist()) & {ITEM, MODEL, VANILLA, PNG}), 'FFD overrides witness resources')
            png = opaque_planks(donor, old)
            reference = inventory(lambda key: unique(donor, key), jars['donor_client'])
            red = inventory(lambda key: unique(old, key), legacy)
            new_side, old_side = yz_extent(reference), yz_extent(red)
            require(describe(reference) == (8, 40, ((12, 15), (6, 9))) and describe(red) == (4, 24, ((13, 15), (5, 7)))
                    and (len(new_side), len(old_side), len(new_side ^ old_side)) == (200, 176, 48)
                    and (12, 7) in new_side - old_side and (5, 7) in old_side - new_side,
                    'Published negative control no longer reproduces')
            require(reference['display'] == red['display'], 'The common display transforms unexpectedly changed')
            print('R56 red: 4 cuboids / 24 faces vs donor 8 / 40; side profile 176 vs 200, 48 changed unit squares.')

            source = args.source.read_bytes()

            def source_only(path):
                require(path == MODEL, f'Unexpected mod parent in the source inventory model: {path}')
                return source

            candidate = inventory(source_only, legacy)
            require(candidate == reference, f'{args.source}: the effective source is not the donor fence inventory layout')
            require(json.loads(source)['textures'].get('particle') == 'resourcefulbees:block/waxed_planks',
                    'Flattened 1.12 model must name the particle sprite directly')
            require(yz_extent(candidate) == new_side, 'Source silhouette did not match')
            print('Source: donor cuboids, 40 face layouts, supported display transforms and 200 side samples agree.')
            if args.candidate_jar:
                jar = stack.enter_context(ZipFile(args.candidate_jar))
                require(VANILLA not in jar.namelist(), 'Candidate globally replaces the vanilla fence inventory model')
                require(json.loads(unique(jar, MODEL)) == json.loads(source), 'Packaged inventory model is not the source model')
                require(inventory(lambda key: unique(jar, key), legacy) == reference, 'Candidate effective model did not match')
                require(unique(jar, PNG) == png, 'Candidate PNG changed')
                for path in (ITEM, *(ASSETS + n for n in UNCHANGED)):
                    require(json.loads(unique(jar, path)) == json.loads(unique(old, path)), f'Candidate changed {path}')
                print('Packaged: one corrected inventory model; item link, placed fence models, recipe and PNG unchanged. '
                      f'SHA-256 {sha(args.candidate_jar)}.')
            return 0
    except (BadZipFile, KeyError, OSError, ValueError) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
