"""Replay the frozen End frame and validate the Forge scout witness without a game."""

from collections import Counter
import hashlib
import json
from pathlib import Path
import re
from uuid import UUID
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
PROTOCOL_SHA = 'fcc44c31fd51e1f86c102ea7e71bf918ea774c206ebf76440470d313ee714a9a'
SEED_TOKEN = re.compile(rb'"world_seed": (0|-?[1-9][0-9]{0,18})(?=,)')
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldend'
PREFIX = PACKAGE.replace('.', '/') + '/'
AGENT = PACKAGE + '.launch.EndRequestAgent'
TWEAKER = PACKAGE + '.launch.EndScoutTweaker'
FORGE, REFERENCE = 'forge-2859-ffd171', 'rb-26.3'
RAW_SCHEMA = 'rb-end-blind-scout/v1'
WITNESS_SCHEMA = 'rb-forge-end-scout-witness/v1'
RECEIPT_SCHEMA = 'rb-forge-end-scout-receipt/v1'
MODS = {'minecraft', 'mcp', 'FML', 'forge', 'farmers_future_delight', 'resourcefulbees'}
NATIVE_BIOMES = {
    FORGE: {'minecraft:sky'},
    REFERENCE: {'minecraft:the_end', 'minecraft:end_highlands', 'minecraft:end_midlands',
                'minecraft:small_end_islands', 'minecraft:end_barrens'},
}
ZERO_COUNTS = {'provider_entries', 'end_generate_or_populate_entries', 'chunk_load_events', 'disk_load_events', 'population_events'}
WORLD_COUNTS = {f'{world}_{field}' for world in ('overworld', 'end') for field in ('loaded', 'players', 'world_time', 'total_time')}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def same(value, expected):
    return type(value) is type(expected) and value == expected


def parse(data):
    def unique(pairs):
        obj = dict(pairs)
        require(len(obj) == len(pairs), 'Duplicate JSON key')
        return obj
    return json.loads(data.decode('utf-8'), object_pairs_hook=unique)


def protocol_bytes():
    data = (HERE / 'protocol.json').read_bytes()
    require(sha(data) == PROTOCOL_SHA, 'Frozen End scout protocol bytes changed')
    return data


def validate_protocol(data, expected_sha=PROTOCOL_SHA):
    """Bind the exact bytes, accepting only a canonical signed-long seed splice in the pilot."""
    require(re.fullmatch(r'[0-9a-f]{64}', expected_sha) and sha(data) == expected_sha,
            'End protocol SHA-256 does not match the expected pin')
    token = SEED_TOKEN.search(data)
    require(token is not None, 'Expected an integer End world_seed')
    start, end = token.span(1)
    require(sha(data[:start] + b'1313166164' + data[end:]) == PROTOCOL_SHA,
            'End protocol differs from the pilot outside world_seed')
    require(-(1 << 63) <= int(token[1]) < 1 << 63, 'End world_seed is outside the signed 64-bit range')
    return parse(data)


def check_probe(path, *, seeded=False):
    with ZipFile(path) as probe:
        names = [entry.filename for entry in probe.infolist() if not entry.is_dir()]
        require(len(names) == len(set(names)) and all(name.startswith(PREFIX) and name.endswith('.class')
                or name == 'META-INF/MANIFEST.MF' for name in names), 'Expected a standalone End probe')
        manifest = probe.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n', '\n')
        main_attributes = manifest.split('\n\n', 1)[0].replace('\n ', '').splitlines()
        premain = [line for line in main_attributes if line.startswith('Premain-Class:')]
        require(premain == ['Premain-Class: ' + AGENT], 'Missing End counter agent')
        for cls in (AGENT, TWEAKER, PACKAGE + '.EndScoutProbe', PACKAGE + '.EndRequests'):
            probe.getinfo(cls.replace('.', '/') + '.class')
        source = probe.read(PREFIX + 'EndScoutSource.class')
        require(all(name in source for name in (b'func_180518_a', b'func_177499_m', b'func_73152_e')),
                'Expected SRG End probe (not MCP)')
        if seeded:
            require(PREFIX + 'EndScoutProtocol.class' in names
                    and b'rb.endScout.protocolSha' in probe.read(PREFIX + 'EndScoutProbe.class'),
                    'Rebuild the SRG End probe for the optional protocol mode')


