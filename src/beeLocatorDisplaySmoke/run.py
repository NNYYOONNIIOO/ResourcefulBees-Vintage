"""Stock SRG Bee Locator display witness; one authorized Windows runtime slot only."""
import argparse
import json
import math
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
DESKTOP = SRC / 'smoke/tools/win_private_desktop.py'
LOG4J = SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
PROBE_CLASS = 'local/rb112/locatordisplay/BeeLocatorDisplayProbe.class'
PROBE_JAR = 'rb-locator-display-probe.jar'
PLAN = ('row-full', 'row-clipped', 'hud-bound')
RESULT = 'locator-display-result.json'
ARTIFACTS = (RESULT, *(name + '.png' for name in PLAN))
RENDERER = 'com.teamresourceful.resourcefulbees.client.RenderResourcefulBee'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def inputs(args):
    files = {name: getattr(args, name).resolve(strict=True)
             for name in ('java', 'gradle_home', 'installer', 'ffd_jar', 'port_jar', 'probe_jar')}
    hashes = {name: sha(path) for name, path in files.items() if name != 'gradle_home'}
    STOCK['pinned_ffd'](files['ffd_jar'])
    for key, pin in (('installer', FORGE_SHA), ('port_jar', args.expect_port_sha256), ('probe_jar', args.expect_probe_sha256)):
        require(hashes[key] == pin.lower(), f'{key}: expected {pin}, found {hashes[key]}')
    with ZipFile(files['port_jar']) as port, ZipFile(files['probe_jar']) as probe:
        # No candidate-method requirement: the same fixture must reach the real R60 draws.
        require(PROBE_CLASS not in port.namelist()
                and b'FMLCorePluginContainsFMLMod: true' in port.read('META-INF/MANIFEST.MF')
                and b'func_77659_a' in port.read('com/teamresourceful/resourcefulbees/locator/BeeLocatorItem.class'),
                'Expected stock SRG production, without test classes')
        require(all(key in probe.read(PROBE_CLASS) for key in (b'rb112.locatorDisplay.runId', b'func_71410_x', b'func_71371_a'))
                and all(n.startswith(('META-INF/', 'local/rb112/locatordisplay/')) or n in ('local/', 'local/rb112/')
                        for n in probe.namelist()),
                'Expected standalone locatorDisplaySrgProbeJar, not an MCP probe')
    return files, hashes


