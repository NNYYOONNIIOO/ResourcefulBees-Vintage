"""Build or run the R81 sidecar in the existing stock Forge validation slot."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import uuid4
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
BASE = runpy.run_path(str(HERE.parent / 'r67DataClient/run-release.py'))
STOCK, SLOT, CONTRACT, VALIDATION, INPUTS, SCRATCH = (
    BASE[k] for k in ('STOCK', 'SLOT', 'CONTRACT', 'VALIDATION', 'INPUTS', 'SCRATCH'))
require, pin, strict = (BASE[k] for k in ('require', 'pinned', 'strict_json'))
ARTIFACT = 'rb-r81-data-srg.jar'
PACKAGE = 'local/rb112/r81/'
MODS = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': ARTIFACT}
WORLD = 'rb112-r81-data'
STAGES = ('baseline', 'accepted', 'rejected')
PACKS = tuple(f'{i}0-r81-{stage}.zip' for i, stage in enumerate(STAGES))
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
MAPPED_FORGE = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
SCHEMA = 'rb-r81-data-receipt/v1'
DIAGNOSTIC = 'Resourceful Bees kept the previous server resources:'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def write_zip(stream, entries):
    with ZipFile(stream, 'w' if isinstance(stream, io.BytesIO) else 'x') as jar:
        for name, data in sorted(entries.items()):
            member = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            jar.writestr(member, data, compress_type=ZIP_DEFLATED)


def files(root, subpath):
    base = root / subpath
    result = {}
    require(base.is_dir(), f'Missing {base}')
    for p in sorted(base.rglob('*.json')):
        key = p.relative_to(root).as_posix()
        require(not p.is_symlink() and p.resolve(strict=True).is_relative_to(root), f'Unsafe fixture {p}')
        data = p.read_bytes()
        strict(data)
        result[key] = data
    require(result, f'Empty {base}')
    return result


def fixtures():
    cfg = HERE / 'fixtures/config'
    content = {PACKAGE + name: data for name, data in files(cfg, 'resourcefulbees').items()}
    for stage, name in zip(STAGES, PACKS):
        stream = io.BytesIO()
        write_zip(stream, files(HERE / 'fixtures/spawn' / stage, 'data') | {
            'pack.mcmeta': b'{"pack":{"pack_format":1,"description":"R81 spawn data witness"}}\n'})
        content[PACKAGE + 'packs/' + name] = stream.getvalue()
    return content


def verify_port(path):
    with ZipFile(path) as jar:
        require(not any(n.startswith(PACKAGE) for n in jar.namelist()), 'Probe must not ship in the production port')
        require(any(m.get('modid') == 'resourcefulbees' and m.get('mcversion') == '1.12.2'
                    for m in strict(jar.read('mcmod.info'))), 'Not the production port')
        require(b'func_73660_a' in jar.read('com/teamresourceful/resourcefulbees/beehouse/TileBeeHouse.class'), 'Expected reobfuscated production port')
        rb = jar.read('com/teamresourceful/resourcefulbees/ResourcefulBees.class')
        require(b'farmers_future_delight@[1.7.1,)' in rb, 'Expected the FFD 1.7.1 runtime floor')


def verify_probe(path):
    with ZipFile(path) as jar:
        embeds = fixtures()
        names = jar.namelist()
        classes = {n for n in names if n.endswith('.class')}
        require(len(names) == len(set(names)) and set(names) == classes | set(embeds) | {'META-INF/MANIFEST.MF'}, 'Unexpected sidecar entries')
        require(all(n.startswith(PACKAGE) and jar.read(n).startswith(bytes.fromhex('cafebabe00000034')) for n in classes), 'Expected private Java 8 class files only')
        require(all(jar.read(n) == data for n, data in embeds.items()), 'Probe fixtures do not match the checked-in inputs')
        main = jar.read(PACKAGE + 'R81Probe.class')
        require(b'func_71371_a' in main and b'func_71556_a' in main, 'Expected SRG integrated launcher and reload command')
        for name in ('R81Spawn', 'R81CombAndHoney'):
            require(PACKAGE + name + '.class' in classes, 'Missing registered observation lane ' + name)


def build(args):
    port = args.port_jar.resolve(strict=True)
    pin(port, args.port_sha256)
    verify_port(port)
    cache = args.gradle_home.resolve(strict=True)
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED_FORGE / f'forge-{MAPPED_FORGE}.jar').resolve(strict=True)
    lookup = STOCK['cached_jar']
    special = lookup(cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')
    cp = [mapped, port, STOCK['pinned_ffd'](BASE['FFD']), *(lookup(cache, c, f) for c, f in (
        ('com.google.guava/guava/21.0', 'guava-21.0.jar'), ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar'),
        ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar'), ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar'),
        ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar'), ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar'),
        ('it.unimi.dsi/fastutil/7.1.0', 'fastutil-7.1.0.jar'), ('com.google.code.findbugs/jsr305/3.0.2', 'jsr305-3.0.2.jar'),
    ))]
    root = VALIDATION / 'tmp'
    out = args.out_dir.resolve()
    require(root.resolve(strict=True) == root and out.is_relative_to(root) and out != root and not out.exists(), 'Use a fresh artifact directory under the existing validation tmp')
    classes, temp, home = (out / n for n in ('classes', 'tmp', 'home'))
    for folder in (classes, temp, home):
        folder.mkdir(parents=True)
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | isolated
    java = BASE['JAVA'].resolve(strict=True)
    javac = java.with_name('javac.exe')
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    run = {'cwd': out, 'env': env, 'timeout': 90, 'check': True}
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, **run)
    require(b'version "1.8.0_202"' in version.stderr and b'64-Bit' in version.stderr, 'Use Java 8u202 x64')
    sources = sorted((HERE / 'java').rglob('*.java'))
    subprocess.run([str(javac), *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)),
                    '-d', str(classes), *map(str, sources)], **run)
    mcp, srg, probe = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', ARTIFACT))
    write_zip(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(args.mapping.resolve(strict=True))], **run)
    with ZipFile(srg) as jar:
        entries = {n: jar.read(n) for n in jar.namelist() if n.endswith('.class')}
    write_zip(probe, entries | fixtures() | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    verify_probe(probe)
    print(f'OFFLINE_SRG_OK {sha(probe.read_bytes())} {probe}')


def configure(profile, paths, receipt):
    pack_dir = profile / 'saves' / WORLD / 'datapacks'
    pack_dir.mkdir(parents=True)
    (profile / '.rb-r81-data').write_text(receipt['run'] + '\n', encoding='ascii', newline='\n')
    with ZipFile(paths['probe']) as jar:
        (pack_dir / PACKS[0]).write_bytes(jar.read(PACKAGE + 'packs/' + PACKS[0]))
        for name in fixtures():
            if not name.startswith(PACKAGE + 'resourcefulbees/'):
                continue
            target = profile / 'config' / name.removeprefix(PACKAGE)
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open('xb') as output:
                output.write(jar.read(name))


def switches(profile, nonce):
    prefix = '-Drb.r81Data.'
    return [prefix + 'enabled=true', prefix + 'run=' + nonce, prefix + 'profile=' + str(profile)]


def verify_trace(raw, nonce):
    data = strict(raw)
    require((data['status'], data['run'], data['world'], data['seed'], data['forge'], data['ffd'], data['transport']) ==
            ('COMPLETE', nonce, WORLD, 81011202, '14.23.5.2859', '1.7.1', 'integrated-local'), 'Wrong or incomplete stock witness')
    require(re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', data['player']) and data['detached'] is True and data['saves'] > 0, 'Missing save and close evidence')
    require([row['stage'] for row in data['spawn']] == ['baseline', 'accepted', 'retained'], 'Missing native spawn stages')
    baseline, accepted, retained = (row['candidates'] for row in data['spawn'])
    require(all(row['server_thread'] is True and row['tick'] > 0 for row in (baseline, accepted, retained)), 'Missing native world-thread observations')
    first = baseline['first_chunk']
    require((first['event'], first['forge_state'], first['tick']) == ('ChunkEvent.Load', 'SERVER_ABOUT_TO_START', 0), 'Missing first Overworld chunk event')
    validate_pool(first, baseline=True)
    validate_pool(baseline['site'], baseline=True)
    validate_pool(accepted['site'], baseline=False)
    require(baseline['site']['pos'] == accepted['site']['pos'] and baseline['site']['biome'] == accepted['site']['biome']
            and baseline['site']['native'] == accepted['site']['native'] and accepted['site'] == retained['site'], 'Wrong native pool or rollback')
    validate_content(data['content'])
    ok, rejected = data['reloads']
    require(ok == {'pack': PACKS[1], 'command_count': 1, 'vanilla_loot_refreshed': True, 'diagnostic': ''} and
            rejected['pack'] == PACKS[2] and rejected['vanilla_loot_refreshed'] is False and
            rejected['diagnostic'].startswith(DIAGNOSTIC) and 'r81_spawn:zzz_invalid' in rejected['diagnostic'] and
            'Unsupported registry minecraft:worldgen/biome' in rejected['diagnostic'], 'Missing native reload and rollback evidence')


def validate_pool(table, *, baseline):
    ender, coal = 'resourcefulbees:ender_bee', 'resourcefulbees:coal_bee'
    native, forge = table['native'], table['forge']
    omit = lambda rows: [row for row in rows if row[0] not in (ender, coal)]
    canaries = {row[0]: row[1:] for row in forge if row[0] in (ender, coal)}
    expected = {ender: [41, 2, 4], coal: [53, 2, 2]} if baseline else {ender: [67, 3, 3]}
    require(len(table['pos']) == 3 and len({row[0] for row in forge}) == len(forge) and
            omit(native) == omit(forge) and all(row[0] != ender for row in native) and canaries == expected,
            'Wrong committed Forge spawn rows')


def validate_content(data):
    hive, apiary, honey = (data[key] for key in ('hive', 'apiary', 'honey'))
    require(data['bee'] == 'resourcefulbees:r81_comb_worker_bee' and
            data['generated_recipe'] == 'resourcefulbees:hive/r81_comb_worker_bee_hive_output', 'Wrong registered bee or hive recipe')
    require(hive['tier'] == 2 and hive['released'] == hive['drops'] == 8 and hive['independent'] is True and
            hive['sample'] == {'item': 'minecraft:iron_pickaxe', 'count': 1, 'batch': 'r81-nest', 'serial': 9007199254740993,
                               'damage': 7, 'repair_cost': 3, 'custom_repair_cost': 0, 'unbreakable': True}, 'Wrong physical nest harvest')
    require(apiary['tier'] == 3 and apiary['released'] == 2 and apiary['slot'] == 1 and apiary['independent'] is True and
            apiary['extracted_counts'] == [3, 3] and apiary['sample'] == {'item': 'resourcefulbees:r81_lane_comb_honeycomb',
                'count': 3, 'batch': 'r81-apiary', 'serial': 9007199254740993}, 'Wrong native apiary inventory harvest')
    default, effect = honey['defaults'], honey['effects']
    require((default['food_gain'], default['use_ticks'], default['accepted_at_full']) == (1, 40, False) and
            (effect['food_gain'], effect['use_ticks'], effect['accepted_at_full'], effect['speed_ticks'], effect['speed_amplifier'],
             effect['haste_present'], effect['bottle_only']) == (4, 25, True, 300, 0, False, True), 'Wrong custom honey consumption or effects')
    fluid, solid = default['fluid'], default['solid']
    require((fluid['density'], fluid['viscosity'], fluid['temperature'], fluid['light'], fluid['bucket_mb'],
             solid['speed_factor'], solid['jump_factor']) == (1000, 1000, 300, 1, 1000, 0.4, 0.5), 'Wrong registered honey block or fluid defaults')
    require(data['tints'] == {'comb_item': '123abc', 'comb_block_item': '123abc', 'comb_block': '123abc',
                             'bee_egg': '155fad', 'bee_jar': '663399', 'default_honey_bottle': 'ffffff'}, 'Wrong registered tint responses')


def artifacts(args):
    pins = {'installer': CONTRACT['FORGE_SHA'], 'ffd': FFD_SHA, 'port': args.port_sha256, 'probe': args.probe_sha256}
    paths = {'installer': INPUTS / 'forge-installer.jar', 'ffd': BASE['FFD'], 'port': args.port_jar, 'probe': args.probe_jar}
    paths = {k: p.resolve(strict=True) for k, p in paths.items()}
    for k, path in paths.items():
        require(not path.is_relative_to(SCRATCH), 'Input archive resides in the shared slot')
        pin(path, pins[k])
    verify_port(paths['port'])
    verify_probe(paths['probe'])
    return pins, paths


def results(name):
    require(Path(name).name == name and re.fullmatch(r'[a-z0-9-]+\.json', name), 'Use a simple receipt filename')
    directory = SLOT['receipt_directory'](SCRATCH, None)
    require(directory.is_dir(), 'Use the established validation receipts')
    receipt = directory / name
    return receipt, receipt.with_name(receipt.stem + '-trace.json')


def replay(receipt, raw, trace_name, pins):
    require(isinstance(receipt, dict), 'Expected a receipt object')
    desktop = receipt.get('desktop')
    require(receipt.get('schema') == SCHEMA and receipt.get('status') == 'PASS'
            and receipt.get('launch_attempted') is True and type(receipt.get('exit_code')) is int
            and receipt['exit_code'] == 0 and receipt.get('error') is None
            and receipt.get('java_version') == 'java version "1.8.0_202"'
            and isinstance(desktop, str) and CONTRACT['exit_witness'](0, desktop), 'Not a successful closed Java 8u202 witness')
    require(receipt.get('sha256') == pins and receipt.get('trace') == {'path': trace_name, 'sha256': sha(raw)},
            'Archived input or trace hash mismatch')
    run = receipt.get('run')
    require(isinstance(run, str) and re.fullmatch(r'[0-9a-f]{32}', run), 'Invalid run identity')
    save = receipt.get('save')
    require(isinstance(save, dict) and 'level.dat' in save and len(save) >= 2 and all(
        (key == 'level.dat' or re.fullmatch(r'region/r\.-?[0-9]+\.-?[0-9]+\.mca', key))
        and isinstance(digest, str) and re.fullmatch(r'[0-9a-f]{64}', digest) for key, digest in save.items()),
        'No recorded native Anvil save evidence')
    verify_trace(raw, run)


def verify(args):
    pins, _ = artifacts(args)
    receipt, trace = results(args.receipt)
    for path in (receipt, trace):
        require(path.is_file() and not path.is_symlink() and path.resolve(strict=True) == path, 'Expected an archived result: ' + str(path))
    replay(strict(BASE['read'](receipt, 64 * 1024)), BASE['read'](trace, 64 * 1024), trace.name, pins)
    print(f'PASS_REPLAY {receipt}')
    return 0


def launch(args):
    receipt, trace = results(args.receipt)
    pins, paths = artifacts(args)
    if args.preflight:
        print('INPUTS_READY; slot', 'occupied' if (SCRATCH / SLOT['SLOT']).exists() else 'available')
        return 0
    require(os.name == 'nt' and SCRATCH.resolve(strict=True) == SCRATCH, 'Use the established Windows validation slot')
    require(not any(os.path.lexists(p) for p in (receipt, trace)), 'Do not overwrite a prior result')
    root, _ = SLOT['reserve_runtime'](SCRATCH)
    proof = {'schema': SCHEMA, 'run': uuid4().hex, 'sha256': pins, 'status': 'FAIL', 'exit_code': None, 'launch_attempted': False}
    try:
        BASE['launch'](root, args.gradle_home.resolve(strict=True), pins, paths, proof, staged=MODS, configure=configure, switches=switches)
        proof['desktop'] = SLOT['log_tail'](root / 'desktop.txt')
        require(proof['exit_code'] == 0 and CONTRACT['exit_witness'](0, proof['desktop']), 'The private JVM did not exit cleanly')
        profile = root / 'client'
        raw = BASE['read'](profile / 'r81-data-trace.json', 64 * 1024)
        CONTRACT['publish'](root, trace, raw)
        proof['trace'] = {'path': trace.name, 'sha256': sha(raw)}
        verify_trace(raw, proof['run'])
        proof['save'] = BASE['saved_world'](profile, WORLD)
        with ZipFile(paths['probe']) as jar:
            for name in PACKS:
                require((profile / 'saves' / WORLD / 'datapacks' / name).read_bytes() == jar.read(PACKAGE + 'packs/' + name), 'Staged pack bytes changed')
        require({p.name for p in (profile / 'mods').iterdir()} == set(MODS.values()), 'Unexpected staged mod archive')
        for k, path in paths.items():
            pin(path, pins[k])
        for k, name in MODS.items():
            pin(profile / 'mods' / name, pins[k])
        proof['status'] = 'PASS'
    except BASE['EXPECTED'] as error:
        proof['error'] = f'{type(error).__name__}: {error}'
        proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 10000)
    CONTRACT['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
    # Keep the one slot in place for the operator on both outcomes; never recurse into stale directories.
    print(f"{proof['status']} {receipt}")
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='action', required=True)
    action = {name: sub.add_parser(name) for name in ('build', 'run', 'verify')}
    for cli in action.values():
        cli.add_argument('--port-jar', type=Path, required=True)
        cli.add_argument('--port-sha256', type=CONTRACT['digest'], required=True)
    for name in ('build', 'run'):
        action[name].add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
    action['build'].add_argument('--out-dir', type=Path, required=True)
    action['build'].add_argument('--mapping', type=Path, required=True)
    for name in ('run', 'verify'):
        action[name].add_argument('--probe-jar', type=Path, required=True)
        action[name].add_argument('--probe-sha256', type=CONTRACT['digest'], required=True)
        action[name].add_argument('--receipt', required=True)
    action['run'].add_argument('--preflight', action='store_true')
    args = parser.parse_args()
    try:
        return {'build': build, 'run': launch, 'verify': verify}[args.action](args)
    except BASE['EXPECTED'] as problem:
        parser.exit(1, f'{type(problem).__name__}: {problem}\n')


if __name__ == '__main__':
    raise SystemExit(main())
