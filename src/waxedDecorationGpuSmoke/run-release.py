"""Pinned R58 wax GPU witness in the existing stock Forge slot; no Gradle/downloads."""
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
from zipfile import BadZipFile

from contract import (ARTIFACT, FRAME_BYTES, FRAME_NAMES, MARKER, RESULT, SCHEMA, TRACE, WORLD,
                      inspect_frames, need, parse_trace, preview_png, verify_sidecar)

REPO = Path(__file__).resolve().parents[2]
V = REPO.parents[1] / 'work/forge-validation'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT = LEASE['STOCK'], LEASE['SLOT']
R58 = 'resourcefulbees-1.12.2-r58-50ff5309.jar'
PINS = {
    'port': '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7',
    'probe': 'eba91077c24414bd1be32f814dc01cc97a7ff7c38822c1baf9d3c43bb4d5acc9',
    'java': 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47',
    'ffd': STOCK['FFD_SHA256'], 'installer': LEASE['FORGE_SHA'],
}
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': ARTIFACT}
ERRORS = (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError)


def preflight(a):
    files = {k: path.resolve(strict=True) for k, path in {
        'port': V / 'inputs' / R58, 'installer': V / 'inputs/forge-installer.jar',
        'ffd': V / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436'
               / 'farmers-future-delight-1637097-9983436.jar',
        'probe': a.probe_jar, 'java': a.java, 'cache': a.gradle_home,
    }.items()}
    need(files['cache'].is_dir() and all(not p.is_relative_to(V / 'run') for p in files.values()),
         'Inputs must remain outside the disposable slot')
    for key, value in PINS.items():
        need(STOCK['sha'](files[key], 'sha256') == value, f'Wrong pinned bytes: {key}: {files[key]}')
    verify_sidecar(files['probe'])
    return files


