"""Build, preflight, run, or cold-replay the R60 stock breeder sidecar (Windows, no downloads)."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from tempfile import TemporaryDirectory
from uuid import uuid4
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

from contract import ACTIONS, ARTIFACT, LIMIT, MARKER, PROBE, RESULT, SCHEMA, parse_trace, verify_sidecar

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT, SHA = LEASE['STOCK'], LEASE['SLOT'], LEASE['STOCK']['sha']
FORGE, FFD = STOCK['FORGE'], '1.7.1:9983436'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202')
GRADLE_HOME = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
COMPILE_PORT = VALIDATION / 'inputs/resourcefulbees-1.12.2-r59-965dcd5c.jar'
COMPILE_SHA = '965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2'
PORT_CLASS = 'com/teamresourceful/resourcefulbees/breeder/ContainerBreeder.class'
STAGED = {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': ARTIFACT}
ERRORS = (OSError, ValueError, KeyError, AssertionError, BadZipFile, subprocess.SubprocessError)


def local_env(temp, home):
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    return env, flags, local


def offline_tmp(prefix):
    root = VALIDATION.resolve(strict=True)
    base = root / 'tmp'
    if not base.is_dir() or base.resolve(strict=True) != base or any((p / '.git').exists() for p in (base, *base.parents)):
        raise ValueError('Use the existing external workspace validation tmp directory')
    return TemporaryDirectory(dir=base, prefix=prefix)


def tool(cmd, cwd, env):
    result = subprocess.run(list(map(str, cmd)), cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                            capture_output=True, timeout=60, creationflags=subprocess.CREATE_NO_WINDOW)
    if result.returncode != 0:
        detail = (result.stdout + result.stderr).decode('utf-8', errors='replace')
        raise ValueError(f'{cmd[0]} exited {result.returncode}: {detail}')
    return result.stdout, result.stderr


def check_java(java, root, env, flags):
    _, version = tool([java, *flags, '-version'], root, env)
    if b'version "1.8.0_202"' not in version:
        raise ValueError('Use the cached stock Java 8u202 x64 runtime')
    return version.decode('utf-8', errors='replace').splitlines()[0]


def archive(out, entries):
    with ZipFile(out, 'x') as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    mapping = args.mapping.resolve(strict=True)
    if SHA(mapping, 'sha256') != MAPPING_SHA or SHA(COMPILE_PORT, 'sha256') != COMPILE_SHA:
        raise ValueError('Use the pinned 2859 mapping and archived R59 compile signatures')
    cache = args.gradle_home.resolve(strict=True)
    lookup = STOCK['cached_jar']
    mapped = cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar'
    cp = [mapped, COMPILE_PORT]
    for coord in ('io.netty/netty-all/4.1.9.Final', 'com.google.guava/guava/21.0', 'com.mojang/authlib/1.5.25',
                  'net.minecraft/launchwrapper/1.12', 'org.apache.logging.log4j/log4j-api/2.15.0'):
        _, name, version = coord.split('/')
        cp.append(lookup(cache, coord, f'{name}-{version}.jar'))
    for entry in cp:
        entry.resolve(strict=True)
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    java, javac = (args.java_home.resolve(strict=True) / 'bin' / f'{name}.exe' for name in ('java', 'javac'))
    inputs = (VALIDATION / 'inputs').resolve(strict=True)
    out = inputs / args.artifact
    if out.exists() or out.is_symlink():
        raise FileExistsError(f'Refusing to overwrite {out}; use --artifact for a fresh name')
    with offline_tmp('breeder-quick-move-build-') as name:
        tmp = Path(name)
        env, flags, _ = local_env(tmp, tmp)
        check_java(java, tmp, env, flags)
        classes = tmp / 'classes'
        classes.mkdir()
        tool([javac, *(f'-J{flag}' for flag in flags), '-proc:none', '-source', '8', '-target', '8', '-encoding', 'UTF-8',
              '-cp', os.pathsep.join(map(str, cp)), '-d', classes, HERE / f'java/{PROBE}.java'], tmp, env)
        mcp, remapped, final = (tmp / name for name in ('mcp.jar', 'raw-srg.jar', 'verified-srg.jar'))
        archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        tool([java, *flags, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
              '--live', '-i', mcp, '-o', remapped, '-m', mapping], tmp, env)
        with ZipFile(remapped) as jar:
            data = {path: jar.read(path) for path in jar.namelist() if path.endswith('.class')}
        archive(final, data | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
        verify_sidecar(final)
        LEASE['publish'](tmp, out, final.read_bytes())
    print(f'{SHA(out, "sha256")}  {out}')


def check_port(java, path):
    with ZipFile(path) as jar:
        if jar.namelist().count(PORT_CLASS) != 1 or any(n.startswith(PROBE) for n in jar.namelist()):
            raise ValueError('Use the separate stock SRG port')
    with offline_tmp('breeder-quick-move-preflight-') as name:
        root = Path(name)
        env, flags, _ = local_env(root, root)
        out, _ = tool([java.with_name('javap.exe'), *(f'-J{flag}' for flag in flags), '-classpath', path, '-c',
                       PORT_CLASS.removesuffix('.class').replace('/', '.')], root, env)
    text = out.decode('utf-8', errors='replace')
    method = text.partition(' func_82846_b(')[2].partition('  public void func_75142_b(')[0]
    if method.count('Method func_75135_a:') != 2 or 'bipush        11' not in method or 'bipush        29' not in method:
        raise ValueError('The SRG port must have R60 breeder quick-move without player inventory/hotbar fallback')


def check_inputs(args, scratch):
    paths = dict(java=(args.java_home / 'bin/java.exe').resolve(strict=True), gradle_home=args.gradle_home.resolve(strict=True))
    for key in ('installer', 'ffd_jar', 'port_jar', 'probe_jar'):
        paths[key] = getattr(args, key).resolve(strict=True)
    if any(path.is_relative_to(scratch) for path in paths.values()) or not paths['gradle_home'].is_dir():
        raise ValueError('All inputs must be existing paths outside the shared run directory')
    hashes = {key: SHA(path, 'sha256') for key, path in paths.items() if key != 'gradle_home'}
    for key, pin in {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'],
                     'port_jar': args.expected_port_sha256, 'probe_jar': args.expected_probe_sha256}.items():
        if hashes[key] != pin:
            raise ValueError(f'Wrong input hash for {key}: {hashes[key]}')
    verify_sidecar(paths['probe_jar'])
    check_port(paths['java'], paths['port_jar'])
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
                                        'guiScale:2\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for key, name in STAGED.items():
        staged = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd_jar')
        if SHA(staged, 'sha256') != proof['sha256'][key]:
            raise ValueError(f'Staged input hash changed: {key}')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    cmd = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *flags, '-Djava.net.useSystemProxies=false',
           '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
           '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
           *(f'-D{key}={natives}' for key in ('java.library.path', 'org.lwjgl.librarypath', 'net.java.games.input.librarypath')),
           '-Drb.breederQuickMove.enabled=true', f'-Drb.breederQuickMove.game={profile}', f"-Drb.breederQuickMove.run={proof['run_id']}",
           '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBBreederQA',
           '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
           '--width', '1024', '--height', '768', '--uuid', '82a3628dbed146d59e1504cdf633a7fd', '--accessToken', '0',
           '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(paths['java']), 'cwd': str(profile), 'args': cmd, 'environment': local})
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=470, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def bounded(path):
    with path.open('rb') as source:
        result = source.read(LIMIT + 1)
    if len(result) > LIMIT:
        raise ValueError(f'Oversized raw evidence: {path.name}')
    return result


def run_live(args):
    scratch = (VALIDATION / 'run').resolve(strict=True)
    if scratch != VALIDATION.resolve(strict=True) / 'run':
        raise ValueError('Shared run directory was relocated')
    inputs, hashes = check_inputs(args, scratch)
    if args.preflight_only:
        print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': hashes}, indent=2))
        return 0
    if not args.receipt_name:
        raise ValueError('Use --receipt-name for a real run')
    receipt = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.receipt_name
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    if any(p.exists() or p.is_symlink() for p in (receipt, trace)):
        raise FileExistsError(f'Refusing to overwrite evidence for {receipt.name}')
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = dict(schema=SCHEMA, release='r60', minecraft=STOCK['MINECRAFT'], forge=FORGE, ffd=FFD,
                 run_id=uuid4().hex, sha256=hashes, inputs={k: str(v) for k, v in inputs.items()}, passed=False,
                 launch_attempted=False, child_exit_confirmed=False, exit_code=None, error=None)
    published = False
    try:
        try:
            launch(root, inputs, proof)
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
                    raise ValueError('No normal completion of breeder client actions')
                proof['witness'] = parse_trace(raw, proof['run_id'])
                for key, name in STAGED.items():
                    if any(SHA(path, 'sha256') != hashes[key] for path in (inputs[key], profile / 'mods' / name)):
                        raise ValueError(f'Original or staged input changed: {key}')
                proof['passed'] = proof['error'] is None
            except ERRORS as error:
                proof['error'] = proof['error'] or f'{type(error).__name__}: {error}'
        if not proof['passed']:
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        discard = LEASE['may_discard'](proof, True)
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if discard else 'retain'}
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
            or (proof.get('minecraft'), proof.get('forge'), proof.get('ffd')) != (STOCK['MINECRAFT'], FORGE, FFD)
            or proof.get('passed') is not True or proof.get('launch_attempted') is not True
            or proof.get('child_exit_confirmed') is not True or type(proof.get('exit_code')) is not int or proof['exit_code'] != 0
            or proof.get('error') is not None or proof.get('verdict') != f"COMPLETE\t{proof.get('run_id')}"
            or not isinstance(proof.get('desktop_witness'), str) or not LEASE['exit_witness'](0, proof['desktop_witness'])):
        raise ValueError('Not a clean R60 breeder receipt')
    hashes = proof['sha256']
    if any(hashes.get(key) != pin for key, pin in {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'],
                   'port_jar': args.expected_port_sha256, 'probe_jar': args.expected_probe_sha256}.items()):
        raise ValueError('R60 receipt has different input hashes')
    trace = receipt.with_name(receipt.stem + '-actions.tsv')
    raw = bounded(trace)
    if proof['trace'] != {'path': trace.name, 'sha256': sha256(raw).hexdigest()}:
        raise ValueError('The raw sidecar witness was changed or swapped')
    if parse_trace(raw, proof['run_id']) != proof['witness']:
        raise ValueError('Receipt and raw breeder click witnesses disagree')
    print(f'PASS cold replay: {trace} (one window, four accepted native transactions)')


def pins(parser):
    for role in ('port', 'probe'):
        parser.add_argument(f'--expected-{role}-sha256', type=LEASE['digest'], required=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    modes = cli.add_subparsers(dest='command', required=True)
    compiling, running, replaying = (modes.add_parser(name) for name in ('build', 'run', 'verify'))
    for cmd in (compiling, running):
        cmd.add_argument('--java-home', type=Path, default=JAVA_HOME)
        cmd.add_argument('--gradle-home', type=Path, default=GRADLE_HOME)
    compiling.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    compiling.add_argument('--artifact', default=ARTIFACT, choices=(ARTIFACT, 'rb-breeder-quick-move-r60-rebuild-srg.jar'))
    for name, default in (('installer', VALIDATION / 'inputs/forge-installer.jar'),
                          ('ffd-jar', VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar')):
        running.add_argument(f'--{name}', type=Path, default=default)
    for name in ('port-jar', 'probe-jar'):
        running.add_argument(f'--{name}', type=Path, required=True)
    running.add_argument('--receipt-name', type=LEASE['receipt_name'])
    running.add_argument('--preflight-only', action='store_true')
    replaying.add_argument('--receipt', type=Path, required=True)
    pins(running)
    pins(replaying)
    args = cli.parse_args()
    try:
        return {'build': build, 'run': run_live, 'verify': verify}[args.command](args)
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
