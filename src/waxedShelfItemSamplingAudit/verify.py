"""Fixed shelf item A/B using cached CPU bakers, not a game launch. Windows, Python 3.11+."""
import argparse
from contextlib import ExitStack
from dataclasses import dataclass
import hashlib
import itertools
import json
import math
import os
from pathlib import Path
import re
import struct
import subprocess
from zipfile import BadZipFile, ZipFile
import zlib

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
MODERN = VALIDATION / 'colony-controller-ui/source-rebuild-26.3'
UPSTREAM = Path('D:/GitHub/ResourcefulBees-26.3')
GRADLE = Path.home() / '.gradle/caches'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
RB = 'assets/resourcefulbees/'
ITEM = 'items/waxed_shelf.json'
OLD_ITEM = 'models/item/waxed_shelf.json'
BODY = 'models/block/waxed_shelf_inventory.json'
SPRITE = 'textures/block/waxed_shelf.png'
TEMPLATE = 'assets/minecraft/models/block/template_shelf_inventory.json'
BLOCK = 'assets/minecraft/models/block/block.json'
ENGINE = 'net/minecraft/client/resources/model/cuboid/FaceBakery.class'
JAVA = {'forge': Path('C:/Program Files/Java/jdk1.8.0_202'), 'modern': Path('D:/java25')}
INPUTS = {
    'r61': (VALIDATION / 'inputs/resourcefulbees-1.12.2-r61-caa22635.jar',
            'caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86'),
    'ffd': (VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar',
            '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'),
    'donor': (MODERN / 'build/libs/resourcefulbees-2.0.1-alpha.1.jar',
              'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'),
    'official26': (MODERN / 'nfrt/artifacts/minecraft_26.3_client.jar',
                   '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d'),
    'patched26': (MODERN / 'build/moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar',
                  'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'),
    'official12': (GRADLE / 'forge_gradle/minecraft_repo/versions/1.12.2/client.jar',
                   '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f'),
    'mapped2859': (GRADLE / f'forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar',
                   '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'),
    'moddev_receipt': (MODERN / 'controller-client-ready.json',
                       '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'),
    'java8': (JAVA['forge'] / 'bin/java.exe',
              'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47'),
    'java25': (JAVA['modern'] / 'bin/java.exe',
               'bf7c8ebce9af267b8871743f172f01f050fa34c3ed60054a7c20d1fb99bb40b0'),
}
OLD_DEPS = (
    'com.google.guava/guava/21.0', 'com.google.code.gson/gson/2.8.0', 'java3d/vecmath/1.5.2',
    'org.apache.logging.log4j/log4j-api/2.15.0', 'org.apache.logging.log4j/log4j-core/2.15.0',
    'net.minecraft/launchwrapper/1.12', 'org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209',
    'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'org.apache.commons/commons-lang3/3.5',
)
# Only library JARs needed by the CPU probes are admitted from the frozen ModDev receipt.
NEW_DEPS = '''authlib-10.0.77 brigadier-1.3.11 commons-lang3-3.20.0 datafixerupper-10.0.21
fastutil-8.5.18 gson-2.14.0 guava-33.6.0-jre joml-1.10.9 jtracy-1.14.38 jtracy-1.14.38-natives-windows
log4j-api-2.26.0 log4j-core-2.26.0 log4j-slf4j2-impl-2.26.0 logging-1.7.12 slf4j-api-2.0.17
netty-buffer-4.2.16.Final netty-codec-base-4.2.16.Final netty-common-4.2.16.Final netty-transport-4.2.16.Final
lwjgl-3.4.3 lwjgl-3.4.3-natives-windows lwjgl-stb-3.4.3 lwjgl-stb-3.4.3-natives-windows
lwjgl-jemalloc-3.4.3 lwjgl-jemalloc-3.4.3-natives-windows'''.split()
PATCH_DEPS = 'neoforge-26.3.0.46-beta-universal loader-12.0.8 mergetool-2.0.7-api'.split()
NORMALS = dict(WEST=(0, -1), EAST=(0, 1), DOWN=(1, -1), UP=(1, 1), NORTH=(2, -1), SOUTH=(2, 1))


def need(ok, message):
    if not ok:
        raise ValueError(message)


def digest(p, algorithm='sha256'):
    with p.open('rb') as f:
        return hashlib.file_digest(f, algorithm).hexdigest()


