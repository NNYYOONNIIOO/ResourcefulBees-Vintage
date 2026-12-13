"""Compare fixed Forge/26.3 jar bakes without loading a game. Windows, Python 3.11+."""
import argparse
from collections import Counter, defaultdict
from contextlib import ExitStack
from dataclasses import dataclass
import itertools
import json
from math import cos, floor, isfinite, radians, sin
import os
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[3]
CACHE = runpy.run_path(str(SRC / 'waxedShelfItemSamplingAudit/verify.py'))
RUNNER = runpy.run_path(str(HERE.parent / 'run.py'))
VALIDATION = CACHE['VALIDATION']
need, digest, entry = (CACHE[k] for k in ('need', 'digest', 'entry'))
PORT = (VALIDATION / 'inputs/resourcefulbees-1.12.2-r64-c878423b.jar',
        'c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622')
RB = 'assets/resourcefulbees/'
EMPTY, BODY, FACE = NAMES = ('bee_jar_empty', 'bee_jar_filled', 'bee_face')
META = '0:10 1:4 0:10 1:4 0:10 2:40 3:4 2:10 3:4 2:10 0:40'.split()
NORMALS = CACHE['NORMALS']
POSES = ((0, 0), (90, 0), (45, 0), (80, 0), (112, 0), (45, 25), (80, 25), (45, -25), (135, 0), (11, 0))
SIZE = 64


def check_assets(inputs):
    with ExitStack() as stack:
        port, donor, ffd, mc12, mc26, patched = (
            stack.enter_context(ZipFile(inputs[k])) for k in ('port', 'donor', 'ffd', 'official12', 'official26', 'patched26'))
        jars = ('models/item/bee_jar.json', 'models/item/bee_jar_filled.json')
        boxes = ('bee_box', 'bee_box_temp')
        shared = (*jars, *(f'models/block/{name}.json' for name in boxes),
                  *(f'textures/block/{stem}.png' for stem in ('trimmed_waxed_planks', 'bee_box_side', 'bee_box_side_temp',
                                                              'bee_box_top', 'bee_box_top_temp')))
        for z in (port, donor):
            RUNNER['check_atlas'](z)
        for k in shared:
            need(entry(port, RB + k) == entry(donor, RB + k), f'Packaged item/box asset changed: {k}')
        resources = (*shared, *(f'textures/item/{n}' for n in RUNNER['ATLAS_SHA256']),
                     'items/bee_jar.json', *(f'{r}/{n}.json' for n in boxes for r in ('blockstates', 'items', 'models/item')))
        need(not {RB + n for n in resources} & set(ffd.namelist()), 'FFD resource collision')

        def js(z, key):
            return json.loads(entry(z, RB + key))

        legacy, filled = (js(port, k) for k in jars)

        def generated(layers):
            return {'parent': 'item/generated', 'textures': {f'layer{i}': f'resourcefulbees:item/{name}' for i, name in enumerate(layers)}}
        need(legacy == generated((EMPTY,)) | {'overrides': [{'predicate': {'filled': 1}, 'model': 'resourcefulbees:item/bee_jar_filled'}]}
             and filled == generated((BODY, FACE)), 'Unexpected Forge jar recipe for the baker')
        need(js(donor, 'items/bee_jar.json') == {'model': {
            'type': 'minecraft:condition', 'property': 'resourcefulbees:filled_bee_jar',
            'on_false': {'type': 'minecraft:model', 'model': 'resourcefulbees:item/bee_jar'},
            'on_true': {'type': 'minecraft:model', 'model': 'resourcefulbees:item/bee_jar_filled', 'tints': [
                {'type': 'minecraft:constant', 'value': -1}, {'type': 'resourcefulbees:filled_bee_jar'}]}}}, 'Unexpected modern jar selection')
        for n in boxes:
            model = f'resourcefulbees:block/{n}'
            need(js(port, f'models/item/{n}.json') == {'parent': model}
                 and js(donor, f'items/{n}.json') == {'model': {'type': 'minecraft:model', 'model': model}}
                 and js(port, f'blockstates/{n}.json') == {'variants': {'normal': {'model': f'resourcefulbees:{n}'}}}
                 and js(donor, f'blockstates/{n}.json') == {'variants': {'': {'model': model}}}
                 and js(port, f'models/block/{n}.json')['parent'] == 'minecraft:block/cube_bottom_top', f'Wrong box model route: {n}')
        for n in ('item/generated', 'block/block', 'block/cube', 'block/cube_bottom_top'):
            k = f'assets/minecraft/models/{n}.json'
            old, new = (json.loads(entry(z, k)) for z in (mc12, mc26))
            need(new == json.loads(entry(patched, k)), f'Patched/official model mismatch: {n}')
            need(new.pop('gui_light', None) == {'item/generated': 'front', 'block/block': 'side'}.get(n), f'Unexpected GUI light: {n}')
            if n == 'block/block':
                need(new['display'].pop('on_shelf')['rotation'] == [0, 180, 0], 'Unexpected modern shelf transform')
            need(new == old, f'Common parent or camera transform changed: {n}')


