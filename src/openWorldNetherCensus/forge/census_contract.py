"""Independent/offline replay of the Forge Nether plan and complete census rows."""

from collections import Counter
import json
from pathlib import Path
import re
import runpy
import sys
from uuid import UUID

SCOUT_ROOT = Path(__file__).resolve().parents[2] / 'openWorldNetherSmoke'
sys.path.insert(0, str(SCOUT_ROOT))
from scout_contract import COUNTERS, PACKAGE, PALETTE, WORLD_COUNTERS
from verify import PROTOCOL, PROTOCOL_SHA256, require, sha


DISTRIBUTION = runpy.run_path(str(Path(__file__).resolve().parents[3] / 'tools/world_distribution.py'))
PLATFORM = DISTRIBUTION['FORGE']
PREFIX = 'rb-open-world-forge/nether-census-'
NATURAL_CLASS = 'com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests.class'
AGENT = PACKAGE + '.launch.NetherCensusAgent'
TWEAKER = PACKAGE + '.launch.NetherCensusTweaker'
FFD_WASTES = PALETTE[0]
KINDS = ['provide', 'load', 'load_callback', 'disk_lookup']
MAX_NATIVE_COORDS, MAX_WORK_ENTRIES, MAX_RESIDENT_HITS = 8192, 2_000_000, 192_000_000
UNAVAILABLE = {'short_frame', 'preloaded_or_requested', 'incomplete_native_coverage', 'unattributable', 'native_budget'}
SHA = re.compile(r'[0-9a-f]{64}')


# Frozen before the additional seeds are ever scouted. No protocol fields except world_seed may change.
PILOT_SEED = 1313166164
PROTOCOL_PINS = {
    PILOT_SEED: PROTOCOL_SHA256,
    0: '919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc',
    -7046029254386353131: '7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d',
}


def protocol_pin(seed):
    require(type(seed) is int and seed in PROTOCOL_PINS, f'Not a frozen Nether world seed: {seed!r}')
    return PROTOCOL_PINS[seed]


def protocol_bytes(seed):
    expected = protocol_pin(seed)
    pilot = PROTOCOL.read_bytes()
    marker = b'  "world_seed": 1313166164,'
    require(sha(pilot) == PROTOCOL_SHA256 and pilot.count(marker) == 1, 'Frozen Nether pilot protocol changed')
    raw = pilot.replace(marker, f'  "world_seed": {seed},'.encode('ascii'), 1)
    require(sha(raw) == expected, 'Seed-only Nether protocol derivation does not match its frozen SHA-256')
    return raw


def parse_protocol(raw, expected_sha):
    require(expected_sha in PROTOCOL_PINS.values() and sha(raw) == expected_sha, 'Wrong frozen Nether protocol SHA-256')
    protocol = json.loads(raw)
    require(protocol_pin(protocol['world_seed']) == expected_sha, 'Wrong seed for the frozen Nether protocol SHA-256')
    return protocol


def identity(data, schema, run_id, protocol_sha):
    require(str(UUID(run_id)) == run_id and data['schema'] == schema and data['run_id'] == run_id
            and data['protocol_sha256'] == protocol_sha, f'Wrong schema/run/protocol identity for {schema}')


def number(value, lower=0, upper=None):
    return type(value) is int and value >= lower and (upper is None or value <= upper)


def cell(value):
    require(isinstance(value, list) and len(value) == 2 and all(number(v, -(1 << 31), (1 << 31) - 1) for v in value),
            f'Invalid chunk coordinates: {value}')
    return tuple(value)


