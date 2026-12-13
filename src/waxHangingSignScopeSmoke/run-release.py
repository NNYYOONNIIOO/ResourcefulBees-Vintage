"""Run the scoped-sign RGB fixture in the existing single stock slot; not a Gradle task."""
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

from contract import (ARTIFACT, EVIDENCE, MARKER, R59_NAME, R59_SHA, RECEIPT_LIMIT, SCHEMA, WORLD,
                      check_port, need, parse_trace, recheck_receipt, verify_frames, verify_sidecar)

REPO = Path(__file__).resolve().parents[2]
V = REPO.parents[1] / 'work/forge-validation'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT = LEASE['STOCK'], LEASE['SLOT']
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe')
FFD = V / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': ARTIFACT}
# Require stock bytes, not a mapped FFD or a javac-only MCP sidecar.
FIXED = {'java': 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47',
         'ffd': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
         'installer': LEASE['FORGE_SHA']}
ERRORS = (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError)


def preflight(a):
    if a.mode == 'baseline':
        need(a.port_jar is None and a.port_sha256 is None, 'Baseline is exactly R59; do not pass a port override')
        port, expected = V / 'inputs' / R59_NAME, R59_SHA
    else:
        need(a.port_jar is not None and a.port_sha256 is not None,
             'Supply both --port-jar and --port-sha256 of the main window’s sealed candidate')
        port, expected = a.port_jar, a.port_sha256
    scratch = (V / 'run').resolve()
    paths = {k: path.resolve(strict=True) for k, path in {
        'port': port, 'installer': V / 'inputs/forge-installer.jar', 'ffd': FFD,
        'probe': a.probe_jar, 'java': a.java, 'cache': a.gradle_home,
    }.items()}
    need(paths['cache'].is_dir() and V.resolve(strict=True) == V and scratch == V / 'run'
         and all(not p.is_relative_to(scratch) for p in paths.values()), 'Keep inputs outside the canonical disposable slot')
    pins = dict(FIXED, port=expected, probe=a.probe_sha256)
    for key, value in pins.items():
        need(STOCK['sha'](paths[key], 'sha256') == value, f'Wrong pinned bytes: {key}: {paths[key]}')
    renderer = check_port(paths['port'], a.mode)
    verify_sidecar(paths['probe'])
    return paths, pins, renderer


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
    (profile / 'options.txt').write_bytes(b'lang:en_us\nforceUnicodeFont:false\nfullscreen:false\npauseOnLostFocus:false\n'
                                         b'noRealms:true\nanaglyph3d:false\nfboEnable:true\nenableVsync:false\nmaxFps:30\n')
    for key, name in STAGED.items():
        staged = STOCK['stage'](files[key], mods, name, reuse_input=key == 'ffd')
        need(STOCK['sha'](staged, 'sha256') == receipt['sha256'][key], f'Staged hash differs: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](files['cache'], files['installer'], profile)
    args = ['-Xmx2G', '-XX:ActiveProcessorCount=4', '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}',
            '-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dsun.net.client.defaultConnectTimeout=4000',
            '-Dsun.net.client.defaultReadTimeout=4000', f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', f'-Drb.waxSignScope.game={profile}',
            f"-Drb.waxSignScope.run={receipt['run_id']}", '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
            '--username', 'RBSignScopeQA', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
            '--assetIndex', str(index), '--width', '1024', '--height', '768', '--uuid', '4418bfe0270044d88f53a4595aa2d024',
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
    for name, limit in EVIDENCE.items():
        path = profile / name
        if not path.is_file():
            continue
        data = read_bounded(path, limit)
        LEASE['publish'](root, output / name, data)
        artifacts[name] = data
        receipt['evidence_sha256'][name] = sha256(data).hexdigest()
    need(receipt['exit_code'] == 0 and artifacts.get('result.txt') == f"COMPLETE\t{receipt['run_id']}\n".encode('ascii'),
         'The private JVM did not complete the actions and save; see the retained slot')
    receipt['witness'] = parse_trace(artifacts['actions.tsv'], receipt['run_id'])
    world = profile / 'saves' / WORLD
    level = world / 'level.dat'
    regions = sorted(p for p in (world / 'region').glob('r.*.*.mca') if p.is_file() and p.stat().st_size > 8192)
    need(level.is_file() and level.stat().st_size > 0 and regions, 'Saved world/Anvil evidence missing')
    receipt['save_sha256'] = {p.relative_to(world).as_posix(): STOCK['sha'](p, 'sha256') for p in (level, regions[0])}
    receipt['world_saved'] = True
    for key, name in STAGED.items():
        need(all(STOCK['sha'](p, 'sha256') == receipt['sha256'][key] for p in (files[key], profile / 'mods' / name)),
             f'Original or staged input changed: {key}')
    receipt['witness']['rgb'] = verify_frames(receipt['witness'], artifacts, receipt['mode'])
    receipt['passed'] = receipt['error'] is None


def read_bounded(path, limit):
    with path.open('rb') as stream:
        data = stream.read(limit + 1)
    need(len(data) <= limit, f'Oversized evidence: {path}')
    return data


def verify_archive(path, mode, pins, renderer):
    path = path.resolve(strict=True)
    archive = path.parent
    need(path.name == 'receipt.json' and archive.parent == V / 'receipts'
         and re.fullmatch(r'wax-sign-scope-[a-z0-9-]{1,48}', archive.name),
         'Use a wax-sign-scope receipt under the canonical receipts directory, not the live slot')
    receipt = json.loads(read_bounded(path, RECEIPT_LIMIT))
    need(isinstance(receipt, dict) and isinstance(receipt.get('desktop_witness'), str)
         and LEASE['exit_witness'](receipt.get('exit_code'), receipt['desktop_witness']),
         'The archived launcher PID/exit witness is missing')
    raw = {}
    for name, limit in EVIDENCE.items():
        source = archive / name
        need(source.resolve(strict=True) == source, f'Unexpected redirected evidence: {source}')
        raw[name] = read_bounded(source, limit)
    return recheck_receipt(receipt, raw, mode, pins, renderer)


def run(a):
    need(os.name == 'nt', 'Requires the stock Windows launcher')
    files, pins, renderer = preflight(a)
    if a.verify_receipt is not None:
        proof = verify_archive(a.verify_receipt, a.mode, pins, renderer)
        print(json.dumps(dict(status='ARCHIVE_REVERIFIED', receipt=str(a.verify_receipt.resolve()),
                              save_files_reopened=False, rgb=proof['rgb']), indent=2))
        return 0
    receipt = dict(schema=SCHEMA, mode=a.mode, run_id=uuid4().hex, forge=STOCK['FORGE'], ffd='1.7.1:9983436',
                   inputs={k: str(p) for k, p in files.items()}, sha256=pins, renderer_sha256=renderer, evidence_sha256={},
                   launch_attempted=False, child_exit_confirmed=False, exit_code=None, world_saved=False, passed=False, error=None)
    if a.preflight_only:
        print(json.dumps(dict(status='PINNED_NOT_LAUNCHED', **receipt), indent=2))
        return 0
    need(a.receipt_name and re.fullmatch(r'wax-sign-scope-[a-z0-9-]{1,48}', a.receipt_name),
         'Choose a fresh --receipt-name wax-sign-scope-<label>')
    scratch = (V / 'run').resolve(strict=True)
    output = SLOT['receipt_directory'](scratch, None) / a.receipt_name
    need(not output.exists() and not output.is_symlink(), f'Will not overwrite evidence: {output}')
    root, identity = SLOT['reserve_runtime'](scratch)
    receipt['runtime'] = str(root)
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
    print(f'{"PASS" if receipt["passed"] else "FAIL"} wax sign scope ({a.mode}): {output / "receipt.json"}')
    return 0 if receipt['passed'] else 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--mode', choices=('candidate', 'baseline'), required=True)
    p.add_argument('--java', type=Path, default=JAVA)
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    p.add_argument('--probe-jar', type=Path, required=True)
    p.add_argument('--probe-sha256', type=LEASE['digest'], required=True)
    p.add_argument('--port-jar', type=Path)
    p.add_argument('--port-sha256', type=LEASE['digest'])
    action = p.add_mutually_exclusive_group()
    action.add_argument('--preflight-only', action='store_true', help='Check inputs without reserving the slot')
    action.add_argument('--verify-receipt', type=Path, help='Recompute published actions and RGB without launching')
    action.add_argument('--receipt-name', help='Launch once and publish to a new receipt directory')
    try:
        return run(p.parse_args())
    except ERRORS as e:
        p.exit(1, f'{type(e).__name__}: {e}\n')


if __name__ == '__main__':
    raise SystemExit(main())
