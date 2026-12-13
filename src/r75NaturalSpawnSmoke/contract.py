"""Offline R75 natural-spawn plan and raw-witness checker. Never launches a game."""

import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import sys
from uuid import UUID

PLAN = 'rb-r75-natural-spawn-plan/v1'
WITNESS = 'rb-r75-natural-spawn-witness/v1'
SEED, WARMUP, WINDOW, RADIUS, CENSUS, VIEW_DISTANCE = 1313166164, 1200, 6000, 128, 200, 10
FORGE = '14.23.5.2859'
FFD_VERSION, FFD_CURSE_FILE = '1.7.1', '9983436'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PROTOCOL_SHA = 'f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6'
MAX_XZ, MAX_JOINS, MAX_SAMPLES, MAX_WITNESS_BYTES = 29999872, 4096, WINDOW // CENSUS, 24 * 1024 * 1024
RESOURCE = re.compile(r'[a-z0-9_.-]+:[a-z0-9_./-]+')
UUID_RE = re.compile(r'[0-9a-f-]{36}')
STACK = [
    'net.minecraftforge.fml.common.eventhandler.EventBus.post',
    'net.minecraft.world.World.func_72838_d',
    'net.minecraft.world.WorldServer.func_72838_d',
    'net.minecraft.world.WorldEntitySpawner.func_77192_a',
    'net.minecraft.world.WorldServer.func_72835_b',
    'net.minecraft.server.MinecraftServer.func_71190_q',
    'net.minecraft.server.MinecraftServer.func_71217_p',
    'net.minecraft.server.integrated.IntegratedServer.func_71217_p',
]
BUILTINS = {'FML', 'forge', 'mcp', 'minecraft'}
REQUIRED_MODS = {'farmers_future_delight', 'resourcefulbees', 'rb_r75_natural_spawn_smoke'}
PLAN_FIELDS = {
    'schema', 'protocol_sha256', 'pair_id', 'run_id', 'world', 'seed', 'anchor', 'survey',
    'port_sha256', 'probe_sha256', 'base', 'reference', 'pins', 'window',
}
WITNESS_FIELDS = {
    'schema', 'plan_sha256', 'pair_id', 'run_id', 'world', 'status', 'error', 'runtime',
    'player', 'start_day_tick', 'warmup_residents', 'ticks', 'joins', 'samples',
}


class ContractError(ValueError):
    pass


def need(test, message):
    if not test:
        raise ContractError(message)


def fields(obj, keys, label):
    need(type(obj) is dict and obj.keys() == set(keys), f'{label}: unexpected fields')


def pairs(entries):
    obj = {}
    for key, value in entries:
        need(key not in obj, 'Duplicate JSON key')
        obj[key] = value
    return obj


def bad_constant(_):
    raise ContractError('Nonfinite JSON number')


def decode(raw, limit, label):
    need(isinstance(raw, bytes) and 0 < len(raw) <= limit, f'{label}: byte limit')
    return json.loads(raw.decode('utf-8'), object_pairs_hook=pairs, parse_constant=bad_constant)


def encode(value):
    return (json.dumps(value, indent=2, sort_keys=True, allow_nan=False) + '\n').encode('utf-8')


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def digest(value, label):
    need(type(value) is str and re.fullmatch(r'[0-9a-f]{64}', value), f'{label}: invalid SHA-256')


def integer(value, low, high, label):
    need(type(value) is int and low <= value <= high, f'{label}: integer out of bounds')
    return value


def canonical_uuid(value, label):
    need(type(value) is str and UUID_RE.fullmatch(value), f'{label}: invalid UUID')
    try:
        canonical = str(UUID(value))
    except ValueError as failure:
        raise ContractError(f'{label}: invalid UUID') from failure
    need(canonical == value, f'{label}: UUID is not canonical lowercase')


def resource(value, label, allow_unknown=False):
    need(type(value) is str and ((allow_unknown and value == 'unknown') or RESOURCE.fullmatch(value)),
         f'{label}: invalid resource ID')