@dataclass(frozen=True)
class Quad:
    normal: str
    points: tuple

    def ray(self, cull):
        dim, direction = NORMALS[self.normal]
        a, b = (i for i in range(3) if i != dim)
        planes = {v[dim] for v in self.points}
        corners = {(v[a], v[b]): v[3:] for v in self.points}
        x0, x1 = sorted({x for x, _ in corners})
        y0, y1 = sorted({y for _, y in corners})
        need(len(planes) == 1 and len(corners) == 4, 'Expected axis-aligned sprite quad')
        plane = planes.pop()
        u0, v0 = corners[x0, y0]
        ux, vx = ((i - j) / (x1 - x0) for i, j in zip(corners[x1, y0], (u0, v0)))
        uy, vy = ((i - j) / (y1 - y0) for i, j in zip(corners[x0, y1], (u0, v0)))
        nu, nv = corners[x1, y1]
        need(abs(nu - (u0 + ux * (x1 - x0) + uy * (y1 - y0))) < 1e-5 and
             abs(nv - (v0 + vx * (x1 - x0) + vy * (y1 - y0))) < 1e-5, 'Non-affine sprite UV')

        def hit(start, axis):
            facing = axis[dim]
            if abs(facing) < 1e-8 or (cull and facing * direction >= 0):
                return None
            depth = (plane - start[dim]) / facing
            x, y = start[a] + depth * axis[a], start[b] + depth * axis[b]
            if not (x0 <= x < x1 and y0 <= y < y1):
                return None
            u, v = floor(u0 + ux * (x - x0) + uy * (y - y0)), floor(v0 + vx * (x - x0) + vy * (y - y0))
            need(0 <= u < 16 and 0 <= v < 16, f'Out-of-atlas UV: {self.normal} {u},{v}')
            return depth, 16 * v + u

        return hit


def parse(data):
    colors, quads, schedule = defaultdict(list), defaultdict(list), {}
    for row in data.decode('ascii').splitlines():
        kind, name, *value = row.split()
        need(name in NAMES, 'Unexpected sprite name')
        if kind == 'A':
            index, *rgb = value
            need(len(rgb) == 16 and int(index) == len(colors[name]), 'Unexpected pixel row')
            px = [int(x, 16) for x in rgb]
            need(all(x >> 24 in (0, 255) for x in px), 'Expected binary alpha')
            colors[name].append(px)
        elif kind == 'Q':
            normal, *raw = value
            raw = list(map(float, raw))
            need(len(raw) == 20 and all(isfinite(x) and 0 <= x <= 16 for x in raw) and normal in NORMALS, 'Invalid baked quad')
            quads[name].append(Quad(normal, tuple(tuple(raw[i:i + 5]) for i in range(0, 20, 5))))
        elif kind == 'T':
            need(name not in schedule, 'Duplicated animation metadata')
            schedule[name] = value
        else:
            raise ValueError(f'Unknown baker row: {kind}')
    need(schedule == {BODY: META, FACE: META}, 'Unexpected native animation decoder result')
    need(all(len(colors[n]) == (16 if n == EMPTY else 64) and quads[n] for n in NAMES), 'Missing baked sprite')
    return quads, {n: sum(colors[n], []) for n in NAMES}


