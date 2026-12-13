"""Single-slot stock Forge + FFD 1.7.1 + real JEI R67 data-client witness."""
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
VALIDATION = REPO.parents[1] / 'work/forge-validation'
INPUTS = VALIDATION / 'inputs'
SCRATCH = VALIDATION / 'run'
CONTRACT = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT, LAUNCHER = (CONTRACT[key] for key in ('STOCK', 'SLOT', 'LAUNCHER'))
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202/bin/java.exe')
CACHE = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')
PORT = INPUTS / 'resourcefulbees-1.12.2-r67-0a6d83be.jar'
PORT_SHA = '0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af'
JEI_COORD = 'mezz.jei/jei_1.12.2/4.16.1.1013'
JEI_FILE = 'jei_1.12.2-4.16.1.1013.jar'
JEI_SHA = '52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685'
FFD = INPUTS / 'maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'jei': JEI_FILE, 'probe': 'rb-r67-data-client.jar'}
WORLD_DIR = 'rb112-r67-data-client'
PROOF_FILE = 'r67-data-client-proof.json'
SCHEMA = 'rb-r67-data-client/v1'
RECEIPT = 'rb-r67-data-client-receipt/v1'
LANES = ('breeder', 'centrifuge', 'trades')
CORE = {'omitted': {}, 'empty': {'resourcefulbees:core/v1': {}},
        'empty_list': {'resourcefulbees:core/v1': {'flower': []}}}
PACKAGE = 'local/rb112/r67client/'
LIMIT = 512 * 1024  # Includes raw slots for eleven breeders and native Offers NBT evidence.
EXPECTED = (AssertionError, OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError)
MOD_CLASSES = ('R67DataClientProbe', 'BreederLane', 'CentrifugeLane', 'TradeLane', 'JeiLane')
TRADE_STARTUP = {
    'config/resourcefulbees/honeycombs/rb_r67_uniform_trade_probe.json': Path('config/resourcefulbees/honeycombs/rb_r67_uniform_trade_probe.json'),
    **{f'datapacks/rb-r67-uniform-trades/{name}': Path(f'saves/{WORLD_DIR}/datapacks/rb-r67-uniform-trades/{name}') for name in (
        'pack.mcmeta', 'data/resourcefulbees/trade_set/beekeeper/level_3.json')},
}


def require(predicate, message):
    if not predicate:
        raise ValueError(message)


def pinned(path, expected):
    require(path.is_file() and STOCK['sha'](path, 'sha256') == expected, f'Unexpected SHA-256: {path}')


def hashes(probe):
    return {'installer': CONTRACT['FORGE_SHA'], 'port': PORT_SHA, 'ffd': STOCK['FFD_SHA256'], 'jei': JEI_SHA, 'probe': probe}


def inputs(args):
    cache = args.gradle_home.resolve(strict=True)
    pins = hashes(args.probe_sha256)
    artifacts = {'installer': INPUTS / 'forge-installer.jar', 'port': PORT, 'ffd': FFD,
                 'jei': STOCK['cached_jar'](cache, JEI_COORD, JEI_FILE), 'probe': args.probe_jar}
    paths = {key: path.resolve(strict=True) for key, path in artifacts.items()}
    for key, path in paths.items():
        pinned(path, pins[key])
    with ZipFile(paths['probe']) as jar, ZipFile(paths['port']) as port:
        prefix = b'\xca\xfe\xba\xbe\x00\x00\x00\x34'
        entries = jar.namelist()
        require(len(entries) == len(set(entries)) and all(n.startswith(PACKAGE) for n in entries if n.endswith('.class')),
                'Not an isolated R67 sidecar')
        require(all(jar.read(PACKAGE + name + '.class').startswith(prefix) for name in MOD_CLASSES), 'Not a Java 8 sidecar')
        require(b'func_71410_x' in jar.read(PACKAGE + 'R67DataClientProbe.class')
                and not any(n.startswith(PACKAGE) for n in port.namelist()), 'Not a separate SRG R67 sidecar')
        for name in TRADE_STARTUP:
            require(0 < jar.getinfo(name).file_size <= 8192, f'Invalid startup fixture: {name}')
    return cache, pins, paths


