"""Fail-closed offline verifier of the standalone Forge Plains nest census (no game I/O)."""
from hashlib import sha256
from pathlib import Path
import re
import runpy

HERE = Path(__file__).resolve().parent
DISTRIBUTION = runpy.run_path(str(HERE.parents[1] / 'tools/world_distribution.py'))
PLATFORM = DISTRIBUTION['FORGE']
INPUT = runpy.run_path(str(HERE / 'protocol_identity.py'))
WORLD_SEED, PROTOCOL_SHA, protocol_pin, protocol_bytes, seed_for_pin = (INPUT[key] for key in (
    'PILOT_SEED', 'PILOT_SHA256', 'protocol_pin', 'protocol_bytes', 'seed_for_pin'))
PLAN_SCHEMA = 'rb-open-world-forge/plains-plan-v1'
WITNESS_SCHEMA = 'rb-open-world-forge/plains-witness-v1'
RECEIPT_SCHEMA = 'rb-open-world-forge/plains-receipt-v1'
R56_RECEIPT_SCHEMA = 'rb-open-world-forge/plains-receipt-v2'
R56_WITNESS_SCHEMA = 'rb-open-world-forge/plains-witness-v2'
DRAW_SEED = 0x52424652414d45
DRAW_COUNT = 128
LOW, HIGH, MIN_PLAINS, HALO = -48, 47, 12, 1
HEIGHT, MAX_LOADED = 256, 4096
VILLAGE_NEST = 'resourcefulbees:nest/oak/1'
BLOCK = re.compile(r'resourcefulbees:nest/[a-z_]+/1')
SETTINGS = {
    'dimension': 0, 'world_type': 'default', 'generator': 'net.minecraft.world.gen.ChunkGeneratorOverworld',
    'generator_options': '', 'difficulty': 2, 'structures': True, 'modern_villages': True, 'generate_nests': True,
    'nest_occupant_cap': 2, 'dev_bees': True, 'supporter_bees': True, 'height': HEIGHT, 'players': 0,
    'world_tick': 0, 'do_mob_spawning': True,
}
IDENTITY = {'effective_side': 'SERVER', 'forge': '14.23.5.2859', 'ffd': '1.7.1:9983436',
            'ffd_jar': 'farmers-future-delight-9983436.jar', 'rb_jar': 'resourcefulbees-port.jar'}
MODS = {'minecraft', 'mcp', 'FML', 'forge', 'farmers_future_delight', 'resourcefulbees'}
GENERATOR_CLASS = 'worldgen/NaturalBeeNests.class'
TERRAIN_CLASS = 'worldgen/NaturalBeeNests$WorldTerrain.class'
PORT_CLASS_PINS = {  # Historical pilot/R34 placement ABI. Do not replace it with the current release.
    GENERATOR_CLASS: '5d6d03023c8b4196e364b31dff64a1d7eba108f0f269f500ccaa5b896e3dd486',
    TERRAIN_CLASS: '85d49142f490b0bbcdc1bade9fa19ca54e7d45176265743a32d70b4e48c64434',
}
R56_PORT_SHA = '673a1d6c2fe0656be60ad3d157175e7202fca54d2af275512d1018adcca8820b'
R56_CLASS_PINS = {
    GENERATOR_CLASS: '31dd64f7669b54f64ab608324146fee766f44b649035969bd5a4af488a29d93f',
    TERRAIN_CLASS: '1c142db7b3991e6aa03570487f69642db353a0bed4c216f68da02795f168773c',
}
TRACE_FIELDS = ('rb_jar_entry_sha256', 'terrain_jar_entry_sha256', 'terrain_trace_input_sha256')
VILLAGE_TEMPLATE = 'assets/resourcefulbees/structures/village/beekeeper_house_1.nbt'
VILLAGE_TEMPLATE_SHA = '4cedd620b038c755a8a61563c8f8ee34ee7ee95bbdcb3009555168b0a549d34c'
EMPTY_REGION_HEADER = bytes(8192)

fields, rows, integer, coords, digest, uuid, load = (DISTRIBUTION[name] for name in
    ('fields', 'rows', 'integer', 'coordinates', 'digest', 'canonical_uuid', 'load'))


def require(ok, message):
    if not ok:
        raise ValueError(message)


def equal(actual, expected, where):
    require(type(actual) is type(expected) and actual == expected, f'{where}: expected {expected!r}, got {actual!r}')


def sha(raw):
    return sha256(raw).hexdigest()


