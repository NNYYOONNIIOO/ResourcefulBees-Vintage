"""Compare the captured-jar model's six world/hand poses and drop clearance; no window or game."""
import argparse
import itertools
import json
from math import isfinite
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
BAKE = runpy.run_path(str(HERE / 'verify.py'))
CACHE, VALIDATION, need, digest, entry = (BAKE[name] for name in ('CACHE', 'VALIDATION', 'need', 'digest', 'entry'))
PORT = (VALIDATION / 'inputs/resourcefulbees-1.12.2-r65-ee10577e.jar',
        'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d')
CONTEXTS = ('FIRST_PERSON_RIGHT_HAND', 'FIRST_PERSON_LEFT_HAND', 'THIRD_PERSON_RIGHT_HAND',
            'THIRD_PERSON_LEFT_HAND', 'GROUND', 'FIXED')
VARIANTS = ('empty', 'filled')
TOL = 1e-6  # Independent native single-precision implementations.


def decode(raw, modern):
    poses, ground, alpha = {}, {}, {}
    for row in raw.decode('ascii').splitlines():
        kind, name, *vals = row.split()
        if kind == 'C':
            context, *coords = vals
            points = tuple(map(float, coords))
            need(len(points) == 24 and all(map(isfinite, points)) and (name, context) not in poses, f'Invalid pose: {row}')
            poses[name, context] = points
        elif kind == 'G':
            numbers = tuple(map(float, vals))
            need(len(numbers) == (1 if modern else 2) and all(map(isfinite, numbers)) and name not in ground, f'Invalid bounds: {row}')
            ground[name] = numbers
        elif kind == 'A' and modern:
            need(len(vals) == 3 and all(x in ('true', 'false') for x in vals) and name not in alpha, f'Invalid material: {row}')
            alpha[name] = tuple(x == 'true' for x in vals)
        else:
            raise ValueError(f'Unexpected baker output: {row}')
    need(set(poses) == set(itertools.product(VARIANTS, CONTEXTS)) and set(ground) == set(VARIANTS), 'Missing native poses/bounds')
    if modern:
        need(set(alpha) == set(BAKE['NAMES']), 'Missing sprite material classification')
    return poses, ground, alpha


def delta(a, b):
    return max(abs(x - y) for x, y in zip(a, b, strict=True))


