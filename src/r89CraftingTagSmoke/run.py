"""Preflight, run in the one stock Forge slot, or replay a sealed workbench receipt."""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import stat
import sys
from uuid import uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
F = runpy.run_path(str(HERE / 'fixture.py'))  # Supports python -I -S -B with no sys.path changes.
BASE = runpy.run_path(str(HERE.parent / 'r67DataClient/run-release.py'))
STOCK, SLOT, LEASE, INPUTS, SCRATCH = (BASE[k] for k in ('STOCK', 'SLOT', 'CONTRACT', 'INPUTS', 'SCRATCH'))
require, pin, read, strict = (BASE[k] for k in ('require', 'pinned', 'read', 'strict_json'))
FORGE = '1.12.2-14.23.5.2859'
FFD_ID = '1.7.1:9983436'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': F['ARTIFACT']}
SCHEMA = 'rb-r89-crafting-tag-receipt/v1'
JAVA8 = bytes.fromhex('cafebabe00000034')
DATA = 'com/teamresourceful/resourcefulbees/data/'
ARCHIVE = {'trace': ('-trace.json', F['TRACE_LIMIT']), 'desktop': ('-desktop.txt', 16 * 1024),
           'client': ('-client.log', 8 * 1024 * 1024)}
RECEIPT_LIMIT = 64 * 1024


def pins(args):
    require((STOCK['FORGE'], STOCK['FFD_VERSION'], STOCK['FFD_FILE_ID'], STOCK['FFD_SHA256'], STOCK['FFD_FILE'])
            == (FORGE, '1.7.1', 9983436, FFD_SHA, STAGED['ffd']), 'Wrong stock Forge or official FFD 1.7.1 pin')
    return {'installer': LEASE['FORGE_SHA'], 'ffd': FFD_SHA, 'port': args.port_sha256, 'probe': args.probe_sha256}


def item_tag(id):
    return {'type': 'resourcefulbees:item_tag', 'tag': id}


def verify_port(jar, chains):
    names = jar.namelist()
    require(len(names) == len(set(names)) and not any(n.startswith(F['PACKAGE']) for n in names),
            'Use a separate frozen production Port, not a sidecar or combined archive')
    require(any(r.get('modid') == 'resourcefulbees' and r.get('mcversion') == '1.12.2' for r in strict(jar.read('mcmod.info'))),
            'Not the Forge 1.12.2 production Port')
    for name, markers in {
        'BeeTraitRuntime': (b'serverData', b'clientData', b'refreshOpenCrafting', b'func_75130_a'),
        'CraftingItemTagIngredient': (b'func_193365_a',),
        'WorldResourceView': (b'crafting_item_tags',),
    }.items():
        code = jar.read(DATA + name + '.class')
        require(code.startswith(JAVA8) and all(m in code for m in markers), 'Missing SRG production hook: ' + name)

    def recipe(id):
        return strict(jar.read('assets/resourcefulbees/recipes/' + id.split(':', 1)[1] + '.json'))

    def shape(id, row, pattern, keys, count):
        require(row.get('type') == 'minecraft:crafting_shaped' and row.get('pattern') == list(pattern) and row.get('key') == keys
                and output(row, id, count), 'Changed native shaped recipe: ' + id)

    def output(row, id, count):
        result = row.get('result', {})
        return result.get('item') == id and type(result.get('count', 1)) is int and result.get('count', 1) == count

    factories = strict(jar.read('assets/resourcefulbees/recipes/_factories.json'))
    require(factories['ingredients']['item_tag'] == DATA.replace('/', '.') + 'CraftingItemTagIngredient$Factory',
            'Wrong native item_tag factory')
    for id, pattern in F['SHAPES'].items():
        row = recipe(id)
        plank = row.get('key', {}).get('P')
        allowed = [item_tag('minecraft:planks')]
        if not chains:
            allowed.append({'type': 'forge:ore_dict', 'ore': 'plankWood'})  # Frozen R89 before R90 conversion.
        require(plank in allowed, 'Wrong production planks ingredient: ' + id)
        keys = {'W': item_tag('c:wax'), 'P': plank}
        if id == F['BEE_BOX']:
            keys['I'] = {'item': 'minecraft:iron_ingot'}
        shape(id, row, pattern, keys, F['RESULT_COUNTS'][id])
    button = recipe(F['BUTTON'])
    require(button.get('type') == 'minecraft:crafting_shapeless' and button.get('ingredients') == [{'item': F['PLANKS']}]
            and output(button, F['BUTTON'], 1), 'Changed native shapeless control')
    require(strict(jar.read('resourcefulbees-port/item-tags/c/tags/item/wax.json')) == {'values': [F['WAX'][0]]},
            'Wrong bundled c:wax baseline')
    if chains:
        shape(F['SIGN'], recipe(F['SIGN']), F['SIGN_SHAPE'], {'C': item_tag('c:chains'), 'W': {'item': F['PLANKS']}}, F['SIGN_COUNT'])
        require(strict(jar.read('resourcefulbees-port/item-tags/c/tags/item/chains.json')) == {'values': ['minecraft:iron_chain']},
                'Wrong bundled R90 c:chains baseline')