def verify(witness, run_id):
    require(witness['run_id'] == run_id and witness.get('gpu') and witness['stage'] == 'FINISH' and not witness.get('error'),
            f'Incomplete GPU session: {witness.get("stage")} {witness.get("error", "")}')
    frames = witness['frames']
    require(tuple(row['name'] for row in frames) == PLAN, 'Missing or reordered native frames')
    require(witness['binding_bee'] == 'resourcefulbees:icy_bee' and witness['binding_biome'] == 'minecraft:ice_flats'
            and witness.get('action') and {'resourcefulbees:coal_bee', 'resourcefulbees:icy_bee'}.issubset(witness['offered']),
            'Missing actual Ice Plains chooser and Icy binding')
    problems = []
    for row in frames:
        name = row['name']
        hud = name == 'hud-bound'
        draw = row['draw']
        if not draw or draw['renderer'] != RENDERER or draw['bee'] != f'resourcefulbees:{"icy" if hud else "coal"}_bee':
            problems.append(f'{name}: missing detached registered draw')
            continue
        if not isinstance(draw.get('samples_passed'), int) or draw['samples_passed'] <= 0:
            problems.append(f'{name}: no actual passing renderer samples')
        display_width, display_height = row['framebuffer']
        factor = row['gui_scale']
        require(factor > 0 and display_width > 0 and display_height > 0, 'Invalid framebuffer/scale')
        if hud:
            x, y, width, height = 5, 5, 35, 40
            top, bottom, fill = 5, 45, .75
        else:
            x, y = row['row_origin']
            width, height, fill = 30, 30, .5
            top, bottom = row['list_bounds']
            if name == 'row-full':
                require(top <= y < y + height <= bottom, 'Coal not fully visible before scroll')
            else:
                require(top - y == 10 and y + height <= bottom and row['row_origin'][0] == frames[0]['row_origin'][0]
                        and frames[0]['row_origin'][1] - y == row['scroll'] - frames[0]['scroll'],
                        'Not the same partially clipped Coal row')
        vis_top, vis_bottom = max(top, y), min(bottom, y + height)
        expected_clip = [x * factor, display_height - vis_bottom * factor, width * factor, (vis_bottom - vis_top) * factor]
        if draw.get('scissor') != expected_clip:
            problems.append(f'{name}: scissor {draw.get("scissor")} != {expected_clip}')
        entity_box = draw['entity_box']
        nominal_box = (.525, .45) if hud else (.7, .6)
        require(len(entity_box) == 2 and all(math.isclose(v, ref, abs_tol=.001) for v, ref in zip(entity_box, nominal_box)),
                f'{name}: unexpected Coal/Icy collision box {entity_box}')
        scale = min(width, height) * fill / max(entity_box)
        diag = scale / math.sqrt(2)
        # OpenGL stores columns. The screen-space y and the rotation are not pixels of the resulting bee.
        indices = {0: diag, 1: 0, 2: -diag, 4: 0, 5: -scale, 6: 0, 8: diag, 9: 0, 10: diag,
                   12: x + width / 2, 13: y + height / 2 + entity_box[1] / 2 * scale}
        matrix = draw['modelview']
        if len(matrix) != 16 or not all(math.isclose(matrix[i], v, abs_tol=.04) for i, v in indices.items()):
            problems.append(f'{name}: wrong model-view scale/orientation/centre (y-axis={matrix[5] if len(matrix) == 16 else None})')
    require(not problems, '; '.join(problems))


def png_dimensions(path):
    with path.open('rb') as file:
        prefix = file.read(24)
    require(len(prefix) == 24 and prefix[:8] == b'\x89PNG\r\n\x1a\n' and prefix[12:16] == b'IHDR', f'Not PNG: {path.name}')
    return list(struct.unpack('>II', prefix[16:24]))


def verify_artifacts(evidence, run_id):
    witness = json.loads((evidence / RESULT).read_text(encoding='utf-8'))
    verify(witness, run_id)
    for frame in witness['frames']:
        require(png_dimensions(evidence / (frame['name'] + '.png')) == frame['framebuffer'], 'Raw PNG dimensions changed')


def stage(root, files, session):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for key, name in (('port_jar', 'resourcefulbees.jar'), ('ffd_jar', STOCK['FFD_FILE']), ('probe_jar', PROBE_JAR)):
        require(sha(STOCK['stage'](files[key], mods, name)) == session['sha256'][key], f'{key}: staged input changed')
    (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\nfullscreen:false\npauseOnLostFocus:false\n'
                                         'fboEnable:true\nsoundCategory_master:0.0\nrenderDistance:3\nmaxFps:30\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](files['gradle_home'], files['installer'], profile)
    local = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
             **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
             'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                  '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1'}
    command = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               f'-Dlog4j.configurationFile={LOG4J.as_uri()}', '-Dfile.encoding=UTF-8',
               f'-Drb112.locatorDisplay.runId={session["run_id"]}', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBLocatorDisplay', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
               '--assetIndex', index, '--uuid', '6966c8426df343b6842eb2f3d52c28bdc', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
               '--width', '854', '--height', '480']
    spec = root / 'launch.json'
    STOCK['write_json'](spec, dict(executable=str(files['java']), cwd=str(profile), args=command, environment=local))
    return profile, spec


