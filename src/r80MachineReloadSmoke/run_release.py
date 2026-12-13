"""Preflight, run, or cold-verify R80 using the existing stock integrated Forge launcher."""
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

import fixtures as F

HERE = Path(__file__).resolve().parent
BASE = runpy.run_path(str(HERE.parent / 'r67DataClient/run-release.py'))
STOCK, SLOT, LEASE, VALIDATION, INPUTS, SCRATCH = (
    BASE[key] for key in ('STOCK', 'SLOT', 'CONTRACT', 'VALIDATION', 'INPUTS', 'SCRATCH'))
require, pin, strict, read = (BASE[key] for key in ('require', 'pinned', 'strict_json', 'read'))
FORGE = '1.12.2-14.23.5.2859'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
JAVA8_CLASS = bytes.fromhex('cafebabe00000034')
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': F.ARTIFACT}
RECEIPT = 'rb-r80-machine-reload-receipt/v1'
STAGES = ('baseline', 'accepted', 'retained')
LIMIT = 32 * 1024
NONCE = r'[a-f0-9]{32}'
UUID = r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}'
DIAGNOSTIC = f'Resourceful Bees kept the previous server resources: Invalid mutation recipe {F.INVALID_ID}: '


def verify_port(jar):
    names = jar.namelist()
    require(len(names) == len(set(names)) and not any(n.startswith(F.PACKAGE) for n in names), 'Sidecar belongs in a separate JAR')
    metadata = strict(jar.read('mcmod.info'))
    require(any(r.get('modid') == 'resourcefulbees' and r.get('mcversion') == '1.12.2' for r in metadata), 'Not the production port')
    prefix = 'com/teamresourceful/resourcefulbees/'
    for name in ('solidification/TileSolidificationChamber', 'generator/TileHoneyGenerator', 'breeder/TileBreeder',
                 'hive/TileResourcefulNest', 'beehouse/TileBeeHouse'):
        body = jar.read(prefix + name + '.class')
        require(body.startswith(JAVA8_CLASS) and b'func_73660_a' in body, 'Expected SRG production tile: ' + name)


def verify_probe(jar):
    names = jar.namelist()
    templates = F.embedded()
    classes = {name for name in names if name.endswith('.class')}
    require(len(names) == len(set(names)) and set(names) == classes | set(templates) | {'META-INF/MANIFEST.MF'}
            and all(re.fullmatch(F.PACKAGE + r'R80(?:Consumers|Probe)(?:\$[A-Za-z0-9]+)?\.class', name) for name in classes),
            'Not an isolated R80 QA sidecar')
    require(all(jar.read(name).startswith(JAVA8_CLASS) for name in classes), 'Expected Java 8 sidecar')
    for name, markers in ((F.MAIN, (b'func_71371_a',)),
                          (F.MAIN + '$Run', (b'func_71556_a',)),
                          (F.PACKAGE + 'R80Consumers', (b'func_72838_d',))):
        data = jar.read(name + '.class')
        require(all(s in data for s in markers), 'Expected SRG sidecar calls in ' + name)
    require(all(jar.read(name) == data for name, data in templates.items()), 'Wrong fixture bytes in sidecar')


