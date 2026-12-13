"""Offline checks for the Forge scout sidecar and its non-census evidence."""

import json
from zipfile import ZipFile

from verify import PROTOCOL_SHA256, require, sha


PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldnether'
PREFIX = PACKAGE.replace('.', '/') + '/'
AGENT = PACKAGE + '.launch.ProviderRequestAgent'
TWEAKER = PACKAGE + '.launch.NetherScoutTweaker'
OBSERVER = 'four-srg-entry-counters'
COUNTERS = {'provider_entries', 'chunk_load_events', 'disk_load_events', 'population_events'}
WORLD_COUNTERS = {f'{world}_{key}' for world in ('overworld', 'nether')
                  for key in ('loaded', 'world_time', 'total_time', 'players')}
PALETTE = tuple('farmers_future_delight:' + label for label in
                ('nether_wastes', 'soul_sand_valley', 'crimson_forest', 'warped_forest', 'basalt_deltas'))


def check_jar(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        require(len(names) == len(set(names)) and all(n.endswith('/') or n == 'META-INF/MANIFEST.MF'
                or n.startswith(PREFIX) and n.endswith('.class') for n in names), 'Expected only the standalone scout')
        manifest = jar.read('META-INF/MANIFEST.MF').decode('ascii').replace('\r\n ', '').replace('\n ', '')
        require(f'Premain-Class: {AGENT}' in manifest.splitlines(), 'Missing provider-entry observer agent')
        for entry in (AGENT, TWEAKER):
            jar.getinfo(entry.replace('.', '/') + '.class')
        jar.getinfo(PREFIX + 'ProviderRequests.class')
        main = jar.read(PREFIX + 'NetherScoutProbe.class')
        require(all(symbol in main for symbol in (b'func_73152_e', b'func_72912_H', b'func_72940_L')),
                'Use openWorldNetherScoutSrgProbeJar, not the mapped scout')


def identity(row, schema, run_id):
    require(row['schema'] == schema and row['run_id'] == run_id and row['protocol_sha256'] == PROTOCOL_SHA256,
            'Scout schema/run/protocol identity mismatch')


def validate_capture(protocol, run_id, witness, raw_bytes):
    identity(witness, 'rb-open-world-forge/nether-scout-witness-v1', run_id)
    require(witness['scope'] == 'scout_only_no_census' and witness['world_seed'] == protocol['world_seed'],
            'Wrong scope or world seed')
    status = witness['status']
    if status == 'UNAVAILABLE' and witness.get('reason') == 'preloaded_or_requested':
        require(raw_bytes is None, 'An unavailable zero-load window must not publish any population frame')
        return status, None
    require(status in ('SCOUTED', 'UNAVAILABLE') and raw_bytes is not None, 'Missing valid scout evidence')
    require(witness['provider_observer'] == OBSERVER and witness['forge'] == '14.23.5.2859'
            and witness['ffd'] == '1.7.1:9983436' and witness['generator'] == protocol['forge']['generator'],
            'Wrong provider observer, Forge or generator identity')
    settings = witness['effective_settings']
    expected = {key: value for key, value in protocol['world'].items() if key not in ('players', 'world_ticks_through_census')}
    expected.update(dimension=-1, same_as_generator_source=True, api_world_is_null=True, ffd_mode='AUTO', min_y=0,
                    provider_terrain_height=128, world_build_height=256,
                    attached_xyz_source=protocol['forge']['generator'].rsplit('.', 1)[0] + '.NetherBiomeSource')
    require(settings == expected, 'Wrong effective world/attached source settings')
    for phase in ('before', 'after', 'shutdown'):
        row = witness[phase]
        keys = COUNTERS if phase == 'shutdown' else COUNTERS | WORLD_COUNTERS
        require(row.keys() == keys and all(type(value) is int and value == 0 for value in row.values()),
                f'{phase}: nonzero/missing runtime zero-load witness')
    require(sha(raw_bytes) == witness['raw_sha256'], 'Raw scout digest does not match the witness')
    raw = json.loads(raw_bytes)
    identity(raw, 'rb-open-world-forge/nether-scout-raw-v1', run_id)
    require(raw.keys() == {'schema', 'run_id', 'protocol_sha256', 'xyz_queries', 'palette', 'rows', 'frame'},
            'Unexpected raw scout shape')
    require([entry['ffd_id'] for entry in raw['palette']] == list(PALETTE)
            and all(entry.keys() == {'ffd_id', 'legacy'} and ':' in entry['legacy'] for entry in raw['palette'])
            and raw['palette'][0]['legacy'] == 'minecraft:hell', 'Invalid native FFD palette/projection')
    survey = protocol['nests']
    low, high = survey['scout_chunk_bounds_inclusive']
    side = high - low + 1
    size = len(survey['scout_offsets_xz']) ** 2
    planes = len(survey['scout_y'])
    require(len(raw['rows']) == side ** 2 and raw['xyz_queries'] == witness['xyz_queries'] == side ** 2 * size * planes,
            'Incomplete bounded XYZ survey')
    frame = []
    for i, row in enumerate(raw['rows']):
        z, x = divmod(i, side)
        cell = [x + low, z + low]
        require(row.keys() == {'chunk', 'layers', 'wastes_masks'} and row['chunk'] == cell
                and len(row['layers']) == planes, f'Missing/out-of-order scout cell: {cell}')
        masks = []
        for layer in row['layers']:
            require(len(layer) == size and all(type(value) is int and 0 <= value < len(PALETTE) for value in layer),
                    f'Invalid raw XYZ samples in {cell}')
            masks.append(sum(1 << bit for bit, value in enumerate(layer) if value == 0))
        require(masks == row['wastes_masks'], f'Wastes mask inconsistent with XYZ values in {cell}')
        if sum(mask.bit_count() for mask in masks) >= survey['scout_min_wastes_of_48']:
            frame.append(cell)
    require(raw['frame'] == frame and witness['frame_chunks'] == len(frame), 'Frame inconsistent with the preregistered threshold')
    enough = len(frame) >= survey['draw_count']
    require((enough and status == 'SCOUTED' and 'reason' not in witness)
            or (not enough and status == 'UNAVAILABLE' and witness.get('reason') == 'short_frame'),
            'Wrong outset status for this frame size')
    return status, {'frame_chunks': len(frame), 'xyz_queries': raw['xyz_queries']}
