"""Evidence gate for the single west-face Beecon GPU fixture (no slot operations)."""
from hashlib import sha256
import json
from pathlib import Path
import re
import struct
import zlib

PROTOCOL = 'rb112-beecon-gpu/v1'
ARCHIVES = {
    'r54': ('resourcefulbees-1.12.2-r54-6d7e8c9e.jar', '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'),
    'r55': ('resourcefulbees-1.12.2-r55-eebd8ae0.jar', 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'),
}
PROBE = 'rb-beecon-gpu-west-probe.jar'
PROBE_SHA = '155ba193adce0077aec6e492c669e50fd260cc51963288dd8ee7ad839a15fe8a'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
JAVA_SHA = 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47'
JAVA_VERSION = 'java version "1.8.0_202"'
PHASE = {
    'atlas-phase00.rgba': 'ad57b798ba6d4433414c4cc3ea80617048312aee8e45a642d93e0bc6b72e311a',
    'atlas-phase16.rgba': 'e81e9f95f83552cfbe3f9a7bfa65ef4a94b70a88c9e2f836c1ebc05005897ee4',
}
EVIDENCE = ('witness.json', 'west.rgb', *PHASE)
EDGE = 160
MATTE = bytes((32, 48, 64))
MARKER = (43, 68)  # GL framebuffer coordinates, origin at lower left
TEXEL = {'r54': (12, 13), 'r55': (3, 13)}
FIXTURE = {'protocol': PROTOCOL, 'projection': 'west:+z-right:y-up:ortho-v1', 'edge': EDGE,
           'integrated_remote': True, 'block': 'resourcefulbees:ender_beecon', 'metadata': 3,
           'server_mb': 32000, 'client_mb': 32000, 'capacity_mb': 64000, 'fluid': 'resourcefulbees_honey',
           'renderer': 'com.teamresourceful.resourcefulbees.client.RenderBeecon',
           'sprite': 'resourcefulbees:block/honey/honey_still', 'frame_count': 32,
           'binding_before': 0, 'mag_filter': 9728, 'max_level': 0}


def require(ok, detail):
    if not ok:
        raise ValueError(detail)


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def release_pins(mode):
    return {'port': ARCHIVES[mode][1], 'probe': PROBE_SHA, 'ffd': FFD_SHA,
            'installer': FORGE_SHA, 'java': JAVA_SHA}


def verify_release_inputs(mode, pins, java_version):
    require(pins == release_pins(mode), 'Invalid pinned runtime inputs')
    require(java_version == JAVA_VERSION, 'Expected stock Java 8u202')


def child_exit(text, status):
    layout = re.findall(r'^Input desktop: (.+); private child desktop: (.+)$', text, re.M)
    pid = re.findall(r'^Private child PID: ([1-9]\d*)$', text, re.M)
    exits = re.findall(r'^Private child exit: (\d+)$', text, re.M)
    if len(layout) != 1 or len(pid) != 1 or len(exits) != 1 or status is None:
        return False
    input_name, private = layout[0]
    return int(exits[0]) != 259 and int(exits[0]) == (status & 0xffffffff) and (
        input_name.casefold() != private.rsplit('\\', 1)[-1].casefold())


def expected(atlas, mode):
    x, y = TEXEL[mode]
    offset = 4 * (y * 16 + x)
    r, g, b, a = atlas[offset:offset + 4]
    rgb = bytes((s * a + d * (255 - a) + 127) // 255 for s, d in zip((r, g, b), MATTE))
    return [r, g, b, a], rgb


def geometry(rgb):
    require(len(rgb) == EDGE * EDGE * 3, 'Wrong raw RGB payload size')
    seen = set()
    for at in range(0, len(rgb), 3):
        if rgb[at:at + 3] != MATTE:
            y, x = divmod(at // 3, EDGE)
            seen.add((x, y))
    # Projection of the unchanged .00625 .. .99375 side, .00625 .. .5 vertically.
    require(seen == {(x, y) for y in range(49, 112) for x in range(17, 143)},
            f'Unexpected west silhouette: {len(seen)} pixels (expected 7938)')
    return seen


def inspect(directory, run_id, mode):
    proof = json.loads((directory / 'witness.json').read_bytes())
    require(re.fullmatch('[a-f0-9]{32}', run_id) and proof.get('run_id') == run_id, 'Wrong runtime nonce')
    for key, value in FIXTURE.items():
        require(type(proof.get(key)) is type(value) and proof[key] == value, f'Wrong fixture field {key}: {proof.get(key)}')
    require(len(proof['pos']) == 3 and all(type(k) is int for k in proof['pos']), 'Missing real tile position')
    require(type(proof['atlas_id']) is int and proof['binding_after'] == proof['atlas_id'] > 0,
            'No binding change to the registered block atlas during the actual TESR draw')
    for origin, size in (('sprite_x', 'atlas_width'), ('sprite_y', 'atlas_height')):
        require(type(proof[size]) is int and 0 <= proof[origin] <= proof[size] - 16 <= 16384 - 16,
                'Invalid uploaded sprite rectangle')
    require(type(proof['phase16_tick']) is int and 0 < proof['phase16_tick'] < proof['phase0_tick']
            and proof['atlas_reads'] >= 2, 'No distinct native animation progression')
    gpu = ' '.join(proof[k] for k in ('gl_vendor', 'gl_renderer', 'gl_version')).lower()
    require(all(proof[k] for k in ('gl_vendor', 'gl_renderer', 'gl_version'))
            and any(v in gpu for v in ('nvidia', 'amd', 'ati technologies', 'intel', 'radeon'))
            and not any(v in gpu for v in ('llvmpipe', 'softpipe', 'swiftshader', 'software', 'gdi generic', 'basic render')),
            'No attributable hardware GL renderer on the private desktop')
    phases = {name: (directory / name).read_bytes() for name in PHASE}
    for name, raw in phases.items():
        require(len(raw) == 1024 and sha256(raw).hexdigest() == PHASE[name], f'Wrong uploaded phase bytes: {name}')
    rgb = (directory / 'west.rgb').read_bytes()
    coverage = geometry(rgb)
    source, predicted = expected(phases['atlas-phase00.rgba'], mode)
    _, opposite = expected(phases['atlas-phase00.rgba'], 'r55' if mode == 'r54' else 'r54')
    x, y = MARKER
    offset = 3 * (y * EDGE + x)
    observed = rgb[offset:offset + 3]
    near = lambda a, b: all(abs(i - j) <= 2 for i, j in zip(a, b))
    require((x, y) in coverage and near(observed, predicted) and not near(observed, opposite),
            f'Wrong west marker: raw {list(observed)}, {mode} predicted {list(predicted)}, opposite {list(opposite)}')
    return {'face': 'west', 'coverage': len(coverage), 'pixel_gl_xy': list(MARKER), 'texel_xy': list(TEXEL[mode]),
            'source_rgba': source, 'expected_blend_rgb': list(predicted), 'observed_framebuffer_rgb': list(observed)}


def write_png(path, rgb):
    # Same RGB, lossless; only reverse the scanline order for PNG's top-left origin.
    def chunk(name, data):
        return struct.pack('>I', len(data)) + name + data + struct.pack('>I', zlib.crc32(name + data))
    stride = 3 * EDGE
    rows = b''.join(b'\0' + rgb[y * stride:(y + 1) * stride] for y in reversed(range(EDGE)))
    data = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', EDGE, EDGE, 8, 2, 0, 0, 0))
    with path.open('xb') as out:
        out.write(data + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))


def verify_receipt(directory, mode):
    record = json.loads((directory / 'receipt.json').read_bytes())
    require(record['protocol'] == PROTOCOL and record['mode'] == mode and record['passed'] is True
            and record['saved_world'] is True and record['child_exit_confirmed'] is True and record['exit_code'] == 0,
            f'Not a passing actual {mode} private run')
    verify_release_inputs(mode, record['sha256'], record.get('java_version'))
    require(set(record['evidence_sha256']) == {*EVIDENCE, 'client.log', 'desktop.txt', 'west.png'}, 'Missing evidence hashes')
    for name, expected_hash in record['evidence_sha256'].items():
        require(digest(directory / name) == expected_hash, f'Altered evidence: {name}')
    require(child_exit((directory / 'desktop.txt').read_text(encoding='utf-8'), record['exit_code']), 'Invalid desktop exit witness')
    log = (directory / 'client.log').read_text(encoding='utf-8', errors='replace')
    require(log.count('RB_BEEcon_GPU OBSERVED ' + record['run_id']) == 1 and 'RB_BEEcon_GPU FAILED' not in log,
            'Missing matching client completion token')
    stats = inspect(directory, record['run_id'], mode)
    require(stats == record['marker'], 'Archived marker was not measured from the shipped evidence')
    return record, json.loads((directory / 'witness.json').read_bytes())


def compare(old, new):
    a, a_proof = verify_receipt(old, 'r54')
    b, b_proof = verify_receipt(new, 'r55')
    require(a['run_id'] != b['run_id'] and all(a_proof[field] == b_proof[field]
            for field in ('gl_vendor', 'gl_renderer', 'gl_version')), 'Different GPU setup or same runtime identity')
    before, after = ((path / 'west.rgb').read_bytes() for path in (old, new))
    diff = sum(before[i:i + 3] != after[i:i + 3] for i in range(0, len(before), 3))
    require(0 < diff <= a['marker']['coverage'], 'No isolated change in the production framebuffer')
    return {'protocol': PROTOCOL, 'gpu': a_proof['gl_renderer'], 'r54': a['marker'], 'r55': b['marker'],
            'changed_rgb_pixels': diff, 'identical_west_silhouette': True,
            'receipt_sha256': {mode: digest(path / 'receipt.json') for mode, path in (('r54', old), ('r55', new))}}


def main():
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--r54', type=Path, required=True)
    parser.add_argument('--r55', type=Path, required=True)
    args = parser.parse_args()
    try:
        print('PASS BEEcon GPU WEST A/B ' + json.dumps(compare(args.r54, args.r55), sort_keys=True))
    except (OSError, ValueError, KeyError, TypeError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
