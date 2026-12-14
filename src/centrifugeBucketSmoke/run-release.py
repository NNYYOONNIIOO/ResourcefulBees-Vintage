"""Run the centrifuge empty-bucket and sided capability witness in the canonical stock Forge slot."""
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

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
SCRATCH = REPO.parents[1] / 'work/forge-validation/run'
LAUNCHER = REPO / 'src/smoke/tools/win_private_desktop.py'
STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(REPO / 'src/smoke/tools/runtime_slot.py'))
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
STAGED = (('port_jar', 'resourcefulbees-port.jar'), ('ffd_jar', STOCK['FFD_FILE']),
          ('probe_jar', 'rb-centrifuge-bucket-probe.jar'))
PROBE = 'local/rb112/centrifugebucket/'
CLASS = PROBE + 'CentrifugeBucketProbe.class'
PORT = 'com/teamresourceful/resourcefulbees/centrifuge/BlockCentrifuge.class'
WORLD = 'rb112-centrifuge-bucket'
MARKER = '.rb-centrifuge-bucket-fixture'
ACTIONS = 'centrifuge-bucket-actions.tsv'
RESULT = 'centrifuge-bucket-result.txt'
SCHEMA = 'rb-centrifuge-bucket-actions-v1'
LIMIT = 4096
BUCKET = 'minecraft:bucket'
# Server output item/count, tanks, and the simulated contents of the resulting held container.
VANILLA = (BUCKET, 1)
RAINBOW = ('resourcefulbees:rainbow_honey_bucket', 1)
HONEY = ('resourcefulbees:honey_bucket', 1)
EXPECTED = {
    'candidate': {'mixed': (*RAINBOW, 100, 0, 'resourcefulbees_rainbow_honey', 1000),
                  'split': (*VANILLA, 500, 500, '-', 0)},
    'legacy': {'mixed': (*VANILLA, 100, 1000, '-', 0),
               'split': (*HONEY, 0, 0, 'resourcefulbees_honey', 1000)},
}
TRIALS = (('mixed', 'west', 100, 1000), ('split', 'east', 500, 500))
# Side, rejected insert sim/real, sources/dest before, simulation moved and three untouched
# tanks, real moved and three final tanks. The target is a real Resourceful Bees honey pot.
PIPE = ('east>west', 0, 0, 500, 1500, 0, 1000, 500, 1500, 0, 1000, 0, 1000, 1000)
ENV_ERRORS = (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired)


def receipt_name(value):
    if not re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use one fresh simple .json filename')
    return value


def digest(value):
    if not re.fullmatch(r'[0-9a-fA-F]{64}', value):
        raise argparse.ArgumentTypeError('Supply a full SHA-256')
    return value.lower()


def check_srg(port, probe):
    with ZipFile(port) as release, ZipFile(probe) as witness:
        if (any(name.startswith(PROBE) for name in release.namelist())
                or PORT not in release.namelist() or b'func_180639_a' not in release.read(PORT)):
            raise ValueError('Use the separate stock SRG production release')
        if any(not name.startswith(PROBE) for name in witness.namelist() if name.endswith('.class')) or CLASS not in witness.namelist():
            raise ValueError('Unexpected classes in the centrifuge bucket witness')
        code = witness.read(CLASS)
        if not all(token in code for token in (b'func_71371_a', b'func_187099_a', SCHEMA.encode('ascii'))):
            raise ValueError('Build centrifugeBucketSrgProbeJar, not its MCP precursor')


