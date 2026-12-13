"""Independent contracts for the stationary base ticks and the controlled native move."""
import math
import re

SCHEMA = 'rb-r75-honey-fall-distance/v1'
AIRBORNE_SCHEMA = 'rb-r75-honey-fall-distance/v2'
WORLD = 'rb112-r75-honey-fall'
FORGE = '1.12.2-14.23.5.2859'
FFD_VERSION, FFD_FILE = '1.7.1', 9983436
INITIAL, ROUNDS = 18.0, 4
HEADER = dict(schema=SCHEMA, status='MEASURED', world=WORLD, dimension=0, forge=FORGE,
              ffd_version=FFD_VERSION, ffd_file=FFD_FILE, path='native-world-tick-stationary',
              entity='minecraft:pig', fall_events=0)
AIR, STONE = 'minecraft:air', 'minecraft:stone'
RAINBOW = 'resourcefulbees:rainbow_honey_fluid_block'
LANES = {'air': AIR, 'honey': 'resourcefulbees:honey_fluid_block', 'rainbow': RAINBOW,
         'water': 'minecraft:water', 'lava': 'minecraft:lava', 'shallow': RAINBOW}
SAMPLE_FIELDS = {'distance', 'ground', 'native_water', 'native_lava', 'block', 'level', 'above', 'below', 'box', 'motion'}
MOVE_LANES = {'dry_air': (AIR, 0), 'honey_source': (LANES['honey'], 0), 'rainbow_shallow': (RAINBOW, 1)}
MOVE_PATH = 'native-entity-move-airborne'
MOVE_INITIAL, MOVE_FROM, MOVE_DY = 4.0, 1.5, -0.75


def require(condition, message):
    if not condition:
        raise ValueError(message)


def exact_object(value, keys, context):
    require(type(value) is dict and set(value) == set(keys), f'{context}: missing or unexpected fields')


def number(value, lo, hi):
    return type(value) in (int, float) and lo <= value <= hi


def vector(value, size, lo, hi):
    return type(value) is list and len(value) == size and all(number(v, lo, hi) for v in value)


def check_sample(data, lane, phase, age):
    msg = f'tick {age}: {lane}/{phase}'
    exact_object(data, SAMPLE_FIELDS, msg)
    shallow = lane == 'shallow'
    require(data['block'] == LANES[lane] and type(data['level']) is int and data['level'] == int(shallow)
            and data['above'] == AIR and data['below'] == STONE, f'{msg}: wrong native block or fluid level')
    require(data['ground'] is False and vector(data['motion'], 3, 0, 0), f'{msg}: motion/landing confounded the base tick')
    require(type(data['native_water']) is bool and data['native_lava'] is (lane == 'lava'), f'{msg}: wrong native fluid branch')
    # Honey's deep legacy swim flag is observational only. The shallow lane must miss
    # the native water scan even after the first tick, not just start with a false flag.
    if lane in ('air', 'lava', 'shallow') or age == 1 and phase == 'before':
        require(data['native_water'] is False, f'{msg}: unexpected legacy water flag')
    elif lane == 'water':
        require(data['native_water'] is True, f'{msg}: vanilla water flag not set')
    feet = 0.75 if shallow else 0.125
    expected_box = (0.05, feet, 0.05, 0.95, feet + 0.9, 0.95)
    box = data['box']
    require(vector(box, 6, 0, 2) and all(math.isclose(a, b, rel_tol=0, abs_tol=2e-7)
                                        for a, b in zip(box, expected_box)), f'{msg}: wrong pig contact geometry')
    if shallow:
        # The one exposed level-1 RB fluid cell fills 7/9; the legacy query insets by
        # 0.4 (+0.001). Thus the body is wet without the water scan visiting that cell.
        require(0 < (7 / 9) - box[1] < 0.03 and box[1] + 0.4 + 0.001 >= 1,
                f'{msg}: not positive shallow contact outside the legacy water scan')
    require(number(data['distance'], 0, INITIAL), f'{msg}: invalid cumulative fall distance')


def check_airborne_sample(data, name, phase, feet):
    msg = f'airborne {name}/{phase}'
    exact_object(data, SAMPLE_FIELDS | {'age', 'collided', 'no_clip', 'above2'}, msg)
    block, level = MOVE_LANES[name]
    require(data['block'] == block and type(data['level']) is int and data['level'] == level
            and data['above'] == AIR and data['above2'] == AIR and data['below'] == STONE,
            f'{msg}: wrong movement chamber or fluid level')
    require(type(data['age']) is int and data['age'] == 0 and data['ground'] is False and data['collided'] is False
            and data['no_clip'] is False and vector(data['motion'], 3, 0, 0),
            f'{msg}: expected a fresh pig and an unobstructed airborne move, without a base tick')
    require(data['native_water'] is False and data['native_lava'] is False,
            f'{msg}: native water or lava could have changed the prior fall distance')
    box = data['box']
    expected_box = (0.05, feet, 0.05, 0.95, feet + 0.9, 0.95)
    require(vector(box, 6, 0, 3) and all(math.isclose(a, b, rel_tol=0, abs_tol=2e-7)
                                        for a, b in zip(box, expected_box)), f'{msg}: wrong resolved pig box')
    if block != AIR:
        # Liquid data and observed bbox, not the production predicate, establish contact.
        surface = (8 - level) / 9
        if phase == 'before':
            require(box[1] >= 1, f'{msg}: pig did not start above the honey cell')
        else:
            require(box[1] + 0.001 < surface and box[1] + 0.401 >= 1,
                    f'{msg}: not positive honey contact outside the legacy water scan')
    require(number(data['distance'], 0, INITIAL), f'{msg}: invalid cumulative fall distance')