def raw_scout(protocol, raw, run_id):
    identity(raw, 'rb-open-world-forge/nether-scout-raw-v1', run_id, protocol_pin(protocol['world_seed']))
    require([p['ffd_id'] for p in raw['palette']] == list(PALETTE)
            and all(p.keys() == {'ffd_id', 'legacy'} and ':' in p['legacy'] for p in raw['palette'])
            and raw['palette'][0]['legacy'] == 'minecraft:hell', 'Wrong raw FFD palette/projection')
    rules = protocol['nests']
    low, high = rules['scout_chunk_bounds_inclusive']
    side, plane, layers = high - low + 1, len(rules['scout_offsets_xz']) ** 2, len(rules['scout_y'])
    require(len(raw['rows']) == side ** 2 and raw['xyz_queries'] == side ** 2 * plane * layers, 'Incomplete XYZ frame')
    frame = []
    for i, row in enumerate(raw['rows']):
        z, x = divmod(i, side)
        expected = (x + low, z + low)
        require(cell(row['chunk']) == expected and len(row['layers']) == layers, f'Missing/out-of-order XYZ cell {expected}')
        masks = []
        for samples in row['layers']:
            require(len(samples) == plane and all(number(v, 0, len(PALETTE) - 1) for v in samples),
                    f'Invalid XYZ samples at {expected}')
            masks.append(sum(1 << index for index, value in enumerate(samples) if value == 0))
        require(all(type(m) is int for m in row['wastes_masks']) and masks == row['wastes_masks'], f'Wrong mask at {expected}')
        if sum(mask.bit_count() for mask in masks) >= rules['scout_min_wastes_of_48']:
            frame.append(expected)
    require([cell(chunk) for chunk in raw['frame']] == frame, 'Wrong eligible frame')
    return frame


def validate_plan(protocol, run_id, witness, plan_bytes):
    require(sha(plan_bytes) == witness['plan_sha256'], 'Frozen plan byte SHA mismatch')
    plan = json.loads(plan_bytes)
    identity(plan, PREFIX + 'plan-v1', run_id, protocol_pin(protocol['world_seed']))
    raw = plan['scout']
    frame = raw_scout(protocol, raw, run_id)
    rules = protocol['nests']
    draw_seed, count, halo = (rules[k] for k in ('draw_seed', 'draw_count', 'minimum_request_halo_chebyshev'))
    require((plan['draw_seed'], plan['draw_count'], plan['halo']) == (draw_seed, count, halo)
            and witness['frame_chunks'] == len(frame) and witness['xyz_queries'] == raw['xyz_queries'], 'Wrong plan bounds')

    def rank(p):
        x, z = p
        return sha(f'rb-world-distribution/v1/census/{draw_seed}/{x}/{z}'.encode('ascii')), x, z

    targets = sorted(frame, key=rank)[:count] if len(frame) >= count else []
    offsets = range(-halo, halo + 1)
    requests = sorted({(x + dx, z + dz) for x, z in targets for dx in offsets for dz in offsets}, key=lambda p: (p[1], p[0]))
    require([cell(v) for v in plan['targets']] == targets and [cell(v) for v in plan['provider_requests']] == requests
            and len(requests) <= rules['max_direct_requests'], 'Wrong rank/target or Z-major request union')
    return targets, requests, {p['ffd_id']: p['legacy'] for p in raw['palette']}


def validate_settings(protocol, witness):
    expected = {key: value for key, value in protocol['world'].items() if key not in ('players', 'world_ticks_through_census')}
    expected.update(dimension=-1, same_as_generator_source=True, api_world_is_null=True, ffd_mode='AUTO', min_y=0,
                    provider_terrain_height=128, world_build_height=256,
                    attached_xyz_source=protocol['forge']['generator'].rsplit('.', 1)[0] + '.NetherBiomeSource')
    require(witness['effective_settings'] == expected and witness['generator'] == protocol['forge']['generator']
            and witness['forge'] == '14.23.5.2859' and witness['ffd'] == '1.7.1:9983436'
            and witness['active_mods'] == ['FML', 'farmers_future_delight', 'forge', 'mcp', 'minecraft', 'resourcefulbees'],
            'Wrong native source/settings or Forge/FFD identity')
    for phase in ('before_scout', 'after_scout', 'frozen_before_requests'):
        state = witness[phase]
        require(state.keys() == COUNTERS | WORLD_COUNTERS and all(number(value, 0, 0) for value in state.values()),
                f'Not a zero-load/no-tick window at {phase}')


