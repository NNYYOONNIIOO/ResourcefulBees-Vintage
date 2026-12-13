"""Pinned R87 archive and R88 live-reader contracts. No Java, writes or slot access on inspect."""
from datetime import datetime
from io import BytesIO
from pathlib import Path
import json
import re
import runpy
from struct import unpack_from
from types import SimpleNamespace
from uuid import UUID
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
R81 = runpy.run_path(str(HERE.parent / 'run.py'))
BASE, CONTRACT, VALIDATION, SCRATCH = (R81[k] for k in ('BASE', 'CONTRACT', 'VALIDATION', 'SCRATCH'))
require, sha, strict = (R81[k] for k in ('require', 'sha', 'strict'))
NBT = runpy.run_path(str(REPO / 'src/honeyFluidMutationSmoke/contract.py'))
NAME = 'r81-data-ffd171-r87-01'
RECEIPTS = VALIDATION / 'receipts'
PORT = REPO.parent / 'ResourcefulBees-Vintage-Forge-1.12.2-r87.jar'
PROBE = VALIDATION / 'tmp/r81-forge-data/rb-r81-data-srg.jar'
PINS = {'installer': CONTRACT['FORGE_SHA'], 'ffd': R81['FFD_SHA'],
        'port': '59ce3a0add45207df210b5aaedaa29e1c049d2aa670be6d997a47c8e1e8a4eb3',
        'probe': '9f8950daed5c8932c7db16c59597f5b9f8085cac8edbb3dcccebf28d72d5e90a'}
INDEX_SHA = '1d8fc510b03440078571b2f24a6ef881005f0469e8ad5caa993af459063a928d'
SCHEMA, WORLD, SEED = 'rb-r88-data-cold-reopen/v1', R81['WORLD'], 81011202
PACKS = R81['PACKS']
BAD = 'datapacks/' + PACKS[2]
NEST, NEST_BLOCK = (-146, 65, -106), 'resourcefulbees:nest/spruce/1'
WORKER = 'resourcefulbees:r81_comb_worker_bee'
REGISTRY = {
    'minecraft:entities': (WORKER,),
    'minecraft:blocks': (NEST_BLOCK, 'resourcefulbees:r81_lane_comb_honeycomb_block',
                         'resourcefulbees:r81_lane_default_honey_block'),
    'minecraft:items': ('resourcefulbees:r81_lane_comb_honeycomb', 'resourcefulbees:r81_lane_effect_honey_bottle'),
}


def inputs():
    return R81['artifacts'](SimpleNamespace(port_jar=PORT, port_sha256=PINS['port'],
                                          probe_jar=PROBE, probe_sha256=PINS['probe']))[1]


def read_source(suffix, digest, limit=64 * 1024):
    path = RECEIPTS / (NAME + suffix)
    require(path.resolve(strict=True) == path and path.is_file(), f'Not the external source receipt: {path}')
    data = BASE['read'](path, limit)
    require(sha(data) == digest, f'Source hash mismatch: {path.name}')
    return data


def read_members(raw):
    # The pinned writer ZIP has root-relative world entries. No extractall or system temporary files.
    members, seen = {}, set()
    with ZipFile(BytesIO(raw)) as archive:
        infos = archive.infolist()
        require(len(infos) <= 64 and sum(info.file_size for info in infos) <= 4 * 1024 * 1024,
                'Unexpected world archive size')
        for info in infos:
            name = info.orig_filename.removesuffix('/')
            parts = name.split('/')
            require(all(re.fullmatch(r'[a-zA-Z0-9_][a-zA-Z0-9_.-]*', part) and not part.endswith('.')
                        for part in parts) and name.casefold() not in seen,
                    f'Ambiguous or unsafe world member: {info.filename}')
            seen.add(name.casefold())
            if not info.is_dir():
                members[name] = archive.read(info)
    return members


def pack_hashes(members):
    return {name.removeprefix('datapacks/'): sha(data) for name, data in members.items()
            if name.startswith('datapacks/')}


def reader_members(members):
    """The ONLY supported boot: exact Anvil copy, without the rejected ZIP or stale session lock."""
    require(set(pack_hashes(members)) == set(PACKS) and 'session.lock' in members, 'Wrong R87 source pack set/lock')
    return {name: data for name, data in members.items() if name not in (BAD, 'session.lock')}


def check_packset(expected, actual):
    require(actual == expected, 'Reader packs must be exactly the frozen baseline and accepted ZIPs; no bad pack')


def nbt(raw, wbits=31):
    return NBT['read_nbt'](NBT['inflate'](raw, wbits))