def verify_probe(jar):
    names = jar.namelist()
    packs = F['embedded_packs']()
    classes = {n for n in names if n.endswith('.class')}
    package = F['PACKAGE']
    require(len(names) == len(set(names)) and set(names) == classes | packs.keys() | {'META-INF/MANIFEST.MF'}
            and all(re.fullmatch(re.escape(package) + r'R89(?:CraftingTagProbe|Workbench|Resources)(?:\$[A-Za-z0-9]+)?\.class', n)
                    for n in classes), 'Not the isolated R89/R90 stock sidecar')
    require(all(jar.read(n).startswith(JAVA8) for n in classes), 'Expected Java 8 sidecar classes')
    for name, markers in {
        'R89CraftingTagProbe': (b'func_71371_a', b'func_175586_a', b'func_71556_a', F['TRACE_SCHEMA'].encode('ascii')),
        'R89Workbench': (b'field_75162_e', b'func_184996_a', F['SIGN'].encode('ascii')),
        'R89Resources$WireTap': (b'fml:packet_handler', b'crafting_item_tags', b'c:chains'),
    }.items():
        require(all(mark in jar.read(package + name + '.class') for mark in markers), 'Missing sidecar SRG path: ' + name)
    require(all(jar.read(n) == data for n, data in packs.items()), 'Wrong embedded sidecar pack bytes')