def launch(root, files, receipt):
    profile, tmp, home = (root / name for name in ('client', 'tmp', 'home'))
    tmp.mkdir()
    home.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / MARKER).write_bytes((receipt['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_bytes(b'lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                         b'guiScale:2\nparticles:0\nfboEnable:true\nenableVsync:false\nmaxFps:30\n')
    for key, name in STAGED.items():
        staged = STOCK['stage'](files[key], mods, name, reuse_input=key == 'ffd')
        need(STOCK['sha'](staged, 'sha256') == PINS[key], f'Staged hash differs: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](files['cache'], files['installer'], profile)
    args = ['-Xmx2G', '-XX:ActiveProcessorCount=4', '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}',
            '-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dsun.net.client.defaultConnectTimeout=4000',
            '-Dsun.net.client.defaultReadTimeout=4000', f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Drb.waxGpu.probe=true', f'-Drb.waxGpu.game={profile}',
            f"-Drb.waxGpu.run={receipt['run_id']}", '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBWaxGpuQA', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
            '--assetIndex', str(index), '--width', '1024', '--height', '768', '--uuid', '32e1cc8189d8475fa393bb7d2561b307',
            '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
            '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(files['java']), 'cwd': str(profile), 'args': args, 'environment': local})
    with (root / 'desktop.txt').open('x', encoding='utf-8') as stream:
        receipt['launch_attempted'] = True
        receipt['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                              cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=stream,
                                              stderr=subprocess.STDOUT, timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def finish(root, output, receipt, files):
    profile = root / 'client'
    artifacts = {}
    for name, limit in ((TRACE, 8192), (RESULT, 4096), *((name, FRAME_BYTES) for name in FRAME_NAMES)):
        path = profile / name
        if not path.is_file():
            continue
        with path.open('rb') as stream:
            data = stream.read(limit + 1)
        need(len(data) <= limit, f'Oversized native evidence: {name}')
        LEASE['publish'](root, output / name, data)
        artifacts[name] = data
        receipt['evidence_sha256'][name] = sha256(data).hexdigest()
    need(receipt['exit_code'] == 0 and artifacts.get(RESULT) == f"COMPLETE\t{receipt['run_id']}\n".encode('ascii'),
         'The private JVM did not complete the native scene; see archived actions or retained slot')
    receipt['witness'] = parse_trace(artifacts[TRACE], receipt['run_id'])
    receipt['witness']['inventory'].update(inspect_frames(artifacts))
    preview = preview_png(artifacts)
    LEASE['publish'](root, output / 'inventory-triptych.png', preview)
    receipt['evidence_sha256']['inventory-triptych.png'] = sha256(preview).hexdigest()
    world = profile / 'saves' / WORLD
    level = world / 'level.dat'
    regions = sorted(p for p in (world / 'region').glob('r.*.*.mca') if p.is_file() and p.stat().st_size > 8192)
    need(level.is_file() and level.stat().st_size > 0 and regions, 'Saved world/Anvil evidence missing')
    receipt['save_sha256'] = {p.relative_to(world).as_posix(): STOCK['sha'](p, 'sha256') for p in (level, regions[0])}
    receipt['world_saved'] = True
    for key, name in STAGED.items():
        need(all(STOCK['sha'](p, 'sha256') == PINS[key] for p in (files[key], profile / 'mods' / name)),
             f'Original or staged input changed: {key}')
    receipt['passed'] = receipt['error'] is None


def run(a):
    need(os.name == 'nt', 'This fixture uses the Windows stock Forge client')
    files = preflight(a)
    if a.preflight_only:
        print(json.dumps({'status': 'PINNED_NOT_LAUNCHED', 'sha256': PINS}, indent=2))
        return 0
    need(a.receipt_name and re.fullmatch(r'waxed-decoration-r58(?:-[a-z0-9-]{1,40})?', a.receipt_name),
         'Choose a fresh --receipt-name waxed-decoration-r58[-suffix]')
    scratch = (V / 'run').resolve(strict=True)
    need(scratch == V / 'run', 'Refusing a relocated shared slot')
    output = SLOT['receipt_directory'](scratch, None) / a.receipt_name
    need(not output.exists() and not output.is_symlink(), f'Will not overwrite evidence: {output}')
    root, identity = SLOT['reserve_runtime'](scratch)
    receipt = dict(schema=SCHEMA, run_id=uuid4().hex, release='r58', forge=STOCK['FORGE'], ffd='1.7.1:9983436',
                   inputs={k: str(p) for k, p in files.items()}, sha256=PINS, evidence_sha256={}, error=None,
                   runtime=str(root), launch_attempted=False, child_exit_confirmed=False, exit_code=None,
                   world_saved=False, passed=False)
    published = False
    try:
        output.mkdir()
        try:
            launch(root, files, receipt)
        except ERRORS + (KeyboardInterrupt,) as e:
            receipt['error'] = f'{type(e).__name__}: {e}'
        receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        receipt['child_exit_confirmed'] = LEASE['exit_witness'](receipt['exit_code'], receipt['desktop_witness'])
        if receipt['child_exit_confirmed']:
            try:
                finish(root, output, receipt, files)
            except ERRORS as e:
                receipt['error'] = receipt['error'] or f'{type(e).__name__}: {e}'
        if not receipt['passed']:
            receipt['error'] = receipt['error'] or 'Private JVM exit not confirmed'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        LEASE['publish'](root, output / 'receipt.json', (json.dumps(receipt, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if published and (not receipt['launch_attempted'] or receipt['passed']):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained original diagnostics: {root}', file=sys.stderr)
    print(f'{"PASS" if receipt["passed"] else "FAIL"} wax decoration R58: {output / "receipt.json"}')
    return 0 if receipt['passed'] else 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--java', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe'))
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    p.add_argument('--probe-jar', type=Path, default=V / 'waxed-decoration-gpu/release-srg-r1' / ARTIFACT)
    p.add_argument('--preflight-only', action='store_true')
    p.add_argument('--receipt-name')
    try:
        return run(p.parse_args())
    except ERRORS as e:
        p.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    raise SystemExit(main())