def xyz(value, label, *, anchor=False, modern=False, feet=False):
    need(type(value) is list and len(value) == 3, f'{label}: expected XYZ')
    ymin, ymax = (-64, 319) if modern else (0, 255)
    integer(value[0], -MAX_XZ, MAX_XZ, f'{label} x')
    integer(value[1], ymin, ymax - int(feet), f'{label} y')
    integer(value[2], -MAX_XZ, MAX_XZ, f'{label} z')
    if anchor:
        need(not modern, f'{label}: Forge anchor must use Forge height bounds')


def entity_feet(value, label):
    need(type(value) is list and len(value) == 3, f'{label}: expected XYZ')
    need(all(type(n) in (int, float) and -MAX_XZ <= n < MAX_XZ + 1 for n in value),
         f'{label}: expected finite coordinates within world bounds')
    pos = [math.floor(n) for n in value]
    xyz(pos, label)
    return pos


def inside(pos, anchor):
    dx, dz = pos[0] - anchor[0], pos[2] - anchor[2]
    return abs(dx) <= RADIUS and abs(dz) <= RADIUS and dx * dx + dz * dz <= RADIUS * RADIUS


def chunk_intersects(cx, cz, anchor):
    min_x, min_z = cx * 16, cz * 16
    max_x, max_z = min_x + 15, min_z + 15
    dx = min_x - anchor[0] if anchor[0] < min_x else anchor[0] - max_x if anchor[0] > max_x else 0
    dz = min_z - anchor[2] if anchor[2] < min_z else anchor[2] - max_z if anchor[2] > max_z else 0
    return dx * dx + dz * dz <= RADIUS * RADIUS


def check_plan(plan_raw):
    plan = decode(plan_raw, 16384, 'plan')
    fields(plan, PLAN_FIELDS, 'plan')
    need(plan['schema'] == PLAN and plan['protocol_sha256'] == PROTOCOL_SHA, 'Wrong R75/shared protocol')
    canonical_uuid(plan['run_id'], 'run ID')
    need(type(plan['world']) is str and re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}', plan['world']),
         'Invalid fresh-save folder identity')
    integer(plan['seed'], SEED, SEED, 'seed')
    xyz(plan['anchor'], 'Forge anchor', anchor=True, feet=True)
    fields(plan['survey'], ('cells', 'focal_cells'), 'Forge survey')
    integer(plan['survey']['cells'], 52, 52, 'survey cells')
    integer(plan['survey']['focal_cells'], 39, 52, 'survey Plains columns')
    digest(plan['pair_id'], 'pair ID')
    digest(plan['port_sha256'], 'port SHA-256')
    digest(plan['probe_sha256'], 'probe SHA-256')

    fields(plan['base'], ('forge_plan_sha256', 'forge_scout_sha256', 'forge_binding_sha256'), 'base binding')
    for name, value in plan['base'].items():
        digest(value, 'base ' + name)
    fields(plan['reference'], ('run_id', 'world', 'anchor', 'survey', 'plan_sha256', 'scout_sha256', 'probe_sha256'),
           'reference lane')
    ref = plan['reference']
    canonical_uuid(ref['run_id'], 'reference run ID')
    need(ref['run_id'] != plan['run_id'], 'A/B fresh saves require distinct run IDs')
    need(type(ref['world']) is str and re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}', ref['world']),
         'Invalid reference save identity')
    need(ref['world'].casefold() != plan['world'].casefold(), 'A/B require distinct Windows save names')
    xyz(ref['anchor'], '26.3 anchor', modern=True, feet=True)
    fields(ref['survey'], ('cells', 'focal_cells'), '26.3 survey')
    integer(ref['survey']['cells'], 52, 52, '26.3 survey cells')
    integer(ref['survey']['focal_cells'], 39, 52, '26.3 survey Plains columns')
    for name in ('plan_sha256', 'scout_sha256', 'probe_sha256'):
        digest(ref[name], 'reference ' + name)
    fields(plan['pins'], ('forge', 'ffd_version', 'ffd_curse_file', 'ffd_sha256'), 'runtime pins')
    need(plan['pins'] == {'forge': FORGE, 'ffd_version': FFD_VERSION,
                          'ffd_curse_file': FFD_CURSE_FILE, 'ffd_sha256': FFD_SHA}, 'Wrong Forge/FFD pin')
    fields(plan['window'], ('radius', 'warmup_ticks', 'observed_ticks', 'census_period', 'view_distance'), 'window')
    need(plan['window'] == {'radius': RADIUS, 'warmup_ticks': WARMUP, 'observed_ticks': WINDOW,
                            'census_period': CENSUS, 'view_distance': VIEW_DISTANCE}, 'Wrong observation protocol')
    return plan


