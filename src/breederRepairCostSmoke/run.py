"""Offline build/preflight and one stock integrated R61 runtime after main grants the slot."""
import argparse
from contextlib import contextmanager
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import stat
import subprocess
import sys
from tempfile import mkdtemp
from uuid import uuid4
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

import contract as c

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
LEASE = runpy.run_path(str(REPO / 'src/centrifugeBucketSmoke/run-release.py'))
STOCK, SLOT, SHA = LEASE['STOCK'], LEASE['SLOT'], LEASE['STOCK']['sha']
JAVA = Path('C:/Program Files/Java/jdk1.8.0_202')
CACHE = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')
INPUTS = VALIDATION / 'inputs'
INSTALLER = INPUTS / 'forge-installer.jar'
FFD = INPUTS / 'maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
MAPPING = VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPED_SHA = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
R61_SHA = 'caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86'
COMPILE_PORT = INPUTS / 'resourcefulbees-1.12.2-r60-48e333dd.jar'  # API signatures only; never staged
COMPILE_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
SPECIAL_SHA = '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'
BREEDER = 'com/teamresourceful/resourcefulbees/breeder/'
COMPONENTS = BREEDER + 'BreederItemComponents'
STAGED = {'port_jar': 'resourcefulbees-port.jar', 'ffd_jar': STOCK['FFD_FILE'], 'probe_jar': c.ARTIFACT}
ERRORS = (AssertionError, OSError, ValueError, KeyError, BadZipFile, subprocess.SubprocessError)


def local_env(tmp, home):
    local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | local
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    return env, flags, local


@contextmanager
def offline_tmp(action):
    base = VALIDATION.resolve(strict=True) / 'tmp'
    c.require(base.is_dir() and base.resolve(strict=True) == base and not any((p / '.git').exists() for p in (base, *base.parents)),
              'Use the established external validation tmp directory')
    prefix = f'breeder-repair-cost-{action}-'
    path = Path(mkdtemp(dir=base, prefix=prefix))
    identity = path.lstat()
    try:
        yield path
    finally:
        current = path.lstat()
        c.require(path.parent == base and path.name.startswith(prefix) and path.resolve(strict=True) == path
                  and not (getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)
                  and os.path.samestat(identity, current), f'Refusing to remove relocated scratch: {path}')
        shutil.rmtree(path)


def tool(command, cwd, env):
    result = subprocess.run([str(arg) for arg in command], cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=75, creationflags=subprocess.CREATE_NO_WINDOW)
    text = result.stdout.decode('utf-8', 'replace')
    c.require(result.returncode == 0, f'{command[0]} exited {result.returncode}:\n{text[-10000:]}')
    return text


def java_version(java, cwd, env, flags):
    text = tool([java, *flags, '-version'], cwd, env)
    c.require('version "1.8.0_202"' in text and '64-Bit' in text, 'Need cached Java 8u202 x64')
    return text.splitlines()[0]


def pin(path, expected):
    path = path.resolve(strict=True)
    c.require(path.is_file() and SHA(path, 'sha256') == expected, f'Wrong SHA-256: {path}')
    return path


def archive(path, data):
    with ZipFile(path, 'x') as jar:
        for name, body in sorted(data.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, body)


