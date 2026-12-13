"""Run or replay the selected R71 systems in the existing stock Forge client slot."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import sys
from uuid import uuid4
from zipfile import ZipFile


BASE = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'r67DataClient/run-release.py'))
STOCK, SLOT, CONTRACT, INPUTS, SCRATCH = (BASE[k] for k in ('STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
EXPECTED, require, read, strict, pin = (BASE[k] for k in ('EXPECTED', 'require', 'read', 'strict_json', 'pinned'))
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': 'rb-r71-systems.jar'}
PACKAGE = 'local/rb112/r71/'
LANES = ('mutation', 'courier', 'centrifuge', 'breeder', 'flow', 'generator', 'hive', 'solidification')
WORLD = 'rb112-r71-systems'
RECEIPT = 'rb-r71-systems-receipt/v1'
SCHEMA = 'rb-r71-systems/v1'
MARKER = '.rb-r71-systems'
LIMIT = 131072


def lane_list(value):
    names = value.split(',')
    if len(names) != len(set(names)) or not all(n in LANES for n in names):
        raise argparse.ArgumentTypeError(f'Use distinct names from {", ".join(LANES)}')
    return [name for name in LANES if name in names]


def pins(port, probe):
    return {'installer': CONTRACT['FORGE_SHA'], 'port': port, 'ffd': STOCK['FFD_SHA256'], 'probe': probe}


def inputs(args, expected):
    paths = {'installer': INPUTS / 'forge-installer.jar', 'port': args.port_jar, 'ffd': BASE['FFD'], 'probe': args.probe_jar}
    paths = {key: path.resolve(strict=True) for key, path in paths.items()}
    for key, path in paths.items():
        pin(path, expected[key])
    with ZipFile(paths['probe']) as probe, ZipFile(paths['port']) as port:
        main = probe.read(PACKAGE + 'R71Probe.class')
        require(main.startswith(bytes.fromhex('cafebabe00000034')) and b'func_71410_x' in main
                and not any(n.startswith(PACKAGE) for n in port.namelist()), 'Expected an isolated Java 8 SRG sidecar')
        require(all(PACKAGE + 'R71' + name.capitalize() + 'Lane.class' in probe.namelist() for name in args.lanes),
                'A requested witness is missing from the sidecar')
    return paths


def verify_values(row, expected, path):
    if type(expected) is dict:
        require(type(row) is dict, f'Missing witness object {path}')
        for key, value in expected.items():
            verify_values(row.get(key), value, f'{path}.{key}')
    else:
        # Compare JSON values without accepting numbers for booleans or rounded doubles for integers.
        require(json.dumps(row, sort_keys=True) == json.dumps(expected, sort_keys=True), f'Wrong observation {path}')


def count_between(n, minimum, maximum):
    return type(n) is int and minimum <= n <= maximum


def verify_evidence(name, row, start, end):
    if name == 'mutation':
        verify_values(row, {'trigger': 'entity_thrown_pollen_block_impact'}, name)
        for case, seed, explicit in (('seeded', '9007199254740993', True), ('unseeded', '0', False)):
            sample = row[case]
            verify_values(sample, {'recipe_id': f'r71_mutation:chest/{case}', 'loot_table': 'minecraft:chests/simple_dungeon',
                                   'loot_table_seed_present': explicit, 'loot_table_seed': seed,
                                   'round_trip_loot_table_seed_present': explicit, 'round_trip_loot_table_seed': seed}, f'{name}.{case}')
            require(count_between(sample['impact_offset'], 1, 120) and count_between(sample['projectile_ticks'], 1, sample['impact_offset']),
                    f'No original pollen impact for {case}')
    elif name == 'courier':
        verify_values(row, {'dispatchMode': 'native_controller_tick', 'transferMode': 'native_ai_overlapping_reach',
                            'courierType': 'resourcefulbees:courier_bee', 'receiverFace': 'WEST', 'receiverSlot': 1, 'holdTicks': 5,
                            'assigned': {'state': 'TRAVELING_TO_SOURCE', 'aiEnabled': False, 'sourceCounts': [5, 24, 24],
                                         'rosterRouteId': row['routeId'], 'beeRouteId': row['routeId']},
                            'receiverClosed': {'probeHasWork': False, 'topProbeHasWork': True, 'receiver': {'count': 64}},
                            'pickup': {'state': 'TRAVELING_TO_DESTINATION', 'aiEnabled': True, 'sourceCounts': [5, 8, 24],
                                       'cargo': {'id': 'minecraft:coal', 'metadata': 1, 'count': 16}},
                            'blocked': {'state': 'BLOCKED', 'receiver': {'count': 64}, 'cargo': row['pickup']['cargo']},
                            'receiverCleared': {'state': 'BLOCKED', 'receiver': {'count': 0}, 'cargo': row['pickup']['cargo']},
                            'delivered': {'state': 'RETURNING', 'receiver': row['pickup']['cargo'], 'cargo': {'count': 0}},
                            'settled': {'offset': 120, 'sourceCounts': [5, 8, 24], 'receiver': row['pickup']['cargo'], 'cargo': {'count': 0}}}, name)
        assigned, closed, pickup, blocked, cleared, delivery = (row[k]['offset'] for k in
            ('assigned', 'receiverClosed', 'pickup', 'blocked', 'receiverCleared', 'delivered'))
        require(all(count_between(t, 1, 120) for t in (assigned, closed, pickup, blocked, cleared, delivery))
                and assigned == closed < pickup <= blocked < cleared < delivery and cleared - blocked == 5,
                'Courier did not pick up and hold while the destination was full')
    elif name == 'centrifuge':
        charcoal = {'count': 2, 'id': 'minecraft:coal', 'metadata': 1, 'display_name': 'Kiln Charcoal'}
        verify_values(row, {'schema': 'r71-centrifuge-lane/v1', 'status': 'PASS', 'setup_world_tick': start, 'evidence_world_tick': end,
                            'ticks_observed': 120, 'attempt_world_ticks': list(range(start + 1, start + 9)),
                            'recipe_declaration': {'id': 'r71:centrifuge/named_charcoal', 'server_bound': True, 'server_display_row': True,
                                                   'display_inputs': [{'count': 1, 'id': 'minecraft:stick', 'metadata': 0}],
                                                   'display_output': charcoal},
                            'cases': {'stick': {'activations_attempted': 8, 'activations_accepted': 8,
                                                'input_consumed': 1, 'output': charcoal},
                                      'paper_rejected': {'activations_attempted': 8, 'activations_accepted': 0,
                                                         'input_consumed': 0, 'output': {'count': 0}}},
                            'unsupported_component': {'mode': 'prepare_only', 'component': 'minecraft:custom_name',
                                                      'form': 'styled_object', 'rejected': True, 'published': False}}, name)

    elif name == 'generator':
        verify_values(row, {'fluid': 'resourcefulbees:honey_fluid_source', 'initial_mb': 25, 'initial_rf': 99875,
                            'endpoint_initial_rf': 100000, 'endpoint_transfer_limit_rf': 150}, name)
        for case, simulate, mb, rf, active, endpoint in (('positive', False, 25, 99900, False, 99975),
                                                         ('negative', True, 20, 100000, True, 100000)):
            verify_values(row[case], {'simulate': simulate, 'activation_notifications': 1, 'pulled_rf': 125, 'accepted_rf': 125,
                                      'after_callback': {'energy_rf': 99875 if simulate else 100000,
                                                         'endpoint_rf': 100000 if simulate else 99875},
                                      'tick_1': {'remaining_mb': mb, 'energy_rf': rf, 'active': active, 'endpoint_rf': endpoint},
                                      'tick_2_disconnected': {'remaining_mb': mb, 'energy_rf': rf, 'active': False},
                                      'tick_3_resumed': {'remaining_mb': mb - 5, 'energy_rf': 100000, 'active': True}}, f'{name}.{case}')
    elif name == 'hive':
        verify_values(row, {'action': 'simulated_player_shears_block_activation', 'harvest_offset': 4,
                            'occupancy_rechecked_at_evidence': True}, name)
        for case, sedated in (('positive', True), ('negative', False)):
            verify_values(row[case], {'blocker_at_five': sedated, 'campfire_distance': 6, 'sedated_before': sedated,
                                      'honey_before': 5, 'honey_after': 0, 'combs_dropped': 4, 'shears_damage': 1,
                                      'occupants_after': int(sedated), 'resident_released': not sedated}, f'{name}.{case}')
        require(row['positive']['resident_uuid'] != row['negative']['resident_uuid'], 'The two hive controls require separate bees')
    elif name == 'solidification':
        pending = {'mb': 375, 'count': 0, 'item': ''}
        product = {'mb': 125, 'count': 2, 'item': 'farmers_future_delight:honey_block'}
        # Stock Gson omits the native JsonNull before the fresh comparison chamber is placed at +3.
        samples = [{'offset': delta, 'world_tick': start + delta, 'live': product if delta >= 4 else pending,
                    'untouched': product if delta >= 4 else pending,
                    **({'fresh': product if delta >= 7 else pending} if delta >= 3 else {})}
                   for delta in (*range(8), 120)]
        verify_values(row, {'recipe': 'rbr71:solidification/live_blockdata', 'fluid': 'resourcefulbees_honey', 'time': 3,
                            'batch_mb': 250, 'start_world_tick': start,
                            'capabilities': {'fill_face': 'up', 'simulate_drain_face': 'north', 'item_handler_down': False},
                            'merge': {'offset': 3, 'command_success_count': 1, 'affected_blocks': 1, 'same_tile': True,
                                      'saved_nbt_unchanged': True, 'fresh_nbt_equal_at_its_position': True}, 'samples': samples}, name)
    elif name == 'flow':
        filled = 'resourcefulbees:honey_bucket'
        verify_values(row, {'interaction_boundary': 'placed_tile_direct_server_activation', 'actor': 'unspawned_probe_player',
                            'tank_setup': 'internal_fill', 'fluid': 'resourcefulbees_honey', 'filled_bucket': filled,
                            'placement': {'blocked': 'FAIL', 'clear': 'SUCCESS', 'roof': 'resourcefulbees:beehouse_top', 'facing': 'south'},
                            'automation': {'offset': 120, 'remaining_mb': 250,
                                           'ports': dict.fromkeys(('down', 'up', 'north', 'south', 'west', 'east', 'unsided'), False)}}, name)
        for case, offset, before, after, handled, held, count, existing in (
            ('creative_first', 1, 2250, 1250, True, 'minecraft:bucket', 2, 0),
            ('creative_repeat', 2, 1250, 250, True, 'minecraft:bucket', 2, 1),
            ('creative_short', 3, 250, 250, False, 'minecraft:bucket', 2, 1),
            ('reject_filled_bucket', 4, 250, 250, False, filled, 1, 1),
        ):
            verify_values(row[case], {'offset': offset, 'handled': handled, 'before_mb': before, 'after_mb': after,
                                      'held_item': held, 'held_count': count, 'main_filled_buckets_before': existing,
                                      'main_filled_buckets_after': 1}, f'{name}.{case}')
    elif name == 'breeder':
        verify_values(row, {'schema': 'rb-r71-breeder-age-lock/v1', 'status': 'PASS', 'start_world_tick': start,
                            'end_world_tick': end, 'checked_world_ticks': 120, 'cycle_ticks': 100, 'slots_per_tile': 29,
                            'changed_slots': [2, 4, 5, 7, 9, 10, 11, 12]}, name)
        verify_values([r['offset'] for r in row['machine_samples']], [0, 1, 99, 100, 101, 120], name + '.machine_samples')
        require(len(row['cases']) == 2 and row['cases'][0]['entity_uuid'] != row['cases'][1]['entity_uuid'],
                'Two native breeder children are required')
        for index, case in enumerate(row['cases']):
            locked = index == 0
            key = 'age_locked' if locked else 'age_unlocked'
            release = -24000 if locked else -24000 + start + 100
            verify_values(case, {'id': key, 'recipe': 'rbr71breeder:' + key, 'row': index, 'output_slot': 11 + index,
                                 'display_species': 'minecraft:pig', 'typed_entity': 'farmers_future_delight:bee',
                                 'expected_locked': locked, 'snapshot_ffd_age_locked': locked, 'released_ffd_age_locked': locked,
                                 'release_age': release, 'final_age': release if locked else release + 20,
                                 'natural_entity_ticks': 20}, f'{name}.{key}')
            ages = case['age_samples']
            require(len(ages) == 21, f'Wrong {key} sample count')
            for i, seen in enumerate(ages):
                verify_values(seen, {'offset': 100 + i, 'world_tick': start + 100 + i,
                                     'age': release if locked else release + i, 'ffd_age_locked': locked}, f'{name}.{key}+{i}')
    else:
        raise ValueError(f'No replay contract for {name}')

def validate_trace(raw, nonce, lanes):
    proof = strict(raw)
    require(re.fullmatch(r'[0-9a-f]{32}', nonce) and proof.get('schema') == SCHEMA and proof.get('run') == nonce,
            'Wrong schema or nonce')
    require(proof.get('status') == 'COMPLETE' and 'error' not in proof, f"Sidecar failed: {proof.get('error')}")
    server = proof['server']
    require(server.get('world') == WORLD and server.get('seed') == 9983436 and server.get('transport') == 'integrated_local_channel'
            and server.get('terrain') == 'prepared_stone_platforms'
            and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', server['player']), 'Wrong integrated world, owner or pad setup')
    start, end, reload_at = (server[k] for k in ('start_tick', 'end_tick', 'native_reload_tick'))
    require(all(type(t) is int for t in (start, end, reload_at)) and start > 0 and end - start == 120 and reload_at == start
            and server.get('vanilla_loot_refreshed') is True, 'Missing native clock or /reload evidence')
    rows = server['lanes']
    require(list(rows) == lanes, f'Wrong witness set: {list(rows)}')
    for name, row in rows.items():
        require(set(row) == {'status', 'evidence'} and row.get('status') == 'PASS' and type(row.get('evidence')) is dict and row['evidence'],
                f"Witness {name} failed at {row.get('offset')}: {row.get('error')}")
        verify_evidence(name, row['evidence'], start, end)
    return server


def valid_save(hashes):
    return ('level.dat' in hashes and any(re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', name) for name in hashes)
            and all(re.fullmatch(r'[0-9a-f]{64}', v) for v in hashes.values()))


def configure(profile, _, receipt):
    with (profile / MARKER).open('xb') as marker:
        marker.write((receipt['run'] + '\n').encode('ascii'))


def run(args):
    require(os.name == 'nt', 'Use the existing Windows private-desktop launcher')
    expected = pins(args.port_sha256, args.probe_sha256)
    paths = inputs(args, expected)
    cache = args.gradle_home.resolve(strict=True)
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH, 'Validation run directory was redirected')
    archive = SLOT['receipt_directory'](scratch, None) / args.receipt_name
    trace = archive.with_name(archive.stem + '-trace.json')
    require(not any(p.exists() or p.is_symlink() for p in (archive, trace)), 'Receipt already exists')
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': RECEIPT, 'run': uuid4().hex, 'status': 'FAIL', 'sha256': expected,
             'lanes': args.lanes, 'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False,
             'inputs_unchanged': False, 'error': None}
    published = False
    try:
        try:
            BASE['launch'](root, cache, expected, paths, proof, staged=STAGED, configure=configure,
                           switches=lambda profile, run: ['-Drb.r71Systems.enabled=true', f'-Drb.r71Systems.run={run}',
                                                          f'-Drb.r71Systems.profile={profile}', f"-Drb.r71Systems.lanes={','.join(args.lanes)}"])
        except EXPECTED as failure:
            proof['error'] = f'{type(failure).__name__}: {failure}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt', 4096)
        proof['child_exit_confirmed'] = CONTRACT['exit_witness'](proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                profile = root / 'client'
                raw = read(profile / 'r71-systems-proof.json', LIMIT)
                CONTRACT['publish'](root, trace, raw)
                proof['trace'] = {'file': trace.name, 'sha256': sha256(raw).hexdigest()}
                require(proof['exit_code'] == 0, f"Client exited {proof['exit_code']}")
                validate_trace(raw, proof['run'], args.lanes)
                proof['save_sha256'] = BASE['saved_world'](profile, WORLD)
                require(valid_save(proof['save_sha256']), 'Missing native world output hashes')
                mods = profile / 'mods'
                require({p.relative_to(mods).as_posix() for p in mods.rglob('*.jar')} == set(STAGED.values()), 'Unexpected staged mod')
                for key, path in paths.items():
                    pin(path, expected[key])
                for key, name in STAGED.items():
                    pin(mods / name, expected[key])
                proof['inputs_unchanged'] = True
                if proof['error'] is None:
                    proof['status'] = 'PASS'
            except EXPECTED as failure:
                proof['error'] = proof['error'] or f'{type(failure).__name__}: {failure}'
        if proof['status'] != 'PASS':
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 25000)
        proof['disposition'] = 'discard_after_receipt' if CONTRACT['may_discard'](proof, True) else 'retain'
        CONTRACT['publish'](root, archive, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if CONTRACT['may_discard'](proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{proof['status']}: {archive}")
    return 0 if proof['status'] == 'PASS' else 1


def replay(args):
    proof = strict(read(args.receipt, LIMIT))
    require(proof.get('schema') == RECEIPT and proof.get('status') == 'PASS' and proof.get('error') is None
            and proof.get('sha256') == pins(args.port_sha256, args.probe_sha256) and proof.get('lanes') == args.lanes
            and type(proof.get('exit_code')) is int and proof['exit_code'] == 0 and CONTRACT['exit_witness'](0, proof['desktop_witness'])
            and proof.get('disposition') == 'discard_after_receipt' and all(proof.get(k) is True for k in
                ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged')) and valid_save(proof['save_sha256']),
            'Not a successful receipt for these exact lanes and pins')
    trace = args.receipt.with_name(args.receipt.stem + '-trace.json')
    raw = read(trace, LIMIT)
    require(proof['trace'] == {'file': trace.name, 'sha256': sha256(raw).hexdigest()}, 'Native trace checksum changed')
    validate_trace(raw, proof['run'], args.lanes)
    print(f'PASS_REPLAY: {args.receipt}')
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    sub = cli.add_subparsers(dest='command', required=True)
    live, verify = (sub.add_parser(name) for name in ('run', 'verify'))
    for cmd in (live, verify):
        cmd.add_argument('--lanes', type=lane_list, required=True)
        cmd.add_argument('--port-sha256', type=CONTRACT['digest'], required=True)
        cmd.add_argument('--probe-sha256', type=CONTRACT['digest'], required=True)
    live.add_argument('--port-jar', type=Path, required=True)
    live.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    live.add_argument('--receipt-name', type=CONTRACT['receipt_name'], required=True)
    verify.add_argument('receipt', type=Path)
    args = cli.parse_args()
    try:
        return run(args) if args.command == 'run' else replay(args)
    except EXPECTED as failure:
        print(f'{type(failure).__name__}: {failure}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