def compare(old, modern, pixels):
    stats = []
    for cull, (yaw, pitch) in itertools.product((True, False), POSES):
        y, p = radians(yaw), radians(pitch)
        front = (sin(y) * cos(p), sin(p), cos(y) * cos(p))
        right = (cos(y), 0, -sin(y))
        up = (-sin(y) * sin(p), cos(p), -cos(y) * sin(p))
        axis = tuple(-x for x in front)
        bakers = [{n: [q.ray(cull) for q in model[n]] for n in NAMES} for model in (old, modern)]
        mismatches, stale = Counter(), Counter()
        for iy, ix in itertools.product(range(SIZE), repeat=2):
            tx, ty = (ix + .5) * 18 / SIZE - 9, 9 - (iy + .5) * 18 / SIZE
            start = tuple(8 + 64 * a + tx * b + ty * c for a, b, c in zip(front, right, up))
            views = [{n: [p for q in model[n] if (p := q(start, axis)) is not None] for n in NAMES} for model in bakers]

            def pixel(view, names, f, stale_face=False):
                at, color = float('inf'), 0
                for n in names:
                    base = (0 if stale_face and n == FACE else f) * 256
                    for depth, i in view[n]:
                        argb = pixels[n][base + i]
                        if argb >> 24 and depth <= at:
                            at, color = depth, argb
                return color

            for label, names, frame in (('empty', (EMPTY,), 0), *((str(f), (BODY, FACE), f) for f in range(4))):
                current = pixel(views[0], names, frame)
                donor = pixel(views[1], names, frame)
                if current != donor:
                    mismatches[label] += 1
                if pixel(views[0], names, frame, stale_face=True) != donor:
                    stale[label] += 1
        stats.append(dict(yaw=yaw, pitch=pitch, culled=cull, mismatches=dict(mismatches), stale_face_mismatches=dict(stale)))
    return stats


def bake(out, scratch, label, modern, runtime, libraries, asset, vanilla=None):
    mode, name = ('modern', 'ModernJarBake') if modern else ('forge', 'ForgeJarBake')
    jdk = CACHE['JAVA'][mode] / 'bin'
    dirs = {n: scratch / n for n in ('tmp', 'home', 'classes')}
    for d in dirs.values():
        need(d.resolve(strict=True) == d and d.is_dir(), f'Requires existing local directory: {d}')
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(dirs['tmp']))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'LOCALAPPDATA', 'APPDATA'), str(dirs['home'])))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    flags = ['-XX:-UsePerfData', '-Xmx320m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Duser.language=en',
             f'-Djava.io.tmpdir={dirs["tmp"]}', f'-Duser.home={dirs["home"]}',
             f'-Dorg.lwjgl.system.SharedLibraryExtractPath={dirs["tmp"]}', f'-Dlog4j.configurationFile={scratch / "log4j2.xml"}']
    cp = os.pathsep.join(map(str, (runtime, *libraries)))

    def java(tag, args):
        proc = subprocess.run(args, cwd=scratch, env=env, capture_output=True, timeout=40)
        (out / f'{label}-{mode}-{tag}.stderr').open('xb').write(proc.stderr)
        need(proc.returncode == 0, f'{mode} {tag} failed ({proc.returncode}); see {label}-{mode}-{tag}.stderr')
        return proc.stdout

    java('compile', [jdk / 'javac.exe', *('-J' + flag for flag in flags), '-proc:none', '-encoding', 'UTF-8',
                     '-cp', cp, '-d', dirs['classes'], HERE / (name + '.java')])
    extra = ['--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow'] if modern else []
    raw = java('bake', [jdk / 'java.exe', *flags, *extra, '-cp', str(dirs['classes']) + os.pathsep + cp, name, asset, *(() if vanilla is None else (vanilla,))])
    path = out / f'{label}-{mode}.txt'
    with path.open('xb') as f:
        f.write(raw)
    return path, parse(raw) if vanilla is None else raw


