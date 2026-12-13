"""Offline-only: freeze one blind Plains anchor, bind both plans, or validate a raw window."""

import argparse
import json
from pathlib import Path
import re
import runpy
import sys

HERE = Path(__file__).resolve().parent
F = runpy.run_path(str(HERE.parent / 'contract.py'))  # Frozen Forge contract, not a runner.
need, fields, integer = (F[k] for k in ('need', 'fields', 'integer'))
sha, decode, read = (F[k] for k in ('sha', 'decode', 'bounded_read'))
SEED, RADIUS, WARMUP, WINDOW, DISTANCE = (F[k] for k in ('SEED', 'RADIUS', 'WARMUP', 'WINDOW', 'VIEW_DISTANCE'))
PLAINS, BAT = F['PLAINS'], F['BAT']
PROTOCOL_SHA = 'f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6'
PROTOCOL = HERE / 'protocol.json'
TERRAIN = 'rb-open-world-loose-bee-terrain/v1'
PLAN26 = 'rb26-open-world-loose-bee-plan/v1'
PLAN26_V2 = 'rb26-open-world-loose-bee-plan/v2'
WITNESS26 = 'rb26-open-world-loose-bee-witness/v1'
BIND_FORGE = 'rb-forge-open-world-loose-bee-binding/v1'
MAX_SCOUT_BYTES = 1024 * 1024
SCOUT_SOURCE = {'forge': 'forge_native_surface_and_column_biome',
                'reference': 'reference_native_surface_and_zoomed_biome'}
PINS26 = {
    'rb': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
    'olympus': 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e',
    'patched': 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c',
    'neoforge': 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b',
}
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
MODS26 = {'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1', 'olympus': '1.9.5',
          'resourcefullib': '6.0.1', 'geckolib': '5.5.7', 'resourcefulconfig': '6.0.1', 'jade': '26.3.1+neoforge',
          'pipez': '1.2.33+26.3', 'jei': '31.9.0.56', 'mezz_config': '0.6.6', 'rb26_open_world_loose_bee_smoke': '1.0.0'}
STACK26 = [
    'net.neoforged.bus.EventBus.post',
    'net.minecraft.world.level.entity.PersistentEntitySectionManager.addEntity',
    'net.minecraft.world.level.entity.PersistentEntitySectionManager.addNewEntity',
    'net.minecraft.server.level.ServerLevel.addEntity',
    'net.minecraft.server.level.ServerLevel.addFreshEntity',
    'java.util.stream.Streams$StreamBuilderImpl.forEachRemaining',
    'java.util.stream.Streams$ConcatSpliterator.forEachRemaining',
    'java.util.stream.ReferencePipeline$Head.forEach',
    'net.minecraft.world.level.ServerLevelAccessor.addFreshEntityWithPassengers',
    'net.minecraft.world.level.NaturalSpawner.spawnCategoryForPosition',
    'net.minecraft.world.level.NaturalSpawner.spawnCategoryForChunk',
    'net.minecraft.world.level.NaturalSpawner.spawnForChunk',
    'net.minecraft.server.level.ServerChunkCache.tickSpawningChunk',
    'net.minecraft.server.level.ServerChunkCache.tickChunks',
    'net.minecraft.server.level.ServerChunkCache.tickChunks',
    'net.minecraft.server.level.ServerChunkCache.tick',
    'net.minecraft.server.level.ServerLevel.tick',
    'net.minecraft.server.MinecraftServer.tickChildren',
    'net.minecraft.server.MinecraftServer.tickServer',
    'net.minecraft.client.server.IntegratedServer.tickServer',
]

LATTICE = range(-256, 257, 64)
CANDIDATES = tuple(sorted(((x, z) for z in LATTICE for x in LATTICE), key=lambda xz: (xz[0]**2 + xz[1]**2, xz[1], xz[0])))
GRID = (-112, -80, -48, -16, 16, 48, 80, 112)
OFFSETS = tuple((dx, dz) for dz in GRID for dx in GRID if dx * dx + dz * dz <= RADIUS**2)


def check_protocol():
    raw = read(PROTOCOL, 8192)
    need(sha(raw) == PROTOCOL_SHA, 'Wrong shared loose-bee protocol bytes')
    return decode(raw, 8192, 'protocol')


