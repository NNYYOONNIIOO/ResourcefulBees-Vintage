"""Run the recipe-book pickup sidecar in the shared private stock Forge client slot."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

from contract import PROBE, RESULT, SENTINELS, parse_witness, verify_sidecar

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE.parent / 'smoke/tools/runtime_slot.py'))
FORGE = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
R54 = '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'
TOOLS = HERE.parent / 'smoke/tools'
INPUTS = ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar')


def preflight(args):
    paths = {name: getattr(args, name).resolve(strict=True) for name in INPUTS}
    paths['launcher'] = (TOOLS / 'win_private_desktop.py').resolve(strict=True)
    paths['scratch'] = args.scratch.resolve(strict=True)
    if paths['scratch'] != (HERE.parents[3] / 'work/forge-validation/run').resolve(strict=True):
        raise ValueError('Use the existing Forge validation run directory')
    pins = {name: STOCK['sha'](path, 'sha256') for name, path in paths.items() if path.is_file()}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    if (pins['installer'], pins['port_jar'], pins['probe_jar']) != (FORGE, args.expected_port_sha256, args.expected_probe_sha256):
        raise ValueError('Forge installer, production release, or exact sidecar hash disagrees with the pin')
    if (pins['port_jar'] == R54) != (args.mode == 'control'):
        raise ValueError('The control uses only the archived R54 artifact; the fixed run must not be R54')
    verify_sidecar(paths['probe_jar'])
    with ZipFile(paths['port_jar']) as jar:
        if (PROBE + '.class' in jar.namelist()
                or b'func_73863_a' not in jar.read('com/teamresourceful/resourcefulbees/client/GuiApiary.class')
                or 'assets/resourcefulbees/recipes/honey_bucket_to_bottles.json' not in jar.namelist()):
            raise ValueError('Expected a separate SRG release with the native crafting recipe')
    return paths, pins


def launch(root, paths, receipt):
    profile, home, temp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    temp.mkdir()
    env_delta = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    env_delta.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *env_delta}}
    env.update(env_delta)
    jvm = ['-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={temp}']
    version = subprocess.run([str(paths['java']), *jvm, '-version'], capture_output=True,
                             timeout=20, cwd=root, env=env, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode != 0 or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')
    for key, name in (('port_jar', 'resourcefulbees-port.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                      ('probe_jar', 'rb-recipe-book-probe.jar')):
        staged = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd_jar')
        if STOCK['sha'](staged, 'sha256') != receipt['sha256'][key]:
            raise ValueError(f'Staged JAR hash disagrees with input: {name}')
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n', encoding='utf-8')
    (profile / '.rb-recipe-book-pickup').touch(exist_ok=False)
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = [*jvm, '-Xmx2G', '-XX:ActiveProcessorCount=4', '-Dfile.encoding=UTF-8',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
               f'-Dnet.java.games.input.librarypath={natives}', '-Dresourcefulbees.smoke.recipeBookPickup=true',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBRecipeBookQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
               '--assetIndex', str(index), '--width', '854', '--height', '480',
               '--uuid', 'b329c3c7baa44ad1a5ac1cd889784b9d', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(paths['java']), 'cwd': str(profile), 'args': command,
                              'environment': env_delta})
    with (root / 'desktop.txt').open('xb') as desktop:
        receipt['launch_attempted'] = True
        receipt['exit_code'] = subprocess.run([sys.executable, '-B', str(paths['launcher']), str(spec),
                                               str(root / 'client.log')], cwd=root, env=env, stdin=subprocess.DEVNULL,
                                              stdout=desktop, stderr=subprocess.STDOUT, timeout=480,
                                              creationflags=subprocess.CREATE_NO_WINDOW).returncode


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join((desktop or '').splitlines()), re.MULTILINE)
    return code not in (None, 259) and exits == [str(code)]


def run(args):
    paths, pins = preflight(args)
    if args.preflight_only:
        print(f'PIN OK (no slot/JVM): Forge {STOCK["FORGE"]}, FFD {STOCK["FFD_VERSION"]}; '
              f'{args.mode} port={pins["port_jar"]} probe={pins["probe_jar"]}')
        return 0
    if os.name != 'nt' or not args.receipt_name:
        raise ValueError('Runtime requires Windows, the private launcher, and a new --receipt-name')
    shared = paths['scratch']
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    if output.exists() or output.is_symlink():
        raise FileExistsError(f'Use a new receipt name: {output}')
    root, identity = SLOT['reserve_runtime'](shared)
    receipt = {'probe': 'recipe-book-pickup', 'mode': args.mode, 'passed': False, 'expected': SENTINELS[args.mode],
               'forge': STOCK['FORGE'], 'ffd_file': STOCK['FFD_FILE_ID'], 'sha256': pins,
               'inputs': {name: str(path) for name, path in paths.items()},
               'runtime': str(root), 'launch_attempted': False, 'exit_code': None,
               'child_exit_confirmed': False, 'error': None}
    published = removable = False
    try:
        try:
            launch(root, paths, receipt)
        except (AssertionError, KeyError, OSError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as error:
            receipt['error'] = f'{type(error).__name__}: {error or "invalid stock client inputs"}'
        receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        receipt['child_exit_confirmed'] = child_exited(receipt['exit_code'], receipt['desktop_witness'])
        removable = not receipt['launch_attempted'] or receipt['child_exit_confirmed']
        if receipt['child_exit_confirmed']:
            try:
                if receipt['exit_code'] != 0:
                    raise ValueError(f'Private JVM exited {receipt["exit_code"]}')
                client = root / 'client'
                raw = (client / RESULT).read_bytes()
                receipt['witness_sha256'] = sha256(raw).hexdigest()
                receipt['witness_text'] = raw.decode('utf-8', errors='replace')
                if not (client / 'saves/RBRecipeBookPickup/level.dat').is_file():
                    raise ValueError('Missing genuine integrated save')
                if any((client / name).exists() for name in ('eula.txt', 'server.properties')):
                    raise ValueError('Unexpected dedicated server files')
                receipt['witness'] = parse_witness(raw, args.mode)
                receipt['passed'] = True
            except (OSError, ValueError) as error:
                receipt['error'] = receipt['error'] or f'{type(error).__name__}: {error}'
        elif receipt['launch_attempted']:
            receipt['error'] = receipt['error'] or 'Could not confirm private child exit'
        if not receipt['passed']:
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=20000)
        receipt['runtime_policy'] = 'discard_after_receipt' if removable else 'retain_until_exit_confirmed'
        draft = root / 'receipt.json'
        STOCK['write_json'](draft, receipt)
        output.hardlink_to(draft)
        published = True
    finally:
        if published and removable:
            SLOT['discard_runtime'](shared, root, identity)
        else:
            print(f'Kept diagnostics or unresolved JVM at {root}', file=sys.stderr)
    print(f'{"PASS" if receipt["passed"] else "FAIL"} ({args.mode}, expected {receipt["expected"]}): {output}')
    return 0 if receipt['passed'] else 1


def hex_digest(value):
    if not re.fullmatch(r'[a-f0-9]{64}', value):
        raise argparse.ArgumentTypeError('Expected a pinned lowercase SHA-256')
    return value


def receipt_name(value):
    if not re.fullmatch(r'recipe-book-[a-z0-9-]{2,80}\.json', value):
        raise argparse.ArgumentTypeError('Use a simple recipe-book-*.json filename')
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in (*INPUTS, 'scratch'):
        parser.add_argument('--' + name.replace('_', '-'), type=Path, required=True)
    parser.add_argument('--mode', choices=SENTINELS, required=True)
    parser.add_argument('--expected-port-sha256', type=hex_digest, required=True)
    parser.add_argument('--expected-probe-sha256', type=hex_digest, required=True)
    parser.add_argument('--receipt-name', type=receipt_name)
    parser.add_argument('--preflight-only', action='store_true')
    try:
        raise SystemExit(run(parser.parse_args()))
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error or "invalid pinned input"}\n')


if __name__ == '__main__':
    main()
