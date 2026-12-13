"""Run only the Honey Dipper pending-edit retry in the canonical stock Forge slot."""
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
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
SCRATCH = REPO.parents[1] / 'work' / 'forge-validation' / 'run'
STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(REPO / 'src/smoke/tools/runtime_slot.py'))
LAUNCHER = REPO / 'src/smoke/tools/win_private_desktop.py'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PROBE = 'com/teamresourceful/resourcefulbees/client/DipperPendingRetryProbe'
BOOTSTRAP = 'local/rb112/dipper/DipperRouteProbe.class'
GAME_SCOPE = 'rb.dipper.pending-retry'
WORLD = 'rb112-dipper-pending-retry'
MARKER = '.rb-dipper-pending-retry-fixture'
RESULT = 'dipper-pending-retry-result.txt'
ACTIONS = 'dipper-pending-retry-actions.tsv'
SCHEMA = 'rb-dipper-pending-retry-actions-v1'
ROUTE = '00000000-0000-00d1-0000-000000000001'
TRACE_LIMIT = 4096
# Name, revision delta from first queue, pending, armed, live cargo, received dose, witness.
CHECKPOINTS = (
    ('pending_drawn', 0, 1, 0, 13, 0, 'rendered_routes'),
    ('preselected', 0, 1, 1, 13, 0, 'edit_source_selected'),
    ('rejected', 0, 1, 1, 13, 0, 'edit_endpoint_rejected'),
    ('old_trip_completed', 1, 0, 1, 0, 13, 'old_receiver_delivered'),
    ('retry_sent', 1, 0, 1, 0, 13, 'client_right_click'),
    ('retry_applied', 3, 0, 0, 0, 13, 'edit_endpoint_queued'),
)


def receipt_name(value):
    if not re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a new simple .json filename, not a path')
    return value


def check_srg(port, probe):
    gui = 'com/teamresourceful/resourcefulbees/client/GuiColonyController.class'
    with ZipFile(port) as mod, ZipFile(probe) as test:
        if (any(p.startswith(('local/rb112/dipper/', PROBE)) for p in mod.namelist())
                or gui not in mod.namelist() or b'func_73864_a' not in mod.read(gui)):
            raise ValueError('Use the stock SRG port release, without any Dipper probe classes')
        if BOOTSTRAP not in test.namelist() or PROBE + '.class' not in test.namelist():
            raise ValueError('Build the matching pending-retry dipperRouteSrgProbeJar')
        code = test.read(PROBE + '.class')
        if not all(token in code for token in (b'func_71371_a', b'func_73864_a', b'func_187099_a', SCHEMA.encode('ascii'))):
            raise ValueError('Pending-retry probe lacks the SRG launch, GUI and block-use entrypoints')


