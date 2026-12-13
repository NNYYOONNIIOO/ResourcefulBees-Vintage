"""Replay only native Nether observations; never supply biomes or promote scout data to a census."""
from hashlib import sha256
import ntpath
from pathlib import Path
import runpy

HERE = Path(__file__).resolve().parent
PROTOCOL = HERE.parents[1] / 'openWorldNetherSmoke/protocol.json'
D = runpy.run_path(str(HERE.parents[2] / 'tools/world_distribution.py'))
PROTOCOL_SHA = '7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922'
READY_SHA = '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'
PATCHED_SHA = 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'
PLAN = 'rb26-nether-wastes/plan-v1'
SOURCE = 'rb26-nether-wastes/source-v1'
LEGACY_POPULATION_PROBE = '57936487df02e93ad53eeb7dca0f00761c1fe7c5b97b5aa9d6a9866cb9ceb402'
SCOUT = 'native_block_xyz_zoom_of_live_nether_uncached_resolver'
SEED, DRAW, COUNT = 0x4e455354, 0x52424652414d45, 128
# Pre-registered with the Forge experiment. These are raw-byte pins, not reserialized JSON.
PROTOCOL_PINS = {
    SEED: PROTOCOL_SHA,
    0: '919b49cf9dcaf2bd50221315651b635e443cef0a484d0b076246f8755f4918bc',
    -7046029254386353131: '7d36a0571953768d3368d611b1151c664c4561f401657622b45dd5f51d55ef8d',
}
SEED_MARKER = b'  "world_seed": 1313166164,'
LOW, HIGH, MIN, HALO = -48, 47, 36, 1
PALETTE = ['minecraft:' + k for k in ('nether_wastes', 'soul_sand_valley', 'crimson_forest', 'warped_forest', 'basalt_deltas')]
VERSIONS = {'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1', 'olympus': '1.9.5',
            'jei': '31.9.0.56', 'rb26_nether_census': '1.0.0'}
WORLD = dict(dimension='minecraft:the_nether', preset='normal', fresh=True, game_mode='survival', difficulty='normal',
             structures=True, bonus_chest=False, do_mob_spawning=True, natural_nests=True, natural_nest_occupant_cap=2,
             optional_dev_bees=True, optional_supporter_bees=True, noise_settings='minecraft:nether',
             biome_source='minecraft:multi_noise/minecraft:nether', same_live_random_state=True, min_y=0, build_height=256,
             logical_height=128, noise_height=128)
CLOCK = ('server_tick', 'game_time', 'overworld_game_time', 'players', 'all_players')
HOLDERS = ('visible', 'updating', 'pending_unloads', 'pending_generation', 'has_tickets')
EVENTS = ('provider_entries', 'holder_entries', 'chunk_load_events', 'disk_load_events', 'nonfresh_full_events', 'duplicate_full_events')
BOOTSTRAP = ('before', 'after_scout', 'after_freeze')
ZERO_FAILURES = {'preloaded_or_requested', 'missed_zero_tick_window'}
INCOMPLETE = {'incomplete_native_request', 'missing_fresh_full'}
CENSUS_UNAVAILABLE = INCOMPLETE | {'nonfresh_or_duplicate_chunk', 'unwitnessed_native_population',
                      'census_read_outside_completed_halo', 'unexpected_initial_occupants', 'new_activity_during_census_read',
                      'unattributed_tier_one_nest'}
FEATURE_OR_LATER = {'minecraft:' + k for k in ('features', 'initialize_light', 'light', 'spawn', 'full')}
fields, integer, coords, rows, digest = (D[key] for key in ('fields', 'integer', 'coordinates', 'rows', 'digest'))


def need(ok, message):
    if not ok:
        raise ValueError(message)


def sha(raw):
    return sha256(raw).hexdigest()


def protocol_pin(world_seed):
    need(type(world_seed) is int and world_seed in PROTOCOL_PINS, 'not a pre-registered Nether world seed')
    return PROTOCOL_PINS[world_seed]


def protocol_bytes(world_seed=SEED):
    pin = protocol_pin(world_seed)
    raw = PROTOCOL.read_bytes()
    need(sha(raw) == PROTOCOL_SHA and raw.count(SEED_MARKER) == 1, 'shared Nether pilot protocol bytes changed')
    derived = raw.replace(SEED_MARKER, f'  "world_seed": {world_seed},'.encode('ascii'), 1)
    need(sha(derived) == pin, 'derived Nether protocol does not match the pre-registered SHA-256')
    return derived


