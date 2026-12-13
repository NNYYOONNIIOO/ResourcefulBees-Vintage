"""Build the Forge sidecar using only the cached Java 8 / SpecialSource stack."""

import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import ZipFile

import adapter as a

# Reuse the ring's pinned base payload, checked source rewriting, scratch, SRG fixture stubs,
# javap normalization and deterministic packaging. Do not call its build or its runner.
ring_dir = a.LOOSE / 'terrainForgeRing'
sys.path.insert(0, str(ring_dir))
try:
    OLD = runpy.run_path(str(ring_dir / 'build.py'))
finally:
    sys.path.pop(0)
N = OLD['native_check']
replace = OLD['replace_once']
need = a.need
PACKAGE = a.BASE['PACKAGE']
SCOUT_SHA = '00822303f6b05fa9c6def5d4163c9e7ca0099fad95a7797210520e9837c615ce'
RUN = '00000000-0000-4000-8000-000000000018'  # in-memory synthetic fixture only


def source(path, expected):
    raw = path.read_bytes().replace(b'\r\n', b'\n')
    need(a.sha(raw) == expected, f'Frozen base source changed: {path}')
    return raw.decode('utf-8')


def shared_helpers():
    text = source(OLD['BLIND_SOURCE'], OLD['BLIND_SOURCE_SHA'])
    pins = text[text.index('    static final String FORGE'):text.index('    private static final String PLAINS')]
    return f'package {PACKAGE};\nimport java.util.function.IntPredicate;\nfinal class BlindTerrain {{\n' + pins + \
        text[text.index('    // Scan the actual column'):]


def reader_source():
    text = OLD['native_surface'](OLD['NATIVE_SOURCE'].read_bytes())
    for before, after in (
            ('import net.minecraft.block.Block;', 'import rb.openworldloose.multiframe.FrameRequest;\nimport net.minecraft.block.Block;'),
            ('implements BlindTerrain.Source', 'implements FrameRequest.Reader'),
            ('    private final ChunkProviderServer provider;', '    private final ChunkProviderServer provider;\n    private final FrameRequest request;'),
            ('NativeSurface(ChunkProviderServer provider) {', 'NativeSurface(ChunkProviderServer provider, FrameRequest request) {\n        this.request = request;'),
            ('BlindTerrain.Center', 'FrameRequest.Center'), ('BlindTerrain.Column', 'FrameRequest.Column'),
            ('public FrameRequest.Column surface(', 'public FrameRequest.Column column('),
            ('(x & 15) == 0 && (z & 15) == 0 && (cx & 1) == (cz & 1)\n                        && RingFrame.includes(x, z, center)',
             'request.allows(x, z, center)'),  # FrameRequest verifies alignment/parity/band and exact role itself
            ('RingFrame.chunkLimit()', 'request.forgeChunkLimit()')):
        if before in ('BlindTerrain.Center', 'BlindTerrain.Column'):
            need(text.count(before) == 2, 'Old reader return type changed')
            text = text.replace(before, after)
        else:
            text = replace(text, before, after)
    text = replace(text, '// Centers are (0,0) mod 4 in chunk space; cells are (odd,odd). Every\n'
                         '        // cardinal neighbor has mixed parity, so Chunk.populate(provider,generator)\n'
                         '        // can never find the 2x2 it needs to decorate any requested chunk.',
                         '// FrameRequest verifies equal chunk-axis parity at every admitted XZ.\n'
                         '        // A cardinal neighbor cannot be admitted, so stock population cannot begin.')
    return text