def validate_provider_ledger(data, budget, requests, sequence):
    inside, outside = data['native_in_plan'], data['native_outside_plan']
    planned = set(requests)
    outside_cells = [cell(dep['chunk']) for dep in outside]
    require([cell(dep['chunk']) for dep in inside] == requests and len(inside) + len(outside) <= MAX_NATIVE_COORDS
            and outside_cells == sorted(set(outside_cells), key=lambda p: (p[1], p[0]))
            and set(outside_cells).isdisjoint(planned), 'Invalid in-plan or native dependency coordinates')
    load_seqs, lookup_regions = {}, set()
    work_total = hit_total = outside_loaded = 0
    for dep in (*inside, *outside):
        at = cell(dep['chunk'])
        work, hits = dep['work_entries'], dep['resident_hits']
        require(dep.keys() == {'chunk', 'work_entries', 'resident_hits', 'loaded', 'load_seq'}
                and len(work) == len(hits) == len(KINDS)
                and all(number(n, 0, MAX_WORK_ENTRIES) for n in work)
                and all(number(n, 0, MAX_RESIDENT_HITS) for n in hits)
                and sum(work) > 0 and hits[3] == 0 and type(dep['loaded']) is bool,
                f'Invalid native provider budget at {at}')
        provide, load, callback = (a + b for a, b in zip(work[:3], hits[:3]))
        require(provide <= load <= callback and (at not in planned or (work[0] > 0 and dep['loaded'])),
                f'Missing native provider wrapper or direct work at {at}')
        work_total += sum(work)
        hit_total += sum(hits)
        if dep['loaded']:
            require(work[2] > 0, f'Loaded chunk without charged load path at {at}')
            load_seqs[at] = sequence(dep['load_seq'])
            outside_loaded += at not in planned
        else:
            require(not any(hits) and number(dep['load_seq'], 0, 0), f'Resident hit without a retained fresh load at {at}')
        if work[2] or work[3]:
            x, z = at
            lookup_regions.add(f'DIM-1/region/r.{x >> 5}.{z >> 5}.mca')
    require(number(work_total, len(requests), MAX_WORK_ENTRIES) and number(hit_total, 0, MAX_RESIDENT_HITS)
            and number(data['native_requests'], work_total + hit_total, work_total + hit_total)
            and len(load_seqs) == data['loaded_chunks'], 'Native budget totals or loaded coverage do not reconcile')
    expected = dict(work_entries=work_total, resident_hits=hit_total, coordinates=len(inside) + len(outside),
                    started_direct_requests=len(requests))
    require(budget == expected and all(type(n) is int for n in budget.values()), 'Witness native budget disagrees with coordinate ledger')
    return load_seqs, sorted(lookup_regions), outside_loaded


