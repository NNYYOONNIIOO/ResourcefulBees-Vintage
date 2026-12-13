"""Read-only comparison of the shipped waxed trapdoor models, not a GPU capture."""
import argparse
from contextlib import ExitStack
import hashlib
import json
from pathlib import Path
import struct
from zipfile import ZipFile
import zlib


SHA256 = {
    'donor': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
    'donor_client': '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d',
    'forge_client': '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f',
    'baseline': 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c',
}
ASSETS = 'assets/resourcefulbees/'
TEXTURE = 'resourcefulbees:block/waxed_trapdoor'
PNG_PATH = ASSETS + 'textures/block/waxed_trapdoor.png'
PNG_SHA256 = '191a0382add709e973bea9190d42b79919fbe1587a68846668b35c7c1081678e'
STATE = ASSETS + 'blockstates/waxed_trapdoor.json'
ITEM = ASSETS + 'models/item/waxed_trapdoor.json'
PARTS = ('bottom', 'top', 'open')
SOURCE = Path(__file__).resolve().parents[1] / 'main' / 'resources'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for data in iter(lambda: stream.read(1 << 20), b''):
            digest.update(data)
    return digest.hexdigest()


def unique(jar, name):
    require(jar.namelist().count(name) == 1, f'{jar.filename}: missing or duplicate {name}')
    return jar.read(name)


def model_path(identifier):
    namespace, separator, path = identifier.rpartition(':')
    return f'assets/{namespace if separator else "minecraft"}/models/{path}.json'


def resolved_model(direct, client, identifier):
    path = model_path(identifier)
    model = json.loads(unique(client, path) if path.startswith('assets/minecraft/') else direct(path))
    parent = model.pop('parent', None)
    if not parent:
        return model
    inherited = resolved_model(direct, client, parent)
    for key in ('textures', 'display'):
        if key in model:
            model[key] = {**inherited.get(key, {}), **model[key]}
    return {**inherited, **model}


def layouts(direct, client, *, explicit_particle=False):
    result = {}
    for part in PARTS:
        model = resolved_model(direct, client, TEXTURE + '_' + part)
        require(model.pop('gui_light', 'side') == 'side', f'{part}: non-default GUI light')
        # on_shelf is a 26.3-only vanilla usage, not a legacy transform.
        if 'display' in model:
            model['display'].pop('on_shelf', None)
        # In the vanilla parents #texture is inherited; a direct 1.12 model must not
        # reuse that alias on its own layer (ModelBlock reports an upward reference).
        particle = TEXTURE if explicit_particle else '#texture'
        require(model.get('textures') == {'texture': TEXTURE, 'particle': particle},
                f'{part}: texture or particle source changed')
        model['textures']['particle'] = TEXTURE
        element, = model['elements']
        faces = element['faces']
        require(set(faces) == {'down', 'up', 'north', 'south', 'west', 'east'}, f'{part}: face set changed')
        uv = {name: (face.pop('uv'), face.pop('rotation', 0)) for name, face in faces.items()}
        result[part] = model, uv
    return result


def compare(reference, copy, label):
    differences = []
    for part in PARTS:
        require(reference[part][0] == copy[part][0], f'{label}: {part} geometry/cull/material/display changed')
        for face, uv in reference[part][1].items():
            if uv != copy[part][1][face]:
                differences.append(f'{part}/{face}')
    return differences


def check_links(donor, legacy):
    variants = json.loads(unique(donor, STATE))['variants']
    require(len(variants) == 16, 'expected 16 donor variants')
    adapted = {key: {**app, 'model': app['model'].replace(':block/', ':')}
               for key, app in variants.items()}
    require(json.loads(unique(legacy, STATE)) == {'variants': adapted},
            'legacy model links or facing/half/open rotations changed')
    item = json.loads(unique(donor, ASSETS + 'items/waxed_trapdoor.json'))['model']
    require(item == {'type': 'minecraft:model', 'model': TEXTURE + '_bottom'} and
            json.loads(unique(legacy, ITEM)) == {'parent': item['model']}, 'inventory model link changed')