def scout_source():
    text = source(OLD['BLIND_SOURCE'].with_name('ForgeTerrainScout.java'), SCOUT_SHA)
    for before, after in (
            ('import com.google.gson.JsonObject;', 'import com.google.gson.JsonObject;\nimport rb.openworldloose.multiframe.FrameRequest;'),
            ('    static final String WORLD = "blind-plains-scout";\n', ''),
            ('    private static final String PROPERTY = "rb.forgeTerrain.";\n', ''),
            ('    private static final Path OUTPUT = Paths.get("blind-terrain.terrain.json");\n', ''),
            ('import java.nio.ByteBuffer;\nimport java.nio.channels.FileChannel;\nimport java.nio.charset.StandardCharsets;\n', ''),
            ('import java.nio.file.StandardOpenOption;\n', ''),
            ('System.getProperty(PROPERTY + "id", "")', 'System.getProperty(MultiFrameLane.PROPERTY + "id", "")'),
            ('            requireFresh();\n            checkDigest(PROTOCOL, BlindTerrain.PROTOCOL);',
             '            MultiFrameLane lane = MultiFrameLane.load(run);\n            lane.requireFresh();\n'
             '            checkDigest(PROTOCOL, FrameRequest.BASE_PROTOCOL_SHA256);'),
            ('private static Capture collect(String run, String forge, String probe)',
             'private static Capture collect(MultiFrameLane lane, String forge, String probe)'),
            ('            requireFresh();\n            AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());',
             '            lane.requireFresh();\n            AnvilSaveHandler save = new AnvilSaveHandler(here, lane.world, true, server.getDataFixer());'),
            ('new WorldSettings(BlindTerrain.SEED,', 'new WorldSettings(lane.request.seed,'),
            ('new WorldInfo(settings, WORLD)', 'new WorldInfo(settings, lane.world)'),
            ('System.getProperty(PROPERTY + "portSha", "")', 'MultiFrameLane.PORT_SHA'),
            ('FMLLog.log.error("RB12_BLIND_TERRAIN FAILED " + run, failure);', 'FMLLog.log.error("Forge multiframe failed " + run, failure);'),
            ('private static void checkWorld(WorldServer world)', 'private static void checkWorld(WorldServer world, MultiFrameLane lane)'),
            ('info.getSeed() == BlindTerrain.SEED && info.getGeneratorOptions().isEmpty()',
             'lane.world.equals(info.getWorldName()) && info.getSeed() == lane.request.seed\n'
             '                        && world.getSeed() == lane.request.seed && info.getGeneratorOptions().isEmpty()')):
        text = replace(text, before, after)
    start = text.index('            String probe = checkDigest(')
    end = text.index('            exit = 0;', start)
    text = text[:start] + '''            File staged = MultiFrameLane.PROBE.toFile().getCanonicalFile();
            for (Class<?> type : Arrays.asList(ForgeTerrainScout.class, NativeSurface.class, MultiFrameLane.class, FrameRequest.class)) {
                require(LocalJar.codeSource(type).toFile().getCanonicalFile().equals(staged), "Unstaged probe code: " + type.getName());
            }
            String probe = checkDigest(MultiFrameLane.PROBE, System.getProperty(MultiFrameLane.PROPERTY + "probeSha", ""));
            Capture capture = collect(lane, forge, probe);
            FMLLog.log.info(lane.publish(capture.terrain, capture.source));
''' + text[end:]
    start = text.index('                checkWorld(world);')
    end = text.index('            } finally {', start)
    text = text[:start] + '''                checkWorld(world, lane);
                NativeSurface terrain = new NativeSurface(world.getChunkProvider(), lane.request);
                JsonObject before = boundary(world, 0);
                FMLLog.log.info(lane.request.beginMarker(lane.run, probe));
                FrameRequest.Capture raw = lane.request.scan(lane.run, terrain);
                int chunks = terrain.confirmPrePopulation();
                checkWorld(world, lane);
                JsonObject after = boundary(world, chunks);
                return new Capture(raw, lane.source(raw, before, after, rbHash, forge, ffdHash, probe));
''' + text[end:]
    start = text.index('    private static void requireFresh()')
    end = text.index('    private static void checkWorld', start)
    text = text[:start] + '''    private static JsonObject boundary(WorldServer world, int expectedChunks) {
        return MultiFrameLane.boundary(world.getTotalWorldTime(), world.getWorldTime(), world.playerEntities.size(),
                world.getChunkProvider().getLoadedChunkCount(), expectedChunks);
    }

''' + text[end:]
    text = replace(text, '            require("1.7.1".equals(ffd.getVersion()), "Expected official FFD 1.7.1");',
                           '            require("1.7.1".equals(ffd.getVersion()) &&\n'
                           '                    LocalJar.codeSource(FFDConfig.class).toFile().getCanonicalFile().equals(ffd.getSource().getCanonicalFile()),\n'
                           '                    "Expected official FFD 1.7.1 from its staged JAR");')
    text = replace(text, '"Unexpected loaded source for " + id);\n        return mod;',
                           '"Unexpected loaded source for " + id);\n'
                           '        require(mod.getMod() != null && LocalJar.codeSource(mod.getMod().getClass()).toFile().getCanonicalFile()\n'
                           '                        .equals(mod.getSource().getCanonicalFile()), "Wrong loaded main class for " + id);\n'
                           '        return mod;')
    return replace(text, '''        final JsonObject terrain;
        final int chunks;

        Capture(JsonObject terrain, int chunks) {
            this.terrain = terrain;
            this.chunks = chunks;
        }''', '''        final FrameRequest.Capture terrain;
        final byte[] source;

        Capture(FrameRequest.Capture terrain, byte[] source) {
            this.terrain = terrain;
            this.source = source;
        }''')


