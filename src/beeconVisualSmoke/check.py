"""Compare fixed Beecon geometry and published honey frame assets without a game or GPU."""
import argparse
from base64 import b64decode
from collections import Counter, defaultdict
from hashlib import sha256
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PACKAGE = 'com.teamresourceful.resourcefulbees.client'
RENDERER = ROOT / 'src/main/java' / Path(*PACKAGE.split('.')) / 'RenderBeecon.java'
R54 = 'resourcefulbees-1.12.2-r54-6d7e8c9e.jar'
RB26 = 'resourcefulbees-2.0.1-alpha.1.jar'
MC26 = 'minecraft-patched-26.3.0.46-beta.jar'
MAPPED = 'mapped_snapshot_20171003-1.12'
FFD_MODULE = 'farmers-future-delight-1637097'
ASSETS = 'assets/resourcefulbees/'
COLONY_UPGRADES = ('colony_radius_upgrade', 'colony_route_upgrade', 'colony_bee_upgrade')
ORIGINAL_UPGRADES = ('breed_time_upgrade', 'energy_cap_upgrade', 'energy_fill_upgrade', 'energy_xfer_upgrade',
                     'honey_cap_upgrade', 't2_nest_upgrade', 't3_nest_upgrade', 't4_nest_upgrade')
AMOUNTS = (8000, 32000, 64000)
FACE_NAMES = (('west', 'east'), ('bottom', 'top'), ('north', 'south'))
EPSILON = 2e-6
ANIMATION = 'BEE_UV_ANIMATION tile=16x16 frames=32 frame_ticks=4 interpolate=true'


def require(ok, detail):
    if not ok:
        raise ValueError(detail)


def pin(path, digest):
    actual = sha256(path.read_bytes()).hexdigest()
    require(actual == digest, f'Unpinned input {path}: {actual}')
    print(f'SHA256 {actual} {path.name}', flush=True)


def audit_assets(reference, port):
    # This is the packaged asset inventory, not a FFD or vanilla asset search.
    roots = ('blockstates/', 'items/', 'models/', 'textures/', 'geckolib/')

    def inventory(jar, asset_id):
        return sorted(name.removeprefix(ASSETS) for name in jar.namelist() if name.startswith(ASSETS)
                      and name.removeprefix(ASSETS).startswith(roots) and asset_id in name)

    with ZipFile(reference) as fixed:
        for asset_id in ('accelerator', *COLONY_UPGRADES, 'apiary_pollen_upgrade'):
            hits = inventory(fixed, asset_id)
            require(not hits, f'Review potential fixed artwork for {asset_id}: {hits}')
        controller = ['blockstates/colony_controller.json', 'items/colony_controller.json',
                      'models/block/colony_controller.json']
        require(inventory(fixed, 'colony_controller') == controller and
                json.loads(fixed.read(ASSETS + controller[-1]))['textures']['all'] == 'resourcefulbees:block/colony_controller',
                'Changed controller donor inventory/cube texture reference')
        creative = ('models/block/creative_gen.json', 'textures/block/creative_gen.png')
        require(all(ASSETS + name in fixed.namelist() for name in (*creative, 'blockstates/creative_gen.json')),
                'Missing positive control: separate Creative Generator assets')
        print('RB26_ASSETS no Accelerator/colony/pollen upgrade art; controller model without cube PNG; creative_gen present')
        if port is None:
            return
        print(f'PORT_ASSET_JAR {sha256(port.read_bytes()).hexdigest()} {port}')
        with ZipFile(port) as forge:
            state = 'blockstates/accelerator.json'
            require(inventory(forge, 'accelerator') == [state] and
                    json.loads(forge.read(ASSETS + state)) == {'variants': {'normal': {'model': 'resourcefulbees:waxed_machine_block'}}},
                    'Expected only the legacy Accelerator compatibility alias')
            for name in COLONY_UPGRADES:
                require(inventory(forge, name) == [f'models/item/{name}.json', f'textures/item/{name}.png'],
                        f'Changed Forge compatibility art inventory for {name}')
            pollen = json.loads(forge.read(ASSETS + 'models/item/apiary_pollen_upgrade.json'))
            require(pollen == {'parent': 'resourcefulbees:item/pollen'}, 'Expected the legacy pollen icon alias')
            upgrade_assets = []
            for name in ORIGINAL_UPGRADES:
                model = f'models/item/{name}.json'
                item = json.loads(fixed.read(ASSETS + f'items/{name}.json'))['model']
                texture = json.loads(fixed.read(ASSETS + model))['textures']['layer0']
                require(item['model'] == f'resourcefulbees:item/{name}' and texture == f'resourcefulbees:item/{name}',
                        f'Changed fixed upgrade item/model graph: {name}')
                upgrade_assets.extend((model, f'textures/item/{name}.png'))
            for name in (*creative, *upgrade_assets, 'models/block/waxed_machine_block.json', 'textures/block/waxed_machine_block.png',
                         'models/block/colony_controller.json', 'textures/block/honey/honey_still.png',
                         'textures/block/honey/honey_still.png.mcmeta', 'textures/block/honey/custom_honey_still.png',
                         'textures/block/honey/custom_honey_still.png.mcmeta'):
                full = ASSETS + name
                require(forge.namelist().count(full) == fixed.namelist().count(full) == 1 and
                        forge.read(full) == fixed.read(full), f'Original resource changed: {name}')
            print('FORGE_ASSETS compatibility aliases present; 8 original upgrade model/PNG pairs and honey animation bytes unchanged')


