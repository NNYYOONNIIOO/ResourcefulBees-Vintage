"""Verify a frozen Forge native loose-bee plan and raw recorder witness, without launching a game."""

import argparse
import hashlib
import json
import math
from pathlib import Path
import re
import sys
from uuid import UUID

PLAN = 'rb-forge-open-world-loose-bee-plan/v1'
PLAN_V2 = 'rb-forge-open-world-loose-bee-plan/v2'
WITNESS = 'rb-forge-open-world-loose-bee-witness/v1'
SEED, WARMUP, WINDOW, RADIUS, VIEW_DISTANCE = 1313166164, 1200, 6000, 128, 10
MAX_XZ, MAX_JOINS = 29999872, 4096
MAX_PLAN_BYTES, MAX_WITNESS_BYTES = 8192, 8 * 1024 * 1024
FORGE = '14.23.5.2859'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PLAINS, BAT = 'minecraft:plains', 'minecraft:bat'
MODS = {'farmers_future_delight', 'resourcefulbees', 'rb_open_world_loose_bee_smoke'}
BUILTINS = {'FML', 'forge', 'mcp', 'minecraft'}
PLAN_FIELDS = 'schema run_id world anchor survey port_sha256 probe_sha256'.split()
_PAIRED_FIELDS = ('world_seed', 'terrain_pair_sha256')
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
RESOURCE = re.compile(r'[a-z0-9_.-]+:[a-z0-9_./-]+')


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


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def integer(value, low, high, label):
    need(type(value) is int and low <= value <= high, f'{label}: integer out of bounds')
    return value


def digest(value):
    need(type(value) is str and re.fullmatch('[0-9a-f]{64}', value), 'Invalid lowercase SHA-256')


def canonical_uuid(value):
    need(type(value) is str and re.fullmatch('[0-9a-f-]{36}', value), 'Invalid UUID')
    try:
        canonical = str(UUID(value))
    except ValueError as failure:
        raise ContractError('Invalid UUID') from failure
    need(canonical == value, 'Invalid UUID')


def block(value, label, *, anchor=False):
    need(type(value) is list and len(value) == 3, f'{label}: expected XYZ block coordinates')
    y_bounds = (0, 255) if anchor else (-(1 << 31), (1 << 31) - 1)
    integer(value[0], -MAX_XZ, MAX_XZ, label)
    integer(value[1], *y_bounds, label)
    integer(value[2], -MAX_XZ, MAX_XZ, label)


def _check_fixed_survey(survey):
    fields(survey, ('cells', 'focal_cells'), 'survey')
    integer(survey['cells'], 52, 52, 'survey cell count')
    integer(survey['focal_cells'], 39, 52, 'survey Plains count')


def _canonical_seed(value, label):
    need(type(value) is str and re.fullmatch(r'(?:0|-?[1-9][0-9]{0,18})', value),
         f'{label}: expected canonical signed 64-bit decimal string')
    integer(int(value), -(1 << 63), (1 << 63) - 1, label)


def _check_paired_pins(plan, expected_seed, expected_pair_sha256):
    _canonical_seed(plan['world_seed'], 'world_seed')
    _canonical_seed(expected_seed, 'expected_seed')
    digest(plan['terrain_pair_sha256'])
    digest(expected_pair_sha256)
    need(plan['world_seed'] == expected_seed, 'Plan world_seed does not match expected_seed')
    need(plan['terrain_pair_sha256'] == expected_pair_sha256,
         'Plan terrain_pair_sha256 does not match expected_pair_sha256')


def _check_plan(raw, *, paired):
    plan = decode(raw, MAX_PLAN_BYTES, 'plan')
    fields(plan, (*PLAN_FIELDS, *_PAIRED_FIELDS) if paired else PLAN_FIELDS, 'plan')
    need(plan['schema'] == (PLAN_V2 if paired else PLAN), 'Wrong frozen normal-Overworld plan schema')
    canonical_uuid(plan['run_id'])
    need(type(plan['world']) is str and re.fullmatch('[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}', plan['world']),
         'Expected a stable save-folder identity')
    block(plan['anchor'], 'anchor', anchor=True)
    for name in ('port_sha256', 'probe_sha256'):
        digest(plan[name])
    if paired:
        _check_fixed_survey(plan['survey'])
    else:
        fields(plan['survey'], ('cells', 'focal_cells'), 'survey')
        cells = integer(plan['survey']['cells'], 1, 65536, 'survey cells')
        focal = integer(plan['survey']['focal_cells'], 1, cells, 'survey focal cells')
        need(4 * focal >= 3 * cells, 'Anchor survey below 75% Plains')
    return plan


