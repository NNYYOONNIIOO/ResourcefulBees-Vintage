"""Run the same machine-intake actions on stock R54 (control) and R55 (candidate)."""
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

REPO = Path(__file__).resolve().parents[2]
SCRATCH = REPO.parents[1] / 'work/forge-validation/run'
# Pure helpers from the signed-off R54 smoke. No other fixture is started or staged.
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT = LEASE['STOCK'], LEASE['SLOT']
SCHEMA = 'rb-machine-honey-intake-v1'
WORLD = 'rb112-machine-honey-intake'
ACTIONS = 'machine-intake-actions.tsv'
RESULT = 'machine-intake-result.txt'
PACK = '00-rb-intake-water'
TAGS = {'pack.mcmeta': b'{"pack":{"pack_format":3,"description":"RB water intake witness"}}\n',
        'data/c/tags/fluid/honey.json': b'{"values":["minecraft:water"]}\n'}
PROBE = 'local/rb112/machineintake/'
CLASS = PROBE + 'MachineHoneyIntakeProbe.class'
PORT_CLASSES = ('com/teamresourceful/resourcefulbees/solidification/BlockSolidificationChamber.class',
                'com/teamresourceful/resourcefulbees/generator/BlockHoneyGenerator.class')
RELEASES = {'r54': '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149',
            'r55': 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'}
STAGED = {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': 'rb-machine-honey-intake-probe.jar'}
MACHINES = {'chamber': ('11,65,8', 'west'), 'generator': ('5,65,8', 'east')}
ORDER = (('default', 'chamber'), ('default', 'generator'), ('add', None), ('tagged', 'chamber'), ('tagged', 'generator'),
         ('remove', None), ('withdrawn', 'chamber'), ('withdrawn', 'generator'), ('draw', 'chamber'), ('draw', 'generator'))
WATER, BUCKET = 'minecraft:water_bucket,1', 'minecraft:bucket,1'
DRY, WET = '-,0', 'water,1000'
ERRORS = (AssertionError, KeyError, BadZipFile, OSError, ValueError, subprocess.TimeoutExpired)


def check_srg(port, probe):
    with ZipFile(port) as release, ZipFile(probe) as witness:
        names = release.namelist()
        if any(name.startswith(PROBE) for name in names) or any(
                entry not in names or b'func_180639_a' not in release.read(entry) for entry in PORT_CLASSES):
            raise ValueError('Use the separate stock SRG production release')
        classes = [name for name in witness.namelist() if name.endswith('.class')]
        if CLASS not in classes or len(set(classes)) != len(classes) or any(not name.startswith(PROBE) for name in classes):
            raise ValueError('Unexpected classes in the machine-intake sidecar')
        code = witness.read(CLASS)
        if not all(name in code for name in (b'func_71371_a', b'func_187099_a', b'func_71165_d', SCHEMA.encode('ascii'))):
            raise ValueError('Use the remapped machineHoneyIntakeSrgProbeJar, not the MCP precursor')


def inputs(args, scratch):
    paths = {key: getattr(args, key).resolve(strict=True) for key in
             ('java', 'gradle_home', 'installer', 'ffd_jar', 'port_jar', 'probe_jar')}
    if any(path.is_relative_to(scratch) for path in paths.values()) or not paths['gradle_home'].is_dir():
        raise ValueError('Original inputs and cache must be outside the runtime')
    hashes = {key: STOCK['sha'](path, 'sha256') for key, path in paths.items() if key != 'gradle_home'}
    if hashes['installer'] != LEASE['FORGE_SHA'] or hashes['ffd_jar'] != LEASE['FFD_SHA']:
        raise ValueError('Use the pinned Forge 2859 installer and unmapped FFD 1.7.1 / 9983436')
    if hashes['port_jar'] != args.expected_port_sha256 or hashes['port_jar'] != RELEASES[args.release]:
        raise ValueError('Wrong independently pinned stock R54/R55 production JAR')
    if hashes['probe_jar'] != args.expected_probe_sha256:
        raise ValueError('Sidecar SHA-256 mismatch (reuse one frozen sidecar for both legs)')
    check_srg(paths['port_jar'], paths['probe_jar'])
    return paths, hashes


def launch(root, paths, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    local = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    unwanted = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: val for key, val in os.environ.items() if key.upper() not in unwanted} | local
    jvm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([str(paths['java']), *jvm, '-version'], cwd=root, env=env, capture_output=True,
                             stdin=subprocess.DEVNULL, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing stock Java 8u202')
    proof['java_version'] = version.stderr.decode('utf-8', errors='replace').splitlines()[0]
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / '.rb-machine-intake-fixture').write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                       'guiScale:2\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for key, name in STAGED.items():
        staged = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd_jar')
        if STOCK['sha'](staged, 'sha256') != proof['sha256'][key]:
            raise ValueError(f'Staged JAR changed: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *jvm, '-Dfile.encoding=UTF-8',
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Drb.machineIntake.probe=true', f'-Drb.machineIntake.game={profile}', f"-Drb.machineIntake.run={proof['run_id']}",
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBIntakeQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', '1024', '--height', '768', '--uuid', 'a09740fd3d78455d8bf90e42d5ff950a', '--accessToken', '0',
               '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    spec.write_text(json.dumps({'executable': str(paths['java']), 'cwd': str(profile), 'args': command, 'environment': local}),
                    encoding='utf-8')
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
                                            timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def number(value):
    if not re.fullmatch(r'[1-9][0-9]{0,11}', value):
        raise ValueError(f'Invalid event tick, packet number or save count: {value!r}')
    return int(value)


def close_count(line):
    fields = line.split('\t')
    if len(fields) != 4 or fields[0] != 'close' or fields[2:] != ['1', '1']:
        raise ValueError('Missing stopped-and-detached world save')
    return number(fields[1])


def validate_trace(raw, run_id, release):
    if (release not in RELEASES or not re.fullmatch(r'[0-9a-f]{32}', run_id) or len(raw) > 8192
            or not raw.endswith(b'\n') or b'\r' in raw):
        raise ValueError('Invalid trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != len(ORDER) + 2 or lines[0] != f'{SCHEMA}\t{run_id}':
        raise ValueError('Wrong trace schema, nonce or row count')
    save_events = close_count(lines[-1])
    candidate = release == 'r55'
    last_tick, last_packets, claimed = 0, {}, {}
    rows = []

    def timing(start, observed, span):
        nonlocal last_tick
        start, observed = number(start), number(observed)
        if start < last_tick or observed < start + span:
            raise ValueError('Server event sampled too soon or out of order')
        last_tick = observed
        return start, observed

    def packet(machine, anchor, value, contents, allow, changed):
        fields = value.split(',')
        if len(fields) != 4 or fields[1:] != [*contents.split(','), str(allow) if candidate else '-']:
            raise ValueError(f'{machine}: received Tile payload does not match the observed contents/policy: {value}')
        anchor, seq = number(anchor), number(fields[0])
        if anchor < last_packets.get(machine, 0) or seq < anchor or (changed and seq == anchor):
            raise ValueError(f'{machine}: stale Tile packet after a state change')
        if claimed.setdefault(seq, (machine, value)) != (machine, value):
            raise ValueError('One Tile packet serial was replayed for different data or positions')
        last_packets[machine] = seq
        return {'before_seq': anchor, 'received_seq': seq, 'fluid': fields[1], 'mB': int(fields[2]),
                'policy_water': None if fields[3] == '-' else bool(int(fields[3]))}

    for line, (step, machine) in zip(lines[1:-1], ORDER):
        f = line.split('\t')
        if machine is None:
            added = step == 'add'
            if len(f) != 15 or f[:2] != ['reload', step] or f[4:7] != ['1', '1', str(int(added))]:
                raise ValueError(f'{step}: missing native CommandReload, client confirmation or pack action')
            triggered, observed = timing(f[2], f[3], 8)
            content = WET if candidate and not added else DRY
            allowed = int(candidate and added)
            expected = f'{content},{allowed}'
            states = {}
            for i, name in enumerate(MACHINES):
                server, client, anchor, update = f[7+4*i:11+4*i]
                if (server, client) != (expected, expected):
                    raise ValueError(f'{step}/{name}: wrong server/client tank or bucket simulation: {server} vs {client}')
                states[name] = {'server': server, 'client': client, 'packet': packet(name, anchor, update, content, allowed, candidate)}
            rows.append({'action': step, 'command_tick': triggered, 'observed_tick': observed, 'machines': states})
            continue
        taken = candidate and step in ('tagged', 'draw')
        held_in = BUCKET if step == 'draw' else WATER
        held_out = (WATER if step == 'draw' else BUCKET) if taken else held_in
        before = WET if candidate and step in ('withdrawn', 'draw') else DRY
        after = WET if candidate and step in ('tagged', 'withdrawn') else DRY
        allowed = int(candidate and step == 'tagged')
        wanted = [held_in, f'{before},{allowed}', f'{after},{allowed}', f'{after},{allowed}', held_out, held_out, str(int(not taken))]
        if (len(f) != 17 or f[:5] != ['click', step, machine, *MACHINES[machine]] or f[7] != '1' or f[8:15] != wanted):
            raise ValueError(f'{step}/{machine}: not the expected {release} native use, hand, tank or simulation: {line}')
        clicked, observed = timing(f[5], f[6], 2)
        update = packet(machine, f[15], f[16], after, allowed, taken)
        rows.append({'action': step, 'machine': machine, 'pos': f[3], 'face': f[4], 'click_tick': clicked, 'observed_tick': observed,
                     'requested': held_in, 'before': f[9], 'server': f[10], 'client': f[11], 'held': held_out, 'packet': update})
    return {'steps': rows, 'stop_save_events': save_events, 'server_stopped': True, 'client_detached': True}


def bounded(path, limit):
    with path.open('rb') as stream:
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f'Oversized witness: {path.name}')
    return data


def finish(root, trace_path, proof, paths):
    profile = root / 'client'
    raw = bounded(profile / ACTIONS, 8192)
    LEASE['publish'](root, trace_path, raw)
    proof['trace'] = {'path': trace_path.name, 'sha256': sha256(raw).hexdigest()}
    verdict = bounded(profile / RESULT, 2048).decode('utf-8')
    proof['verdict'] = verdict.rstrip('\n')
    if proof['exit_code'] != 0 or verdict != f"COMPLETE\t{proof['run_id']}\n":
        raise ValueError('Did not complete and stop the integrated world cleanly with JVM exit 0')
    lines = raw.decode('ascii').splitlines()
    if not lines or lines[0] != f"{SCHEMA}\t{proof['run_id']}":
        raise ValueError('The stop witness is not bound to this run')
    close_count(lines[-1])
    save = profile / 'saves' / WORLD
    level, region = save / 'level.dat', save / 'region/r.0.0.mca'
    if not level.is_file() or not level.stat().st_size or not region.is_file() or region.stat().st_size <= 8192:
        raise ValueError('Missing saved level.dat or populated machine Anvil region')
    proof['save_sha256'] = {p.relative_to(save).as_posix(): STOCK['sha'](p, 'sha256') for p in (level, region)}
    proof['world_saved'] = True
    if (save / 'datapacks' / PACK).exists():
        raise ValueError('Water datapack was not withdrawn from the saved world')
    for name, expected in TAGS.items():
        if bounded(profile / f'withdrawn-{PACK}' / name, 1024) != expected:
            raise ValueError(f'Withdrawn datapack bytes do not match the fixed input: {name}')
    proof['withdrawn_pack_sha256'] = {name: sha256(data).hexdigest() for name, data in TAGS.items()}
    for key, name in STAGED.items():
        if any(STOCK['sha'](path, 'sha256') != proof['sha256'][key] for path in (paths[key], profile / 'mods' / name)):
            raise ValueError(f'Original or staged JAR changed during the run: {key}')
    proof['observations'] = validate_trace(raw, proof['run_id'], proof['release'])
    proof['passed'] = proof['error'] is None


def may_discard(proof, published):
    return LEASE['may_discard'](proof, published) and (not proof['launch_attempted'] or proof['world_saved'])


def run(args):
    if os.name != 'nt':
        raise ValueError('This stock client requires the Windows private desktop')
    scratch = args.scratch.resolve(strict=True)
    if scratch != SCRATCH.resolve(strict=True):
        raise ValueError(f'Only the canonical slot parent is supported: {SCRATCH}')
    paths, hashes = inputs(args, scratch)
    if args.check_only:
        print(json.dumps({'status': 'INPUTS_READY_NOT_LAUNCHED', 'release': args.release, 'sha256': hashes}, indent=2))
        return 0
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / LEASE['receipt_name'](args.receipt_name)
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    if any(path.exists() or path.is_symlink() for path in (receipt, trace)):
        raise FileExistsError(f'Evidence name already used: {receipt}')
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 1, 'probe': SCHEMA, 'run_id': uuid4().hex, 'release': args.release, 'minecraft': STOCK['MINECRAFT'],
             'forge': STOCK['FORGE'], 'ffd': '1.7.1:9983436', 'mode': 'stock integrated client', 'passed': False,
             'inputs': {k: str(v) for k, v in paths.items()}, 'sha256': hashes, 'launch_attempted': False,
             'child_exit_confirmed': False, 'exit_code': None, 'world_saved': False, 'error': None}
    published = False
    try:
        try:
            launch(root, paths, proof)
        except ERRORS + (KeyboardInterrupt,) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        proof['child_exit_confirmed'] = LEASE['exit_witness'](proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                finish(root, trace, proof, paths)
            except ERRORS as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        elif proof['error'] is None:
            proof['error'] = 'No confirmed private JVM exit'
        if not proof['passed']:
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if may_discard(proof, True) else 'retain'}
        LEASE['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained the canonical slot for inspection: {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'} {args.release}: {receipt}")
    return 0 if proof['passed'] else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar'):
        cli.add_argument(f'--{name}', type=Path, required=True)
    cli.add_argument('--scratch', type=Path, default=SCRATCH)
    cli.add_argument('--expected-port-sha256', type=LEASE['digest'], required=True)
    cli.add_argument('--expected-probe-sha256', type=LEASE['digest'], required=True)
    cli.add_argument('--receipt-name', type=LEASE['receipt_name'], required=True)
    cli.add_argument('--release', choices=RELEASES, required=True)
    cli.add_argument('--check-only', action='store_true', help='Verify pins and SRG without reserving or launching anything')
    try:
        return run(cli.parse_args())
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