def candidate_positions(layer):
    low, high = layer['chunk_axis_bounds_inclusive']
    radii = {}
    for c in range(low, high + 1, layer['chunk_stride']):
        squares = [(16 * c + offset) ** 2 for offset in range(16)]
        radii[c] = min(squares), max(squares)
    for cz, (zmin, zmax) in radii.items():
        for cx, (xmin, xmax) in radii.items():
            if (xmin + zmin >= layer['min_block_radius'] ** 2 and xmax + zmax <= layer['max_block_radius'] ** 2):
                yield cx, cz


def validate_raw(raw, protocol, run_id, platform, *, protocol_sha=PROTOCOL_SHA):
    require(str(UUID(run_id)) == run_id and platform in NATIVE_BIOMES, 'Unknown run id or platform')
    require(set(raw) == {'schema', 'platform', 'run_id', 'protocol_sha256', 'world_seed', 'central_end', 'outer_geometry'}
            and raw['schema'] == RAW_SCHEMA and raw['platform'] == platform and raw['run_id'] == run_id
            and raw['protocol_sha256'] == protocol_sha and same(raw['world_seed'], protocol['world']['world_seed']),
            'Raw End scout identity mismatch')
    rules = protocol['columns']
    points = len(rules['offsets_xz']) ** 2
    void = rules['void_y']
    ymin, ymax = rules['base_y_inclusive']
    result = {}
    for name, layer in protocol['layers'].items():
        central = name == 'central_end'
        scan = raw[name]
        require(set(scan) == ({'rows', 'frame'} if central else {'rows'}), f'{name}: unexpected fields')
        positions, rows = list(candidate_positions(layer)), scan['rows']
        require(type(rows) is list and len(rows) == len(positions), f'{name}: incomplete geometry ledger')
        frame, biome_counts, land_counts = [], Counter(), Counter()
        terrain_chunks = 0
        central_biome = layer['central_native_biomes'][platform] if central else None
        for row, (cx, cz) in zip(rows, positions):
            require(type(row) is list and len(row) == 3 and same(row[0], cx) and same(row[1], cz), f'{name}: wrong chunk order or location')
            samples = row[2]
            require(type(samples) is list and len(samples) == points, f'{name} {cx, cz}: wrong column count')
            hits = 0
            for sample in samples:
                require(type(sample) is list and len(sample) == 2, 'Expected [native biome, base top Y]')
                biome, top = sample
                require(type(biome) is str and biome in NATIVE_BIOMES[platform], 'Unexpected native End biome for platform')
                require(type(top) is int and (top == void or ymin <= top <= ymax), 'Invalid base top Y')
                biome_counts[biome] += 1
                if top != void:
                    land_counts[biome] += 1
                    hits += not central or biome == central_biome
            if hits >= rules['minimum_joint_hits_of_16']:
                terrain_chunks += 1
                if central:
                    frame.append([cx, cz])
        if central:
            require(type(scan['frame']) is list and len(scan['frame']) == len(frame)
                    and all(type(given) is list and len(given) == 2 and same(given[0], cx) and same(given[1], cz)
                            for given, (cx, cz) in zip(scan['frame'], frame)), 'Central frame does not reproduce from raw columns')
        result[name] = {'candidate_chunks': len(rows), 'column_samples': len(rows) * points,
                        'void_columns': len(rows) * points - sum(land_counts.values()),
                        'native_biome_columns': dict(sorted(biome_counts.items())),
                        'end_stone_columns_by_native_biome': dict(sorted(land_counts.items())),
                        ('frame_chunks' if central else 'terrain_coverage_chunks'): terrain_chunks}
    return result


