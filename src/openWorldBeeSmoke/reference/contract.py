"""Offline validation and normalization of the fixed 26.3 Plains source evidence."""
from hashlib import sha256
from pathlib import Path
import runpy

HERE = Path(__file__).resolve().parent
D = runpy.run_path(str(HERE.parents[2] / 'tools/world_distribution.py'))
PLATFORM = D['REFERENCE']
INPUT = runpy.run_path(str(HERE.parent / 'protocol_identity.py'))
SEED, PROTOCOL_SHA, protocol_pin, protocol_bytes, seed_for_pin = (INPUT[key] for key in (
    'PILOT_SEED', 'PILOT_SHA256', 'protocol_pin', 'protocol_bytes', 'seed_for_pin'))
DRAW, COUNT = 0x52424652414d45, 128
LOW, HIGH, MIN, HALO = -48, 47, 12, 1
SCOUT_SOURCE = 'native_noise_surface_wg_and_uncached_zoomed_biome_without_chunk_load'
PLAN = 'rb26-open-world/plains-plan-v1'
SOURCE = 'rb26-open-world/plains-source-v1'
ZERO_CLOCK = {'server_tick': 0, 'game_time': 0, 'players': 0}
WORLD = {'preset': 'normal', 'fresh': True, 'difficulty': 'normal', 'structures': True, 'natural_nests': True,
         'natural_nest_occupant_cap': 2, 'optional_dev_bees': True, 'optional_supporter_bees': True}
VERSIONS = {'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1',
            'olympus': '1.9.5', 'jei': '31.9.0.56'}
SOURCE_KEYS = ('schema', 'run_id', 'protocol_sha256', 'world_seed', 'world', 'plan_sha256', 'versions', 'code_sources',
               'effective_world', 'before', 'after', 'status')
CENSUS_KEYS = ('requests', 'new_full_events', 'native_write_trace', 'excluded_structures', 'unattributed')
FEATURE_OR_LATER = {'minecraft:' + name for name in ('features', 'initialize_light', 'light', 'spawn', 'full')}


fields, integer, coords, digest, uuid, rows = (D[name] for name in (
    'fields', 'integer', 'coordinates', 'digest', 'canonical_uuid', 'rows'))


def need(ok, detail):
    if not ok:
        raise ValueError(detail)


def sha(raw):
    return sha256(raw).hexdigest()


def exact(row, expected, where):
    # Python bool equals int, which is not the same evidence type.
    fields(row, expected, where)
    need(all(type(row[k]) is type(v) and row[k] == v for k, v in expected.items()), f'wrong {where}')


def cells(sequence, where):
    return [coords(value, 2, where) for value in rows(sequence, where)]


def plan_draw(plan, run_id, *, world_seed=SEED):
    fields(plan, ('schema', 'run_id', 'protocol_sha256', 'world_seed', 'scout_source', 'plains_masks', 'frame',
                  'draw_seed', 'draw_count', 'selected', 'provider_requests'), 'plan')
    exact({k: v for k, v in plan.items() if k not in ('plains_masks', 'frame', 'selected', 'provider_requests')},
          {'schema': PLAN, 'run_id': run_id, 'protocol_sha256': protocol_pin(world_seed), 'world_seed': world_seed,
           'scout_source': SCOUT_SOURCE, 'draw_seed': DRAW, 'draw_count': COUNT}, 'plan header')
    masks = rows(plan['plains_masks'], 'plains_masks')
    axis = range(LOW, HIGH + 1)
    need(len(masks) == len(axis) ** 2, 'scout is missing columns')
    from_masks = [(x, z) for (x, z), mask in zip(((x, z) for z in axis for x in axis), masks, strict=True)
                  if integer(mask, 'plains mask', 0, 65535).bit_count() >= MIN]
    need(cells(plan['frame'], 'frame') == from_masks, 'candidate frame differs from scout masks/order')
    chosen = D['selected_chunks'](plan['frame'], DRAW, COUNT) if len(from_masks) >= COUNT else []
    need(cells(plan['selected'], 'selected') == chosen, 'selected chunks differ from frozen draw/order')
    halo = sorted({(x+dx, z+dz) for x, z in chosen for dx in range(-HALO, HALO+1) for dz in range(-HALO, HALO+1)},
                  key=lambda p: (p[1], p[0]))
    need(cells(plan['provider_requests'], 'provider_requests') == halo, 'wrong request halo/order')
    return chosen, halo


