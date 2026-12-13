"""Stock SRG R55 default / R56 opt-in / R57 typed world overrides, one leased client at a time."""
import argparse
from hashlib import sha256
from io import BytesIO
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
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT, SCRATCH = (LEASE[key] for key in ('STOCK', 'SLOT', 'SCRATCH'))
SCHEMA, WORLD, COAL = 'rb-bee-death-loot-v1', 'rb112-bee-death-loot', 'resourcefulbees:coal_bee'
TYPED_SCHEMA = 'rb-bee-death-loot-typed-v1'
ACTIONS, RESULT = 'bee-death-loot-actions.tsv', 'bee-death-loot-result.txt'
TABLE = 'data/resourcefulbees/loot_table/entities/coal_bee.json'
ACTIVE = Path('config/resourcefulbees/resources') / TABLE
PARKED = 'bee-death-loot-withdrawn-coal_bee.json'
PACK_FILE, PACK_ARCHIVE = 'z_rb_death_loot_typed.zip', 'bee-death-loot-typed-packs'
PACK_META = b'{"pack":{"pack_format":1,"description":"RB typed death loot probe"}}\n'
PACK_TYPES = {'entity-empty': 'minecraft:entity', 'alias-empty': 'entity',
              'typed-active': 'minecraft:entity', 'bad-type': 'minecraft:block'}
PROBE = 'local/rb112/beedeathloot/'
PORT = 'com/teamresourceful/resourcefulbees/'
R55 = 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'
R56 = '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b'
STAGED = {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': 'rb-bee-death-loot-probe.jar'}
PHASES = {'r55': ('default',), 'r56': ('default', 'generate', 'before_reload', 'enable', 'dry', 'wet', 'withdraw', 'restored')}
PHASES['r57'] = PHASES['r56'][:6] + ('install_entity_empty', 'entity_empty', 'remove_entity_empty', 'lower_restored',
                                   'install_alias_empty', 'alias_empty', 'install_typed_active', 'typed_active',
                                   'install_bad_type', 'reject_retained')
COMMANDS = {'generate': (2, '1'), 'enable': (8, '1'), 'withdraw': (8, '0')}
TYPED_COMMANDS = {'install_entity_empty': (8, '1'), 'remove_entity_empty': (8, '1'), 'install_alias_empty': (8, '1'),
                  'install_typed_active': (8, '0'), 'install_bad_type': (8, '0')}
PACK_PHASES = dict(zip(('install_entity_empty', 'entity_empty', 'install_alias_empty', 'alias_empty',
                        'install_typed_active', 'typed_active', 'install_bad_type', 'reject_retained'),
                       ('entity-empty', 'entity-empty', 'alias-empty', 'alias-empty',
                        'typed-active', 'typed-active', 'bad-type', 'bad-type')))
EXPORT = {'pools': [{'rolls': {'min': 1, 'max': 10, 'type': 'minecraft:uniform'},
                     'entries': [{'type': 'minecraft:item', 'name': 'resourcefulbees:pollen',
                                  'condition': {'type': 'resourcefulbees:bee_has_nectar'},
                                  'modifier': {'type': 'resourcefulbees:random_pollen_recipe'}}]}]}
ERRORS = (ValueError, OSError, KeyError, BadZipFile, subprocess.TimeoutExpired)


def schema_for(release):
    return TYPED_SCHEMA if release == 'r57' else SCHEMA


def verify_probe(probe, release=None):
    with ZipFile(probe) as jar:
        names = [name for name in jar.namelist() if name.endswith('.class')]
        main = PROBE + 'BeeDeathLootProbe.class'
        if main not in names or len(set(names)) != len(names) or any(not n.startswith(PROBE) for n in names):
            raise ValueError('Use the separate bee death-loot sidecar only')
        code = jar.read(main)
        if not code.startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x34') or not all(
                x in code for x in (SCHEMA.encode(), b'func_71371_a', b'func_78764_a', b'func_71165_d')):
            raise ValueError('Sidecar must be stock SRG Java 8 (not the mapped MCP jar)')
        if release == 'r57' and TYPED_SCHEMA.encode() not in code:
            raise ValueError('R57 needs the typed-world-override sidecar, not the archived R55/R56 sidecar')