def validate_capture(protocol, run_id, witness, raw, log, census=False, *, protocol_sha=PROTOCOL_SHA):
    sampled = parse(raw)
    summary = validate_raw(sampled, protocol, run_id, FORGE, protocol_sha=protocol_sha)
    frame = summary['central_end']['frame_chunks']
    status = 'UNAVAILABLE' if frame < protocol['layers']['central_end']['minimum_frame_chunks'] else ('OBSERVED' if census else 'SCOUTED')
    expected = {'schema': WITNESS_SCHEMA, 'status': status, 'run_id': run_id, 'protocol_sha256': protocol_sha,
                'forge': protocol['inputs']['forge']['version'], 'ffd': '1.7.1:9983436',
                'dimension': 1, 'preset': 'normal', 'world_seed': protocol['world']['world_seed'], 'structures': True,
                'difficulty': 'normal', 'game_mode': 'survival', 'mob_spawning': True,
                'provider': 'net.minecraft.world.WorldProviderEnd', 'generator': 'net.minecraft.world.gen.ChunkGeneratorEnd',
                'biome_source': 'net.minecraft.world.biome.BiomeProviderSingle', 'counters': 'provider_4_end_generator_2',
                'dragon': 'manager_present_no_saved_fight_unknown_unticked',
                'raw_sha256': sha(raw), 'central_frame_chunks': frame,
                'native_noise_calls': sum(layer['candidate_chunks'] for layer in summary.values())}
    if status == 'UNAVAILABLE':
        expected['reason'] = 'short_central_frame'
    extra = {'census', 'census_after'} if status == 'OBSERVED' else set()
    require(set(witness) == set(expected) | {'active_mods', 'before', 'after', 'shutdown'} | extra
            and all(same(witness[k], v) for k, v in expected.items()), 'Forge End witness differs from replay')
    active = witness['active_mods']
    require(type(active) is list and active == sorted(set(active)) and set(active) <= MODS
            and {'farmers_future_delight', 'resourcefulbees'} <= set(active), 'Unexpected active mods')
    boundaries = [('before', ZERO_COUNTS | WORLD_COUNTS), ('after', ZERO_COUNTS | WORLD_COUNTS)]
    if status != 'OBSERVED':
        boundaries.append(('shutdown', ZERO_COUNTS))
    for stage, keys in boundaries:
        counts = witness[stage]
        require(set(counts) == keys and all(same(v, 0) for v in counts.values()), f'{stage}: nonzero or missing chunk/world counters')
    starts = list(re.finditer(rb'(?m)Loading dimension 1 \(open-world-end-scout\) ', log))
    ends = list(re.finditer(rb'(?m)Unloading dimension 1\r?$', log))
    complete = f'[end scout] COMPLETE {run_id} {status}'.encode('ascii')
    require(len(starts) == len(ends) == 1 and starts[0].start() < ends[0].start() < log.find(complete)
            and log.count(complete) == 1, 'Missing or misordered native End log markers')
    if status == 'OBSERVED':
        first_request = f'[end census] REQUESTS_BEGIN {run_id} {sha(raw)} {witness["census"]["requests"]}'.encode('ascii')
        require(log.count(first_request + b'\n') + log.count(first_request + b'\r\n') == 1
                and starts[0].start() < log.find(first_request) < ends[0].start(), 'Missing frozen End census request marker')
        summary['census'] = validate_census(sampled['central_end']['frame'], witness)
    return status, summary


def validate_census(frame, witness):
    data = witness['census']
    require(set(data) == {'requests', 'loaded', 'populated', 'rows'}, 'Incomplete End population evidence')
    requests = {(x + dx, z + dz) for x, z in frame for dz in range(2) for dx in range(2)}
    require(same(data['requests'], len(requests)) and type(data['loaded']) is int
            and len(requests) <= data['loaded'] <= len(requests) + 128 and type(data['populated']) is int
            and len(frame) <= data['populated'] <= data['loaded'], 'Unexpected End population counts')
    after = witness['census_after']
    require(set(after) == ZERO_COUNTS and after == witness['shutdown'] and all(type(v) is int for v in after.values())
            and after['disk_load_events'] == 0 and after['chunk_load_events'] == data['loaded']
            and after['population_events'] == data['populated'] and after['provider_entries'] >= len(requests)
            and after['end_generate_or_populate_entries'] >= data['loaded'] + data['populated'], 'Missing native End event counts')
    rows = data['rows']
    require(type(rows) is list and len(rows) == len(frame), 'End census must include every target, including empty rows')
    count, species, used = 0, Counter(), set()
    for coords, row in zip(frame, rows):
        require(set(row) == {'chunk', 'nests'} and same(row['chunk'], coords) and type(row['nests']) is list,
                'End census chunk order changed or has missing nest rows')
        for nest in row['nests']:
            require(set(nest) == {'pos', 'material', 'occupants'}, 'Incomplete End nest record')
            pos, occupants = nest['pos'], nest['occupants']
            require(type(pos) is list and len(pos) == 3 and all(type(i) is int for i in pos)
                    and [pos[0] // 16, pos[2] // 16] == coords and 0 <= pos[1] < 256
                    and tuple(pos) not in used and nest['material'] == 'resourcefulbees:nest/chorus/1', 'Invalid End nest position or material')
            require(type(occupants) is list and 1 <= len(occupants) <= 2
                    and all(re.fullmatch(r'resourcefulbees:[a-z0-9_]+', bee) for bee in occupants), 'Invalid End nest occupants')
            used.add(tuple(pos))
            count += 1
            species.update(occupants)
    return {'completed_chunks': len(rows), 'nests': count, 'occupants': dict(sorted(species.items()))}