def runtime_identity(row, plan):
    expected = {
        'forge': FORGE, 'ffd_version': FFD_VERSION, 'ffd_curse_file': FFD_CURSE_FILE,
        'ffd_sha256': FFD_SHA, 'port_sha256': plan['port_sha256'], 'probe_sha256': plan['probe_sha256'],
        'host': 'integrated', 'seed': SEED, 'dimension': 0, 'preset': 'normal',
    }
    fields(row, (*expected, 'active_mods'), 'runtime')
    need(all(type(row[k]) is type(v) and row[k] == v for k, v in expected.items()),
         'Unexpected runtime pins, host or world configuration')
    mods = row['active_mods']
    need(type(mods) is list and all(type(m) is str for m in mods)
         and mods == sorted(set(mods)) and REQUIRED_MODS <= set(mods) <= REQUIRED_MODS | BUILTINS,
         'Unexpected active mods')


def player_identity(row, anchor):
    fields(row, ('uuid', 'position', 'view_distance', 'biome'), 'player')
    canonical_uuid(row['uuid'], 'player UUID')
    need(entity_feet(row['position'], 'player position') == anchor, 'Player is not at the frozen feet block')
    need(type(row['view_distance']) is int and row['view_distance'] == VIEW_DISTANCE and row['biome'] == 'minecraft:plains',
         'Unexpected effective view distance or anchor biome')


def tick_window(rows):
    need(type(rows) is list and len(rows) == WARMUP + WINDOW, 'Wrong warmup/observation tick count')
    previous = None
    for row in rows:
        need(type(row) is list and len(row) == 2, 'Expected START/END world tick pair')
        start = integer(row[0], 0, (1 << 63) - 2, 'tick START')
        end = integer(row[1], 1, (1 << 63) - 1, 'tick END')
        need(end == start + 1 and (previous is None or start == previous), 'Nonconsecutive world tick trace')
        previous = end
    return rows[WARMUP][0], previous


def verify_joins(rows, anchor, player_uuid, start, end):
    need(type(rows) is list and len(rows) <= MAX_JOINS, 'Native join limit')
    seen, confirmed_bees, confirmed_bats, unconfirmed_bees, unconfirmed_bats = {player_uuid}, [], 0, 0, 0
    last = start
    for row in rows:
        fields(row, ('tick', 'uuid', 'pos', 'biome', 'species', 'stack', 'cancelled', 'end'), 'native join')
        last = integer(row['tick'], last, end - 1, 'Join outside ordered observation window')
        canonical_uuid(row['uuid'], 'join UUID')
        need(row['uuid'] not in seen, 'Duplicate native join UUID')
        seen.add(row['uuid'])
        xyz(row['pos'], 'join position')
        need(inside(row['pos'], anchor), 'Native join outside horizontal radius')
        resource(row['biome'], 'join biome')
        resource(row['species'], 'join species')
        need(row['species'] == 'minecraft:bat' or row['species'].startswith('resourcefulbees:'),
             'Join is outside RB bee / vanilla bat observation set')
        need(row['stack'] == STACK, 'Join did not use the exact native world entity spawner tick path')
        need(type(row['cancelled']) is bool and row['end'] in ('same_alive', 'missing', 'different', 'not_live'),
             'Invalid post-tick join evidence')
        exists = row['end'] == 'same_alive'
        need(not (exists and row['cancelled']), 'Cancelled join cannot be counted as live')
        if row['species'] == 'minecraft:bat':
            confirmed_bats += int(exists)
            unconfirmed_bats += int(not exists)
        elif exists:
            confirmed_bees.append({key: row[key] for key in ('uuid', 'tick', 'pos', 'biome', 'species')})
        else:
            unconfirmed_bees += 1
    return confirmed_bees, confirmed_bats, unconfirmed_bees, unconfirmed_bats