def chunk_at(members, x, z):
    cx, cz = x >> 4, z >> 4
    path = f'region/r.{cx >> 5}.{cz >> 5}.mca'
    region = members[path]
    entry = unpack_from('>I', region, 4 * ((cz & 31) * 32 + (cx & 31)))[0]
    offset, sectors = (entry >> 8) * 4096, entry & 255
    require(offset >= 8192 and sectors and offset + sectors * 4096 <= len(region), f'No allocated chunk {cx},{cz}')
    length, compression = unpack_from('>IB', region, offset)
    require(1 < length <= sectors * 4096 - 4 and compression in (1, 2), 'Invalid archived Anvil chunk header')
    level = nbt(region[offset + 5:offset + 4 + length], 31 if compression == 1 else 15)['Level']
    require((level['xPos'], level['zPos'], level['TerrainPopulated']) == (cx, cz, 1), 'Wrong archived chunk')
    return level


def named_id(registries, registry, key):
    ids = [row['V'] for row in registries[registry]['ids'] if row['K'] == key]
    require(len(ids) == 1 and type(ids[0]) is int and ids[0] >= 0, f'Missing or invalid world registration: {key}')
    return ids[0]


def saved_nest(members, registry):
    x, y, z = NEST
    chunk = chunk_at(members, x, z)
    layer, = (row for row in chunk['Sections'] if row['Y'] == y >> 4)
    i = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15)

    def nibble(buf):
        require(len(buf) == 2048, 'Invalid Anvil nibble array')
        return (buf[i >> 1] >> (4 * (i & 1))) & 15

    require(len(layer['Blocks']) == 4096, 'Invalid Anvil Blocks array')
    block_id = layer['Blocks'][i] | (nibble(layer.get('Add', bytes(2048))) << 8)
    tile, = (row for row in chunk['TileEntities'] if (row['x'], row['y'], row['z']) == NEST)
    bee, = tile['Bees']
    require((block_id, tile['id'], bee['EntityData']['id'], bee['MinOccupationTicks'], bee['TicksInHive'], tile['Honeycombs'])
            == (registry[NEST_BLOCK], 'resourcefulbees:tiered_beehive', 'resourcefulbees:coal_bee', 1200, 158, []),
            'Missing saved natural spruce nest or its original occupant')
    return {'pos': list(NEST), 'block': NEST_BLOCK, 'block_id': block_id, 'meta': nibble(layer['Data']),
            'tile': tile['id'], 'bee': bee['EntityData']['id'], 'count': 1, 'combs': 0,
            'min_ticks': bee['MinOccupationTicks'], 'ticks': bee['TicksInHive']}