def validate_census(source, chosen, halo):
    chosen_set, halo_set = set(chosen), set(halo)
    requested = rows(source['requests'], 'requests')
    need(len(requested) == len(halo), 'missing/extra native requests')
    for record, cell in zip(requested, halo, strict=True):
        fields(record, ('chunk', 'requested', 'returned'), 'request')
        target = cell in chosen_set
        need(coords(record['chunk'], 2, 'request chunk') == cell
             and record['requested'] == ('minecraft:full' if target else 'minecraft:features')
             and record['returned'] in ({'minecraft:full'} if target else FEATURE_OR_LATER), 'native request status/order')
    need(cells(source['new_full_events'], 'new_full_events') == chosen, 'missing native new FULL chunk evidence')
    trace = source['native_write_trace']
    fields(trace, ('observer_ran', 'feature_writes', 'structure_writes', 'origins'), 'trace')
    need(trace['observer_ran'] is True, 'native write observer not demonstrated')
    origins, structures, unmatched = set(), set(), set()

    def location(row, writer, where):
        pos = coords(row['pos'], 3, where + '.pos')
        target = (pos[0] // 16, pos[2] // 16)
        need(target in chosen_set and -64 <= pos[1] < 320, f'{where}: outside native target')
        if writer:
            cell = coords(row[writer], 2, where + '.' + writer)
            need(cell in halo_set and max(abs(cell[0]-target[0]), abs(cell[1]-target[1])) <= HALO,
                 f'{where}: no native FEATURES write radius')
        return pos

    for row in rows(trace['origins'], 'feature origins'):
        fields(row, ('pos', 'feature_chunk'), 'feature origin')
        D['unique'](origins, location(row, 'feature_chunk', 'feature origin'), 'trace', 'native position')
    integer(trace['feature_writes'], 'successful native feature writes', len(origins))
    for row in rows(source['excluded_structures'], 'excluded_structures'):
        fields(row, ('pos', 'material', 'writer_chunk'), 'excluded structure')
        D['unique'](structures, location(row, 'writer_chunk', 'excluded structure'), 'trace', 'structure position')
        material_id(row['material'])
    integer(trace['structure_writes'], 'successful template writes', len(structures))
    for row in rows(source['unattributed'], 'unattributed'):
        fields(row, ('pos', 'material'), 'unattributed')
        D['unique'](unmatched, location(row, None, 'unattributed'), 'trace', 'unattributed position')
        material_id(row['material'])
    need(not (origins & structures or origins & unmatched or structures & unmatched), 'conflicting provenance')
    return origins, unmatched


def material_id(value):
    need(isinstance(value, str) and value.startswith('resourcefulbees:') and D['RESOURCE_ID'].fullmatch(value),
         'expected raw RB nest block id as material')


def normalized_sample(raw_plan, source, run_id, log, *, world_seed=SEED):
    """Verify real-receipt invariants; does not authenticate a fabricated JVM or log."""
    uuid(run_id, 'run id')
    need(isinstance(source, dict), 'expected JVM source object')
    need(source['status'] in ('observed', 'unavailable'), 'source did not complete: ' + str(source.get('reason')))
    plan = D['load'](raw_plan)
    chosen, halo = plan_draw(plan, run_id, world_seed=world_seed)
    plan_sha = sha(raw_plan)
    mode = source['status']
    tail = ('chunks',) if mode == 'observed' else ('reason',)
    fields(source, SOURCE_KEYS + (CENSUS_KEYS if chosen else ()) + tail, 'source')
    exact({k: source[k] for k in ('schema', 'run_id', 'world', 'world_seed', 'protocol_sha256', 'plan_sha256')},
          {'schema': SOURCE, 'run_id': run_id, 'world': 'rb26-plains-' + run_id, 'world_seed': world_seed,
           'protocol_sha256': protocol_pin(world_seed), 'plan_sha256': plan_sha}, 'source identity')
    freeze = (f'RB26OPENWORLD PLAN_FROZEN {plan_sha} eligible={len(plan["frame"])} '
              f'targets={len(chosen)} requests={len(halo)}')
    closed = 'RB26OPENWORLD CENSUS_CLOSED ' + mode
    need(log.count(freeze) == log.count(closed) == 1 and log.index(freeze) < log.index(closed), 'log does not corroborate freeze before census')
    exact(source['versions'], VERSIONS, 'loaded mod versions')
    exact(source['effective_world'], WORLD, 'effective world settings')
    exact(source['before'], ZERO_CLOCK, 'before clock')
    exact(source['after'], ZERO_CLOCK, 'after clock')
    fields(source['code_sources'], ('population', 'rb_feature', 'neoforge', 'sidecar'), 'code sources')
    for name, url in source['code_sources'].items():
        D['text'](url, f'code source for {name}')
    sample = {'id': 'rb26-plains-' + run_id, 'evidence': 'native_open_world', 'kind': 'nests',
              'dimension': 'overworld', 'habitat': 'plains', 'status': mode}
    if not chosen:
        need(mode == 'unavailable' and source['reason'] == 'short_frame', 'an undersized frame must not be sampled')
        return sample | {'reason': 'fewer than 128 scout chunks at the pre-frozen Plains threshold'}
    origins, unmatched = validate_census(source, chosen, halo)
    if mode == 'unavailable':
        need(source['reason'] == 'unattributed_tier_one_nest' and unmatched, 'unavailable without unmatched live nest')
        return sample | {'reason': 'at least one extant tier-one nest lacks attributable native or structure provenance'}
    need(not unmatched, 'observed census contains ambiguous nests')
    chunk_rows = rows(source['chunks'], 'chunks')
    need([coords(row['chunk'], 2, 'census chunk') for row in chunk_rows] == chosen, 'missing, extra or reordered census rows')
    counted = set()
    for chunk in chunk_rows:
        for row in rows(chunk['nests'], 'nests'):
            position = coords(row['pos'], 3, 'nest position')
            D['unique'](counted, position, 'census', 'nest position')
            need(len(rows(row['occupants'], 'occupants')) <= WORLD['natural_nest_occupant_cap'], 'occupant cap exceeded')
            material_id(row['material'])
    need(counted == origins, 'census does not exactly match attributed native origins')
    return sample | {'world': source['world'], 'plan_sha256': plan_sha, 'generator': 'normal', 'controls': D['CONTROLS'],
                     'data': {'source': 'native_population_census', 'frame': plan['frame'], 'draw_seed': DRAW,
                              'draw_count': COUNT, 'chunks': chunk_rows}}


def manifest(sample, receipt_sha, artifacts, *, world_seed=SEED):
    digest(receipt_sha, 'source receipt SHA-256')
    if sample['status'] == 'observed':
        sample = sample | {'receipt_sha256': receipt_sha}
    result = {'schema': D['SCHEMA'], 'platform': PLATFORM, 'world_seed': world_seed, 'protocol_sha256': protocol_pin(world_seed),
              'artifacts': artifacts, 'samples': [sample]}
    D['parse_manifest'](result, PLATFORM)
    return result