def native_srg(old, new):
    base, patched = N.methods(old), N.methods(new)
    for method in (' confirmPrePopulation();', ' surfaceY(net.minecraft.world.chunk.Chunk, int, int);',
                   ' nativeBiome(net.minecraft.world.chunk.Chunk, int, int);'):
        need(N.instructions(base, method) == N.instructions(patched, method), f'Changed reviewed native {method}')
    for method, new_method, role in (('center', 'center', 'iconst_1'), ('surface', 'column', 'iconst_0')):
        before = N.instructions(base, f' {method}(int, int);')
        after = N.instructions(patched, f' {new_method}(int, int);')
        need(after[3] == role and 'chunk:(IIZ)' in after[4], 'Wrong native read role')
        restored = after[:3] + [after[4].replace('chunk:(IIZ)', 'chunk:(II)')] + after[5:]
        restored = [re.sub(r'^(if\S*|goto) @(\d+)$', lambda m: f'{m[1]} @{int(m[2]) - (int(m[2]) > 3)}', op)
                    .replace(a.REQUEST, a.PREFIX + 'BlindTerrain') for op in restored]
        need(restored == before, f'Changed native {method} instructions/control flow outside role binding')
    before = N.instructions(base, ' chunk(int, int);')
    after = N.instructions(patched, ' chunk(int, int, boolean);')
    refs = lambda code: [op for op in code if 'net/minecraft/' in op and any(tag in op for tag in ('// Method', '// Field', '// class'))]
    need(refs(before) == refs(after), 'Changed native chunk provider/identity/population calls')
    body = '\n'.join(after)
    need(0 <= body.find('FrameRequest.allows:(IIZ)Z') < body.find('ChunkProviderServer.func_73152_e:') and
         'FrameRequest.forgeChunkLimit:()I' in body and 'Math.abs:' not in body and 'sipush 645' not in body,
         'Old or late chunk admission/budget')


