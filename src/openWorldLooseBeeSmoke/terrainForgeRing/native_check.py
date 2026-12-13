"""Inspect the packed SRG reader and drive its admission seam with an inert provider."""

import os
from pathlib import Path
import re
import runpy

import ring_runner as ring

HERE = Path(__file__).resolve().parent
SCOUT = ring.BASE['PACKAGE']
PROVIDER = 'net.minecraft.world.gen.ChunkProviderServer'
CHUNK = 'net.minecraft.world.chunk.Chunk'
CHUNK_POS = 'net.minecraft.util.math.ChunkPos'

# These stand-ins are compiled only into the disposable test classpath. They neither
# attach to a server nor generate or survey a block; the real packaged NativeSurface
# calls them through its actual SRG member names.
STUBS = {
    CHUNK: '''package net.minecraft.world.chunk;
public final class Chunk {
    public final int field_76635_g, field_76647_h;
    public boolean populated;
    public Chunk(int x, int z) { field_76635_g = x; field_76647_h = z; }
    public boolean func_177419_t() { return populated; }
}
''',
    CHUNK_POS: '''package net.minecraft.util.math;
public final class ChunkPos {
    public static long func_77272_a(int x, int z) { return (x & 0xffffffffL) | ((z & 0xffffffffL) << 32); }
}
''',
    PROVIDER: '''package net.minecraft.world.gen;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
public final class ChunkProviderServer {
    private final Map<Long, Chunk> chunks = new HashMap<>();
    public int touches, provisions;
    public int func_73152_e() { touches++; return chunks.size(); }
    public Chunk func_186026_b(int x, int z) { touches++; return chunks.get(ChunkPos.func_77272_a(x, z)); }
    public Chunk func_186025_d(int x, int z) {
        touches++;
        long key = ChunkPos.func_77272_a(x, z);
        if (chunks.containsKey(key)) throw new AssertionError("A duplicate provider load");
        if (chunks.containsKey(ChunkPos.func_77272_a(x + 1, z)) || chunks.containsKey(ChunkPos.func_77272_a(x - 1, z))
                || chunks.containsKey(ChunkPos.func_77272_a(x, z + 1)) || chunks.containsKey(ChunkPos.func_77272_a(x, z - 1))) {
            throw new AssertionError("A cardinal provider neighbor");
        }
        Chunk chunk = new Chunk(x, z);
        chunks.put(key, chunk);
        provisions++;
        return chunk;
    }
}
''',
}


BRANCH = re.compile(r'^(if\S*|goto) (\d+)$')


def methods(dump):
    blocks = re.split(r'^  (?=\S)', dump.replace('\r\n', '\n'), flags=re.MULTILINE)
    result = {}
    for block in blocks:
        if '\n    Code:\n' not in block:
            continue
        raw = re.findall(r'^\s+(\d+):\s+(.*)$', block, re.MULTILINE)
        indices = {offset: index for index, (offset, _) in enumerate(raw)}
        code = []
        for _, instruction in raw:
            op = ' '.join(re.sub(r'#\d+', '#', instruction).split())
            branch = BRANCH.fullmatch(op)
            if branch:
                op = f'{branch[1]} @{indices[branch[2]]}'
            code.append(op.replace('ldc_w #', 'ldc #'))
        result[block.splitlines()[0]] = code
    return result


def instructions(table, signature):
    found = [code for desc, code in table.items() if signature in desc]
    ring.need(len(found) == 1 and bool(found[0]), f'Missing unique SRG method {signature}')
    return found[0]