def hashes(entries):
    return {name: hashlib.sha256(data).hexdigest() for name, data in entries.items()}


def entry(z, name):
    need(z.namelist().count(name) == 1, f'Missing or duplicated {name} in {z.filename}')
    return z.read(name)


def assets(inputs):
    with ExitStack() as stack:
        r61, ffd, donor, official, patched, old = (
            stack.enter_context(ZipFile(inputs[k])) for k in ('r61', 'ffd', 'donor', 'official26', 'patched26', 'official12'))
        new_entries = {n: entry(donor, RB + n) for n in (ITEM, BODY, SPRITE)}
        old_entries = {n: entry(r61, RB + n) for n in (OLD_ITEM, BODY, SPRITE)}
        template_bytes = entry(official, TEMPLATE)
        block_bytes = entry(official, BLOCK)
        need(template_bytes == entry(patched, TEMPLATE) and block_bytes == entry(patched, BLOCK), 'Patched parent assets differ')
        need(new_entries[ITEM] == (UPSTREAM / 'src/generated/resources' / RB / ITEM).read_bytes()
             and new_entries[BODY] == (UPSTREAM / 'src/generated/resources' / RB / BODY).read_bytes()
             and new_entries[SPRITE] == (UPSTREAM / 'src/main/resources' / RB / SPRITE).read_bytes(), 'Fixed upstream tree differs from the source rebuild')
        need(new_entries[SPRITE] == old_entries[SPRITE], 'Shelf PNG differs')
        need(json.loads(new_entries[ITEM]) == {'model': {'type': 'minecraft:model', 'model': 'resourcefulbees:block/waxed_shelf_inventory'}}, 'Wrong donor route')
        need(json.loads(old_entries[OLD_ITEM]) == {'parent': 'resourcefulbees:block/waxed_shelf_inventory'}, 'Wrong Forge inventory route')
        need(not set(ffd.namelist()) & {*(RB + n for n in (ITEM, OLD_ITEM, BODY, SPRITE)), TEMPLATE, BLOCK}
             and BLOCK not in r61.namelist() and TEMPLATE not in donor.namelist() and BLOCK not in donor.namelist(), 'Default pack model/sprite collision')
        need(all(RB + SPRITE + '.mcmeta' not in z.namelist() for z in (ffd, donor, r61)), 'Unexpected animation/texture metadata')
        src, legacy, template = map(json.loads, (new_entries[BODY], old_entries[BODY], template_bytes))
        need(src['parent'] == 'minecraft:block/template_shelf_inventory' and template['parent'] == 'block/block'
             and legacy['parent'] == 'block/block', 'Wrong parent chain')
        need(src['textures'] == legacy['textures'] and src['textures']['all'] == 'resourcefulbees:block/waxed_shelf'
             and 'elements' not in src and 'display' not in src and 'rotation' not in template, 'Unexpected shelf binding')
        need(template['elements'] == legacy['elements'] and len(legacy['elements']) == 3, 'Shelf geometry/face JSON differs')
        nd = json.loads(block_bytes)['display'] | template['display']
        od = json.loads(entry(old, BLOCK))['display'] | legacy['display']
        contexts = ('gui', 'firstperson_righthand', 'thirdperson_righthand')
        need(all(nd[c] == od[c] for c in contexts), 'Item transforms differ')
        rows, labels = [], []
        for box in legacy['elements']:
            need('rotation' not in box, 'Unsupported rotated element')
            for face, data in box['faces'].items():
                need(set(data) <= {'uv', 'texture', 'cullface'} and data['texture'] == '#all' and len(data['uv']) == 4,
                     'Unsupported shelf face')
                rows.append(' '.join(map(str, (face.upper(), *box['from'], *box['to'], *data['uv']))))
                labels.append(box['name'] + '.' + face)
        need(len(rows) == 18, 'Wrong quad input count')
        evidence = {
            'donor': hashes(new_entries), 'forge': hashes(old_entries),
            'modern_parents': hashes({TEMPLATE: template_bytes, BLOCK: block_bytes}),
            'old_parent': hashes({BLOCK: entry(old, BLOCK)}),
            'modern_baker_class': {'official': hashes({ENGINE: entry(official, ENGINE)})[ENGINE],
                                   'patched': hashes({ENGINE: entry(patched, ENGINE)})[ENGINE]},
            'forge_model_registration': hashes({'ClientShelfContent.class': entry(r61,
                'com/teamresourceful/resourcefulbees/shelf/ClientShelfContent.class')}),
        }
        return new_entries[SPRITE], rows, labels, {c: nd[c] for c in contexts}, evidence