def verify_port(port, release):
    with ZipFile(port) as jar:
        names = set(jar.namelist())
        bee = PORT + 'entity/EntityResourcefulBee.class'
        loot = PORT + 'loot/BeeDeathLoot.class'
        shipped = {TABLE, 'assets/resourcefulbees/loot_tables/entities/coal_bee.json'}
        if shipped & names or any(name.startswith(PROBE) for name in names):
            raise ValueError('Shipped coal table or embedded sidecar would invalidate the default control')
        if bee not in names or PORT + 'item/ItemPollen.class' not in names:
            raise ValueError('Not the Resourceful Bees stock release')
        code = jar.read(bee)
        enabled = release in ('r56', 'r57')
        if b'func_70619_bc' not in code or (loot in names) != enabled or (
                enabled and not all(x in code for x in (b'func_70628_a', b'serverBeeDeathLoot', b'dropPollen'))):
            raise ValueError('Wrong SRG release role (R55 default control vs activated death loot)')


def inputs(args, scratch):
    paths = {key: getattr(args, key).resolve(strict=True) for key in
             ('java', 'gradle_home', 'installer', 'ffd_jar', 'port_jar', 'probe_jar')}
    if not paths['gradle_home'].is_dir() or any(path.is_relative_to(scratch) for path in paths.values()):
        raise ValueError('Frozen inputs/cache must be outside the canonical runtime')
    hashes = {key: STOCK['sha'](path, 'sha256') for key, path in paths.items() if key != 'gradle_home'}
    if (hashes['installer'], hashes['ffd_jar']) != (LEASE['FORGE_SHA'], LEASE['FFD_SHA']):
        raise ValueError('Use pinned Forge 2859 installer and unmapped FFD 1.7.1 / 9983436')
    if (hashes['port_jar'] != args.expected_port_sha256 or (hashes['port_jar'] == R55) != (args.release == 'r55')
            or args.release == 'r57' and hashes['port_jar'] == R56):
        raise ValueError('Wrong release SHA; use the separately pinned archive for this role')
    if hashes['probe_jar'] != args.expected_probe_sha256:
        raise ValueError('Sidecar hash changed; use the same frozen sidecar in both legs')
    verify_port(paths['port_jar'], args.release)
    verify_probe(paths['probe_jar'], args.release)
    return paths, hashes