def replay(session, probe_sha):
    need(re.fullmatch(r'[0-9a-f]{64}', probe_sha), 'Missing expected SRG SHA-256')
    session = session.resolve(strict=True)
    root = session.parent
    proof = json.loads(session.read_bytes())
    need(session.name == 'session.json' and proof.get('scenario') == RUNNER['ICON_SCENARIO'], 'Not an inventory icon receipt')
    need((proof['verdict'], proof['launcher_exit'], proof['jvm_exit']) == ('PASS', 0, 0)
         and RUNNER['confirmed_exit'](root / 'desktop.txt', proof['launcher_exit']) == 0, 'Not a confirmed successful client exit')
    pins = proof['sha256']
    need(pins['port_jar'] == PORT[1] and pins['probe_jar'] == probe_sha and pins['installer'] == RUNNER['FORGE_SHA'],
         'Unexpected archived stock inputs')
    need(all(digest(Path(proof['paths'][key])) == pin for key, pin in pins.items()), 'A launched input changed')
    RUNNER['STOCK']['pinned_ffd'](Path(proof['paths']['ffd_jar']))
    captured = proof['captured']
    expected = {'result.json', *(n + '.png' for n in RUNNER['ICON_CASES'])}
    need(set(captured) == expected and all(digest(root / key) == captured[key] for key in expected), 'Output SHA-256 mismatch')
    RUNNER['verify_icons'](json.loads((root / 'result.json').read_bytes()), proof['run_id'], captured, root)
    print(f'PASS cold: {session}')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group(required=True)
    mode.add_argument('--existing-work', type=Path, help='Existing validation tmp directory containing tmp/home/classes/log4j2.xml')
    mode.add_argument('--receipt', type=Path, help='Cold-replay an existing stock R64 icon session; no Java')
    cli.add_argument('--label', help='Fresh name for evidence files in the parent of --existing-work')
    cli.add_argument('--expect-probe-sha256', help='Expected probe SHA-256 when replaying a session')
    args = cli.parse_args()
    if args.receipt is not None:
        if not args.expect_probe_sha256 or args.label:
            cli.error('--receipt requires --expect-probe-sha256 (with no --label)')
    elif not args.label or args.expect_probe_sha256:
        cli.error('--existing-work requires --label (with no --expect-probe-sha256)')
    try:
        if args.receipt is not None:
            replay(args.receipt, args.expect_probe_sha256.lower())
            return
        inputs = {k: (p, h) for k, (p, h) in CACHE['INPUTS'].items() if k != 'r61'} | {'port': PORT}
        paths = {k: p.resolve(strict=True) for k, (p, h) in inputs.items()}
        for k, p in paths.items():
            need(digest(p) == inputs[k][1], f'Wrong fixed {k}: {p}')
        scratch = args.existing_work.resolve(strict=True)
        tmp = VALIDATION.resolve(strict=True) / 'tmp'
        need(tmp.resolve(strict=True) == tmp and scratch.parent.is_relative_to(tmp) and scratch.parent != tmp,
             'Use an existing child of the dedicated validation tmp subdirectory')
        need((scratch / 'log4j2.xml').is_file(), 'Missing existing no-output Log4j config')
        label, out = args.label, scratch.parent
        need(re.fullmatch(r'[a-z][a-z0-9-]{3,63}', label) and not any(out.glob(label + '-*')), 'Use a fresh evidence label')
        check_assets(paths)
        old, new, patch = CACHE['cached_libraries'](paths)
        fp, (fq, pixels) = bake(out, scratch, label, False, paths['mapped2859'], old, paths['port'])
        mp, (mq, modern_pixels) = bake(out, scratch, label, True, paths['patched26'], new + patch, paths['donor'])
        need(pixels == modern_pixels, 'Different decoded ARGB strips')
        stats = compare(fq, mq, pixels)
        failures = sum(sum(row['mismatches'].values()) for row in stats)
        red = sum(sum(row['stale_face_mismatches'].values()) for row in stats)
        quads = [{n: sum(q.normal not in ('NORTH', 'SOUTH') for q in model[n]) for n in NAMES} for model in (fq, mq)]
        samples = len(stats) * SIZE ** 2 * 5
        report = dict(kind='cpu_generated_sprite_unlit_model_space', no_game=True, no_gpu=True,
                      status='PASS' if failures == 0 and red > 0 else 'FAIL', inputs={k: dict(path=str(p), sha256=inputs[k][1]) for k, p in paths.items()},
                      raw={p.name: digest(p) for p in (fp, mp)}, native_side_quads=dict(forge=quads[0], modern=quads[1]),
                      animation_ticks=sum(int(x.split(':')[1]) for x in META),
                      samples=samples, stock_mismatches=failures, synthetic_stale_face_mismatches=red, poses=stats)
        evidence = out / f'{label}-report.json'
        with evidence.open('x', encoding='utf-8', newline='\n') as f:
            json.dump(report, f, indent=2)
            f.write('\n')
        need(failures == 0 and red > 0, f'Unexpected stock or stale-face result: {evidence}')
        print(f'PASS stock {failures}/{samples} differed; synthetic stale-face RED {red}/{samples}\n{evidence}')
    except (OSError, KeyError, ValueError, BadZipFile, subprocess.SubprocessError) as exc:
        cli.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    main()