def release_abi(expected_port_sha):
    require(expected_port_sha in (None, R56_PORT_SHA), 'Unknown frozen Forge R56 release SHA-256')
    return {**(PORT_CLASS_PINS if expected_port_sha is None else R56_CLASS_PINS), VILLAGE_TEMPLATE: VILLAGE_TEMPLATE_SHA}


def validate_release(actual_port_sha, expected_port_sha):
    digest(actual_port_sha, 'release SHA-256')
    if expected_port_sha is None:
        require(actual_port_sha != R56_PORT_SHA, 'R56 requires an explicit --expected-port-sha256; no legacy fallback')
    else:
        equal(actual_port_sha, expected_port_sha, 'R56 release SHA-256')


def provider_order(cell):
    return cell[1], cell[0]


def validate_plan(plan, run_id, protocol_sha):
    uuid(run_id, 'run_id')
    fields(plan, ('schema', 'run_id', 'protocol_sha256', 'world_seed', 'scout_source', 'plains_masks', 'frame',
                  'draw_seed', 'draw_count', 'selected', 'provider_requests'), 'plan')
    for name, expected in {'schema': PLAN_SCHEMA, 'run_id': run_id, 'protocol_sha256': protocol_sha,
                           'world_seed': seed_for_pin(protocol_sha), 'scout_source': 'native_overworld_biome_index_without_chunk_load',
                           'draw_seed': DRAW_SEED, 'draw_count': DRAW_COUNT}.items():
        equal(plan[name], expected, f'plan.{name}')
    masks = rows(plan['plains_masks'], 'plan.plains_masks')
    equal(len(masks), (HIGH - LOW + 1) ** 2, 'survey size')
    eligible = {}
    for i, (x, z) in enumerate((x, z) for z in range(LOW, HIGH + 1) for x in range(LOW, HIGH + 1)):
        mask = integer(masks[i], f'scout mask at {x},{z}', 0, 65535)
        if mask.bit_count() >= MIN_PLAINS:
            eligible[x, z] = mask
    frame = [coords(cell, 2, 'frame cell') for cell in rows(plan['frame'], 'frame')]
    require(frame == list(eligible), 'Frame does not exactly match fixed biome scout and threshold')
    selected = (DISTRIBUTION['selected_chunks'](plan['frame'], DRAW_SEED, DRAW_COUNT)
                if len(eligible) >= DRAW_COUNT else [])
    require([coords(cell, 2, 'selected cell') for cell in rows(plan['selected'], 'selected')] == selected,
            'Selected order/membership differs from the frozen SHA-256 draw; no partial draw allowed')
    requests = sorted({(x + dx, z + dz) for x, z in selected for dx in range(-HALO, HALO + 1)
                       for dz in range(-HALO, HALO + 1)}, key=provider_order)
    require([coords(cell, 2, 'provider request') for cell in rows(plan['provider_requests'], 'requests')] == requests,
            'Native provider requests differ from the fixed minimal halo/order')
    return eligible, selected, requests