def check_inputs(args):
    paths = {name: getattr(args, name).resolve(strict=True) for name in
             ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher')}
    if paths['private_launcher'] != LAUNCHER.resolve(strict=True) or not paths['gradle_home'].is_dir():
        raise ValueError('Use the existing cache and repository private desktop launcher')
    hashes = {name: STOCK['sha'](path, 'sha256') for name, path in paths.items() if name != 'gradle_home'}
    if hashes['installer'] != FORGE_SHA:
        raise ValueError('Wrong official Forge 1.12.2-14.23.5.2859 installer')
    if ((STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID'], STOCK['FFD_SHA256']) != ('1.7.1', 9983436, FFD_SHA)
            or hashes['ffd_jar'] != FFD_SHA):
        raise ValueError('Use the original unmapped FFD 1.7.1 (Curse Maven 9983436)')
    check_srg(paths['port_jar'], paths['probe_jar'])
    return paths, hashes


def launch_client(root, paths, proof):
    profile, home, tmp = (root / part for part in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    local_env = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    local_env.update({key: str(home) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')})
    rejected = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local_env}
    env = {key: value for key, value in os.environ.items() if key.upper() not in rejected} | local_env
    java_opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([str(paths['java']), *java_opts, '-version'], cwd=root, env=env, capture_output=True,
                             stdin=subprocess.DEVNULL, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing stock-client Java 8u202')
    proof['java_version'] = version.stderr.decode('utf-8', errors='replace').splitlines()[0]

    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / MARKER).write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\nfullscreen:false\npauseOnLostFocus:false\n'
                                       'noRealms:true\nfboEnable:true\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for name, stage_name in (('port_jar', 'resourcefulbees-port.jar'), ('ffd_jar', STOCK['FFD_FILE']),
                             ('probe_jar', 'rb-dipper-route-gui-probe.jar')):
        staged = STOCK['stage'](paths[name], mods, stage_name, reuse_input=name == 'ffd_jar')
        if STOCK['sha'](staged, 'sha256') != proof['input_sha256'][name]:
            raise ValueError(f'Staged JAR changed: {name}')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *java_opts, '-Dfile.encoding=UTF-8',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               f'-D{GAME_SCOPE}=true', f'-Drb.dipper.pending.game={profile}', f"-Drb.dipper.pending.run={proof['run_id']}",
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBDipperRetryQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', '1024', '--height', '768', '--uuid', '95504ec87da444b09a322948922c7b44',
               '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
               '--versionType', 'Forge']
    spec = root / 'spec.json'
    spec.write_text(json.dumps({'executable': str(paths['java']), 'cwd': str(profile), 'args': command,
                                'environment': local_env}, indent=2), encoding='utf-8')
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        # A launcher timeout is NOT an exit witness. Keep the lease in that case.
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(paths['private_launcher']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def child_exit_confirmed(code, witness):
    lines = (witness or '').splitlines()
    exits = [line for line in lines if line.startswith('Private child exit:')]
    pids = [line for line in lines if re.fullmatch(r'Private child PID: [1-9][0-9]*', line)]
    return code not in (None, 259) and exits == [f'Private child exit: {code}'] and len(pids) == 1


def validate_trace(raw, run_id):
    if (not re.fullmatch(r'[0-9a-f]{32}', run_id) or len(raw) > TRACE_LIMIT or not raw.endswith(b'\n') or b'\r' in raw):
        raise ValueError('Invalid pending-retry trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != len(CHECKPOINTS) + 1 or lines[0] != f'{SCHEMA}\t{run_id}\t{ROUTE}':
        raise ValueError('Wrong action-trace schema, run, route, or checkpoint count')
    ticks, first_rev = [], None
    for line, (name, delta, pending, marked, cargo, received, witness) in zip(lines[1:], CHECKPOINTS):
        fields = line.split('\t')
        if (len(fields) != 8 or fields[0] != name or any(not re.fullmatch(r'[1-9][0-9]{0,14}', n) for n in fields[1:3])
                or fields[3:] != [str(pending), str(marked), str(cargo), str(received), witness]):
            raise ValueError(f'Invalid pending-retry checkpoint: {name}')
        tick, revision = map(int, fields[1:3])
        if first_rev is None:
            first_rev = revision
        if revision != first_rev + delta or (ticks and tick < ticks[-1]):
            raise ValueError(f'Invalid revision or tick order: {name}')
        ticks.append(tick)
    if not (ticks[3] > ticks[2] and ticks[4] == ticks[3] and ticks[5] >= ticks[4] + 10):
        raise ValueError('Old delivery and retry did not span separate real ticks')
    return {'rows': len(CHECKPOINTS), 'first_tick': ticks[0], 'final_tick': ticks[-1], 'queued_revision': first_rev}


def bounded_read(path, limit):
    with path.open('rb') as stream:
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f'Unexpected evidence size: {path.name}')
    return data


def check_result(profile, proof):
    # Only called after the private launcher attests child exit.
    if proof['exit_code'] != 0:
        raise ValueError(f"Stock client exited {proof['exit_code']}")
    verdict = bounded_read(profile / RESULT, 2048).decode('utf-8')
    proof['verdict'] = verdict.rstrip('\n')
    if verdict != f"PASS\t{proof['run_id']}\n":
        raise ValueError(f"Probe did not complete the pending-retry scene: {proof['verdict']}")
    raw = bounded_read(profile / ACTIONS, TRACE_LIMIT)
    summary = validate_trace(raw, proof['run_id'])
    saved = profile / 'saves' / WORLD / 'level.dat'
    if not saved.is_file() or saved.stat().st_size == 0:
        raise ValueError('Expected the private integrated world to save on exit')
    proof['level_dat_sha256'] = STOCK['sha'](saved, 'sha256')
    proof['world_saved'] = True
    return raw, summary


def publish_file(root, path, data):
    # The owned slot and its sibling receipts are on the same volume. Hard-link publication
    # gives an atomic, non-overwriting name after the draft has been fully written.
    draft = root / (path.name + '.draft')
    with draft.open('xb') as stream:
        stream.write(data)
        stream.flush()
        os.fsync(stream.fileno())
    path.hardlink_to(draft)


def may_discard(proof, published):
    return published and (not proof['launch_attempted'] or proof['child_exit_confirmed'])


def run(args):
    if os.name != 'nt':
        raise ValueError('Requires the stock Windows client and private desktop')
    scratch = args.scratch.resolve(strict=True)
    if scratch != SCRATCH.resolve(strict=True) or any((p / '.git').exists() for p in (scratch, *scratch.parents)):
        raise ValueError(f'Requires the canonical --scratch parent {SCRATCH}')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / receipt_name(args.receipt_name)
    trace_path = receipt.with_name(receipt.stem + '-actions.tsv')
    legacy_path = receipt.with_name(receipt.stem + '-screenshots')
    if any(p.exists() or p.is_symlink() for p in (receipt, trace_path, legacy_path)):
        raise FileExistsError(f'Evidence name already exists: {receipt}')
    paths, hashes = check_inputs(args)
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 'rb-dipper-pending-retry-stock/v1', 'scope': 'pending_retry', 'run_id': uuid4().hex,
             'passed': False, 'minecraft': STOCK['MINECRAFT'], 'forge': STOCK['FORGE'], 'ffd_version': STOCK['FFD_VERSION'],
             'ffd_file': STOCK['FFD_FILE_ID'], 'input_paths': {name: str(path) for name, path in paths.items()},
             'input_sha256': hashes, 'display': [1024, 768], 'gui_scale': 2, 'language': 'en_us',
             'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'world_saved': False, 'error': None}
    published = False
    try:
        try:
            launch_client(root, paths, proof)
        except (AssertionError, KeyError, OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        witness = SLOT['log_tail'](root / 'desktop.txt')
        proof['desktop_witness'] = witness
        proof['child_exit_confirmed'] = child_exit_confirmed(proof['exit_code'], witness)
        if proof['child_exit_confirmed']:
            try:
                raw, summary = check_result(root / 'client', proof)
            except (OSError, ValueError) as error:
                proof['error'] = f'{type(error).__name__}: {error}'
                proof['partial_trace_tail'] = SLOT['log_tail'](root / 'client' / ACTIONS, limit=TRACE_LIMIT)
                proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
            else:
                publish_file(root, trace_path, raw)
                proof['action_trace'] = {'schema': SCHEMA, 'path': trace_path.name, 'sha256': sha256(raw).hexdigest(), **summary}
                proof['passed'] = proof['error'] is None
        elif proof['error'] is None:
            proof['error'] = 'Private JVM exit not confirmed'
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if may_discard(proof, True) else 'retain'}
        publish_file(root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept canonical slot for diagnosis: {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'} {receipt}")
    return 0 if proof['passed'] else 1


def parser():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar'):
        cli.add_argument(f'--{name}', type=Path, required=True)
    cli.add_argument('--private-launcher', type=Path, default=LAUNCHER)
    cli.add_argument('--scratch', type=Path, default=SCRATCH, help='existing canonical shared run parent')
    cli.add_argument('--receipt-name', type=receipt_name, required=True)
    return cli


if __name__ == '__main__':
    try:
        raise SystemExit(run(parser().parse_args()))
    except (OSError, ValueError, argparse.ArgumentTypeError) as error:
        print(f'Dipper pending retry: {error}', file=sys.stderr)
        raise SystemExit(1)
