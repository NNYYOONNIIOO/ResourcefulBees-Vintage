"""Build or run a private stock Forge/FFD waxed tool sidecar."""
import argparse
import math
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
TOOLS = HERE.parent / 'smoke/tools'
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(TOOLS / 'runtime_slot.py'))
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
R55 = 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'
PROBE = 'local/rb112/waxedmining/WaxedToolMiningProbe'
PROBE_JAR = 'rb-waxed-tool-mining-probe.jar'
PROPERTY = 'resourcefulbees.smoke.waxedToolMining'
MARKER = '.rb-waxed-tool-mining'
RESULT = 'waxed-tool-mining.tsv'
WORLD = 'RBWaxedToolMining'
REGISTRY = 'com/teamresourceful/resourcefulbees/registry/WaxedToolContent'
R57 = '4f0e8c24c64e63d6f589869905b9baf31bba7c43bbcfd4521ccd87799bcffb4d'
SHOVEL_PROBE = 'local/rb112/waxedmining/WaxedShovelRootedDirtProbe'
SHOVEL_JAR = 'rb-waxed-shovel-rooted-dirt-probe.jar'
SHOVEL_PROPERTY = 'resourcefulbees.smoke.waxedShovelRootedDirt'
SHOVEL_MARKER = '.rb-waxed-shovel-rooted-dirt'
SHOVEL_RESULT = 'waxed-shovel-rooted-dirt.tsv'
SHOVEL_WORLD = 'RBWaxedShovelRootedDirt'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def verify_probe(path, rooted_dirt=False):
    with ZipFile(path) as jar:
        pins = {
            '': (b'func_71371_a', b'func_180511_b', b'func_180512_c', b'func_78767_c', b'func_71120_a',
                 b'field_78770_f', b'field_73088_d', b'PlayerEvent$BreakSpeed', PROPERTY.encode()),
            '$Trial': (b'func_176201_c', b'BlockSculkVein', b'mask'),
            '$Trace': (b'func_176201_c', b'BlockSculkVein'),
        }
        main = SHOVEL_PROBE if rooted_dirt else PROBE
        if rooted_dirt:
            pins = {
                '': (b'func_71371_a', b'func_187099_a', b'func_174822_a', b'func_71120_a', b'func_180495_p',
                     b'BlockRootedDirt', b'PlayerInteractEvent$RightClickBlock', b'BlockEvent$PlaceEvent', SHOVEL_PROPERTY.encode()),
                '$Trial': (b'func_184586_b', b'func_190916_E'),
                '$State': (b'func_77952_i', b'func_180495_p'),
            }
        for suffix, tokens in pins.items():
            header = jar.read(main + suffix + '.class')
            require(header[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' and all(word in header for word in tokens),
                    f'Missing Java 8 SRG probe tokens: {suffix or main}')
        require(all(n == 'META-INF/MANIFEST.MF' or n.startswith(main) and n.endswith('.class') for n in jar.namelist()),
                'Expected sidecar-only JAR')


def parse_witness(raw, mode, nonce):
    require(mode in ('control', 'fixed') and re.fullmatch(r'[0-9a-f]{32}', nonce), 'Invalid witness role or nonce')
    rows = raw.decode('utf-8').splitlines()
    require(raw.endswith(b'\n') and len(rows) == 12 and rows[:2] == ['rb-waxed-tool-mining-v1',
            f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}'] and rows[-1] == 'PASS WITNESS native-dig-aborted',
            'Incomplete, failed or stale native survival witness')
    for i, row in enumerate(rows[2:-1]):
        boost = i == 8
        variant = 0 if boost else i // 2
        axe = boost or i % 2 == 0
        vein = 'farmers_future_delight:sculk_vein' + (f'_{variant}' if variant else '')
        tool = 'resourcefulbees:waxed_' + ('axe' if axe else 'hoe')
        mask = str(1 | (variant << 4))
        fields = row.split('\t')
        require(len(fields) == 18 and fields[:8] == ['sample', vein, '1', mask, '1', mask, tool, 'boost' if boost else 'cap']
                and fields[15:] == ['1', '1', 'intact'], f'Wrong FFD states, click counts, tool or abort for {vein}/{tool}')
        base = 1.0 if axe and mode == 'fixed' else 6.0
        effective = 2.0 if boost else min(base, 3.0)
        expected = (base, base, effective, effective, effective / 6)
        require(all(math.isclose(float(n), correct, rel_tol=0, abs_tol=0.00001) for n, correct in zip(fields[8:13], expected)),
                f'Wrong original/adjusted BreakSpeed or native progress for {vein}/{tool}: {fields[8:13]} != {expected}')
        require(all(re.fullmatch(r'[1-9][0-9]{0,2}', value) for value in fields[13:15]) and int(fields[13]) >= 2,
                f'No separate START/continue client and server BreakSpeed for {vein}/{tool}')
    return {'samples': 9, 'ffd_variant_masks': [1, 17, 33, 49], 'waxed_axe_original_speed': 1 if mode == 'fixed' else 6,
            'waxed_hoe_original_speed': 6, 'ended': 'native-dig-aborted'}


def parse_shovel_witness(raw, mode, nonce):
    require(mode in ('control', 'fixed') and re.fullmatch(r'[0-9a-f]{32}', nonce), 'Invalid shovel witness role or nonce')
    rows = raw.decode('utf-8').splitlines()
    require(raw.endswith(b'\n') and len(rows) == 8 and rows[:2] == ['rb-waxed-shovel-rooted-dirt-v1',
            f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}'] and rows[-1] == 'PASS WITNESS native-shovel-right-click',
            'Incomplete, failed or stale native shovel witness')
    soil, path = 'farmers_future_delight:rooted_dirt', 'minecraft:grass_path'
    fixed = mode == 'fixed'
    for stage, row in zip(('clear', 'repeat', 'covered', 'vanilla', 'veto'), rows[2:-1]):
        converted, already_path, veto = fixed and stage == 'clear', fixed and stage == 'repeat', fixed and stage == 'veto'
        tool = 'minecraft:iron_shovel' if stage == 'vanilla' else 'resourcefulbees:waxed_shovel'
        above = 'minecraft:stone' if stage == 'covered' else 'minecraft:air'
        source, before = (path, '1') if already_path else (soil, '0')
        result = 'SUCCESS' if converted or veto else 'PASS'
        target, after = (path, '1') if converted or already_path else (soil, '0')
        expected = ['action', stage, tool, 'MAIN_HAND', 'SOUTH', above, source, before, result, source, before,
                    target, after, target, after, '1', '1', '1' if converted or veto else '0', '1' if veto else '0']
        fields = row.split('\t')
        require(fields == expected, f'Wrong native shovel witness for {stage}: {fields} != {expected}')
    return {'samples': 5, 'opened_path': fixed, 'survival_wear': int(fixed), 'server_placement_veto': fixed,
            'client_prediction_mutated_block_or_wear': False, 'ended': 'native-shovel-right-click'}


def local_environment(temp, home):
    override = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
    override.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {key: value for key, value in os.environ.items() if key.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *override}}
    return {**env, **override}, override