def verify_samples(rows, anchor, ticks):
    need(type(rows) is list and len(rows) == MAX_SAMPLES, 'Wrong fixed census sample count')
    all_chunks, seen_bees, seen_nests = set(), set(), set()
    live_sightings = nest_sightings = occupied_nest_sightings = occupant_sightings = chunk_sightings = 0
    for index, row in enumerate(rows, 1):
        observed_tick = index * CENSUS
        fields(row, ('observed_tick', 'world_time', 'day_time', 'raining', 'thundering', 'chunks', 'bees', 'nests'), 'census')
        integer(row['observed_tick'], observed_tick, observed_tick, 'census observation tick')
        expected_end = ticks[WARMUP + observed_tick - 1][1]
        integer(row['world_time'], expected_end, expected_end, 'census world time')
        integer(row['day_time'], 0, 23999, 'day time')
        need(type(row['raining']) is bool and type(row['thundering']) is bool, 'Invalid census weather')

        chunks = row['chunks']
        need(type(chunks) is list and 1 <= len(chunks) <= 1024, 'Census must describe bounded loaded chunk coverage')
        chunk_set = set()
        previous = None
        for chunk in chunks:
            need(type(chunk) is list and len(chunk) == 2, 'Expected chunk X/Z pair')
            cx = integer(chunk[0], -MAX_XZ // 16, MAX_XZ // 16, 'chunk x')
            cz = integer(chunk[1], -MAX_XZ // 16, MAX_XZ // 16, 'chunk z')
            pair = (cx, cz)
            need(pair not in chunk_set and (previous is None or previous < pair), 'Duplicate or unordered loaded chunks')
            need(chunk_intersects(cx, cz, anchor), 'Loaded chunk outside observed footprint')
            chunk_set.add(pair)
            previous = pair
        all_chunks.update(chunk_set)
        chunk_sightings += len(chunk_set)

        bees = row['bees']
        need(type(bees) is list and len(bees) <= 4096, 'Live bee census limit')
        bee_ids = set()
        for bee in bees:
            fields(bee, ('uuid', 'species', 'pos'), 'live bee')
            canonical_uuid(bee['uuid'], 'live bee UUID')
            need(bee['uuid'] not in bee_ids, 'Duplicate live bee in one census')
            bee_ids.add(bee['uuid'])
            resource(bee['species'], 'live bee species')
            need(bee['species'].startswith('resourcefulbees:'), 'Live bee outside custom bee census')
            feet = entity_feet(bee['pos'], 'live bee position')
            need(inside(feet, anchor) and (feet[0] >> 4, feet[2] >> 4) in chunk_set,
                 'Live bee not inside a listed loaded chunk')
            seen_bees.add(bee['uuid'])
        live_sightings += len(bees)

        nests = row['nests']
        need(type(nests) is list and len(nests) <= 2048, 'Nest census limit')
        nest_positions = set()
        for nest in nests:
            fields(nest, ('pos', 'block', 'occupants'), 'nest')
            xyz(nest['pos'], 'nest position')
            pos = nest['pos']
            key = tuple(pos)
            need(key not in nest_positions, 'Duplicate nest position in census')
            nest_positions.add(key)
            need(inside(pos, anchor) and (pos[0] >> 4, pos[2] >> 4) in chunk_set,
                 'Nest not inside a listed loaded chunk')
            resource(nest['block'], 'nest block', allow_unknown=True)
            occupants = nest['occupants']
            need(type(occupants) is list and len(occupants) <= 64, 'Nest occupant limit')
            for occupant in occupants:
                fields(occupant, ('species', 'ticks_in_hive', 'min_occupation_ticks'), 'nest occupant')
                resource(occupant['species'], 'occupant species', allow_unknown=True)
                integer(occupant['ticks_in_hive'], 0, (1 << 31) - 1, 'ticks in hive')
                integer(occupant['min_occupation_ticks'], 0, (1 << 31) - 1, 'minimum occupation')
            if occupants:
                occupied_nest_sightings += 1
            occupant_sightings += len(occupants)
            seen_nests.add(key)
        nest_sightings += len(nests)
    return {
        'sample_count': len(rows), 'loaded_chunk_sample_count': chunk_sightings,
        'loaded_chunk_union_count': len(all_chunks), 'live_bee_sightings': live_sightings,
        'distinct_live_bee_uuids': len(seen_bees), 'nest_sightings': nest_sightings,
        'distinct_nest_positions': len(seen_nests), 'occupied_nest_sightings': occupied_nest_sightings,
        'stored_occupant_sightings': occupant_sightings,
    }


def verify(plan_raw, witness_raw):
    """Replay archived bytes as evidence only; never attest natural-spawn acceptance."""
    plan = check_plan(plan_raw)
    proof = decode(witness_raw, MAX_WITNESS_BYTES, 'witness')
    fields(proof, WITNESS_FIELDS, 'witness')
    need(proof['schema'] == WITNESS and proof['status'] == 'COMPLETE', 'Recorder did not complete the fixed window')
    need(proof['error'] is None, 'Recorder completed with an error')
    need(proof['plan_sha256'] == sha(plan_raw) and proof['pair_id'] == plan['pair_id']
         and proof['run_id'] == plan['run_id'] and proof['world'] == plan['world'],
         'Witness does not bind these exact plan/pair/save bytes')
    runtime_identity(proof['runtime'], plan)
    player_identity(proof['player'], plan['anchor'])
    integer(proof['start_day_tick'], 0, 999, 'clear morning arm tick')
    integer(proof['warmup_residents'], 0, (1 << 31) - 1, 'warmup resident census')
    ticks = proof['ticks']
    start, end = tick_window(ticks)
    arrivals, bats, unconfirmed_bees, unconfirmed_bats = verify_joins(
        proof['joins'], plan['anchor'], proof['player']['uuid'], start, end)
    counts = verify_samples(proof['samples'], plan['anchor'], ticks)
    return {
        'status': 'REPLAYED_EVIDENCE_ONLY',
        'interpretation': 'OBSERVED_COUNTS_ONLY_NO_NATURAL_GENERATION_ACCEPTANCE',
        'run_id': plan['run_id'], 'world': plan['world'], 'pair_id': plan['pair_id'],
        'plan_sha256': sha(plan_raw), 'witness_sha256': sha(witness_raw),
        'forge': FORGE, 'ffd_version': FFD_VERSION, 'ffd_curse_file': FFD_CURSE_FILE,
        'seed': SEED, 'anchor': plan['anchor'], 'radius_blocks': RADIUS,
        'warmup_ticks': WARMUP, 'warmup_residents': proof['warmup_residents'], 'observed_ticks': end - start,
        'start_tick': start, 'end_tick': end,
        'confirmed_direct_native_bee_insertions': arrivals,
        'confirmed_direct_native_bee_insertion_count': len(arrivals),
        'unconfirmed_direct_native_bee_joins': unconfirmed_bees,
        'confirmed_native_bat_joins': bats, 'unconfirmed_native_bat_joins': unconfirmed_bats,
        'counts': counts,
    }


def bounded_read(path, limit):
    with Path(path).open('rb') as stream:
        return stream.read(limit + 1)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    check = sub.add_parser('check-plan')
    check.add_argument('--plan', type=Path, required=True)
    for mode in ('verify', 'cold-replay'):
        child = sub.add_parser(mode)
        child.add_argument('--plan', type=Path, required=True)
        child.add_argument('--witness', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        plan_raw = bounded_read(args.plan, 16384)
        if args.command == 'check-plan':
            plan = check_plan(plan_raw)
            result = {'status': 'PLAN_VALID_NOT_OBSERVED', 'run_id': plan['run_id'],
                      'pair_id': plan['pair_id'], 'plan_sha256': sha(plan_raw)}
        else:
            result = verify(plan_raw, bounded_read(args.witness, MAX_WITNESS_BYTES))
        sys.stdout.buffer.write(encode(result))
        return 0
    except (ValueError, OSError, RecursionError) as failure:
        print(f'R75 offline contract rejected: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
