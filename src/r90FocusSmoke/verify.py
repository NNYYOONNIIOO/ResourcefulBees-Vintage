"""Cold-check the R90 focus trace and original PNGs; never touch the runtime slot or launch a client."""
import argparse
from hashlib import file_digest, sha256
import json
from pathlib import Path
import re
import struct
from uuid import UUID
import zlib

PORT = '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
FFD = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
# Fixed LWJGL 2 keycodes, not a transcription of the controller's focus algorithm.
TAB, RETURN, NUMPAD_ENTER, SPACE, ESC, UP, RIGHT, DOWN, E = 15, 28, 156, 57, 1, 200, 205, 208, 18
BOOK = (
    ('b-select', 0, 100), ('b-clipped', -960, 100), ('b-right', RIGHT, 2),
    ('b-enter', RETURN, 2), ('b-numpad', NUMPAD_ENTER, 2), ('b-space', SPACE, 2),
    ('b-upper-boundary', UP, 2), ('b-down', DOWN, 30), ('b-up', UP, 2), ('b-tab', TAB, 30),
    ('b-back-preview', -TAB, 2), ('b-back-result', -TAB, 100), ('b-tab-preview', TAB, 2), ('b-escape', ESC, 2),
)
COLONY = (
    ('c-tab-overview', TAB, 0), ('c-tab-routes', TAB, 1), ('c-tab-couriers', TAB, 2), ('c-open-page', RETURN, 2),
    ('c-tab-up', UP, 2), ('c-selector', DOWN, 13), ('c-selector-up', UP, 0), ('c-overview-up', UP, 0),
    ('c-overview-down', DOWN, 13), ('c-mode', DOWN, 11), ('c-preferred', DOWN, 14), ('c-bottom', DOWN, 14),
    ('c-preferred-up', UP, 11), ('c-mode-up', UP, 13), ('c-mode-again', DOWN, 11), ('c-switch-auto', RETURN, 11),
    ('c-auto-bottom', DOWN, 11), ('c-auto-up', UP, 13), ('c-auto-mode', DOWN, 11), ('c-switch-manual', RETURN, 11),
    ('c-rebind-ready', UP, 13), ('c-rebound-down', DOWN, 11),
)
FRAMES = frozenset(('b-clipped', 'b-right', 'b-down', 'c-open-page', 'c-selector', 'c-preferred', 'c-auto-bottom',
                    'c-rebind-ready'))

# Hooks for the archived R67 transport reused by the workbench runner. Merely importing here never launches.
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': 'rb-r90-focus-srg.jar'}


def switches(profile, nonce):
    need(re.fullmatch(r'[0-9a-f]{32}', nonce), 'expected fresh host nonce')
    return ['-Drb.r90Focus.enabled=true', f'-Drb.r90Focus.run={nonce}', f'-Drb.r90Focus.game={profile}']


def configure(profile, _paths, receipt):
    # Only called by the parent stock launcher after its exclusive lease, not by this verifier.
    nonce = receipt['run']
    switches(profile, nonce)
    with (profile / '.rb-r90-focus').open('xb') as marker:
        marker.write(nonce.encode('ascii') + b'\n')


def need(value, message):
    if not value:
        raise ValueError(message)


def read(path, limit):
    need(path.is_file() and path.resolve(strict=True) == path, f'Missing or redirected evidence: {path.name}')
    with path.open('rb') as stream:
        raw = stream.read(limit + 1)
    need(0 < len(raw) <= limit, f'Empty or oversized evidence: {path.name}')
    return raw


def unique(pairs):
    obj = dict(pairs)
    need(len(pairs) == len(obj), 'Duplicate JSON field')
    return obj


def exact(actual, expected, label):
    # JSON text comparison (sorted keys) distinguishes boolean flags and integral coordinates.
    need(json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True), f'Unexpected {label}: {actual!r}')


def check_png(raw, display):
    need(raw.startswith(b'\x89PNG\r\n\x1a\n'), 'Not a PNG')
    at, data, color = 8, bytearray(), None
    while at + 12 <= len(raw):
        size, kind = struct.unpack_from('>I4s', raw, at)
        end = at + 8 + size
        need(end + 4 <= len(raw), 'Truncated PNG chunk')
        body = raw[at + 8:end]
        need(zlib.crc32(raw[at + 4:end]) == struct.unpack_from('>I', raw, end)[0], 'Bad PNG CRC')
        if at == 8:
            need(kind == b'IHDR' and size == 13, 'Missing PNG header')
            width, height, depth, color, compression, filtering, interlace = struct.unpack('>2I5B', body)
            need([width, height] == display and (depth, compression, filtering, interlace) == (8, 0, 0, 0)
                 and color in (2, 6), 'Wrong framebuffer size or PNG layout')
        elif kind == b'IDAT':
            data.extend(body)
        elif kind == b'IEND':
            need(size == 0 and end + 4 == len(raw) and data, 'Wrong PNG end or missing image data')
            stride = width * (3 if color == 2 else 4) + 1
            inflater = zlib.decompressobj()
            pixels = inflater.decompress(data, stride * height + 1)
            need(inflater.eof and not inflater.unused_data and len(pixels) == stride * height
                 and all(x <= 4 for x in pixels[::stride]), 'Wrong PNG scanlines')
            return
        else:
            need(kind != b'IHDR' and 97 <= kind[0] <= 122, 'Unexpected critical PNG chunk')
        at = end + 4
    raise ValueError('Missing PNG end')