def y_bounds(side):
    return (0, 255) if side == 'forge' else (-64, 319)


def xyz(value, side, label, *, feet=False):
    need(type(value) is list and len(value) == 3, f'{label}: expected XYZ')
    ymin, ymax = y_bounds(side)
    integer(value[0], -F['MAX_XZ'], F['MAX_XZ'], f'{label} x')
    integer(value[1], ymin, ymax - int(feet), f'{label} y')
    integer(value[2], -F['MAX_XZ'], F['MAX_XZ'], f'{label} z')


def terrain_grid(index):
    """Advertise 2D survey requests only; never fill heights, biome or standing evidence."""
    x, z = CANDIDATES[integer(index, 1, len(CANDIDATES), 'candidate index') - 1]
    return dict(status='GRID_COORDINATES_NOT_SURVEYED', protocol_sha256=PROTOCOL_SHA, candidate_index=index,
                center_xz=[x, z], columns_xz=[[x + dx, z + dz] for dx, dz in OFFSETS])


def select_anchor(raw, side):
    """Require the unbroken terrain-only prefix to the first qualifying center, or all 81 rows."""
    need(side in SCOUT_SOURCE, 'Unknown pilot side')
    scout = decode(raw, MAX_SCOUT_BYTES, 'terrain-only scout')
    fields(scout, 'schema side source protocol_sha256 world_seed artifacts candidates'.split(), 'terrain scout')
    need((scout['schema'], scout['side'], scout['source'], scout['protocol_sha256'], scout['world_seed']) ==
         (TERRAIN, side, SCOUT_SOURCE[side], PROTOCOL_SHA, SEED) and type(scout['world_seed']) is int,
         'Wrong blind terrain source, layer, protocol or seed')
    artifacts = scout['artifacts']
    if side == 'forge':
        fields(artifacts, ('rb', 'forge', 'ffd'), 'Forge terrain inputs')
        F['digest'](artifacts['rb'])
        need(artifacts['forge'] == FORGE_SHA and artifacts['ffd'] == F['FFD_SHA'], 'Forge terrain pin mismatch')
    else:
        need(artifacts == PINS26, 'Terrain is not the fixed 26.3 source rebuild')
    rows = scout['candidates']
    need(type(rows) is list and 1 <= len(rows) <= len(CANDIDATES), 'Empty or oversized candidate prefix')
    for index, row in enumerate(rows):
        x, z = CANDIDATES[index]
        fields(row, ('center', 'cells'), 'candidate')
        center = row['center']
        fields(center, ('pos', 'biome', 'standing'), 'terrain center (no target data)')
        xyz(center['pos'], side, 'center feet', feet=True)
        need((center['pos'][0], center['pos'][2]) == (x, z), 'Skipped or reordered blind candidate')
        need(F['resource'](center['biome']) and center['standing'] in ('dry_clear', 'unsafe'), 'Invalid center terrain')
        cells = row['cells']
        need(type(cells) is list and len(cells) == len(OFFSETS) == 52, 'Expected all 52 circular terrain cells')
        focal = 0
        for cell, (dx, dz) in zip(cells, OFFSETS, strict=True):
            fields(cell, ('pos', 'biome'), 'terrain cell (no target data)')
            xyz(cell['pos'], side, 'surface cell')
            need((cell['pos'][0], cell['pos'][2]) == (x + dx, z + dz), 'Missing, duplicated or reordered circular cell')
            need(F['resource'](cell['biome']), 'Invalid surface biome ID')
            focal += cell['biome'] == PLAINS
        if focal >= 39 and center['standing'] == 'dry_clear' and center['biome'] == PLAINS:
            need(index + 1 == len(rows), 'Probe supplied candidates after first qualifying anchor')
            return dict(status='ANCHOR_READY', anchor=center['pos'], survey={'cells': 52, 'focal_cells': focal},
                        candidate_count=index + 1, scout_sha256=sha(raw), artifacts=artifacts)
    need(len(rows) == len(CANDIDATES), 'Incomplete prefix without an anchor is not an exhausted survey')
    return dict(status='UNAVAILABLE', reason='bounded terrain survey found no qualifying anchor',
                candidate_count=len(rows), scout_sha256=sha(raw), artifacts=artifacts)