def pins(args):
    require((STOCK['FORGE'], STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID'], STOCK['FFD_SHA256']) ==
            (FORGE, '1.7.1', 9983436, FFD_SHA), 'Only stock Forge 2859 and official FFD 1.7.1 / 9983436 are allowed')
    return {'installer': LEASE['FORGE_SHA'], 'ffd': FFD_SHA, 'port': args.port_sha256, 'probe': args.probe_sha256}


def available(args, expected):
    paths = {key: path.resolve(strict=True) for key, path in {'installer': INPUTS / 'forge-installer.jar', 'ffd': BASE['FFD'],
                                                               'port': args.port_jar, 'probe': args.probe_jar}.items()}
    cache = args.gradle_home.resolve(strict=True)
    require(cache.is_dir() and not any(p.is_relative_to(SCRATCH) for p in (cache, *paths.values())), 'Inputs must be outside the single slot')
    for key, path in paths.items():
        pin(path, expected[key])
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        verify_port(port)
        verify_probe(probe)
    return cache, paths


def configure(profile, paths, receipt):
    with (profile / F.MARKER).open('xb') as marker:
        marker.write((receipt['run'] + '\n').encode('ascii'))
    dest = profile / 'saves' / F.WORLD / 'datapacks' / F.PACKS[0]
    dest.parent.mkdir(parents=True)
    with ZipFile(paths['probe']) as probe, dest.open('xb') as stream:
        stream.write(probe.read(F.PACKAGE + F.PACKS[0]))


def switches(profile, nonce):
    key = '-Drb.r80MachineReload.'
    return [key + 'enabled=true', key + 'run=' + nonce, key + 'profile=' + str(profile)]


def checksums():
    return {name: sha256(F.pack_bytes(i)).hexdigest() for i, name in enumerate(F.PACKS)}


# Native measurements in the exact wire order. These expectations intentionally do not
# call the loader or derive output from the pack objects under test.
LOW_SELECTED = {'solidification': [['minecraft:iron_ingot', 2], 40], 'generation': [211, 12],
                'breeding': [['resourcefulbees:bee_jar', 1], F.COAL, 0, 0, 0], 'flow': [F.HONEY, 351],
                'hive': [['minecraft:iron_ingot', 2], ['minecraft:iron_ingot', 3]], 'mutation': ['minecraft:gold_block', True]}
LOW_MASKED = {'solidification': [['minecraft:clay_ball', 4], 25], 'generation': [313, 6],
              'breeding': [['resourcefulbees:bee_jar', 1], F.REDSTONE, 0, 0, 0], 'flow': [F.HONEY, 451],
              'hive': [['minecraft:clay_ball', 2], ['minecraft:clay_ball', 7]], 'mutation': ['minecraft:iron_block', True]}
LIVE_SELECTED = {'solidification': [['minecraft:gold_ingot', 3], 35], 'generation': [421, 10],
                 'breeding': [['resourcefulbees:bee_jar', 1], F.REDSTONE, 0, 0, 0], 'flow': [F.HONEY, 551],
                 'hive': [['minecraft:gold_ingot', 3], ['minecraft:gold_ingot', 5]], 'mutation': ['minecraft:diamond_block', True]}
COMB = 'resourcefulbees:redstone_honeycomb'
LIVE_MASKED = {'solidification': [['-', 0], 100], 'generation': [0, 29], 'breeding': [['-', 0], '-', 2, 1, 1],
               'flow': [F.HONEY, 250], 'hive': [[COMB, 1], [COMB, 8]], 'mutation': ['minecraft:stone', False]}


def check_trace(raw, nonce):
    doc = strict(raw)
    require(re.fullmatch(NONCE, nonce) and doc['run'] == nonce and doc['schema'] == F.SCHEMA, 'Wrong trace schema/nonce')
    require(doc['status'] == 'COMPLETE', 'Sidecar did not finish: ' + str(doc.get('error')))
    require((doc['world'], doc['seed'], doc['transport'], doc['forge'], doc['ffd']) ==
            (F.WORLD, F.SEED, 'integrated-local', '14.23.5.2859', '1.7.1') and re.fullmatch(UUID, doc['player']), 'Wrong world or runtime')
    save_count, detached = doc['close']
    require(type(save_count) is int and save_count >= 1 and detached is True, 'Missing native save/detach')
    stages, reloads = doc['stages'], doc['reloads']
    require([row['name'] for row in stages] == list(STAGES) and [r['name'] for r in reloads] == ['accepted', 'rejected'],
            'Expected three consumer windows and exactly two /reload decisions')
    residents = set()
    for index, row in enumerate(stages):
        baseline = index == 0
        start, end = row['start_tick'], row['end_tick']
        require(type(start) is int and type(end) is int and start > 0 and end - start == F.WINDOW, 'Wrong native observation window')
        if not baseline:
            prior_end = stages[index - 1]['end_tick']
            command = reloads[index - 1]
            accepted = index == 1
            require(command['tick'] == start == prior_end and command['vanilla_loot_refreshed'] is accepted
                    and type(command['command_count']) is int and command['command_count'] == 1,
                    'Wrong stock /reload dispatch boundary')
            require(len(command['same_refs']) == len(F.LANES) and all(flag is (not accepted) for flag in command['same_refs']),
                    'Partial or missing publication/retention')
            diag = command['diagnostic']
            require(diag == '' if accepted else diag.startswith(DIAGNOSTIC) and f'Unsupported condition {F.BAD_TYPE}' in diag,
                    'Wrong RB native rejection diagnostic')
        ids = row['ids']
        require(set(ids) == set(F.LANES) and all(len(bits) == 2 and bits[0] is True and bits[1] is baseline for bits in ids.values()),
                'Incorrect active recipe IDs')
        expected_cases = (LOW_SELECTED, LOW_MASKED) if baseline else (LIVE_SELECTED, LIVE_MASKED)
        for case, expected in zip(F.CASES, expected_cases):
            observed = row[case]
            require(set(observed) == set(F.LANES), 'Incomplete native consumer witnesses')
            for lane, expect in expected.items():
                actual = observed[lane]
                if lane in ('flow', 'hive'):
                    suffix = 1 if lane == 'flow' else 2
                    require(len(actual) == len(expect) + suffix, f'{lane} missing a real released resident')
                    for resident in actual[-suffix:]:
                        require(re.fullmatch(UUID, resident) and resident not in residents, 'Missing or reused native resident UUID')
                        residents.add(resident)
                    actual = actual[:-suffix]
                elif lane == 'mutation':
                    require(len(actual) == len(expect) + 1 and type(actual[-1]) is int and 1 <= actual[-1] <= 10,
                            'Missing tick-aged native projectile impact')
                    actual = actual[:-1]
                require(json.dumps(actual) == json.dumps(expect), f'{row["name"]}.{case}.{lane}: {actual!r} != {expect!r}')
    return doc


def valid_save(saved):
    return ('level.dat' in saved and any(re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', name) for name in saved)
            and all(re.fullmatch(r'[a-f0-9]{64}', v) for v in saved.values()))


def finish(root, trace, receipt, paths, expected):
    profile = root / 'client'
    raw = read(profile / F.TRACE, LIMIT)
    LEASE['publish'](root, trace, raw)
    receipt['trace'] = {'file': trace.name, 'sha256': sha256(raw).hexdigest()}
    require(receipt['exit_code'] == 0, 'Native JVM did not exit normally')
    check_trace(raw, receipt['run'])
    saved = BASE['saved_world'](profile, F.WORLD)
    require(valid_save(saved), 'Missing saved level.dat/Anvil region')
    receipt['save_sha256'] = saved
    with ZipFile(paths['probe']) as probe:
        actual = profile / 'saves' / F.WORLD / 'datapacks'
        require({entry.name for entry in actual.iterdir()} == set(F.PACKS), 'Unexpected saved datapacks')
        for name in F.PACKS:
            require(read(actual / name, LIMIT) == probe.read(F.PACKAGE + name), 'Saved fixture changed: ' + name)
    receipt['pack_sha256'] = checksums()
    mods = profile / 'mods'
    archives = {p.relative_to(mods).as_posix() for p in mods.rglob('*') if p.suffix.lower() in {'.jar', '.zip'}}
    require(archives == set(STAGED.values()), 'Unexpected staged mod archive')
    for key, path in paths.items():
        pin(path, expected[key])
    for key, name in STAGED.items():
        pin(mods / name, expected[key])
    receipt['inputs_unchanged'] = True


def run(args, expected, cache, paths):
    require(os.name == 'nt' and SCRATCH.resolve(strict=True) == SCRATCH, 'Use the canonical Windows slot')
    directory = SLOT['receipt_directory'](SCRATCH, None)
    require(directory.is_dir(), 'Use the established receipts directory')
    out = directory / args.receipt_name
    trace = out.with_name(out.stem + '-trace.json')
    require(not any(os.path.lexists(p) for p in (out, trace)), 'R80 receipt/trace already exists')
    root, identity = SLOT['reserve_runtime'](SCRATCH)
    receipt = {'schema': RECEIPT, 'run': uuid4().hex, 'forge': FORGE, 'ffd': '1.7.1:9983436',
               'sha256': expected, 'inputs': {k: str(v) for k, v in paths.items()}, 'status': 'FAIL', 'error': None,
               'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'inputs_unchanged': False}
    published = False
    try:
        try:
            BASE['launch'](root, cache, expected, paths, receipt, staged=STAGED, configure=configure, switches=switches)
            receipt['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
            receipt['child_exit_confirmed'] = LEASE['exit_witness'](receipt['exit_code'], receipt['desktop_witness'])
            require(receipt['child_exit_confirmed'], 'Private JVM exit was not confirmed')
            finish(root, trace, receipt, paths, expected)
            receipt['status'] = 'PASS'
        except BASE['EXPECTED'] + (KeyboardInterrupt,) as failure:
            receipt['error'] = f'{type(failure).__name__}: {failure}'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 16000)
        discard = receipt['status'] == 'PASS'  # Even pre-launch failures can have useful logs; main owns cleanup.
        receipt['disposition'] = 'discard_after_receipt' if discard else 'retain'
        LEASE['publish'](root, out, (json.dumps(receipt, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if published and receipt['status'] == 'PASS':
            SLOT['discard_runtime'](SCRATCH, root, identity)
        else:
            print(f'Retained for main window: {root}', file=sys.stderr)
    print(f"{receipt['status']}: {out}")
    return 0 if published and receipt['status'] == 'PASS' else 1


def verify(path, expected):
    receipt = strict(read(path, LIMIT))
    require((receipt['schema'], receipt['status'], receipt['error'], receipt['sha256'], receipt['forge'], receipt['ffd'],
             receipt['disposition'], receipt['pack_sha256']) ==
            (RECEIPT, 'PASS', None, expected, FORGE, '1.7.1:9983436', 'discard_after_receipt', checksums())
            and all(receipt[key] is True for key in ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
            and type(receipt['exit_code']) is int and receipt['exit_code'] == 0
            and LEASE['exit_witness'](0, receipt['desktop_witness']) and valid_save(receipt['save_sha256']), 'Not a successful pinned native run')
    trace = path.with_name(path.stem + '-trace.json')
    raw = read(trace, LIMIT)
    require(receipt['trace'] == {'file': trace.name, 'sha256': sha256(raw).hexdigest()}, 'Raw native trace hash changed')
    check_trace(raw, receipt['run'])
    print(f'PASS_REPLAY: {path}')
    return 0


def receipt_name(text):
    if not re.fullmatch(r'r80-machine-reload-[a-z0-9][a-z0-9-]{0,39}\.json', text):
        raise argparse.ArgumentTypeError('Use r80-machine-reload-<run>.json')
    return text


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    subs = cli.add_subparsers(dest='verb', required=True)
    for name in ('preflight', 'run', 'verify'):
        sub = subs.add_parser(name)
        for role in ('port', 'probe'):
            sub.add_argument(f'--{role}-sha256', type=LEASE['digest'], required=True)
        if name == 'verify':
            sub.add_argument('receipt', type=Path)
        else:
            sub.add_argument('--port-jar', type=Path, required=True)
            sub.add_argument('--probe-jar', type=Path, required=True)
            sub.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
            if name == 'run':
                sub.add_argument('--receipt-name', type=receipt_name, required=True)
    args = cli.parse_args()
    try:
        expected = pins(args)
        if args.verb == 'verify':
            return verify(args.receipt, expected)
        cache, paths = available(args, expected)
        if args.verb == 'preflight':
            print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': expected, 'pack_sha256': checksums()}, indent=2))
            return 0
        return run(args, expected, cache, paths)
    except BASE['EXPECTED'] as failure:
        cli.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