def read(path, maximum=LIMIT):
    with path.open('rb') as stream:
        raw = stream.read(maximum + 1)
    require(len(raw) <= maximum, f'Oversized evidence: {path.name}')
    return raw


def strict_json(raw):
    def unique(pairs):
        obj = dict(pairs)
        require(len(obj) == len(pairs), 'Duplicate evidence key')
        return obj

    def nonfinite(value):
        raise ValueError(f'Invalid evidence number: {value}')

    return json.loads(raw, object_pairs_hook=unique, parse_constant=nonfinite)


def validate(raw, nonce):
    require(isinstance(nonce, str) and re.fullmatch(r'[0-9a-f]{32}', nonce), 'Invalid run identity')
    require(isinstance(raw, bytes) and 0 < len(raw) <= LIMIT and raw.endswith(b'\n'), 'Invalid proof envelope')
    result = strict_json(raw)
    require(isinstance(result, dict) and result.get('schema') == SCHEMA and result.get('run') == nonce, 'Wrong proof schema/run')
    require(result.get('status') == 'COMPLETE' and 'error' not in result, f"Sidecar did not finish: {result.get('error', result.get('status'))}")
    require(result.get('world_kind') == 'integrated-local-survival-flat' and type(result.get('seed')) is int
            and result['seed'] == 9983436, 'Not the frozen integrated world')
    world = result.get('world')
    require(isinstance(world, dict) and tuple(world) == LANES, 'World lanes were not observed in order')
    last = None
    for lane in LANES:
        data = world[lane]
        require(isinstance(data, dict) and set(data) == {'start', 'end', 'observed'}, f'{lane}: invalid observation')
        start, end, observed = data['start'], data['end'], data['observed']
        require(type(start) is int and type(end) is int and 0 < start < end and (last is None or start == last + 1)
                and isinstance(observed, dict) and observed, f'{lane}: invalid native tick span or empty evidence')
        last = end
    jei = result.get('jei')
    require(isinstance(jei, dict) and jei.get('schema') == 'rb-r67-centrifuge-jei/v1', 'No JEI publication evidence')
    assertions = jei.get('assertions')
    require(jei.get('status') == 'PASS' and isinstance(assertions, dict) and assertions and all(
        state is True for state in assertions.values()), f'JEI publication difference: {assertions}')
    core = result.get('core')
    require(isinstance(core, dict) and set(core) == {'tick', *CORE} and type(core['tick']) is int
            and core['tick'] == world['breeder']['start'], 'No live core flower matrix')
    for variant in CORE:
        row = core[variant]
        require(isinstance(row, dict) and row.get('entity_id') == f'resourcefulbees:r67_core_{variant}_bee'
                and row.get('poppy') is (variant == 'empty') and row.get('dandelion') is False, f'Wrong live {variant} flower defaults')
    return {'world': world, 'core': core, 'jei': jei}