def check_airborne(data, last_tick, last_lanes):
    exact_object(data, {'path', 'mover', 'tick', 'requested_dy', 'fall_events', 'lanes'}, 'airborne witness')
    require(data['path'] == MOVE_PATH and data['mover'] == 'SELF', 'Wrong airborne movement path')
    require(type(data['tick']) is int and data['tick'] == last_tick,
            'Airborne witness must be in the same server END tick as the last stationary round')
    require(type(data['fall_events']) is int and data['fall_events'] == 0,
            'Unexpected LivingFallEvent in the airborne witness')
    require(number(data['requested_dy'], MOVE_DY, MOVE_DY), 'Wrong requested airborne displacement')
    lanes = data['lanes']
    exact_object(lanes, MOVE_LANES, 'airborne lanes')
    ids = {row['entity_id'] for row in last_lanes.values()}
    x, y, z = last_lanes['air']['cell']
    for i, name in enumerate(MOVE_LANES):
        row = lanes[name]
        exact_object(row, {'entity_id', 'cell', 'resolved_dy', 'before', 'after'}, f'airborne {name}')
        eid, cell = row['entity_id'], row['cell']
        require(type(eid) is int and 0 < eid < 2**31 and eid not in ids,
                f'airborne {name}: missing a distinct fresh native entity')
        ids.add(eid)
        require(type(cell) is list and all(type(c) is int for c in cell) and cell == [x + 4 * i, y, z + 8],
                f'airborne {name}: wrong separated same-chunk chamber')
        before, after = row['before'], row['after']
        check_airborne_sample(before, name, 'before', MOVE_FROM)
        check_airborne_sample(after, name, 'after', MOVE_FROM + MOVE_DY)
        resolved = row['resolved_dy']
        require(number(resolved, MOVE_DY, MOVE_DY) and resolved == after['box'][1] - before['box'][1],
                f'airborne {name}: did not observe the requested descending displacement after collision resolution')
        start, end = before['distance'], after['distance']
        require(start == MOVE_INITIAL, f'airborne {name}: wrong seeded previous distance')
        expected = start - resolved if name == 'dry_air' else start
        require(end == expected, f'airborne {name}: {start} -> {end}, expected {expected}')


def validate_trace(proof, nonce, *, require_airborne=False):
    require(type(nonce) is str and re.fullmatch('[a-f0-9]{32}', nonce), 'Wrong verification nonce')
    if type(proof) is dict and proof.get('status') == 'FAIL':
        raise ValueError('Native probe failed: ' + str(proof.get('error'))[:2000])
    schema = proof.get('schema') if type(proof) is dict else None
    require(schema in (SCHEMA, AIRBORNE_SCHEMA), 'Unknown honey fall trace schema')
    require(not require_airborne or schema == AIRBORNE_SCHEMA, 'Missing the R76 airborne movement witness')
    keys = {*HEADER, 'run', 'rounds'}
    if schema == AIRBORNE_SCHEMA:
        keys.add('airborne')
    exact_object(proof, keys, 'native trace')
    header = {**HEADER, 'schema': schema}
    require(proof['run'] == nonce and all(type(proof[k]) is type(v) and proof[k] == v for k, v in header.items()),
            'Wrong run identity, versions, witness path or unexpected LivingFallEvent')
    rounds = proof['rounds']
    require(type(rounds) is list and len(rounds) == ROUNDS, 'Expected exactly four world-tick rounds')
    previous_tick = None
    previous = {}
    for age, row in enumerate(rounds, 1):
        exact_object(row, {'tick', 'lanes'}, f'tick {age}')
        tick, lanes = row['tick'], row['lanes']
        require(type(tick) is int and 0 < tick < 2**53 and (previous_tick is None or tick == previous_tick + 1),
                f'tick {age}: did not measure consecutive real world ticks')
        exact_object(lanes, LANES, f'tick {age} lanes')
        ids = set()
        for i, lane in enumerate(LANES):
            record = lanes[lane]
            exact_object(record, {'entity_id', 'age', 'cell', 'before', 'after'}, f'tick {age}/{lane}')
            eid, cell = record['entity_id'], record['cell']
            require(type(eid) is int and 0 < eid < 2**31 and eid not in ids
                    and type(record['age']) is int and record['age'] == age, f'tick {age}/{lane}: missing distinct native entity update')
            ids.add(eid)
            require(type(cell) is list and len(cell) == 3 and all(type(c) is int and abs(c) <= 30000000 for c in cell),
                    f'tick {age}/{lane}: invalid loaded-world cell')
            x, y, z = cell
            origin_x, _, origin_z = lanes['air']['cell']
            require(y == 80 and origin_x % 16 == 4 and origin_z % 16 == 5 and x == origin_x + 4 * (i % 3)
                    and z == origin_z + 5 * (i // 3), f'tick {age}/{lane}: wrong separated same-chunk layout')
            before, after = record['before'], record['after']
            check_sample(before, lane, 'before', age)
            check_sample(after, lane, 'after', age)
            require(before['box'] == after['box'], f'tick {age}/{lane}: bbox actually moved')
            start, end = before['distance'], after['distance']
            if lane in previous:
                prev = previous[lane]
                require(eid == prev['entity_id'] and cell == prev['cell'] and before == prev['after'],
                        f'tick {age}/{lane}: broke entity, geometry or fall-distance carryover')
            else:
                require(start == INITIAL, f'{lane}: wrong initial fall distance')
            expected = start if lane == 'air' else start / 2 if lane == 'lava' else 0.0
            require(end == expected, f'tick {age}/{lane}: {start} -> {end}, expected {expected}')
        previous, previous_tick = lanes, tick
    if schema == AIRBORNE_SCHEMA:
        check_airborne(proof['airborne'], previous_tick, previous)
    return proof