def validate_capture(protocol, run_id, witness, plan_bytes, row_bytes, rb_class_sha):
    protocol_sha = protocol_pin(protocol['world_seed'])
    identity(witness, PREFIX + 'witness-v1', run_id, protocol_sha)
    require(type(witness['world_seed']) is int and witness['world_seed'] == protocol['world_seed'], 'Wrong census world seed')
    require(witness.get('rb_jar_entry_sha256') == rb_class_sha, 'Wrong native RB JAR entry SHA')
    trace_input = witness.get('rb_trace_input_sha256')
    require(isinstance(trace_input, str) and SHA.fullmatch(trace_input), 'Missing or invalid RB transform input SHA')
    status = witness['status']
    if status == 'UNAVAILABLE':
        require(witness['reason'] in UNAVAILABLE and row_bytes is None and 'rows_sha256' not in witness,
                'Unavailable is never a census row set')
        if plan_bytes is not None:
            targets, _, _ = validate_plan(protocol, run_id, witness, plan_bytes)
            if witness['reason'] == 'short_frame':
                validate_settings(protocol, witness)
                require(not targets and 'last_direct_request' not in witness, 'Short frame must not have generated chunks')
        else:
            require(witness['reason'] == 'preloaded_or_requested' and 'plan_sha256' not in witness,
                    'Unexpected missing plan after beginning native population')
        return status, None
    require(status == 'OBSERVED' and 'reason' not in witness and 'error' not in witness, 'No complete observed census')
    require(plan_bytes is not None and row_bytes is not None, 'Missing plan or census rows')
    validate_settings(protocol, witness)
    targets, requests, palette = validate_plan(protocol, run_id, witness, plan_bytes)
    require(sha(row_bytes) == witness['rows_sha256'], 'Census rows byte SHA mismatch')
    data = json.loads(row_bytes)
    identity(data, PREFIX + 'rows-v1', run_id, protocol_sha)
    require(data['plan_sha256'] == witness['plan_sha256'] and len(targets) == protocol['nests']['draw_count']
            and cell(witness['last_direct_request']) == requests[-1] and data['provider_entry_order'] == KINDS,
            'Wrong native request window/plan binding')
    require(number(data['loaded_request_chunks'], len(requests), len(requests))
            and number(data['direct_requests'], len(requests), len(requests))
            and number(data['loaded_chunks'], len(requests), MAX_NATIVE_COORDS), 'Incomplete/invalid native request union')
    stable = witness['before_read']
    require(stable == witness['after_read'] == witness['shutdown'] and stable.keys() == COUNTERS
            and stable['provider_entries'] == data['native_requests'] and stable['chunk_load_events'] == data['loaded_chunks']
            and number(stable['disk_load_events'], 0, 0) and number(stable['population_events'], len(targets), data['loaded_chunks']),
            'Unstable native ledger or disk load during census/shutdown')
    counters = witness['after_census_worlds']
    require(counters.keys() == WORLD_COUNTERS and counters['nether_loaded'] == data['loaded_chunks']
            and all(number(v, 0, 0) for key, v in counters.items() if key != 'nether_loaded'), 'Unexpected Overworld load, player or tick')

    seq_max, used_seqs = data['last_event_seq'], set()
    require(number(seq_max, len(targets) * 5, MAX_NATIVE_COORDS * 9), 'Invalid last native event sequence')

    def sequence(value):
        require(number(value, 1, seq_max) and value not in used_seqs, f'Invalid/duplicate native event index {value}')
        used_seqs.add(value)
        return value

    budget = witness['provider_budget']
    load_seqs, lookup_regions, outside_loaded = validate_provider_ledger(data, budget, requests, sequence)

    by_ffd, by_legacy, species = Counter(), Counter(), Counter()
    examined = n_occupied = n_transient = 0
    require([cell(row['chunk']) for row in data['rows']] == targets, 'One complete census row per selected landing chunk required')
    lo, hi = protocol['nests']['census_y_half_open']
    for row, (cx, cz) in zip(data['rows'], targets):
        require(row['terrain_populated'] is True and row['was_ticked'] is False
                and row['examined_positions'] == (hi - lo) * 256, 'Census row is incomplete or ticked')
        load_seq = load_seqs[cx, cz]
        require(number(row['load_seq'], load_seq, load_seq), 'Target fresh load disagrees with native provider ledger')
        events = [load_seq, *(sequence(row[key]) for key in ('ffd_pre_seq', 'ffd_post_seq', 'rb_enter_seq', 'rb_return_seq'))]
        require(events == sorted(events), 'Wrong FFD first-population and Forge RB return order')
        examined += row['examined_positions']
        seen = set()
        for retained, placements in ((True, row['nests']), (False, row['transient_placements'])):
            order = []
            for nest in placements:
                at = nest['pos']
                require(len(at) == 3 and all(type(v) is int for v in at), 'Invalid natural nest XYZ')
                x, y, z = at
                ffd = nest['ffd_biome']
                require((x >> 4, z >> 4) == (cx, cz) and 10 <= y < 245 and tuple(at) not in seen
                        and ffd in palette and nest['biome'] == palette[ffd]
                        and re.fullmatch(r'resourcefulbees:nest/[a-z0-9_]+/1', nest['block']) is not None
                        and nest['attribution'] == 'traced_natural' and nest['facing'] in ('north', 'east', 'south', 'west'),
                        f'Unattributable nest at {at}')
                placement_seq = sequence(nest['placement_seq'])
                require(events[-2] < placement_seq < events[-1], f'Placement outside its native generator call at {at}')
                seen.add(tuple(at))
                order.append((y, z, x) if retained else placement_seq)
                require(1 <= len(nest['occupants']) <= protocol['world']['natural_nest_occupant_cap'], f'Invalid occupant count at {at}')
                for bee in nest['occupants']:
                    require(re.fullmatch(r'resourcefulbees:[a-z0-9_]+', bee['species']) is not None and number(bee['hive_time'], 1)
                            and number(bee['ticks_in_hive'], 0, bee['hive_time'] - 1)
                            and number(bee['min_occupation_ticks'], 2 * bee['hive_time'], 2 * bee['hive_time']),
                            f'Invalid initial native resident at {at}')
                    if retained:
                        species[bee['species']] += 1
                if retained:
                    by_ffd[ffd] += 1
                    by_legacy[nest['biome']] += 1
                    n_occupied += len(nest['occupants'])
                else:
                    n_transient += 1
            require(order == sorted(order), 'Noncanonical landing position/trace order')
    return status, {'denominator': len(targets), 'nests_nether_wastes': by_ffd[FFD_WASTES], 'nests_all_landings': by_ffd.total(),
                    'nests_by_ffd_biome': dict(by_ffd), 'nests_by_legacy_biome': dict(by_legacy),
                    'initial_occupants': n_occupied, 'initial_occupants_by_species': dict(species), 'transient_placements': n_transient,
                    'examined_positions': examined, 'frame_chunks': witness['frame_chunks'], 'direct_requests': len(requests),
                    'native_entries': data['native_requests'], 'native_work_entries': budget['work_entries'],
                    'native_resident_hits': budget['resident_hits'], 'native_lookup_regions': lookup_regions,
                    'outside_plan_coordinates': len(data['native_outside_plan']), 'outside_plan_loaded_chunks': outside_loaded}