def exact(row, expected, where):
    fields(row, expected, where)
    need(all(type(row[k]) is type(v) and row[k] == v for k, v in expected.items()), f'wrong {where}')


def cells(values, where):
    return [coords(v, 2, where) for v in rows(values, where)]


def z_x(p):
    return p[1], p[0]


def replay_plan(raw, run_id, mode, *, world_seed=SEED):
    plan = D['load'](raw)
    payload = {'rows', 'frame', 'selected', 'provider_requests'}
    header = dict(schema=PLAN, run_id=run_id, world_seed=world_seed, protocol_sha256=protocol_pin(world_seed), mode=mode, scout_source=SCOUT,
                  xyz_queries=(HIGH - LOW + 1) ** 2 * 48, palette=PALETTE, draw_seed=DRAW, draw_count=COUNT)
    exact({k: v for k, v in plan.items() if k not in payload}, header, 'plan header')
    fields(plan, payload | header.keys(), 'plan')
    axis = range(LOW, HIGH + 1)
    observations = rows(plan['rows'], 'scout rows')
    need(len(observations) == len(axis) ** 2, 'incomplete XYZ scout')
    eligible = []
    for (x, z), cell in zip(((x, z) for z in axis for x in axis), observations, strict=True):
        fields(cell, ('chunk', 'layers', 'wastes_masks'), 'scout row')
        need(coords(cell['chunk'], 2, 'scout chunk') == (x, z), 'wrong scout cell/order')
        layers, masks = rows(cell['layers'], 'XYZ layers'), rows(cell['wastes_masks'], 'Wastes masks')
        need(len(layers) == len(masks) == 3, 'expected three XYZ layers')
        wastes = 0
        for layer, recorded in zip(layers, masks, strict=True):
            need(len(rows(layer, 'XYZ layer')) == 16, 'missing XYZ observations')
            mask = sum((integer(value, 'native biome palette value', 0, len(PALETTE) - 1) == 0) << bit
                       for bit, value in enumerate(layer))
            need(integer(recorded, 'Wastes mask', 0, 65535) == mask, 'Wastes mask disagrees with XYZ observations')
            wastes += mask.bit_count()
        if wastes >= MIN:
            eligible.append((x, z))
    need(cells(plan['frame'], 'eligible frame') == eligible, 'frame disagrees with XYZ masks/order')
    chosen = D['selected_chunks'](plan['frame'], DRAW, COUNT) if mode == 'census' and len(eligible) >= COUNT else []
    need(cells(plan['selected'], 'target') == chosen, 'wrong ranked targets or scout unexpectedly drew targets')
    halo = sorted({(x + dx, z + dz) for x, z in chosen for dz in range(-HALO, HALO + 1) for dx in range(-HALO, HALO + 1)}, key=z_x)
    need(cells(plan['provider_requests'], 'request halo') == halo and len(halo) <= COUNT * 9, 'wrong request halo/order')
    return plan, chosen, halo


def snapshot(value, where, *, zero=False, allow_clock=False):
    fields(value, ('clock', 'provider_visible', 'holders', 'events'), where)
    visible = integer(value['provider_visible'], where)
    for sub, keys in (('clock', CLOCK), ('holders', HOLDERS), ('events', EVENTS)):
        fields(value[sub], keys, where + '.' + sub)
        for k, entry in value[sub].items():
            integer(entry, where + '.' + k, high=0 if zero or (sub == 'clock' and not allow_clock) else (1 << 63) - 1)
    need(visible == value['holders']['visible'] and (not zero or visible == 0), where + ': incorrect visible count')


def interrupted_fence(source, phases, reason):
    captured = tuple(phase for phase in phases if phase in source)
    need(bool(captured) and captured == phases[:len(captured)], 'missing rejected fence snapshot')
    for phase in captured[:-1]:
        snapshot(source[phase], phase, zero=phase in BOOTSTRAP)
    last = source[captured[-1]]
    snapshot(last, captured[-1], allow_clock=(reason == 'missed_zero_tick_window'))
    need(any(last['clock'].values()) if reason == 'missed_zero_tick_window' else
         any(last['holders'].values()) or any(last['events'].values()), 'rejected fence lacks measured activity')
    return set(captured)