def build(args):
    mapping = pin(args.mapping, MAPPING_SHA)
    cache = args.gradle_home.resolve(strict=True)
    mapped = pin(cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar', MAPPED_SHA)
    cp = [mapped, pin(COMPILE_PORT, COMPILE_SHA)]
    for coord in ('com.google.code.gson/gson/2.8.0', 'com.google.guava/guava/21.0', 'com.mojang/authlib/1.5.25',
                  'net.minecraft/launchwrapper/1.12', 'org.apache.logging.log4j/log4j-api/2.15.0', 'io.netty/netty-all/4.1.9.Final'):
        _, module, version = coord.split('/')
        cp.append(STOCK['cached_jar'](cache, coord, f'{module}-{version}.jar'))
    special = pin(STOCK['cached_jar'](cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'), SPECIAL_SHA)
    java, javac = (args.java_home.resolve(strict=True) / 'bin' / f'{toolname}.exe' for toolname in ('java', 'javac'))
    out = INPUTS.resolve(strict=True) / args.artifact
    if not args.check_only:
        c.require(not out.exists() and not out.is_symlink(), f'No overwrite of {out}; use --artifact with a new name')
    # Stable JAR bytes across Windows checkout EOL styles.
    recipe = (HERE / 'fixture.json').read_bytes().replace(b'\r\n', b'\n')
    c.require(sha256(recipe).hexdigest() == c.FIXTURE_SHA, 'The frozen explicit-zero recipe fixture changed')
    with offline_tmp('build') as folder:
        temp = Path(folder)
        env, flags, _ = local_env(temp, temp)
        java_version(java, temp, env, flags)
        classes = temp / 'classes'
        classes.mkdir()
        tool([javac, *(f'-J{f}' for f in flags), '-proc:none', '-source', '8', '-target', '8', '-encoding', 'UTF-8',
              '-cp', os.pathsep.join(map(str, cp)), '-d', classes, HERE / f'java/{c.CLASS}.java'], temp, env)
        mcp, reobf, final = (temp / name for name in ('mcp.jar', 'remapped.jar', 'probe.jar'))
        archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        tool([java, *flags, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
              '--live', '-i', mcp, '-o', reobf, '-m', mapping], temp, env)
        with ZipFile(reobf) as source:
            data = {name: source.read(name) for name in source.namelist() if name.endswith('.class')}
        archive(final, data | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n', c.FIXTURE: recipe})
        c.verify_sidecar(final)
        code = tool([java.with_name('javap.exe'), *(f'-J{f}' for f in flags), '-classpath', final, '-c', '-p',
                     c.CLASS.replace('/', '.')], temp, env)
        c.require('World.func_82737_E:' in code and 'TileBreeder.func_189515_b:' in code
                  and 'ItemStackHandler.extractItem:' in code and 'TileBreeder.func_73660_a:' not in code
                  and 'java/lang/System.exit:' not in code, 'Unexpected SRG clock, native read or shutdown call targets')
        digest = SHA(final, 'sha256')
        if not args.check_only:
            LEASE['publish'](temp, out, final.read_bytes())
    print(f'{digest}  {"SRG build check only" if args.check_only else out}')
    return 0


def check_port(path, java, temp, env, flags):
    with ZipFile(path) as port:
        names = port.namelist()
        c.require(all(names.count(BREEDER + cls + '.class') == 1 for cls in ('TileBreeder', 'BreederItemComponents', 'BreederRecipes'))
                  and not any(name.startswith(c.PACKAGE + '/') for name in names)
                  and b'func_73660_a' in port.read(BREEDER + 'TileBreeder.class'), 'Expected a stock SRG production breeder, no embedded probe')
    code = tool([java.with_name('javap.exe'), *(f'-J{f}' for f in flags), '-classpath', path, '-p', '-c',
                 COMPONENTS.replace('/', '.')], temp, env)
    c.require(all(symbol in code for symbol in ('String RepairCost', 'ItemStack.func_82841_c:', 'NBTTagCompound.func_82580_o:',
                                                'NBTTagCompound.func_82582_d:', 'ItemStack.func_77982_d:')),
              'Archived port does not contain the ed0aa323 SRG zero-repair-cost projection')


def preflight(args):
    scratch = VALIDATION.resolve(strict=True) / 'run'
    c.require(scratch.is_dir() and scratch.resolve(strict=True) == scratch, 'Use the canonical validation run parent')
    paths = dict(java=(args.java_home / 'bin/java.exe').resolve(strict=True), gradle_home=args.gradle_home.resolve(strict=True))
    pins = {'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256'],
            'port_jar': args.expected_port_sha256, 'probe_jar': args.expected_probe_sha256}
    c.require(pins['port_jar'] == R61_SHA, 'Use the independently archived R61 SHA, not a different production build')
    for arg, digest in pins.items():
        paths[arg] = pin(getattr(args, arg), digest)
    c.require(paths['gradle_home'].is_dir() and all(not p.is_relative_to(scratch) for p in paths.values()),
              'Input/cache path is inside the disposable run parent')
    c.require(paths['port_jar'].is_relative_to(INPUTS.resolve(strict=True)),
              'Supply the separately archived R61 build, not R60 or mutable shared Gradle output')
    c.verify_sidecar(paths['probe_jar'])
    with offline_tmp('preflight') as folder:
        temp = Path(folder)
        env, flags, _ = local_env(temp, temp)
        version = java_version(paths['java'], temp, env, flags)
        check_port(paths['port_jar'], paths['java'], temp, env, flags)
        # Offline cache proof, no profile creation or JVM launch. DLLs extracted only into this temporary folder.
        STOCK['organize'](paths['gradle_home'], paths['installer'], temp / 'unused-client')
    return scratch, paths, pins | {'java': SHA(paths['java'], 'sha256')}, version


def launch(root, paths, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    home.mkdir()
    tmp.mkdir()
    env, flags, local = local_env(tmp, home)
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    (profile / c.MARKER).write_bytes((proof['run_id'] + '\n').encode('ascii'))
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n'
                                        'guiScale:2\nenableVsync:false\nmaxFps:30\n', encoding='utf-8')
    for key, name in STAGED.items():
        staged = STOCK['stage'](paths[key], mods, name)
        pin(staged, proof['sha256'][key])
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', *flags,
               '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
               '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               '-Dsun.net.client.defaultConnectTimeout=4000', '-Dsun.net.client.defaultReadTimeout=4000',
               *(f'-D{key}={natives}' for key in ('java.library.path', 'org.lwjgl.librarypath', 'net.java.games.input.librarypath')),
               '-Drb.breederRepairCost.enabled=true', f'-Drb.breederRepairCost.game={profile}',
               f"-Drb.breederRepairCost.run={proof['run_id']}", '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBBreederQA', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets),
               '--assetIndex', str(index), '--width', '1024', '--height', '768', '--uuid', '82a3628dbed146d59e1504cdf633a7fd',
               '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
               '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': str(paths['java']), 'cwd': str(profile), 'args': command, 'environment': local})
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(LEASE['LAUNCHER']), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=420, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def bounded(path, maximum=c.LIMIT):
    with path.open('rb') as stream:
        result = stream.read(maximum + 1)
    c.require(len(result) <= maximum, f'Oversized evidence: {path.name}')
    return result


