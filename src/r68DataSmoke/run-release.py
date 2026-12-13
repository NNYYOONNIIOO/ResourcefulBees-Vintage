"""Verify R68 and selected R69 systems with one Forge client, world and SRG release."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile


BASE = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'r67DataClient/run-release.py'))
STOCK, SLOT, CONTRACT, INPUTS, SCRATCH = (BASE[key] for key in ('STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
EXPECTED, require, read, strict, pin = (BASE[key] for key in ('EXPECTED', 'require', 'read', 'strict_json', 'pinned'))
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': STOCK['FFD_FILE'], 'probe': 'rb-r68-data.jar'}
WORLD = 'rb112-r68-data'
RECEIPT = 'rb-r68-data-receipt/v2'
ANVIL_RECEIPT = 'rb-r70-anvil-receipt/v1'
ANVIL_PHASE = 'rb-r70-anvil-reader/v1'
ANVIL_REQUEST = 'r70-anvil-expected.json'
ANVIL_REPLY = 'r70-anvil-reader.json'
GOLD_VIEW = {'id': 'resourcefulbees:flowhive/honey', 'normal_honey': True, 'amount': 431, 'batch': 'gold',
             'serial': 9007199254740993, 'serial_is_long': True}
PROBE = 'local/rb112/r68data/R68DataProbe.class'
SYSTEM_CLASSES = {'centrifuge': 'Centrifuge', 'generator': 'Generator', 'courier': 'Courier', 'trait': 'Trait',
                  'mutation': 'Mutation', 'beekeeper': 'Beekeeper', 'flow_hive': 'FlowHive', 'worldgen': 'Worldgen'}
SYSTEMS = SYSTEM_CLASSES.keys()
BEE_FIXTURES = {'lower': 'glow', 'ordinal': 2, 'control': 'GLOW', 'none': None}
PICKUPS = (('empty_wax', 'resourcefulbees:wax', 0, False), ('override_wax', 'resourcefulbees:wax', 0, False),
           ('ordinary_coal', 'minecraft:coal', 0, False), ('shadow_namespace_stick', 'minecraft:stick', 0, False),
           ('charcoal', 'minecraft:coal', 1, True))


def hashes(port, probe):
    return {'installer': CONTRACT['FORGE_SHA'], 'port': port, 'ffd': STOCK['FFD_SHA256'], 'probe': probe}


def inputs(args):
    cache = args.gradle_home.resolve(strict=True)
    pins = hashes(args.port_sha256, args.probe_sha256)
    paths = {key: p.resolve(strict=True) for key, p in
             {'installer': INPUTS / 'forge-installer.jar', 'port': args.port_jar, 'ffd': BASE['FFD'], 'probe': args.probe_jar}.items()}
    for key, p in paths.items():
        pin(p, pins[key])
    with ZipFile(paths['probe']) as jar, ZipFile(paths['port']) as port:
        main = jar.read(PROBE)
        require(main.startswith(bytes.fromhex('cafebabe00000034')) and b'func_71410_x' in main
                and b'func_186719_a' in main and PROBE not in port.namelist(), 'Expected isolated Java 8 SRG R68 sidecar')
        if args.systems:
            require(all(f'local/rb112/r68data/r69/R69{name}Lane.class' in jar.namelist() for name in SYSTEM_CLASSES.values()),
                    'Missing unified R69 sidecar cases')
        if args.anvil:
            require(any(n == 'local/rb112/r68data/r70/R70ColdRead.class' for n in jar.namelist()), 'Missing native cold reader')
    return cache, pins, paths


def author(value):
    layer = {'color': '#FF45B3', 'texture': 'custom/bee_emissive'}
    if value is not None:
        layer['layerEffect'] = value
    return {'resourcefulbees:rendering/v1': {'texture': 'custom/bee', 'model': 'resourcefulbees:crystal', 'layers': [layer]}}


def startup_fixtures(systems):
    config = {f'config/resourcefulbees/bees/r68_layer_{name}.json': author(value) for name, value in BEE_FIXTURES.items()}
    if systems:
        config['config/resourcefulbees/bee_traits/r69_aura_named.json'] = {'auras': [{'aura': 'HEALING', 'modifier': 2}]}
        config['config/resourcefulbees/bee_traits/r69_aura_ordinal.json'] = {
            'auras': [{'aura': 2, 'modifier': 2}, {'aura': 2, 'modifier': 4}]}
        config['config/resourcefulbees/bees/r68_layer_ordinal.json']['resourcefulbees:trait/v1'] = {
            'traits': ['resourcefulbees:r69_aura_named', 'resourcefulbees:r69_aura_ordinal'], 'auraRange': 3}
    return config


def configure(profile, paths, receipt):
    for relative, content in startup_fixtures(receipt['systems']).items():
        target = profile / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        STOCK['write_json'](target, content)
    (profile / '.rb-r68-data').write_bytes((receipt['run'] + '\n').encode('ascii'))


def switches(profile, run, systems, anvil):
    return ['-Drb.r68DataClient.enabled=true', f'-Drb.r68DataClient.run={run}', f'-Drb.r68DataClient.profile={profile}',
            f'-Drb.r68DataClient.systems={str(systems).lower()}', f'-Drb.r68DataClient.anvil={str(anvil).lower()}']


def validate(raw, run, systems=False):
    require(isinstance(run, str) and re.fullmatch(r'[0-9a-f]{32}', run), 'Invalid run nonce')
    result = strict(raw)
    require(isinstance(result, dict) and result.get('schema') == 'rb-r68-data/v2' and result.get('run') == run, 'Wrong probe schema/nonce')
    require(result.get('status') == 'COMPLETE' and result.get('client_recipe_book') is True
            and result.get('capture_world_time') == 18000, f"Sidecar did not finish: {result.get('error')}")
    server = result['server']
    first = server['start']
    require(type(first) is int and first > 0 and server['end'] == first + 12 * len(PICKUPS), 'Unexpected native world span')
    require(server['reloads'] == [{'tick': first, 'tag': 'empty', 'vanilla_loot_refreshed': True, 'minecraft_wax_only_stick': True},
                                  {'tick': first + 12, 'tag': 'charcoal_only', 'vanilla_loot_refreshed': True, 'minecraft_wax_only_stick': True}], 'Missing native reloads')
    drops = server['pickups']
    require(len(drops) == len(PICKUPS), 'Missing pickup observations')
    for i, (row, (phase, item, meta, unlock)) in enumerate(zip(drops, PICKUPS)):
        core = {key: v for key, v in row.items() if key != 'stock_items'}
        require(core == {'phase': phase, 'sample': first + 12 * (i + 1), 'spawn': first + 12 * i, 'native_pickups': 1,
                         'wax_criterion': unlock, 'unlocked': unlock, 'item': item, 'meta': meta,
                         'native_predicate_matches': unlock, 'advancement_done': unlock}, f'Wrong native recipe result: {phase}')
        stock = row['stock_items']
        require(stock.get('registered_factory') is True and stock.get('expected_matches_current_tag') is unlock
                and len(stock['stacks']) == 1, f'Missing stock predicate evidence: {phase}')
        stack, = stock['stacks']
        require(stack['slot'] == 0 and stack['item'] == item and stack['meta'] == stack['raw_damage'] == meta
                and stack['snbt'] == f'{{id:"{item}",Count:1b,Damage:{meta}s}}' and stack['matches_current_tag'] is unlock
                and len(stack['predicate_tests']) == 1, f'Wrong picked stack: {phase}')
        predicate, = stack['predicate_tests']
        require(predicate['class'].startswith('com.teamresourceful.resourcefulbees.advancement.AdvancementPredicates$')
                and predicate['expected'] is unlock and predicate['stack'] is unlock, f'Wrong stock predicate: {phase}')
    solids = server['solidification']
    require([row['offset'] for row in solids] == [0, 1, 2, 3, 4, 5, 12, 24, 36, 48, 60], 'Missing solidification checkpoints')
    for row in solids:
        inactive = {'amount': 375, 'result_count': 0}
        want = {'amount': 125, 'result_count': 2, 'result': 'farmers_future_delight:honey_block'} if row['offset'] >= 3 else inactive
        require(row['rainbow_honey'] == want and row['catnip_honey'] == row['starry_honey'] == inactive, 'Wrong real intersection output')
    bees = result['rendered_bees']
    require(set(bees) == set(server['server_bees']) == set(BEE_FIXTURES), 'Missing tracked render cases')
    ids = set()
    for name, row in bees.items():
        info = {k: row[k] for k in ('entity', 'uuid', 'effect')}
        require(info == server['server_bees'][name] and info['entity'] == f'resourcefulbees:r68_layer_{name}_bee'
                and info['effect'] == ('NONE' if name == 'none' else 'GLOW')
                and row['renderer'] == 'com.teamresourceful.resourcefulbees.client.RenderResourcefulBee', 'Wrong tracked renderer or decoded effect')
        ids.add(info['uuid'])
    require(len(ids) == 4, 'Missing unique entities')
    if systems:
        validate_systems(server['systems'], first)
        require(result['connected_flow_hive'] == GOLD_VIEW, 'Missing typed gold output in the connected client view')
    else:
        require('systems' not in server and 'connected_flow_hive' not in result, 'Unexpected R69 witnesses')
    return result


def validate_systems(rows, first):
    require(isinstance(rows, dict) and rows.keys() == SYSTEMS, 'Missing R69 lanes')
    for name, row in rows.items():
        require(row.get('status') == 'PASS' and set(row) == {'status', 'evidence'}
                and isinstance(row['evidence'], dict) and bool(row['evidence']),
                f"R69 lane {name} not confirmed: {row.get('error')}")


    v = {key: row['evidence'] for key, row in rows.items()}
    gen = v['generator']
    require(gen == {
        'positive': {'fluid': 'resourcefulbees:honey_fluid_source', 'filled_mb': 25, 'remaining_mb': 16, 'energy_rf': 460},
        'negative': {'fluid': 'resourcefulbees:rainbow_honey_fluid_source', 'filled_mb': 25, 'remaining_mb': 20, 'energy_rf': 125}},
        'Wrong generator fuel or stock fallback')

    centrifuge = v['centrifuge']
    charcoal = {'id': 'minecraft:coal', 'metadata': 1, 'count': 1}
    displayed, hidden = 'r69:centrifuge/custom_item_display', 'r69:centrifuge/hidden_item_display'
    require(centrifuge['setup_world_tick'] == first and centrifuge['evidence_world_tick'] == first + 60
            and centrifuge['recipe_declarations'] == {displayed: {'server_bound': True, 'server_display_row': True,
                        'display_inputs': [charcoal]}, hidden: {'server_bound': True, 'server_display_row': False, 'display_inputs': []}},
            'Wrong published centrifuge displays')
    require(set(centrifuge['cases']) == {'stick', 'charcoal', 'coal', 'hidden_clay_ball'}, 'Missing crank cases')
    for name, case in centrifuge['cases'].items():
        accept = name != 'coal'
        expected_out = {'count': 1, 'metadata': 0, 'id': 'minecraft:paper' if name == 'hidden_clay_ball' else 'minecraft:brick'}
        require(case['activations_attempted'] == 8 and case['activations_accepted'] == (8 if accept else 0)
                and case['input_consumed'] == int(accept) and case['output'] == (expected_out if accept else {'count': 0}),
                f'Wrong real crank output: {name}')

    trait = v['trait']
    require(trait['start_tick'] == first and trait['end_tick'] == first + 60 and 1 <= trait['heal_offset'] <= 60
            and trait['scope'] == 'world_healing' and trait['target_kind'] == 'forge_fake_player'
            and trait['traits'] == ['resourcefulbees:r69_aura_named', 'resourcefulbees:r69_aura_ordinal']
            and trait['healing_modifiers'] == [2, 4] and [trait['health_before'], trait['health_after']] == [6, 12]
            and 5 <= trait['aura_frequency'] <= 15
            and (trait['bee_age_at_heal'] + trait['bee_entity_id']) % trait['aura_frequency'] == 0
            and trait['bee_uuid'] != trait['target_uuid'], 'Missing untampered native ordinal aura pulse')

    courier = v['courier']
    for name, low, high in (('noneRejected', 1, 20), ('blacklistRejected', 21, 40)):
        passes = courier[name]
        require(len(passes) >= 3 and all(low <= offset <= high for offset in passes)
                and all(b - a == 5 for a, b in zip(passes, passes[1:])), f'Wrong native controller pass window: {name}')
    accepted, cargo = courier['whitelistAssigned'], courier['cargo']
    require(courier['dispatchMode'] == 'native_controller_tick' and courier['schedulerInterval'] == 5
            and accepted['rosterRouteId'] == accepted['beeRouteId'] == courier['routeId']
            and accepted['filterId'] == 'minecraft:dye' and accepted['state'] == 'TRAVELING_TO_DESTINATION'
            and 41 <= accepted['offset'] <= 60 and accepted['worldTick'] == first + accepted['offset']
            and cargo['source'] == 'compressed_entity_nbt_fixture' and cargo['savedNbtUnchanged'] is True
            and cargo['before'] == cargo['atAssignment'] and (cargo['before']['id'], cargo['before']['metadata'], cargo['before']['count'])
            == ('minecraft:dye', 4, 7), 'Wrong saved cargo assignment')

    mutation = v['mutation']
    recipe = 'orchard:alchemy/deep/frost'
    rgb = {'base': 1122867, 'top': 16738047}
    require(mutation['recipe_id'] == recipe and mutation['pollen_item_id'] == 'resourcefulbees:pollen'
            and mutation['second_reload_republished'] is True and mutation['samples'] == [
                {'offset': offset, 'world_tick': first + offset, 'active': True, 'recipe_rgb': rgb, 'pollen_rgb': rgb,
                 'pollen_nbt': {'Id': recipe, 'BaseColor': rgb['base'], 'TopColor': rgb['top']}} for offset in (0, 24)],
            'Wrong active recipe/pollen NBT colors')

    beekeeper = v['beekeeper']
    before, after = beekeeper['old_before_second_reload'], beekeeper['old_at_end']
    control, fresh = beekeeper['control_before_second_reload'], beekeeper['fresh_after_second_reload']
    for quote, offset, sell, used in ((before, 0, 2, 1), (after, 60, 2, 1), (control, 11, 2, 0), (fresh, 60, 1, 0)):
        require(quote['offset'] == offset and quote['world_tick'] == first + offset
                and [quote[k] for k in ('buy', 'buy_count', 'buy_b', 'buy_b_count', 'sell', 'sell_count', 'uses', 'max_uses')]
                == ['resourcefulbees:gold_rose_bush', 2, 'minecraft:bucket', 1, 'minecraft:paper', sell, used, 6],
                f'Wrong native offers at +{offset}')
    require(before['uuid'] == after['uuid'] and before['offers_snbt_sha256'] == after['offers_snbt_sha256']
            and len({before['uuid'], control['uuid'], fresh['uuid']}) == 3, 'Reload rewrote an old offer or reused a merchant')

    hive = v['flow_hive']
    require(hive['delivery_boundary'] == 'preaged_occupants_world_tick' and len(hive['initial']) == 2,
            'Missing native Flow Hive release sample')
    releases = [*hive['initial'], hive['before_reload'], hive['incompatible'], hive['after_drain']]
    require(len({entry['release']['uuid'] for entry in releases}) == 5, 'Repeated native flow-hive release UUID')
    for entry, offset, species, amount, batch in zip(releases, (1, 2, 12, 14, 15),
            ('farmers_future_delight:bee', 'resourcefulbees:coal_bee', 'farmers_future_delight:bee',
             'farmers_future_delight:bee', 'resourcefulbees:coal_bee'), (375, 750, 750, 750, 431), ('amber',) * 4 + ('gold',)):
        require(entry['offset'] == offset and entry['release']['species'] == species and entry['release']['has_nectar'] is False
                and [entry['tank'][key] for key in ('amount', 'batch', 'serial_type', 'serial')]
                == [amount, batch, 'TAG_Long', 9007199254740993], f'Wrong tagged native Flow Hive output at +{offset}')
    require(hive['after_reload']['offset'] == 13 and hive['after_reload']['selected']['amount'] == 431
            and hive['after_reload']['fallback']['amount'] == 99 and hive['tile_nbt']['amount'] == 431
            and hive['tile_nbt']['serial'] == 9007199254740993 and hive['tile_nbt']['serial_type'] == 'TAG_Long',
            'Wrong Flow Hive fallback/NBT checkpoint')

    placement = v['worldgen']
    require(placement['offset'] == 60 and placement['world_time'] == 18000
            and placement['fixture'] == 'deliberate-placed-floor-spawn-event' and placement['species'] == 'resourcefulbees:gold_bee'
            and placement['do_mob_spawning'] is False and placement['bee_inserted'] is False
            and placement['blocks_restored'] is True and placement['biome_restored'] is True, 'Wrong controlled placement boundary')
    for key, floor, event in (('ordinary_floor','minecraft:netherrack','ALLOW'), ('magma_floor','minecraft:magma','DENY')):
        require(placement[key] == {'floor': floor, 'adjacent_floor': 'minecraft:magma', 'feet': 'minecraft:air',
                                  'head': 'minecraft:air', 'on_ground': True, 'collision_free': True, 'event': event,
                                  'spawner_event': 'DEFAULT'}, f'Wrong native spawn event control: {key}')


def frame(path):
    raw = read(path, 2 * 1024 * 1024)
    require(len(raw) > 4096 and raw[:16] == bytes.fromhex('89504e470d0a1a0a0000000d49484452')
            and raw[-12:] == bytes.fromhex('0000000049454e44ae426082'), 'Missing complete framebuffer PNG')
    require(struct.unpack('>II', raw[16:24]) == (1024, 768), 'Wrong framebuffer size')
    return raw


def saved_selection(writer):
    y = writer['server']
    picked = y['anvil_writer']
    at = picked['flow_pos']
    uuid = picked['player_uuid']
    require(type(at) is list and len(at) == 3 and all(type(n) is int for n in at)
            and isinstance(uuid, str) and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', uuid),
            'Missing native writer identity or fixture location')
    trade = y['systems']['beekeeper']['evidence']
    return {'player_uuid': uuid, 'flow_pos': at, 'writer_end': y['end'], 'old_villager': trade['old_at_end'],
            'fresh_villager': trade['fresh_after_second_reload']}


def save_paths(picked):
    x, _, z = picked['flow_pos']
    return ('level.dat', f'region/r.{x >> 9}.{z >> 9}.mca', f"advancements/{picked['player_uuid']}.json")


def native_files(profile, picked):
    world = profile / 'saves' / WORLD
    result = {}
    for name in save_paths(picked):
        path = world / name
        require(path.is_file() and not path.is_symlink() and path.stat().st_size > (8192 if name.endswith('.mca') else 0),
                f'Missing persisted {name}')
        result[name] = STOCK['sha'](path, 'sha256')
    return result


def request_bytes(run, picked, contents):
    return (json.dumps({'schema': 'rb-r70-anvil-request/v1', 'run': run, 'writer': picked, 'native_files': contents},
                       sort_keys=True, separators=(',', ':')) + '\n').encode('utf-8')


def phase_pid(run_state):
    require(type(run_state.get('exit_code')) is int and run_state['exit_code'] == 0 and run_state.get('launch_attempted') is True
            and run_state.get('child_exit_confirmed') is True and CONTRACT['exit_witness'](0, run_state['desktop_witness']),
            'Private JVM phase did not exit cleanly')
    return int(re.search(r'^Private child PID: ([1-9][0-9]*)$', '\n'.join(run_state['desktop_witness'].splitlines()), re.MULTILINE)[1])


def check_staged(profile, pins, paths, systems):
    require({p.relative_to(profile / 'mods').as_posix() for p in (profile / 'mods').rglob('*.jar')}
            == set(STAGED.values()), 'Unexpected staged mod')
    for key, path in paths.items():
        pin(path, pins[key])
    for key, name in STAGED.items():
        pin(profile / 'mods' / name, pins[key])
    for relative, content in startup_fixtures(systems).items():
        require(strict(read(profile / relative, 2048)) == content, f'Startup fixture changed: {relative}')


def validate_cold_server(seen, picked):
    # JSON scalar types are significant: bool is an int subclass, and a float can compare equal to an int.
    def exact(observed, expected):
        return json.dumps(observed, sort_keys=True) == json.dumps(expected, sort_keys=True)

    require(type(seen.get('world_tick')) is int and seen['world_tick'] > picked['writer_end'],
            'Cold server did not resume the saved world clock')
    require(exact(seen.get('player'), {'player_uuid': picked['player_uuid'], 'recipe_book': True, 'advancement_done': True,
                   'charcoal_in_c_wax': True, 'coal_in_c_wax': False, 'stick_in_c_wax': False, 'stick_in_minecraft_wax': True}),
            'Native player progression or the separate startup wax tags changed')
    gold = {'fluid': 'resourcefulbees_honey', 'amount': 431, 'batch': 'gold', 'serial': 9007199254740993, 'serial_type': 'TAG_Long'}
    require(exact(seen.get('loaded_flow'), {**gold, 'pos': picked['flow_pos'], 'nbt_matches_tank': True})
            and exact(seen.get('startup_flow'), gold), 'Wrong native Flow Hive stack or loaded recipe')
    quote_fields = {'uuid', 'profession', 'career_level', 'ffd_level', 'experience', 'offer_count', 'buy', 'buy_count',
                    'buy_b', 'buy_b_count', 'sell', 'sell_count', 'uses', 'max_uses', 'offer_xp', 'offers_snbt_sha256'}
    for merchant, count, uses, xp in (('old_villager', 2, 1, 3), ('fresh_villager', 1, 0, 0)):
        expected = {k: v for k, v in picked[merchant].items() if k not in {'offset', 'world_tick', 'entity_id'}}
        require(set(expected) == quote_fields and expected['profession'] == 'resourcefulbees:beekeeper'
                and exact([expected[k] for k in ('career_level', 'ffd_level', 'experience', 'offer_count', 'sell_count', 'uses', 'offer_xp')],
                          [1, 1, xp, 1, count, uses, 3])
                and re.fullmatch(r'[0-9a-f]{64}', expected['offers_snbt_sha256']) and exact(seen.get(merchant), expected),
                f'Native merchant {merchant} changed or lost its saved offer')


def validate_anvil(raw, proof, writer):
    phase = proof['anvil']
    seen = strict(raw)
    require(seen.get('schema') == ANVIL_PHASE and seen.get('run') == proof['run'] and seen.get('status') == 'COMPLETE',
            f"Cold sidecar did not finish: {seen.get('error')}")
    picked = saved_selection(writer)
    frozen = phase['native_files_before_open']
    require(set(frozen) == set(save_paths(picked)) and all(re.fullmatch(r'[0-9a-f]{64}', v) for v in frozen.values())
            and all(proof['save_sha256'][name] == value for name, value in frozen.items() if not name.startswith('advancements/')),
            'Missing or inconsistent native save hashes')
    require(seen['native_files_before_open'] == frozen
            and seen['request_sha256'] == phase['request_sha256'] == sha256(request_bytes(proof['run'], picked, frozen)).hexdigest(),
            'Reader did not open the unmodified writer save/request')
    require(phase_pid(proof) == phase['writer_pid'] and phase_pid(phase['reader']) == phase['reader']['pid']
            and phase['writer_pid'] != phase['reader']['pid'] and re.fullmatch(r'[0-9a-f]{64}', phase['same_launch_spec_sha256']),
            'Cold reader is not a distinct process with the pinned profile')
    require(seen['client_recipe_book'] is True and seen['connected_flow_hive'] == GOLD_VIEW,
            'Connected reader did not retain the native recipe book or startup gold view')
    validate_cold_server(seen['server'], picked)
    return seen


def run_anvil(root, profile, pins, paths, proof, writer, archive):
    phase = proof['anvil']
    phase['writer_pid'] = phase_pid(proof)
    picked = saved_selection(writer)
    files = phase['native_files_before_open'] = native_files(profile, picked)
    data = request_bytes(proof['run'], picked, files)
    phase['request_sha256'] = sha256(data).hexdigest()
    spec = root / 'spec.json'
    spec_sha = phase['same_launch_spec_sha256'] = STOCK['sha'](spec, 'sha256')
    with (profile / ANVIL_REQUEST).open('xb') as stream:
        stream.write(data)
    require(not (profile / ANVIL_REPLY).exists() and native_files(profile, picked) == files, 'Cold reader input changed before launch')
    state = phase['reader']
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(root / 'tmp')) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(root / 'home'))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {k: v for k, v in os.environ.items() if k.upper() not in drop} | isolated
    desktop, log = root / 'desktop-read.txt', root / 'client-read.log'
    try:
        with desktop.open('xb') as output:
            state['launch_attempted'] = True
            state['exit_code'] = subprocess.run([sys.executable, '-B', str(BASE['LAUNCHER']), str(spec), str(log)],
                                                cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT,
                                                timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode
    finally:
        state['desktop_witness'] = SLOT['log_tail'](desktop, 4096)
        state['child_exit_confirmed'] = CONTRACT['exit_witness'](state['exit_code'], state['desktop_witness'])
    state['pid'] = phase_pid(state)
    check_staged(profile, pins, paths, proof['systems'])
    require(STOCK['sha'](spec, 'sha256') == spec_sha and read(profile / ANVIL_REQUEST, 16384) == data,
            'Unchanged launch spec or reader request was not preserved')
    raw = read(profile / ANVIL_REPLY, 32768)
    CONTRACT['publish'](root, archive, raw)
    phase['trace'] = {'file': archive.name, 'sha256': sha256(raw).hexdigest()}
    validate_anvil(raw, proof, writer)
    phase['status'] = 'PASS'


def may_discard(proof, published):
    return CONTRACT['may_discard'](proof, published) and (
        'anvil' not in proof or CONTRACT['may_discard'](proof['anvil']['reader'], published))


def run(args):
    require(not args.anvil or args.systems, 'Use --anvil together with --systems')
    require(os.name == 'nt', 'Use the existing Windows private desktop launcher')
    cache, pins, paths = inputs(args)
    scratch = SCRATCH.resolve(strict=True)
    require(scratch == SCRATCH, 'Validation run directory was redirected')
    directory = SLOT['receipt_directory'](scratch, None)
    receipt_path = directory / args.receipt_name
    trace_path = receipt_path.with_name(receipt_path.stem + '-trace.json')
    frame_path = receipt_path.with_name(receipt_path.stem + '-frame.png')
    cold_path = receipt_path.with_name(receipt_path.stem + '-cold.json')
    require(directory.is_dir() and not any(p.exists() or p.is_symlink() for p in (receipt_path, trace_path, frame_path, cold_path)),
            'Receipt already exists')
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': ANVIL_RECEIPT if args.anvil else RECEIPT, 'run': uuid4().hex, 'status': 'FAIL', 'sha256': pins, 'error': None,
             'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'inputs_unchanged': False,
             'systems': args.systems}
    if args.anvil:
        proof['anvil'] = {'status': 'FAIL', 'reader': {'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False}}
    published = False
    try:
        try:
            BASE['launch'](root, cache, pins, paths, proof, staged=STAGED, configure=configure,
                           switches=lambda profile, run: switches(profile, run, args.systems, args.anvil))
        except EXPECTED as failure:
            proof['error'] = f'{type(failure).__name__}: {failure}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt', 4096)
        proof['child_exit_confirmed'] = CONTRACT['exit_witness'](proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                profile = root / 'client'
                raw = read(profile / 'r68-data-proof.json')
                CONTRACT['publish'](root, trace_path, raw)
                proof['trace'] = {'file': trace_path.name, 'sha256': sha256(raw).hexdigest()}
                require(proof['exit_code'] == 0, 'Private client failed to shut down normally')
                image = profile / 'r68-bee-variants.png'
                if image.is_file():
                    png = frame(image)
                    CONTRACT['publish'](root, frame_path, png)
                    proof['frame'] = {'file': frame_path.name, 'sha256': sha256(png).hexdigest()}
                writer = validate(raw, proof['run'], args.systems)
                require('frame' in proof, 'Missing rendered world frame')
                require(('anvil_writer' in writer['server']) is args.anvil, 'Wrong hot/cold writer mode')
                check_staged(profile, pins, paths, args.systems)
                proof['save_sha256'] = BASE['saved_world'](profile, WORLD)
                if args.anvil and proof['error'] is None:
                    run_anvil(root, profile, pins, paths, proof, writer, cold_path)
                proof['inputs_unchanged'] = True
                if proof['error'] is None:
                    proof['status'] = 'PASS'
            except EXPECTED as failure:
                proof['error'] = proof['error'] or f'{type(failure).__name__}: {failure}'
        if proof['status'] != 'PASS':
            proof['error'] = proof['error'] or 'Private JVM exit was not confirmed'
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 25000)
            if args.anvil and proof['anvil']['reader']['launch_attempted']:
                proof['anvil']['client_log_tail'] = SLOT['log_tail'](root / 'client-read.log', 25000)
        proof['disposition'] = 'discard_after_receipt' if may_discard(proof, True) else 'retain'
        CONTRACT['publish'](root, receipt_path, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if may_discard(proof, published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f"{proof['status']}: {receipt_path}")
    return 0 if proof['status'] == 'PASS' else 1


def replay(path, port_sha, probe_sha, systems, anvil=False):
    proof = strict(read(path))
    require((not anvil or systems) and proof.get('schema') == (ANVIL_RECEIPT if anvil else RECEIPT) and proof.get('status') == 'PASS' and proof.get('error') is None and proof.get('systems') is systems
            and type(proof.get('exit_code')) is int and proof['exit_code'] == 0 and CONTRACT['exit_witness'](0, proof['desktop_witness'])
            and proof.get('disposition') == 'discard_after_receipt' and all(proof.get(key) is True for key in
                ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged')) and proof.get('sha256') == hashes(port_sha, probe_sha), 'Not the pinned successful receipt')
    t, p = (path.with_name(path.stem + suffix) for suffix in ('-trace.json', '-frame.png'))
    raw, png = read(t), frame(p)
    require(proof['trace'] == {'file': t.name, 'sha256': sha256(raw).hexdigest()} and proof['frame'] == {'file': p.name, 'sha256': sha256(png).hexdigest()},
            'Archive checksums changed')
    require('level.dat' in proof['save_sha256'] and any(name.endswith('.mca') for name in proof['save_sha256']), 'Missing native save hashes')
    writer = validate(raw, proof['run'], systems)
    if anvil:
        cold = path.with_name(path.stem + '-cold.json')
        native = read(cold, 32768)
        require(proof['anvil']['status'] == 'PASS' and proof['anvil']['trace'] == {'file': cold.name, 'sha256': sha256(native).hexdigest()},
                'Missing or changed cold reader proof')
        validate_anvil(native, proof, writer)
    print(f'PASS_REPLAY: {path}')
    return 0


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cmds = cli.add_subparsers(dest='command', required=True)
    live, verify = (cmds.add_parser(name) for name in ('run', 'verify'))
    for cmd in (live, verify):
        cmd.add_argument('--systems', action='store_true', help='Require the R69 system witnesses as well')
        cmd.add_argument('--anvil', action='store_true', help='Reopen the same world in a second, serial JVM')
        cmd.add_argument('--port-sha256', required=True, type=CONTRACT['digest'])
        cmd.add_argument('--probe-sha256', required=True, type=CONTRACT['digest'])
    live.add_argument('--port-jar', type=Path, required=True)
    live.add_argument('--probe-jar', type=Path, required=True)
    live.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    live.add_argument('--receipt-name', type=CONTRACT['receipt_name'], required=True)
    verify.add_argument('receipt', type=Path)
    args = cli.parse_args()
    try:
        return run(args) if args.command == 'run' else replay(args.receipt, args.port_sha256, args.probe_sha256, args.systems, args.anvil)
    except EXPECTED as failure:
        print(f'{type(failure).__name__}: {failure}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