def animation_frames(stdout):
    frames = []
    rows = stdout.splitlines()
    require([line for line in rows if line.startswith('BEE_UV_ANIMATION ')] == [ANIMATION],
            'Unexpected still animation metadata')
    for line in rows:
        if line.startswith('BEE_UV_FRAME '):
            _, index, payload = line.split()
            frame = b64decode(payload, validate=True)
            require(int(index) == len(frames) and len(frame) == 16 * 16 * 4, 'Incorrect still frame size or order')
            frames.append(frame)
    require(len(frames) == 32, 'Missing still frames')
    return frames


def sample_texels(verts, frames):
    # One fixed non-edge point, west face of the half-full cuboid.
    # Interpolate measured corner UVs, then read the raw phase texel (not GPU filtering).
    y, z = .31, .21
    weights = {(0, 0, 0): (1 - y) * (1 - z), (0, 0, 1): (1 - y) * z,
               (0, 1, 0): y * (1 - z), (0, 1, 1): y * z}
    u, v = (sum(verts[32000, 'west', bits][axis] * w for bits, w in weights.items()) for axis in (0, 1))
    pixel = math.floor(u * 16), math.floor(v * 16)
    require(all(0 <= k < 16 for k in pixel), 'UV escaped the animated sprite')
    offset = (pixel[1] * 16 + pixel[0]) * 4
    return pixel, [frame[offset:offset + 4] for frame in frames]


def vertex_map(stdout, donor):
    rows = defaultdict(list)
    for line in stdout.splitlines():
        if not line.startswith('BEE_UV\t'):
            continue
        _, amount, *values = line.split('\t')
        point = tuple(map(float, values))
        require(len(point) == 5 and all(math.isfinite(value) for value in point), f'Malformed vertex: {line}')
        rows[int(amount)].append(point)
    require(set(rows) == set(AMOUNTS), 'Missing measured fills')
    require(all(len(rows[n]) == (48 if donor else 24) for n in AMOUNTS), 'Wrong vertex count')

    result = {}
    for amount, sample in sorted(rows.items()):
        inset = 0.1 / 16
        upper = (1 - inset, inset + (1 - 2 * inset) * amount / 64000, 1 - inset)
        visits = Counter()
        for offset in range(0, len(sample), 4):
            quad = sample[offset:offset + 4]
            corners = []
            for vertex in quad:
                bits = tuple(int(abs(vertex[i] - upper[i]) < EPSILON) for i in range(3))
                require(all(abs(vertex[i] - (upper[i] if bits[i] else inset)) < EPSILON for i in range(3)),
                        f'Unexpected cuboid position for {amount}: {vertex}')
                corners.append(bits)
            constant = [i for i in range(3) if len({bits[i] for bits in corners}) == 1]
            require(len(constant) == 1 and len(set(corners)) == 4, f'Degenerate quad at {amount}')
            axis, = constant
            high = corners[0][axis]
            face = FACE_NAMES[axis][high]
            p, q = (axis + 1) % 3, (axis + 2) % 3
            a, b, c, _ = corners
            cross = (b[p] - a[p]) * (c[q] - a[q]) - (b[q] - a[q]) * (c[p] - a[p])
            require(abs(cross) == 1, f'Degenerate winding: {amount}/{face}')
            visits[face, cross] += 1
            for bits, vertex in zip(corners, quad):
                key = amount, face, bits
                uv = vertex[3:]
                if key in result:
                    require(result[key] == uv, f'Opposite donor winding has different UV: {key}')
                result[key] = uv
        expected = Counter({(face, sign): 1 for low, high in FACE_NAMES for face, outward in ((low, -1), (high, 1))
                            for sign in ((-1, 1) if donor else (outward,))})
        require(visits == expected, f'Incorrect winding/face coverage at {amount}: {visits}')
    return result, {amount: [vertex[:3] for vertex in sample] for amount, sample in rows.items()}


