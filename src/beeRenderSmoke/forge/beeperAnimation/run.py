"""Launch the isolated Beeper texture-tick witness on the stock Forge slot."""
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
PACKAGE = 'com/teamresourceful/resourcefulbees/client/'
PROBE = PACKAGE + 'BeeperAnimationProbe.class'
ATLAS = 'assets/resourcefulbees/textures/entity/creeper/creeper_bee'
PACK = 'beeper-still.zip'
BUNDLED = {
    0: 'f1a46e1179d1b664c64a88c1223899455167aa7370a8ce10499a9b380fb07306',
    5: '2630bdba4c5affc7c4d4035bc9546189f0bae46c80406d31437791f6be0db76e',
    10: 'ef446d6db8eac41daff36dc7ca47a67481564b413779cdf8c7eb29b4fba254cd',
    20: 'f1a46e1179d1b664c64a88c1223899455167aa7370a8ce10499a9b380fb07306',
}
PLAN = (('calm-before', 0), *(('bundled', tick) for tick in BUNDLED), ('static', 0), ('static', 10),
        ('restored', 0), ('restored', 10), ('calm-after', 10))


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def inputs(args):
    files = {name: getattr(args, name).resolve(strict=True)
             for name in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar')}
    hashes = {name: sha(path) for name, path in files.items() if name != 'gradle_home'}
    STOCK['pinned_ffd'](files['ffd_jar'])
    for key, expected in (('installer', FORGE_SHA), ('port_jar', args.expect_port_sha256.lower()),
                          ('probe_jar', args.expect_probe_sha256.lower())):
        require(hashes[key] == expected, f'{key}: expected SHA-256 {expected}, got {hashes[key]}')
    with ZipFile(files['port_jar']) as port, ZipFile(files['probe_jar']) as probe:
        require(PROBE not in port.namelist() and b'func_77041_b' in port.read(PACKAGE + 'RenderResourcefulBee.class')
                and b'FMLCorePluginContainsFMLMod: true' in port.read('META-INF/MANIFEST.MF'),
                'Expected a reobfuscated release with no Beeper probe bundled')
        # Accept both old and fixed releases; the negative must be measured, not refused by preflight.
        for suffix in ('.png', '_angry.png', '_angry.png.mcmeta'):
            path = ATLAS + suffix
            require(port.read(path) == (SRC.parent / 'upstream/26.3/main' / path).read_bytes(),
                    f'Release asset differs from the pin: {path}')
        bytecode = probe.read(PROBE)
        require(all(name in bytecode for name in (b'func_71410_x', b'func_110581_b', b'func_110436_a',
                                                   b'func_188391_a', b'rb112.beeperAnimation.runId'))
                and not any(name.startswith('assets/') for name in probe.namelist()),
                'Expected only the reobfuscated beeperAnimationSrgProbeJar without assets')
    return files, hashes


def stage(root, files, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port_jar', 'resourcefulbees.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                      ('probe_jar', 'rb-beeper-animation-probe.jar')):
        require(sha(STOCK['stage'](files[key], mods, name)) == proof['sha256'][key], f'{key}: staged JAR changed')
    resourcepacks = profile / 'resourcepacks'
    resourcepacks.mkdir()
    with ZipFile(resourcepacks / PACK, 'x') as pack:
        pack.writestr('pack.mcmeta', '{"pack":{"pack_format":3,"description":"Beeper still control"}}')
        with ZipFile(mods / 'resourcefulbees.jar') as port:
            pack.writestr(ATLAS + '_angry.png', port.read(ATLAS + '.png'))  # Intentionally no .mcmeta.
    proof['pack_sha256'] = sha(resourcepacks / PACK)
    (profile / '.beeper-animation-fixture').touch(exist_ok=False)
    (profile / 'options.txt').write_text('lang:en_us\nguiScale:1\nfullscreen:false\npauseOnLostFocus:false\n'
                                         'fboEnable:true\nsoundCategory_master:0.0\nrenderDistance:3\nmaxFps:30\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](files['gradle_home'], files['installer'], profile)
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
             'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}
    command = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               f'-Dlog4j.configurationFile={LOG4J.as_uri()}', '-Dfile.encoding=UTF-8',
               f'-Drb112.beeperAnimation.runId={proof["run_id"]}', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBBeeperFrames', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
               '--assetIndex', index, '--uuid', '6966c8426df343b6842eb2f3d52c28bdc', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
               '--width', '800', '--height', '600']
    spec = root / 'launch.json'
    STOCK['write_json'](spec, dict(executable=str(files['java']), cwd=str(profile), args=command, environment=local))
    return profile, spec


def confirmed_exit(log, launcher_exit):
    text = (SLOT['log_tail'](log) or '').replace('\r\n', '\n')
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', text, re.MULTILINE)
    pid = re.search(r'^Private child PID: [1-9]\d*$', text, re.MULTILINE)
    exit_line = re.search(r'^Private child exit: (\d+)$', text, re.MULTILINE)
    if not (layout and pid and exit_line):
        return None
    code = int(exit_line[1])
    if code == 259 or code != (launcher_exit & 0xffffffff) or layout[1].casefold() == layout[2].rsplit('\\', 1)[-1].casefold():
        return None
    return code


def verify(witness, run_id):
    require(witness['run_id'] == run_id and bool(witness['gpu']), 'Not this private GPU session')
    samples = witness['samples']
    require(tuple((row['phase'], row['tick']) for row in samples) == PLAN, 'Missing/reordered client tick samples')
    calm = samples[0]['atlas_argb']
    renders = {}
    for row in samples:
        phase, tick = row['phase'], row['tick']
        label = f'{phase}/{tick}'
        expected = BUNDLED[tick] if phase in ('bundled', 'restored') else calm
        require((row['atlas_width'], row['atlas_height'], row['atlas_argb']) == (64, 64, expected),
                f'{label}: expected 64x64 ARGB {expected}; observed {row["atlas_width"]}x{row["atlas_height"]} {row["atlas_argb"]}')
        require((row['pack'] == PACK) == (phase == 'static') and bool(row['pack']), f'{label}: wrong resource pack')
        tickable = not phase.startswith('calm-')
        require(row['tickable'] is tickable and row['same_angry_object'] is tickable, f'{label}: wrong native texture object')
        for route in ('world', 'preview'):
            require(100 < row[route + '_pixels'] < 224 * 224 and re.fullmatch(r'[0-9a-f]{64}', row[route + '_argb']),
                    f'{label}: invalid {route} framebuffer')
        renders[phase, tick] = row
    for route in ('world_argb', 'preview_argb'):
        start = renders['bundled', 0][route]
        mid = renders['bundled', 5][route]
        end = renders['bundled', 10][route]
        require(len({start, mid, end}) == 3, f'{route}: not all animation frames are visible')
        require(start == renders['bundled', 20][route] == renders['restored', 0][route]
                and end == renders['restored', 10][route], f'{route}: loop/reload did not restore the same render')
        require(renders['static', 0][route] == renders['static', 10][route]
                == renders['calm-before', 0][route] == renders['calm-after', 10][route], f'{route}: static or calm render changed')


def run(args, files, hashes):
    scratch = args.scratch.resolve(strict=True)
    evidence = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.evidence_name
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    proof = dict(verdict='FAIL', forge=STOCK['FORGE'], ffd=f'{STOCK["FFD_VERSION"]} / {STOCK["FFD_FILE_ID"]}',
                 run_id=uuid4().hex, inputs={key: str(path) for key, path in files.items()}, sha256=hashes,
                 launcher_exit=None, jvm_exit=None)
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, files, proof)
            desktop, log = evidence / 'desktop.txt', evidence / 'client.log'
            env = {key: value for key, value in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            with desktop.open('xb') as out:
                attempted = True
                proof['launcher_exit'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                    timeout=420, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            proof['jvm_exit'] = confirmed_exit(desktop, proof['launcher_exit'])
            captured = {}
            for name in ('result.json', 'contact.png'):
                if (profile / name).is_file():
                    shutil.copyfile(profile / name, evidence / name)
                    captured[name] = sha(evidence / name)
            proof['captured'] = captured
            require(proof['jvm_exit'] == 0 and len(captured) == 2 and not any((profile / 'crash-reports').glob('*.txt')),
                    f'Incomplete real client: exit={proof["jvm_exit"]}; inspect {log}')
            with (evidence / 'contact.png').open('rb') as png:
                header = png.read(24)
            require(header.startswith(b'\x89PNG\r\n\x1a\n') and header[12:16] == b'IHDR'
                    and struct.unpack('>II', header[16:24]) == (608, 2440), 'Incomplete contact sheet')
            verify(json.loads((evidence / 'result.json').read_text(encoding='utf-8')), proof['run_id'])
            proof['verdict'] = 'PASS'
        except (AssertionError, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as failure:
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
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'scratch'):
        cli.add_argument('--' + name, type=Path, required=True)
    for name in ('port', 'probe'):
        cli.add_argument(f'--expect-{name}-sha256', required=True)
    cli.add_argument('--evidence-name', required=True, help='Fresh beeper-animation-* receipt basename')
    cli.add_argument('--check-only', action='store_true', help='Verify pinned inputs and SRG probe; do not use the slot')
    args = cli.parse_args()
    if not re.fullmatch(r'beeper-animation-[a-z0-9-]+', args.evidence_name):
        cli.error('Expected a simple beeper-animation-* receipt basename')
    try:
        files, hashes = inputs(args)
        if args.check_only:
            print('Pinned stock Forge, official FFD, release, assets and SRG sidecar verified; no slot or JVM used')
            return 0
        require(os.name == 'nt', 'Requires the existing Windows private desktop launcher')
        return run(args, files, hashes)
    except (AssertionError, BadZipFile, OSError, KeyError, ValueError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
