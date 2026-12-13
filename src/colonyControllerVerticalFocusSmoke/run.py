"""R76 short Routes client fixture: isolated offline SRG build, single-slot run and cold verify."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import runpy
from shutil import copyfile
import subprocess
from tempfile import mkdtemp
from types import FunctionType
from uuid import uuid4
from zipfile import ZipFile

from route_contract import LEGACY, SCHEMA, parse_trace, panel_trace

HERE = Path(__file__).resolve().parent
OFFHAND_PATH = HERE.parent / 'colonyControllerOffhandMouseSmoke/run.py'
# Reuse the fixed cache, JVM lease and launcher plumbing, not its Mouse 4 fixture.
if sha256(OFFHAND_PATH.read_bytes()).hexdigest() != '542c676b806d31800d29ca92657bc96449bf779f2e307693c054109b9260736f':
    raise ValueError('Review the frozen Mouse 4 runner before reusing a different version')
OFFHAND = runpy.run_path(str(OFFHAND_PATH))
LEASE, SLOT, STOCK, SHA = (OFFHAND[k] for k in ('LEASE', 'SLOT', 'STOCK', 'SHA'))
VALIDATION = OFFHAND['VALIDATION']
WORK = VALIDATION / 'tmp/colony-controller-route-keys-r76'
PORT = VALIDATION / 'tmp/r75-beekeeper-control/r76-a/resourcefulbees-r76-production-b-srg.jar'
PORT_SHA = 'aa5c1e38d32ee5524351a8293b77587ac9056395e5e7d642e5ec721e36edc46f'
JAVA_SHA = 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47'
MAPPED_SHA = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
SRG_FORGE_SHA = 'c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91'
SPECIAL_SHA = '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'
FORGE_JAR_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
CLIENT_SHA = '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f'
ARTIFACT = 'rb-controller-route-keys-r76-srg.jar'
PROBE = 'local/rb112/colonyverticalfocus/ColonyVerticalFocusProbe'
SCENARIO = 'local/rb112/colonyverticalfocus/RouteKeys'
MARKER = '.rb-controller-vertical-focus'
ACTIONS = 'controller-vertical-focus-actions.tsv'
RESULT = 'controller-vertical-focus-result.txt'
STAGED = OFFHAND['STAGED'] | {'probe_jar': ARTIFACT}
PINS = {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256']}
HOST_FILES = {'client.log': 64 * 1024 * 1024, 'desktop.txt': 8192, 'spec.json': 64 * 1024}
INPUT_MODE = 'code-keyTyped-private-desktop'
SLOT_PATH = VALIDATION / 'run' / SLOT['SLOT']
KEY_PREFIX = '-Drb.colonyOffhandMouse.'  # the frozen launch host hands these to our marker-gated mod
SIZE = (('--width', '1024', '854'), ('--height', '768', '480'))


def pin(path, digest):
    path = path.resolve(strict=True)
    if not path.is_file() or path.is_relative_to(VALIDATION / 'run') or SHA(path, 'sha256') != digest:
        raise ValueError(f'Expected pinned bytes {digest} outside the runtime slot: {path}')
    return path


def check_sidecar(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        manifest = 'META-INF/MANIFEST.MF'
        prefixes = [re.escape(s) + r'(?:\$[A-Za-z0-9_]+)?\.class' for s in (PROBE, SCENARIO)]
        if (len(names) != len(set(names)) or not 1 <= len(names) <= 12 or jar.read(manifest) != b'Manifest-Version: 1.0\r\n\r\n'
                or any(name != manifest and not re.fullmatch('|'.join(prefixes), name) for name in names)):
            raise ValueError('Expected only the isolated short Routes sidecar classes')
        main, tap, keys = (jar.read(path) for path in (PROBE + '.class', PROBE + '$Tap.class', SCENARIO + '.class'))
        if (not all(jar.read(name)[:8] == b'\xca\xfe\xba\xbe\0\0\0\x34' for name in names if name.endswith('.class'))
                or not all(token in main for token in (SCHEMA.encode(), MARKER.encode(), b'func_71371_a', b'func_187099_a',
                                                        b'DrawScreenEvent$Post', b'addRoute', b'routeRevision'))
                or not all(token in keys for token in (b'func_73869_a', b'openPicker', b'contentHeight', b'func_74508_b'))
                or not all(token in tap for token in (b'CPacketCloseWindow', b'func_148840_b'))
                or any(token in main + keys for token in (b'func_71053_j', b'closeScreen', b'func_147108_a', b'displayGuiScreen',
                                                          b'func_179290_a', b'sendPacket', b'receiveView', b'ensureVisible'))):
            raise ValueError('Expected the real SRG input path, synchronized view, and only an observed native close')


def inputs(args, with_probe):
    if args.port_sha256 != PORT_SHA:
        raise ValueError('R76 only: production SHA must be the frozen R76 package')
    paths = {'installer': VALIDATION / 'inputs/forge-installer.jar', 'ffd_jar': OFFHAND['FFD'], 'port_jar': args.port_jar,
             'java': args.java_home / 'bin/java.exe', 'gradle_home': args.gradle_home.resolve(strict=True)}
    pins = PINS | {'port_jar': PORT_SHA, 'java': JAVA_SHA}
    if not paths['gradle_home'].is_dir() or paths['gradle_home'].is_relative_to(VALIDATION / 'run'):
        raise ValueError('Use the existing dependency cache outside the runtime slot')
    if with_probe:
        pins['probe_jar'] = args.probe_sha256
        paths['probe_jar'] = WORK / args.probe_sha256 / ARTIFACT
        if paths['probe_jar'].resolve(strict=True) != paths['probe_jar']:
            raise ValueError('Sidecar path redirected')
    for name, digest in pins.items():
        paths[name] = pin(paths[name], digest)
    with ZipFile(paths['port_jar']) as jar:
        if b'func_73869_a' not in jar.read(OFFHAND['GUI'].replace('.', '/') + '.class'):
            raise ValueError('Expected the stock SRG controller key path in the R76 JAR')
    if with_probe:
        check_sidecar(paths['probe_jar'])
    return paths, pins


def scratch(prefix):
    base = WORK.parent
    if (not base.is_dir() or base.resolve(strict=True) != base
            or any((parent / '.git').exists() for parent in (base, *base.parents))):
        raise ValueError('Expected the existing validation tmp outside the checkout')
    WORK.mkdir(exist_ok=True)
    if WORK.resolve(strict=True) != WORK or WORK.is_symlink():
        raise ValueError('Private offline directory must not be relocated')
    path = Path(mkdtemp(dir=WORK, prefix=prefix)).resolve(strict=True)
    if path.parent != WORK:
        raise ValueError('Offline scratch escaped the sidecar')
    print(f'Offline files: {path}', flush=True)
    return path


def tools(paths, job):
    env, flags, _ = OFFHAND['local_env'](job, job)
    env.pop('JDK_JAVAC_OPTIONS', None)
    env['GIT_OPTIONAL_LOCKS'] = '0'
    flags += [f'-Dio.netty.native.workdir={job}']
    java = paths['java']
    OFFHAND['check_java'](java, job, env, flags)

    def run(label, tool, *args, exit_code=0):
        pre = flags if tool == 'java' else ['-J' + arg for arg in flags]
        result = subprocess.run([str(java.with_name(tool + '.exe')), *pre, *map(str, args)], cwd=job, env=env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                timeout=120, creationflags=subprocess.CREATE_NO_WINDOW)
        (job / (label + '.log')).write_bytes(result.stdout)
        text = result.stdout.decode('utf-8', errors='replace')
        if result.returncode != exit_code:
            raise ValueError(f'{label} exited {result.returncode}, expected {exit_code}:\n{text}')
        return text
    return run


def closure(paths, job):
    # This existing helper only resolves stock cache files and extracts DLLs here; it never launches.
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], job / 'not-a-profile')
    universal, = [p for p in cp if p.name == f'forge-{STOCK["FORGE"]}-universal.jar']
    client, = [p for p in cp if p.name == 'client.jar']
    pin(universal, FORGE_JAR_SHA)
    pin(client, CLIENT_SHA)
    cache = paths['gradle_home'] / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge'
    mapped = OFFHAND['MAPPED']
    return cp, natives, cache / mapped / f'forge-{mapped}.jar', cache / STOCK['FORGE'] / f'forge-{STOCK["FORGE"]}-srg.jar'


def build(args):
    paths, _ = inputs(args, with_probe=False)
    src = sorted((HERE / 'java').rglob('*.java'))
    job = scratch('build-')
    run = tools(paths, job)
    libs, _, mapped, _ = closure(paths, job)
    mcp_cp = [pin(mapped, MAPPED_SHA), paths['port_jar'], *libs]
    mapping = pin(OFFHAND['MAPPING'], OFFHAND['MAPPING_SHA'])
    special = pin(STOCK['cached_jar'](paths['gradle_home'], 'net.md-5/SpecialSource/1.8.3',
                                    'SpecialSource-1.8.3-shaded.jar'), SPECIAL_SHA)
    classes = job / 'classes'
    classes.mkdir()
    run('javac', 'javac', '-proc:none', '-source', '8', '-target', '8', '-encoding', 'UTF-8',
        '-cp', ';'.join(map(str, mcp_cp)), '-d', classes, *src)
    mcp, srg, final = (job / name for name in ('mcp.jar', 'raw-srg.jar', 'final-srg.jar'))
    archive = OFFHAND['archive']
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    run('specialsource', 'java', '-cp', ';'.join(map(str, (special, mcp, *mcp_cp))),
        'net.md_5.specialsource.SpecialSource', '--live', '-i', mcp, '-o', srg, '-m', mapping)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    archive(final, entries | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    check_sidecar(final)
    run('sidecar-srg-javap', 'javap', '-p', '-c', '-classpath', final,
        PROBE.replace('/', '.'), (PROBE + '$Tap').replace('/', '.'), SCENARIO.replace('/', '.'))
    digest = SHA(final, 'sha256')
    parent = WORK / digest
    parent.mkdir(exist_ok=True)
    if parent.resolve(strict=True) != parent:
        raise ValueError('Sidecar output path redirected')
    out = parent / ARTIFACT
    try:
        LEASE['publish'](job, out, final.read_bytes())
    except FileExistsError:
        if out.is_symlink() or pin(out, digest) != out:
            raise
    print(f'BUILT_SRG_NOT_LAUNCHED {digest}  {out}')
    return 0


def offline(args):
    paths, _ = inputs(args, with_probe=True)
    control = pin(OFFHAND['PORT'], OFFHAND['PORT_SHA'])
    job = scratch('screen-')
    run = tools(paths, job)
    libs, natives, _, forge_srg = closure(paths, job)
    forge_srg = pin(forge_srg, SRG_FORGE_SHA)
    # The cached joined SRG JAR predates the normal Forge AT pass. Apply only
    # Forge's bundled AT to an offline copy; never load LaunchWrapper or patch the mod GUI.
    transformed, config = job / 'forge-offline-srg.jar', job / 'forge_at.cfg'
    copyfile(forge_srg, transformed)
    with ZipFile(forge_srg) as jar:
        config.write_bytes(jar.read('forge_at.cfg'))
    run('forge-at', 'java', '-cp', ';'.join(map(str, [forge_srg, *libs])),
        'net.minecraftforge.fml.common.asm.transformers.AccessTransformer', transformed, config)
    deps = [transformed, paths['ffd_jar'], paths['probe_jar'], *libs]
    classes = job / 'tests'
    classes.mkdir()
    run('offline-javac', 'javac', '-proc:none', '-encoding', 'UTF-8', '-d', classes,
        '-cp', ';'.join(map(str, [paths['port_jar'], *deps])), HERE / 'offline/RouteKeysOffline.java')
    label, main = 'OFFLINE_PANEL_TRACE', 'local.rb112.colonyverticalfocus.RouteKeysOffline'
    for name, port, expected in (('control-r60', control, 1), ('candidate-r76', paths['port_jar'], 0)):
        output = run(name, 'java', '-Djava.awt.headless=true', f'-Dorg.lwjgl.librarypath={natives}',
                     '-cp', ';'.join(map(str, [classes, port, *deps])), main, exit_code=expected)
        lines = output.splitlines()  # Windows Java prints CRLF; preserve original logs on disk.
        if expected:
            if ('Exception in thread "main" java.lang.IllegalStateException: top-up-0 wrong focus/scroll/picker: 9/67/-' not in lines
                    or 'key\ttop-up-0\t200\t0\t9\t0\t67\t-' not in lines
                    or 'R76_ROUTE_KEYS_OFFLINE_OK' in lines):
                raise ValueError('Old stock GUI did not fail at the focused top boundary; see ' + str(job))
        else:
            if (lines.count(label) != 1 or lines[-2:] != ['rebind\t208\t9\t9\t67\t67\ttrue',
                                                           'R76_ROUTE_KEYS_OFFLINE_OK']):
                raise ValueError('Missing offline key and intercepted close evidence; see ' + str(job))
            report = panel_trace(lines[lines.index(label) + 1:-2])
            print(json.dumps(report, indent=2))
    print('R76_ROUTE_KEYS_OFFLINE PASS (R60 red, R76 green; no client or OS input)')
    return 0


def arg_value_index(args, flag):
    if args.count(flag) == 1 and args.index(flag) + 1 < len(args):
        return args.index(flag) + 1
    raise ValueError(f'Expected one launcher {flag} with a value')


def short_launch_spec(path, spec):
    args = list(spec['args'])
    for flag, old, new in SIZE:
        index = arg_value_index(args, flag)
        if args[index] != old:
            raise ValueError(f'Unexpected stock launcher {flag}')
        args[index] = new
    STOCK['write_json'](path, spec | {'args': args})


# Rebind only this adapter's globals; do not patch the other fixture or its launch module on disk.
_stock_launch = OFFHAND['launch']
launch = FunctionType(_stock_launch.__code__, _stock_launch.__globals__ | dict(MARKER=MARKER, STAGED=STAGED,
                      STOCK=STOCK | {'write_json': short_launch_spec}), 'launch', _stock_launch.__defaults__)


def bounded(path, limit):
    with path.open('rb') as stream:
        raw = stream.read(limit + 1)
    if not raw or len(raw) > limit:
        raise ValueError(f'Missing or oversized original evidence: {path.name}')
    return raw


def evidence_paths(receipt):
    return {name: receipt.with_name(receipt.stem + '-' + name) for name in (*HOST_FILES, 'actions.tsv', 'result.txt')}


def stamp(path, raw):
    return dict(path=path.name, sha256=sha256(raw).hexdigest())


def private_exit(code, raw):
    witness = raw.decode('utf-8', errors='replace')
    lines = witness.splitlines()
    desktop = r'Input desktop: ([^;]+); private child desktop: [^\\]+\\(RBJeiSmoke-[0-9a-f]{32})'
    match = re.fullmatch(desktop, lines[0]) if len(lines) == 3 else None
    return (match is not None and match[1].casefold() != match[2].casefold()
            and LEASE['exit_witness'](code, witness))


def verify_spec(raw, proof):
    spec = json.loads(raw)
    args = spec['args']
    profile = str(SLOT_PATH / 'client')
    expected = [(flag, new) for flag, _, new in SIZE] + [('--gameDir', profile),
                ('--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker')]
    props = {'enabled': 'true', 'game': profile, 'run': proof['run_id']}
    if (str(SLOT_PATH) != proof['runtime']['path'] or spec['cwd'] != profile
            or spec['executable'] != proof['java_executable'] or Path(spec['executable']).name != 'java.exe'
            or not isinstance(args, list) or any(not isinstance(a, str) for a in args)
            or any(args[arg_value_index(args, flag)] != value for flag, value in expected)
            or any([a for a in args if a.startswith(KEY_PREFIX + name + '=')] != [KEY_PREFIX + name + '=' + value]
                   for name, value in props.items())
            or args.count('net.minecraft.launchwrapper.Launch') != 1):
        raise ValueError('Archived launcher is not the short, nonce-bound stock client')


def archived_trace(proof, schema, files, read=bounded):
    """Cold acceptance requires original auxiliary bytes as well as the canonical TSV."""
    if schema == SCHEMA:
        for name, limit in HOST_FILES.items():
            raw = read(files[name], limit)
            if proof['host_files'][name] != stamp(files[name], raw):
                raise ValueError(f'Archived host bytes changed: {name}')
            if name == 'desktop.txt' and (not private_exit(0, raw)
                    or raw.decode('utf-8', errors='replace') != proof['desktop_witness']):
                raise ValueError('Archived private desktop exit differs from the receipt')
            if name == 'spec.json':
                verify_spec(raw, proof)
        raw = read(files['result.txt'], 8192)
        if proof['result'] != stamp(files['result.txt'], raw) or raw != (proof['verdict'] + '\n').encode('ascii'):
            raise ValueError('Missing original successful probe verdict')
    trace = files['actions.tsv']
    raw = read(trace, 8192)
    witness = parse_trace(raw, proof['run_id'], schema)
    if proof['trace'] != stamp(trace, raw) or witness != proof['witness']:
        raise ValueError('The raw and summarized controller witnesses disagree')
    return trace


def run(args):
    paths, hashes = inputs(args, with_probe=True)
    if args.preflight_only:
        print(json.dumps({'status': 'PINNED_R76_INPUTS_OK_NOT_LAUNCHED', 'sha256': hashes,
                          'paths': {k: str(v) for k, v in paths.items()}}, indent=2))
        return 0
    if not args.receipt_name:
        raise ValueError('A main-window-authorized launch requires a fresh --receipt-name')
    scratch_root = SLOT_PATH.parent
    if scratch_root.resolve(strict=True) != scratch_root:
        raise ValueError('Shared run directory must not be relocated')
    receipt = SLOT['receipt_directory'](scratch_root, None).resolve(strict=True) / args.receipt_name
    files = evidence_paths(receipt)
    if any(p.exists() or p.is_symlink() for p in (receipt, *files.values())):
        raise FileExistsError('Refusing to overwrite any receipt or raw evidence')
    root, identity = SLOT['reserve_runtime'](scratch_root)
    proof = dict(schema=SCHEMA, port=paths['port_jar'].name, minecraft=STOCK['MINECRAFT'], forge=STOCK['FORGE'],
                 ffd=OFFHAND['FFD_RELEASE'], input_mode=INPUT_MODE, run_id=uuid4().hex, sha256=hashes,
                 java_executable=str(paths['java']), passed=False, launch_attempted=False, child_exit_confirmed=False,
                 exit_code=None, error=None, host_files={}, runtime=dict(path=str(root), policy='retain'))
    published = False
    try:
        try:
            launch(root, paths, proof)
            desktop = bounded(root / 'desktop.txt', HOST_FILES['desktop.txt'])
            proof['desktop_witness'] = desktop.decode('utf-8', errors='replace')
            proof['child_exit_confirmed'] = private_exit(proof['exit_code'], desktop)
            if not proof['child_exit_confirmed']:
                raise ValueError('Private child exit not confirmed')
            for name, limit in HOST_FILES.items():
                raw = desktop if name == 'desktop.txt' else bounded(root / name, limit)
                LEASE['publish'](root, files[name], raw)
                proof['host_files'][name] = stamp(files[name], raw)
                if name == 'spec.json':
                    verify_spec(raw, proof)
            profile = root / 'client'
            raw = bounded(profile / ACTIONS, 8192)
            LEASE['publish'](root, files['actions.tsv'], raw)
            proof['trace'] = stamp(files['actions.tsv'], raw)
            verdict = bounded(profile / RESULT, 8192)
            LEASE['publish'](root, files['result.txt'], verdict)
            proof['result'] = stamp(files['result.txt'], verdict)
            proof['verdict'] = verdict.decode('ascii').removesuffix('\n')
            if proof['exit_code'] != 0 or verdict != f"COMPLETE\t{proof['run_id']}\n".encode('ascii'):
                raise ValueError('No clean completion of the stock Routes witness; inspect the real trace and client log')
            proof['witness'] = parse_trace(raw, proof['run_id'])
            for name, digest in hashes.items():
                pin(paths[name], digest)
                if name in STAGED and SHA(profile / 'mods' / STAGED[name], 'sha256') != digest:
                    raise ValueError(f'Staged input changed: {name}')
            proof['passed'] = True
        except OFFHAND['ERRORS'] + (KeyboardInterrupt,) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        if (proof['passed'] or not proof['launch_attempted']) and LEASE['may_discard'](proof, True):
            proof['runtime']['policy'] = 'discard_after_receipt'
        LEASE['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if published and proof['runtime']['policy'] == 'discard_after_receipt':
            SLOT['discard_runtime'](scratch_root, root, identity)
        else:
            print(f'Retained for inspection: {root}')
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {receipt}')
    return 0 if proof['passed'] else 1


def verify_receipt(proof, port_sha256, probe_sha256):
    pins = PINS | {'port_jar': port_sha256, 'probe_jar': probe_sha256}
    schema = proof.get('schema')
    if schema == SCHEMA:
        if port_sha256 != PORT_SHA or proof.get('input_mode') != INPUT_MODE:
            raise ValueError('Not the pinned code-driven R76 stock window')
        pins['java'] = JAVA_SHA
    if (schema not in (SCHEMA, LEGACY) or (proof.get('minecraft'), proof.get('forge'), proof.get('ffd')) !=
            (STOCK['MINECRAFT'], STOCK['FORGE'], OFFHAND['FFD_RELEASE'])
            or proof.get('passed') is not True or proof.get('launch_attempted') is not True or proof.get('child_exit_confirmed') is not True
            or type(proof.get('exit_code')) is not int or proof['exit_code'] != 0 or proof.get('error') is not None
            or proof.get('verdict') != f"COMPLETE\t{proof['run_id']}" or not isinstance(proof.get('desktop_witness'), str)
            or not LEASE['exit_witness'](0, proof['desktop_witness'])
            or any(proof['sha256'].get(name) != digest for name, digest in pins.items())):
        raise ValueError('Not a clean stock receipt for the requested pins')
    return schema


def verify(args):
    receipt = args.receipt.resolve(strict=True)
    proof = json.loads(bounded(receipt, 96 * 1024))
    schema = verify_receipt(proof, args.port_sha256, args.probe_sha256)
    trace = archived_trace(proof, schema, evidence_paths(receipt))
    tag = 'PASS_R76_ROUTE_KEYS_REPLAY' if schema == SCHEMA else 'PASS_LEGACY_OVERVIEW_REPLAY'
    print(f'{tag} {trace} (code-driven; one observed native CloseWindow)')
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    modes = cli.add_subparsers(dest='command', required=True)
    compiling, checking, running, verifying = (modes.add_parser(name) for name in ('build', 'offline', 'run', 'verify'))
    for mode in (compiling, checking, running):
        mode.add_argument('--java-home', type=Path, default=OFFHAND['JAVA_HOME'])
        mode.add_argument('--gradle-home', type=Path, default=OFFHAND['GRADLE_HOME'])
        mode.add_argument('--port-jar', type=Path, default=PORT)
    running.add_argument('--preflight-only', action='store_true')
    running.add_argument('--receipt-name', type=LEASE['receipt_name'])
    verifying.add_argument('--receipt', type=Path, required=True)
    for mode in (compiling, checking, running, verifying):
        mode.add_argument('--port-sha256', type=LEASE['digest'], default=PORT_SHA)
    for mode in (checking, running, verifying):
        mode.add_argument('--probe-sha256', type=LEASE['digest'], required=True)
    args = cli.parse_args()
    try:
        return {'build': build, 'offline': offline, 'run': run, 'verify': verify}[args.command](args)
    except OFFHAND['ERRORS'] + (TypeError, AttributeError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