def compare(reference, baseline, candidate, released):
    expected, _ = vertex_map(reference, True)
    old, old_order = vertex_map(baseline, False)
    new, new_order = vertex_map(candidate, False)
    require(old_order == new_order, 'Candidate changed the legacy positions or draw order')
    require(expected.keys() == old.keys() == new.keys(), 'Sample frames do not share all physical corners')

    def delta(observation):
        return {key for key in expected if any(abs(a - b) > EPSILON for a, b in zip(expected[key], observation[key]))}

    bad_old = delta(old)
    anchors = ((32000, 'west', (0, 0, 0)), (32000, 'south', (0, 0, 1)), (32000, 'bottom', (0, 0, 0)),
               (32000, 'top', (1, 1, 1)))
    require(len(bad_old) == 63 and all(key in bad_old for key in anchors),
            'Old geometry did not reproduce the fixed flip/crop mismatches')
    for key in anchors:
        print(f'BASELINE_RED {key[0]} {key[1]} {key[2]} old={old[key]} fixed={expected[key]}')
    bad_new = delta(new)
    require(not bad_new, f'Candidate mismatch: {[(k, new[k], expected[k]) for k in sorted(bad_new)[:6]]}')
    if released is not None:
        require(vertex_map(released, False) == (new, new_order), 'Release bytecode differs from the source candidate')
        print('FORGE_CANDIDATE_SRG_MATCH 72/72 corners and original position/draw order')
    print(f'BEE_UV_PASS 3 fills, 6 faces/fill, {len(new)}/{len(expected)} corners; R54 mismatched {len(bad_old)} corners')

    fixed_frames = animation_frames(reference)
    forge_frames = animation_frames(baseline)
    require(forge_frames == fixed_frames == animation_frames(candidate), 'Donor/Forge decoded still frames differ')
    require(released is None or fixed_frames == animation_frames(released), 'Candidate release still frames differ')
    print(ANIMATION)
    print(f'BEE_UV_CPU_FRAMES 32/32 decoded ARGB planes SHA256 {sha256(b"".join(fixed_frames)).hexdigest()}')
    fixed_pick, fixed_phases = sample_texels(expected, fixed_frames)
    old_pick, old_phases = sample_texels(old, forge_frames)
    new_pick, new_phases = sample_texels(new, fixed_frames)
    require(fixed_pick == new_pick == (3, 13) and old_pick == (12, 13) and fixed_phases == new_phases,
            'Unexpected west face CPU texel coordinates')
    different = sum(
        a != b and bool(a[0] or b[0]) for a, b in zip(old_phases, fixed_phases))
    require(different == 32, 'The fixed west-face CPU marker no longer distinguishes every phase')
    print(f'BEE_UV_CPU_TEXEL west half-fill R54={old_pick}#{old_phases[0].hex()} '
          f'fixed/candidate={fixed_pick}#{fixed_phases[0].hex()} R54_diff={different}/32 phases')


