"""Strict, offline receipt checks for the one stock wax decoration GPU scene."""
from hashlib import sha256
import re
from struct import pack
from zipfile import ZipFile
from zlib import compress, crc32

SCHEMA = 'rb112-wax-decoration-gpu-v1'
ARTIFACT = 'rb-waxed-decoration-gpu-probe.jar'
CLASS = 'local/rb112/waxgpu/WaxDecorationGpuProbe.class'
WORLD = 'rb112-wax-gpu'
MARKER = '.rb-wax-gpu'
TRACE = 'wax-gpu-actions.tsv'
RESULT = 'wax-gpu-result.txt'
SPRITE = 'resourcefulbees:block/waxed_trapdoor'
EDGE = 32
FRAME_NAMES = tuple(f'inventory-{stem}.rgb' for stem in ('empty', 'fence', 'cleared'))
FRAME_BYTES = EDGE * EDGE * 3


def need(ok, message):
    if not ok:
        raise ValueError(message)


def verify_sidecar(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        need(len(names) == len(set(names)) and CLASS in names and all(
            n == 'META-INF/MANIFEST.MF' or re.fullmatch(r'local/rb112/waxgpu/\w+(?:\$\w+)*\.class', n) for n in names
        ), 'Not a standalone wax GPU sidecar')
        code = jar.read(CLASS)
        need(code[:8] == bytes.fromhex('cafebabe00000034') and all(name in code for name in (
            SCHEMA.encode(), b'func_175655_b', b'func_110572_b', b'field_78876_b', b'field_187119_C',
            b'GuiScreenEvent$DrawScreenEvent$Post', b'glReadPixels',
        )), 'Missing the Java 8 SRG native action/readback hooks')


def parse_trace(raw, nonce):
    need(bool(re.fullmatch(r'[a-f0-9]{32}', nonce)) and 0 < len(raw) <= 8192
         and raw.endswith(b'\n') and b'\r' not in raw, 'Invalid trace envelope')
    rows = [line.split('\t') for line in raw.decode('utf-8').split('\n')[:-1]]
    need(len(rows) == 8 and rows[0] == [SCHEMA, nonce], 'Wrong run or incomplete trace')
    _, placed, particles, gl, *frames, close = rows
    need(len(placed) == 9 and placed[:5] == ['placed', 'integrated-local', 'survival',
         'resourcefulbees:waxed_trapdoor', 'north_bottom_closed'] and placed[-1] == '0', 'Missing controlled placement')
    need(all(re.fullmatch(r'-?[0-9]{1,8}', x) for x in placed[5:8]), 'Invalid observed block position')
    pos = [int(x) for x in placed[5:8]]
    need(0 < pos[1] < 256, 'Trapdoor source outside the world')
    need(len(particles) == 10 and particles[:6] == ['particles', 'world_destroy', 'client_air', '64', '64', SPRITE]
         and particles[-2:] == ['16', '16'] and all(re.fullmatch(r'[0-9]{1,6}', x) for x in particles[6:8]),
         'Actual native particle/sprite witness missing or wrong')
    need(len(gl) == 4 and gl[0] == 'opengl' and all(s.strip() and len(s) <= 160 and s.isprintable() for s in gl[1:]),
         'No sane live OpenGL identity')
    need(not re.search(r'llvmpipe|softpipe|gdi generic|swiftshader|software|basic render|lavapipe',
                       ' '.join(gl[1:]), re.I), 'Software renderer is not a GPU witness')
    slot = bounds = None
    for label, row in zip(('empty', 'fence', 'cleared'), frames):
        need(len(row) == 11 and row[:2] == ['frame', label] and row[2] in ('9', '17')
             and row[3:5] == (['resourcefulbees:waxed_fence', '1'] if label == 'fence' else ['-', '0'])
             and all(re.fullmatch(r'[0-9]{1,9}', x) for x in row[5:]), 'Unexpected native GUI frame')
        x, y, edge, width, height, framebuffer = map(int, row[5:])
        need(edge == EDGE and x + edge <= width and y + edge <= height and framebuffer > 0,
             'Invalid framebuffer crop')
        if bounds is None:
            slot, bounds = row[2], row[5:]
        need(row[2] == slot and row[5:] == bounds, 'Frames are not the same slot and color buffer')
    need(len(close) == 3 and close[0] == 'close' and close[2] == 'detached'
         and re.fullmatch(r'[1-9][0-9]{0,4}', close[1]), 'No native save/detach witness')
    return {'trapdoor': {'position': pos, 'state': placed[4], 'particles': 64, 'matching': 64, 'sprite': SPRITE,
                         'atlas_xy': [int(x) for x in particles[6:8]]},
            'inventory': {'slot': int(slot), 'crop_gl': [int(x) for x in bounds[:3]],
                          'framebuffer': [int(x) for x in bounds[3:]]},
            'opengl': dict(zip(('vendor', 'renderer', 'version'), gl[1:])), 'world_save_events': int(close[1])}


def inspect_frames(frames):
    empty, icon, cleared = (frames[name] for name in FRAME_NAMES)
    need(all(len(frame) == FRAME_BYTES for frame in (empty, icon, cleared)), 'Invalid GL_RGB frame sizes')
    need(empty == cleared, 'Restored empty slot differs: frame not a controlled GUI crop')
    changed = [i // 3 for i in range(0, FRAME_BYTES, 3) if empty[i:i+3] != icon[i:i+3]]
    need(16 <= len(changed) < EDGE * EDGE, 'No nontrivial fence-only silhouette in the framebuffer')
    colors = {icon[3*i:3*i+3] for i in changed}
    need(len(colors) >= 4, 'Fence-only pixels do not show a textured draw')
    xs, ys = [i % EDGE for i in changed], [i // EDGE for i in changed]
    need(max(xs) - min(xs) >= 6 and max(ys) - min(ys) >= 6, 'Changed pixels do not span an inventory icon')
    return {'changed_pixels': len(changed), 'changed_colors': len(colors), 'restored_identical': True,
            'changed_bbox_gl': [min(xs), min(ys), max(xs), max(ys)],
            'raw_sha256': {name: sha256(frames[name]).hexdigest() for name in FRAME_NAMES}}


def preview_png(frames):
    """Lossless top-down triptych of the raw bottom-up crops, no overlays or enlargement."""
    def chunk(typ, body):
        return pack('>I', len(body)) + typ + body + pack('>I', crc32(typ + body))
    stride = EDGE * 3
    scan = b''.join(b'\0' + b''.join(frames[name][y*stride:(y+1)*stride] for name in FRAME_NAMES)
                    for y in range(EDGE - 1, -1, -1))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', pack('>IIBBBBB', 3*EDGE, EDGE, 8, 2, 0, 0, 0)) + \
        chunk(b'IDAT', compress(scan)) + chunk(b'IEND', b'')