def outside_runtime(path):
    absolute = Path(os.path.abspath(path))
    require(not absolute.is_relative_to(SCRATCH), 'Run inputs must not name the single runtime slot')
    for entry in (*reversed(absolute.parents), absolute):
        status = entry.lstat()
        require(not stat.S_ISLNK(status.st_mode)
                and not getattr(status, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
                'Use a non-redirected stock input: ' + str(entry))
    return absolute


def check_stock_cache(cache, installer):
    # Read-only half of the R67 stock resolver. Never organize/extract an installation in preflight.
    fg = cache / 'caches/forge_gradle'
    mc = fg / 'minecraft_repo/versions/1.12.2'
    stock = strict(read(mc / 'version.json', RECEIPT_LIMIT))
    with ZipFile(installer) as jar:
        forge = strict(jar.read('version.json'))
    require(stock['id'] == forge['inheritsFrom'] == '1.12.2' and forge['id'] == '1.12.2-forge-14.23.5.2859'
            and forge['mainClass'] == 'net.minecraft.launchwrapper.Launch', 'Wrong stock launch manifest')
    require(STOCK['sha'](mc / 'client.jar', 'sha1') == stock['downloads']['client']['sha1'], 'Wrong cached vanilla client')
    asset = stock['assetIndex']
    require(STOCK['sha'](fg / 'assets/indexes' / (asset['id'] + '.json'), 'sha1') == asset['sha1'], 'Wrong cached asset index')
    for lib in forge['libraries']:
        coord, name = STOCK['forge_coordinate'](lib)
        if lib['name'] == 'net.minecraftforge:forge:' + FORGE:
            name = name.removesuffix('.jar') + '-universal.jar'
        STOCK['cached_jar'](cache, coord, name, lib.get('downloads', {}).get('artifact', {}).get('sha1'))
    overrides = {lib['name'].rsplit(':', 1)[0] for lib in forge['libraries']}
    for lib in stock['libraries']:
        if not STOCK['windows_entry'](lib) or lib['name'].rsplit(':', 1)[0] in overrides:
            continue
        if 'natives' in lib:
            STOCK['stock_cached_jar'](cache, lib['downloads']['classifiers'][lib['natives']['windows'].replace('${arch}', '64')])
        if 'artifact' in lib['downloads']:
            STOCK['stock_cached_jar'](cache, lib['downloads']['artifact'])


def available(args, expected):
    cache = outside_runtime(args.gradle_home)
    paths = {k: outside_runtime(p) for k, p in {'installer': INPUTS / 'forge-installer.jar', 'ffd': BASE['FFD'],
                                                 'port': args.port_jar, 'probe': args.probe_jar}.items()}
    require(cache.is_dir() and BASE['JAVA'].is_file() and BASE['LAUNCHER'].is_file(), 'Missing existing stock host inputs')
    for key, path in paths.items():
        pin(path, expected[key])
    with ZipFile(paths['port']) as port, ZipFile(paths['probe']) as probe:
        verify_port(port, args.chains)
        verify_probe(probe)
    check_stock_cache(cache, paths['installer'])
    return cache, paths


def configure(profile, paths, receipt):
    dest = profile / 'saves' / F['WORLD'] / 'datapacks' / F['PACKS'][0]
    dest.parent.mkdir(parents=True)
    with (profile / F['MARKER']).open('xb') as marker:
        marker.write((receipt['run'] + '\n').encode('ascii'))
    with ZipFile(paths['probe']) as jar, dest.open('xb') as stream:
        stream.write(jar.read(F['pack_member'](0, chains=receipt['chains'])))


def switches(profile, nonce, chains):
    prefix = '-Drb.r89CraftingTag.'
    return [prefix + item for item in ('enabled=true', 'run=' + nonce, 'profile=' + str(profile),
                                       'chains=' + ('true' if chains else 'false'))]


def receipt_name(name):
    if not re.fullmatch(r'r89-crafting-tag-[a-z0-9][a-z0-9-]{0,39}\.json', name):
        raise argparse.ArgumentTypeError('Use a fresh r89-crafting-tag-<label>.json name')
    return name


def result_paths(name):
    directory = SLOT['receipt_directory'](SCRATCH, None)
    require(directory == SCRATCH.with_name('receipts') and directory.is_dir(), 'Use the existing canonical receipts directory')
    receipt = directory / name
    return receipt, {key: receipt.with_name(receipt.stem + suffix) for key, (suffix, _) in ARCHIVE.items()}


def valid_save(saved):
    return isinstance(saved, dict) and 'level.dat' in saved and len(saved) > 1 and all(
        (key == 'level.dat' or re.fullmatch(r'region/r\.-?\d+\.-?\d+\.mca', key))
        and isinstance(digest, str) and re.fullmatch(r'[a-f0-9]{64}', digest) for key, digest in saved.items())


def digest_record(path, raw):
    return {'file': path.name, 'sha256': sha256(raw).hexdigest()}


def archive_evidence(root, outputs, receipt):
    sources = {'desktop': root / 'desktop.txt', 'client': root / 'client.log', 'trace': root / 'client' / F['TRACE']}
    # Publish raw logs and trace (even FAIL) before semantic checks. Never synthesize or amend a trace.
    files = receipt['evidence']
    data = {}
    for key, path in sources.items():
        require(path.is_file() and path.resolve(strict=True) == path, 'Missing or redirected native evidence: ' + key)
        raw = read(path, ARCHIVE[key][1])
        require(raw, 'Empty native evidence: ' + key)
        LEASE['publish'](root, outputs[key], raw)
        files[key] = digest_record(outputs[key], raw)
        data[key] = raw
    return data


def finish(root, receipt, evidence, paths, expected):
    require(type(receipt['exit_code']) is int and receipt['exit_code'] == 0, 'Native JVM did not exit normally')
    F['check_trace'](evidence['trace'], receipt['run'], chains=receipt['chains'])
    profile = root / 'client'
    saved = BASE['saved_world'](profile, F['WORLD'])
    require(valid_save(saved), 'Missing native level.dat and overworld Anvil region evidence')
    receipt['save_sha256'] = saved
    packs = profile / 'saves' / F['WORLD'] / 'datapacks'
    pack_hashes = F['pack_sha256'](chains=receipt['chains'])
    require({p.name for p in packs.iterdir()} == pack_hashes.keys(), 'Unexpected saved datapacks')
    for name, digest in pack_hashes.items():
        pin(packs / name, digest)
    receipt['pack_sha256'] = pack_hashes
    mods = profile / 'mods'
    require({p.relative_to(mods).as_posix() for p in mods.rglob('*') if p.suffix.lower() in {'.jar', '.zip'}} == set(STAGED.values()),
            'Unexpected staged mod archive')
    for key, path in paths.items():
        pin(path, expected[key])
    for key, name in STAGED.items():
        pin(mods / name, expected[key])
    receipt['inputs_unchanged'] = True


def run(args, expected, cache, paths):
    require(os.name == 'nt' and SCRATCH.resolve(strict=True) == SCRATCH, 'Use the canonical Windows runtime root')
    result, outputs = result_paths(args.receipt_name)
    require(not any(os.path.lexists(p) for p in (result, *outputs.values())), 'Receipt or evidence already exists')
    # The inherited atomic lease refuses an existing slot. Do not take over, remove or recycle it.
    root, _ = SLOT['reserve_runtime'](SCRATCH)
    receipt = {'schema': SCHEMA, 'run': uuid4().hex, 'forge': FORGE, 'ffd': FFD_ID, 'chains': args.chains,
               'sha256': expected, 'inputs': {key: str(path) for key, path in paths.items()}, 'status': 'FAIL', 'error': None,
               'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'inputs_unchanged': False,
               'disposition': 'retain', 'evidence': {}}
    try:
        try:
            BASE['launch'](root, cache, expected, paths, receipt, staged=STAGED, configure=configure,
                           switches=lambda profile, nonce: switches(profile, nonce, args.chains))
            witness = SLOT['log_tail'](root / 'desktop.txt', ARCHIVE['desktop'][1])
            receipt['child_exit_confirmed'] = LEASE['exit_witness'](receipt['exit_code'], witness)
            require(receipt['child_exit_confirmed'], 'Private JVM exit was not confirmed')
            evidence = archive_evidence(root, outputs, receipt)
            finish(root, receipt, evidence, paths, expected)
            receipt['status'] = 'PASS'
        except BASE['EXPECTED'] + (KeyboardInterrupt,) as error:
            receipt['error'] = f'{type(error).__name__}: {error}'
            receipt['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 12000)
        LEASE['publish'](root, result, (json.dumps(receipt, indent=2, ensure_ascii=False) + '\n').encode('utf-8'))
    finally:
        # Main window owns archive/cleanup on both outcomes; even on timeout do not touch the slot again.
        print(f'Retained for main window: {root}', file=sys.stderr)
    print(f"{receipt['status']}: {result}")
    return 0 if receipt['status'] == 'PASS' else 1


def verify(args, expected):
    result, outputs = result_paths(args.receipt_name)
    for path in (result, *outputs.values()):
        require(path.is_file() and path.resolve(strict=True) == path, 'Expected canonical archived evidence: ' + str(path))
    receipt = strict(read(result, RECEIPT_LIMIT))
    data = {key: read(path, ARCHIVE[key][1]) for key, path in outputs.items()}
    replay(receipt, data, outputs, expected, args.chains)
    print(f'PASS_REPLAY: {result}')
    return 0


def replay(receipt, data, outputs, expected, chains):
    require((receipt['schema'], receipt['status'], receipt['error'], receipt['sha256'], receipt['forge'], receipt['ffd'],
             receipt['disposition'], receipt['pack_sha256']) ==
            (SCHEMA, 'PASS', None, expected, FORGE, FFD_ID, 'retain', F['pack_sha256'](chains=chains))
            and receipt['chains'] is chains and valid_save(receipt['save_sha256'])
            and all(receipt[key] is True for key in ('launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
            and type(receipt['exit_code']) is int and receipt['exit_code'] == 0, 'Not a passing pinned native receipt')
    require(all(data.values()) and receipt['evidence'] == {key: digest_record(path, data[key]) for key, path in outputs.items()},
            'Archived native evidence hash changed')
    require(LEASE['exit_witness'](0, data['desktop'].decode('utf-8', 'replace')), 'Missing private JVM exit witness')
    F['check_trace'](data['trace'], receipt['run'], chains=chains)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='verb', required=True)
    for verb, help in (('preflight', 'read pinned inputs and stock cache; no JVM or slot'),
                       ('run', 'main window only: start in the canonical single slot, retain it'),
                       ('verify', 'cold-replay archived receipt and raw witnesses; no JVM or slot')):
        cli = sub.add_parser(verb, help=help)
        for role in ('port', 'probe'):
            cli.add_argument(f'--{role}-sha256', type=LEASE['digest'], required=True)
            if verb != 'verify':
                cli.add_argument(f'--{role}-jar', type=Path, required=True)
        cli.add_argument('--wax-only', dest='chains', action='store_false', help='skip the R90 chain overlay; use unchanged R89 wax layers')
        if verb != 'verify':
            cli.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
        if verb != 'preflight':
            cli.add_argument('--receipt-name', type=receipt_name, required=True)
    args = parser.parse_args()
    try:
        expected = pins(args)
        if args.verb == 'verify':
            return verify(args, expected)
        cache, paths = available(args, expected)
        if args.verb == 'preflight':
            print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'forge': FORGE, 'ffd': FFD_ID, 'chains': args.chains,
                              'sha256': expected, 'pack_sha256': F['pack_sha256'](chains=args.chains)}, indent=2))
            return 0
        return run(args, expected, cache, paths)
    except BASE['EXPECTED'] + (AttributeError,) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