def book_state(focus, sidebar, selected):
    return dict(focus=focus, bee='resourcefulbees:wither_bee' if selected else '', category='BEES', section='OVERVIEW',
                sort='NAME', query='', sort_open=False, entity=selected, row_visible=sidebar == 0, sidebar=sidebar, detail=0)


def colony_state(focus, tab, manual, witness):
    return dict(focus=focus, tab=tab, manual=manual, courier=witness['courier'], location='STORED', picker='none',
                window=witness['window'], detail=0)


def verify(evidence, nonce, probe):
    need(re.fullmatch(r'[0-9a-f]{32}', nonce), 'Invalid expected run nonce')
    need(evidence.parent.name == 'tmp' and evidence.name == 'r90-focus-native-' + nonce
         and evidence.resolve(strict=True) == evidence, 'Use the original nonce-bound evidence under validation tmp')
    trace = read(evidence / 'trace.json', 64 * 1024)
    need(trace.endswith(b'\n'), 'Incomplete trace')
    w = json.loads(trace.decode('utf-8'), object_pairs_hook=unique)
    with probe.open('rb') as stream:
        jar = file_digest(stream, 'sha256').hexdigest()
    for key, expected in dict(schema='rb-r90-focus/v1', input='lwjgl2-gui-queue', run=nonce, status='COMPLETE',
                              transport='integrated-local', forge='14.23.5.2859', java='1.8.0_202', port_sha256=PORT,
                              ffd_sha256=FFD, sidecar_sha256=jar, world='rb112-r90-focus', seed=90112289,
                              detached=True).items():
        exact(w.get(key), expected, key)
    for key in ('owner', 'courier'):
        need(str(UUID(w[key])) == w[key] and UUID(w[key]).int, f'Bad native {key} UUID')
    need(type(w['window']) is int and 1 <= w['window'] <= 100 and type(w['saves']) is int and w['saves'] > 0
         and type(w['discovery']) is int and w['discovery'] > 0, 'Missing native window/save/discovery')
    display = w['display']
    need(display in ([854, 480], [1024, 768]) and all(type(d) is int for d in display), 'Wrong host display')
    exact(w['close'], dict(packets=1, packet_window=w['window'], server_tab=-1, client_closed=True, restored=E), 'close')
    tick = render = 0
    for lane, plan in (('book', BOOK), ('colony', COLONY)):
        rows = w[lane]
        need(isinstance(rows, list) and len(rows) == len(plan), f'Incomplete {lane} lane')
        focus = -1
        for i, ((label, code, target), row) in enumerate(zip(plan, rows)):
            need(row['action'] == label, f'Wrong action order: {label}')
            need(type(row['tick']) is int and row['tick'] > tick and type(row['render_before']) is int
                 and row['render_before'] > render and type(row['world_tick']) is int and row['world_tick'] > 0,
                 'Actions not on successive rendered client ticks')
            tick, render = row['tick'], row['render_before']
            if lane == 'book':
                top = (display[1] // 2 - min(300, display[1] // 2 - 8)) // 2 + 82
                prior = book_state(focus, 80 if 2 <= i <= 11 else 0, i > 0)
                next_ = book_state(target, 80 if 1 <= i <= 10 else 0, True)
                event = ['mouse', 24, top + 8, 0] if i == 0 else ['mouse', 22, top + 12, -960] if i == 1 else None
            else:
                manual = not 16 <= i <= 19
                tab = 0 if i < 4 else 2
                prior = colony_state(focus, tab, manual, w)
                next_ = colony_state(target, 0 if i < 3 else 2, manual, w)
                exact(row['binding'], DOWN if i == len(plan) - 1 else E, label + ' binding')
                exact(row['server_tab'], tab, label + ' server tab')
                event = None
            exact(row['event'], event or ['key', abs(code), code < 0], label + ' event')
            exact(row['before'], prior, label + ' before')
            exact(row['after'], next_, label + ' after')
            focus = target
            need(('frame' in row) == (label in FRAMES), f'Wrong frame association: {label}')
            if label in FRAMES:
                f = row['frame']
                name = label + '.png'
                need(f['file'] == name and type(f['render']) is int and f['render'] == render + 1
                     and len(f['cursor']) == 2 and all(type(x) is int and 0 <= x < 4 for x in f['cursor']),
                     f'Wrong post-render or pointer evidence: {label}')
                raw = read(evidence / name, 4 * 1024 * 1024)
                need(sha256(raw).hexdigest() == f['sha256'], f'Frame SHA-256 mismatch: {name}')
                check_png(raw, display)
    exact(sorted(p.name for p in evidence.glob('*.png')), sorted(n + '.png' for n in FRAMES), 'original PNG set')
    return sha256(trace).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--evidence', required=True, type=Path)
    parser.add_argument('--run', required=True)
    parser.add_argument('--probe', required=True, type=Path, help='original offline-built SRG jar (not the staged copy)')
    args = parser.parse_args()
    try:
        trace_hash = verify(args.evidence.absolute(), args.run, args.probe)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, zlib.error, struct.error) as error:
        parser.exit(1, f'RAW_EVIDENCE_REJECTED: {error}\n')
    print(f'RAW_FRAMES_AND_FOCUS_OK {args.run}: {len(BOOK) + len(COLONY)} steps, {len(FRAMES)} PNGs; trace SHA-256 {trace_hash}')


if __name__ == '__main__':
    main()
