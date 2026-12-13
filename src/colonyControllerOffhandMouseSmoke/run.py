"""R60 controller offhand smoke: cached compilation, stock single-slot runner and cold trace check."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from tempfile import mkdtemp
from uuid import uuid4
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = (REPO.parents[1] / 'work/forge-validation').resolve(strict=True)
WORK = VALIDATION / 'tmp/colony-controller-offhand-r60-smoke'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT, SHA = LEASE['STOCK'], LEASE['SLOT'], LEASE['STOCK']['sha']
PORT = VALIDATION / 'inputs/resourcefulbees-1.12.2-r60-48e333dd.jar'
PORT_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
FFD = VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
MAPPING = VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202')
GRADLE_HOME = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')
PROBE = 'local/rb112/colonyoffhand/ColonyOffhandProbe'
GUI = 'com.teamresourceful.resourcefulbees.client.GuiColonyController'
ARTIFACT = 'rb-controller-offhand-mouse-r60-srg.jar'
SCHEMA = 'rb-controller-offhand-mouse/v1'
RUNTIME = 'runtime\tsrg\tintegrated-local\tsurvival\tGuiColonyController\tContainerColonyController'
FFD_RELEASE = '1.7.1:9983436'
ACTIONS, RESULT, MARKER = ('controller-offhand-mouse-actions.tsv', 'controller-offhand-mouse-result.txt',
                           '.rb-controller-offhand-mouse')
STAGED = {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': ARTIFACT}
LIMIT = 8192
ERRORS = (OSError, ValueError, KeyError, AssertionError, BadZipFile, subprocess.SubprocessError)

# label, actual rendered hover, configured swap/pick keycodes, pick-active, native type/button
CASES = (('mouse-stale-hover', 31, -97, -98, 0, 'SWAP', 40),
         ('pick-priority', 31, -97, -97, 1, 'CLONE', 3),
         ('keyboard-f', 30, 33, -98, 0, 'SWAP', 40))


def state(swapped):
    # Menu 0..38, then raw armor 36..39 and offhand 40, then the carried cursor.
    stacks = ['-'] * 45
    stacks[30], stacks[31], stacks[43] = ('D7' if swapped else 'B3', 'E11', 'B3' if swapped else 'D7')
    return ','.join(stacks)


def integer(value, max_value):
    if not re.fullmatch(r'[1-9][0-9]{0,18}', value) or int(value) > max_value:
        raise ValueError(f'Not a valid positive window/tick/action: {value}')
    return int(value)


def parse_trace(raw, nonce):
    if (not isinstance(nonce, str) or not re.fullmatch('[a-f0-9]{32}', nonce) or len(raw) > LIMIT
            or b'\r' in raw or not raw.endswith(b'\n')):
        raise ValueError('Incorrect nonce or trace envelope')
    lines = raw.decode('ascii').split('\n')[:-1]
    if len(lines) != 8 or lines[:2] != [f'{SCHEMA}\t{nonce}', RUNTIME]:
        raise ValueError('Expected three actions from a single stock integrated survival Controller')
    window, last_tick, last_frame, last_tx = None, 0, 0, 0
    rows = {}
    for i, (lane, hover, swap_key, pick_key, pick, click, button) in enumerate(CASES):
        start, end = (line.split('\t') for line in lines[2 + 2*i:4 + 2*i])
        before, after = state(i != 0), state(i != 2)
        if (len(start) != 12 or start[:2] != ['input', lane]
                or start[5:] != [str(hover), '30', str(swap_key), str(pick_key), str(pick), before, before]):
            raise ValueError(f'{lane}: incorrect actual hover, binding, client or server before state')
        sync = ('-', '-') if pick else ('D7', 'B3') if i == 0 else ('B3', 'D7')
        if (len(end) != 17 or end[:3] != ['after', lane, start[2]] or end[4:8] != [start[2], '30', str(button), click]
                or end[9] != start[2] or end[11:] != ['1', '1', *sync, after, after]):
            raise ValueError(f'{lane}: incorrect native click/ack/slot synchronization or after state')
        window_id = integer(start[2], 100)
        window = window_id if window is None else window
        b, a = (integer(line[3], 2**63 - 1) for line in (start, end))
        frame = integer(start[4], 2**31 - 1)
        tx, ack = (integer(end[idx], 32767) for idx in (8, 10))
        if window != window_id or not (last_tick <= b < a and last_frame < frame and last_tx < tx == ack):
            raise ValueError(f'{lane}: mismatch between rendered frame, later server state or paired transactions')
        last_tick, last_frame, last_tx = a, frame, tx
        rows[lane] = {'before_tick': b, 'after_tick': a, 'draw': frame, 'drawn_hover': hover, 'clicked_slot': 30,
                      'swap_key': swap_key, 'pick_key': pick_key, 'pick_active': bool(pick), 'click': click,
                      'button': button, 'accepted_transaction': tx, 'packets': 1, 'confirmations': 1,
                      'raw_sync': {} if pick else {'0': sync[0], '40': sync[1]},
                      'hotbar_after': after.split(',')[30:32], 'offhand_after': after.split(',')[43]}
    return {'window_id': window, 'cases': rows}


def selftest(_):
    """Test the receipt parser only; generated rows are never published or labeled live evidence."""
    nonce = 'f' * 32
    rows = [[SCHEMA, nonce], RUNTIME.split('\t')]
    for i, (lane, hover, swap, pick, active, click, button) in enumerate(CASES):
        start, end = state(i != 0), state(i != 2)
        sync = ['-', '-'] if active else ['D7', 'B3'] if i == 0 else ['B3', 'D7']
        rows.extend([['input', lane, 1, 9+i, i+1, hover, 30, swap, pick, active, start, start],
                     ['after', lane, 1, 10+i, 1, 30, button, click, i+1, 1, i+1, 1, 1, *sync, end, end]])

    def raw(values):
        return (''.join('\t'.join(map(str, row)) + '\n' for row in values)).encode('ascii')

    assert len(parse_trace(raw(rows), nonce)['cases']) == 3
    mutations = [(2, 5, 30), (2, 7, 33), (3, 5, 31), (3, 10, 2), (3, 11, 2), (3, 14, '-'),
                 (4, 9, 0), (5, 7, 'SWAP'), (5, 13, 'D7'), (7, 4, 2), (7, 16, state(True))]
    for row, column, bad in mutations:
        changed = [original.copy() for original in rows]
        changed[row][column] = bad
        try:
            parse_trace(raw(changed), nonce)
        except ValueError:
            continue
        raise AssertionError(f'Accepted invalid synthetic field {row}:{column}')
    print(f'OFFLINE parser selftest: 1 valid / {len(mutations)} invalid traces; no game evidence')
    return 0


def check_sidecar(path):
    with ZipFile(path) as jar:
        entries = jar.namelist()
        if len(set(entries)) != len(entries) or any(not (
            name == 'META-INF/MANIFEST.MF' or re.fullmatch(re.escape(PROBE) + r'(?:\$[A-Za-z0-9_]+)?\.class', name)
        ) for name in entries):
            raise ValueError('Expected an isolated controller witness without duplicate entries or other classes')
        for name in entries:
            if name.endswith('.class'):
                raw = jar.read(name)
                if raw[:4] != b'\xca\xfe\xba\xbe' or raw[6:8] != b'\x004':
                    raise ValueError(f'Not a Java 8 class: {name}')
        main, tap = (jar.read(PROBE + name) for name in ('.class', '$Tap.class'))
        if not all(token in main for token in (SCHEMA.encode(), b'func_71371_a', b'func_187099_a', b'func_73863_a',
                                                b'func_73864_a', b'func_146286_b', b'func_73869_a', b'DrawScreenEvent$Post')) or not all(
            token in tap for token in (b'CPacketClickWindow', b'SPacketConfirmTransaction', b'func_148888_e', b'SPacketSetSlot')
        ) or any(token in main for token in (b'windowClick', b'func_187098_a', b'func_75144_a', b'slotClick')):
            raise ValueError('Missing stock SRG GUI or transport calls, or a direct slot/window click')


def local_env(temp, home):
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    return env, flags, local


def tool(cmd, cwd, env):
    result = subprocess.run(list(map(str, cmd)), cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                            capture_output=True, timeout=60, creationflags=subprocess.CREATE_NO_WINDOW)
    if result.returncode != 0:
        detail = (result.stdout + result.stderr).decode('utf-8', errors='replace')
        raise ValueError(f'{cmd[0]} exited {result.returncode}: {detail}')
    return result.stdout, result.stderr


def check_java(java, root, env, flags):
    _, version = tool([java, *flags, '-version'], root, env)
    if b'version "1.8.0_202"' not in version or b'64-Bit' not in version:
        raise ValueError('Use the cached stock Java 8u202 x64 runtime')
    return version.decode('utf-8', errors='replace').splitlines()[0]


def work():
    base = VALIDATION / 'tmp'
    if base.resolve(strict=True) != base or any((parent / '.git').exists() for parent in (base, *base.parents)):
        raise ValueError('Expected the existing validation tmp outside the checkout')
    WORK.mkdir(exist_ok=True)
    if WORK.resolve(strict=True) != WORK:
        raise ValueError('Private offline directory must not be relocated')
    return WORK


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, content in sorted(entries.items()):
            info = ZipInfo(name)
            info.compress_type = ZIP_DEFLATED
            jar.writestr(info, content)


def check_pins():
    paths = {'installer': VALIDATION / 'inputs/forge-installer.jar', 'ffd_jar': FFD, 'port_jar': PORT}
    hashes = {name: SHA(path, 'sha256') for name, path in paths.items()}
    if hashes != {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'], 'port_jar': PORT_SHA}:
        raise ValueError(f'Expected immutable Forge 2859, original FFD 1.7.1/9983436, and R60: {hashes}')
    return paths, hashes


def build(args):
    check_pins()
    if SHA(MAPPING, 'sha256') != MAPPING_SHA:
        raise ValueError('Expected the fixed 2859 MCP-to-SRG mapping')
    cache = args.gradle_home.resolve(strict=True)
    mapped = cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar'
    cp = [mapped.resolve(strict=True), PORT]
    for coord in ('io.netty/netty-all/4.1.9.Final', 'com.google.guava/guava/21.0', 'com.mojang/authlib/1.5.25',
                  'net.minecraft/launchwrapper/1.12', 'org.apache.logging.log4j/log4j-api/2.15.0',
                  'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209'):
        _, name, version = coord.split('/')
        cp.append(STOCK['cached_jar'](cache, coord, f'{name}-{version}.jar'))
    special = STOCK['cached_jar'](cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    root = Path(mkdtemp(dir=work(), prefix='build-')).resolve(strict=True)
    if root.parent != WORK:
        raise ValueError('Private build was relocated')
    print(f'Offline single compile: {root}', flush=True)
    java, javac, javap = (args.java_home.resolve(strict=True) / 'bin' / f'{name}.exe' for name in ('java', 'javac', 'javap'))
    env, flags, _ = local_env(root, root)
    jflags = [f'-J{flag}' for flag in flags]
    check_java(java, root, env, flags)
    port_dis, _ = tool([javap, *jflags, '-p', '-s', '-classpath', PORT, GUI], root, env)
    if not all(name in port_dis for name in (b'protected void func_73864_a(int, int, int)',
                                          b'protected void func_146286_b(int, int, int)',
                                          b'protected void func_73869_a(char, int)')):
        raise ValueError('R60 production GUI does not have the three expected SRG input entry points')
    (root / 'r60-gui-javap.txt').write_bytes(port_dis)
    classes = root / 'classes'
    classes.mkdir()
    _, warning = tool([javac, *jflags, '-proc:none', '-source', '8', '-target', '8', '-encoding', 'UTF-8',
                       '-cp', os.pathsep.join(map(str, cp)), '-d', classes, HERE / f'java/{PROBE}.java'], root, env)
    (root / 'javac.log').write_bytes(warning)
    mcp, srg, final = (root / name for name in ('mcp.jar', 'raw-srg.jar', 'final-srg.jar'))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    stdout, stderr = tool([java, *flags, '-cp', os.pathsep.join(map(str, (special, mcp, *cp))),
                           'net.md_5.specialsource.SpecialSource', '--live', '-i', mcp, '-o', srg, '-m', MAPPING], root, env)
    (root / 'specialsource.log').write_bytes(stdout + stderr)
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    archive(final, entries | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    check_sidecar(final)
    names = [name.removesuffix('.class').replace('/', '.') for name in sorted(entries)]
    dis, _ = tool([javap, *jflags, '-p', '-c', '-classpath', final, *names], root, env)
    (root / 'sidecar-srg-javap.txt').write_bytes(dis)
    out = WORK / ARTIFACT
    if out.is_symlink() or (out.exists() and SHA(out, 'sha256') != SHA(final, 'sha256')):
        raise FileExistsError(f'Refusing to overwrite a different probe; new build in {final}')
    if not out.exists():
        LEASE['publish'](root, out, final.read_bytes())
    print(f'{SHA(out, "sha256")}  {out}')
    return 0


def check_inputs(args):
    paths, hashes = check_pins()
    paths.update(java=(args.java_home / 'bin/java.exe').resolve(strict=True),
                 gradle_home=args.gradle_home.resolve(strict=True), probe_jar=(WORK / ARTIFACT).resolve(strict=True))
    if (not paths['gradle_home'].is_dir() or paths['probe_jar'] != WORK / ARTIFACT
            or any(p.resolve(strict=True).is_relative_to(VALIDATION / 'run') for p in paths.values())):
        raise ValueError('Keep inputs and the previously built sidecar outside the sole runtime slot')
    hashes.update(java=SHA(paths['java'], 'sha256'), probe_jar=SHA(paths['probe_jar'], 'sha256'))
    if hashes['probe_jar'] != args.probe_sha256:
        raise ValueError(f"Incorrect sidecar SHA-256: {hashes['probe_jar']}")
    check_sidecar(paths['probe_jar'])
    return paths, hashes


def launch(root, paths, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    env, flags, local = local_env(tmp, home)
    proof['java_version'] = check_java(paths['java'], root, env, flags)
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / MARKER).write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                        'guiScale:2\nenableVsync:false\nmaxFps:30\ntouchscreen:false\n', encoding='utf-8')
    for role, name in STAGED.items():
        staged = STOCK['stage'](paths[role], mods, name, reuse_input=role == 'ffd_jar')
        if SHA(staged, 'sha256') != proof['sha256'][role]:
            raise ValueError(f'Staged JAR changed: {role}')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *flags, '-Djava.net.useSystemProxies=false',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               *(f'-D{name}={natives}' for name in ('java.library.path', 'org.lwjgl.librarypath', 'net.java.games.input.librarypath')),
               '-Drb.colonyOffhandMouse.enabled=true', f'-Drb.colonyOffhandMouse.game={profile}',
               f"-Drb.colonyOffhandMouse.run={proof['run_id']}", '-cp', os.pathsep.join(map(str, cp)),
               forge['mainClass'], '--username', 'RBOffhandQA', '--version', forge['id'], '--gameDir', str(profile),
               '--assetsDir', str(assets), '--assetIndex', str(index), '--width', '1024', '--height', '768',
               '--uuid', '7a596750acbd469ea43200638251492e', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(paths['java']), 'cwd': str(profile), 'args': command, 'environment': local})
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def bounded(path):
    with path.open('rb') as stream:
        data = stream.read(LIMIT + 1)
    if len(data) > LIMIT:
        raise ValueError(f'Oversized raw sidecar evidence: {path.name}')
    return data


def live(args):
    paths, hashes = check_inputs(args)
    if args.preflight_only:
        print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': hashes}, indent=2))
        return 0
    if not args.receipt_name:
        raise ValueError('Use --receipt-name for a real launch')
    scratch = VALIDATION / 'run'
    if scratch.resolve(strict=True) != scratch:
        raise ValueError('Shared run directory must not be relocated')
    receipt = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.receipt_name
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    if any(path.exists() or path.is_symlink() for path in (receipt, trace)):
        raise FileExistsError(f'Refusing to overwrite receipt or trace: {receipt.name}')
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = dict(schema=SCHEMA, release='r60', minecraft=STOCK['MINECRAFT'], forge=STOCK['FORGE'], ffd=FFD_RELEASE,
                 run_id=uuid4().hex, sha256=hashes, passed=False, launch_attempted=False, child_exit_confirmed=False,
                 exit_code=None, error=None)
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
                profile = root / 'client'
                raw = bounded(profile / ACTIONS)
                LEASE['publish'](root, trace, raw)
                proof['trace'] = {'path': trace.name, 'sha256': sha256(raw).hexdigest()}
                verdict = bounded(profile / RESULT).decode('ascii')
                proof['verdict'] = verdict.removesuffix('\n')
                if verdict != f"COMPLETE\t{proof['run_id']}\n" or proof['exit_code'] != 0:
                    raise ValueError('No clean completion of the three controller actions')
                proof['witness'] = parse_trace(raw, proof['run_id'])
                for role, name in STAGED.items():
                    if any(SHA(p, 'sha256') != hashes[role] for p in (paths[role], profile / 'mods' / name)):
                        raise ValueError(f'Original or staged input changed: {role}')
                proof['passed'] = proof['error'] is None
            except ERRORS as error:
                proof['error'] = proof['error'] or f'{type(error).__name__}: {error}'
        if not proof['passed']:
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if LEASE['may_discard'](proof, True) else 'retain'}
        LEASE['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if LEASE['may_discard'](proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {receipt}')
    return 0 if proof['passed'] else 1


def verify(args):
    receipt = args.receipt.resolve(strict=True)
    proof = json.loads(receipt.read_text(encoding='utf-8'))
    if (not isinstance(proof, dict) or proof.get('schema') != SCHEMA or proof.get('release') != 'r60'
            or (proof.get('minecraft'), proof.get('forge'), proof.get('ffd')) != (STOCK['MINECRAFT'], STOCK['FORGE'], FFD_RELEASE)
            or proof.get('passed') is not True or proof.get('launch_attempted') is not True or proof.get('child_exit_confirmed') is not True
            or proof.get('error') is not None or type(proof.get('exit_code')) is not int or proof['exit_code'] != 0
            or proof.get('verdict') != f"COMPLETE\t{proof.get('run_id')}" or not isinstance(proof.get('desktop_witness'), str)
            or not LEASE['exit_witness'](0, proof['desktop_witness'])):
        raise ValueError('Not a clean stock integrated R60 controller receipt')
    pins = {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'], 'port_jar': PORT_SHA, 'probe_jar': args.probe_sha256}
    if any(proof['sha256'].get(role) != pin for role, pin in pins.items()):
        raise ValueError('Receipt input hashes do not match the pinned releases and sidecar')
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    raw = bounded(trace)
    if proof['trace'] != {'path': trace.name, 'sha256': sha256(raw).hexdigest()} or parse_trace(raw, proof['run_id']) != proof['witness']:
        raise ValueError('The raw and summarized controller witnesses disagree')
    print(f'PASS cold replay: {trace} (one window, mouse SWAP / native CLONE / keyboard SWAP)')
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    modes = cli.add_subparsers(dest='command', required=True)
    compiling, running, verifying, _ = (modes.add_parser(mode) for mode in ('build', 'run', 'verify', 'selftest'))
    for parser in (compiling, running):
        parser.add_argument('--java-home', type=Path, default=JAVA_HOME)
        parser.add_argument('--gradle-home', type=Path, default=GRADLE_HOME)
    running.add_argument('--preflight-only', action='store_true')
    running.add_argument('--receipt-name', type=LEASE['receipt_name'])
    verifying.add_argument('--receipt', type=Path, required=True)
    for parser in (running, verifying):
        parser.add_argument('--probe-sha256', type=LEASE['digest'], required=True)
    args = cli.parse_args()
    try:
        return {'build': build, 'run': live, 'verify': verify, 'selftest': selftest}[args.command](args)
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