def cached_libraries(inputs):
    root = (GRADLE / 'modules-2/files-2.1').resolve(strict=True)

    def single(paths, name, expected=None):
        found = sorted({p.resolve(strict=True) for p in paths})
        need(len(found) == 1, f'Missing or ambiguous cached {name}')
        p = found[0]
        need(p.is_relative_to(root), f'Library outside Gradle cache: {p}')
        if expected is not None:
            need(expected.get(p) == digest(p), f'Wrong audited library SHA-256: {p}')
        else:
            need(p.parent.name.lstrip('0') == digest(p, 'sha1').lstrip('0'), f'Invalid Gradle cache identity: {p}')
        return p

    old = []
    for coord in OLD_DEPS:
        _, artifact, version = coord.split('/')
        name = f'{artifact}-{version}.jar'
        old.append(single((root / coord).glob('*/' + name), name))
    ready = json.loads(inputs['moddev_receipt'].read_bytes())
    paths = tuple(map(Path, ready['classpath'] + ready['module_path']))
    audited = {Path(p): h for p, h in ready['classpath_audit']['jar_sha256'].items()}
    new = [single((p for p in paths if p.name == n + '.jar'), n, audited) for n in NEW_DEPS]
    patch = [single((p for p in paths if p.name == n + '.jar'), n, audited) for n in PATCH_DEPS]
    need(digest(patch[0]) == 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b', 'Wrong NeoForge universal')
    with ZipFile(patch[0]) as neo:
        need(not set(neo.namelist()) & {TEMPLATE, BLOCK, *(RB + n for n in (ITEM, BODY, SPRITE))}, 'NeoForge model/sprite collision')
    return old, new, patch


def job_dir(label):
    need(re.fullmatch(r'[a-z][a-z0-9-]{3,63}', label), 'Use a fresh 4–64 character lower-case label')
    validation = VALIDATION.resolve(strict=True)
    tmp = validation / 'tmp'
    need(tmp.resolve(strict=True) == tmp, f'Refusing redirected validation tmp: {tmp}')
    root = tmp / 'waxed-shelf-item-sampling'
    root.mkdir(exist_ok=True)
    need(root.resolve(strict=True) == root, f'Refusing redirected audit root: {root}')
    out = root / label
    out.mkdir()  # Refuse even an empty prior directory. Never overwrite evidence.
    for name in ('tmp', 'home'):
        (out / name).mkdir()
    return out


def bake(out, key, runtime, dependencies, modern):
    bin_dir = JAVA['modern' if modern else 'forge'] / 'bin'
    main = 'BakeModernShelf' if modern else 'BakeForgeShelf'
    classes = out / (key + '-classes')
    classes.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(out / 'tmp'))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(out / 'home')))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    flags = ['-XX:-UsePerfData', '-Xmx320m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8',
             '-Duser.language=en', f'-Djava.io.tmpdir={out / "tmp"}', f'-Duser.home={out / "home"}',
             f'-Dorg.lwjgl.system.SharedLibraryExtractPath={out / "tmp"}',
             f'-Dlog4j.configurationFile={out / "log4j2.xml"}']
    cp = os.pathsep.join(map(str, (runtime, *dependencies)))

    def run(arguments, stage):
        proc = subprocess.run(arguments, cwd=out, env=env, capture_output=True, timeout=30)
        (out / f'{key}-{stage}.stderr').write_bytes(proc.stderr)
        need(proc.returncode == 0, f'{key} {stage} exit {proc.returncode}; see {out / (key + "-" + stage + ".stderr")}')
        return proc.stdout

    run([str(bin_dir / 'javac.exe'), *('-J' + flag for flag in flags), '-proc:none', '-encoding', 'UTF-8',
         '-cp', cp, '-d', str(classes), str(HERE / f'java/{main}.java')], 'compile')
    optional = ['--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow'] if modern else []
    buf = run([str(bin_dir / 'java.exe'), *flags, *optional, '-cp', str(classes) + os.pathsep + cp, main,
               str(out / 'waxed_shelf.png'), str(out / 'faces.txt')], 'bake')
    (out / f'{key}.txt').write_bytes(buf)
    return buf