def confirmed_exit(text, launcher_exit):
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', text, re.MULTILINE)
    pid = re.search(r'^Private child PID: ([1-9]\d*)$', text, re.MULTILINE)
    last = re.search(r'^Private child exit: (\d+)$', text, re.MULTILINE)
    if not (layout and pid and last):
        return None, None
    code = int(last[1])
    if (code == 259 or code != (launcher_exit & 0xffffffff)
            or layout[1].casefold() == layout[2].rsplit('\\', 1)[-1].casefold()):
        return int(pid[1]), None
    return int(pid[1]), code


def launch(args, files, hashes):
    scratch = args.scratch.resolve(strict=True)
    expected_scratch = SRC.parents[2] / 'work' / 'forge-validation' / 'run'
    require(scratch == expected_scratch, f'Use the canonical slot parent: {expected_scratch}')
    evidence = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.evidence_name
    require(not evidence.exists(), f'Receipt exists: {evidence}')
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    session = dict(verdict='FAIL', forge=STOCK['FORGE'], ffd=f'{STOCK["FFD_VERSION"]} / {STOCK["FFD_FILE_ID"]}',
                   run_id=uuid4().hex, inputs={key: str(path) for key, path in files.items()}, sha256=hashes,
                   pid=None, launcher_exit=None, jvm_exit=None, captured={})
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, files, session)
            desktop, log = evidence / 'desktop.txt', evidence / 'client.log'
            env = {key: val for key, val in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            for key in ('TMP', 'TEMP', 'TMPDIR'):
                env[key] = str(root / 'tmp')
            with desktop.open('xb') as out:
                attempted = True
                session['launcher_exit'] = subprocess.run([sys.executable, '-B', str(DESKTOP), str(spec), str(log)], cwd=root,
                        env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                        timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            session['pid'], session['jvm_exit'] = confirmed_exit(desktop.read_text(encoding='utf-8', errors='replace'),
                                                                session['launcher_exit'])
            for name in ARTIFACTS:
                if (profile / name).is_file():
                    with (profile / name).open('rb') as source, (evidence / name).open('xb') as copy:
                        shutil.copyfileobj(source, copy)
            require(session['jvm_exit'] == 0 and all((evidence / name).is_file() for name in ARTIFACTS)
                    and not any((profile / 'crash-reports').glob('*.txt')), f'Incomplete client: inspect {log}')
            verify_artifacts(evidence, session['run_id'])
            session['verdict'] = 'CAPTURED_REVIEW_REQUIRED'
        except (AssertionError, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as error:
            session['error'] = str(error)
        finally:
            for name in (*ARTIFACTS, 'desktop.txt', 'client.log'):
                if (evidence / name).is_file():
                    session['captured'][name] = sha(evidence / name)
            STOCK['write_json'](evidence / 'session.json', session)
        print(f'{session["verdict"]}: {evidence / "session.json"}')
        return int(session['verdict'] == 'FAIL')
    finally:
        if not attempted or session['jvm_exit'] is not None:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Private JVM exit unconfirmed; retained slot {root}', file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'ffd-jar', 'port-jar', 'probe-jar', 'scratch'):
        parser.add_argument('--' + name, required=True, type=Path)
    for name in ('port', 'probe'):
        parser.add_argument(f'--expect-{name}-sha256', required=True)
    parser.add_argument('--evidence-name', required=True)
    parser.add_argument('--check-only', action='store_true')
    args = parser.parse_args()
    if not re.fullmatch(r'locator-display-[a-z0-9-]+', args.evidence_name):
        parser.error('Expected a fresh locator-display-* receipt basename')
    try:
        files, hashes = inputs(args)
        if args.check_only:
            print('Pinned stock Forge, official FFD, release and SRG sidecar verified; no slot or game used')
            return 0
        require(os.name == 'nt', 'Requires the existing Windows private desktop helper')
        return launch(args, files, hashes)
    except (AssertionError, BadZipFile, OSError, ValueError, KeyError) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