def texels(png):
    # The pinned donor file is a 16x16 non-interlaced indexed PNG, with no row filters.
    require(hashlib.sha256(png).hexdigest() == PNG_SHA256, 'unexpected donor trapdoor PNG')
    chunks = {}
    offset = 8
    while offset < len(png):
        size, kind = struct.unpack_from('>I4s', png, offset)
        chunks[kind] = chunks.get(kind, b'') + png[offset + 8:offset + 8 + size]
        offset += size + 12
    raw = zlib.decompress(chunks[b'IDAT'])
    require(struct.unpack('>IIBBBBB', chunks[b'IHDR']) == (16, 16, 4, 3, 0, 0, 0)
            and len(raw) == 16 * 9 and not any(raw[::9]), 'unexpected PNG layout')
    colors, alpha = chunks[b'PLTE'], chunks[b'tRNS']
    lut = [(*colors[i:i + 3], (alpha + b'\xff' * 16)[i // 3]) for i in range(0, len(colors), 3)]
    return [[lut[idx] for token in raw[y * 9 + 1:y * 9 + 9] for idx in (token >> 4, token & 15)]
            for y in range(16)]


def sample_closed_upper(image, layout):
    # This witness uses only the unrotated north-facing state and the visible UP face.
    (u0, v0, u1, v1), rotation = layout['bottom'][1]['up']
    require(rotation == 0 and abs(u1 - u0) == abs(v1 - v0) == 16, 'unexpected UP face UV extent/rotation')
    return [image[int(v0 + (v1 - v0) * ((t + 0.5) / 16))]
                 [int(u0 + (u1 - u0) * ((s + 0.5) / 16))]
            for t in range(16) for s in range(16)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in SHA256:
        parser.add_argument('--' + name.replace('_', '-'), required=True, type=Path)
    parser.add_argument('--candidate-jar', type=Path, help='also verify a rebuilt packaged candidate')
    args = parser.parse_args()
    try:
        with ExitStack() as stack:
            jars = {}
            for name, expected in SHA256.items():
                path = getattr(args, name)
                require(sha256(path) == expected, f'{name}: wrong SHA-256 for {path}')
                jars[name] = stack.enter_context(ZipFile(path))
            donor = jars['donor']
            modern, vanilla = jars['donor_client'], jars['forge_client']
            baseline = jars['baseline']
            live = lambda path: unique(donor, path)
            old = lambda path: unique(baseline, path)
            check_links(donor, baseline)
            png = unique(donor, PNG_PATH)
            require(unique(baseline, PNG_PATH) == png, 'R55 did not ship the donor PNG verbatim')
            reference, base = layouts(live, modern), layouts(old, vanilla)
            before = compare(reference, base, 'R55')
            image = texels(png)
            donor_face, baseline_face = (sample_closed_upper(image, models) for models in (reference, base))
            opaque_diff = [(i, a, b) for i, (a, b) in enumerate(zip(donor_face, baseline_face))
                           if a[3] == b[3] == 255 and a[:3] != b[:3]]
            alpha_diff = sum(a[3] != b[3] for a, b in zip(donor_face, baseline_face))
            require((len(before), len(opaque_diff), alpha_diff) == (16, 84, 56),
                    'R55 negative control did not reproduce')
            i, a, b = opaque_diff[0]
            print(f'R55: {len(before)}/18 face layouts differ; closed-bottom UP: '
                  f'{len(opaque_diff) + alpha_diff}/256 RGBA pairs differ '
                  f'({len(opaque_diff)} opaque RGB, {alpha_diff} alpha). '
                  f'Surface {i % 16},{i // 16}: donor {a[:3]}, R55 {b[:3]}.')
            sources = layouts(lambda path: (SOURCE / path).read_bytes(), vanilla, explicit_particle=True)
            changed = compare(reference, sources, 'source')
            require(not changed, f'source UV mismatch: {changed}')
            require(sample_closed_upper(image, sources) == donor_face, 'source UP samples differ')
            print('Source: 18/18 face layouts and 256/256 closed-bottom UP texel samples match.')
            if args.candidate_jar:
                candidate = stack.enter_context(ZipFile(args.candidate_jar))
                check_links(donor, candidate)
                require(unique(candidate, PNG_PATH) == png, 'candidate did not keep the donor PNG bytes')
                for part in PARTS:
                    path = model_path(TEXTURE + '_' + part)
                    require(unique(candidate, path) == (SOURCE / path).read_bytes(), f'{path}: packaging did not use source')
                print(f'Packaged candidate: three unique source models, unchanged 16 variants, item link and PNG; '
                      f'SHA-256 {sha256(args.candidate_jar)}.')
            return 0
    except (ValueError, KeyError, OSError) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