@dataclass(frozen=True)
class Quad:
    name: str
    normal: str
    points: tuple

    def rectangle(self):
        dim, side = NORMALS[self.normal]
        a, b = (i for i in range(3) if i != dim)
        unique_planes = {p[dim] for p in self.points}
        x0, x1 = sorted({p[a] for p in self.points})
        y0, y1 = sorted({p[b] for p in self.points})
        corners = {(p[a], p[b]): p[3:] for p in self.points}
        need(len(unique_planes) == 1 and len(corners) == 4, 'Not an axis-aligned shelf quad')
        return self.name, dim, side, unique_planes.pop(), a, b, x0, x1, y0, y1, corners[x0, y0], corners[x1, y0], corners[x0, y1]


def parse(data, labels):
    lines = [line.split() for line in data.decode('ascii').splitlines()]
    need(len(lines) == 32 + len(labels), 'Wrong baker row count')
    tex, quads = [], []
    for y, s in enumerate(lines[:32]):
        need(s[:2] == ['A', str(y)] and len(s) == 34, 'Wrong sprite row')
        tex.append(tuple(int(c, 16) for c in s[2:]))
    need(all(0xff000000 <= c <= 0xffffffff for row in tex for c in row), 'Expected opaque 32×32 shelf sprite')
    for s, name in zip(lines[32:], labels, strict=True):
        need(len(s) == 22 and s[0] == 'Q' and s[1] in NORMALS, 'Wrong quad row')
        p = tuple(map(float, s[2:]))
        need(all(math.isfinite(x) and 0 <= x <= 32 for x in p), 'Out-of-bounds shelf vertex/UV')
        quads.append(Quad(name, s[1], tuple(p[i:i + 5] for i in range(0, 20, 5))))
    return tuple(tex), quads


def rotate(p, axis, turns):
    x, y, z = p
    c, s = math.cos(turns), math.sin(turns)
    return ((x, c*y-s*z, s*y+c*z), (c*x+s*z, y, -s*x+c*z), (c*x-s*y, s*x+c*y, z))[axis]


def ray_sample(origin, direction, rects, texture):
    best, hit = math.inf, None
    for name, dim, side, plane, a, b, x0, x1, y0, y1, uv0, uvx, uvy in rects:
        if direction[dim] * side >= 0:
            continue
        t = (plane - origin[dim]) / direction[dim]
        x, y = origin[a] + t * direction[a], origin[b] + t * direction[b]
        if not (0 < t < best and x0 + 1e-9 < x < x1 - 1e-9 and y0 + 1e-9 < y < y1 - 1e-9):
            continue
        fx, fy = (x - x0) / (x1 - x0), (y - y0) / (y1 - y0)
        u, v = (p + (q - p) * fx + (r - p) * fy for p, q, r in zip(uv0, uvx, uvy, strict=True))
        tx, ty = min(31, max(0, math.floor(u))), min(31, max(0, math.floor(v)))
        best, hit = t, {'face': name, 'uv_texels': [u, v], 'texel': [tx, ty], 'argb': f'{texture[ty][tx]:08x}'}
    return hit


def sample(quads, texture, transform, scale):
    rects = [q.rectangle() for q in quads]
    rotations = tuple(map(math.radians, transform['rotation']))

    def inverse_rotation(vec):
        for axis in range(3):
            vec = rotate(vec, axis, -rotations[axis])  # inverse of Rx Ry Rz acting on column vectors
        return vec

    direction = inverse_rotation((0, 0, -1))
    sizes, shifts = transform['scale'], transform['translation']
    need(len(set(sizes)) == 1 and sizes[0] > 0, 'Expected uniform positive display scale')
    pixels = []
    for y, x in itertools.product(range(16 * scale), repeat=2):
        center = ((x + .5) / scale - 8, 8 - (y + .5) / scale, 32)
        centered = tuple((u - t) / sizes[0] for u, t in zip(center, shifts, strict=True))
        origin = tuple(v + 8 for v in inverse_rotation(centered))
        pixels.append(ray_sample(origin, direction, rects, texture))
    return tuple(pixels)



def color(hit):
    return hit['argb'] if hit else None