def check_plan(raw):
    return _check_plan(raw, paired=False)


def check_paired_plan(plan_raw, expected_seed, expected_pair_sha256):
    """Check the v2 plan against caller-supplied pins, not the terrain pair itself."""
    plan = _check_plan(plan_raw, paired=True)
    _check_paired_pins(plan, expected_seed, expected_pair_sha256)
    return plan


def runtime_identity(row, plan):
    _runtime_identity(row, plan, SEED)


def _runtime_identity(row, plan, seed):
    expected = {'forge': FORGE, 'ffd_sha256': FFD_SHA, 'port_sha256': plan['port_sha256'],
                'probe_sha256': plan['probe_sha256'], 'host': 'integrated', 'seed': seed,
                'dimension': 0, 'preset': 'normal'}
    fields(row, (*expected, 'active_mods'), 'runtime')
    need(all(type(row[k]) is type(v) and row[k] == v for k, v in expected.items()),
         'Unexpected runtime pins, host or world configuration')
    mods = row['active_mods']
    need(type(mods) is list and all(type(m) is str for m in mods)
         and mods == sorted(set(mods)) and MODS <= set(mods) <= MODS | BUILTINS,
         'Unexpected active mods')


def player_identity(row, anchor):
    fields(row, ('uuid', 'position', 'view_distance', 'biome'), 'player')
    canonical_uuid(row['uuid'])
    xyz = row['position']
    need(type(xyz) is list and len(xyz) == 3
         and all(type(n) in (int, float) and -MAX_XZ <= n <= MAX_XZ + 1 for n in xyz)
         and [math.floor(n) for n in xyz] == anchor,
         'Real player position is not in the frozen anchor block')
    need(type(row['view_distance']) is int and row['view_distance'] == VIEW_DISTANCE and row['biome'] == PLAINS,
         'Unexpected effective view distance or anchor biome')


def tick_window(rows):
    need(type(rows) is list and len(rows) == WARMUP + WINDOW, 'Wrong warmup/observation tick count')
    previous = None
    for row in rows:
        need(type(row) is list and len(row) == 2, 'Expected paired world tick START/END')
        start = integer(row[0], 0, (1 << 63) - 2, 'tick START')
        end = integer(row[1], 1, (1 << 63) - 1, 'tick END')
        need(end == start + 1 and (previous is None or start == previous), 'Nonconsecutive world ticks')
        previous = end
    return rows[WARMUP][0], previous


def resource(value):
    return type(value) is str and len(value) <= 256 and RESOURCE.fullmatch(value)


def assess_joins(rows, anchor, player, start, end):
    need(type(rows) is list and len(rows) <= MAX_JOINS, 'Native join limit')
    seen, arrivals, bats, unconfirmed_rb, unconfirmed_bats = {player}, [], 0, 0, 0
    last = start
    for row in rows:
        fields(row, ('tick', 'uuid', 'pos', 'biome', 'species', 'stack', 'cancelled', 'end'), 'join')
        last = integer(row['tick'], last, end - 1, 'join tick outside ordered observation window')
        canonical_uuid(row['uuid'])
        need(row['uuid'] not in seen, 'Duplicate native join UUID')
        seen.add(row['uuid'])
        block(row['pos'], 'join position')
        need(sum((row['pos'][axis] - anchor[axis]) ** 2 for axis in (0, 2)) <= RADIUS ** 2,
             'Native join outside anchor radius')
        species = row['species']
        need(resource(row['biome']) and resource(species) and (species == BAT or species.startswith('resourcefulbees:')),
             'Unexpected ambient species or raw biome ID')
        need(row['stack'] == STACK, 'Not the direct integrated-server native tick spawn path')
        need(type(row['cancelled']) is bool and row['end'] in ('same_alive', 'missing', 'different', 'not_live'),
             'Invalid post-join evidence')
        exists = row['end'] == 'same_alive'
        need(not (exists and row['cancelled']), 'Cancelled native join cannot confirm as inserted')
        if species == BAT:
            bats += int(exists)
            unconfirmed_bats += int(not exists)
        elif exists:
            arrivals.append({k: row[k] for k in ('uuid', 'tick', 'pos', 'biome', 'species')})
        else:
            unconfirmed_rb += 1
    return arrivals, bats, unconfirmed_rb, unconfirmed_bats


