"""Build and cold-check the R89 Forge reader and lane entry. Never launch either entry."""

import argparse
import base64
import hashlib
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
from zipfile import ZipFile, ZipInfo


HERE = Path(__file__).resolve().parent
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.r89forge'
FORGE = '1.12.2-14.23.5.2859'
MAPPED = FORGE + '_mapped_snapshot_20171003-1.12'
DESIGN = '2d81855809474b9d778888b0fec04128f3941dab50acf3fb54b34ec113e9cff1'
PINS = {
    'forge_mcp': '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38',
    'forge_srg': 'c6fb88527165a8e050c230c6fbf81ae5de048606fce5baec08c9e7989ace5f91',
    'forge_universal': 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d',
    'vanilla': 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e',
    'launchwrapper': '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f',
    'mcp_to_srg': 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3',
    'ffd_1.7.1_9983436': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
    'specialsource': '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd',
    'gson': 'c6221763bd79c4f1c3dc7f750b5f29a0bb38b367b81314c4f71896e340c40825',
}


def need(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def inputs(cache, mapping, ffd):
    fg = cache / 'forge_gradle'
    mc = fg / 'minecraft_user_repo/net/minecraftforge/forge'
    libraries = cache / 'modules-2/files-2.1'

    def one_cached(coordinate, file):
        hits = list((libraries / coordinate).glob(f'*/{file}'))
        need(len(hits) == 1, f'Need the one cached {file}')
        return hits[0]
    paths = {
        'forge_mcp': mc / MAPPED / f'forge-{MAPPED}.jar',
        'forge_srg': mc / FORGE / f'forge-{FORGE}-srg.jar',
        'mcp_to_srg': mapping,
        'ffd_1.7.1_9983436': ffd,
        'specialsource': fg / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar',
        'forge_universal': fg / 'maven_downloader/net/minecraftforge/forge' / FORGE / f'forge-{FORGE}-universal.jar',
        'vanilla': fg / 'mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar',
        'launchwrapper': one_cached('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        'gson': one_cached('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
    }
    paths = {name: path.resolve(strict=True) for name, path in paths.items()}
    for name, path in paths.items():
        need(digest(path) == PINS[name], f'Wrong {name} SHA-256: {path}')
    return paths


def archive(path, classes):
    # Canonical ZIP timestamps/order, no launcher metadata, no fixture classes.
    with ZipFile(path, 'x') as jar:
        def write(name, raw):
            entry = ZipInfo(name)  # Fixed DOS timestamp and no compression-version dependence.
            entry.create_system = 0
            jar.writestr(entry, raw)

        write('META-INF/MANIFEST.MF', b'Manifest-Version: 1.0\r\n\r\n')
        for name, bytecode in sorted(classes.items()):
            need(name.startswith(PACKAGE.replace('.', '/') + '/') and name.endswith('.class')
                 and bytecode[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34', 'Unexpected class path or not Java 8 bytecode')
            write(name, bytecode)


def checkpoint_block(dump, signature):
    for block in dump.split('\n\n'):
        if signature in block.split('\n', 1)[0]:
            return block
    raise ValueError(f'Missing bytecode for {signature}')


def check_engine(dump):
    provide = checkpoint_block(dump, 'Chunk func_186025_d(int, int);')
    stages = ('IChunkGenerator.func_185932_a:', 'Chunk.func_76631_c:', 'Chunk.func_186030_a:')
    positions = [provide.index(symbol) for symbol in stages]
    need(positions == sorted(positions), 'Provider generate / onLoad / neighbor gate order changed')
    loaded = checkpoint_block(dump, 'Chunk func_186026_b(int, int);')
    need('Long2ObjectMap.get:' in loaded and 'loadChunk:' not in loaded and 'func_186025_d:' not in loaded,
         'Loaded-prefix lookup left its native in-memory path')
    need('Long2ObjectMap.size:' in checkpoint_block(dump, 'int func_73152_e();')
         and 'Field field_76651_r:[B' in checkpoint_block(dump, 'byte[] func_76605_m();'),
         'Changed loaded count or stored biome accessor')
    on_load = checkpoint_block(dump, 'void func_76631_c();')
    need('ChunkEvent$Load' in on_load and 'EventBus.post:' in on_load, 'Changed Forge onLoad event boundary')
    neighbors = checkpoint_block(dump, 'void func_186030_a(net.minecraft.world.chunk.IChunkProvider,')
    need(neighbors.count('IChunkProvider.func_186026_b:') == 8 and neighbors.count('func_186034_a:') == 4,
         'Changed stock population neighbor gate')
    native = checkpoint_block(dump, 'Chunk func_185932_a(int, int);')
    need('Chunk.func_76605_m:' in native and 'Biome.func_185362_a:' in native
         and 'WorldEntitySpawner.' not in native and 'GameRegistry.generateWorld:' not in native,
         'Changed stock native column biome or terrain generation phase')
    need('WorldEntitySpawner.func_77191_a:' in checkpoint_block(dump, 'void func_185931_b(int, int);')
         and 'GameRegistry.generateWorld:' in checkpoint_block(dump, 'void func_186034_a(net.minecraft.world.gen.IChunkGenerator);'),
         'Changed stock population/spawning dispatch')


def check_adapter(dump):
    # Exact native member boundary of the compiled module: no world block/biome lookup,
    # entity read, direct generator/population call, tick, spawn, save or load fallback.
    prefix = 'net/minecraft/'
    members = {
        'block/Block': 'field_185505_j',
        'block/material/Material': 'func_76224_d func_76230_c',
        'block/state/IBlockState': 'func_177230_c func_185890_d func_185896_q func_185904_a',
        'init/Blocks': 'field_150350_a field_189877_df',
        'server/MinecraftServer': 'func_152345_ab func_184103_al func_71259_af func_71262_S',
        'server/management/PlayerList': 'func_72394_k',
        'util/ResourceLocation': 'toString',
        'util/math/AxisAlignedBB': 'equals',
        'util/math/BlockPos': '"<init>" func_177952_p func_177956_o func_177958_n func_177981_b func_177984_a',
        'util/math/BlockPos$MutableBlockPos': '"<init>" func_181079_c',
        'world/DimensionType': 'OVERWORLD',
        'world/EnumDifficulty': 'NORMAL',
        'world/GameType': 'SURVIVAL',
        'world/WorldProvider': 'getDimension func_186058_p',
        'world/WorldServer': ('field_72995_K field_73010_i field_73011_w func_72800_K func_72820_D func_72863_F '
                              'func_72905_C func_72912_H func_72940_L func_73046_m func_82737_E'),
        'world/WorldType': 'field_77137_b',
        'world/biome/Biome': 'func_150568_d func_185362_a getRegistryName',
        'world/chunk/Chunk': 'field_76635_g field_76647_h func_177419_t func_177435_g func_76605_m func_76625_h',
        'world/gen/ChunkProviderServer': 'field_186029_c func_186025_d func_186026_b func_73152_e',
        'world/storage/WorldInfo': ('func_176130_y func_76063_b func_76065_j func_76067_t func_76077_q func_76086_u '
                                   'func_76089_r func_76093_s func_82571_y'),
    }
    allowed = {prefix + owner + '.' + member for owner, names in members.items() for member in names.split()}
    allowed.add('xy177/farmersfuturedelight/common/FFDConfig.modernVillageGeneration')
    refs = set(re.findall(r'// (?:Method|InterfaceMethod|Field) ((?:net/minecraft|xy177/)[^:\s]+):', dump))
    need(refs == allowed, f'Unexpected native ABI reference(s): extra={sorted(refs - allowed)}, missing={sorted(allowed - refs)}')
    for call in ('java/lang/System.exit:', 'java/lang/Runtime.', 'java/lang/reflect/', 'java/lang/Thread.start:',
                 'java/lang/ProcessBuilder.', 'java/lang/Class.forName:', 'public static void main('):
        need(call not in dump, f'Unexpected launcher, reflection or exit: {call}')
    need(dump.count('ChunkProviderServer.func_186025_d:') == 1, 'Expected a single provider load call site')


def check_entry(dump, handles, universal, srg):
    target = checkpoint_block(dump, 'String getLaunchTarget();')
    need(PACKAGE + '.ForgeLaneMain' in target and 'extends net.minecraftforge.fml.common.launcher.FMLServerTweaker' in dump,
         'Unexpected LaunchWrapper target/tweaker')
    need('void injectIntoClassLoader(net.minecraft.launchwrapper.LaunchClassLoader);' in universal
         and 'Runtime.exit:' in checkpoint_block(universal, 'void exitJava(int, boolean);'),
         'Changed real 2859 launch/exit API')
    collect = checkpoint_block(dump, 'static void collect(')
    ordered = ('Method verifyEngine:', 'Bootstrap.func_151354_b:', 'FMLCommonHandler.onServerStart:',
               'FMLCommonHandler.onServerStarted:', 'Method verifyMods:', 'DedicatedServer.func_71261_m:',
               'FMLCommonHandler.handleServerAboutToStart:', 'AnvilSaveHandler."<init>":', 'WorldServer.func_175643_b:',
               'WorldEvent$Load."<init>":', 'FMLCommonHandler.handleServerStarting:', 'FMLCommonHandler.handleServerStarted:',
               'LaneLifecycle.fullyStarted:', 'LaneRun.begin:', 'ForgeTerrain.collect:', 'LaneRun.captured:')
    positions = [collect.index(symbol) for symbol in ordered]
    need(positions == sorted(positions) and 'Throwable.addSuppressed:' in collect, 'Changed startup/read order or lost suppressed errors')
    fields = {'field_71340_o': 'PropertyManager field_71340_o;', 'field_175590_aa': 'Thread field_175590_aa;'}
    for symbol, declaration in fields.items():
        need('String ' + symbol in collect and declaration in srg, f'Missing 2859 private bootstrap field: {symbol}')
    for ref in ('FMLCommonHandler.handleServerStopping:', 'FMLCommonHandler.handleServerStopped:', 'WorldServer.func_73041_k:'):
        need(ref in handles, f'Missing native cleanup method reference: {ref}')
    for symbol in ('DimensionManager.setWorld:', 'WorldEvent$Unload."<init>":',
                   'LoaderState.SERVER_STARTED:', 'LoaderState.SERVER_STOPPING:', 'FMLCommonHandler.exitJava:',
                   'LaneRun.seal:', 'LaneRun.execute:', 'LaneRequest.load:'):
        need(symbol in dump, f'Missing teardown/seal/read link: {symbol}')
    need('athrow' in checkpoint_block(dump, 'boolean func_71197_b();'), 'Ordinary server init is no longer disabled')
    exit_path = checkpoint_block(dump, 'static void scout();')
    need(len(re.findall(r'iconst_0\s+\d+:\s+invokevirtual [^\n]+FMLCommonHandler.exitJava:', exit_path)) ==
         exit_path.count('FMLCommonHandler.exitJava:') > 0, 'Expected FML non-abortive exit on every path')
    for name in ('forge_universal', 'vanilla', 'launchwrapper', 'ffd_1.7.1_9983436'):
        need(PINS[name] in dump, f'Compiled entry lost the pinned {name} digest')
    for symbol in ('java/lang/System.exit:', 'java/lang/Runtime.', 'MinecraftServer.main:', 'FMLServerHandler.startServer:',
                   'func_71247_a:', 'func_71217_p:', 'func_71197_b:', 'func_71222_d:', 'func_71256_s:', 'func_71260_j:',
                   'func_73044_a:', 'func_73041_k:(Z', 'func_186025_d:', 'func_186030_a:', 'func_185931_b:',
                   'func_72838_d:', 'func_72835_b:', 'func_180495_p:', 'WorldEntitySpawner.', 'GameRegistry.generateWorld:'):
        need(symbol not in dump, f'Unexpected world/tick/load or direct exit in the entry: {symbol}')
    about = checkpoint_block(universal, 'boolean serverAboutToStart(java.lang.Object);')
    stopping = checkpoint_block(universal, 'void serverStopping();')
    stopped = checkpoint_block(universal, 'void serverStopped();')
    need(about.index('LoadController.distributeStateMessage:') < about.index('LoadController.transition:')
         and 'LoaderState.SERVER_STOPPING:' in stopping and stopping.count('LoadController.transition:') == 1
         and stopped.index('LoaderState.SERVER_STOPPED:') < stopped.index('LoaderState.AVAILABLE:')
         and stopped.count('LoadController.transition:') == 2, 'Changed stock FML startup/teardown transitions')


def check_fixtures(wire, design, output):
    plan = wire['PLAN']
    lanes = {row['lane']: row for row in design['lanes_in_order'] if row['side'] == 'forge'}
    scenarios = {'ties-exhausted', 'coarse-target-39', 'threshold-and-standing'}
    expected_cases = {(lane, scenario) for lane in lanes for scenario in scenarios}
    fixtures = {}
    negative = None
    for line in output.splitlines():
        fields = line.decode('ascii').split('\t')
        if fields[0] == 'SYNTHETIC_NEGATIVE_CASES':
            need(len(fields) == 2 and negative is None, 'Malformed negative case summary')
            negative = int(fields[1])
            continue
        label, lane_name, scenario, *encoded = fields
        case = lane_name, scenario
        need(label == 'SYNTHETIC' and case in expected_cases and len(encoded) == 4, f'Unexpected synthetic case: {fields[:3]}')
        expected_cases.remove(case)
        artifacts = dict(zip(wire['ARTIFACTS'], (base64.b64decode(row, validate=True) for row in encoded)))
        fixtures[case] = artifacts
        result = wire['replay_prefix'](design, lanes[lane_name], artifacts)
        rows = plan['decode'](artifacts['exact.json'])['candidates']
        plains = plan['PLAINS']
        facts = [(row['biome'], row['standing'], sum(c['biome'] == plains for c in row['cells'])) for row in rows]
        if scenario == 'ties-exhausted':
            need(result['status'] == plan['EXHAUSTED'] and len(rows) == 12 and not any(f[2] for f in facts),
                 'Synthetic shortlist was not exhausted')
        elif scenario == 'coarse-target-39':
            shortlist = plan['decode'](artifacts['shortlist.json'])
            need(result['status'] == plan['ANCHOR'] and len(rows) == 1 and facts == [(plains, 'dry_clear', 39)]
                 and shortlist['finalists'][0]['coarse_plains'] == 13, 'Synthetic 13/13 target did not pass the exact 39/52')
        else:
            need(result['status'] == plan['ANCHOR'] and [f for f in facts if f[0] == plains] ==
                 [(plains, 'dry_clear', 38), (plains, 'unsafe', 39), (plains, 'dry_clear', 39)],
                 'Synthetic threshold or standing gate did not stop at the right row')
    need(not expected_cases and negative == 25, f'Incomplete fixtures: {expected_cases}, negatives={negative}')
    return fixtures, negative


def check_entry_fixtures(wire, design_raw, fixtures, root, run):
    root.mkdir()
    cases = {'anchor': 'PUBLISH', 'exhaustion': 'PUBLISH', 'sources': 'MOD_SOURCES', 'no-seal': 'SCREEN', 'seal-io': 'SEAL',
             'teardown': 'TEARDOWN', 'mutated-request': 'PUBLISH', 'lost-complete': 'PUBLISH'}
    inputs = {}
    for case in (*cases, 'dirty', 'stale'):
        folder = root / case
        folder.mkdir()
        request = wire['request_bytes'](design_raw, lane='s02-forge' if case == 'exhaustion' else 's01-forge',
                                        run_id='00000000-0000-4000-8000-000000000089',
                                        registration_sha256='1' * 64, port_sha256='2' * 64, sidecar_sha256='3' * 64)
        inputs[case] = request
        (folder / 'request.json').write_bytes(request)
        (folder / 'design.json').write_bytes(design_raw)
    for name, key in (('anchor-input', ('s01-forge', 'coarse-target-39')), ('exhausted-input', ('s02-forge', 'ties-exhausted'))):
        folder = root / name
        folder.mkdir()
        for file, raw in fixtures[key].items():
            (folder / file).write_bytes(raw)
        (folder / 'sources.json').write_bytes(wire['encode'](dict(
            forge=PINS['forge_universal'], vanilla=PINS['vanilla'], launchwrapper=PINS['launchwrapper'],
            port='2' * 64, sidecar='3' * 64, ffd=PINS['ffd_1.7.1_9983436'])))
    need(run(root).strip() == b'SYNTHETIC_ENTRY 8 19', 'Missing synthetic entry transactions/rejections')

    def reject(call, message):
        try:
            call()
        except (KeyError, ValueError) as failure:
            need(message in str(failure), f'Wrong wire rejection: {failure}')
        else:
            raise ValueError(f'Missing wire rejection: {message}')

    def bundle(case):
        folder = root / case
        names = ('request.json', 'design.json', wire['CHILD'], *wire['ARTIFACTS'])
        return {name: (folder / name).read_bytes() for name in names if (folder / name).is_file()}

    success, rejected = 0, 0
    for case, phase in cases.items():
        originals = bundle(case)
        log = (root / case / 'synthetic.log').read_bytes()
        child_raw = originals[wire['CHILD']]
        child = wire['decode'](child_raw)
        need(child_raw == wire['encode'](child) and child['phase'] == phase and child['pid'] == 44089
             and child['request_sha256'] == wire['sha'](inputs[case]), 'Malformed synthetic receipt')
        if case in ('anchor', 'exhaustion'):
            checked = wire['verify_complete'](inputs[case], pid=44089, returncode=0, forced=False, originals=originals,
                                              log=b'ordinary diagnostic\r\n' + log.replace(b'\n', b'\r\n'))
            expected = wire['PLAN']['ANCHOR' if case == 'anchor' else 'EXHAUSTED']
            need(checked['terrain']['status'] == expected, 'Different synthetic terrain outcome')
            success += 1
        else:
            need(child['observation'] == 'NOT_OBSERVED_NO_LAUNCH_PLAN', 'Negative witness claimed an observation')
            lost_complete = case == 'lost-complete'
            need(child['status'] == ('TERRAIN_COMPLETE_NOT_OBSERVED' if lost_complete else 'REJECTED_NOT_OBSERVED'),
                 'Wrong diagnostic child status')
            suffix = b'-' if lost_complete else wire['sha'](child_raw).encode('ascii')
            need(log.splitlines()[-1].endswith(b' ' + phase.encode('ascii') + b' ' + suffix)
                 and b'RB_R89_FORGE REJECT ' in log and b'RB_R89_FORGE COMPLETE ' not in log,
                 'Rejected child appears complete in the console transaction')
            reject(lambda: wire['verify_complete'](inputs[case], pid=44089, returncode=1, forced=False,
                                                  originals=originals, log=log), 'No observed clean child exit')
            if lost_complete:
                reject(lambda: wire['verify_complete'](inputs[case], pid=44089, returncode=0, forced=False,
                                                      originals=originals, log=log), 'console transaction')
            else:
                need('exact.json' not in originals and 'read-prefix.json' not in originals, 'Failed pre-publish wrote exact results')
            if case == 'seal-io':
                need(set(child['files']) == {'screen.json'} and b'RB_R89_FORGE SCREEN_SEALED ' not in log,
                     'Partial seal authorized exact reads')
            rejected += 1

    original = bundle('anchor')
    log = (root / 'anchor/synthetic.log').read_bytes()
    params = dict(pid=44089, returncode=0, forced=False, originals=original, log=log)
    for replacements, reason in (
            ({'log': log + log.splitlines()[0] + b'\n'}, 'console transaction'),
            ({'log': log[:log.rfind(b'RB_R89_FORGE COMPLETE')]}, 'console transaction'),
            ({'pid': 44090}, 'does not bind'),
            ({'forced': True}, 'No observed clean child exit'),
            ({'originals': original | {'read-prefix.json': original['read-prefix.json'] + b'\n'}}, 'Read prefix bytes'),
            ({'originals': original | {wire['CHILD']: original[wire['CHILD']] + b'\n'}}, 'does not bind')):
        reject(lambda: wire['verify_complete'](inputs['anchor'], **(params | replacements)), reason)
    return success, rejected


def inspect(args):
    paths = inputs(args.gradle_cache, args.mapping, args.ffd)
    exe = '.exe' if os.name == 'nt' else ''
    java, javac, javap = ((args.jdk / f'bin/{name}{exe}').resolve(strict=True) for name in ('java', 'javac', 'javap'))
    scratch = HERE / '.offline'
    need(scratch.resolve() == scratch, 'Offline output directory must not redirect outside this sidecar')
    scratch.mkdir(exist_ok=True)
    root = Path(tempfile.mkdtemp(prefix='check-', dir=scratch))  # never uses the system temp directory
    print(f'Cold check output: {root}', flush=True)
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
    opts = ['-XX:-UsePerfData', '-Duser.language=en', '-Dfile.encoding=UTF-8',
            f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']
    jopts = ['-J' + option for option in opts]

    def checked(*cmd, merge_stderr=False):
        run = subprocess.run([str(a) for a in cmd], cwd=root, env=env, timeout=90,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT if merge_stderr else subprocess.PIPE)
        if run.stderr:
            print(run.stderr.decode(errors='replace'), end='', file=sys.stderr)
        if run.returncode:
            raise ValueError(f'{cmd[0]} exited {run.returncode}: {run.stdout.decode(errors="replace")}')
        return run.stdout

    def cp(*entries):
        return os.pathsep.join(map(str, entries))

    version = checked(javac, *jopts, '-version', merge_stderr=True).decode('ascii').strip()
    need(version == 'javac 1.8.0_202', f'Expected javac 1.8.0_202, got {version!r}')
    runtime = checked(java, *opts, '-version', merge_stderr=True).decode('ascii').splitlines()[0]
    need(runtime == 'java version "1.8.0_202"', f'Expected Java 8u202, got {runtime!r}')
    compile_opts = ['-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8']
    classes, fixtures = root / 'classes', root / 'fixture-classes'
    classes.mkdir()
    fixtures.mkdir()
    libraries = [paths[name] for name in ('forge_mcp', 'ffd_1.7.1_9983436', 'launchwrapper', 'vanilla')]
    checked(javac, *jopts, *compile_opts, '-d', classes, '-cp', cp(*libraries), *sorted((HERE / 'java').rglob('*.java')))
    mapped = root / 'r89-forge-terrain-mcp.jar'
    files = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}
    need(files, 'No compiled adapter classes')
    archive(mapped, files)
    remapped, srg = root / 'remapped.jar', root / 'r89-forge-terrain-srg.jar'
    remap_log = checked(java, *opts, '-cp', cp(paths['specialsource'], paths['forge_mcp'], paths['launchwrapper']),
                        'net.md_5.specialsource.SpecialSource',
                        '--in-jar', mapped, '--out-jar', remapped, '--srg-in', paths['mcp_to_srg'], '--live')
    (root / 'remap.txt').write_bytes(remap_log)
    with ZipFile(remapped) as jar:
        need(set(files) == {name for name in jar.namelist() if name.endswith('.class')}, 'Remap changed module class set')
        archive(srg, {name: jar.read(name) for name in files})

    def disassemble(jar, *classes_to_dump, verbose=False):
        flags = ('-c', '-p', '-v') if verbose else ('-c', '-p')
        return checked(javap, *jopts, '-classpath', jar, *flags, *classes_to_dump).decode('utf-8').replace('\r\n', '\n')

    native_dump = disassemble(srg, *(name[:-6].replace('/', '.') for name in sorted(files)))
    (root / 'adapter-srg.txt').write_bytes(native_dump.encode())
    reader_types = ('ChunkGate', 'ForgeTerrain', 'NativeSurface', 'TerrainLane')
    reader_names = tuple(name[:-6].replace('/', '.') for name in sorted(files)
                         if name.rsplit('/', 1)[-1].removesuffix('.class').split('$')[0] in reader_types)
    check_adapter(disassemble(srg, *reader_names))
    engine_dump = disassemble(paths['forge_srg'], 'net.minecraft.world.gen.ChunkProviderServer',
                              'net.minecraft.world.chunk.Chunk', 'net.minecraft.world.gen.ChunkGeneratorOverworld',
                              'net.minecraft.server.MinecraftServer', 'net.minecraft.server.dedicated.DedicatedServer')
    (root / 'engine-srg.txt').write_bytes(engine_dump.encode())
    check_engine(engine_dump)
    universal = disassemble(paths['forge_universal'], 'net.minecraftforge.fml.common.launcher.FMLServerTweaker',
                            'net.minecraftforge.fml.common.FMLCommonHandler', 'net.minecraftforge.fml.common.Loader')
    (root / 'forge-universal.txt').write_bytes(universal.encode())
    shell_types = tuple(PACKAGE + '.' + suffix for suffix in ('ForgeLaneMain', 'ForgeLaneMain$1', 'launch.R89ForgeTweaker'))
    shell = disassemble(srg, *shell_types)
    handles = disassemble(srg, shell_types[0], verbose=True)
    (root / 'entry-method-handles.txt').write_bytes(handles.encode())
    check_entry(shell, handles, universal, engine_dump)
    print('PASS: Java 8 compile, SRG remap, 2859 launch/lifecycle and native reader bytecode', flush=True)

    wire = runpy.run_path(str(HERE / 'wire.py'))
    plan = wire['PLAN']
    design = plan['frozen_design'](DESIGN)
    frozen = root / 'frozen-design.json'
    design_raw = plan['encode'](design)
    frozen.write_bytes(design_raw)
    # Fixture JVMs cannot load native classes: engine JARs are only compile/disassembly inputs.
    checked(javac, *jopts, *compile_opts, '-d', fixtures, '-cp', cp(srg, paths['gson']), *sorted((HERE / 'offline').glob('*.java')))

    def synthetic(name, path):
        return checked(java, *opts, '-cp', cp(fixtures, srg, paths['gson']), PACKAGE + '.' + name, path)

    output = synthetic('ForgeTerrainCases', frozen)
    (root / 'synthetic-fixtures.tsv').write_bytes(output)
    cases, negative = check_fixtures(wire, design, output)
    print(f'PASS: {len(cases)} synthetic terrain prefixes, {negative} synthetic terrain rejections', flush=True)
    success, rejected = check_entry_fixtures(wire, design_raw, cases, root / 'synthetic-entry',
                                            lambda directory: synthetic('LaneEntryCases', directory))
    print(f'PASS: {success} synthetic child completions, {rejected} failed transactions, 19 Java rejections and wire tamper checks', flush=True)
    report = [version, 'OFFLINE_ONLY_NOT_OBSERVED_NO_LAUNCH_PLAN', f'design {DESIGN}',
              *(f'{name} {value}' for name, value in PINS.items()),
              *(f'{file.name} {digest(file)}' for file in (mapped, srg))]
    (root / 'checksums.txt').write_bytes(('\n'.join(report) + '\n').encode('ascii'))
    print('\n'.join(report), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ('jdk', 'gradle-cache', 'mapping', 'ffd'):
        parser.add_argument('--' + argument, type=Path, required=True)
    try:
        inspect(parser.parse_args())
    except (OSError, subprocess.SubprocessError, ValueError) as error:
        parser.exit(1, f'Cold check failed: {error}\n')


if __name__ == '__main__':
    main()
