"""Capture Icy/Coal geometry hot reload on the existing stock Forge validation slot."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

SRC = Path(__file__).resolve().parents[1]
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
LAUNCHER = SRC / 'smoke/tools/win_private_desktop.py'
LOG4J = SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
PACK_SHA = '9c6387e2611cd9bc4597977ee56a0edd7246aefbb266f3633eb38912c236256d'
ICY_SHA = '57b4c265fc8015c8a96f257033c49b6414f86daab5808b2a45ed448d7c49a8c4'
COAL_SHA = 'cbc327d330f7cced0091e987256e4819a2502c2d0fda8e8a68ee9573b64f7b81'
OVERRIDE_SHA = '654c47948470a2dae510a837e5bc04c59b4c105c2875ea7c93a3fe977e642b45'
PACK = 'rb-icy-tall-torso-112.zip'
PACKAGE = 'local/rb112/beepack/'
PROBE = PACKAGE + 'BeeGeometryPackProbe.class'
RENDERER = 'com.teamresourceful.resourcefulbees.client.RenderResourcefulBee'
MANAGER = 'net.minecraft.client.resources.SimpleReloadableResourceManager'
TYPES = ('resourcefulbees:icy_bee', 'resourcefulbees:coal_bee')
MODELS = ('geckolib/models/slime.geo.json', 'geckolib/models/ore.geo.json')
PHASES = ('disabled', 'enabled', 'withdrawn')
EDGE, MATTE = 192, b'\xcc' * 3
FRAME_SIZE = EDGE * EDGE * 3
EVIDENCE = ('result.json', 'contact.png', 'frames.rgb')


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def inputs(args):
    paths = {name: getattr(args, name).resolve(strict=True)
             for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'pack')}
    require(paths['gradle_home'].is_dir(), 'Gradle home must be the existing dependency cache')
    hashes = {name: sha(path) for name, path in paths.items() if name != 'gradle_home'}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    for key, expected in (('installer', FORGE_SHA), ('pack', PACK_SHA),
                          ('port_jar', args.expect_port_sha256.lower()), ('probe_jar', args.expect_probe_sha256.lower())):
        require(hashes[key] == expected, f'{key}: expected SHA-256 {expected}, got {hashes[key]}')
    with ZipFile(paths['port_jar']) as port, ZipFile(paths['probe_jar']) as probe, ZipFile(paths['pack']) as pack:
        require(not any(name.startswith(PACKAGE) for name in port.namelist())
                and b'func_77041_b' in port.read(RENDERER.replace('.', '/') + '.class')
                and b'FMLCorePluginContainsFMLMod: true' in port.read('META-INF/MANIFEST.MF'),
                'Expected a release SRG Resourceful Bees JAR, without the sidecar')
        for model, expected in zip(MODELS, (ICY_SHA, COAL_SHA)):
            require(hashlib.sha256(port.read(f'assets/resourcefulbees/{model}')).hexdigest() == expected,
                    f'Bundled geometry changed: {model}')
        over = f'assets/resourcefulbees/{MODELS[0]}'
        require(set(pack.namelist()) == {'pack.mcmeta', over}
                and hashlib.sha256(pack.read(over)).hexdigest() == OVERRIDE_SHA,
                'Expected only the frozen Icy geometry override')
        bytecode = probe.read(PROBE)
        require(all(name in bytecode for name in (b'func_71410_x', b'func_110436_a', b'func_188391_a', b'func_110542_a',
                                                  b'rb112.beeGeometryPack.runId'))
                and all(name.startswith(PACKAGE) or name == 'META-INF/MANIFEST.MF'
                        for name in probe.namelist() if not name.endswith('/')),
                'Expected only the reobfuscated beeGeometryPackSrgProbeJar')
    return paths, hashes


def stage(root, paths, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port_jar', 'resourcefulbees.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                      ('probe_jar', 'rb-bee-geometry-pack-probe.jar')):
        require(sha(STOCK['stage'](paths[key], mods, name)) == proof['sha256'][key], f'{key}: staged JAR changed')
    packs = profile / 'resourcepacks'
    packs.mkdir()
    shutil.copyfile(paths['pack'], packs / PACK)
    require(sha(packs / PACK) == PACK_SHA, 'Staged resource pack changed')
    (profile / '.bee-geometry-pack-fixture').touch(exist_ok=False)
    (profile / 'options.txt').write_text(
        'lang:en_us\nguiScale:1\nfullscreen:false\npauseOnLostFocus:false\nfboEnable:true\n'
        'entityShadows:false\nsoundCategory_master:0.0\nrenderDistance:3\nmaxFps:30\nresourcePacks:[]\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
             'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}
    args = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
            f'-Dlog4j.configurationFile={LOG4J.as_uri()}', '-Dfile.encoding=UTF-8',
            f'-Drb112.beeGeometryPack.runId={proof["run_id"]}', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBGeometryPack', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
            '--assetIndex', index, '--uuid', '38abc8612487475ab066d7b935e8291c', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
            '--width', '800', '--height', '600']
    spec = root / 'launch.json'
    STOCK['write_json'](spec, dict(executable=str(paths['java']), cwd=str(profile), args=args, environment=local))
    return profile, spec


def confirmed_exit(desktop, launcher_exit):
    text = (SLOT['log_tail'](desktop) or '').replace('\r\n', '\n')
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', text, re.MULTILINE)
    pid = re.search(r'^Private child PID: [1-9]\d*$', text, re.MULTILINE)
    end = re.search(r'^Private child exit: (\d+)$', text, re.MULTILINE)
    if layout and pid and end:
        code = int(end[1])
        if code != 259 and code == (launcher_exit & 0xffffffff) and layout[1].casefold() != layout[2].rsplit('\\', 1)[-1].casefold():
            return code
    return None


def verify(witness, raw, run_id):
    require(witness['protocol'] == 'rb112-bee-geometry-pack/v1' and witness['run_id'] == run_id
            and witness['java'] == '1.8.0_202' and witness['integrated_remote'] is True and witness['gpu'],
            'Not this Java 8u202 integrated GPU session')
    require(witness['manager'] == MANAGER and witness['callbacks'] == ['register', 'enabled', 'withdrawn'],
            f'Wrong native reload callback sequence: {witness["manager"]} {witness["callbacks"]}')
    require(witness['edge'] == EDGE and witness['matte'] == MATTE[0] and len(raw) == 6 * FRAME_SIZE,
            'Incorrect GPU readback dimensions')
    phases = witness['phases']
    require(tuple(p['phase'] for p in phases) == PHASES, 'Expected exactly disabled, enabled, withdrawn')
    keys, rows_by_bee = [], [[], []]
    for phase, record in enumerate(phases):
        require(record['callbacks'] == phase + 1 and record['active_pack_count'] == int(phase == 1),
                f'Unexpected active packs/callbacks in {PHASES[phase]}: {record}')
        rows = record['bees']
        require(tuple(row['type'] for row in rows) == TYPES and all(row['renderer'] == RENDERER for row in rows),
                f'Wrong tracked bees or renderers in {PHASES[phase]}')
        keys.append([(row['entity_id'], row['entity_uuid'], row['client_tick']) for row in rows])
        for lane, row in enumerate(rows):
            chosen = row['resource']
            overridden = (lane, phase) == (0, 1)
            expected = OVERRIDE_SHA if overridden else (ICY_SHA, COAL_SHA)[lane]
            require(chosen['id'] == f'resourcefulbees:{MODELS[lane]}' and chosen['source']
                    and (chosen['source'] == PACK) == overridden and chosen['sha256'] == expected,
                    f'Incorrect native resource {TYPES[lane]} / {PHASES[phase]}: {chosen}')
            rows_by_bee[lane].append(row)
    require(keys[0] == keys[1] == keys[2] and len({key[0] for key in keys[0]}) == len({key[1] for key in keys[0]}) == 2
            and all(key[0] > 0 and key[1] and key[2] >= 3 for key in keys[0]), 'Client entity or fixed tick changed')

    result = {}
    for lane, (bee, rows) in enumerate(zip(TYPES, rows_by_bee)):
        expected = [7, 14, 7] if lane == 0 else [7, 7, 7]
        heights = [round(abs(row['torso_y'][1] - row['torso_y'][0]), 5) for row in rows]
        bundled = [row['bundled_mesh'] for row in rows]
        require(heights == expected and bundled == ([True, False, True] if lane == 0 else [True] * 3),
                f'{bee}: active torso heights {heights}, bundled mesh flags {bundled}; expected heights {expected}')
        source = [row['resource']['source'] for row in rows]
        require(source[0] == source[2] and (lane == 0 or source[0] == source[1]), f'{bee}: bundled source changed')
        frames = []
        for phase in range(3):
            offset = (phase * 2 + lane) * FRAME_SIZE  # raw is phase-major
            frame = raw[offset:offset + FRAME_SIZE]
            non_matte = sum(frame[at:at + 3] != MATTE for at in range(0, FRAME_SIZE, 3))
            require(frame[:3] == frame[-3:] == MATTE and non_matte > 100,
                    f'{bee} / {PHASES[phase]}: missing matte or model')
            frames.append(frame)
        base, enabled, restored = frames
        require(base == restored, f'{bee}: withdrawn RGB does not match disabled RGB')
        changed = added = 0
        for at in range(0, FRAME_SIZE, 3):
            before, after = base[at:at + 3], enabled[at:at + 3]
            changed += before != after
            added += before == MATTE and after != MATTE
        require((added >= 32 if lane == 0 else changed == 0),
                f'{bee}: unexpected enabled RGB delta (changed={changed}, added silhouette={added})')
        result[bee] = dict(torso_heights=heights, changed_pixels=changed, added_silhouette_pixels=added,
                           withdrawals_pixel_exact=True)

    icy, coal = ([row['list_ids'] for row in rows] for rows in rows_by_bee)
    for row in (*rows_by_bee[0], *rows_by_bee[1]):
        ids = row['list_ids']
        require(ids and len(set(ids)) == len(ids) and all(type(value) is int and value > 0 for value in ids)
                and ids == row['list_ids_live'], f'Expected actually compiled live display lists: {row}')
    require(icy[0] == icy[2] and coal[0] == coal[1] == coal[2]
            and not set(icy[1]).intersection(icy[0] + coal[0]), 'Unexpected reuse of bundled display lists')
    require([(p['bundled_live_before'], p['override_live_before'], p['bundled_live_after_icy'], p['override_live_after_icy'])
             for p in phases] == [([], [], [], []), (icy[0], [], icy[0], []), (icy[0], icy[1], icy[0], [])],
            'Withdrawal did not visibly release the live override lists while retaining Icy bundled lists')
    return dict(bees=result, gl_lists=dict(override_deleted=len(icy[1]), icy_bundled_retained=len(icy[0]),
                                          coal_bundled_retained=len(coal[0])))


def run(args, paths, hashes):
    scratch = args.scratch.resolve(strict=True)
    evidence = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.evidence_name
    require(not evidence.exists(), f'Receipt already exists: {evidence}')
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    proof = dict(verdict='FAIL', forge=STOCK['FORGE'], ffd=f'{STOCK["FFD_VERSION"]} / {STOCK["FFD_FILE_ID"]}',
                 run_id=uuid4().hex, inputs={key: str(path) for key, path in paths.items()}, sha256=hashes,
                 launcher_exit=None, jvm_exit=None)
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, paths, proof)
            desktop, log = evidence / 'desktop.txt', evidence / 'client.log'
            env = {key: value for key, value in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            # Keep both the launcher and the child outside the OS temporary directories.
            env.update(dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(root / 'tmp')))
            with desktop.open('xb') as out:
                attempted = True
                proof['launcher_exit'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                    timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            proof['jvm_exit'] = confirmed_exit(desktop, proof['launcher_exit'])
            captured = proof['captured'] = {}
            for name in (*EVIDENCE, 'desktop.txt', 'client.log'):
                if name in EVIDENCE and (profile / name).is_file():
                    shutil.copyfile(profile / name, evidence / name)
                if (evidence / name).is_file():
                    captured[name] = sha(evidence / name)
            require(proof['jvm_exit'] == 0 and all(name in captured for name in EVIDENCE)
                    and not any((profile / 'crash-reports').glob('*.txt')),
                    f'Incomplete client: exit={proof["jvm_exit"]}; inspect {log}')
            with (evidence / 'contact.png').open('rb') as png:
                header = png.read(24)
            require(len(header) == 24 and header.startswith(b'\x89PNG\r\n\x1a\n') and header[12:16] == b'IHDR'
                    and struct.unpack('>II', header[16:24]) == (3 * EDGE, 2 * EDGE), 'Incomplete contact sheet')
            proof['observed'] = verify(json.loads((evidence / 'result.json').read_text(encoding='utf-8')),
                                       (evidence / 'frames.rgb').read_bytes(), proof['run_id'])
            proof['verdict'] = 'PASS'
        except (AssertionError, BadZipFile, OSError, ValueError, KeyError, TypeError, IndexError, subprocess.TimeoutExpired) as failure:
            proof['error'] = str(failure)
        finally:
            STOCK['write_json'](evidence / 'session.json', proof)
        print(f'{proof["verdict"]}: {evidence / "session.json"}')
        return int(proof['verdict'] != 'PASS')
    finally:
        if not attempted or proof['jvm_exit'] is not None:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Private JVM exit unconfirmed; retained slot {root}', file=sys.stderr)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'pack', 'scratch'):
        cli.add_argument('--' + name, type=Path, required=True)
    for name in ('port', 'probe'):
        cli.add_argument(f'--expect-{name}-sha256', required=True)
    cli.add_argument('--evidence-name', required=True, help='Fresh bee-geometry-pack-* receipt basename')
    cli.add_argument('--check-only', action='store_true', help='Verify input bytes and SRG JARs; use no slot or JVM')
    args = cli.parse_args()
    if not re.fullmatch(r'bee-geometry-pack-[a-z0-9-]+', args.evidence_name):
        cli.error('Expected a simple bee-geometry-pack-* receipt basename')
    try:
        paths, hashes = inputs(args)
        if args.check_only:
            print('Pinned Forge, official FFD, resource pack and SRG JARs verified; no client or slot used')
            return 0
        require(os.name == 'nt', 'Requires the existing Windows private desktop launcher')
        return run(args, paths, hashes)
    except (AssertionError, BadZipFile, OSError, KeyError, ValueError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