def _validate_plan26(plan_raw, *, paired):
    plan = decode(plan_raw, F['MAX_PLAN_BYTES'], '26.3 plan')
    keys = 'schema protocol_sha256 scout_sha256 run_id world anchor survey probe_sha256'.split()
    fields(plan, (*keys, *F['_PAIRED_FIELDS']) if paired else keys, '26.3 plan')
    need(plan['schema'] == (PLAN26_V2 if paired else PLAN26) and plan['protocol_sha256'] == PROTOCOL_SHA,
         'Wrong 26.3 plan/protocol')
    F['canonical_uuid'](plan['run_id'])
    # Same world/UUID/hash syntax as Forge, without applying that version's Y range.
    need(type(plan['world']) is str and re.fullmatch('[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}', plan['world']), 'Invalid save ID')
    F['digest'](plan['scout_sha256'])
    F['digest'](plan['probe_sha256'])
    xyz(plan['anchor'], 'reference', 'anchor', feet=True)
    if not paired:
        need(tuple(plan['anchor'][::2]) in CANDIDATES, 'Reference anchor outside blind lattice')
    F['_check_fixed_survey'](plan['survey'])
    return plan


def validate_plan26(plan_raw):
    return _validate_plan26(plan_raw, paired=False)


def check_paired_plan(plan_raw, expected_seed, expected_pair_sha256):
    """Check the v2 plan against caller-supplied pins, not the scout or terrain pair itself."""
    plan = _validate_plan26(plan_raw, paired=True)
    F['_check_paired_pins'](plan, expected_seed, expected_pair_sha256)
    return plan


def encode(value):
    return (json.dumps(value, indent=2, allow_nan=False) + '\n').encode('utf-8')


def make_plan(scout_raw, side, run, world, probe_sha):
    scout = select_anchor(scout_raw, side)
    need(scout['status'] == 'ANCHOR_READY', 'Cannot plan a window without a qualifying anchor')
    plan = dict(run_id=run, world=world, anchor=scout['anchor'], survey=scout['survey'], probe_sha256=probe_sha)
    if side == 'forge':
        plan.update(schema=F['PLAN'], port_sha256=scout['artifacts']['rb'])
        F['check_plan'](encode(plan))
    else:
        plan.update(schema=PLAN26, protocol_sha256=PROTOCOL_SHA, scout_sha256=scout['scout_sha256'])
        validate_plan26(encode(plan))
    return plan


def bound_plan(plan_raw, scout_raw, side):
    scout = select_anchor(scout_raw, side)
    need(scout['status'] == 'ANCHOR_READY', 'No usable blind anchor')
    plan = F['check_plan'](plan_raw) if side == 'forge' else validate_plan26(plan_raw)
    need(plan['anchor'] == scout['anchor'] and plan['survey'] == scout['survey'], 'Plan does not use the first qualifying anchor')
    if side == 'forge':
        need(plan['port_sha256'] == scout['artifacts']['rb'], 'Forge plan/terrain Port pin differs')
    else:
        need(plan['scout_sha256'] == scout['scout_sha256'], 'Reference plan does not bind the exact scout bytes')
    return plan


def forge_binding(plan_raw, scout_raw):
    bound_plan(plan_raw, scout_raw, 'forge')
    return dict(schema=BIND_FORGE, protocol_sha256=PROTOCOL_SHA, scout_sha256=sha(scout_raw), plan_sha256=sha(plan_raw))


def check_bound(plan_raw, scout_raw, side, binding_raw=None):
    if side == 'forge':
        expected = forge_binding(plan_raw, scout_raw)
        need(binding_raw is not None and decode(binding_raw, 8192, 'Forge plan binding') == expected,
             'Forge binding must bind the exact protocol, plan and scout bytes')
        return F['check_plan'](plan_raw)
    need(binding_raw is None, 'Reference plan already includes the protocol and scout hashes')
    return bound_plan(plan_raw, scout_raw, side)


def verify26(plan_raw, witness_raw, plan):
    """Verify a v1 window; the supplied dict cannot substitute for v1 plan bytes."""
    checked = validate_plan26(plan_raw)
    need(plan == checked, 'Supplied 26.3 plan does not match the plan bytes')
    return _verify26(plan_raw, witness_raw, checked, SEED)