def run(args):
    scratch, paths, hashes, version = preflight(args)
    receipt = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.receipt_name
    recorded = receipt.with_name(receipt.stem + '-world-ticks.tsv')
    c.require(all(not p.exists() and not p.is_symlink() for p in (receipt, recorded)), 'Refusing to overwrite earlier evidence')
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = dict(schema=c.SCHEMA, release='r61', run_id=uuid4().hex, sha256=hashes, java_version=version,
                 inputs={k: str(v) for k, v in paths.items()}, passed=False, launch_attempted=False,
                 child_exit_confirmed=False, exit_code=None, error=None)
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
                raw = bounded(profile / c.TRACE)
                LEASE['publish'](root, recorded, raw)
                proof['trace'] = {'file': recorded.name, 'sha256': sha256(raw).hexdigest()}
                marker = bounded(profile / c.RESULT, 128).decode('ascii')
                proof['verdict'] = marker.removesuffix('\n')
                c.require(proof['exit_code'] == 0 and marker == f"COMPLETE\t{proof['run_id']}\n", 'No normal recorder completion')
                proof['witness'] = c.parse_trace(raw, proof['run_id'])
                for key in hashes:
                    pin(paths[key], hashes[key])
                directory = profile / 'mods'
                for key, filename in STAGED.items():
                    pin(directory / filename, hashes[key])
                c.require(sorted(p.relative_to(directory).as_posix() for p in directory.rglob('*.jar')) == sorted(STAGED.values()),
                          'Unexpected runtime mod source')
                proof['inputs_unchanged'] = True
                proof['passed'] = proof['error'] is None
            except ERRORS as error:
                proof['error'] = proof['error'] or f'{type(error).__name__}: {error}'
        if not proof['passed']:
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=20000)
        proof['runtime'] = str(root)
        proof['disposition'] = 'discard_after_receipt' if LEASE['may_discard'](proof, True) else 'retain'
        LEASE['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if LEASE['may_discard'](proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {receipt}')
    return 0 if proof['passed'] else 1