def launch(root, paths, proof):
    profile, home, tmp = (root / part for part in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
    jvm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}']
    version = subprocess.run([str(paths['java']), *jvm, '-version'], cwd=root, env=env, capture_output=True,
                             stdin=subprocess.DEVNULL, timeout=20, creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.0_202"' not in version.stderr:
        raise ValueError('Use the existing stock Java 8u202')
    proof['java_version'] = version.stderr.decode(errors='replace').splitlines()[0]
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / '.rb-bee-death-loot-fixture').write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_bytes(b'lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                          b'guiScale:2\nenableVsync:false\nmaxFps:30\n')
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
               '-Drb.beeDeathLoot.probe=true', f'-Drb.beeDeathLoot.game={profile}',
               f"-Drb.beeDeathLoot.run={proof['run_id']}", f"-Drb.beeDeathLoot.release={proof['release']}",
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBDeathLootQA',
               '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', '1024', '--height', '768', '--uuid', '28d67de12fd3418ebccd09f0f9630fbf', '--accessToken', '0',
               '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    spec.write_text(json.dumps({'executable': str(paths['java']), 'cwd': str(profile), 'args': command, 'environment': local}), encoding='utf-8')
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop, stderr=subprocess.STDOUT,
                                            timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def number(text, zero=False):
    if not re.fullmatch(r'(0|[1-9][0-9]{0,11})' if zero else r'[1-9][0-9]{0,11}', text):
        raise ValueError(f'Bad evidence integer: {text!r}')
    return int(text)


def close_count(line):
    fields = line.split('\t')
    if len(fields) != 4 or fields[0] != 'close' or fields[2:] != ['1', '1']:
        raise ValueError('Missing saved/stopped/detached witness')
    return number(fields[1])


def uuid(text):
    return bool(re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', text))


def validate_trace(raw, nonce, release, export_sha, pack_hashes=None):
    if (release not in PHASES or not re.fullmatch(r'[0-9a-f]{32}', nonce) or len(raw) > 8192
            or not raw.endswith(b'\n') or b'\r' in raw):
        raise ValueError('Invalid trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    head, phases = lines[0].split('\t'), PHASES[release]
    if len(lines) != len(phases) + 2 or len(head) != 5 or head[:4] != [schema_for(release), nonce, release, WORLD] or not uuid(head[4]):
        raise ValueError('Wrong nonce, release/world, host or row count')
    if (export_sha is None) != (release == 'r55') or (export_sha and not re.fullmatch(r'[0-9a-f]{64}', export_sha)):
        raise ValueError('Missing or unexpected original exported coal table')
    typed = release == 'r57'
    if typed:
        if (not pack_hashes or set(pack_hashes) != set(PACK_TYPES) or len(set(pack_hashes.values())) != len(PACK_TYPES)
                or any(not re.fullmatch(r'[0-9a-f]{64}', digest) for digest in pack_hashes.values())):
            raise ValueError('Missing or invalid typed world ZIP witnesses')
    elif pack_hashes is not None:
        raise ValueError('Unexpected typed world ZIP witnesses for historical leg')
    commands = COMMANDS | TYPED_COMMANDS if typed else COMMANDS
    seen_bees, previous, rows = set(), 0, []
    for phase, line in zip(phases, lines[1:-1]):
        f = line.split('\t')
        if phase in commands:
            delay, file_present = commands[phase]
            if len(f) != (12 if typed else 9) or f[:2] != ['cmd', phase] or f[4:8] != ['1', '1', file_present, export_sha]:
                raise ValueError(f'{phase}: wrong operator command/ack/export witness')
            event, tick = map(number, f[2:4])
            count = number(f[8], True)
            if event < previous or tick < event + delay or ((count > 0) != (phase == 'generate')):
                raise ValueError(f'{phase}: command order, delay or count invalid')
            rows.append({'phase': phase, 'command': '/resourcefulbees generate loot' if phase == 'generate' else '/reload',
                         'tick': event, 'observed_tick': tick, 'config_table_present': file_present == '1', 'generated_count': count})
            if typed:
                canceled = phase == 'install_bad_type'
                feedback = 'rejected' if canceled else 'generated' if phase == 'generate' else 'success'
                if f[9:11] != ['1' if canceled else '0', feedback]:
                    raise ValueError(f'{phase}: wrong final Forge command cancellation or client feedback')
                rows[-1].update(command_canceled=canceled, client_feedback=feedback)
        else:
            wet = '0' if phase == 'dry' else '1'
            present = '1' if phase in ('before_reload', 'dry', 'wet', 'entity_empty', 'lower_restored', 'alias_empty') else '0'
            if (len(f) != (17 if typed else 16) or f[:2] != ['death', phase] or not uuid(f[2]) or f[2] == head[4] or f[2] in seen_bees
                    or f[3:6] != [COAL, wet, wet] or f[9:14] != ['1', '1', 'player', '1', present]):
                raise ValueError(f'{phase}: wrong bee identity, nectar, native death/drop events or export state')
            spawn, event, tick = map(number, f[6:9])
            net, world = (number(v, True) for v in f[14:16])
            active = phase in ('wet', 'lower_restored', 'typed_active', 'reject_retained')
            if spawn < previous or event < spawn or tick < event + 3 or net != world or not (
                    1 <= world <= 10 if active else world == 0):
                raise ValueError(f'{phase}: wrong death order, captured or world pollen count')
            seen_bees.add(f[2])
            rows.append({'phase': phase, 'bee_uuid': f[2], 'species': COAL, 'nectar': wet == '1', 'spawn_tick': spawn,
                         'death_tick': event, 'observed_tick': tick, 'captured_pollen': net, 'world_pollen': world,
                         'config_table_present': present == '1'})
        if typed:
            pack = PACK_PHASES.get(phase)
            digest = pack_hashes[pack] if pack else None
            if f[-1] != (digest or '-'):
                raise ValueError(f'{phase}: wrong on-disk world ZIP witness')
            rows[-1].update(world_pack=pack, world_pack_sha256=digest)
        previous = tick
    return {'world': WORLD, 'host_uuid': head[4], 'steps': rows, 'save_events': close_count(lines[-1]),
            'server_stopped': True, 'client_detached': True}


def bounded(path, limit=8192):
    with path.open('rb') as source:
        raw = source.read(limit + 1)
    if not raw or len(raw) > limit:
        raise ValueError(f'Missing or oversized witness: {path.name}')
    return raw


def validate_export(raw):
    def no_duplicates(pairs):
        result = dict(pairs)
        if len(result) != len(pairs):
            raise ValueError('Duplicate loot table field')
        return result

    table = json.loads(raw, object_pairs_hook=no_duplicates)
    # Direct bound type/equality rejects booleans/floats posing as integer rolls.
    if table != EXPORT or any(type(v) is not int for k, v in table['pools'][0]['rolls'].items() if k != 'type'):
        raise ValueError('Wrong coal loot exporter payload')
    return sha256(raw).hexdigest()


def validate_world_pack(raw, kind, original):
    marker = f'"type":"{PACK_TYPES[kind]}",'.encode('ascii')
    expected = b'{' + marker + b'"pools":[]}\n'
    if kind == 'typed-active':
        brace = original.index(b'{')
        expected = original[:brace + 1] + marker + original[brace + 1:]
    with ZipFile(BytesIO(raw)) as jar:
        if sorted(jar.namelist()) != sorted(('pack.mcmeta', TABLE)):
            raise ValueError(f'{kind}: expected only pack metadata and the exact coal-table path')
        for name, value in (('pack.mcmeta', PACK_META), (TABLE, expected)):
            entry = jar.getinfo(name)
            if entry.file_size != len(value) or jar.read(entry) != value:
                raise ValueError(f'{kind}: unexpected {name} payload')
    return sha256(raw).hexdigest()


def finish(root, trace, table, proof, paths, pack_paths=()):
    profile = root / 'client'
    raw = bounded(profile / ACTIONS)
    LEASE['publish'](root, trace, raw)
    proof['trace'] = {'path': trace.name, 'sha256': sha256(raw).hexdigest()}
    proof['verdict'] = bounded(profile / RESULT, 2048).decode('utf-8').rstrip('\n')
    nonce = proof['run_id']
    lines = raw.decode('ascii').splitlines()
    release = proof['release']
    if not lines[0].startswith(f'{schema_for(release)}\t{nonce}\t{release}\t{WORLD}\t'):
        raise ValueError('Save/stop witness belongs to another run')
    close_count(lines[-1])
    save = profile / 'saves' / WORLD
    level, region = save / 'level.dat', save / 'region/r.0.0.mca'
    if not level.is_file() or not level.stat().st_size or not region.is_file() or region.stat().st_size <= 8192:
        raise ValueError('Missing saved level.dat or populated arena Anvil region')
    proof['save_sha256'] = {p.relative_to(save).as_posix(): STOCK['sha'](p, 'sha256') for p in (level, region)}
    proof['world_saved'] = True
    parked, active = profile / PARKED, profile / ACTIVE
    export_sha = None
    pack_hashes = None
    if parked.is_file() or active.is_file():
        original = bounded(parked if parked.is_file() else active)
        LEASE['publish'](root, table, original)
        proof['coal_export'] = {'path': table.name, 'sha256': sha256(original).hexdigest()}
        export_sha = validate_export(original)
    if (proof['exit_code'] != 0 or proof['verdict'] != f'COMPLETE\t{nonce}' or active.exists()
            or parked.is_file() != (release in ('r56', 'r57'))):
        raise ValueError('Incomplete death/withdrawal scenario or JVM did not quit cleanly')
    if release == 'r57':
        proof['world_packs'], pack_hashes = {}, {}
        for kind, target in zip(PACK_TYPES, pack_paths):
            path = save / 'datapacks' / PACK_FILE if kind == 'bad-type' else profile / PACK_ARCHIVE / (kind + '.zip')
            data = bounded(path)
            digest = validate_world_pack(data, kind, original)
            LEASE['publish'](root, target, data)
            pack_hashes[kind] = digest
            proof['world_packs'][kind] = {'path': target.name, 'sha256': digest}
    for key, name in STAGED.items():
        if any(STOCK['sha'](p, 'sha256') != proof['sha256'][key] for p in (paths[key], profile / 'mods' / name)):
            raise ValueError(f'Original or staged JAR changed: {key}')
    proof['observations'] = validate_trace(raw, nonce, release, export_sha, pack_hashes)
    proof['passed'] = proof['error'] is None


def may_discard(proof, published):
    return (LEASE['may_discard'](proof, published) and (not proof['launch_attempted'] or proof['world_saved'])
            and (proof.get('release') != 'r57' or proof['passed'] or not proof['launch_attempted']))


def evidence_paths(directory, name, release=None):
    receipt = directory / LEASE['receipt_name'](name)
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    table = receipt.with_name(receipt.stem + '-coal-table.json')
    packs = tuple(receipt.with_name(f'{receipt.stem}-{kind}.zip') for kind in PACK_TYPES) if release == 'r57' else ()
    paths = (receipt, trace, table, *packs)
    for path in paths:
        if path.exists() or path.is_symlink():
            raise FileExistsError(f'Evidence name already used: {path}')
    return paths


def run(args):
    if os.name != 'nt':
        raise ValueError('The stock private-desktop witness requires Windows')
    scratch = args.scratch.resolve(strict=True)
    if scratch != SCRATCH.resolve(strict=True):
        raise ValueError(f'Use only the canonical slot parent: {SCRATCH}')
    paths, hashes = inputs(args, scratch)
    if args.check_only:
        print(json.dumps({'status': 'INPUTS_READY_NOT_LAUNCHED', 'release': args.release, 'sha256': hashes}, indent=2))
        return 0
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt, trace, table, *packs = evidence_paths(receipts, args.receipt_name, args.release)
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 1, 'probe': schema_for(args.release), 'run_id': uuid4().hex, 'release': args.release,
             'minecraft': STOCK['MINECRAFT'], 'forge': STOCK['FORGE'], 'ffd': '1.7.1:9983436',
             'mode': 'stock integrated client', 'inputs': {k: str(v) for k, v in paths.items()}, 'sha256': hashes,
             'passed': False, 'error': None, 'launch_attempted': False, 'child_exit_confirmed': False,
             'exit_code': None, 'world_saved': False}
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
                finish(root, trace, table, proof, paths, packs)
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
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'} {args.release}: {receipt}")
    return 0 if proof['passed'] else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'ffd-jar', 'port-jar', 'probe-jar'):
        cli.add_argument('--' + name, type=Path, required=True)
    cli.add_argument('--scratch', type=Path, default=SCRATCH)
    for key in ('port', 'probe'):
        cli.add_argument(f'--expected-{key}-sha256', type=LEASE['digest'], required=True)
    cli.add_argument('--receipt-name', type=LEASE['receipt_name'], required=True)
    cli.add_argument('--release', choices=PHASES, required=True)
    cli.add_argument('--check-only', action='store_true', help='Verify hashes/roles and SRG without reserving the slot or starting Java')
    try:
        return run(cli.parse_args())
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