def inputs(args, scratch):
    paths = {name: getattr(args, name).resolve(strict=True) for name in
             ('java', 'gradle_home', 'installer', 'ffd_jar', 'port_jar', 'probe_jar')}
    if any(path.is_relative_to(scratch) for path in paths.values()) or not paths['gradle_home'].is_dir():
        raise ValueError('Keep original inputs and the existing Gradle cache outside the runtime')
    hashes = {name: STOCK['sha'](path, 'sha256') for name, path in paths.items() if name != 'gradle_home'}
    if hashes['installer'] != FORGE_SHA:
        raise ValueError('Wrong official Forge 1.12.2-14.23.5.2859 installer')
    if (STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID'], hashes['ffd_jar']) != ('1.7.1', 9983436, FFD_SHA):
        raise ValueError('Use the original unmapped FFD 1.7.1 (9983436)')
    if hashes['port_jar'] != args.expected_port_sha256:
        raise ValueError('Wrong production release SHA-256')
    check_srg(paths['port_jar'], paths['probe_jar'])
    return paths, hashes


def launch(root, paths, proof):
    profile, home, tmp = (root / part for part in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    local = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    local.update({key: str(home) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')})
    rejected = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in rejected} | local
    java_opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([str(paths['java']), *java_opts, '-version'], cwd=root, env=env, capture_output=True,
                             stdin=subprocess.DEVNULL, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode != 0 or b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing stock Java 8u202')
    proof['java_version'] = version.stderr.decode('utf-8', errors='replace').splitlines()[0]
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / MARKER).write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                       'guiScale:2\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for key, name in STAGED:
        staged = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd_jar')
        if STOCK['sha'](staged, 'sha256') != proof['sha256'][key]:
            raise ValueError(f'Staged JAR changed: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *java_opts, '-Dfile.encoding=UTF-8',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               "-Drb.centrifugeBucket.legacy=" + str(proof['expected'] == 'legacy').lower(),
               '-Drb.centrifugeBucket.probe=true', f'-Drb.centrifugeBucket.game={profile}', f"-Drb.centrifugeBucket.run={proof['run_id']}",
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBCentrifugeQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', '1024', '--height', '768', '--uuid', 'cc457cf9f1744cb5b948f6656f766e69a', '--accessToken', '0',
               '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    spec.write_text(json.dumps({'executable': str(paths['java']), 'cwd': str(profile), 'args': command, 'environment': local}),
                    encoding='utf-8')
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(root / 'client.log')], cwd=root,
                                            env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
                                            timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def exit_witness(code, witness):
    lines = (witness or '').splitlines()
    return (code not in (None, 259) and [line for line in lines if line.startswith('Private child exit:')]
            == [f'Private child exit: {code}'] and sum(bool(re.fullmatch(r'Private child PID: [1-9][0-9]*', line)) for line in lines) == 1)


def validate_trace(raw, run_id, expected):
    if (not re.fullmatch(r'[0-9a-f]{32}', run_id) or len(raw) > LIMIT or not raw.endswith(b'\n') or b'\r' in raw):
        raise ValueError('Invalid action trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != 4 or lines[0] != f'{SCHEMA}\t{run_id}':
        raise ValueError('Wrong trace schema, nonce or row count')
    cases, last = {}, -1
    def tick(field):
        if not re.fullmatch(r'[0-9]{1,12}', field):
            raise ValueError('Invalid world tick')
        return int(field)
    for line, (label, face, a, b) in zip(lines[1:3], TRIALS):
        fields = line.split('\t')
        after = EXPECTED[expected][label]
        if (len(fields) != 16 or fields[0] != label or fields[3:] != [face, BUCKET, '1', str(a), str(b), *map(str, after),
                                                                      *map(str, after[:2])]):
            raise ValueError(f'{label}: not {expected} bucket/tank/client-sync behavior: {line}')
        clicked, sampled = map(tick, fields[1:3])
        if clicked < last or sampled < clicked + 2:
            raise ValueError(f'{label}: missing separated native click/server observation')
        cases[label] = {'click_tick': clicked, 'observed_tick': sampled, 'held': fields[8],
                        'tanks_before': [a, b], 'tanks_after': list(after[2:4]), 'bucket_mB': after[-1]}
        last = sampled
    fields = lines[3].split('\t')
    if len(fields) != 16 or fields[0] != 'pipe' or fields[2:] != list(map(str, PIPE)) or tick(fields[1]) < last:
        raise ValueError(f'Unexpected sided capability regression: {lines[3]}')
    return {**cases, 'pipe': {'tick': tick(fields[1]), 'moved': 1000, 'source_after': [0, 1000], 'receiver_after': 1000}}


def read_bounded(path):
    with path.open('rb') as source:
        data = source.read(LIMIT + 1)
    if len(data) > LIMIT:
        raise ValueError(f'Oversized evidence: {path.name}')
    return data


def publish(root, path, data):
    draft = root / (path.name + '.draft')
    with draft.open('xb') as stream:
        stream.write(data)
        stream.flush()
        os.fsync(stream.fileno())
    path.hardlink_to(draft)  # no overwrite, same-volume atomic publication before releasing the lease


def may_discard(proof, published):
    return published and (not proof['launch_attempted'] or proof['child_exit_confirmed'])


def finish(root, trace_path, proof, paths):
    profile = root / 'client'
    raw = read_bounded(profile / ACTIONS)
    publish(root, trace_path, raw)
    proof['trace'] = {'path': trace_path.name, 'sha256': sha256(raw).hexdigest()}
    verdict = read_bounded(profile / RESULT).decode('utf-8')
    proof['verdict'] = verdict.rstrip('\n')
    if proof['exit_code'] != 0 or verdict != f"COMPLETE\t{proof['run_id']}\n":
        raise ValueError('Client did not complete all three observations with exit 0')
    saves = profile / 'saves' / WORLD
    level, region = saves / 'level.dat', saves / 'region/r.0.0.mca'
    if not level.is_file() or not level.stat().st_size or not region.is_file() or region.stat().st_size <= 8192:
        raise ValueError('Missing saved level.dat or populated Anvil region')
    proof['save_sha256'] = {path.relative_to(saves).as_posix(): STOCK['sha'](path, 'sha256') for path in (level, region)}
    proof['world_saved'] = True
    for key, name in STAGED:
        if any(STOCK['sha'](path, 'sha256') != proof['sha256'][key] for path in (paths[key], profile / 'mods' / name)):
            raise ValueError(f'Original or staged JAR changed during stock run: {key}')
    proof['cases'] = validate_trace(raw, proof['run_id'], proof['expected'])
    proof['passed'] = proof['error'] is None


def run(args):
    if os.name != 'nt':
        raise ValueError('The stock client requires the Windows private desktop')
    scratch = args.scratch.resolve(strict=True)
    if scratch != SCRATCH.resolve(strict=True):
        raise ValueError(f'Use only the canonical scratch parent: {SCRATCH}')
    paths, hashes = inputs(args, scratch)
    if args.check_only:
        print(json.dumps({'status': 'INPUTS_READY', 'sha256': hashes}, indent=2))
        return 0
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / receipt_name(args.receipt_name)
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    if any(path.exists() or path.is_symlink() for path in (receipt, trace)):
        raise FileExistsError(f'Evidence name is already in use: {receipt}')
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 'rb-centrifuge-bucket-stock/v1', 'expected': args.expect, 'run_id': uuid4().hex,
             'minecraft': STOCK['MINECRAFT'], 'forge': STOCK['FORGE'], 'ffd': '1.7.1:9983436', 'passed': False,
             'inputs': {key: str(path) for key, path in paths.items()}, 'sha256': hashes,
             'launch_attempted': False, 'child_exit_confirmed': False, 'exit_code': None, 'world_saved': False, 'error': None}
    published = False
    try:
        try:
            launch(root, paths, proof)
        except ENV_ERRORS + (KeyboardInterrupt,) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        proof['child_exit_confirmed'] = exit_witness(proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                finish(root, trace, proof, paths)
            except ENV_ERRORS as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        elif proof['error'] is None:
            proof['error'] = 'No confirmed private JVM exit'
        if not proof['passed']:
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if may_discard(proof, True) else 'retain'}
        publish(root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept the canonical slot for inspection: {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'} {args.expect}: {receipt}")
    return 0 if proof['passed'] else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar'):
        cli.add_argument(f'--{name}', type=Path, required=True)
    cli.add_argument('--scratch', type=Path, default=SCRATCH)
    cli.add_argument('--expected-port-sha256', type=digest, required=True)
    cli.add_argument('--receipt-name', type=receipt_name, required=True)
    cli.add_argument('--expect', choices=tuple(EXPECTED), required=True)
    cli.add_argument('--check-only', action='store_true', help='Check pins and SRG archives without creating a slot')
    try:
        return run(cli.parse_args())
    except ENV_ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
