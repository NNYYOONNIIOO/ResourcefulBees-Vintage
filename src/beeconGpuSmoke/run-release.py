"""Single stock private-client Beecon GPU run; default paths use the existing validation slot."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

from contract import (ARCHIVES, EVIDENCE, JAVA_SHA, JAVA_VERSION, PROBE, PROTOCOL,
                      child_exit, digest, inspect, release_pins, require, write_png)

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
TOOLS = HERE.parent / 'smoke/tools'
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(TOOLS / 'runtime_slot.py'))
LAUNCHER = TOOLS / 'win_private_desktop.py'
ENTRY = 'local/rb112/beecongpu/BeeconGpuProbe.class'
WORLD = 'RBBeeconGpuWest'


def preflight(root, mode, java, cache):
    require(root == VALIDATION.resolve(strict=True), 'Use the existing Forge validation root')
    archive, _ = ARCHIVES[mode]
    inputs = root / 'inputs'
    paths = {'port': inputs / archive, 'probe': inputs / PROBE, 'installer': inputs / 'forge-installer.jar',
             'ffd': inputs / 'maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'}
    pins = {k: digest(p) for k, p in paths.items()}
    pins['java'] = digest(java)
    require(pins['java'] == JAVA_SHA, 'Use the pinned stock Java 8u202 executable')
    require(pins == release_pins(mode), 'Pinned runtime input mismatch')
    STOCK['pinned_ffd'](paths['ffd'])
    with ZipFile(paths['probe']) as jar:
        require(set(jar.namelist()) == {ENTRY, 'META-INF/MANIFEST.MF'} and all(token in jar.read(ENTRY) for token in
                (b'func_192854_a', b'func_180501_a', b'glReadPixels', b'rb112-beecon-gpu/v1')), 'Not the SRG GPU sidecar')
    for path in (java, cache, LAUNCHER, root / 'run'):
        path.resolve(strict=True)
    return paths, pins


def launch(active, java, cache, paths, session):
    client, home, tmp = (active / name for name in ('client', 'home', 'tmp'))
    mods = client / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}}
    env.update(local)
    jvm = ['-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}']
    version = subprocess.run([str(java), *jvm, '-version'], capture_output=True,
                             timeout=20, cwd=active, env=env, creationflags=subprocess.CREATE_NO_WINDOW)
    lines = version.stderr.decode('utf-8', errors='replace').splitlines()
    require(version.returncode == 0 and lines and lines[0] == JAVA_VERSION, 'Expected stock Java 8u202')
    session['java_version'] = lines[0]
    for name, source in (('resourcefulbees-port.jar', 'port'), (STOCK['FFD_FILE'], 'ffd'), (PROBE, 'probe')):
        staged = STOCK['stage'](paths[source], mods, name, reuse_input=source == 'ffd')
        require(digest(staged) == session['sha256'][source], f'Wrong staged {source}')
    (client / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                        'mipmapLevels:0\nfboEnable:true\nanaglyph3d:false\nrenderDistance:4\n'
                                        'resourcePacks:[]\nincompatibleResourcePacks:[]\n', encoding='utf-8')
    (client / '.rb-beecon-gpu').touch(exist_ok=False)
    cp, natives, assets, index, forge = STOCK['organize'](cache, paths['installer'], client)
    args = [*jvm, '-Xmx2G', '-XX:ActiveProcessorCount=4', '-Dfile.encoding=UTF-8',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
            '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Drb.beeconGpu.runId={session["run_id"]}',
            '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBBeeconGPU', '--version', forge['id'],
            '--gameDir', str(client), '--assetsDir', str(assets), '--assetIndex', index, '--width', '854', '--height', '480',
            '--uuid', 'b9936ab572e34282a483e4e33fc50afa', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = active / 'launch.json'
    STOCK['write_json'](spec, {'executable': str(java), 'args': args, 'cwd': str(client), 'environment': local})
    with (active / 'desktop.txt').open('xb') as desktop:
        session['launch_attempted'] = True
        session['exit_code'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(active / 'client.log')],
            cwd=active, env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
            timeout=485, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def archive(active, output, session):
    client = active / 'client'
    launched = session['launch_attempted']
    desktop = active / 'desktop.txt'
    text = desktop.read_text(encoding='utf-8', errors='replace') if desktop.exists() else ''
    session['child_exit_confirmed'] = child_exit(text, session['exit_code'])
    for name in ('desktop.txt', 'client.log'):
        path = active / name
        if path.is_file():
            shutil.copyfile(path, output / name)
    for name in EVIDENCE:
        path = client / name
        if path.is_file():
            shutil.copyfile(path, output / name)
    session['saved_world'] = (client / 'saves' / WORLD / 'level.dat').is_file()
    if not launched or not session['child_exit_confirmed']:
        raise ValueError('Private JVM exit not confirmed' if launched else 'No private JVM was launched')
    require(session['exit_code'] == 0, f'Private child exit was {session["exit_code"]}')
    require(session['saved_world'], 'No real integrated save was created')
    log = (output / 'client.log').read_text(encoding='utf-8', errors='replace')
    require(log.count('RB_BEEcon_GPU OBSERVED ' + session['run_id']) == 1 and 'RB_BEEcon_GPU FAILED' not in log,
            'No matching client completion token; see preserved client.log')
    session['marker'] = inspect(output, session['run_id'], session['mode'])
    write_png(output / 'west.png', (output / 'west.rgb').read_bytes())
    session['evidence_sha256'] = {name: digest(output / name) for name in (*EVIDENCE, 'west.png', 'desktop.txt', 'client.log')}
    session['passed'] = True


def run(args):
    root = args.validation_root.resolve(strict=True)
    java = args.java.resolve(strict=True)
    cache = args.gradle_home.resolve(strict=True)
    paths, pins = preflight(root, args.mode, java, cache)
    if args.preflight_only:
        print(f'PIN OK {args.mode} port={pins["port"]} probe={pins["probe"]} (no slot/JVM)')
        return 0
    require(os.name == 'nt', 'Use the existing Windows private runner')
    shared = (root / 'run').resolve(strict=True)
    require(shared == root / 'run', 'Refusing a relocated runtime parent')
    name = args.receipt_name or f'beecon-gpu-ffd171-{args.mode}-west-8u202'
    require(re.fullmatch(r'beecon-gpu-[a-z0-9-]{2,80}', name), 'Invalid new receipt directory name')
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / name
    require(not output.exists() and not output.is_symlink(), f'Use a new receipt directory, already exists: {output}')
    active, identity = SLOT['reserve_runtime'](shared)
    session = dict(protocol=PROTOCOL, run_id=uuid4().hex, mode=args.mode, sha256=pins, forge=STOCK['FORGE'],
                   ffd_file=STOCK['FFD_FILE_ID'], runtime=str(active), launch_attempted=False, exit_code=None,
                   passed=False, child_exit_confirmed=False, error=None)
    published = False
    try:
        output.mkdir()
        try:
            launch(active, java, cache, paths, session)
        except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as e:
            session['error'] = f'{type(e).__name__}: {e}'
        try:
            archive(active, output, session)
        except (ValueError, OSError, KeyError, TypeError) as e:
            session['error'] = session['error'] or f'{type(e).__name__}: {e}'
        removable = not session['launch_attempted'] or session['child_exit_confirmed']
        session['runtime_policy'] = 'discard_after_receipt' if removable else 'retain_until_exit_confirmed'
        with (output / 'receipt.json').open('x', encoding='utf-8', newline='\n') as out:
            json.dump(session, out, indent=2, sort_keys=True)
            out.write('\n')
        published = True
    finally:
        if published and (not session['launch_attempted'] or session['child_exit_confirmed']):
            SLOT['discard_runtime'](shared, active, identity)
        else:
            print(f'Kept diagnostics or unresolved JVM at {active}', file=sys.stderr)
    print(f'{"PASS" if session["passed"] else "FAIL"} BEEcon GPU WEST {args.mode}: {output / "receipt.json"}')
    return 0 if session['passed'] else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True)
    parser.add_argument('--mode', choices=ARCHIVES, required=True)
    parser.add_argument('--java', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--preflight-only', action='store_true')
    parser.add_argument('--receipt-name', help='fresh optional beecon-gpu-* evidence directory basename')
    try:
        raise SystemExit(run(parser.parse_args()))
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError) as e:
        parser.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    main()