def launch(root, cache, pins, paths, receipt, *, staged=STAGED, configure=None, switches=None):
    """Shared private-client transport; probe setup and acceptance stay with each witness."""
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)) | dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | isolated
    java = JAVA.resolve(strict=True)
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    version = subprocess.run([str(java), *flags, '-version'], cwd=root, env=env, capture_output=True, timeout=20,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    version_text = version.stderr.decode('utf-8', 'replace')
    require(version.returncode == 0 and 'version "1.8.0_202"' in version_text and '64-Bit' in version_text, 'Use Java 8u202 x64')
    receipt['java_version'] = version_text.splitlines()[0]
    for key, name in staged.items():
        destination = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd')
        pinned(destination, pins[key])
    (configure or prepare_r67_profile)(profile, paths, receipt)
    if switches is None:
        switches = ['-Drb.r67DataClient.enabled=true', f"-Drb.r67DataClient.run={receipt['run']}", f'-Drb.r67DataClient.profile={profile}']
    else:
        switches = switches(profile, receipt['run'])
    (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\nfullscreen:false\nnoRealms:true\n', encoding='ascii')
    cp, natives, assets, index, forge = STOCK['organize'](cache, paths['installer'], profile)
    args = ['-Xmx2G', *flags, f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Dforge.logging.console.level=info',
            *switches,
            '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBDataQA', '--version', forge['id'],
            '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index, '--width', '1024', '--height', '768',
            '--uuid', '01a69d3f4c9c4bc28a60ad4b02f21cd3', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(java), 'cwd': str(profile), 'args': args, 'environment': {
        **isolated, 'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 '
        '-Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    with (root / 'desktop.txt').open('xb') as desktop:
        receipt['launch_attempted'] = True
        receipt['exit_code'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(root / 'client.log')],
                                              cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                              stderr=subprocess.STDOUT, timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def prepare_r67_profile(profile, paths, receipt):
    bees = profile / 'config/resourcefulbees/bees'
    bees.mkdir(parents=True)
    for variant, fixture in CORE.items():
        STOCK['write_json'](bees / f'r67_core_{variant}.json', fixture)
    receipt['startup_templates'] = {}
    with ZipFile(paths['probe']) as jar:
        for name, relative in TRADE_STARTUP.items():
            fixture = jar.read(name)
            target = profile / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('xb') as stream:
                stream.write(fixture)
            receipt['startup_templates'][name] = sha256(fixture).hexdigest()
    (profile / '.rb-r67-data-client').write_bytes((receipt['run'] + '\n').encode('ascii'))


def saved_world(profile, world_name=WORLD_DIR):
    world = profile / 'saves' / world_name
    level = world / 'level.dat'
    regions = sorted(path for path in (world / 'region').glob('*.mca') if path.is_file() and path.stat().st_size > 8192)
    require(level.is_file() and level.stat().st_size > 0 and regions, 'Missing native saved world after exit')
    return {path.relative_to(world).as_posix(): STOCK['sha'](path, 'sha256') for path in (level, *regions)}


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private desktop launcher')
    cache, pins, paths = inputs(args)
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH, 'Validation run directory was redirected')
    receipts = SLOT['receipt_directory'](scratch, None)
    require(receipts.is_dir(), 'Use the existing sibling receipts directory')
    out = receipts / args.receipt_name
    recorded = out.with_name(out.stem + '-trace.json')
    require(not any(path.exists() or path.is_symlink() for path in (out, recorded)), 'Evidence name already used')
    root, identity = SLOT['reserve_runtime'](scratch)
    receipt = {'schema': RECEIPT, 'run': uuid4().hex, 'sha256': pins, 'status': 'FAIL', 'launch_attempted': False,
               'child_exit_confirmed': False, 'exit_code': None, 'error': None, 'inputs_unchanged': False}
    published = False
    try:
        try:
            launch(root, cache, pins, paths, receipt)
        except EXPECTED as problem:
            receipt['error'] = f'{type(problem).__name__}: {problem}'
        desktop = SLOT['log_tail'](root / 'desktop.txt', 4096)
        receipt['desktop_witness'] = desktop
        receipt['child_exit_confirmed'] = CONTRACT['exit_witness'](receipt['exit_code'], desktop)
        profile = root / 'client'
        if receipt['child_exit_confirmed']:
            try:
                raw = read(profile / PROOF_FILE)
                CONTRACT['publish'](root, recorded, raw)
                receipt['trace'] = {'file': recorded.name, 'sha256': sha256(raw).hexdigest()}
                require(receipt['exit_code'] == 0, 'Private client did not exit normally')
                receipt['witness'] = validate(raw, receipt['run'])
                require({p.relative_to(profile / 'mods').as_posix() for p in (profile / 'mods').rglob('*.jar')}
                        == set(STAGED.values()), 'Unexpected staged mod')
                for key, path in paths.items():
                    pinned(path, pins[key])
                for key, name in STAGED.items():
                    pinned(profile / 'mods' / name, pins[key])
                for variant, fixture in CORE.items():
                    config = profile / 'config/resourcefulbees/bees' / f'r67_core_{variant}.json'
                    require(strict_json(read(config, 1024)) == fixture, f'Core definition changed: {variant}')
                for name, relative in TRADE_STARTUP.items():
                    pinned(profile / relative, receipt['startup_templates'][name])
                receipt['inputs_unchanged'] = True
                receipt['save_sha256'] = saved_world(profile)
                if receipt['error'] is None:
                    receipt['status'] = 'PASS'
            except EXPECTED as problem:
                receipt['error'] = receipt['error'] or f'{type(problem).__name__}: {problem}'
        if receipt['status'] != 'PASS':
            receipt['error'] = receipt['error'] or 'Private JVM exit was not confirmed'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 28000)
        receipt['disposition'] = 'discard_after_receipt' if CONTRACT['may_discard'](receipt, True) else 'retain'
        CONTRACT['publish'](root, out, (json.dumps(receipt, indent=2, ensure_ascii=False) + '\n').encode('utf-8'))
        published = True
    finally:
        if CONTRACT['may_discard'](receipt, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{receipt['status']}: {out}")
    return 0 if receipt['status'] == 'PASS' else 1


def replay(receipt, raw, trace_name, probe_sha):
    require(isinstance(receipt, dict) and receipt.get('schema') == RECEIPT and receipt.get('status') == 'PASS'
            and all(receipt.get(key) is True for key in ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
            and type(receipt.get('exit_code')) is int and receipt['exit_code'] == 0 and receipt.get('error') is None
            and receipt.get('disposition') == 'discard_after_receipt' and isinstance(receipt.get('desktop_witness'), str)
            and CONTRACT['exit_witness'](0, receipt['desktop_witness']), 'Not a successful closed private JVM receipt')
    require(receipt.get('sha256') == hashes(probe_sha) and receipt.get('trace') == {'file': trace_name, 'sha256': sha256(raw).hexdigest()},
            'Archived artifact or trace identity mismatch')
    templates = receipt.get('startup_templates')
    require(isinstance(templates, dict) and set(templates) == set(TRADE_STARTUP) and all(
        isinstance(digest, str) and re.fullmatch(r'[0-9a-f]{64}', digest) for digest in templates.values()),
        'Missing startup trade template checksums')
    save = receipt.get('save_sha256')
    require(isinstance(save, dict) and 'level.dat' in save and len(save) >= 2 and all(
        (key == 'level.dat' or re.fullmatch(r'region/r\.-?[0-9]+\.-?[0-9]+\.mca', key))
        and isinstance(value, str) and re.fullmatch(r'[0-9a-f]{64}', value) for key, value in save.items()), 'No saved native Anvil evidence')
    observed = validate(raw, receipt.get('run'))
    require(receipt.get('witness') == observed, 'Archived witness differs from the raw evidence')
    return observed


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cmds = cli.add_subparsers(required=True, dest='command')
    preflight, live, verify = (cmds.add_parser(name) for name in ('preflight', 'run', 'verify'))
    for cmd in (preflight, live, verify):
        cmd.add_argument('--probe-sha256', type=CONTRACT['digest'], required=True)
    for cmd in (preflight, live):
        cmd.add_argument('--gradle-home', type=Path, default=CACHE)
        cmd.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--receipt-name', type=CONTRACT['receipt_name'], required=True)
    verify.add_argument('receipt', type=Path)
    args = cli.parse_args()
    try:
        if args.command == 'run':
            return run(args)
        if args.command == 'preflight':
            _, pins, _ = inputs(args)
            print(json.dumps({'status': 'INPUTS_READY', 'sha256': pins}, indent=2))
        else:
            trace_path = args.receipt.with_name(args.receipt.stem + '-trace.json')
            replay(strict_json(read(args.receipt, LIMIT + 64 * 1024)), read(trace_path), trace_path.name, args.probe_sha256)
            print(f'PASS_REPLAY: {args.receipt}')
        return 0
    except EXPECTED as problem:
        print(f'{type(problem).__name__}: {problem}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
