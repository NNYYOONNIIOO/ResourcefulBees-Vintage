"""Run one R75 arm in the existing stock Forge validation slot (Windows, cached inputs only)."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from time import time_ns
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

sys.dont_write_bytecode = True
import check

HERE = Path(__file__).resolve().parent
SMOKE = HERE.parent / 'smoke'
VALIDATION = HERE.parents[3] / 'work/forge-validation'
DEFAULT_SCRATCH = VALIDATION / 'run'
STOCK = runpy.run_path(str(SMOKE / 'fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SMOKE / 'tools/runtime_slot.py'))
LAUNCHER = SMOKE / 'tools/win_private_desktop.py'
EXAMPLE = 'assets/farmers_future_delight/workstations/_example_profession_workstations.json'
CONFIG = 'config/farmers_future_delight/workstations/profession_workstations.json'
PHASES = ('write', 'read')
REQUEST = '.r75-beekeeper-request'
MODS = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': 'rb-r75-beekeeper-restock-probe.jar'}
PROBE_CLASSES = {check.PROBE_CLASS, *(check.PACKAGE + 'smoke/' + name + '.class'
                                    for name in ('R75Anvil', 'R75BeekeeperTradeChecks'))}
FLAGS = ('-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
         '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dsun.net.client.defaultConnectTimeout=3000',
         '-Dsun.net.client.defaultReadTimeout=4000')
ERRORS = (OSError, ValueError, KeyError, TypeError, AttributeError, OverflowError, AssertionError, BadZipFile,
          subprocess.SubprocessError)


def receipt_name(name):
    if (not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,79}\.json', name)
            or re.fullmatch(r'(?i:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])\.json', name)):
        raise argparse.ArgumentTypeError('Use a new simple JSON filename such as r75-beekeeper-a01.json')
    return name


def _logs(directory, stem):
    return {(phase, kind): directory / f'{stem}.{phase}.{kind}.log'
            for phase in PHASES for kind in ('forge', 'desktop')}


def _fresh(path):
    if os.path.lexists(path):
        raise FileExistsError(f'Refusing to overwrite: {path}')


def preflight(opt):
    check.require(sys.platform == 'win32', 'Requires the existing Windows private-desktop launcher; no visible fallback')
    scratch = opt.scratch.resolve(strict=True)
    check.require(scratch == DEFAULT_SCRATCH and scratch.is_dir() and SLOT['SLOT'] == check.SLOT,
                  f'Use the existing validation run directory: {DEFAULT_SCRATCH}')
    receipts = SLOT['receipt_directory'](scratch, None)
    check.require(receipts == VALIDATION / 'receipts' and receipts.is_dir(), 'Use the existing sibling receipts directory')
    output = receipts / opt.receipt_name
    archived_logs = _logs(receipts, output.stem)
    for destination in (output, *archived_logs.values()):
        _fresh(destination)
    paths = {}
    for key in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar'):
        path = getattr(opt, key).resolve(strict=True)
        check.require(not path.is_relative_to(scratch) and not any(part.lower() == 'forgewindowinput' for part in path.parts), f'Input --{key.replace("_", "-")} must not use protected runtime paths')
        paths[key.split('_jar')[0]] = path
    check.require(paths['java'].name.lower() == 'java.exe' and paths['gradle_home'].is_dir(), 'Expected java.exe and cached Gradle home')
    hashes = {key: check.sha(path) for key, path in paths.items() if key != 'gradle_home'}
    check.require(hashes['ffd'] == check.FFD_SHA and hashes['installer'] == check.INSTALLER_SHA,
                  f'Use the pinned Forge installer and unmodified FFD {check.FFD_VERSION} / {check.FFD_FILE}')
    with ZipFile(paths['ffd']) as archive:
        config_bytes = archive.read(EXAMPLE)
    check.require(sha256(config_bytes).hexdigest() == check.CONFIG_SHA, 'Wrong official FFD profession config fixture')
    with ZipFile(paths['port']) as archive:
        members = set(archive.namelist())
        check.require(not (members & PROBE_CLASSES) and set(check.HOOK_CLASSES) <= members, 'Expected the production-only port JAR')
        for entry in check.HOOK_CLASSES:
            raw = archive.read(entry)
            check.require(raw.startswith(b'\xca\xfe\xba\xbe') and (b'resetWorkCheckOnLoad' in raw) == (opt.arm == 'B'),
                          f'Wrong production work hook for arm {opt.arm}: {entry}')
    with ZipFile(paths['probe']) as archive:
        check.require(PROBE_CLASSES <= set(archive.namelist()) and b'func_71410_x' in archive.read(check.PROBE_CLASS),
                      'Expected the R75 SRG probe, not its mapped JAR')
    return scratch, output, archived_logs, paths, hashes, config_bytes


def dump_new(path, value):
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(value, stream, indent=2, allow_nan=False)
        stream.write('\n')


def setup(root, paths, proof, config_bytes):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    for directory in (mods, home, tmp):
        directory.mkdir(parents=True)
    for key, filename in MODS.items():
        STOCK['stage'](paths[key], mods, filename)  # Exclusive copies; JVM cannot modify any pinned input.
    config = profile / CONFIG
    config.parent.mkdir(parents=True)
    with config.open('xb') as stream:
        stream.write(config_bytes)
    (profile / 'options.txt').write_text('fullscreen:false\npauseOnLostFocus:false\nrenderDistance:4\nmaxFps:30\n'
                                         'clouds:false\nsoundCategory_master:0.0\nlang:en_us\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    stock = [*cp, *sorted(natives.glob('*.dll')), assets / 'indexes' / (index + '.json')]
    # Compare ordered CP + extracted natives + asset index by bytes instead of host-local paths.
    manifest = [(entry.name, check.sha(entry)) for entry in stock]
    proof['input_sha256']['stock_classpath'] = sha256(json.dumps(manifest, separators=(',', ':')).encode('utf-8')).hexdigest()
    local = {key: str(home) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')}
    local.update({key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')})
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(local)
    args = ['-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
            f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
            '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info', *FLAGS,
            '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'R75BeeProbe', '--version', forge['id'],
            '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index,
            '--uuid', 'ceec03dcf851459395b93186b6944056', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge', '--width', '854', '--height', '480']
    dump_new(root / 'launch.json', {'executable': str(paths['java']), 'cwd': str(profile), 'args': args, 'environment': local})
    return profile, env


def launch(root, env, log, desktop, host):
    print(f'Launch: {log}', flush=True)
    with desktop.open('xb') as stdout:
        host['started_ms'] = time_ns() // 1_000_000
        host['launch_attempted'] = True
        code = None
        try:
            code = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(root / 'launch.json'), str(log)],
                                  cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=stdout, stderr=subprocess.STDOUT,
                                  timeout=460, creationflags=subprocess.CREATE_NO_WINDOW).returncode
        finally:
            host['exited_ms'] = time_ns() // 1_000_000
            host['desktop_tail'] = SLOT['log_tail'](desktop, 8192)
            pid, child_exit = check.confirmed_child(code, host['desktop_tail'])
            host.update(launcher_exit=code, child_pid=pid, jvm_exit=child_exit, child_exit_confirmed=pid is not None)
    check.require(host['child_exit_confirmed'] and host['jvm_exit'] == 0, 'No confirmed successful JVM exit')


def checkpoint(profile, writer):
    world = profile / 'saves' / check.WORLD
    return {name: check.sha(world / name) for name in (*check.CHECKPOINT, writer['anvil']['region'])}


def staged(profile):
    mods = profile / 'mods'
    check.require({member.name for member in mods.iterdir()} == set(MODS.values()), 'Unexpected staged mods')
    return {key: check.sha(mods / filename) for key, filename in MODS.items()}


def observe(root, paths, proof, config_bytes, logs):
    profile, env = setup(root, paths, proof, config_bytes)
    expected_mods = {key: proof['input_sha256'][key] for key in MODS}
    arm, run_id, phases = proof['arm'], proof['run_id'], proof['phases']
    check.require(not (profile / 'saves' / check.WORLD).exists(), 'Writer world already exists')
    marker = profile / REQUEST
    for phase in PHASES:
        host = phases[phase] = {'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
        if phase == 'read':
            writer = phases['write']['witness']
            proof['pre_read_checkpoint_sha256'] = checkpoint(profile, writer)
            check.require(proof['pre_read_checkpoint_sha256'] == proof['written_checkpoint_sha256'], 'Writer checkpoint changed before read')
        with marker.open('x' if phase == 'write' else 'w', encoding='ascii', newline='\n') as stream:
            stream.write(f'{run_id} {arm} {phase}\n')
        check.require(staged(profile) == expected_mods and (profile / CONFIG).read_bytes() == config_bytes,
                      'Staged mods or config changed before launch')
        launch(root, env, logs[phase, 'forge'], logs[phase, 'desktop'], host)
        host.update(config_sha256=check.sha(profile / CONFIG), staged_sha256=staged(profile),
                    no_eula_or_server_properties=not any(p.name.lower() in {'eula.txt', 'server.properties'} for p in profile.iterdir()),
                    no_crash_reports=not any((profile / 'crash-reports').glob('*.txt')))
        check.require(host['config_sha256'] == check.CONFIG_SHA and host['staged_sha256'] == expected_mods
                      and host['no_crash_reports'] and host['no_eula_or_server_properties'], 'JVM changed isolation/config or reported a crash')
        witness = host['witness'] = check.load(profile / f'r75-beekeeper-{phase}.json')
        check.require(witness['status'] != 'FAIL', f"Probe {phase} failed: {witness.get('stage')}: {witness.get('error')}")
        if phase == 'write':
            check.verify_writer(witness, arm, run_id)
            proof['written_checkpoint_sha256'] = checkpoint(profile, witness)
    return phases['read']['witness']['status']


def safe_to_discard(phases):
    return all(not host['launch_attempted'] or host['child_exit_confirmed'] for host in phases.values())


def run(opt):
    scratch, output, archived_logs, paths, hashes, config_bytes = preflight(opt)
    root, identity = SLOT['reserve_runtime'](scratch)
    logs = _logs(root, 'client')
    proof = dict(schema=check.RECEIPT_SCHEMA, arm=opt.arm, run_id=uuid4().hex, status='FAIL', phases={},
                 input_sha256=hashes, forge=check.FORGE, java=check.JAVA, ffd_version=check.FFD_VERSION,
                 ffd_file=check.FFD_FILE, config_sha256=check.CONFIG_SHA)
    try:
        proof['status'] = observe(root, paths, proof, config_bytes, logs)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt'}
        check.verify_receipt(proof)
    except ERRORS + (KeyboardInterrupt,) as ex:
        proof.update(status='FAIL', error=f'{type(ex).__name__}: {ex}')
    safe = safe_to_discard(proof['phases'])
    proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if safe else 'retain_unconfirmed_jvm'}
    if safe:
        for location, log in logs.items():
            if log.is_file():
                target = archived_logs[location]
                target.hardlink_to(log)  # Exclusive; never rewrite an older receipt or log.
                phase, kind = location
                proof['phases'][phase][kind + '_log'] = target.name
    else:
        print(f'Child exit unconfirmed; retained {root}', file=sys.stderr, flush=True)
    pending = root / 'r75-receipt.json'
    # Publish only after the whole receipt exists. If archiving fails, leave the slot and diagnostics.
    dump_new(pending, proof)
    output.hardlink_to(pending)
    if safe:
        SLOT['discard_runtime'](scratch, root, identity)
    print(f"{proof['status']}: {output}", flush=True)
    if proof['status'] == 'FAIL':
        print(proof['error'], file=sys.stderr)
    return {'PASS': 0, 'FAIL': 1, 'INCONCLUSIVE': 2}[proof['status']]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--arm', required=True, choices=('A', 'B'))
    parser.add_argument('--scratch', type=Path, default=DEFAULT_SCRATCH, help='The existing forge-validation/run directory')
    parser.add_argument('--receipt-name', required=True, type=receipt_name)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar'):
        parser.add_argument('--' + name, required=True, type=Path)
    opt = parser.parse_args()
    try:
        return run(opt)
    except ERRORS as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')


if __name__ == '__main__':
    raise SystemExit(main())