def verify(root, cache, java8, java25, port, candidate_jar):
    rebuild = root / 'colony-controller-ui/source-rebuild-26.3'
    modern = rebuild / 'build/libs' / RB26
    patched = rebuild / 'build/moddev/artifacts' / MC26
    pin(modern, 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7')
    pin(patched, 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c')
    r54 = root / 'inputs' / R54
    pin(r54, '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149')
    audit_assets(modern, r54)
    if port is not None and port != r54 and port != candidate_jar:
        audit_assets(modern, port)
    if candidate_jar is not None:
        candidate_sha = sha256(candidate_jar.read_bytes()).hexdigest()
        audit_assets(modern, candidate_jar)
    reference_inputs = json.loads((rebuild / 'controller-client-ready.json').read_bytes())
    modern_cp = [modern, patched, *(p for p in map(Path, reference_inputs['classpath'])
                                  if p.suffix == '.jar' and p.name not in (RB26, MC26))]

    dep = cache / 'forge_gradle'
    forge = f'1.12.2-14.23.5.2859_{MAPPED}'
    forge_cp = [r54,
                dep / 'minecraft_user_repo/net/minecraftforge/forge' / forge / f'forge-{forge}.jar']
    ffd = root / 'inputs/maven/curse/maven' / FFD_MODULE / '9983436' / f'{FFD_MODULE}-9983436.jar'
    pin(ffd, '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76')
    for module in ('com.google.guava/guava/21.0', 'com.google.code.findbugs/jsr305/3.0.2',
                   'org.apache.logging.log4j/log4j-api/2.15.0', 'org.apache.logging.log4j/log4j-core/2.15.0',
                   'org.apache.commons/commons-lang3/3.5', 'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209',
                   'org.ow2.asm/asm/6.2', 'org.ow2.asm/asm-tree/6.2', 'com.google.code.gson/gson/2.8.0',
                   'commons-io/commons-io/2.5'):
        jars = list((cache / 'modules-2/files-2.1' / module).glob('*/*.jar'))
        require(len(jars) == 1, f'Expected one cached {module}, found {jars}')
        forge_cp.extend(jars)
    require(all(p.exists() for p in modern_cp + forge_cp), 'Missing cached classpath input')

    parent = (root / 'tmp').resolve(strict=True)
    require(parent.parent == root, 'Use the validation root’s own tmp directory')
    scratch = Path(tempfile.mkdtemp(dir=parent, prefix='rb-beecon-uv-')).resolve(strict=True)
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'TEMP', 'TMP', 'TMPDIR', 'CLASSPATH', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'}}
    env.update(TEMP=str(scratch), TMP=str(scratch), TMPDIR=str(scratch))

    def run(*cmd):
        result = subprocess.run(list(map(str, cmd)), cwd=scratch, env=env, timeout=45,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding='utf-8', errors='replace')
        if result.returncode != 0:
            raise ValueError(f'{cmd[0]} exited {result.returncode}:\n{result.stdout}')
        return result.stdout

    def join(paths):
        return os.pathsep.join(map(str, paths))

    def compile_to(java, out, cp, *sources):
        out.mkdir()
        run(java / 'javac.exe', f'-J-Djava.io.tmpdir={scratch}', '-J-XX:-UsePerfData', '-J-Dfile.encoding=UTF-8',
            '-J-Duser.language=en', '-J-Duser.country=US', '-encoding', 'UTF-8',
            '-proc:none', '-d', out, '-cp', join(cp), *sources)

    try:
        ref_out, forge_out = scratch / 'reference', scratch / 'forge'
        compile_to(java25, ref_out, modern_cp, HERE / 'ReferenceBeeconUv.java')
        common = (f'-Djava.io.tmpdir={scratch}', '-XX:-UsePerfData', '-Djava.awt.headless=true')
        reference = run(java25 / 'java.exe', *common, f'-Dorg.lwjgl.system.SharedLibraryExtractPath={scratch / "natives"}',
                        '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
                        '-cp', join([ref_out, *modern_cp]), 'ReferenceBeeconUv')
        rows = reference.splitlines()
        require(rows.count('BEE_UV_ASYMMETRIC_TEXELS 138/256') == 1, 'Missing asymmetric donor PNG observation')
        print('BEE_UV_ASYMMETRIC_TEXELS 138/256')
        compile_to(java8, forge_out, forge_cp, RENDERER, HERE / 'ForgeReleaseBeeconUv.java', HERE / 'ForgeBeeconUv.java')

        def observe(variant, artifact):
            return run(java8 / 'java.exe', *common, '-cp', join([forge_out, *forge_cp]),
                       PACKAGE + '.ForgeBeeconUv', variant, artifact)

        baseline = observe('baseline-srg', r54)
        candidate = observe('candidate-source', candidate_jar or r54)
        released = observe('candidate-srg', candidate_jar) if candidate_jar is not None else None
        require(candidate_jar is None or sha256(candidate_jar.read_bytes()).hexdigest() == candidate_sha,
                'Candidate JAR changed during verification')
        compare(reference, baseline, candidate, released)
    finally:
        require(scratch.parent == parent and scratch.resolve(strict=True) == scratch,
                'Refusing to clean a relocated test directory')
        shutil.rmtree(scratch)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--java8-bin', type=Path, default=Path('D:/java8/bin'))
    parser.add_argument('--java25-bin', type=Path, default=Path('D:/java25/bin'))
    parser.add_argument('--port-jar', type=Path, help='optional existing Forge release, for asset checks only')
    parser.add_argument('--candidate-jar', type=Path, help='existing reobfuscated candidate to check offline')
    args = parser.parse_args()
    verify(args.validation_root.resolve(strict=True), args.gradle_home.resolve(strict=True) / 'caches',
           args.java8_bin.resolve(strict=True), args.java25_bin.resolve(strict=True),
           args.port_jar.resolve(strict=True) if args.port_jar else None,
           args.candidate_jar.resolve(strict=True) if args.candidate_jar else None)


if __name__ == '__main__':
    main()