def observed_sample(witness, plan_bytes, row_bytes):
    """Project the same raw bytes that passed validate_capture into the shared census shape."""
    require(witness['status'] == 'OBSERVED', 'Only an observed Forge census can produce a sample')
    plan = json.loads(plan_bytes)
    chunks = []
    for row in json.loads(row_bytes)['rows']:
        nests = [dict(pos=nest['pos'], biome=nest['biome'], ffd_biome=nest['ffd_biome'].split(':', 1)[1],
                      material=nest['block'], occupants=[bee['species'] for bee in nest['occupants']])
                 for nest in row['nests']]
        chunks.append(dict(chunk=row['chunk'], nests=nests))
    world = 'forge-nether-' + witness['run_id']
    data = dict(source='native_population_census', frame=plan['scout']['frame'], draw_seed=plan['draw_seed'],
                draw_count=plan['draw_count'], chunks=chunks)
    return dict(id=world, evidence='native_open_world', kind='nests', dimension='nether', habitat='nether_wastes',
                status='observed', world=world, plan_sha256=witness['plan_sha256'], generator='ffd_modern_nether',
                controls=DISTRIBUTION['CONTROLS'].copy(), data=data)


def manifest(sample, world_seed, inputs, receipt_sha):
    require(sample is not None and sample['status'] == 'observed', 'Only an observed Forge census can produce a manifest')
    result = dict(schema=DISTRIBUTION['SCHEMA'], platform=PLATFORM, world_seed=world_seed, protocol_sha256=protocol_pin(world_seed),
                  artifacts={key: inputs[key] for key in ('rb', 'forge', 'ffd', 'vanilla_server')},
                  samples=[sample | {'receipt_sha256': receipt_sha}])
    DISTRIBUTION['parse_manifest'](result, PLATFORM)
    return result