def triptych(path, modern, forge, width):
    def rgb(c):
        return bytes.fromhex(c[2:]) if c else b'\x24\x29\x32'

    new, old = tuple(map(color, modern)), tuple(map(color, forge))
    delta = [b'\xf8\x52\x6a' if a != b else b'\x24\x29\x32' for a, b in zip(new, old, strict=True)]
    raw = b''.join(b'\0' + b''.join(map(rgb, new[i:i+width])) + b''.join(map(rgb, old[i:i+width]))
                   + b''.join(delta[i:i+width]) for i in range(0, width * width, width))

    def chunk(name, data):
        return struct.pack('>I', len(data)) + name + data + struct.pack('>I', zlib.crc32(name + data))

    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 3*width, width, 8, 2, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b''))


def compare(out, fresh, legacy, texture, display):
    samples = {}
    # Exact scale-2 GUI crop, plus the held model's transform on a shared orthographic camera.
    for name, key, scale, point, expected in (
            ('gui-2', 'gui', 2, (12, 23), ('ffc18e3c', 'ffbc8138')),
            ('right-hand-ortho-6', 'firstperson_righthand', 6, (39, 36), ('ffbc8138', 'ffb57934'))):
        modern, forge = (sample(q, texture, display[key], scale) for q in (fresh, legacy))
        width = 16 * scale
        x, y = point
        a, b = modern[y*width + x], forge[y*width + x]
        need((color(a), color(b)) == expected and a['face'] == b['face'] and a['texel'] != b['texel'],
             f'Expected a differing visible texel for {name} at {point}')
        need(all(bool(m) == bool(f) for m, f in zip(modern, forge, strict=True)), f'Silhouette changed in {name}')
        count = sum(color(m) != color(f) for m, f in zip(modern, forge, strict=True))
        need(count == (1 if name == 'gui-2' else 24), f'Unexpected difference count in {name}: {count}')
        path = out / f'{name}-A-B-diff.png'
        triptych(path, modern, forge, width)
        samples[name] = {'width': width, 'changed_samples': count, 'witness_xy_from_top_left': point,
                         'modern': a, 'forge': b, 'png_sha256': digest(path)}
    return samples


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--label', required=True, help='fresh label under the validation tmp root')
    args = cli.parse_args()
    try:
        inputs = {k: p.resolve(strict=True) for k, (p, _) in INPUTS.items()}
        for key, (_, expected) in INPUTS.items():
            need(digest(inputs[key]) == expected, f'Input SHA-256 mismatch for {key}: {inputs[key]}')
        sprite, faces, labels, display, entries = assets(inputs)
        old, new, patch = cached_libraries(inputs)
        out = job_dir(args.label)
        (out / 'log4j2.xml').write_text('<Configuration status="ERROR"><Loggers><Root level="OFF"/></Loggers></Configuration>\n',
                                       encoding='ascii')
        (out / 'waxed_shelf.png').write_bytes(sprite)
        (out / 'faces.txt').write_text('\n'.join(faces) + '\n', encoding='ascii', newline='\n')
        official = bake(out, '26.3-official', inputs['official26'], new, True)
        rebuilt = bake(out, '26.3-patched', inputs['patched26'], new + patch, True)
        r61 = bake(out, 'forge-2859', inputs['mapped2859'], old, False)
        need(official.splitlines() == rebuilt.splitlines(), 'Official vs patched shelf CPU bake differs')
        texture, fresh = parse(rebuilt, labels)
        old_texture, legacy = parse(r61, labels)
        need(texture == old_texture, 'Decoded sprite pixels differ')
        need(all(a.normal == b.normal and sorted(p[:3] for p in a.points) == sorted(p[:3] for p in b.points)
                 for a, b in zip(fresh, legacy, strict=True)), 'Baked geometry/normals differ')
        samples = compare(out, fresh, legacy, texture, display)
        report = {'kind': 'cpu_bake_plus_nearest_orthographic_sampling', 'game_launched': False,
                  'inputs': {k: {'path': str(p), 'sha256': INPUTS[k][1]} for k, p in inputs.items()},
                  'asset_entries': entries, 'display': display, 'quads': len(fresh), 'samples': samples,
                  'native_bakes': {p.name: digest(p) for p in sorted(out.glob('*.txt')) if p.name != 'faces.txt'}}
        evidence = out / 'report.json'
        evidence.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        print(f'PASS shelf item CPU A/B: 18 coincident quads, GUI 1 / right-hand ortho 24 differing unlit samples\n{evidence}')
    except (OSError, KeyError, ValueError, BadZipFile, subprocess.SubprocessError) as exc:
        cli.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    main()
