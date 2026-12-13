"""R94 overlay stock-host hooks and read-only verifier for native same-frame readbacks."""
import argparse
from hashlib import sha256
import json
import math
import os
from pathlib import Path
import re
import runpy
import struct
from uuid import UUID
from zipfile import BadZipFile, ZipFile
import zlib

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
PORTS = {
    'r94': '41baf547a4f660e8f2b446613fb2b4a866daffd662e2edfe949b213674a04f43',
    'r93': '8150924ecf51c6439e1e509cf122b110c8e976a9813f1b6b8eae768dc4cdc251',
}
FFD = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FORGE = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar',
          'probe': 'rb-r94-honey-overlay-srg.jar'}
MAVEN = (VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436'
         / 'farmers-future-delight-1637097-9983436.jar')
INSTALLER = VALIDATION / 'inputs/forge-installer.jar'
HOST = REPO / 'src/r67DataClient/run-release.py'
LAUNCHER = REPO / 'src/smoke/tools/win_private_desktop.py'
PROBE_CLASS = 'local/rb112/r94honeyoverlay/HoneyOverlayProbe'
SCHEMA = 'rb-r94-honey-overlay/v1'
WORLD = 'rb112-r94-honey-overlay'
SEED = 94051222
DISPLAY = [1024, 768]
W, H = 256, 192
CROP = [(DISPLAY[0] - W) // 2, (DISPLAY[1] - H) // 2, W, H]
SIZE = 3 * W * H
ORDINARY, CUSTOM = (f'resourcefulbees:textures/block/honey/{stem}_underwater.png' for stem in ('honey', 'custom_honey'))
ORDINARY_RAW = 'assets/resourcefulbees/block/honey/honey_underwater'
PNG_SHA = {
    ORDINARY: 'aaa7a18debc922e1ca4ad554fbd4f7522a46a53d35903146bdcf3e5d8302afd5',
    CUSTOM: '9a1a4343f09c3b29d5ec588686e7842d16300dad7aa580e93ac17fd3d128d8ba',
}
AIR, WATER = 'minecraft:air', 'minecraft:water'
HONEY, RAINBOW = 'resourcefulbees:honey_fluid_block', 'resourcefulbees:rainbow_honey_fluid_block'
# label, pool column, eye-cell block, tick-eye height within cell, view, expected native asset
CASES = (
    ('dry', 0, AIR, .72, 0, '-'), ('water', 1, WATER, .72, 0, '-'),
    ('ordinary', 2, HONEY, .72, 0, ORDINARY), ('ordinary-rise', 2, HONEY, .95, 0, '-'),
    ('custom', 3, RAINBOW, .72, 0, CUSTOM), ('custom-third', 3, RAINBOW, .72, 1, '-'),
    ('custom-return', 3, RAINBOW, .72, 0, CUSTOM), ('custom-rise', 3, RAINBOW, .95, 0, '-'),
)


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(data):
    return sha256(data).hexdigest()


def file_hash(path):
    with path.open('rb') as stream:
        return sha256_reader(stream)


def sha256_reader(stream):
    result = sha256()
    for block in iter(lambda: stream.read(65536), b''):
        result.update(block)
    return result.hexdigest()


def pin(path, expected):
    require(path.is_file() and file_hash(path) == expected, f'Unexpected SHA-256: {path}')


def nonce_ok(nonce):
    require(isinstance(nonce, str) and re.fullmatch(r'[0-9a-f]{32}', nonce), 'Expected fresh host nonce')


def port_path(release):
    return REPO.parent / f'ResourcefulBees-Vintage-Forge-1.12.2-{release}.jar'


def switches(profile, nonce):
    nonce_ok(nonce)
    return ['-Drb.r94HoneyOverlay.enabled=true', f'-Drb.r94HoneyOverlay.run={nonce}', f'-Drb.r94HoneyOverlay.game={profile}']


def configure(profile, _paths, receipt):
    """Called only by the existing stock launch() after the owner's exclusive lease."""
    nonce = receipt['run']
    nonce_ok(nonce)
    require(profile == VALIDATION / 'run/rb-active-instance/client' and profile.resolve(strict=True) == profile,
            'Not the existing canonical single-slot client')
    require(not any((profile / name).exists() for name in ('saves', 'config', 'resourcepacks')), 'Expected a fresh profile')
    with (profile / '.rb-r94-honey-overlay').open('xb') as marker:
        marker.write((nonce + '\n').encode('ascii'))


def check_probe(probe):
    with ZipFile(probe) as jar:
        names = jar.namelist()
        expected = {PROBE_CLASS + name + '.class' for name in ('', '$1', '$Scene', '$Phase', '$Placement', '$Frame')}
        require(len(names) == len(set(names)) and set(names) == expected | {'META-INF/MANIFEST.MF'},
                'Expected only the isolated probe classes and a manifest')
        require(jar.read('META-INF/MANIFEST.MF') == b'Manifest-Version: 1.0\r\n\r\n', 'Unexpected manifest')
        require(all(jar.read(name).startswith(b'\xca\xfe\xba\xbe\0\0\0\x34') for name in expected), 'Expected Java 8 bytecode')
        code = jar.read(PROBE_CLASS + '.class')
        require(all(token in code for token in (b'func_71410_x', b'func_71371_a', b'RenderHandEvent', b'RenderGameOverlayEvent'))
                and b'glReadPixels' in jar.read(PROBE_CLASS + '$Frame.class'), 'Expected remapped native frame hooks')
        require(not any(b'com/teamresourceful/resourcefulbees/' in jar.read(name) for name in expected),
                'A witness must not call production code directly')
    return file_hash(probe)


def resources(release):
    path = port_path(release)
    pin(path, PORTS[release])
    with ZipFile(path) as jar:
        names = set(jar.namelist())
        require(ORDINARY_RAW not in names, 'Sealed port unexpectedly contains the override-only raw ID')
        images = {key: jar.read('assets/' + key.replace(':', '/', 1)) for key in PNG_SHA}
        require(all(digest(data) == PNG_SHA[key] for key, data in images.items()), 'Sealed overlay assets changed')
    return {key: decode_asset(data) for key, data in images.items()}


def inputs(probe, probe_sha256, release='r94', gradle_home=None):
    """Read-only preflight. Returned values go directly into the existing stock launch()."""
    require(HOST.is_file() and LAUNCHER.is_file(), 'Existing stock launch transport missing')
    resources(release)
    paths = {'installer': INSTALLER, 'port': port_path(release), 'ffd': MAVEN, 'probe': probe.resolve(strict=True)}
    pins = {'installer': FORGE, 'port': PORTS[release], 'ffd': FFD, 'probe': probe_sha256}
    for name, path in paths.items():
        pin(path, pins[name])
    require(check_probe(paths['probe']) == probe_sha256, 'Not the pinned probe')
    cache = (gradle_home or Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')).resolve(strict=True)
    return cache, pins, paths


def paeth(a, b, c):
    p = a + b - c
    x, y, z = abs(p - a), abs(p - b), abs(p - c)
    return a if x <= y and x <= z else b if y <= z else c


def decode_asset(raw):
    """Decode just the two pinned 16x16 RGBA8 / indexed4 PNG forms, without Pillow."""
    require(raw.startswith(b'\x89PNG\r\n\x1a\n') and len(raw) < 8192, 'Unrecognized overlay PNG')
    chunks, i = {}, 8
    while i < len(raw):
        size, tag = struct.unpack_from('>I4s', raw, i)
        data = raw[i + 8:i + 8 + size]
        require(i + 12 + size <= len(raw) and zlib.crc32(tag + data) == struct.unpack_from('>I', raw, i + 8 + size)[0], 'Broken PNG chunk')
        chunks.setdefault(tag, []).append(data)
        i += size + 12
    width, height, bits, mode, *rest = struct.unpack('>IIBBBBB', chunks[b'IHDR'][0])
    require((width, height) == (16, 16) and rest == [0, 0, 0] and (bits, mode) in ((8, 6), (4, 3)), 'Wrong sealed texture form')
    bpp, stride = (4, 64) if mode == 6 else (1, 8)
    scan = zlib.decompress(b''.join(chunks[b'IDAT']))
    require(len(scan) == (stride + 1) * height, 'Wrong sealed PNG row length')
    prev, rgba = [0] * stride, []
    for y in range(height):
        row = list(scan[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        filt = scan[y * (stride + 1)]
        require(0 <= filt <= 4, 'Unknown PNG filter')
        for x, top in enumerate(prev):
            left, diag = (row[x - bpp], prev[x - bpp]) if x >= bpp else (0, 0)
            predictor = (0, left, top, (left + top) // 2, paeth(left, top, diag))[filt]
            row[x] = (row[x] + predictor) & 255
        if mode == 6:
            rgba.extend(tuple(row[i:i + 4]) for i in range(0, stride, 4))
        else:
            palette, alpha = chunks[b'PLTE'][0], chunks[b'tRNS'][0]
            for byte in row:
                for idx in (byte >> 4, byte & 15):
                    rgba.append((*palette[3 * idx:3 * idx + 3], alpha[idx] if idx < len(alpha) else 255))
        prev = row
    require(len(rgba) == 256 and all(len(color) == 4 for color in rgba), 'Bad pixel data')
    return rgba


def pixel_indices(px, py):
    # Native hand projection over the z=-.5 quad; actual texture is nearest, repeat, yaw=pitch=0.
    # glReadPixels rows run from bottom to top. Exclude near-boundary samples to tolerate driver rounding.
    def index(center, display, scale):
        texel = 16 * (2 - (2 * center / display - 1) / scale)
        base = math.floor(texel)
        return base % 16 if .04 < texel - base < .96 else None

    xs = [index(CROP[0] + x + .5, DISPLAY[0], px) for x in range(W)]
    ys = [index(CROP[1] + y + .5, DISPLAY[1], py) for y in range(H)]
    for y, ty in enumerate(ys):
        if ty is None:
            continue
        for x, tx in enumerate(xs):
            if tx is not None:
                yield (y * W + x) * 3, ty * 16 + tx


def pixels(row, before, after, images):
    label, asset = row['case'], row['texture']
    require(len(before) == len(after) == SIZE, f'{label}: unexpected RGB byte count')
    require(len({before[i:i + 3] for i in range(0, SIZE, 3)}) > 1, f'{label}: flat or unreadable world color buffer')
    changed = sum(before[i:i + 3] != after[i:i + 3] for i in range(0, SIZE, 3))
    if asset == '-':
        if label == 'water':
            require(changed >= W * H // 4, 'Native water control had no visible quad')
        else:
            require(changed == 0, f'{label}: overlay-free bracket changed {changed} pixels')
        return {'changed': changed}
    require(changed >= W * H // 20, f'{label}: no substantial overlay difference')
    wrong = CUSTOM if asset == ORDINARY else ORDINARY
    light = row['light'] / 255
    count, wanted_error, wrong_error, zero_error = 0, 0., 0., 0.
    # The stock SimpleTexture upload does not alter these channels (offline Java 8 compared).
    for i, texel in pixel_indices(row['projection_x'], row['projection_y']):
        wanted, other = images[asset][texel], images[wrong][texel]
        a, b = wanted[3] * 25 / (255 * 255), other[3] * 25 / (255 * 255)
        for c in range(3):
            src, dst = before[i + c], after[i + c]
            wanted_error += (dst - (src * (1 - a) + wanted[c] * light * a)) ** 2
            wrong_error += (dst - (src * (1 - b) + other[c] * light * b)) ** 2
            zero_error += (dst - src) ** 2
        count += 1
    require(count >= W * H // 2, f'{label}: too few unambiguous texture samples')
    rmse, wrong_rmse, zero_rmse = (math.sqrt(n / (3 * count)) for n in (wanted_error, wrong_error, zero_error))
    require(rmse <= 2.0 and rmse + .75 < min(wrong_rmse, zero_rmse),
            f'{label}: wrong/weak native blend (observed {rmse:.3f}; other asset {wrong_rmse:.3f}; no overlay {zero_rmse:.3f})')
    return {'changed': changed, 'samples': count, 'asset_rmse': round(rmse, 4),
            'other_rmse': round(wrong_rmse, 4), 'no_overlay_rmse': round(zero_rmse, 4)}


def checked_read(path, limit):
    require(path.is_file() and path.resolve(strict=True) == path, f'Missing or redirected evidence: {path}')
    with path.open('rb') as stream:
        raw = stream.read(limit + 1)
    require(0 < len(raw) <= limit, f'Empty or oversized evidence: {path.name}')
    return raw


def parse(raw):
    def unique(pairs):
        result = dict(pairs)
        require(len(result) == len(pairs), 'Duplicate witness key')
        return result

    def nonfinite(value):
        raise ValueError(f'Invalid number: {value}')

    require(raw.endswith(b'\n'), 'Incomplete trace')
    return json.loads(raw, object_pairs_hook=unique, parse_constant=nonfinite)


def exact(value, expected, key):
    require(type(value) is type(expected) and value == expected, f'Wrong {key}: {value!r}')


def integer(n, lo, hi, key):
    require(type(n) is int and lo <= n <= hi, f'Bad {key}: {n!r}')
    return n


def number(n, lo, hi, key):
    require(type(n) in (int, float) and lo <= n <= hi, f'Bad {key}: {n!r}')


def validate(trace, nonce, release, probe_sha256, images, frame_file):
    for key, value in dict(schema=SCHEMA, run=nonce, status='COMPLETE', detached=True, forge='14.23.5.2859', java='1.8.0_202',
                           port_sha256=PORTS[release], ffd_sha256=FFD, probe_sha256=probe_sha256, world=WORLD, seed=SEED,
                           transport='integrated-local', ordinary_raw_absent=True, ordinary_png_sha256=PNG_SHA[ORDINARY],
                           custom_png_sha256=PNG_SHA[CUSTOM]).items():
        exact(trace[key], value, key)
    require('failure' not in trace and str(UUID(trace['owner'])) == trace['owner'] and UUID(trace['owner']).int != 0, 'No native owner')
    integer(trace['saves'], 1, 32, 'save witnesses')
    for key in ('gl_vendor', 'gl_renderer', 'gl_version'):
        require(isinstance(trace[key], str) and 0 < len(trace[key].strip()) <= 256, f'Missing {key}')
    require(not any(token in trace['gl_renderer'].lower() for token in ('gdi generic', 'llvmpipe', 'softpipe', 'swiftshader', 'software')),
            'Known software renderer is not GPU acceptance')
    require(type(trace['frames']) is list and len(trace['frames']) == 2 * len(CASES), 'Expected 16 complete frame pairs')
    prior_frame = prior_client = prior_server = -1
    base = fbo = None
    counts, preview = {}, []
    for index, row in enumerate(trace['frames']):
        case, column, block, eye, view, asset = CASES[index // 2]
        ordinal = index % 2
        for key, value in dict(case=case, ordinal=ordinal, block=block, view=view, texture=asset, display=DISPLAY, crop=CROP,
                               vanilla_overlays=['WATER'] if case == 'water' else [], hud_post=True).items():
            exact(row[key], value, key)
        frame = integer(row['frame'], prior_frame + 1, 1000000, 'render frame')
        client_tick = integer(row['client_tick'], prior_client if ordinal else prior_client + 1, 1000000, 'client tick')
        server_tick = integer(row['server_tick'], prior_server if ordinal else prior_server + 1, 1000000, 'server placement tick')
        if ordinal:
            require(frame == prior_frame + 1 and server_tick == prior_server, f'{case}: unpaired consecutiveness or server pose')
        prior_frame, prior_client, prior_server = frame, client_tick, server_tick
        exact(row['source_meta'], 0, 'source metadata')
        exact(row['above'], AIR, 'exposed source top')
        exact(row['below'], block, 'lower column state')
        x, y, z = row['cell']
        for n in (x, y, z):
            integer(n, -30000000, 30000000, 'cell coordinate')
        if base is None:
            base, fbo = (x, y, z), integer(row['fbo'], 1, 100000, 'bound FBO')
            require(x % 16 == 2 and y == 64 and z % 16 == 7, 'Unexpected pool origin')
        require((x, y, z) == (base[0] + 4 * column, base[1], base[2]) and row['fbo'] == fbo, f'{case}: wrong pool/FBO')
        number(row['eye'], eye - .015, eye + .015, 'client tick eye')
        number(row['server_eye'], eye - .001, eye + .001, 'integrated tick eye')
        number(row['feet'], row['eye'] - 1.63, row['eye'] - 1.61, 'feet below the source surface')
        integer(row['light'], 64, 255, 'light level')
        for axis in ('x', 'y'):
            number(row['projection_' + axis], .4, 5., 'native perspective')
        require(abs(row['projection_y'] / row['projection_x'] - 4 / 3) < .002, 'Bad projection aspect ratio')
        for seam in ('before', 'after'):
            unit, bind = row['texture_state_' + seam]
            integer(unit, 33984, 33984, 'stock default texture unit')
            integer(bind, 0, 1000000, 'bound texture')
        require(case == 'water' or row['texture_state_before'] == row['texture_state_after'], f'{case}: leaked active-unit binding')
        stem = case + '-' + str(ordinal)
        before, after = (frame_file(stem + '-' + seam + '.rgb') for seam in ('before', 'after'))
        require(digest(before) == row['before_sha256'] and digest(after) == row['after_sha256'], f'{stem}: RGB SHA-256 mismatch')
        counts[stem] = pixels(row, before, after, images)
        if not ordinal:
            preview.append((before, after))
    return counts, preview


def sheet_png(preview):
    """One pair per case, in trace order; flip row order only, no resampling."""
    raw = bytearray()
    for before, after in preview:
        for y in range(H - 1, -1, -1):
            at = y * W * 3
            raw += b'\0' + before[at:at + W * 3] + after[at:at + W * 3]

    def chunk(tag, body):
        return struct.pack('>I', len(body)) + tag + body + struct.pack('>I', zlib.crc32(tag + body))

    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 2 * W, H * len(preview), 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--probe', type=Path, required=True)
    cli.add_argument('--probe-sha256', required=True, help='independently frozen build digest')
    cli.add_argument('--release', choices=PORTS, default='r94')
    cli.add_argument('--check-only', action='store_true')
    cli.add_argument('--run', help='fresh nonce from the stock launch owner')
    cli.add_argument('--evidence', type=Path, help='original live tmp path or its external receipt copy')
    cli.add_argument('--sheet', action='store_true', help='write new contact.png only in the verified evidence directory')
    args = cli.parse_args()
    try:
        if args.check_only:
            require(not (args.run or args.evidence or args.sheet), '--check-only does not take evidence arguments')
            _, pins, _ = inputs(args.probe, args.probe_sha256, args.release)
            print(json.dumps({'status': 'INPUTS_OK_NOT_GPU', 'release': args.release, 'sha256': pins}, indent=2))
            return
        nonce_ok(args.run)
        name = 'r94-honey-overlay-live-' + args.run
        original = VALIDATION / 'tmp' / name
        evidence = (args.evidence or original).absolute()
        require(evidence.name == name and evidence == evidence.resolve(strict=True)
                and (evidence == original or evidence.is_relative_to(VALIDATION / 'receipts')), 'Unexpected evidence directory')
        require(check_probe(args.probe) == args.probe_sha256, 'Probe differs from the frozen build')
        trace = parse(checked_read(evidence / 'trace.json', 65536))
        counts, preview = validate(trace, args.run, args.release, args.probe_sha256, resources(args.release),
                                   lambda name: checked_read(evidence / name, SIZE))
        if args.sheet:
            with (evidence / 'contact.png').open('xb') as out:
                out.write(sheet_png(preview))
        print(json.dumps({'status': 'BRACKETED_GPU_PIXELS_OK', 'gpu': trace['gl_renderer'], 'pixels': counts}, indent=2))
    except (ValueError, OSError, KeyError, TypeError, BadZipFile, struct.error, zlib.error) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