def block_pos(value, cell, where):
    x, y, z = coords(value, 3, where)
    require((x // 16, z // 16) == cell and 0 <= y < HEIGHT, f'{where}: outside selected chunk or native height')
    return x, y, z


def block_id(block, where):
    require(isinstance(block, str) and BLOCK.fullmatch(block), f'{where}: expected raw RB tier-one nest ID')
    return block


def validate_census(census, selected, eligible, event_count):
    require(len(census) == len(selected), 'Incomplete target census (empty chunks require explicit rows)')
    normalized = []
    sequence = []
    totals = dict(natural_nests=0, initial_occupants=0, untraced_village_compatible=0, native_placements=0, not_retained=0)
    for cell, raw in zip(selected, census):
        fields(raw, ('chunk', 'terrain_populated', 'was_ticked', 'pre_seq', 'post_seq', 'rb_generate_seq',
                     'plains_mask', 'examined_positions', 'native_placement', 'tier_one_blocks'), f'census {cell}')
        require(coords(raw['chunk'], 2, 'census chunk') == cell, 'Census must exactly follow the ordered draw')
        require(raw['terrain_populated'] is True and raw['was_ticked'] is False,
                f'{cell}: no verified first unticked native population')
        equal(raw['examined_positions'], 256 * HEIGHT, 'complete block scan size')
        equal(raw['plains_mask'], eligible[cell], 'actual/expected Plains mask')
        pre, post, generator = [integer(raw[k], k, 1, event_count) for k in ('pre_seq', 'post_seq', 'rb_generate_seq')]
        require(pre < post < generator, f'{cell}: Pre/Post/RB generation sequence out of order')
        sequence.extend((pre, post, generator))
        placement = raw['native_placement']
        placed_pos = placed_block = None
        if placement is not None:
            fields(placement, ('pos', 'block', 'seq', 'retained'), 'native placement')
            placed_pos = block_pos(placement['pos'], cell, 'placement.pos')
            placed_block = block_id(placement['block'], 'placement.block')
            sequence.append(integer(placement['seq'], 'placement.seq', generator + 1, event_count))
            require(type(placement['retained']) is bool, 'Expected an explicit placement retention decision')
            totals['native_placements'] += 1
            totals['not_retained'] += not placement['retained']
        seen = set()
        nests = []
        for hit in rows(raw['tier_one_blocks'], 'extant tier-one blocks'):
            fields(hit, ('pos', 'biome', 'block', 'facing', 'attribution', 'occupants'), 'tier-one block')
            pos = block_pos(hit['pos'], cell, 'census.pos')
            require(pos not in seen, 'Duplicate final nest position')
            seen.add(pos)
            block = block_id(hit['block'], 'census.block')
            require(isinstance(hit['biome'], str) and DISTRIBUTION['RESOURCE_ID'].fullmatch(hit['biome']), 'Missing raw biome ID')
            require(hit['facing'] in ('north', 'south', 'east', 'west'), 'Expected native horizontal nest facing')
            occupants = rows(hit['occupants'], 'initial occupants')
            if hit['attribution'] == 'untraced_empty_village_template':
                require(block == VILLAGE_NEST and not occupants, 'Untraced nest is not the pinned empty village form')
                totals['untraced_village_compatible'] += 1
                continue
            require(hit['attribution'] == 'traced_natural' and placed_pos == pos and placed_block == block
                    and placement['retained'] is True and 1 <= len(occupants) <= 2,
                    'Extant native nest does not match the passive successful placement/initial cap')
            species = []
            for occupant in occupants:
                fields(occupant, ('species', 'ticks_in_hive', 'min_occupation_ticks'), 'initial occupant')
                species.append(DISTRIBUTION['species_id'](occupant['species'], 'occupant.species'))
                threshold = integer(occupant['min_occupation_ticks'], 'initial threshold', 2, (1 << 31) - 1)
                require(threshold % 2 == 0, 'Tier-one initial occupation threshold must be 2 x species duration')
                integer(occupant['ticks_in_hive'], 'initial elapsed', 0, threshold // 2 - 1)
            nests.append(dict(pos=hit['pos'], biome=hit['biome'], material=block, occupants=species))
            totals['natural_nests'] += 1
            totals['initial_occupants'] += len(species)
        require(len(nests) == (1 if placement and placement['retained'] else 0),
                'Traced survivor missing from the complete block scan or counted more than once')
        normalized.append(dict(chunk=list(cell), nests=nests))
    require(sorted(sequence) == list(range(1, event_count + 1)), 'Missing, duplicate, or unbound native trace events')
    return normalized, totals


def validate_capture(plan, witness, log, *, plan_sha, run_id, protocol_sha=PROTOCOL_SHA, current_release=False):
    eligible, selected, requests = validate_plan(plan, run_id, protocol_sha)
    fields(witness, ('schema', 'run_id', 'protocol_sha256', 'world_seed', 'world', 'jvm', 'settings', 'active_mods',
                     *IDENTITY, 'trace_input_sha256', 'scout_loaded_before', 'scout_loaded_after', 'plan_sha256',
                     'provider_requests_completed', 'trace_event_count', 'loaded_chunks', 'chunks', 'status')
           + (('write_provenance',) if current_release else ()), 'witness')
    status = 'OBSERVED' if selected else 'UNAVAILABLE'
    schema = R56_WITNESS_SCHEMA if current_release else WITNESS_SCHEMA
    for name, expected in {'schema': schema, 'run_id': run_id, 'protocol_sha256': protocol_sha,
                           'world_seed': seed_for_pin(protocol_sha), 'world': 'forge-plains-' + run_id, 'plan_sha256': plan_sha,
                           'scout_loaded_before': 0, 'scout_loaded_after': 0, 'status': status,
                           'provider_requests_completed': len(requests), **IDENTITY}.items():
        equal(witness[name], expected, f'witness.{name}')
    digest(witness['trace_input_sha256'], 'actual post-LaunchWrapper trace class input')
    require(isinstance(witness['jvm'], str) and re.fullmatch(r'[^@]+@[^@]+@[0-9]+', witness['jvm']), 'Missing JVM identity')
    active = rows(witness['active_mods'], 'active mods')
    require(all(isinstance(mod, str) and mod in MODS for mod in active) and active == sorted(set(active))
            and {'resourcefulbees', 'farmers_future_delight'} <= set(active), 'Unexpected active mods')
    fields(witness['settings'], SETTINGS, 'world settings')
    for name, expected in SETTINGS.items():
        equal(witness['settings'][name], expected, f'world settings.{name}')
    loaded = [coords(cell, 2, 'loaded chunk') for cell in rows(witness['loaded_chunks'], 'loaded chunks')]
    require(len(loaded) <= MAX_LOADED and loaded == sorted(set(loaded), key=provider_order) and set(requests) <= set(loaded)
            and (selected or not loaded), 'Missing provider dependencies, unexpected duplicate/cascade, or undercovered scout loaded chunks')
    events = integer(witness['trace_event_count'], 'event count', 3 * len(selected), 4 * len(selected))
    normalized, totals = validate_census(rows(witness['chunks'], 'census'), selected, eligible, events)
    marker = '[open-world bee] '
    expected = []
    if current_release:
        trace = witness['write_provenance']
        fields(trace, TRACE_FIELDS, 'R56 write provenance')
        equal(trace['rb_jar_entry_sha256'], R56_CLASS_PINS[GENERATOR_CLASS], 'loaded R56 generator JAR entry')
        equal(trace['terrain_jar_entry_sha256'], R56_CLASS_PINS[TERRAIN_CLASS], 'loaded R56 terrain JAR entry')
        digest(trace['terrain_trace_input_sha256'], 'actual post-LaunchWrapper terrain class input')
        expected.append(f'RB_TRACE {run_id} input_sha256={witness["trace_input_sha256"]} '
                        f'jar_entry_sha256={trace["rb_jar_entry_sha256"]} '
                        f'terrain_input_sha256={trace["terrain_trace_input_sha256"]} '
                        f'terrain_entry_sha256={trace["terrain_jar_entry_sha256"]}')
    expected.append(f'PLAN_FROZEN {run_id} {plan_sha} frame={len(eligible)} draw={len(selected)} requests={len(requests)} loaded=0')
    if selected:
        expected.append(f'PROVIDER_BEGIN {run_id} {plan_sha}')
    expected.append(f'COMPLETE {run_id} {status}')
    actual = [line.split(marker, 1)[1] for line in log.splitlines() if marker in line]
    require(actual == expected, 'JVM log must bind the freeze before provider calls and the completed witness')
    return status, normalized, dict(frame_chunks=len(eligible), completed_target_chunks=len(selected),
                                    provider_requests=len(requests), loaded_chunks=len(loaded), **totals)


def manifest(plan, witness, normalized, artifacts, receipt_sha):
    seed = seed_for_pin(witness['protocol_sha256'])
    equal(witness['world_seed'], seed, 'manifest witness seed')
    equal(plan['world_seed'], seed, 'manifest plan seed')
    equal(plan['protocol_sha256'], witness['protocol_sha256'], 'manifest protocol pin')
    samples = []
    base = dict(evidence='native_open_world', dimension='overworld', habitat='plains')
    if witness['status'] == 'OBSERVED':
        samples.append(dict(base, kind='nests', id='forge-plains-native-nests', status='observed', world=witness['world'],
                            plan_sha256=witness['plan_sha256'], receipt_sha256=receipt_sha, generator='normal',
                            controls=dict(DISTRIBUTION['CONTROLS']), data=dict(source='native_population_census',
                                frame=plan['frame'], draw_seed=DRAW_SEED, draw_count=DRAW_COUNT, chunks=normalized)))
    else:
        equal(witness['status'], 'UNAVAILABLE', 'undercoverage status')
        samples.append(dict(base, kind='nests', id='forge-plains-native-nests', status='unavailable',
                            reason=f'Fixed biome frame has {len(plan["frame"])} eligible chunks; needs {DRAW_COUNT}. No draw or generation.'))
    samples.append(dict(base, kind='loose_bees', id='forge-plains-live-wild-bees', status='unavailable',
                        reason='Population-only run: no real player, world tick window or ambient spawner exposure.'))
    result = dict(schema=DISTRIBUTION['SCHEMA'], platform=PLATFORM, world_seed=seed,
                  protocol_sha256=witness['protocol_sha256'], artifacts=artifacts, samples=samples)
    DISTRIBUTION['parse_manifest'](result, PLATFORM)
    return result


def valid_empty_region(name, prefix):
    match = re.fullmatch(r'r\.(0|-?[1-9][0-9]*)\.(0|-?[1-9][0-9]*)\.mca', name)
    return bool(match and all(-(1 << 26) <= int(v) < 1 << 26 for v in match.groups())
                and prefix == EMPTY_REGION_HEADER)