def analyze(forge, modern):
    old, old_ground, _ = decode(forge, False)
    new, new_ground, materials = decode(modern, True)
    differences = {v: {c: delta(old[v, c], new[v, c]) for c in CONTEXTS} for v in VARIANTS}
    need(all(d <= TOL for row in differences.values() for d in row.values()), f'Native jar model pose mismatch: {differences}')
    need(all(delta(old['empty', c], old['filled', c]) <= TOL for c in CONTEXTS), 'Full jar has a different pose')
    clearance = {}
    for variant in VARIANTS:
        y12, legacy_scale = old_ground[variant]
        y26, = new_ground[variant]
        # Native renderer outer lifts before bob and Y spin; baked bounds include the authored .125 Y translation.
        lift12, lift26 = .25 * legacy_scale, -y26 + .0625
        bottom12, bottom26 = y12 + lift12, y26 + lift26
        need(delta((y12, y26, legacy_scale, lift12, lift26, bottom12, bottom26),
                   (-.125, -.125, 1, .25, .1875, .125, .0625)) <= TOL, 'Unexpected native singleton drop bounds/lift')
        clearance[variant] = dict(forge_baked_min_y=y12, modern_baked_min_y=y26, forge_deprecated_ground_scale_y=legacy_scale,
                                  forge_native_lift=lift12, modern_native_lift=lift26, forge_bottom_before_bob=bottom12,
                                  modern_bottom_before_bob=bottom26, native_bottom_delta=bottom12-bottom26)
    need(all(t and not a and p for t, a, p in materials.values()), 'Non-cutout or non-binary jar material')
    # Sensitivity controls only; neither modified matrix was shipped by either engine.
    no_left_mirror = delta(old['filled', 'FIRST_PERSON_RIGHT_HAND'], new['filled', 'FIRST_PERSON_LEFT_HAND'])
    fixed_identity = tuple(float(((i >> axis) & 1) - .5) for i in range(8) for axis in range(3))
    no_fixed_rotation = delta(fixed_identity, new['filled', 'FIXED'])
    need(no_left_mirror > .1 and no_fixed_rotation > .9, 'Matrix comparison failed to detect negative controls')
    return dict(contexts=differences, singleton_ground=clearance, modern_material={n: dict(transparent=flags[0],
                translucent=flags[1], cutout_item_sheet=flags[2]) for n, flags in materials.items()},
                synthetic_red=dict(no_first_person_left_mirror=no_left_mirror, no_fixed_rotation=no_fixed_rotation))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--existing-work', required=True, type=Path, help='Existing validation tmp child containing classes/home/tmp')
    cli.add_argument('--label', required=True, help='Fresh name for evidence files in its parent')
    args = cli.parse_args()
    try:
        scratch = args.existing_work.resolve(strict=True)
        tmp = VALIDATION.resolve(strict=True) / 'tmp'
        need(tmp.resolve(strict=True) == tmp and scratch.parent.is_relative_to(tmp) and scratch.parent != tmp
             and (scratch / 'log4j2.xml').is_file(), 'Use an existing dedicated validation tmp child with no-output Log4j config')
        out, label = scratch.parent, args.label
        need(re.fullmatch(r'[a-z][a-z0-9-]{3,63}', label) and not any(out.glob(label + '-*')), 'Use a fresh evidence label')
        inputs = {k: (p, h) for k, (p, h) in CACHE['INPUTS'].items() if k != 'r61'} | {'port': PORT}
        paths = {k: p.resolve(strict=True) for k, (p, h) in inputs.items()}
        for k, p in paths.items():
            need(digest(p) == inputs[k][1], f'Wrong fixed {k}: {p}')
        BAKE['check_assets'](paths)
        with ZipFile(paths['patched26']) as z:
            dirs = {n: json.loads(entry(z, f'assets/minecraft/atlases/{n}.json'))['sources'] for n in ('items', 'blocks')}
            scanning_items = {'type': 'minecraft:directory', 'prefix': 'item/', 'source': 'item'}
            need(scanning_items in dirs['items'] and scanning_items not in dirs['blocks'], 'Wrong modern item atlas source')
        old, new, patch = CACHE['cached_libraries'](paths)
        fp, flat = BAKE['bake'](out, scratch, label, False, paths['mapped2859'], old, paths['port'], paths['official12'])
        ready = json.loads(paths['moddev_receipt'].read_bytes())
        audited = ready['classpath_audit']['jar_sha256']
        extra = [Path(p).resolve(strict=True) for p in ready['classpath'] + ready['module_path'] if Path(p).name == 'bus-8.0.5.jar']
        need(len(extra) == 1 and extra[0].is_relative_to(CACHE['GRADLE'] / 'modules-2/files-2.1')
             and digest(extra[0]) == audited[str(extra[0])], 'Wrong event-bus classpath dependency for the native material factory')
        mp, mat = BAKE['bake'](out, scratch, label, True, paths['patched26'], new + patch + extra, paths['donor'], paths['official26'])
        stats = analyze(flat, mat)
        report = dict(kind='native_jar_model_pose_not_game_capture', status='PASS', no_game=True, no_gpu=True,
                      inputs={k: dict(path=str(p), sha256=inputs[k][1]) for k, p in paths.items()},
                      raw={p.name: digest(p) for p in (fp, mp)}, **stats)
        with (out / f'{label}-report.json').open('x', encoding='utf-8', newline='\n') as f:
            json.dump(report, f, indent=2)
            f.write('\n')
        print(f'PASS model pose, stock engine drop clearance and material checks: {out / (label + "-report.json")}')
    except (OSError, KeyError, ValueError, BadZipFile, subprocess.SubprocessError) as exc:
        cli.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    main()
