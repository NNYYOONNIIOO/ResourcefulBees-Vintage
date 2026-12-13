"""Run the R58 workbench or R76 component sidecar in the canonical Forge slot; no downloads."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

import components_contract as R76
import contract as R58

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
SCRATCH = REPO.parents[1] / 'work/forge-validation/run'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT = LEASE['STOCK'], LEASE['SLOT']
verify_package = runpy.run_path(str(HERE.parent / 'test_basic_centrifuge.py'))['verify_package']
LANES = {'r58': R58, 'r76': R76}
PORT_CLASS = 'com/teamresourceful/resourcefulbees/centrifuge/BlockCentrifuge.class'
INPUT_NAMES = ('java', 'gradle_home', 'installer', 'ffd_jar', 'port_jar', 'probe_jar')
ERRORS = (OSError, ValueError, AssertionError, KeyError, BadZipFile, subprocess.SubprocessError)


def staged_mods(lane):
    return {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': lane.ARTIFACT}


def check_inputs(args, scratch, lane):
    if lane is R76 and (STOCK['FORGE'], STOCK['FFD_SHA256'], LEASE['FORGE_SHA']) != (
        '1.12.2-14.23.5.2859', R76.OFFICIAL_FFD, R76.OFFICIAL_FORGE
    ):
        raise ValueError('R76 requires Forge 2859 and official FFD 1.7.1 / 9983436')
    inputs = {k: getattr(args, k).resolve(strict=True) for k in INPUT_NAMES}
    if any(path.is_relative_to(scratch) for path in inputs.values()) or not inputs['gradle_home'].is_dir():
        raise ValueError('Use existing inputs outside the runtime slot')
    hashes = {k: STOCK['sha'](p, 'sha256') for k, p in inputs.items() if k != 'gradle_home'}
    pins = {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'],
            'port_jar': args.expected_port_sha256, 'probe_jar': args.expected_probe_sha256}
    for key, digest in pins.items():
        if hashes[key] != digest:
            raise ValueError(f'Wrong SHA-256 for {key}: {hashes[key]}')
    with ZipFile(inputs['port_jar']) as package:
        if package.namelist().count(PORT_CLASS) != 1 or b'func_180639_a' not in package.read(PORT_CLASS) or any(
            any(n.startswith(probe.PROBE) for probe in LANES.values()) for n in package.namelist()
        ):
            raise ValueError('Use the stock reobfuscated production JAR, separate from the probe')
    if lane is R58:
        if args.wrapped_fixture:
            raise ValueError('Only the component probe has a wrapped recipe fixture')
        verify_package(inputs['port_jar'])  # R58 needs both exact crafting resources.
        lane.verify_sidecar(inputs['probe_jar'])
    else:
        lane.verify_sidecar(inputs['probe_jar'], args.wrapped_fixture)
    return inputs, hashes


def launch(root, inputs, proof, lane):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    unwanted = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {k: v for k, v in os.environ.items() if k.upper() not in unwanted} | local
    java = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([str(inputs['java']), *java, '-version'], cwd=root, env=env, capture_output=True,
                             stdin=subprocess.DEVNULL, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode != 0 or b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing Java 8u202 runtime')
    proof['java_version'] = version.stderr.decode('utf-8', errors='replace').splitlines()[0]
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / lane.MARKER).write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                        'guiScale:2\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for key, name in staged_mods(lane).items():
        staged = STOCK['stage'](inputs[key], mods, name, reuse_input=key == 'ffd_jar')
        if STOCK['sha'](staged, 'sha256') != proof['sha256'][key]:
            raise ValueError(f'Staged input mismatches pin: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](inputs['gradle_home'], inputs['installer'], profile)
    spec = root / 'spec.json'
    prop = 'rb.centrifugeComponents' if lane is R76 else 'rb.centrifugeCraft'
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *java, '-Dfile.encoding=UTF-8',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               f'-D{prop}.probe=true', f'-D{prop}.game={profile}', f"-D{prop}.run={proof['run_id']}",
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBCraftQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', '1024', '--height', '768', '--uuid', '32e1cc8189d8475fa393bb7d2561b307', '--accessToken', '0',
               '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    STOCK['write_json'](spec, {'executable': str(inputs['java']), 'cwd': str(profile), 'args': command, 'environment': local})
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
                                            timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def bounded(path):
    with path.open('rb') as stream:
        raw = stream.read(8193)
    if len(raw) > 8192:
        raise ValueError(f'Oversized evidence: {path.name}')
    return raw


def finish(root, output, proof, inputs, lane, wrapped=False):
    profile = root / 'client'
    raw = bounded(profile / lane.ACTIONS)
    LEASE['publish'](root, output, raw)
    proof['trace'] = {'path': output.name, 'sha256': sha256(raw).hexdigest()}
    verdict = bounded(profile / lane.RESULT).decode('utf-8')
    proof['verdict'] = verdict.rstrip('\n')
    if proof['exit_code'] != 0 or verdict != f"COMPLETE\t{proof['run_id']}\n":
        raise ValueError(f"No normal completion of native {proof['release']} actions: {verdict[:500]}")
    proof['witness'] = lane.parse_trace(raw, proof['run_id'])
    world = profile / 'saves' / lane.WORLD
    if lane is R76:
        recipe = bounded(world / lane.STAGED_RECIPE)
        if recipe != lane.fixture_bytes(wrapped):
            raise ValueError('Saved test datapack differs from the pinned recipe fixture')
        proof['recipe_fixture_sha256'] = sha256(recipe).hexdigest()
    level = world / 'level.dat'
    regions = sorted(p for p in (world / 'region').glob('r.*.*.mca') if p.is_file() and p.stat().st_size > 8192)
    if not level.is_file() or not level.stat().st_size or not regions:
        raise ValueError('Missing saved level.dat or populated Anvil region')
    proof['save_sha256'] = {p.relative_to(world).as_posix(): STOCK['sha'](p, 'sha256') for p in (level, regions[0])}
    proof['world_saved'] = True
    for key, name in staged_mods(lane).items():
        if any(STOCK['sha'](path, 'sha256') != proof['sha256'][key] for path in (inputs[key], profile / 'mods' / name)):
            raise ValueError(f'Original or staged JAR changed: {key}')
    proof['passed'] = proof['error'] is None


def digest(text):
    if not re.fullmatch(r'[a-f0-9]{64}', text):
        raise argparse.ArgumentTypeError('Use an independent lowercase SHA-256 pin')
    return text


def receipt_name(text, release='r58'):
    prefix = 'centrifuge-components-r76' if release == 'r76' else 'centrifuge-crafting-r58'
    if not re.fullmatch(prefix + r'(?:-[a-z0-9-]{1,40})?\.json', text):
        raise argparse.ArgumentTypeError(f'Use {prefix}[-run].json')
    return text


def may_discard(proof, published):
    return published and (not proof['launch_attempted'] or (
        proof['passed'] and proof['world_saved'] and proof['child_exit_confirmed'] and proof['exit_code'] == 0
    ))


def run(args):
    if os.name != 'nt':
        raise ValueError('This launcher is the existing Windows stock runtime')
    scratch = SCRATCH.resolve(strict=True)
    lane = LANES[args.lane]
    inputs, hashes = check_inputs(args, scratch, lane)
    if args.preflight_only:
        print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': hashes}, indent=2))
        return 0
    if args.receipt_name is None:
        raise ValueError('--receipt-name is required for a live run')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / receipt_name(args.receipt_name, args.lane)
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    if any(p.exists() or p.is_symlink() for p in (receipt, trace)):
        raise FileExistsError(f'Refusing to overwrite existing evidence: {receipt}')
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': lane.SCHEMA, 'release': args.lane, 'run_id': uuid4().hex, 'minecraft': STOCK['MINECRAFT'],
             'forge': STOCK['FORGE'], 'ffd': '1.7.1:9983436', 'inputs': {k: str(v) for k, v in inputs.items()}, 'sha256': hashes,
             'passed': False, 'world_saved': False, 'error': None, 'launch_attempted': False,
             'child_exit_confirmed': False, 'exit_code': None}
    published = False
    try:
        try:
            launch(root, inputs, proof, lane)
        except ERRORS + (KeyboardInterrupt,) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        proof['child_exit_confirmed'] = LEASE['exit_witness'](proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                finish(root, trace, proof, inputs, lane, args.wrapped_fixture)
            except ERRORS as error:
                proof['error'] = proof['error'] or f'{type(error).__name__}: {error}'
        if not proof['passed']:
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if may_discard(proof, True) else 'retain'}
        LEASE['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{"PASS" if proof["passed"] else "FAIL"} {args.lane.upper()}: {receipt}')
    return 0 if proof['passed'] else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in INPUT_NAMES:
        cli.add_argument('--' + name.replace('_', '-'), type=Path, required=True)
    for role in ('port', 'probe'):
        cli.add_argument(f'--expected-{role}-sha256', type=digest, required=True)
    cli.add_argument('--lane', choices=LANES, default='r58')
    cli.add_argument('--receipt-name')
    cli.add_argument('--wrapped-fixture', action='store_true')
    cli.add_argument('--preflight-only', action='store_true')
    try:
        return run(cli.parse_args())
    except ERRORS + (argparse.ArgumentTypeError,) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