def validate_requests(source, chosen, halo, complete):
    requests = rows(source['requests'], 'native requests')
    need(len(requests) == len(halo) if complete else len(requests) < len(halo), 'incomplete or additional native requests')
    target_set = set(chosen)
    for record, cell in zip(requests, halo):
        fields(record, ('chunk', 'requested', 'returned'), 'native request')
        target = cell in target_set
        need(coords(record['chunk'], 2, 'request chunk') == cell
             and record['requested'] == ('minecraft:full' if target else 'minecraft:features')
             and record['returned'] in ({'minecraft:full'} if target else FEATURE_OR_LATER), 'wrong requested or returned stage/order')


def check_pos(value, target_set, where):
    p = coords(value, 3, where)
    need((p[0] >> 4, p[2] >> 4) in target_set and 0 <= p[1] < 256, 'not a selected landing position within Nether build height')
    return p


def material_id(value):
    need(isinstance(value, str) and value.startswith('resourcefulbees:') and D['RESOURCE_ID'].fullmatch(value), 'bad raw RB nest block id')


def population_witness(source, chosen, halo, *, legacy):
    need(cells(source['fresh_full_events'], 'fresh FULL events') == chosen, 'missing same-instance native FULL event')
    dependencies = cells(source['native_dependencies'], 'native dependency holder')
    need(dependencies == sorted(set(dependencies), key=z_x) and not (set(halo) & set(dependencies)), 'wrong native dependency audit')
    counts = source['before_read']['events']
    need(counts['chunk_load_events'] >= len(chosen), 'missing measured native FULL events')
    failures = []
    if counts['provider_entries'] < len(halo):
        failures.append('provider_entries')
    if legacy:
        # The original sidecar archived no successful-region-write check. Replay only what it measured.
        if counts['holder_entries'] < len(halo) + len(dependencies):
            failures.append('halo_holders')
        return dependencies, failures
    witness = source['population_witness']
    fields(witness, ('covered_halo_holders', 'missing_halo_holders', 'region_write_observed', 'native_nest_feature'), 'population witness')
    missing = cells(witness['missing_halo_holders'], 'missing halo holder')
    missing_set = set(missing)
    covered = integer(witness['covered_halo_holders'], 'covered halo holders', high=len(halo))
    need(missing == [p for p in halo if p in missing_set] and covered == len(halo) - len(missing)
         and counts['holder_entries'] >= covered + len(dependencies), 'inconsistent halo holder witness')
    if missing:
        failures.append('halo_holders')
    region_write = witness['region_write_observed']
    need(type(region_write) is bool, 'invalid region-write witness')
    if not region_write:
        failures.append('region_write')
    feature = witness['native_nest_feature']
    fields(feature, ('placed_registered', 'configured_id', 'biome_bindings'), 'native nest feature')
    fields(feature['biome_bindings'], PALETTE, 'native nest biome bindings')
    registered, configured = feature['placed_registered'], feature['configured_id']
    bindings = feature['biome_bindings'].values()
    need(type(registered) is bool and isinstance(configured, str) and (not configured or D['RESOURCE_ID'].fullmatch(configured))
         and all(type(value) is bool for value in bindings) and (registered or (not configured and not any(bindings))),
         'inconsistent native nest feature registration')
    return dependencies, failures


