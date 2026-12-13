"""Strict offline checks for the live client actions and raw, bottom-up RGB frames."""
import re
from hashlib import sha256
from zipfile import ZipFile

ARTIFACT = 'rb-wax-sign-scope-probe.jar'
PACKAGE = 'local/rb112/waxsignscope/'
RENDERER = 'com.teamresourceful.resourcefulbees.client.RenderWaxedHangingSign'
FFD_ITEM = 'farmers_future_delight:spyglass'
MARKER = '.rb-wax-sign-scope'
WORLD = 'RBWaxSignScope'
SCHEMA = 'rb-wax-sign-scope-v1'
RECEIPT_LIMIT = 64 * 1024
EDGE = 256
FRAME_BYTES = EDGE * EDGE * 3
BG = bytes.fromhex('112233')
PALETTE = {'front': ('ff0000', '660000'), 'back': ('00ffff', '006666')}
STEPS = ('idle', 'use', 'release')
FRAMES = tuple(f'{face}-{step}.rgb' for face in PALETTE for step in STEPS)
EVIDENCE = {'actions.tsv': 8192, 'result.txt': 4096, **dict.fromkeys(FRAMES, FRAME_BYTES)}
R59_NAME = 'resourcefulbees-1.12.2-r59-965dcd5c.jar'
R59_SHA = '965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2'
R59_RENDERER = 'eac09dcd748d4a9400e155c8ac314cc15e7db225ecf6bb6126397443062245fe'


def need(ok, detail):
    if not ok:
        raise ValueError(detail)


def verify_sidecar(path):
    with ZipFile(path) as jar:
        entries = jar.namelist()
        required = {f'{PACKAGE}{cls}.class' for cls in ('WaxSignScopeProbe', 'FaceFramebuffer')}
        need(len(entries) == len(set(entries)) and required <= set(entries)
             and all(n == 'META-INF/MANIFEST.MF' or n.startswith(PACKAGE) and n.endswith('.class') for n in entries),
             'Not the separate scoped sign sidecar')
        probe = jar.read(PACKAGE + 'WaxSignScopeProbe.class')
        need(all(token in probe for token in (b'func_71371_a', b'func_187101_a', b'func_78766_c', SCHEMA.encode())),
             'Expected SRG (native use/release) linker symbols in the sidecar')


def check_port(path, mode):
    entry = RENDERER.replace('.', '/') + '.class'
    with ZipFile(path) as jar:
        need(jar.namelist().count(entry) == 1 and not any(n.startswith(PACKAGE) for n in jar.namelist()),
             'Not a separate production release with the stock sign TESR')
        renderer = jar.read(entry)
    digest = sha256(renderer).hexdigest()
    if mode == 'baseline':
        need(digest == R59_RENDERER, 'Not the sealed R59 renderer')
    else:
        need(all(t in renderer for t in (b'isFirstPersonScoping', b'field_74320_O', b'func_184587_cr', b'func_184607_cu',
                                         b'FFDItems', b'SPYGLASS', b'SignTextRendering')), 'Not the patched SRG renderer')
    return digest


def parse_trace(raw, run_id):
    need(re.fullmatch(r'[a-f0-9]{32}', run_id) and len(raw) <= EVIDENCE['actions.tsv']
         and raw.endswith(b'\n') and b'\r' not in raw, 'Wrong trace envelope')
    rows = iter([line.split('\t') for line in raw.decode('utf-8').split('\n')[:-1]])
    need(next(rows, []) == [SCHEMA, run_id], 'Wrong trace schema/nonce')
    sign = next(rows, [])
    need(len(sign) == 10 and sign[:1] == ['sign'] and sign[4:] ==
         ['resourcefulbees:waxed_wall_hanging_sign', 'north', 'FRONT', 'ff0000', 'BACK', '00ffff'], 'Wrong sign or palette')
    x, y, z = map(int, sign[1:4])
    gl = next(rows, [])
    need(len(gl) == 4 and gl[0] == 'gl' and all(v.strip() and v.isprintable() for v in gl[1:]), 'Missing GPU identity')
    need(not re.search(r'llvmpipe|softpipe|gdi generic|swiftshader|software rasterizer|microsoft basic render',
                       ' '.join(gl[1:]), re.IGNORECASE), 'Software rendering is not accepted as stock GPU evidence')
    need(next(rows, []) == ['tesr', RENDERER, FFD_ITEM], 'Wrong live TESR or FFD item')
    samples, last = {}, -1
    for face, offset_z, yaw in (('front', -24, 0.0), ('back', 24, -180.0)):
        for step in STEPS:
            file = f'{face}-{step}.rgb'
            frame = next(rows, [])
            need(len(frame) == 15 and frame[:4] == ['frame', face, step, file], f'Missing or swapped frame: {file}')
            tick = int(frame[4])
            need(0 < tick < 100_000 and tick > last, f'Noncausal server sample: {file}')
            last = tick
            use = step == 'use'
            a, b = map(int, frame[6:8])
            need(frame[5] == ('main' if use else 'inactive') and (0 < a <= 1200 and 0 < b <= 1200 if use else a == b == 0),
                 f'Native handshake missing on client or integrated server: {file}')
            cx, cy, cz, angle, pitch, d2 = map(float, frame[8:14])
            need(abs(cx - (x + .5)) < .02 and abs(cy - (y - 1)) < .02 and abs(cz - (z + .5 + offset_z)) < .02
                 and abs((angle - yaw + 180) % 360 - 180) < .1 and abs(pitch - .3) < .1 and 576 < d2 < 581
                 and abs(d2 - ((cx - (x + .5))**2 + (cy - (y + .5))**2 + (cz - (z + .5))**2)) < 1e-8,
                 f'Not the matching real first-person camera at 24 blocks: {file}')
            need(frame[14] in ('rgb', 'unavailable'), f'Unrecognized GPU observation: {file}')
            if step != 'release':
                method, result = ('processRightClick', 'SUCCESS') if not use else ('onStoppedUsingItem', 'inactive')
                need(next(rows, []) == ['action', face, method, str(tick), result], f'Missing real controller transition after {file}')
            samples[file] = dict(server_tick=tick, client_use_ticks=a, server_use_ticks=b,
                                 camera=[cx, cy, cz, angle, pitch], distance_sq=d2, capture=frame[14])
    close = next(rows, [])
    need(len(close) == 3 and close[0] == 'close' and int(close[1]) > 0 and close[2] == 'detached'
         and next(rows, None) is None, 'Missing orderly save/detach or unexpected trace rows')
    return dict(sign=[x, y, z], gl=dict(zip(('vendor', 'renderer', 'version'), gl[1:])), frames=samples, saves=int(close[1]))


