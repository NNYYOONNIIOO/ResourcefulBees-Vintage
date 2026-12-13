"""Stock Forge 2859/FFD 1.7.1 native reload and honey mutation witness."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile
import zlib

from contract import SCHEMA, collect, require, verify_evidence

HERE = Path(__file__).resolve().parent
SUPPORT = runpy.run_path(str(HERE.parent / 'waxedToolMiningSmoke/fixture.py'))
VALIDATION, STOCK, SLOT, sha = (SUPPORT[k] for k in ('VALIDATION', 'STOCK', 'SLOT', 'sha'))
R65 = VALIDATION / 'inputs/resourcefulbees-1.12.2-r65-ee10577e.jar'
R65_SHA = 'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d'
MAP_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202')
PROBE = 'local/rb112/honeyfluid/HoneyFluidMutationProbe'
JAR = 'rb-honey-fluid-mutation-v1-probe.jar'
PROPERTY, MARKER = 'resourcefulbees.smoke.honeyFluidMutation', '.rb-honey-fluid-mutation'
RESULT = 'honey-fluid-mutation.tsv'
ERRORS = (BadZipFile, KeyError, OSError, TypeError, ValueError, zlib.error, subprocess.SubprocessError)


def verify_probe(path):
    pins = {'': (b'func_71371_a', b'func_71556_a', b'func_73044_a', b'func_75734_a', b'func_76549_c', PROPERTY.encode()),
            '$Sample': (b'func_180501_a', b'func_82737_E', b'MutationRecipes$Recipe', b'apply')}
    with ZipFile(path) as jar:
        names = {PROBE + suffix + '.class' for suffix in pins}
        require(set(jar.namelist()) == names | {'META-INF/MANIFEST.MF'} and jar.testzip() is None, 'Expected only witness classes')
        for suffix, tokens in pins.items():
            code = jar.read(PROBE + suffix + '.class')
            require(code[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' and all(token in code for token in tokens),
                    f'Missing Forge 2859 Java 8 SRG symbols in {PROBE}{suffix}')


def verify_release(path, pin):
    require(sha(path) == pin, 'Wrong archived release SHA-256')
    with ZipFile(path) as jar:
        base = 'com/teamresourceful/resourcefulbees/mutation/'
        action = jar.read(base + 'MutationAction.class')
        require(not any(name.startswith((PROBE, 'xy177/')) for name in jar.namelist())
                and b'FMLCorePluginContainsFMLMod: true' in jar.read('META-INF/MANIFEST.MF')
                and all(word in action for word in (b'fromUpstream', b'_fluid_flowing', b'BlockHoneyLiquid', b'func_180501_a')),
                'Expected the reobfuscated production honey mutation binding without FFD or the probe')
        jar.getinfo(base + 'MutationRecipes$Recipe.class')


def build(args):
    verify_release(R65, R65_SHA)  # production-owned ABI names; never use rolling main.output
    cache, mapping = (p.resolve(strict=True) for p in (args.gradle_home, args.mapping))
    require(sha(mapping) == MAP_SHA, 'Expected the pinned Forge 2859 MCP -> SRG mapping')
    tmp = (VALIDATION / 'tmp').resolve(strict=True)
    out = args.out_dir.resolve()
    require(out.parent == tmp and not out.exists(), 'Use a fresh direct child of the validation tmp root')
    java = (args.java_home / 'bin/java.exe').resolve(strict=True)
    javac = java.with_name('javac.exe').resolve(strict=True)
    mapped = SUPPORT['MAPPED']
    forge = (cache / f'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{mapped}/forge-{mapped}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    cp = (forge, R65, *(lookup(cache, key, key.split('/')[-2] + '-' + key.split('/')[-1] + '.jar') for key in (
        'io.netty/netty-all/4.1.9.Final', 'com.google.guava/guava/21.0', 'com.mojang/authlib/1.5.25',
        'net.minecraft/launchwrapper/1.12', 'org.apache.logging.log4j/log4j-api/2.15.0')))
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    out.mkdir()
    home, classes, temp = (out / name for name in ('home', 'classes', 'tmp'))
    for p in (home, classes, temp):
        p.mkdir()
    env, _ = SUPPORT['local_environment'](temp, home)
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    options = dict(cwd=out, env=env, check=True, timeout=75)
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, **options)
    require(b'version "1.8.' in version.stderr, 'Expected Java 8')
    subprocess.run([str(javac), *[f'-J{flag}' for flag in flags], '-encoding', 'UTF-8', '-proc:none', '-implicit:none',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), str(HERE / 'java' / (PROBE + '.java'))], **options)
    mcp, srg, jar = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', JAR))
    archive = SUPPORT['archive']
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping)], **options)
    with ZipFile(srg) as remapped:
        payload = {name: remapped.read(name) for name in remapped.namelist() if name.endswith('.class')}
    payload['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(jar, payload)
    verify_probe(jar)
    print(f'{sha(jar)}  {jar}')
    return 0


# Reuse the signed launcher in an isolated namespace. No waxed-tool smoke runs.
SUPPORT['launch'].__globals__.update(SHOVEL_JAR=JAR, SHOVEL_MARKER=MARKER, SHOVEL_PROPERTY=PROPERTY)


def preflight(args):
    paths = {k: getattr(args, k).resolve(strict=True) for k in ('installer', 'ffd_jar', 'port_jar', 'probe_jar', 'gradle_home')}
    paths['java'] = (args.java_home / 'bin/java.exe').resolve(strict=True)
    shared = (VALIDATION / 'run').resolve(strict=True)
    require(shared == VALIDATION.resolve(strict=True) / 'run' and all(not p.is_relative_to(shared) for p in paths.values()),
            'Use immutable inputs outside the single validation slot')
    pins = {k: sha(p) for k, p in paths.items() if p.is_file()}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    require(pins['installer'] == SUPPORT['INSTALLER_SHA'] and pins['probe_jar'] == args.probe_sha256,
            'Wrong Forge installer or probe SHA-256')
    verify_release(paths['port_jar'], args.port_sha256)
    verify_probe(paths['probe_jar'])
    return paths, shared, pins


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join(desktop.splitlines()), re.MULTILINE)
    return type(code) is int and code != 259 and exits == [str(code)]


def run(args):
    paths, shared, pins = preflight(args)
    if args.preflight_only:
        print('INPUTS_READY_NOT_LAUNCHED: ' + json.dumps(pins, sort_keys=True))
        return 0
    require(os.name == 'nt' and args.receipt_name and re.fullmatch(r'honey-fluid-mutation-[a-z0-9-]{2,80}\.json', args.receipt_name),
            'Use Windows and a fresh --receipt-name honey-fluid-mutation-*.json')
    output = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    require(not output.exists() and not output.is_symlink(), f'Receipt already exists: {output}')
    root, identity = SLOT['reserve_runtime'](shared)
    proof = dict(schema=SCHEMA, nonce=uuid4().hex, sha256=pins, runtime=str(root),
                 forge=STOCK['FORGE'], ffd_file=STOCK['FFD_FILE_ID'], passed=False, error=None,
                 launch_attempted=False, exit_code=None, child_exit_confirmed=False)
    published = removable = False
    try:
        try:
            SUPPORT['launch'](paths, root, pins, proof['nonce'], proof, True)
        except ERRORS as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt', limit=10000) or ''
        proof['desktop_witness'] = desktop
        proof['child_exit_confirmed'] = child_exited(proof['exit_code'], desktop)
        removable = not proof['launch_attempted'] or proof['child_exit_confirmed']
        client = root / 'client'
        if proof['error'] is None:
            try:
                require(proof['child_exit_confirmed'] and proof['exit_code'] == 0, 'Private JVM did not cleanly exit')
                proof['evidence'] = collect(client)
                proof['anvil'] = verify_evidence(proof['evidence'], proof['nonce'])
                proof['passed'] = True
            except ERRORS as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        if not proof['passed']:
            proof['witness_tail'] = SLOT['log_tail'](client / RESULT, limit=16384)
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=24000)
        proof['runtime_policy'] = 'discard_after_receipt' if removable else 'retain_until_exit_confirmed'
        draft = root / 'receipt.json'
        STOCK['write_json'](draft, proof)
        output.hardlink_to(draft)
        published = True
    finally:
        if published and removable:
            SLOT['discard_runtime'](shared, root, identity)
        else:
            print(f'Kept unpublished diagnostics or unresolved JVM at {root}', file=sys.stderr)
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {output}')
    return 0 if proof['passed'] else 1


def verify_receipt(proof, port_sha, probe_sha):
    pins = proof['sha256']
    require(proof['schema'] == SCHEMA and proof['passed'] is True and proof['error'] is None
            and proof['launch_attempted'] is True and proof['exit_code'] == 0 and proof['child_exit_confirmed'] is True
            and child_exited(proof['exit_code'], proof['desktop_witness']) and proof['runtime_policy'] == 'discard_after_receipt'
            and (proof['forge'], proof['ffd_file']) == (STOCK['FORGE'], STOCK['FFD_FILE_ID'])
            and (pins['installer'], pins['ffd_jar'], pins['port_jar'], pins['probe_jar']) ==
                (SUPPORT['INSTALLER_SHA'], STOCK['FFD_SHA256'], port_sha, probe_sha), 'Unverified exit or immutable input pins')
    result = verify_evidence(proof['evidence'], proof['nonce'])
    require(result == proof['anvil'], 'Archived summary disagrees with the actual Anvil checkpoint')
    return result


def replay(args):
    path = args.receipt.resolve(strict=True)
    require(not path.is_relative_to((VALIDATION / 'run').resolve()) and path.stat().st_size <= 16 * 1024 * 1024,
            'Use a small archived receipt outside the active runtime tree')
    require(args.receipt_sha256 is None or sha(path) == args.receipt_sha256, 'Archived receipt SHA-256 mismatch')
    result = verify_receipt(json.loads(path.read_bytes()), args.port_sha256, args.probe_sha256)
    print('COLD_REPLAY_PASS: ' + json.dumps(result, sort_keys=True))
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest='command', required=True)
    builder, runner, reader = (commands.add_parser(name) for name in ('build', 'run', 'replay'))
    for cmd in (builder, runner):
        cmd.add_argument('--java-home', type=Path, default=JAVA_HOME)
        cmd.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    builder.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    builder.add_argument('--out-dir', type=Path, required=True)
    runner.add_argument('--installer', type=Path, default=VALIDATION / 'inputs/forge-installer.jar')
    runner.add_argument('--ffd-jar', type=Path, default=VALIDATION / 'inputs/farmers-future-delight-9983436.download')
    runner.add_argument('--port-jar', type=Path, default=R65)
    runner.add_argument('--probe-jar', type=Path, required=True)
    runner.add_argument('--receipt-name')
    runner.add_argument('--preflight-only', action='store_true')
    reader.add_argument('--receipt', type=Path, required=True)
    digest = SUPPORT['digest']
    reader.add_argument('--receipt-sha256', type=digest)
    for cmd in (runner, reader):
        cmd.add_argument('--port-sha256', default=R65_SHA, type=digest)
        cmd.add_argument('--probe-sha256', required=True, type=digest)
    args = cli.parse_args()
    try:
        return {'build': build, 'run': run, 'replay': replay}[args.command](args)
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
