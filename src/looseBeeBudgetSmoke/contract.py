"""Controlled fixture inputs and a fail-closed verifier for the live trace (no game dependencies)."""
import re

SEED = 0x4E455354
Y = 72
PROBE_SCOPE = 'controlled_live_forge_ffd_not_26_3_parity'
NETHER_GENERATOR = 'xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether'
FFD_GROUP = 'xy177.farmersfuturedelight.core.FFDGameplayHooks$FFDSpawnGroupData'
WORLD_FILES = ['data/ffd_nether_generation.dat', 'session.lock']
CATEGORY = {'max': 20, 'peaceful': True, 'animal': False,
            'base': 'com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee'}


def lane(id_, budgets=(1, 1, 1), *, dimension=-1, rooms=None, players=None,
         sent=True, ordinary=0, persistent=0, chunk_override=0, rejections=False):
    return dict(id=id_, dimension=dimension,
                species='resourcefulbees:' + ('dungeon_bee' if dimension == 0 else 'gold_bee'),
                rooms=rooms or ([[4, 0]] if dimension == 0 else [[8, 8]]),
                players=players or ([[0, 0]] if dimension == 0 else [[4, 8]]),
                sent=sent, ordinary=ordinary, persistent=persistent, budgets=list(budgets),
                chunk_override=chunk_override, rejections=rejections)


