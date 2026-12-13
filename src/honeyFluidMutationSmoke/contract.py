"""Cold contract for a real Forge/Anvil honey mutation witness (stdlib only)."""
import base64
import hashlib
import io
import json
import re
import struct
import zlib

SCHEMA = 'rb-honey-fluid-mutation-v1'
OBSERVED = 'OBSERVED: native reload, mutation and Anvil checkpoint'
WORLD, PACK = 'RBHoneyFluidMutation', 'rb-honey-fluid-mutation'
CHUNK_FILE, LEVEL_FILE = 'honey-fluid-mutation-chunk.nbt', 'honey-fluid-mutation-level.dat'
NAMESPACE = 'rbfluidmutation'
RECIPES = ('rainbow_source_to_honey_flow', 'rainbow_flow_to_honey_source',
           'honey_source_to_rainbow_flow', 'honey_flow_to_rainbow_source')
HONEY, RAINBOW, AIR = 'resourcefulbees:honey_fluid_block', 'resourcefulbees:rainbow_honey_fluid_block', 'minecraft:air'
CELLS = (
    ('rainbow-source', 0, (3, 3), (f'{RAINBOW}@5', f'{RAINBOW}@0'), True, (f'{RAINBOW}@5', f'{HONEY}@1')),
    ('rainbow-flowing', 1, (11, 3), (f'{RAINBOW}@0', f'{RAINBOW}@6'), True, (f'{RAINBOW}@0', f'{HONEY}@0')),
    ('honey-source', 2, (3, 8), (f'{HONEY}@0', f'{AIR}@0'), True, (f'{RAINBOW}@1', f'{AIR}@0')),
    ('honey-flowing', 3, (11, 8), (f'{HONEY}@4', f'{AIR}@0'), True, (f'{RAINBOW}@0', f'{AIR}@0')),
    ('different-honey', 0, (3, 13), (f'{HONEY}@0', f'{HONEY}@3'), False, (f'{HONEY}@0', f'{HONEY}@3')),
)
MAX_NBT = 4 * 1024 * 1024


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def expected_pack():
    def fluid(stem):
        return {'type': 'fluid', 'fluid': 'resourcefulbees:' + stem}
    ids = tuple(f'{prefix}honey_fluid_{phase}' for prefix in ('rainbow_', '') for phase in ('source', 'flowing'))
    return {'pack.mcmeta': {'pack': {'description': 'RB honey fluid mutation witness', 'min_format': 101, 'max_format': 101}},
            **{f'data/{NAMESPACE}/recipe/{name}.json': {'type': 'resourcefulbees:mutation',
               'mutations': [{'input': fluid(ids[i]), 'outputs': [fluid(ids[3 - i])]}]}
               for i, name in enumerate(RECIPES)}}


def parse_rows(witness, nonce):
    rows = witness.split('\n')
    require(re.fullmatch(r'[a-f0-9]{32}', nonce) and len(rows) == 11
            and rows[:2] == [SCHEMA, f'runtime\tsrg\tintegrated-local\tsurvival\t{nonce}']
            and rows[-2:] == [OBSERVED, ''], 'Incomplete, failed or stale runtime witness')
    reload = rows[2].split('\t')
    require(len(reload) == 5 and reload[:4] == ['reload', '/reload', '0', '4']
            and re.fullmatch(r'[1-9][0-9]{0,11}', reload[4]), 'Missing native reload and four fresh active recipes')
    tick = reload[4]
    require(rows[8] == f'checkpoint\t0\t0\t{tick}', 'Missing same-tick Anvil checkpoint')
    for case, line in zip(CELLS, rows[3:8]):
        name, recipe, (x, z), before, success, after = case
        require(line.split('\t') == ['sample', name, f'{NAMESPACE}:{RECIPES[recipe]}', f'{x},86,{z}', tick,
                                     *before, str(success).lower(), *after], f'Wrong native mutation row for {name}: {line}')
    return int(tick)


def inflate(data, wbits):
    require(len(data) <= MAX_NBT, 'Oversized compressed checkpoint')
    stream = zlib.decompressobj(wbits)
    raw = stream.decompress(data, MAX_NBT + 1)
    require(len(raw) <= MAX_NBT and stream.eof and not stream.unused_data and not stream.unconsumed_tail,
            'Truncated, concatenated or oversized checkpoint')
    return raw


def read_nbt(raw):
    """Read bounded Java NBT; retain its numeric/compound/list structure for the Anvil checks."""
    require(len(raw) <= MAX_NBT, 'Oversized NBT')
    source = io.BytesIO(raw)
    numeric = {1: '>b', 2: '>h', 3: '>i', 4: '>q', 5: '>f', 6: '>d'}

    def take(count):
        require(0 <= count <= len(raw) - source.tell(), 'Incomplete or invalid NBT payload')
        return source.read(count)

    def number(fmt):
        return struct.unpack(fmt, take(struct.calcsize(fmt)))[0]

    def text():
        return take(number('>H')).replace(b'\xc0\x80', b'\0').decode('utf-8', errors='surrogatepass')

    def payload(tag, depth):
        require(depth <= 32, 'Excessively nested NBT')
        if tag in numeric:
            return number(numeric[tag])
        if tag in (7, 11, 12):
            return take(number('>i') * {7: 1, 11: 4, 12: 8}[tag])
        if tag == 8:
            return text()
        if tag == 9:
            child, count = number('>B'), number('>i')
            require(0 <= count <= min(65536, len(raw) - source.tell()) and (1 <= child <= 12 or not count),
                    'Invalid NBT list')
            return [payload(child, depth + 1) for _ in range(count)]
        require(tag == 10, 'Unexpected NBT tag type')
        compound = {}
        while child := number('>B'):
            key = text()
            require(key not in compound, f'Duplicate NBT field: {key}')
            compound[key] = payload(child, depth + 1)
        return compound

    require(number('>B') == 10 and text() == '', 'Expected unnamed root NBT compound')
    root = payload(10, 0)
    require(source.tell() == len(raw), 'Trailing bytes in NBT')
    return root