def validate_population(source, chosen, halo, dependencies, unattributed=False):
    target_set = set(chosen)
    writer_cells = set(halo) | set(dependencies)
    before, after = source['before_read'], source['after_read']
    snapshot(after, 'after census read')
    counts = before['events']
    need(before == after and counts['provider_entries'] >= len(halo) and counts['holder_entries'] >= len(halo) + len(dependencies)
         and counts['chunk_load_events'] >= COUNT and not any(counts[k] for k in ('disk_load_events', 'nonfresh_full_events', 'duplicate_full_events')),
         'unexpected activity, disk source, or missing native census witness')
    trace = source['native_write_trace']
    fields(trace, ('observer_ran', 'feature_writes', 'structure_writes', 'origins'), 'native trace')
    need(trace['observer_ran'] is True, 'native write observer did not run')
    origins = set()
    for row in rows(trace['origins'], 'native origins'):
        fields(row, ('pos', 'feature_chunk'), 'native origin')
        p = check_pos(row['pos'], target_set, 'native origin')
        need(coords(row['feature_chunk'], 2, 'feature writer chunk') in writer_cells, 'unwitnessed feature writer chunk')
        D['unique'](origins, p, 'native origins', 'landing')
    excluded = set()
    for row in rows(source['excluded_structures'], 'excluded structure nests'):
        fields(row, ('pos', 'material', 'writer_chunk'), 'excluded structure nest')
        p = check_pos(row['pos'], target_set, 'excluded structure nest')
        material_id(row['material'])
        need(coords(row['writer_chunk'], 2, 'structure writer chunk') in writer_cells, 'unwitnessed structure writer chunk')
        D['unique'](excluded, p, 'excluded structures', 'landing')
    unknown = set()
    for row in rows(source['unattributed'], 'unattributed nest rows'):
        fields(row, ('pos', 'material'), 'unattributed nest')
        material_id(row['material'])
        D['unique'](unknown, check_pos(row['pos'], target_set, 'unattributed nest'), 'unattributed', 'landing')
    need(integer(trace['feature_writes'], 'feature writes') >= len(origins)
         and integer(trace['structure_writes'], 'structure writes') >= len(excluded)
         and not ((origins & excluded) or (unknown & (origins | excluded))) and bool(unknown) == unattributed,
         'missing or ambiguous native provenance')
    if unattributed:
        return
    groups = rows(source['chunks'], 'census rows')
    need([coords(group['chunk'], 2, 'landing chunk') for group in groups] == chosen, 'missing, extra or reordered target rows')
    counted = set()
    for cell, group in zip(chosen, groups, strict=True):
        fields(group, ('chunk', 'nests'), 'census row')
        for row in rows(group['nests'], 'nests'):
            fields(row, ('pos', 'biome', 'material', 'occupants'), 'observed nest')
            p = check_pos(row['pos'], {cell}, 'observed nest')
            D['unique'](counted, p, 'census', 'landing position')
            need(row['biome'] in PALETTE, 'missing native Nether landing biome')
            material_id(row['material'])
            occupants = rows(row['occupants'], 'initial occupants')
            need(len(occupants) <= 2, 'initial occupant cap exceeded')
            for bee in occupants:
                D['species_id'](bee, 'initial occupant')
    need(counted == origins, 'final rows differ from native attributed landings')


def witness_markers(log):
    prefixes = ('RB26NETHER PLAN_FROZEN ', 'RB26NETHER NATIVE_REQUESTS_BEGIN ', 'RB26NETHER CLOSED ')
    return [line for line in log.splitlines() if line.startswith(prefixes)]