def archive(path, blobs):
    with ZipFile(path, 'x') as jar:
        for name, data in sorted(blobs.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    out = args.out_dir.resolve()
    require(out.is_relative_to((VALIDATION / 'tmp').resolve(strict=True)) and out != (VALIDATION / 'tmp').resolve()
            and not out.exists(), 'Use a fresh probe build directory under the validation tmp root')
    cache = args.gradle_home.resolve(strict=True)
    map_file = args.mapping.resolve(strict=True)
    java = (args.java_home / 'bin/java.exe').resolve(strict=True)
    javac = java.with_name('javac.exe').resolve(strict=True)
    forge = cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar'
    ffd = f'{STOCK["FFD_FILE_ID"]}_mapped_snapshot_20171003-1.12'
    mapped_ffd = (cache / 'caches/forge_gradle/deobf_dependencies/curse/maven/farmers-future-delight-1637097'
                  / ffd / f'farmers-future-delight-1637097-{ffd}.jar')
    lookup = STOCK['cached_jar']
    cp = [forge.resolve(strict=True), mapped_ffd.resolve(strict=True),
          lookup(cache, 'io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
          lookup(cache, 'com.google.guava/guava/21.0', 'guava-21.0.jar'),
          lookup(cache, 'com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'),
          lookup(cache, 'net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
          lookup(cache, 'org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar')]
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    out.mkdir(parents=True)
    temp, home, classes = (out / n for n in ('tmp', 'home', 'classes'))
    for path in (temp, home, classes):
        path.mkdir()
    env, _ = local_environment(temp, home)
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    version = subprocess.run([str(java), *flags, '-version'], env=env, cwd=out, capture_output=True, check=True)
    require(b'version "1.8.' in version.stderr, 'Use Java 8')
    source = HERE / 'java' / ((SHOVEL_PROBE if args.rooted_dirt else PROBE) + '.java')
    subprocess.run([str(javac), *[f'-J{flag}' for flag in flags], '-encoding', 'UTF-8', '-proc:none',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), str(source)], env=env, cwd=out, check=True)
    mcp, srg, jar = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', SHOVEL_JAR if args.rooted_dirt else PROBE_JAR))
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                    'net.md_5.specialsource.SpecialSource', '--live', '-i', str(mcp), '-o', str(srg), '-m', str(map_file)],
                   env=env, cwd=out, check=True)
    with ZipFile(srg) as src:
        blobs = {name: src.read(name) for name in src.namelist() if name.endswith('.class')}
    blobs['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
    archive(jar, blobs)
    verify_probe(jar, args.rooted_dirt)
    print(f'{sha(jar)}  {jar}')
    return 0


def preflight(args):
    paths = {name: getattr(args, name).resolve(strict=True) for name in ('installer', 'ffd_jar', 'port_jar', 'probe_jar', 'gradle_home')}
    paths['java'] = (args.java_home / 'bin/java.exe').resolve(strict=True)
    shared = (VALIDATION / 'run').resolve(strict=True)
    require(all(not path.is_relative_to(shared) for path in paths.values()), 'Inputs cannot be inside the runnable slot tree')
    pins = {name: sha(path) for name, path in paths.items() if path.is_file()}
    STOCK['pinned_ffd'](paths['ffd_jar'])
    require((pins['installer'], pins['port_jar'], pins['probe_jar']) == (INSTALLER_SHA, args.port_sha256, args.probe_sha256),
            'Forge installer, production or exact sidecar SHA-256 disagrees with the pin')
    before = R57 if args.rooted_dirt else R55
    require((pins['port_jar'] == before) == (args.mode == 'control'),
            f'Use archived {"R57" if args.rooted_dirt else "R55"} only as the control')
    verify_probe(paths['probe_jar'], args.rooted_dirt)
    with ZipFile(paths['port_jar']) as jar:
        require(not any(name.startswith((PROBE, SHOVEL_PROBE)) for name in jar.namelist()),
                'Expected a separate SRG production release without the sidecar')
        if args.rooted_dirt:
            require(REGISTRY + '.class' in jar.namelist(), 'Expected the production waxed tool registry')
            name = REGISTRY + '$WaxedShovel.class'
            has_fix = name in jar.namelist()
            require(has_fix == (args.mode == 'fixed'), 'Production rooted dirt shovel disagrees with the intended role')
            if has_fix:
                code = jar.read(name)
                require(b'rooted_dirt' in code and b'func_180614_a' in code and b'func_77972_a' in code,
                        'Missing the SRG rooted dirt shovel use and durability path')
        else:
            require(b'func_150893_a' in jar.read(REGISTRY + '$WaxedHoe.class'), 'Expected SRG waxed tools')
            has_fix = (b'sculk_vein_3' in jar.read(REGISTRY + '.class') and b'func_150893_a' in jar.read(REGISTRY + '$2.class'))
            require(has_fix == (args.mode == 'fixed'), 'Production waxed axe bytecode disagrees with the intended role')
    return paths, shared, pins


def launch(paths, root, pins, nonce, receipt, rooted_dirt):
    client, temp, home = (root / name for name in ('client', 'tmp', 'home'))
    mods = client / 'mods'
    mods.mkdir(parents=True)
    temp.mkdir()
    home.mkdir()
    env, overrides = local_environment(temp, home)
    java = str(paths['java'])
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    version = subprocess.run([java, *flags, '-version'], env=env, cwd=root, capture_output=True, timeout=20, check=True,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    require(b'version "1.8.' in version.stderr, 'Use Java 8')
    for key, name in (('port_jar', 'resourcefulbees-port.jar'), ('ffd_jar', STOCK['FFD_FILE']), ('probe_jar', SHOVEL_JAR if rooted_dirt else PROBE_JAR)):
        staged = STOCK['stage'](paths[key], mods, name, reuse_input=key == 'ffd_jar')
        require(sha(staged) == pins[key], f'Staged JAR digest mismatch: {key}')
    (client / (SHOVEL_MARKER if rooted_dirt else MARKER)).write_text(nonce + '\n', encoding='utf-8')
    (client / 'options.txt').write_text('lang:en_us\nfullscreen:false\npauseOnLostFocus:false\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], client)
    cmd = [*flags, '-Xmx2G', '-XX:ActiveProcessorCount=4', '-Dfile.encoding=UTF-8', f'-D{SHOVEL_PROPERTY if rooted_dirt else PROPERTY}=true',
           f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
           '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
           '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-cp', os.pathsep.join(map(str, cp)),
           forge['mainClass'], '--username', 'RBWaxMiningQA', '--version', forge['id'], '--gameDir', str(client),
           '--assetsDir', str(assets), '--assetIndex', str(index), '--width', '854', '--height', '480',
           '--uuid', '184026efe08b4072824dce93a86132d7', '--accessToken', '0', '--userType', 'legacy',
           '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = root / 'spec.json'
    STOCK['write_json'](spec, {'executable': java, 'cwd': str(client), 'args': cmd, 'environment': overrides})
    launcher = TOOLS / 'win_private_desktop.py'
    with (root / 'desktop.txt').open('xb') as desktop:
        receipt['launch_attempted'] = True
        receipt['exit_code'] = subprocess.run([sys.executable, '-B', str(launcher), str(spec), str(root / 'client.log')],
                                              cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                              stderr=subprocess.STDOUT, timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode


def run(args):
    paths, shared, pins = preflight(args)
    if args.preflight_only:
        print(f'INPUTS_READY_NOT_LAUNCHED ({args.mode}): port={pins["port_jar"]} probe={pins["probe_jar"]}')
        return 0
    prefix = 'waxed-shovel' if args.rooted_dirt else 'waxed-mining'
    require(os.name == 'nt' and args.receipt_name and re.fullmatch(rf'{prefix}-[a-z0-9-]{{2,80}}\.json', args.receipt_name),
            f'Use Windows and a fresh --receipt-name {prefix}-*.json')
    receipt_path = SLOT['receipt_directory'](shared, None).resolve(strict=True) / args.receipt_name
    require(not receipt_path.exists() and not receipt_path.is_symlink(), f'Receipt already exists: {receipt_path}')
    root, identity = SLOT['reserve_runtime'](shared)
    nonce = uuid4().hex
    receipt = {'probe': 'waxed-shovel-rooted-dirt' if args.rooted_dirt else 'waxed-tool-mining', 'mode': args.mode, 'nonce': nonce, 'sha256': pins, 'forge': STOCK['FORGE'],
               'ffd_file': STOCK['FFD_FILE_ID'], 'runtime': str(root), 'passed': False, 'error': None,
               'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False}
    published = removable = False
    try:
        try:
            launch(paths, root, pins, nonce, receipt, args.rooted_dirt)
        except (AssertionError, OSError, KeyError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as error:
            receipt['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt') or ''
        exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join(desktop.splitlines()), re.MULTILINE)
        code = receipt['exit_code']
        receipt['child_exit_confirmed'] = code not in (None, 259) and exits == [str(code)]
        receipt['desktop_witness'] = desktop
        removable = not receipt['launch_attempted'] or receipt['child_exit_confirmed']
        if receipt['error'] is None:
            try:
                require(receipt['child_exit_confirmed'] and code == 0, 'Private JVM did not cleanly exit')
                client = root / 'client'
                result = client / (SHOVEL_RESULT if args.rooted_dirt else RESULT)
                world = SHOVEL_WORLD if args.rooted_dirt else WORLD
                raw = result.read_bytes()
                receipt['witness_text'] = raw.decode('utf-8', errors='replace')
                receipt['witness_sha256'] = sha(result)
                require((client / 'saves' / world / 'level.dat').is_file(), 'Missing real integrated save')
                parser = parse_shovel_witness if args.rooted_dirt else parse_witness
                receipt['witness'] = parser(raw, args.mode, nonce)
                receipt['passed'] = True
            except (OSError, ValueError) as error:
                receipt['error'] = f'{type(error).__name__}: {error}'
        if not receipt['passed']:
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=24000)
        receipt['runtime_policy'] = 'discard_after_receipt' if removable else 'retain_until_exit_confirmed'
        draft = root / 'receipt.json'
        STOCK['write_json'](draft, receipt)
        receipt_path.hardlink_to(draft)
        published = True
    finally:
        if published and removable:
            SLOT['discard_runtime'](shared, root, identity)
        else:
            print(f'Kept unpublished diagnostics or unresolved JVM at {root}', file=sys.stderr)
    print(f'{"PASS" if receipt["passed"] else "FAIL"} ({args.mode}): {receipt_path}')
    return 0 if receipt['passed'] else 1


def digest(value):
    if not re.fullmatch(r'[a-f0-9]{64}', value):
        raise argparse.ArgumentTypeError('Use a pinned lowercase SHA-256')
    return value


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest='command', required=True)
    builder, runner = (commands.add_parser(name) for name in ('build', 'run'))
    for cmd in (builder, runner):
        cmd.add_argument('--rooted-dirt', action='store_true', help='shovel-only sidecar, no sculk digging')
        cmd.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
        cmd.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    builder.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    builder.add_argument('--out-dir', type=Path, required=True)
    runner.add_argument('--installer', type=Path, default=VALIDATION / 'inputs/forge-installer.jar')
    runner.add_argument('--ffd-jar', type=Path, default=VALIDATION / 'inputs/farmers-future-delight-9983436.download')
    for name in ('port', 'probe'):
        runner.add_argument(f'--{name}-jar', type=Path, required=True)
        runner.add_argument(f'--{name}-sha256', type=digest, required=True)
    runner.add_argument('--mode', choices=('control', 'fixed'), required=True)
    runner.add_argument('--receipt-name')
    runner.add_argument('--preflight-only', action='store_true')
    args = cli.parse_args()
    try:
        return build(args) if args.command == 'build' else run(args)
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
