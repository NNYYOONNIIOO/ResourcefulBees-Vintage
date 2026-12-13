"""Run only the Courier/FFD ground-shadow witness on the stock Forge slot."""
import argparse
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

SRC = Path(__file__).resolve().parents[3]
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
LAUNCHER = SRC / 'smoke/tools/win_private_desktop.py'
LOG4J = SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
R54_SHA = '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'
PACKAGE = 'local/rb112/beerender/shadow/'
PROBE = PACKAGE + 'BeeWorldShadowProbe.class'
RENDERER = 'com/teamresourceful/resourcefulbees/client/RenderResourcefulBee.class'
LANES = (
    ('resourcefulbees:courier_bee', 'com.teamresourceful.resourcefulbees.client.RenderResourcefulBee'),
    ('farmers_future_delight:bee', 'xy177.farmersfuturedelight.client.render.RenderBee'),
)
EDGE = 192
MATTE = bytes([204]) * 3
FRAME_SIZE = EDGE * EDGE * 3
EVIDENCE = ('result.json', 'contact.png', 'frames.rgb')


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def inputs(args):
    paths = {name: getattr(args, name).resolve(strict=True)
             for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar')}
    hashes = {name: sha(path) for name, path in paths.items() if name != 'gradle_home'}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    for key, expected in (('installer', FORGE_SHA), ('port_jar', args.expect_port_sha256.lower()),
                          ('probe_jar', args.expect_probe_sha256.lower())):
        require(hashes[key] == expected, f'{key}: expected SHA-256 {expected}, got {hashes[key]}')
    require(args.mode != 'r54-baseline' or hashes['port_jar'] == R54_SHA,
            'The R54 control requires the exact archived R54 release')
    with ZipFile(paths['port_jar']) as port, ZipFile(paths['probe_jar']) as probe:
        require(not any(name.startswith(PACKAGE) for name in port.namelist())
                and b'func_77041_b' in port.read(RENDERER)
                and b'FMLCorePluginContainsFMLMod: true' in port.read('META-INF/MANIFEST.MF'),
                'Expected a stock SRG Resourceful Bees release without the sidecar')
        bytecode = probe.read(PROBE)
        require(all(name in bytecode for name in (b'func_71410_x', b'func_188391_a', b'func_72838_d',
                                                  b'rb112.beeWorldShadow.runId'))
                and all(name.startswith(PACKAGE) or name == 'META-INF/MANIFEST.MF'
                        for name in probe.namelist() if not name.endswith('/')),
                'Expected only the reobfuscated beeWorldShadowSrgProbeJar')
    return paths, hashes


def stage(root, paths, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port_jar', 'resourcefulbees.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                      ('probe_jar', 'rb-bee-world-shadow-probe.jar')):
        require(sha(STOCK['stage'](paths[key], mods, name)) == proof['sha256'][key], f'{key}: staged JAR changed')
    (profile / '.bee-world-shadow-fixture').touch(exist_ok=False)
    (profile / 'options.txt').write_text(
        'lang:en_us\nguiScale:1\nfullscreen:false\npauseOnLostFocus:false\nfboEnable:true\n'
        'entityShadows:true\nsoundCategory_master:0.0\nrenderDistance:3\nmaxFps:30\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
             'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}
    args = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
            f'-Dlog4j.configurationFile={LOG4J.as_uri()}', '-Dfile.encoding=UTF-8',
            f'-Drb112.beeWorldShadow.runId={proof["run_id"]}', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBWorldShadow', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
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
    require(witness['protocol'] == 'rb112-bee-world-shadow/v1' and witness['run_id'] == run_id
            and witness['integrated_remote'] is True and witness['gpu'], 'Not this real integrated GPU session')
    require(witness['edge'] == EDGE and witness['matte'] == MATTE[0]
            and len(raw) == len(LANES) * 3 * FRAME_SIZE, 'Incorrect GPU readback dimensions')
    rows = witness['lanes']
    require(tuple((row['type'], row['renderer']) for row in rows) == LANES, 'Wrong tracked bees or live renderers')
    require(len({row['entity_id'] for row in rows}) == len({row['uuid'] for row in rows}) == 2, 'Duplicate entity witness')
    stats = {}
    for i, row in enumerate(rows):
        bee = row['type']
        require(row['options'] == [False, True, False] and row['manager_shadows'] is True and row['client_tick'] >= 3
                and row['light'] >= 10 and 0 <= row['distance2'] < 100 and abs(row['height'] - .75) < .01,
                f'{bee}: invalid option sequence, remote state, floor light or camera')
        offset = i * 3 * FRAME_SIZE
        off, on, off_again = (raw[offset + j * FRAME_SIZE:offset + (j + 1) * FRAME_SIZE] for j in range(3))
        require(off == off_again, f'{bee}: two shadow-off frames differ; cannot isolate the setting')
        require(all(frame[:3] == frame[-3:] == MATTE for frame in (off, on)), f'{bee}: incorrect corner clear color')
        off_count = on_count = added = changed = 0
        for at in range(0, FRAME_SIZE, 3):
            before, after = off[at:at + 3], on[at:at + 3]
            off_count += before != MATTE
            on_count += after != MATTE
            if before == after:
                continue
            changed += 1
            y, x = divmod(at // 3, EDGE)
            # Projection of the floor beneath the adult bee (+ a few pixels of margin).
            require(54 <= x <= 138 and 86 <= y <= 155 and all(a <= b for b, a in zip(before, after)),
                    f'{bee}: non-shadow change at ({x}, {y}) from {before.hex()} to {after.hex()}')
            added += before == MATTE
        require(100 <= off_count < EDGE * EDGE // 2, f'{bee}: no isolated visible model with shadows off ({off_count} pixels)')
        stats[bee] = dict(off_pixels=off_count, on_pixels=on_count, added_shadow_pixels=added, changed_pixels=changed)
    return stats


def check_mode(stats, mode):
    courier, ffd = (stats[bee] for bee, _ in LANES)
    require(ffd['added_shadow_pixels'] >= 16, f'FFD control did not cast a real shadow: {ffd}')
    if mode == 'r54-baseline':
        require(courier['added_shadow_pixels'] >= 16, f'R54 Courier did not reproduce its ground shadow: {courier}')
    else:
        require(courier['changed_pixels'] == 0, f'Candidate Courier still changes when shadow is enabled: {courier}')


def run(args, paths, hashes):
    scratch = args.scratch.resolve(strict=True)
    evidence = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.evidence_name
    require(not evidence.exists(), f'Receipt already exists: {evidence}')
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    proof = dict(verdict='FAIL', mode=args.mode, forge=STOCK['FORGE'], ffd=f'{STOCK["FFD_VERSION"]} / {STOCK["FFD_FILE_ID"]}',
                 run_id=uuid4().hex, inputs={key: str(path) for key, path in paths.items()}, sha256=hashes,
                 launcher_exit=None, jvm_exit=None)
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, paths, proof)
            desktop, log = evidence / 'desktop.txt', evidence / 'client.log'
            env = {key: value for key, value in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            with desktop.open('xb') as out:
                attempted = True
                # The shared launcher waits up to 420 s, then up to 30 s for child termination.
                proof['launcher_exit'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                    timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            proof['jvm_exit'] = confirmed_exit(desktop, proof['launcher_exit'])
            captured = proof['captured'] = {}
            for name in EVIDENCE:
                if (profile / name).is_file():
                    shutil.copyfile(profile / name, evidence / name)
                    captured[name] = sha(evidence / name)
            require(proof['jvm_exit'] == 0 and len(captured) == len(EVIDENCE) and not any((profile / 'crash-reports').glob('*.txt')),
                    f'Incomplete real client: exit={proof["jvm_exit"]}; inspect {log}')
            with (evidence / 'contact.png').open('rb') as png:
                header = png.read(24)
            require(len(header) == 24 and header.startswith(b'\x89PNG\r\n\x1a\n') and header[12:16] == b'IHDR'
                    and struct.unpack('>II', header[16:24]) == (3 * EDGE, 2 * EDGE), 'Incomplete contact sheet')
            proof['pixels'] = verify(json.loads((evidence / 'result.json').read_text(encoding='utf-8')),
                                     (evidence / 'frames.rgb').read_bytes(), proof['run_id'])
            check_mode(proof['pixels'], args.mode)
            proof['verdict'] = 'CONTROL_PASS' if args.mode == 'r54-baseline' else 'PASS'
        except (AssertionError, BadZipFile, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as failure:
            proof['error'] = str(failure)
        finally:
            STOCK['write_json'](evidence / 'session.json', proof)
        print(f'{proof["verdict"]}: {evidence / "session.json"}')
        return int(proof['verdict'] == 'FAIL')
    finally:
        if not attempted or proof['jvm_exit'] is not None:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Private JVM exit unconfirmed; retained slot {root}', file=sys.stderr)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        cli.add_argument('--' + name, type=Path, required=True)
    for name in ('port', 'probe'):
        cli.add_argument(f'--expect-{name}-sha256', required=True)
    cli.add_argument('--mode', choices=('candidate', 'r54-baseline'), required=True)
    cli.add_argument('--evidence-name', required=True, help='Fresh bee-world-shadow-* receipt basename')
    cli.add_argument('--check-only', action='store_true', help='Verify hashes and SRG JARs; do not use the slot or JVM')
    args = cli.parse_args()
    if not re.fullmatch(r'bee-world-shadow-[a-z0-9-]+', args.evidence_name):
        cli.error('Expected a simple bee-world-shadow-* receipt basename')
    try:
        paths, hashes = inputs(args)
        if args.check_only:
            print('Pinned Forge installer, official FFD, SRG release and sidecar verified; no slot or JVM used')
            return 0
        require(os.name == 'nt', 'Requires the existing Windows private desktop launcher')
        return run(args, paths, hashes)
    except (AssertionError, BadZipFile, OSError, KeyError, ValueError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