def runtime_result(raw_plan, source, run_id, mode, log, sources, *, world_seed=SEED, legacy_population=False):
    D['canonical_uuid'](run_id, 'run id')
    need(mode in ('scout', 'census'), 'unknown probe mode')
    identity = dict(schema=SOURCE, mode=mode, run_id=run_id, protocol_sha256=protocol_pin(world_seed),
                    world_seed=world_seed, world='rb26-nether-' + run_id)
    exact({k: source[k] for k in identity}, identity, 'JVM evidence identity')
    status = source['status']
    need(status != 'failed', 'native observer failed: ' + str(source.get('reason')))
    need(status in ({'scouted', 'unavailable'} if mode == 'scout' else {'observed', 'unavailable'}), 'wrong mode/closing status')
    exact(source['versions'], VERSIONS, 'loaded versions')
    exact(source['effective_world'], WORLD, 'live effective world settings')
    fields(source['code_sources'], sources, 'code sources')
    need(all(ntpath.isabs(path) and ntpath.normcase(ntpath.normpath(path)) == ntpath.normcase(ntpath.normpath(sources[k]))
             for k, path in source['code_sources'].items()), 'wrong live audited code source')
    markers = witness_markers(log)
    closed = f'RB26NETHER CLOSED {run_id} {mode} {status}'
    reason = source.get('reason')
    base = identity.keys() | {'status', 'versions', 'effective_world', 'code_sources'}
    if status == 'unavailable':
        reasons = ZERO_FAILURES | {'short_frame'} | (CENSUS_UNAVAILABLE if mode == 'census' else set())
        need(reason in reasons and 'chunks' not in source, 'unavailable selection has unknown reason or published census rows')
        base.add('reason')
    else:
        need('reason' not in source, 'complete observation has unavailable reason')
    if raw_plan is None:
        need(status == 'unavailable' and reason in ZERO_FAILURES and markers == [closed],
             'missing completed plan or native requests appeared before freeze')
        phases = interrupted_fence(source, BOOTSTRAP[:2], reason)
        fields(source, base | phases, 'unfrozen source')
        return {'status': status, 'reason': reason}, None
    plan, chosen, halo = replay_plan(raw_plan, run_id, mode, world_seed=world_seed)
    plan_sha = sha(raw_plan)
    need(source['plan_sha256'] == plan_sha, 'frozen plan digest mismatch')
    freeze = f'RB26NETHER PLAN_FROZEN {run_id} {plan_sha} eligible={len(plan["frame"])} targets={len(chosen)} requests={len(halo)}'
    begin = f'RB26NETHER NATIVE_REQUESTS_BEGIN {run_id} {plan_sha}'
    need(markers in ([freeze, closed], [freeze, begin, closed]), 'missing or misordered native plan freeze/request/close sentinels')
    base.add('plan_sha256')
    progress = {'status': status, 'frame_chunks': len(plan['frame']), 'xyz_queries': plan['xyz_queries'], 'plan_sha256': plan_sha}
    if status == 'unavailable':
        progress['reason'] = reason
    if markers == [freeze, closed] and reason in ZERO_FAILURES:
        need(interrupted_fence(source, BOOTSTRAP, reason) == set(BOOTSTRAP), 'frozen run lacks final rejected fence snapshot')
        fields(source, base | set(BOOTSTRAP), 'rejected frozen source')
        return progress, None
    base.update(BOOTSTRAP)
    for phase in BOOTSTRAP:
        snapshot(source[phase], phase, zero=True)
    if markers == [freeze, closed]:
        need(not chosen and not halo and ((status == 'scouted' and len(plan['frame']) >= COUNT)
             or (reason == 'short_frame' and len(plan['frame']) < COUNT)), 'no complete scout or allowed short frame')
        fields(source, base, 'scout or short-frame source')
        return progress, None
    need(mode == 'census' and bool(chosen) and reason not in {'short_frame', 'preloaded_or_requested'}, 'native requests outside frozen census window')
    validate_requests(source, chosen, halo, complete=reason not in INCOMPLETE)
    base.add('requests')
    if reason in INCOMPLETE:
        fields(source, base, 'incomplete native request source')
        return progress, None
    population = {'native_dependencies', 'fresh_full_events', 'before_read'}
    if not legacy_population:
        population.add('population_witness')
    provenance = {'after_read', 'native_write_trace', 'excluded_structures', 'unattributed'}
    if reason == 'missed_zero_tick_window':
        phases = interrupted_fence(source, ('before_read', 'after_read'), reason)
        fields(source, base | population | phases, 'interrupted census source')
    elif reason == 'unattributed_tier_one_nest':
        fields(source, base | population | provenance, 'unattributed census source')
    elif reason in CENSUS_UNAVAILABLE:
        extras = {'after_read'} if reason == 'new_activity_during_census_read' else set()
        fields(source, base | population | extras, 'unavailable census source')
        if extras:
            snapshot(source['after_read'], 'after census read')
            need(source['after_read'] != source['before_read'], 'no measured activity during census read')
    else:
        fields(source, base | population | provenance | {'chunks'}, 'observed census source')
    if reason != 'missed_zero_tick_window':
        snapshot(source['before_read'], 'before census read')
    dependencies, failures = population_witness(source, chosen, halo, legacy=legacy_population)
    if reason == 'unwitnessed_native_population':
        need(bool(failures), 'unavailable census lacks a measured population failure')
        if not legacy_population:
            progress['population_failures'] = failures
    elif reason not in {'missed_zero_tick_window', 'nonfresh_or_duplicate_chunk'}:
        need(not failures, 'missing native census witness: ' + ', '.join(failures))
    if status == 'observed' or reason == 'unattributed_tier_one_nest':
        validate_population(source, chosen, halo, dependencies, unattributed=reason == 'unattributed_tier_one_nest')
    if status != 'observed':
        return progress, None
    sample = dict(id=source['world'], evidence='native_open_world', kind='nests', dimension='nether', habitat='nether_wastes',
                  status='observed', world=source['world'], plan_sha256=plan_sha, generator='normal', controls=D['CONTROLS'],
                  data=dict(source='native_population_census', frame=plan['frame'], draw_seed=DRAW, draw_count=COUNT, chunks=source['chunks']))
    return progress, sample

def manifest(sample, receipt_sha, artifacts, *, world_seed=SEED):
    digest(receipt_sha, 'source receipt SHA-256')
    result = dict(schema=D['SCHEMA'], platform=D['REFERENCE'], world_seed=world_seed, protocol_sha256=protocol_pin(world_seed),
                  artifacts=artifacts, samples=[sample | {'receipt_sha256': receipt_sha}])
    D['parse_manifest'](result, D['REFERENCE'])
    return result
