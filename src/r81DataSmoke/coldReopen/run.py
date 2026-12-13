"""Inspect the R87 save or, only with main-window authorization, run the R88 reader."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import stat
import struct
import subprocess
import time
from uuid import uuid4
from zipfile import ZipFile

C = runpy.run_path(str(Path(__file__).resolve().with_name('contract.py')))
BASE, CONTRACT, R81, VALIDATION, SCRATCH, RECEIPTS, HERE = (
    C[k] for k in ('BASE', 'CONTRACT', 'R81', 'VALIDATION', 'SCRATCH', 'RECEIPTS', 'HERE'))
require, sha, strict = (C[k] for k in ('require', 'sha', 'strict'))
SLOT, STOCK = R81['SLOT'], R81['STOCK']
READER = 'rb-r88-data-cold-srg.jar'
READER_CLASS = 'local/rb112/r88cold/R88Reader.class'
TRACE = 'r88-cold-trace.json'
MANIFEST = 'META-INF/MANIFEST.MF'
MAPPING = VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
MAPPED_SHA = '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38'
STOCK_MANIFEST_SHA = '56dac2e1caa872d7e37a7b5523056cd812dca94f912ad2bd652817bee60edca4'
BUILD_LIBS = (
    ('net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar', '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'),
    ('com.google.guava/guava/21.0', 'guava-21.0.jar', '972139718abc8a4893fa78cba8cf7b2c903f35c97aaf44fa3031b0669948b480'),
    ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar', 'c6221763bd79c4f1c3dc7f750b5f29a0bb38b367b81314c4f71896e340c40825'),
    ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar', 'c8c33e7e8e05496dae69cf0caac8c3092cffd937a164526e92922d2d566d0a55'),
    ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar', 'fd5ad66cdd0a496d281b26c699f4511da7c3f95083659ebb7bae22dab876581a'),
    ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar', 'c8a095123be93c59d4ac29e4a0616495b3d479ac65913cb719a81ee583e9dfcd'),
    ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar', '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f'),
    ('it.unimi.dsi/fastutil/7.1.0', 'fastutil-7.1.0.jar', 'c266701bd7a4a2c36285862c1e682ccb7b5cb5b380d0de9bb1b34becf9e1c065'),
    ('com.google.code.findbugs/jsr305/3.0.2', 'jsr305-3.0.2.jar', '766ad2a0783f2687962c8ad74ceecc38a28b9f72a2d085ee438b7813e928d0c7'),
)
MODS = R81['MODS'] | {'reader': READER}  # Frozen writer remains installed but is never enabled.
# The shared transport hard-links only the key 'ffd'; alias it to get an independent staged copy.
COPY_MODS = {('ffd_copy' if k == 'ffd' else k): v for k, v in MODS.items()}
EXPECTED = BASE['EXPECTED'] + (struct.error, OverflowError)


def plain_dir(path):
    require(path.is_absolute() and path.resolve(strict=True) == path and path.is_dir()
            and not (getattr(path.lstat(), 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
            f'Expected an existing ordinary absolute directory: {path}')
    return path


def cache_dir(path):
    # This is an input root, not a Gradle home for any subprocess. Never infer it from the environment.
    require(not any(path.is_relative_to(p) or p.is_relative_to(path) for p in (SCRATCH, RECEIPTS, HERE / 'build')),
            'Keep the cache separate from the slot, receipts and compiler output')
    return plain_dir(path)


def cache_file(cache, path):
    require(path.is_relative_to(cache) and path.resolve(strict=True) == path and path.is_file()
            and not (getattr(path.lstat(), 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT),
            f'Unexpected cache file: {path}')
    return path


def runtime_cache(cache, installer):
    # Mirror the shared stock resolver only for a read-only check; organize() itself stages DLLs in the slot.
    root = cache / 'caches/forge_gradle'
    minecraft = root / 'minecraft_repo/versions/1.12.2'
    manifest = BASE['read'](cache_file(cache, minecraft / 'version.json'), 128 * 1024)
    require(sha(manifest) == STOCK_MANIFEST_SHA, 'Wrong stock Minecraft 1.12.2 manifest')
    stock = strict(manifest)
    with ZipFile(installer) as jar:
        forge = strict(jar.read('version.json'))
    require(stock['id'] == '1.12.2' and forge['id'] == '1.12.2-forge-14.23.5.2859', 'Wrong stock runtime')

    def confirm(path, digest):
        require(re.fullmatch(r'[0-9a-f]{40}', digest) and STOCK['sha'](cache_file(cache, path), 'sha1') == digest,
                f'Wrong stock runtime input: {path}')

    confirm(minecraft / 'client.jar', stock['downloads']['client']['sha1'])
    forge_coords = set()
    for lib in forge['libraries']:
        maven, name = STOCK['forge_coordinate'](lib)
        forge_coords.add(':'.join(lib['name'].split(':')[:2]))
        if lib['name'] == 'net.minecraftforge:forge:1.12.2-14.23.5.2859':
            name = name.removesuffix('.jar') + '-universal.jar'
        digest = lib['downloads']['artifact']['sha1']
        cache_file(cache, STOCK['cached_jar'](cache, maven, name, digest))
    native_count = library_count = 0
    for lib in stock['libraries']:
        if not STOCK['windows_entry'](lib) or ':'.join(lib['name'].split(':')[:2]) in forge_coords:
            continue
        if 'natives' in lib:
            classifier = lib['natives']['windows'].replace('${arch}', '64')
            cache_file(cache, STOCK['stock_cached_jar'](cache, lib['downloads']['classifiers'][classifier]))
            native_count += 1
        if 'artifact' in lib['downloads']:
            cache_file(cache, STOCK['stock_cached_jar'](cache, lib['downloads']['artifact']))
            library_count += 1
    assets = root / 'assets'
    index = stock['assetIndex']
    path = assets / 'indexes' / (index['id'] + '.json')
    confirm(path, index['sha1'])
    catalog = strict(BASE['read'](path, 512 * 1024))
    require(not catalog.get('virtual') and not catalog.get('map_to_resources'), 'Refusing a writable/legacy asset tree')
    digests = {row['hash'] for row in catalog['objects'].values()}
    for digest in digests:
        require(re.fullmatch(r'[0-9a-f]{40}', digest), 'Malformed asset hash')
        confirm(assets / 'objects' / digest[:2] / digest, digest)
    return {'minecraft_manifest_sha256': STOCK_MANIFEST_SHA, 'forge_libraries': len(forge_coords),
            'minecraft_libraries': library_count, 'native_jars': native_count, 'asset_objects': len(digests)}


def verify_jar(path, digest):
    require(path.is_absolute() and not path.is_relative_to(SCRATCH) and path.resolve(strict=True) == path,
            'Use an external, fixed reader JAR')
    R81['pin'](path, digest)
    with ZipFile(path) as jar:
        names = jar.namelist()
        classes = [n for n in names if n != MANIFEST]
        require(READER_CLASS in names and len(set(names)) == len(names)
                and all(re.fullmatch(r'local/rb112/r88cold/R88Reader(?:\$[A-Za-z0-9_]+)?\.class', n) for n in classes)
                and jar.read(MANIFEST) == b'Manifest-Version: 1.0\r\n\r\n'
                and all(jar.read(n).startswith(bytes.fromhex('cafebabe00000034')) for n in classes), 'Not the private Java 8 reader')
        main = jar.read(READER_CLASS)
        require(all(token in main for token in (b'rbr88datacoldreopen', b'func_71371_a', b'func_189515_b')),
                'Reader must be the SRG JAR, not the development JAR')


def build(args, paths):
    cache = cache_dir(args.cache)
    builds = HERE / 'build'
    out = args.out_dir
    require(out.is_absolute() and out.parent == builds and re.fullmatch(r'r88-cold-[a-z0-9-]+', out.name),
            "Use a new r88-cold-* child of the reader source directory's ignored build/")
    require(MAPPING.resolve(strict=True) == MAPPING, 'Use the frozen MCP-to-SRG map outside the slot')
    R81['pin'](MAPPING, MAPPING_SHA)
    mapped_version = R81['MAPPED_FORGE']
    mapped = (cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / mapped_version /
              f'forge-{mapped_version}.jar').resolve(strict=True)
    libs = [STOCK['cached_jar'](cache, coord, name) for coord, name, _ in BUILD_LIBS]
    for path, digest in zip([mapped, *libs], [MAPPED_SHA, *(row[2] for row in BUILD_LIBS)]):
        require(path.is_relative_to(cache), f'Cache input resolves outside the named cache: {path}')
        R81['pin'](path, digest)
    special, *libraries = libs
    cp = [mapped, paths['port'], paths['ffd'], *libraries]
    builds.mkdir(exist_ok=True)
    plain_dir(builds)
    out.mkdir()  # Exclusive; do not reuse a build directory.
    classes, home, tmpdir = (out / n for n in ('classes', 'home', 'tmp'))
    for folder in (classes, home, tmpdir):
        folder.mkdir()
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmpdir)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {k: v for k, v in os.environ.items() if k.upper() not in drop} | isolated
    java = BASE['JAVA'].resolve(strict=True)
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmpdir}', f'-Duser.home={home}']
    opts = {'cwd': out, 'env': env, 'timeout': 90, 'check': True}
    version = subprocess.run([str(java), *flags, '-version'], capture_output=True, **opts).stderr
    require(b'version "1.8.0_202"' in version and b'64-Bit' in version, 'Use Java 8u202 x64')
    subprocess.run([str(java.with_name('javac.exe')), *['-J' + flag for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                    '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), str(HERE / 'R88Reader.java')], **opts)
    mcp, srg, result = (out / n for n in ('mcp.jar', 'srg-raw.jar', READER))
    R81['write_zip'](mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, [special, *cp])), 'net.md_5.specialsource.SpecialSource',
                    '--live', '-i', str(mcp), '-o', str(srg), '-m', str(MAPPING)], **opts)
    with ZipFile(srg) as jar:
        R81['write_zip'](result, {n: jar.read(n) for n in jar.namelist() if n.endswith('.class')}
                         | {MANIFEST: b'Manifest-Version: 1.0\r\n\r\n'})
    digest = sha(result.read_bytes())
    verify_jar(result, digest)
    print(f'R88_BUILT_SRG {digest} {result}')


def pack_files(world):
    directory = plain_dir(world / 'datapacks')
    files = {}
    for path in directory.iterdir():
        require(path.resolve(strict=True) == path and path.is_file(), f'Unexpected pack entry: {path}')
        files[path.name] = sha(BASE['read'](path, 32 * 1024))
    return files


def restore(profile, paths, proof, checkpoint, members):
    world = profile / 'saves' / C['WORLD']
    world.mkdir(parents=True)  # No writes into an existing save.
    for name, raw in members.items():
        target = world.joinpath(*name.split('/'))
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open('xb') as handle:
            handle.write(raw)
    for name in ('data/advancements', 'data/functions'):
        world.joinpath(*name.split('/')).mkdir()
    C['check_packset'](checkpoint['reader_packs'], pack_files(world))
    proof['before'] = BASE['saved_world'](profile, C['WORLD'])
    require(proof['before'] == checkpoint['save'], 'The new slot save is not the archived Anvil copy')
    with ZipFile(paths['probe']) as jar:
        prefix = R81['PACKAGE']
        for name in R81['fixtures']():
            if name.startswith(prefix + 'resourcefulbees/'):
                target = profile / 'config' / name.removeprefix(prefix)
                target.parent.mkdir(parents=True, exist_ok=True)
                with target.open('xb') as handle:
                    handle.write(jar.read(name))
    with (profile / '.rb-r88-cold').open('xb') as marker:
        marker.write((proof['run'] + '\n').encode('ascii'))


def destinations(name):
    require(re.fullmatch(r'r88-data-cold-ffd171-[a-z0-9-]+\.json', name), 'Use a new r88-data-cold-ffd171-*.json receipt name')
    path = plain_dir(RECEIPTS) / name
    return path, path.with_name(path.stem + '-trace.json')


def require_new_save(before, after):
    require(before.keys() <= after.keys() and all(re.fullmatch(r'[0-9a-f]{64}', h) for h in after.values())
            and before['level.dat'] != after['level.dat'], 'Missing new level.dat or one of the original regions after reader stop')


def asset_view(profile, assets):
    # Stock 1.12.2 reads objects/indexes but gives SkinManager a writable assets/skins path.
    # Junctions project only the two read trees; never point --assetsDir at the shared cache.
    from _winapi import CreateJunction

    private = plain_dir(profile) / 'assets'
    sources = {name: plain_dir(assets / name) for name in ('indexes', 'objects')}
    private.mkdir()
    for name, target in sources.items():
        link = private / name
        CreateJunction(str(target), str(link))
        require(link.is_junction() and link.resolve(strict=True) == target, f'Wrong asset view: {link}')
    return private


def launch_private(*args, **kwargs):
    # Adapt the stock transport only in this invocation, without editing the frozen launcher.
    original_organize, original_write = STOCK['organize'], STOCK['write_json']

    def organize(cache, installer, profile):
        cp, natives, assets, index, forge = original_organize(cache, installer, profile)
        for path in cp:
            cache_file(cache, path)
        require(assets == cache / 'caches/forge_gradle/assets', 'Unexpected stock asset root')
        return cp, natives, asset_view(profile, assets), index, forge

    def write_spec(path, spec):
        # Vanilla also uses explicit Proxy objects, which bypass the transport's JVM proxy properties.
        original_write(path, spec | {'args': [*spec['args'], '--proxyHost', '127.0.0.1', '--proxyPort', '0']})

    STOCK.update(organize=organize, write_json=write_spec)
    try:
        BASE['launch'](*args, **kwargs)
    finally:
        STOCK.update(organize=original_organize, write_json=original_write)


def launch(args, paths, checkpoint, members):
    require(args.main_window_owns_slot and os.name == 'nt', 'Only the main window may authorize the Windows single slot')
    receipt, trace = destinations(args.receipt)
    require(not any(os.path.lexists(p) for p in (receipt, trace)), 'Do not overwrite any receipt')
    cache = cache_dir(args.cache)
    verify_jar(args.reader_jar, args.reader_sha256)
    cache_proof = runtime_cache(cache, paths['installer'])
    paths = paths | {'reader': args.reader_jar}
    pins = C['PINS'] | {'reader': args.reader_sha256}
    root, _ = SLOT['reserve_runtime'](plain_dir(SCRATCH))
    proof = {'schema': C['SCHEMA'], 'run': uuid4().hex, 'writer': checkpoint, 'sha256': pins,
             'status': 'FAIL', 'launch_attempted': False, 'exit_code': None, 'cache': cache_proof,
             'start_ms': time.time_ns() // 1_000_000}
    try:
        launch_private(root, cache, pins | {'ffd_copy': pins['ffd']}, paths | {'ffd_copy': paths['ffd']},
                       proof, staged=COPY_MODS,
                       configure=lambda profile, mods, run: restore(profile, mods, run, checkpoint, members),
                       switches=lambda profile, run: ['-Drb.r81Data.enabled=false', '-Drb.r88Cold.enabled=true',
                                                      f'-Drb.r88Cold.run={run}',
                                                      f'-Drb.r88Cold.profile={profile}'])
        proof['end_ms'] = time.time_ns() // 1_000_000
        proof['desktop'] = SLOT['log_tail'](root / 'desktop.txt')
        profile = root / 'client'
        raw = BASE['read'](profile / TRACE, 64 * 1024)
        CONTRACT['publish'](root, trace, raw)
        proof['trace'] = {'path': trace.name, 'sha256': sha(raw)}
        C['verify_reader'](strict(raw), checkpoint, proof['run'], proof['desktop'], proof['exit_code'],
                           proof['start_ms'], proof['end_ms'])
        proof['reader_packs'] = pack_files(profile / 'saves' / C['WORLD'])
        C['check_packset'](checkpoint['reader_packs'], proof['reader_packs'])
        proof['after'] = BASE['saved_world'](profile, C['WORLD'])
        require_new_save(proof['before'], proof['after'])
        require({p.name for p in (profile / 'mods').iterdir()} == set(MODS.values()), 'Unexpected staged mod')
        for key, path in paths.items():
            R81['pin'](path, pins[key])
        for key, name in MODS.items():
            R81['pin'](profile / 'mods' / name, pins[key])
        proof['status'] = 'PASS_COLD_REOPEN'
    except EXPECTED as error:
        proof['error'] = f'{type(error).__name__}: {error}'
        proof['desktop'] = SLOT['log_tail'](root / 'desktop.txt')
        proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', 10000)
    CONTRACT['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
    # Only the main window can decide when to reclaim a slot, including on success.
    print(f"{proof['status']} {receipt}; slot retained: {root}")
    return 0 if proof['status'] == 'PASS_COLD_REOPEN' else 1


def verify(args, checkpoint):
    receipt, trace = destinations(args.receipt)
    verify_jar(args.reader_jar, args.reader_sha256)
    require(all(path.resolve(strict=True) == path and path.is_file() for path in (receipt, trace)), 'Not an external reader receipt')
    proof = strict(BASE['read'](receipt, 64 * 1024))
    raw = BASE['read'](trace, 64 * 1024)
    require(proof['schema'] == C['SCHEMA'] and proof['status'] == 'PASS_COLD_REOPEN'
            and proof['writer'] == checkpoint and proof['sha256'] == (C['PINS'] | {'reader': args.reader_sha256})
            and proof['launch_attempted'] is True and proof['java_version'] == 'java version "1.8.0_202"'
            and proof['trace'] == {'path': trace.name, 'sha256': sha(raw)} and proof['before'] == checkpoint['save'],
            'Stale, failed, or unbound reader receipt')
    C['check_packset'](checkpoint['reader_packs'], proof['reader_packs'])
    require_new_save(proof['before'], proof['after'])
    C['verify_reader'](strict(raw), checkpoint, proof['run'], proof['desktop'], proof['exit_code'],
                       proof['start_ms'], proof['end_ms'])
    print(f'R88_READER_REPLAY_OK {receipt}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    subs = parser.add_subparsers(dest='action', required=True)
    subs.add_parser('inspect', help='Read-only R87 archive/Anvil and projected pack check; no slot or JVM')
    compiler = subs.add_parser('build', help='Offline Java 8 compilation/SRG remap only; no Minecraft')
    compiler.add_argument('--out-dir', type=Path, required=True)
    reader = subs.add_parser('run', help='Launch the one private client only after main-window authorization')
    reader.add_argument('--main-window-owns-slot', action='store_true', required=True)
    ready = subs.add_parser('ready', help='Check archive, compiled reader and stock cache without touching the slot')
    for sub in (compiler, reader, ready):
        sub.add_argument('--cache', type=Path, required=True, help='Explicit local cache root; existing input files are only read')
    replay = subs.add_parser('verify', help='Recheck an external R88 reader receipt without launching')
    for sub in (reader, ready, replay):
        sub.add_argument('--reader-jar', type=Path, required=True)
        sub.add_argument('--reader-sha256', type=CONTRACT['digest'], required=True)
    for sub in (reader, replay):
        sub.add_argument('--receipt', required=True)
    args = parser.parse_args()
    try:
        paths = C['inputs']()
        if args.action == 'build':
            build(args, paths)
            return 0
        checkpoint, members = C['archived'](paths)
        if args.action == 'inspect':
            print(json.dumps({'status': 'ARCHIVE_OK_NO_BOOT', 'launch_attempted': False, **checkpoint}, indent=2))
        elif args.action == 'ready':
            verify_jar(args.reader_jar, args.reader_sha256)
            cache = runtime_cache(cache_dir(args.cache), paths['installer'])
            print(json.dumps({'status': 'R88_READY_NO_BOOT', 'launch_attempted': False,
                              'reader_sha256': args.reader_sha256, **cache}))
        elif args.action == 'verify':
            verify(args, checkpoint)
        else:
            return launch(args, paths, checkpoint, members)
        return 0
    except EXPECTED as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