def verify(plan_raw, witness_raw):
    """Classify recorder evidence; do not mint a runtime receipt or attest external host controls."""
    return _verify(plan_raw, witness_raw, check_plan(plan_raw), SEED)


def verify_paired(plan_raw, witness_raw, expected_seed, expected_pair_sha256):
    """Check a v2 plan and raw v1 witness; host and terrain provenance remain external."""
    plan = check_paired_plan(plan_raw, expected_seed, expected_pair_sha256)
    return _verify(plan_raw, witness_raw, plan, int(plan['world_seed']))


def _verify(plan_raw, witness_raw, plan, seed):
    proof = decode(witness_raw, MAX_WITNESS_BYTES, 'witness')
    need(type(proof) is dict and proof.get('schema') == WITNESS, 'Wrong native witness schema (R25 is a fixture)')
    need(proof.get('status') == 'COMPLETE', 'Recorder did not complete the fixed window')
    fields(proof, 'schema plan_sha256 run_id world status error runtime player start_day_tick warmup_residents ticks joins'.split(),
           'witness')
    plan_hash = sha(plan_raw)
    need(proof['plan_sha256'] == plan_hash and proof['run_id'] == plan['run_id'] and proof['world'] == plan['world'],
         'Witness does not bind this exact frozen plan/run/save')
    need(proof['error'] is None, 'Completed recorder reported an error')
    _runtime_identity(proof['runtime'], plan, seed)
    anchor = plan['anchor']
    player_identity(proof['player'], anchor)
    integer(proof['start_day_tick'], 0, 999, 'clear morning arm tick')
    residents = integer(proof['warmup_residents'], 0, (1 << 31) - 1, 'warmup residents')
    start, end = tick_window(proof['ticks'])
    arrivals, bats, unconfirmed, unconfirmed_bats = assess_joins(proof['joins'], anchor, proof['player']['uuid'], start, end)
    result = {'run_id': plan['run_id'], 'world': plan['world'], 'plan_sha256': plan_hash,
              'witness_sha256': sha(witness_raw), 'runtime': proof['runtime'], 'confirmed_native_bat_joins': bats,
              'unconfirmed_native_bat_joins': unconfirmed_bats, 'unconfirmed_native_rb_joins': unconfirmed}
    if not (arrivals or bats):
        result.update(status='UNAVAILABLE', reason='no confirmed ambient native join inside the window')
    else:
        result.update(status='OBSERVED', data={
            'source': 'world_entity_spawner_tick', 'anchor': anchor, 'survey': plan['survey'],
            'warmup_ticks': WARMUP, 'start_tick': start, 'end_tick': end, 'observed_ticks': end - start,
            'players': 1, 'native_loop_seen': True, 'warmup_residents': residents,
            'arrivals': arrivals, 'unconfirmed_joins': unconfirmed, 'censuses': [],
        })
    return result


def bounded_read(path, limit):
    with path.open('rb') as stream:
        return stream.read(limit + 1)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    for mode in ('check-plan', 'verify'):
        child = sub.add_parser(mode)
        child.add_argument('--plan', type=Path, required=True)
        if mode == 'verify':
            child.add_argument('--witness', type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        plan_raw = bounded_read(args.plan, MAX_PLAN_BYTES)
        if args.command == 'check-plan':
            plan = check_plan(plan_raw)
            result = {'status': 'PLAN_VALID', 'run_id': plan['run_id'], 'plan_sha256': sha(plan_raw)}
        else:
            result = verify(plan_raw, bounded_read(args.witness, MAX_WITNESS_BYTES))
        print(json.dumps(result, indent=2))
        return 0
    except (ValueError, OSError, RecursionError) as failure:
        print(f'Loose bee recorder contract rejected: {failure}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