def replay(proof, raw, trace_name, port_sha, probe_sha):
    c.require(isinstance(proof, dict) and proof.get('schema') == c.SCHEMA and proof.get('release') == 'r61'
              and all(proof.get(key) is True for key in ('passed', 'launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
              and type(proof.get('exit_code')) is int and proof['exit_code'] == 0
              and proof.get('error') is None and proof.get('verdict') == f"COMPLETE\t{proof.get('run_id')}"
              and proof.get('disposition') == 'discard_after_receipt'
              and isinstance(proof.get('desktop_witness'), str) and LEASE['exit_witness'](0, proof['desktop_witness']),
              'Not a clean one-JVM R61 breeder receipt')
    expected = {'port_jar': port_sha, 'probe_jar': probe_sha, 'installer': LEASE['FORGE_SHA'], 'ffd_jar': STOCK['FFD_SHA256']}
    c.require(port_sha == R61_SHA and isinstance(proof.get('sha256'), dict)
              and all(proof['sha256'].get(key) == value for key, value in expected.items()),
              'Receipt input pins do not match the independent expected inputs')
    c.require(proof.get('trace') == {'file': trace_name, 'sha256': sha256(raw).hexdigest()}, 'Archived trace filename/hash mismatch')
    witness = c.parse_trace(raw, proof['run_id'])
    c.require(witness == proof.get('witness'), 'Raw-to-receipt replay mismatch')
    return witness


def verify(args):
    path = args.receipt.resolve(strict=True)
    proof = json.loads(bounded(path, 131072))
    recorded = path.with_name(path.stem + '-world-ticks.tsv')
    witness = replay(proof, bounded(recorded), recorded.name, args.expected_port_sha256, args.expected_probe_sha256)
    print(json.dumps({'status': 'PASS_REPLAY', 'witness': witness}, indent=2))
    return 0


def check_only(args):
    _, _, hashes, version = preflight(args)
    print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': hashes, 'java': version}, indent=2))
    return 0


def artifact(value):
    if not re.fullmatch(r'rb-breeder-repair-cost-[A-Za-z0-9_-]{1,60}\.jar', value):
        raise argparse.ArgumentTypeError('Use a fresh rb-breeder-repair-cost-*.jar basename')
    return value


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    subs = cli.add_subparsers(dest='cmd', required=True)
    build_cmd, check_cmd, run_cmd, verify_cmd = (subs.add_parser(name) for name in ('build', 'preflight', 'run', 'verify'))
    for command in (build_cmd, check_cmd, run_cmd):
        command.add_argument('--java-home', type=Path, default=JAVA)
        command.add_argument('--gradle-home', type=Path, default=CACHE)
    build_cmd.add_argument('--mapping', type=Path, default=MAPPING)
    build_cmd.add_argument('--artifact', type=artifact, default=c.ARTIFACT)
    build_cmd.add_argument('--check-only', action='store_true')
    for command in (check_cmd, run_cmd):
        command.add_argument('--installer', type=Path, default=INSTALLER)
        command.add_argument('--ffd-jar', type=Path, default=FFD)
        command.add_argument('--port-jar', type=Path, required=True)
        command.add_argument('--probe-jar', type=Path, default=INPUTS / c.ARTIFACT)
    for command in (check_cmd, run_cmd, verify_cmd):
        command.add_argument('--expected-port-sha256', type=LEASE['digest'], required=True)
        command.add_argument('--expected-probe-sha256', type=LEASE['digest'], required=True)
    run_cmd.add_argument('--receipt-name', type=LEASE['receipt_name'], required=True)
    verify_cmd.add_argument('--receipt', type=Path, required=True)
    args = cli.parse_args()
    try:
        return {'build': build, 'preflight': check_only, 'run': run, 'verify': verify}[args.cmd](args)
    except ERRORS as problem:
        cli.exit(1, f'{type(problem).__name__}: {problem}\n')


if __name__ == '__main__':
    raise SystemExit(main())