TWO_ROOMS = [[8, 8], [9, 8]]
MATRIX = (
    lane('dungeon-4', (4, 1, 1), dimension=0),
    lane('gold-1'), lane('gold-2', (2, 1, 1)), lane('gold-3', (3, 1, 1)), lane('gold-4', (4, 1, 1)),
    lane('gold-math-draw', (-1, -1, -1)),  # Real Math.random bound; positions and row still controlled.
    lane('gold-rejections', (4, 1, 1), rejections=True),
    lane('gold-chunk-limit-two', (1, 3, 1), chunk_override=2),
    lane('unsent-chunk', sent=False),
    lane('density-19', rooms=TWO_ROOMS, ordinary=19),
    lane('density-20-plus-persistent', rooms=TWO_ROOMS, ordinary=20, persistent=1),
    lane('density-21', rooms=TWO_ROOMS, ordinary=21),
    lane('density-40-overlap', rooms=TWO_ROOMS, players=[[4, 8], [5, 8]], ordinary=40),
    lane('density-40-separated', rooms=[[8, 8], [48, 8]], players=[[4, 8], [44, 8]], ordinary=40),
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def equal(actual, expected, message):
    """JSON booleans/floats cannot masquerade as integer evidence."""
    def same(a, b):
        if type(a) is not type(b):
            return False
        if type(a) is dict:
            return a.keys() == b.keys() and all(same(a[k], b[k]) for k in b)
        if type(a) is list:
            return len(a) == len(b) and all(same(x, y) for x, y in zip(a, b))
        return a == b

    require(same(actual, expected), f'{message}: expected {expected!r}, got {actual!r}')


def integral(value, lo, hi, what):
    require(type(value) is int and lo <= value <= hi, f'{what}: expected integer in [{lo}, {hi}]')
    return value


def counts(ordinary, persistent):
    return dict(bee=ordinary, bee_all=ordinary + persistent, creature=ordinary, creature_all=ordinary + persistent)


def validate_witness(report, run_id):
    validate_lanes(report, run_id, MATRIX, validate_lane)


def validate_lanes(report, run_id, matrix, validate_case):
    require(isinstance(report, dict), 'Missing JVM witness')
    for field, value in dict(status='OBSERVED', run_id=run_id, forge='14.23.5.2859', ffd='1.7.1:9983436',
                             port='resourcefulbees-port.jar', seed=SEED, world_time=0, map_features=False,
                             nether_generator=NETHER_GENERATOR, category=CATEGORY).items():
        equal(report.get(field), value, f'witness {field}')
    require(re.fullmatch(r'[0-9a-f]{64}', report.get('spawner_before_probe_sha256', '')) is not None,
            'Missing SHA-256 of class after FFD and before the diagnostic')
    rows = report['lanes']
    equal([r['id'] for r in rows], [s['id'] for s in matrix], 'Complete ordered scenario matrix')
    for index, (spec, row) in enumerate(zip(matrix, rows)):
        try:
            validate_case(spec, row, index)
        except (ValueError, KeyError, TypeError, IndexError) as exc:
            raise ValueError(f'{spec["id"]}: {exc}') from exc


def validate_lane_inputs(spec, row, index):
    equal(row['dimension'], spec['dimension'], 'Dimension')
    equal(row['player_chunks'], spec['players'], 'Synthetic player centers')
    equal(row['world_rng_seed'], SEED + index, 'World RNG seed')
    ordinary, persistent = spec['ordinary'], spec['persistent']
    if ordinary + persistent:
        x, z = spec['rooms'][0]
        equal(row.get('resident_chunk'), [x, z + 1], 'Residents in a loaded, unwatched pen near the first player')
    else:
        require('resident_chunk' not in row, 'Unexpected seeded residents')
    equal(row['before'], counts(ordinary, persistent), 'Both actual pre-counts, with and without persistence exclusion')
    return ordinary, persistent


def validate_lane(spec, row, index):
    ordinary, persistent = validate_lane_inputs(spec, row, index)
    scan = {'density-40-overlap': 576, 'density-40-separated': 578}.get(spec['id'], 289)
    limit = 20 * scan // 289
    watched = len(spec['rooms']) if spec['sent'] else 0
    equal(row['cap'], dict(before=ordinary, limit=limit, scan_count=scan, eligible=watched), 'Operands of Forge cap branch')
    expected_rooms = spec['rooms'] if watched and ordinary <= limit else []
    actual_rooms, entities, inserted, groups = [], set(), set(), set()
    for chunk in row['chunks']:
        origin, pos = validate_room(spec, chunk)
        actual_rooms.append(pos)
        validate_packs(spec, origin, chunk['packs'], entities, inserted, groups)
    equal(sorted(actual_rooms), sorted(expected_rooms), 'Actual visits (Forge shuffles eligible rooms)')
    validate_counts(row, ordinary, persistent, inserted)


def validate_room(spec, chunk):
    origin = chunk['origin']
    require(len(origin) == 3 and all(type(n) is int for n in origin), 'Malformed room origin')
    x, z = origin[0] >> 4, origin[2] >> 4
    equal(origin, [x * 16 + 3, Y, z * 16 + 4], 'Scripted room origin')
    sample = chunk['ffd_sample']
    require(len(sample) == 3 and all(type(n) is int for n in sample), 'Missing FFD sampler coordinates')
    equal([sample[0] >> 4, sample[2] >> 4], [x, z], 'FFD sampled this actual chunk')
    biome = chunk['biome']
    if spec['dimension'] == 0:
        equal(biome, 'minecraft:plains', 'Dungeon room biome')
    else:
        require(biome in {'farmers_future_delight:' + b for b in
                          ('nether_wastes', 'crimson_forest', 'warped_forest', 'soul_sand_valley', 'basalt_deltas')},
                f'Expected FFD 3D Nether biome, got {biome!r}')
    return origin, [x, z]


def validate_counts(row, ordinary, persistent, inserted):
    added = row['added_rb_ids']
    require(all(type(id_) is int for id_ in added), 'Malformed entity ID in loaded-entity delta')
    equal(sorted(added), sorted(inserted), 'True insertion results agree with loaded-entity delta')
    equal(row['after'], counts(ordinary + len(inserted), persistent), 'Actual post-counts in both categories')
    integral(row['spawner_return_not_births'], 0, 1 << 31, 'Raw Forge return, not used as the insertion count')


def validate_packs(spec, origin, packs, entities, inserted, groups, *, gold_samples=None):
    production = gold_samples is not None
    counter, chunk_cap, visited = 0, spec['chunk_override'] or 4, 0
    for pi, scripted in enumerate(spec['budgets']):
        if counter >= chunk_cap:
            break
        require(pi < len(packs), 'Missing pack before either budget exhaustion or chunk cap')
        pack = packs[pi]
        visited += 1
        field = 'initial_budget' if production else 'math_budget'
        raw = integral(pack[field], 0, 4, 'Raw ceil(world random * 4)' if production else 'Raw ceil(Math.random * 4)')
        budget = scripted if scripted >= 0 else raw
        equal(pack['budget'], budget, 'Actual initial per-pack loop bound' if production else 'Actual per-pack loop bound')
        if budget:
            equal(pack.get('row'), dict(id=spec['species'], weight=8, min=1,
                                        max=1 if spec['dimension'] == 0 else 3), 'Selected real spawn row')
            if production:
                budget = integral(pack['selected_budget'], 1, pack['row']['max'], 'Applied selected-row budget')
        else:
            require('row' not in pack, 'A zero-attempt pack cannot select a row')
            if production:
                require('selected_budget' not in pack, 'A zero-attempt pack cannot sample a selected budget')
        attempts, attempted, token = pack['attempts'], 0, 0
        for ai in range(budget):
            if counter >= chunk_cap:
                break
            require(ai < len(attempts), 'Missing attempt (do not infer attempts from births)')
            attempt = attempts[ai]
            attempted += 1
            equal(attempt['pos'], [origin[0] + 2 * (ai + 1), Y, origin[2] + 2 * pi], 'Scripted candidate position')
            integral(attempt['light'], 0, 7 if spec['dimension'] == 0 else 15, 'Real fixture light')
            entity_id = integral(attempt['entity_id'], 1, (1 << 31) - 1, 'Entity constructed in the loop')
            require(entity_id not in entities, 'Repeated constructed entity ID')
            entities.add(entity_id)
            injection = ai if spec['rejections'] and pi == 0 else -1
            if production and spec['cancel_first_join'] and pi == ai == 0:
                injection = 2
            equal(attempt['check'], 'DENY' if injection == 0 else 'ALLOW', 'Forge CheckSpawn result')
            stages = {'pos', 'light', 'entity_id', 'check'}
            if injection == 0:
                equal(sorted(attempt), sorted(stages), 'DENY must skip FFD, collisions, insertion and chunk counter')
                continue
            equal(attempt['ffd_in'], token, 'FFD previous wrapper (0 is null at every group start)')
            out = integral(attempt['ffd_out'], 1, (1 << 31) - 1, 'FFD returned group wrapper ID')
            if token:
                equal(out, token, 'FFD wrapper reuse within one group, including failed inserts')
            else:
                require(out not in groups, 'Same FFD wrapper leaked across groups/chunks')
                groups.add(out)
            token = out
            equal(attempt['ffd_group_class'], FFD_GROUP, 'Real FFD group wrapper class')
            equal(attempt['post_init_clear'], injection != 1, 'Real post-initializer collision result')
            stages |= {'ffd_in', 'ffd_out', 'ffd_group_class', 'post_init_clear', 'chunk_counter', 'chunk_limit'}
            if injection != 1:
                # Baseline Forge increments at the call site, including a cancelled join.
                if not production or injection != 2:
                    counter += 1
                equal(attempt['inserted'], injection != 2, 'Return value of actual WorldServer.spawnEntity call')
                if injection != 2:
                    inserted.add(entity_id)
                stages.add('inserted')
            equal(sorted(attempt), sorted(stages), 'Exact observed stages')
            equal(attempt['chunk_counter'], counter, 'Cumulative within-chunk counter across groups')
            equal(attempt['chunk_limit'], chunk_cap, 'Effective LivingPackSizeEvent threshold')
        equal(len(attempts), attempted, 'No attempts beyond the bound or after chunk cap')
        if production and spec['dimension'] == -1 and budget > 0 and budget == attempted:
            gold_samples.add(budget)
    equal(len(packs), visited, 'No extra pack after the chunk cap or the three rounds')
