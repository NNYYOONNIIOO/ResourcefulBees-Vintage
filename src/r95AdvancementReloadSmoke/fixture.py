"""R95 advancement fixture and opt-in handoff to the existing single-slot stock launcher."""
import argparse
from io import BytesIO
import json
from pathlib import Path
import re
import runpy
import subprocess
from uuid import UUID, uuid4
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
API = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'build-probe.py'))
FFD = VALIDATION / ('inputs/maven/curse/maven/farmers-future-delight-1637097/'
                    '9983436/farmers-future-delight-1637097-9983436.jar')
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FROZEN = {'r93': '8150924ecf51c6439e1e509cf122b110c8e976a9813f1b6b8eae768dc4cdc251',
          'r94': '41baf547a4f660e8f2b446613fb2b4a866daffd662e2edfe949b213674a04f43'}
PACKAGE = 'local/rb112/r95advancement/'
ARTIFACT = 'rb-r95-advancement-reload-srg.jar'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': ARTIFACT}
WORLD = 'rb112-r95-advancement-reload'
TRACE = 'r95-advancement-reload-trace.json'
PACKS = ('10-r95-adv-empty.zip', '20-r95-adv-replace.zip')
TAGS = ('data/c/tags/item/honeycombs.json', 'data/resourcefulbees/tags/item/beehives.json')
REMOVED = ('farmers_future_delight:honeycomb', 'resourcefulbees:nest/oak/1')
MATCH = ('resourcefulbees:coal_honeycomb', 'farmers_future_delight:bee_nest')
SCHEMA = 'rb-r95-advancement-reload/v1'
MODES = ('frozen', 'changed-slot', 'legacy-scan')
NONCE = r'[0-9a-f]{32}'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def port_path(name):
    return HERE.parents[2] / f'ResourcefulBees-Vintage-Forge-1.12.2-{name}.jar'


def embedded():
    result = {}
    for pack in PACKS:
        records = {'pack.mcmeta': {'pack': {'pack_format': 3, 'description': pack}}}
        for tag, member in zip(TAGS, MATCH, strict=True):
            records[tag] = {'replace': True, 'values': [] if pack == PACKS[0] else [member]}
        sink = BytesIO()
        API['archive'](sink, {name: (json.dumps(data) + '\n').encode('ascii') for name, data in records.items()})
        result[PACKAGE + 'packs/' + pack] = sink.getvalue()
    return result


def verify_probe(jar):
    assets = embedded()
    names = jar.namelist()
    classes = set(names) - set(assets) - {'META-INF/MANIFEST.MF'}
    require(len(names) == len(set(names)) and set(names) == set(assets) | classes | {'META-INF/MANIFEST.MF'}
            and classes and all(re.fullmatch(PACKAGE + r'AdvancementReloadProbe(?:\$[A-Za-z0-9]+)?\.class', name)
                                and jar.read(name).startswith(bytes.fromhex('cafebabe00000034')) for name in classes),
            'Expected only isolated Java 8 probe classes, the manifest and the two data packs')
    require(all(jar.read(name) == raw for name, raw in assets.items()), 'Wrong embedded data packs')
    for name, refs in {'': (b'func_71371_a', b'func_193830_f'), '$Run': (b'func_175586_a', b'func_191982_f'),
                       '$Trial': (b'func_71556_a', b'func_72838_d', b'func_192106_c'),
                       '$PacketTap': (b'func_192595_a', b'func_194151_e')}.items():
        code = jar.read(f'{PACKAGE}AdvancementReloadProbe{name}.class')
        require(all(ref in code for ref in refs), 'Missing stock SRG references in AdvancementReloadProbe' + name)


def configure(profile, _paths, receipt):
    nonce = receipt['run']
    require(re.fullmatch(NONCE, nonce), 'Invalid host nonce')
    with (profile / '.rb-r95-advancement-reload').open('xb') as marker:
        marker.write((nonce + '\n').encode('ascii'))