def check_rgb(frames, mode):
    """Opaque RGBA8 fixture: all body pixels stay identical; only outline replaces background."""
    result = {}
    for face, (base, shade) in PALETTE.items():
        idle, active, released = (frames[f'{face}-{step}.rgb'] for step in STEPS)
        need(all(len(frame) == FRAME_BYTES for frame in (idle, active, released)), f'{face}: invalid RGB size')
        need(idle == released, f'{face}: not reversible after native release')
        body, outline = bytes.fromhex(base), bytes.fromhex(shade)
        body_count, changed = 0, set()
        for i in range(0, FRAME_BYTES, 3):
            before, during = idle[i:i + 3], active[i:i + 3]
            need(before in (BG, body), f'{face}: idle palette/background or other face contaminated')
            if before == body:
                body_count += 1
                need(during == body, f'{face}: scope changed body instead of adding outline')
            elif during != BG:
                need(during == outline, f'{face}: incorrect {shade} edge color or side contamination')
                changed.add(i // 3)
        need(body_count >= 64, f'{face}: missing meaningful {base} glyph body')
        if mode == 'baseline':
            need(not changed, f'{face}: R59 negative unexpectedly drew a scoped outline')
        else:
            need(len(changed) >= 64, f'{face}: no substantial {shade} scoped outline')
            # Eight draws at +/-1 font unit; projection yields <6 pixels per unit. Edge pixels
            # should adjoin the union of glyphs, not a second independent stamp elsewhere.
            for pix in changed:
                y, x = divmod(pix, EDGE)
                near = False
                for ny in range(max(0, y - 6), min(EDGE, y + 7)):
                    left = (ny * EDGE + max(0, x - 6)) * 3
                    right = (ny * EDGE + min(EDGE, x + 7)) * 3
                    if any(idle[j:j + 3] == body for j in range(left, right, 3)):
                        near = True
                        break
                need(near, f'{face}: dark pixels disconnected from the glyph body')
        result[face] = dict(body_rgb=base, outline_rgb=shade, body_pixels=body_count,
                            scoped_outline_pixels=len(changed), idle_equals_released=True)
    return result


def verify_frames(actions, artifacts, mode):
    unavailable = [name for name in FRAMES if actions['frames'][name]['capture'] != 'rgb' or name not in artifacts]
    need(not unavailable, 'Native use/release retained; unverified GPU frame(s): ' + ', '.join(unavailable))
    return check_rgb(artifacts, mode)


def recheck_receipt(receipt, artifacts, mode, pins, renderer):
    """Recompute the witness from archived bytes, not the counters stored in the receipt."""
    need(isinstance(receipt, dict) and all(receipt.get(k) == v for k, v in {
        'schema': SCHEMA, 'mode': mode, 'forge': '1.12.2-14.23.5.2859', 'ffd': '1.7.1:9983436',
        'sha256': pins, 'renderer_sha256': renderer,
    }.items()), 'Wrong archived schema, mode or pinned inputs')
    need(type(receipt.get('exit_code')) is int and receipt['exit_code'] == 0
         and all(receipt.get(key) is True for key in ('passed', 'launch_attempted', 'child_exit_confirmed', 'world_saved'))
         and 'error' in receipt and receipt['error'] is None, 'Not a completed stock receipt')
    saved = receipt.get('save_sha256')
    need(isinstance(saved, dict) and len(saved) == 2 and 'level.dat' in saved
         and any(re.fullmatch(r'region/r\.-?[0-9]+\.-?[0-9]+\.mca', key) for key in saved if key != 'level.dat')
         and all(isinstance(digest, str) and re.fullmatch(r'[0-9a-f]{64}', digest) for digest in saved.values()),
         'Missing save fingerprints (the cleaned world is not re-read)')
    need(set(artifacts) == set(EVIDENCE) and all(len(data) <= EVIDENCE[name] for name, data in artifacts.items())
         and receipt.get('evidence_sha256') == {name: sha256(data).hexdigest() for name, data in artifacts.items()},
         'Missing or changed archived raw evidence')
    run_id = receipt.get('run_id')
    need(isinstance(run_id, str) and re.fullmatch(r'[0-9a-f]{32}', run_id)
         and artifacts['result.txt'] == f'COMPLETE\t{run_id}\n'.encode('ascii'), 'Wrong native completion nonce')
    witness = parse_trace(artifacts['actions.tsv'], run_id)
    witness['rgb'] = verify_frames(witness, artifacts, mode)
    need(receipt.get('witness') == witness, 'Archived summary differs from recomputed actions/pixels')
    return witness