def verify_paired(plan_raw, witness_raw, expected_seed, expected_pair_sha256):
    """Check a v2 plan and raw v1 witness; host and terrain provenance remain external."""
    plan = check_paired_plan(plan_raw, expected_seed, expected_pair_sha256)
    return _verify26(plan_raw, witness_raw, plan, int(plan['world_seed']))


def _verify26(plan_raw, witness_raw, plan, seed):
    proof = decode(witness_raw, F['MAX_WITNESS_BYTES'], '26.3 witness')
    fields(proof, 'schema run_id world plan_sha256 protocol_sha256 scout_sha256 runtime status error player start_day_tick warmup_residents ticks joins'.split(),
           '26.3 witness')
    need(proof['schema'] == WITNESS26 and proof['status'] == 'COMPLETE' and proof['error'] is None,
         'Not a completed 26.3 native window')
    need(proof['plan_sha256'] == sha(plan_raw) and all(proof[k] == plan[k] for k in ('run_id', 'world', 'protocol_sha256', 'scout_sha256')),
         'Wrong window, plan, protocol or terrain hash')
    runtime = proof['runtime']
    fixed = dict(baseline='source-rebuild-26.3', seed=seed, dimension='minecraft:overworld', preset='normal', host='integrated',
                 active_mods=MODS26, loaded_sha256={'patched': PINS26['patched'], 'neoforge': PINS26['neoforge'], 'probe': plan['probe_sha256']})
    fields(runtime, (*fixed, 'rb_code_source'), '26.3 runtime')
    need(all(type(runtime[k]) is type(v) and runtime[k] == v for k, v in fixed.items()), 'Wrong pinned mod build or integrated world')
    rb = runtime['rb_code_source']
    need(type(rb) is str and len(rb) <= 1024 and rb.startswith('file:/') and rb.endswith('/classes/java/main/'),
         'RB code source must be the audited exploded directory (host rechecks the actual path)')
    player = proof['player']
    fields(player, ('uuid', 'position', 'view_distance', 'simulation_distance', 'biome'), '26.3 player')
    integer(player['simulation_distance'], DISTANCE, DISTANCE, 'Reference effective simulation distance')
    F['player_identity']({k: v for k, v in player.items() if k != 'simulation_distance'}, plan['anchor'])
    integer(proof['start_day_tick'], 0, 999, 'clear morning arm tick')
    residents = integer(proof['warmup_residents'], 0, (1 << 31) - 1, 'warmup residents')
    start, end = F['tick_window'](proof['ticks'])
    joins = proof['joins']
    need(type(joins) is list and len(joins) <= F['MAX_JOINS'], 'Too many 26.3 native joins')
    last, seen, arrivals = start, {player['uuid']}, []
    bats = unconfirmed_bats = unconfirmed_rb = 0
    ax, _, az = plan['anchor']
    for row in joins:
        fields(row, 'tick uuid pos biome species stack cancelled end'.split(), '26.3 join')
        last = integer(row['tick'], last, end - 1, 'Native join tick outside ordered sample')
        F['canonical_uuid'](row['uuid'])
        need(row['uuid'] not in seen, 'Duplicate native join UUID')
        seen.add(row['uuid'])
        xyz(row['pos'], 'reference', 'join')
        x, _, z = row['pos']
        need((x - ax)**2 + (z - az)**2 <= RADIUS**2, 'Join outside observation footprint')
        species = row['species']
        need(F['resource'](row['biome']) and F['resource'](species) and (species == BAT or species.startswith('resourcefulbees:')),
             'Unexpected join species/biome')
        need(row['stack'] == STACK26, 'Not the direct native 26.3 integrated tick insertion path')
        need(type(row['cancelled']) is bool and row['end'] in ('same_alive', 'missing', 'different', 'not_live'), 'Invalid post-join proof')
        exists = row['end'] == 'same_alive'
        need(not (exists and row['cancelled']), 'Cancelled native join cannot be confirmed')
        if species == BAT:
            bats += int(exists)
            unconfirmed_bats += int(not exists)
        elif exists:
            arrivals.append({k: row[k] for k in ('uuid', 'tick', 'pos', 'biome', 'species')})
        else:
            unconfirmed_rb += 1
    result = dict(run_id=plan['run_id'], world=plan['world'], plan_sha256=sha(plan_raw), witness_sha256=sha(witness_raw), runtime=runtime,
                  confirmed_native_bat_joins=bats, unconfirmed_native_bat_joins=unconfirmed_bats, unconfirmed_native_rb_joins=unconfirmed_rb)
    if not (arrivals or bats):
        return result | dict(status='UNAVAILABLE', reason='no confirmed native RB or bat in the window')
    return result | dict(status='OBSERVED', data=dict(source='natural_spawner_chunk_tick', anchor=plan['anchor'], survey=plan['survey'],
                  warmup_ticks=WARMUP, start_tick=start, end_tick=end, observed_ticks=WINDOW, players=1,
                  native_loop_seen=True, warmup_residents=residents, arrivals=arrivals, unconfirmed_joins=unconfirmed_rb, censuses=[]))