def switches(profile, nonce, mode):
    return ['-Drb.r95AdvancementReload.' + flag for flag in
            ('enabled=true', 'run=' + nonce, 'profile=' + str(profile), 'mode=' + mode)]


def check_trace(trace, nonce, mode):
    header = {'schema': SCHEMA, 'run': nonce, 'mode': mode, 'forge': '14.23.5.2859', 'ffd': '1.7.1',
              'transport': 'integrated-local', 'detached': True,
              'status': 'LEGACY_SCAN_OBSERVED' if mode == 'legacy-scan' else 'COMPLETE'}
    require(mode in MODES and re.fullmatch(NONCE, nonce) and isinstance(trace, dict)
            and trace.get('detached') is True and 'error' not in trace and all(trace.get(key) == value for key, value in header.items()), 'Missing completed, nonce-bound stock trace')
    UUID(trace['player'])
    phases = {'BASELINE': (), 'EMPTY_RELOAD': (), 'EMPTY_PICKUPS': REMOVED if mode == 'frozen' else (*MATCH, *REMOVED),
              'REPLACE_RELOAD': ()}
    if mode == 'frozen':
        phases['REMOVED'] = REMOVED
    phases['UNRELATED'] = ('minecraft:feather',)
    if mode != 'legacy-scan':
        phases.update(COMB=MATCH[:1], NEST=MATCH[1:])
    rows = trace['rows']
    require([row['phase'] for row in rows] == list(phases), 'Unexpected checkpoint sequence')
    pickups = set()
    for row in rows:
        phase = row['phase']
        progress = 15 if phase == 'NEST' or (phase == 'UNRELATED' and mode == 'legacy-scan') else 13 if phase == 'COMB' else 0
        adds = int(bool(progress))
        want = {'server_progress': progress, 'client_gameplay': progress & 3, 'server_book': progress >> 2,
                'client_book': progress >> 2, 'pot_add': adds, 'dipper_add': adds, 'other_book_packets': 0,
                'reload_count': int(phase in ('EMPTY_RELOAD', 'REPLACE_RELOAD')), 'settled_client_ticks': 8}
        require(all(type(row[key]) is int and row[key] == value for key, value in want.items())
                and type(row['settled_server_ticks']) is int and row['settled_server_ticks'] >= 20, 'Wrong native result: ' + phase)
        sizes = row['tag_sizes']
        if phase == 'BASELINE':
            require(len(sizes) == 2 and all(type(n) is int and n >= 2 for n in sizes), 'Missing both built-in families')
        else:
            require(sizes == ([0, 0] if phase in ('EMPTY_RELOAD', 'EMPTY_PICKUPS') else [1, 1]), 'Wrong live tag sizes')
        require(tuple(entry['item'] for entry in row['pickups']) == phases[phase], 'Wrong native pickups: ' + phase)
        for entry in row['pickups']:
            entity = UUID(entry['entity'])
            require(entity not in pickups, 'Reused pickup entity')
            pickups.add(entity)
    return header['status']