def fixture_check(stdout, frame, probe_sha):
    counts = []
    for line in stdout.splitlines():
        idx, band, chunks, *pieces = line.split(b'\t')
        index, band = int(idx), band.decode('ascii')
        spec = a.C['lane'](frame, 'forge', index, band)
        need((index, band) == (len(counts) // 3 + 1, 'NMF'[len(counts) % 3]) and int(chunks) == spec['forge_chunk_limit'],
             'Wrong packed SRG lane admission/footprint')
        # The Java fixture prints original JSON bytes (newline stripped only for the tab transport).
        terrain, source, begin, complete = pieces
        terrain, source = terrain + b'\n', source + b'\n'
        inputs = frame['inputs_sha256']['forge'] | {'probe': probe_sha}
        result = a.C['check_terrain'](terrain, spec, RUN)
        expected = (1 if (index, band) == (1, 'N') else 3 if (index, band) == (2, 'M') else 12)
        need(result['candidate_count'] == expected and result['status'] == (a.C['READY'] if expected < 12 else a.C['UNAVAILABLE']),
             'Wrong synthetic first/third/exhausted prefix')
        a.C['check_source'](source, spec, RUN, result, inputs)
        a.C['check_markers'](begin + b'\n' + complete + b'\n', a.C['markers'](spec, RUN, inputs, result, a.sha(source)))
        counts.append(int(chunks))
    need(len(counts) == 12, 'Missing packed SRG fixture lanes')
    return counts


def build(args):
    frame = a.C['read_frame']()
    base_probe = a.stable(args.base_probe)
    base = OLD['base_payload'](base_probe)
    ffd = a.stable(args.ffd_jar)
    need(a.BASE['sha'](ffd) == frame['inputs_sha256']['forge']['ffd'], 'Use the official FFD 1.7.1 / 9983436 JAR')
    engine = a.BASE['HEADLESS']['server_classpath'](args.gradle_home.resolve(strict=True), base_probe)
    cache = args.gradle_home / 'caches/forge_gradle'
    mapped = cache / f'minecraft_user_repo/net/minecraftforge/forge/{OLD["MAPPED"]}/forge-{OLD["MAPPED"]}.jar'
    srg = mapped.parent.parent / a.FORGE / f'forge-{a.FORGE}-srg.jar'
    remapper = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    java, javac, javap = (args.jdk / 'bin' / (name + '.exe') for name in ('java', 'javac', 'javap'))
    for path in (java, javac, javap, mapped, srg, remapper, args.mapping):
        a.stable(path)
    output = args.jar_out
    if output is not None:
        tools = a.VALIDATION / 'tools'
        need(output == tools / a.JAR and tools.resolve(strict=True) == tools and tools.is_dir()
             and not output.exists() and not output.is_symlink(), 'Export only a new named artifact in existing validation tools/')
    raw_mapping = args.mapping.read_bytes().replace(b'\r\n', b'\n')
    need(a.sha(raw_mapping) == OLD['MAPPING_SHA'], 'Wrong frozen MCP-to-SRG mapping')
    with OLD['SCRATCH']() as root:
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(root), TEMP=str(root), TMPDIR=str(root))
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}', '-Dfile.encoding=UTF-8']
        jvm = ['-J' + arg for arg in vm]
        flags = ['-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8']
        cp = lambda paths: os.pathsep.join(map(str, paths))

        def checked(*command):
            result = subprocess.run(list(map(str, command)), cwd=root, env=env, stdin=subprocess.DEVNULL,
                                    capture_output=True, timeout=90)
            need(result.returncode == 0, (result.stdout + result.stderr).decode('utf-8', errors='replace')[-5000:])
            return result.stdout, result.stderr

        need(b'javac 1.8.' in b''.join(checked(javac, *jvm, '-version')), 'Use the cached Java 8 JDK')
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        for name, text in (('BlindTerrain', shared_helpers()), ('NativeSurface', reader_source()), ('ForgeTerrainScout', scout_source())):
            (root / (name + '.java')).write_text(text, encoding='utf-8', newline='\n')
        mapping, mapped_jar, srg_jar = (root / name for name in ('mcp-to-srg.tsrg', 'mapped.jar', 'srg.jar'))
        mapping.write_bytes(raw_mapping)
        compile_cp = [mapped, ffd, base_probe, *engine[2:]]
        checked(javac, *jvm, *flags, '-cp', cp(compile_cp), '-d', classes,
                a.MULTI / 'java' / (a.REQUEST + '.java'), a.HERE / 'MultiFrameLane.java', *sorted(root.glob('*.java')))
        compiled = {path.relative_to(classes).as_posix(): path.read_bytes() for path in classes.rglob('*.class')}
        mapped_jar.write_bytes(OLD['pack'](compiled))
        checked(java, *vm, '-cp', cp([remapper, *compile_cp]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mapped_jar, '--out-jar', srg_jar, '--srg-in', mapping, '--live')
        with ZipFile(srg_jar) as jar:
            remapped = a.R['payload'](jar)
        need(remapped.keys() == compiled.keys(), 'Unexpected SRG output entries')
        need(remapped.keys() == a.CLASSES | {a.PREFIX + 'NativeSurface$ColumnAccess.class'}, f'Unexpected compiled classes: {sorted(remapped.keys())}')
        entries = {name: remapped[name] for name in a.CLASSES} | {name: base[name] for name in a.RETAINED}
        entries[a.RESOURCE] = (a.MULTI / 'frame.json').read_bytes()
        a.check_payload(entries)
        artifact = OLD['pack'](entries)
        probe = root / a.JAR
        probe.write_bytes(artifact)
        probe_sha = a.sha(artifact)

        def dump(jar, *names):
            return checked(javap, *jvm, '-classpath', jar, '-c', '-p', *names)[0].decode('utf-8').replace('\r\n', '\n')

        reader = PACKAGE + '.NativeSurface'
        native_srg(dump(base_probe, reader), dump(probe, reader))
        stock = runpy.run_path(str(a.LOOSE / 'terrainForge/offline/check_java.py'))
        stock['check_probe'](dump(probe, PACKAGE + '.ForgeTerrainScout', reader, reader + '$ColumnAccess'))
        stock['check_engine'](dump(srg, N.PROVIDER, N.CHUNK, 'net.minecraft.world.gen.ChunkGeneratorOverworld'))
        stubs = []
        for name, java_source in N.STUBS.items():
            path = root / 'stubs' / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            if name == N.PROVIDER:
                java_source = replace(java_source, '    public int touches, provisions;', '    public int touches, provisions;\n'
                    '    public void replace(int x, int z) { chunks.put(ChunkPos.func_77272_a(x,z), new Chunk(x,z)); }')
            path.write_text(java_source, encoding='utf-8', newline='\n')
            stubs.append(path)
        requests = root / 'requests.tsv'
        with requests.open('w', encoding='ascii', newline='\n') as request_file:
            for index in range(1, 5):
                for band in 'NMF':
                    spec = a.C['lane'](frame, 'forge', index, band)
                    request_file.write(f'{index}\t{band}\t{spec["seed"]}\t{spec["forge_chunk_limit"]}\n')
                    for row in spec['centers_xz']:
                        for role, (x, z) in [('C', row), *(('S', cell) for cell in a.C['columns'](row))]:
                            request_file.write(f'{role}\t{x}\t{z}\n')
        dep = [probe, srg, *engine[2:]]
        checked(javac, *jvm, *flags, '-cp', cp(dep), '-d', tests, *stubs, a.HERE / 'OfflineCases.java')
        native_pins = [frame['inputs_sha256']['forge'][key] for key in ('rb', 'forge', 'ffd')]
        stdout, _ = checked(java, *vm, '-cp', cp([tests, *dep]), PACKAGE + '.OfflineCases', probe, requests, RUN, probe_sha, *native_pins, engine[2])
        counts = fixture_check(stdout, frame, probe_sha)
    if output is not None:
        BASE_WRITE = a.BASE['write_new']
        BASE_WRITE(output, artifact)
    return dict(status='OFFLINE_SRG_CHECKED_NOT_LAUNCHED', probe_sha256=probe_sha, frame_sha256=a.C['FRAME_SHA'],
                base_probe_sha256=a.R['BASE_SHA'], fixture_lanes=len(counts), fixture_chunk_counts=counts,
                representative_prefixes=[1, 3, 12], jar_out=str(output) if output else None)