def inspect_world(members, trace, save):
    files = {name: sha(data) for name, data in members.items() if name == 'level.dat' or
             re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', name)}
    require(files == save, 'ZIP level.dat/Overworld region bytes do not match the closed writer')
    level = nbt(members['level.dat'])
    data, fml = level['Data'], level['FML']
    site = trace['spawn'][1]['candidates']['site']
    require((data['LevelName'], data['DataVersion'], data['RandomSeed'], data['GameType'],
             [data[k] for k in ('SpawnX', 'SpawnY', 'SpawnZ')]) == (WORLD, 1343, SEED, 0, site['pos'])
            and data['Time'] > trace['spawn'][2]['candidates']['tick'], 'Wrong saved world metadata')
    mods = {row['ModId']: row['ModVersion'] for row in fml['ModList']}
    require(mods.get('forge') == trace['forge'] and mods.get('farmers_future_delight') == trace['ffd']
            and mods.get('rbr81datasmoke') == '1' and 'resourcefulbees' in mods, 'Wrong saved FML mod list')
    saved_player = nbt(members['playerdata/' + trace['player'] + '.dat'])
    saved_uuid = UUID(bytes=b''.join(saved_player[k].to_bytes(8, 'big', signed=True) for k in ('UUIDMost', 'UUIDLeast')))
    require(str(saved_uuid) == trace['player'] and saved_player['Dimension'] == 0 and saved_player == data['Player'],
            'Archived player data does not match the writer and level.dat')
    registries = fml['Registries']
    registry = {key: named_id(registries, group, key) for group, keys in REGISTRY.items() for key in keys}
    x, _, z = site['pos']
    biomes = chunk_at(members, x, z)['Biomes']
    require(len(biomes) == 256 and biomes[(z & 15) * 16 + (x & 15)] == named_id(registries, 'minecraft:biomes', site['biome']),
            'Anvil biome does not match the writer site')
    return {'save': files, 'time': data['Time'], 'player': trace['player'], 'player_pos_on_disk': saved_player['Pos'],
            'registry': registry,
            'nest': saved_nest(members, registry), 'accepted_site': site}


def archived(paths):
    index = strict(read_source('-archive.json', INDEX_SHA))
    require((index['status'], index['world'], index['archived_exit']) ==
            ('ARCHIVED_PASS_REPLAY_AND_RECLAIMED', WORLD, 0), 'Wrong writer shutdown/archive')
    receipt = strict(read_source('.json', index['receipt_sha256']))
    trace_raw = read_source('-trace.json', index['trace_sha256'])
    R81['replay'](receipt, trace_raw, NAME + '-trace.json', PINS)
    require(R81['CONTRACT']['exit_witness'](0, receipt['desktop']) and
            f"Private child PID: {index['archived_pid']}" in receipt['desktop'].splitlines(), 'Wrong archived writer PID')
    raw = read_source('-test-world.zip', index['save_zip_sha256'], 3 * 1024 * 1024)
    require(len(raw) == index['save_zip_bytes'], 'Wrong world ZIP byte count')
    members = read_members(raw)
    with ZipFile(paths['probe']) as probe:
        frozen = {name: sha(probe.read(R81['PACKAGE'] + 'packs/' + name)) for name in PACKS}
    require(pack_hashes(members) == frozen, 'Archived pack set does not match the three frozen writer inputs')
    with ZipFile(BytesIO(members[BAD])) as bad:
        condition = strict(bad.read('data/r81_spawn/neoforge/biome_modifier/zzz_invalid.json'))['neoforge:conditions'][0]
        require((condition['type'], condition['registry']) == ('neoforge:tag_empty', 'minecraft:worldgen/biome'),
                'Missing the known cold-start blocker')
    projected = reader_members(members)
    check_packset({name: frozen[name] for name in PACKS[:2]}, pack_hashes(projected))
    checkpoint = inspect_world(members, strict(trace_raw), receipt['save'])
    checkpoint.update(writer_run=receipt['run'], writer_pid=index['archived_pid'],
                      writer_archived_ms=int(datetime.fromisoformat(index['utc']).timestamp() * 1000),
                      index_sha256=INDEX_SHA, zip_sha256=index['save_zip_sha256'], trace_sha256=index['trace_sha256'],
                      archived_packs=frozen, reader_packs=pack_hashes(projected), bad_pack_omitted_from_copy=PACKS[2],
                      zip_files=len(members))
    return checkpoint, projected


def exact(actual, expected):
    # JSON integers and booleans must not compare equal (Python: True == 1).
    return json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True)


def verify_reader(observed, checkpoint, run, desktop, exit_code, start_ms, end_ms):
    require(type(exit_code) is int and exit_code == 0 and CONTRACT['exit_witness'](0, desktop), 'No clean reader JVM exit')
    pid, = (line.split()[-1] for line in desktop.splitlines() if line.startswith('Private child PID:'))
    require(observed['schema'] == SCHEMA and observed['status'] == 'COMPLETE' and observed['run'] == run
            and run != checkpoint['writer_run'] and re.fullmatch(r'[0-9a-f]{32}', run)
            and re.fullmatch(rf'{pid}@[^@\s]+', observed['jvm'])
            and type(observed['jvm_start_ms']) is int and observed['jvm_start_ms'] > checkpoint['writer_archived_ms']
            and start_ms - 2000 <= observed['jvm_start_ms'] <= end_ms + 2000, 'Stale trace or wrong reader JVM identity')
    require((observed['world'], observed['seed'], observed['forge'], observed['ffd'], observed['transport'], observed['player'])
            == (WORLD, SEED, '14.23.5.2859', '1.7.1', 'integrated-local', checkpoint['player'])
            and observed['detached'] is True and type(observed['saves']) is int and observed['saves'] > 0,
            'Reader did not join the saved world and detach after saving')
    require(exact(observed['load'], {'server_tick': 0, 'world_time': checkpoint['time'], 'nest': checkpoint['nest']}),
            'No exact native loaded-tile witness from the saved Anvil chunk before ticking')
    tick = observed['tick']
    require(type(tick) is int and tick > 0 and type(observed['world_time']) is int
            and checkpoint['time'] <= observed['world_time'] <= checkpoint['time'] + tick + 1
            and exact(observed['registry'], checkpoint['registry']) and observed['worker'] == WORKER,
            'Wrong joined world identity or restored registry')
    require(exact(observed['site'], checkpoint['accepted_site']) and observed['ender_admitted'] is True
            and observed['raw_coal_blocked'] is True, 'Joined native/Forge table does not match the accepted table')