def host(args):
    common = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'run.py'))
    base, slot, lease = (common[key] for key in ('BASE', 'SLOT', 'LEASE'))
    require((args.candidate is None) == (args.candidate_sha256 is None), 'Supply both candidate path and its build SHA')
    require((args.mode == 'changed-slot') == (args.candidate is not None), 'Only changed-slot mode uses the candidate inputs')
    pins = {'installer': lease['FORGE_SHA'], 'port': args.candidate_sha256 or FROZEN[args.release],
            'ffd': FFD_SHA, 'probe': args.probe_sha256}
    require(all(re.fullmatch(r'[0-9a-f]{64}', sha) for sha in pins.values()), 'Use lowercase SHA-256 digests')
    cache = common['outside_runtime'](args.gradle_home)
    paths = {key: common['outside_runtime'](path) for key, path in
             {'installer': VALIDATION / 'inputs/forge-installer.jar', 'port': args.candidate or port_path(args.release),
              'ffd': FFD, 'probe': args.probe_jar}.items()}
    for key, path in paths.items():
        API['pinned'](path, pins[key])
    with ZipFile(paths['probe']) as jar:
        verify_probe(jar)
    common['check_stock_cache'](cache, paths['installer'])
    if args.launch is None:
        print(f"PREFLIGHT_OK {args.mode} port={pins['port']} probe={pins['probe']}")
        return 0
    require(re.fullmatch(r'[a-z0-9][a-z0-9-]{0,47}', args.launch), 'Use a fresh short lowercase launch label')
    scratch = VALIDATION / 'run'
    receipts = scratch.with_name('receipts')
    require(scratch.resolve(strict=True) == scratch and receipts.resolve(strict=True) == receipts, 'Redirected validation roots')
    prefix = 'r95-advancement-reload-' + args.launch
    trace_path, result_path = (receipts / (prefix + suffix) for suffix in ('-trace.json', '.json'))
    require(not any(p.exists() or p.is_symlink() for p in (trace_path, result_path)), 'Receipt already exists')
    root, _identity = slot['reserve_runtime'](scratch)  # Atomic; never take over or reclaim an occupied slot.
    receipt = {'schema': SCHEMA + '/receipt', 'run': uuid4().hex, 'mode': args.mode, 'status': 'FAIL',
               'sha256': pins, 'inputs': {key: str(path) for key, path in paths.items()}, 'exit_code': None}
    try:
        base['launch'](root, cache, pins, paths, receipt, staged=STAGED, configure=configure,
                       switches=lambda profile, nonce: switches(profile, nonce, args.mode))
        desktop = base['read'](root / 'desktop.txt', 16384).decode('utf-8', 'replace')
        receipt['desktop'] = desktop
        receipt['child_exit_confirmed'] = lease['exit_witness'](receipt['exit_code'], desktop)
        profile = root / 'client'
        raw = base['read'](profile / TRACE, 32768)
        lease['publish'](root, trace_path, raw)
        receipt['trace'] = {'name': trace_path.name, 'sha256': API['digest'](trace_path)}
        result = check_trace(base['strict_json'](raw), receipt['run'], args.mode)
        require(receipt['exit_code'] == 0 and receipt['child_exit_confirmed'], 'Private JVM did not confirm exit 0')
        receipt['native_save'] = base['saved_world'](profile, WORLD)
        for key, path in paths.items():
            API['pinned'](path, pins[key])
        for key, name in STAGED.items():
            API['pinned'](profile / 'mods' / name, pins[key])
        receipt['packs'] = {}
        for name, expected in embedded().items():
            pack = Path(name).name
            installed = profile / 'saves' / WORLD / 'datapacks' / pack
            require(installed.read_bytes() == expected, 'Installed pack differs: ' + pack)
            receipt['packs'][pack] = API['digest'](installed)
        receipt['status'] = result
    except (AssertionError, BadZipFile, KeyError, OSError, TypeError, ValueError, subprocess.SubprocessError) as error:
        receipt['error'] = f'{type(error).__name__}: {error}'
    finally:
        # Main window handles archiving and slot cleanup; no remove/retry path here, even after exit.
        print(f'Retained for host: {root}')
        lease['publish'](root, result_path, (json.dumps(receipt, indent=2) + '\n').encode('utf-8'))
    print(f"{receipt['status']}: {result_path}")
    return 1 if receipt['status'] == 'FAIL' else 0


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--gradle-home', type=Path, required=True)
    parser.add_argument('--probe-jar', type=Path, required=True)
    parser.add_argument('--probe-sha256', required=True)
    parser.add_argument('--release', choices=FROZEN, default='r94')
    parser.add_argument('--mode', choices=MODES, default='frozen')
    parser.add_argument('--candidate', type=Path)
    parser.add_argument('--candidate-sha256')
    parser.add_argument('--launch', metavar='LABEL', help='main host only; omit for a read-only preflight')
    try:
        raise SystemExit(host(parser.parse_args()))
    except (BadZipFile, KeyError, OSError, ValueError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')