def verify_srg(old, new):
    old, new = methods(old), methods(new)
    mutable = (' center(int, int);', ' surface(int, int);', ' chunk(int, int);')
    unchanged = {key: code for key, code in old.items() if not key.endswith(mutable)}
    ring.need(len(unchanged) == 5 and all(new.get(key) == code for key, code in unchanged.items()),
              'Constructor, footprint audit, or native block/biome reads changed')
    ring.need(len(new) == len(old) == 8, 'Unexpected native reader methods')
    for method, role in ((' center(int, int);', 'iconst_1'), (' surface(int, int);', 'iconst_0')):
        before, after = instructions(old, method), instructions(new, method)
        ring.need(after[3] == role and 'chunk:(IIZ)' in after[4], 'Native center/column role must precede provider access')
        # Subtract the inserted opcode from branch destinations; compare control flow too.
        restored = after[:3] + [after[4].replace('chunk:(IIZ)', 'chunk:(II)')] + after[5:]
        restored = [re.sub(r'^(if\S*|goto) @(\d+)$', lambda m: f'{m[1]} @{int(m[2]) - (int(m[2]) > 3)}', op)
                    for op in restored]
        ring.need(restored == before, f'Unexpected change to native read{method}')
    base = instructions(old, ' chunk(int, int);')
    patched = instructions(new, ' chunk(int, int, boolean);')
    def native_refs(code):
        return [op for op in code if 'net/minecraft/' in op and any(tag in op for tag in ('// Method', '// InterfaceMethod', '// Field', '// class'))]
    ring.need(native_refs(base) == native_refs(patched), 'Unexpected change to native provider and population calls')
    body = '\n'.join(patched)
    ring.need(0 <= body.find('RingFrame.includes:(IIZ)Z') < body.find('ChunkProviderServer.func_73152_e:')
              and 'RingFrame.chunkLimit:()I' in body and 'sipush 645' not in body and 'Math.abs:' not in body
              and 'Chunk.func_177419_t:()Z' in body, 'Wrong order, geometry bound, or population check in the SRG guard')


def run(root, base, probe, engine, srg_forge, java, javac, javap, vm, javm, flags, checked):
    def cp(paths):
        return os.pathsep.join(map(str, paths))

    def dump(jar, *classes):
        raw, _ = checked(javap, *javm, '-classpath', jar, '-c', '-p', *classes)
        return raw.decode('utf-8').replace('\r\n', '\n')

    reader = SCOUT + '.NativeSurface'
    verify_srg(dump(base, reader), dump(probe, reader))
    stock = runpy.run_path(str(HERE.parent / 'terrainForge/offline/check_java.py'))
    stock['check_probe'](dump(probe, SCOUT + '.ForgeTerrainScout', reader, reader + '$ColumnAccess'))
    stock['check_engine'](dump(srg_forge, PROVIDER, CHUNK, 'net.minecraft.world.gen.ChunkGeneratorOverworld'))
    src, classes = root / 'stubs', root / 'native-tests'
    classes.mkdir()
    files = []
    for name, source in STUBS.items():
        out = src / (name.replace('.', '/') + '.java')
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(source, encoding='utf-8', newline='\n')
        files.append(out)
    fixed = ring.RING['grid'](ring.RING['parse_frame'](ring.frame_bytes()))['candidates']
    request_file = root / 'ring-requests.tsv'
    # Include the real center/columns interleave and repetitions, not just unique points.
    requests = [request for row in fixed
                for request in (('C', *row['center_xz']), *(('S', x, z) for x, z in row['columns_xz']))]
    request_file.write_text(''.join(f'{role}\t{x}\t{z}\n' for role, x, z in requests), encoding='ascii', newline='\n')
    dependencies = [srg_forge, *engine[2:]]
    checked(javac, *javm, *flags, '-cp', cp([probe, *dependencies]), '-d', classes,
            *files, HERE / 'NativeGeometryCases.java')
    fixture = SCOUT + '.NativeGeometryCases'
    output, _ = checked(java, *vm, '-cp', cp([classes, base, *dependencies]), fixture, 'legacy', request_file)
    ring.need(output.strip() == b'legacy_denies_first_ring_column', 'Legacy geometry did not supply the expected negative control')
    output, _ = checked(java, *vm, '-cp', cp([classes, probe, *dependencies]), fixture, 'ring', request_file)
    ring.need(output.strip() == b'ring_40_centers_2080_columns_668_chunks', 'Incomplete packed SRG geometry exercise')
    return dict(centers=40, columns=2080, unique_chunks=668, old_first_column_rejected=True,
                outside_or_wrong_role_rejected_before_provider=True, population_guard=True, stock_srg_phase_gate=True)