def verify_anvil(chunk_bytes, level_bytes, tick):
    chunk = read_nbt(chunk_bytes)['Level']
    saved = read_nbt(inflate(level_bytes, 31))
    data = saved['Data']
    require((chunk['xPos'], chunk['zPos'], chunk['LastUpdate']) == (0, 0, tick)
            and (data['LevelName'], data['Time'], data['RandomSeed'], data['GameType']) == (WORLD, tick, 9983436, 0),
            'Anvil chunk and level did not come from the same real survival checkpoint')
    entries = saved['FML']['Registries']['minecraft:blocks']['ids']
    names = (AIR, HONEY, RAINBOW)
    registry = {row['K']: row['V'] for row in entries if row['K'] in names}
    require(sum(row['K'] in names for row in entries) == len(names) and set(registry) == set(names)
            and registry[AIR] == 0 and len(set(registry.values())) == len(names)
            and all(type(v) is int and 0 <= v <= 4095 for v in registry.values()), 'Wrong saved Forge honey registry')
    layers = [layer for layer in chunk['Sections'] if layer['Y'] == 5]  # y=84/85
    require(len(layers) == 1, 'Missing or duplicate native section for fixture cells')
    layer = layers[0]
    blocks, meta, add = layer['Blocks'], layer['Data'], layer.get('Add', bytes(2048))
    require(all(isinstance(b, bytes) for b in (blocks, meta, add)) and (len(blocks), len(meta), len(add)) == (4096, 2048, 2048),
            'Malformed Forge Anvil Blocks/Data/Add arrays')

    def nibble(buf, i):
        return (buf[i // 2] >> (4 * (i % 2))) & 15

    result = {}
    for name, _, (x, z), _, _, after in CELLS:
        row = []
        for y, expected in zip((85, 84), after):
            i = (y % 16) * 256 + z * 16 + x
            block_id, level = blocks[i] | (nibble(add, i) << 8), nibble(meta, i)
            key, expected_meta = expected.split('@')
            require((block_id, level) == (registry[key], int(expected_meta)),
                    f'Anvil differs from production result for {name} ({x},{y},{z}): {block_id}@{level} != {expected}')
            row.append(expected)
        result[name] = row
    return {'chunk': [0, 0], 'tick': tick, 'saved_registry_ids': registry, 'saved_near_far': result}


def pack_files(world):
    root = world / 'datapacks' / PACK
    paths = {p.relative_to(root).as_posix(): p for p in root.rglob('*') if p.is_file()}
    require(set(paths) == set(expected_pack()), 'World pack does not contain exactly the five fixture files')
    return {name: path.read_bytes().decode('utf-8') for name, path in paths.items()}


def collect(client):
    chunk, level = ((client / name).read_bytes() for name in (CHUNK_FILE, LEVEL_FILE))
    witness = (client / 'honey-fluid-mutation.tsv').read_bytes()
    require(len(chunk) <= MAX_NBT and len(level) <= MAX_NBT and len(witness) <= 16384, 'Unexpected checkpoint size')
    pack = pack_files(client / 'saves' / WORLD)
    return {'text': witness.decode('utf-8'), 'text_sha256': digest(witness),
            'world_pack': pack, 'world_pack_sha256': {k: digest(v.encode('utf-8')) for k, v in pack.items()},
            'chunk_zlib': base64.b64encode(zlib.compress(chunk, level=9)).decode('ascii'), 'chunk_sha256': digest(chunk),
            'level_gzip': base64.b64encode(level).decode('ascii'), 'level_sha256': digest(level)}


def verify_evidence(evidence, nonce):
    text, pack = evidence['text'], evidence['world_pack']
    require(evidence['text_sha256'] == digest(text.encode('utf-8')) and len(text) <= 16384, 'TSV hash or size mismatch')
    tick = parse_rows(text, nonce)
    require({k: json.loads(v) for k, v in pack.items()} == expected_pack()
            and {k: digest(v.encode('utf-8')) for k, v in pack.items()} == evidence['world_pack_sha256'], 'Wrong loaded world pack bytes')
    blob = evidence['chunk_zlib'], evidence['level_gzip']
    require(all(len(data) <= 2 * MAX_NBT for data in blob), 'Oversized Anvil evidence envelope')
    chunk, level = (base64.b64decode(data, validate=True) for data in blob)
    chunk = inflate(chunk, 15)
    require((digest(chunk), digest(level)) == (evidence['chunk_sha256'], evidence['level_sha256']), 'Anvil evidence SHA-256 mismatch')
    return verify_anvil(chunk, level, tick)