def verify_lane(plan_raw, scout_raw, witness_raw, side, binding_raw=None):
    plan = check_bound(plan_raw, scout_raw, side, binding_raw)
    result = F['verify'](plan_raw, witness_raw) if side == 'forge' else verify26(plan_raw, witness_raw, plan)
    return dict(protocol_sha256=PROTOCOL_SHA, scout_sha256=sha(scout_raw), **result)


def check_pair(forge_plan, forge_scout, binding, ref_plan, ref_scout):
    forge = check_bound(forge_plan, forge_scout, 'forge', binding)
    ref = check_bound(ref_plan, ref_scout, 'reference')
    need(forge['run_id'] != ref['run_id'], 'Give the two fresh saves distinct run IDs')
    return dict(status='PAIR_PLANS_VALID_NOT_OBSERVED', protocol_sha256=PROTOCOL_SHA,
                forge=dict(anchor=forge['anchor'], plan_sha256=sha(forge_plan)),
                reference=dict(anchor=ref['anchor'], plan_sha256=sha(ref_plan)))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='mode', required=True)
    for mode in ('grid', 'anchor', 'plan', 'bind-forge', 'verify', 'check-pair'):
        cmd = sub.add_parser(mode)
        if mode in ('anchor', 'plan', 'verify'):
            cmd.add_argument('--side', choices=tuple(SCOUT_SOURCE), required=True)
        if mode == 'grid':
            cmd.add_argument('--candidate', type=int, required=True)
        elif mode != 'check-pair':
            cmd.add_argument('--scout', type=Path, required=True)
        if mode == 'plan':
            for name in ('run-id', 'world', 'probe-sha256'):
                cmd.add_argument('--' + name, required=True)
        if mode in ('bind-forge', 'verify'):
            cmd.add_argument('--plan', type=Path, required=True)
        if mode == 'verify':
            cmd.add_argument('--binding', type=Path)
            cmd.add_argument('--witness', type=Path, required=True)
        if mode == 'check-pair':
            for name in ('forge-plan', 'forge-scout', 'forge-binding', 'reference-plan', 'reference-scout'):
                cmd.add_argument('--' + name, type=Path, required=True)
    a = parser.parse_args(argv)
    try:
        check_protocol()
        if a.mode == 'grid':
            result = terrain_grid(a.candidate)
        elif a.mode == 'check-pair':
            result = check_pair(read(a.forge_plan, 8192), read(a.forge_scout, MAX_SCOUT_BYTES), read(a.forge_binding, 8192),
                                read(a.reference_plan, 8192), read(a.reference_scout, MAX_SCOUT_BYTES))
        else:
            scout = read(a.scout, MAX_SCOUT_BYTES)
            if a.mode == 'anchor':
                result = select_anchor(scout, a.side)
            elif a.mode == 'plan':
                result = make_plan(scout, a.side, a.run_id, a.world, a.probe_sha256)
            elif a.mode == 'bind-forge':
                result = forge_binding(read(a.plan, 8192), scout)
            else:
                result = verify_lane(read(a.plan, 8192), scout, read(a.witness, F['MAX_WITNESS_BYTES']), a.side,
                                     read(a.binding, 8192) if a.binding else None)
        sys.stdout.buffer.write(encode(result))
        return 0
    except (ValueError, OSError, RecursionError) as error:
        print(f'Loose bee input rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
