"""Forge-only input and archive checks. All helpers are offline; argv() only describes a command."""

from pathlib import Path
import os
import re
import runpy
import stat
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
MULTI = HERE.parent
LOOSE = MULTI.parent
C = runpy.run_path(str(MULTI / 'contract.py'))
R = runpy.run_path(str(LOOSE / 'terrainForgeRing/ring_runner.py'))
BASE = R['BASE']
need, sha, digest, fields = (C[key] for key in ('need', 'sha', 'digest', 'fields'))
VALIDATION = R['VALIDATION']
SLOT = VALIDATION / 'run' / BASE['SLOT']['SLOT']
PROFILE = SLOT / 'profile'
PREFIX = R['PREFIX']
JAR = 'rb-open-world-loose-bee-multiframe-forge.jar'
RESOURCE = 'META-INF/rb-loose-bee-multiframe.json'
REQUEST = 'rb/openworldloose/multiframe/FrameRequest'
IDENTITY = C['IDENTITY']
WORLD_SCHEMA = 'rb-open-world-loose-bee-multiframe-forge-platform/v1'
LAUNCH_SCHEMA = 'rb-open-world-loose-bee-multiframe-forge-launch/v1'
PROTOCOL = 'blind-terrain.protocol.json'  # pinned original parent protocol, no old terrain files
AUDIT_FILES = {PROTOCOL: 8192, 'launch.json': 32768, 'session.lock': 8}
EXIT_FIELDS = ('child_pid', 'child_exit_confirmed', 'jvm_exit')
FORGE = BASE['HEADLESS']['FORGE']
UNIVERSAL = f'forge-{FORGE}-universal.jar'
SERVER_CACHE = Path('caches/forge_gradle/mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar')
FORGE_CLASS_PATH_SHA = '4e50c2a65323989de3572673078a1be81b3b5adbb052737939066a633b6fe8e9'
FFD = VALIDATION / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
RETAINED = {name: pin for name, pin in R['UNCHANGED'].items()
            if name in ('META-INF/MANIFEST.MF', R['TWEAKER'], PREFIX + 'LocalJar.class', PREFIX + 'NativeSurface$ColumnAccess.class')}
CLASSES = {PREFIX + name + '.class' for name in ('BlindTerrain', 'ForgeTerrainScout', 'ForgeTerrainScout$1',
                                                 'ForgeTerrainScout$Capture', 'MultiFrameLane', 'NativeSurface')} | {
    REQUEST + suffix + '.class' for suffix in ('', '$1', '$Capture', '$Reader', '$Center', '$Column')}


def check_payload(entries):
    frame = C['read_frame']()
    need(entries.keys() == {*RETAINED, *CLASSES, RESOURCE}, 'Unexpected multiframe diagnostic payload')
    need(all(sha(entries[name]) == pin for name, pin in RETAINED.items()), 'Changed reviewed Forge sidecar support bytecode')
    need(entries[RESOURCE] == (MULTI / 'frame.json').read_bytes() and sha(entries[RESOURCE]) == C['FRAME_SHA'],
         'Wrong original frame resource bytes')
    need(all(entries[name][:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x34' for name in CLASSES), 'Expected Java 8 sidecar classes')
    boot, lane, native = (entries[PREFIX + name + '.class'] for name in ('ForgeTerrainScout', 'MultiFrameLane', 'NativeSurface'))
    need(all(token in boot for token in (b'exitJava', b'beginMarker', b'publish', b'func_72905_C')) and
         all(token in native for token in (b'FrameRequest', b'allows', b'forgeChunkLimit', b'func_186025_d',
                                            b'func_186026_b', b'func_177419_t')),
         'Missing multiframe runtime/SRG boundary')
    need(JAR.encode() in lane and frame['inputs_sha256']['forge']['rb'].encode() in lane and
         C['FRAME_SHA'].encode() in entries[REQUEST + '.class'], 'Missing fixed JAR/frame pins')


def stable(path):
    BASE['regular'](path)
    actual = path.resolve(strict=True)
    need(not actual.is_relative_to(SLOT.parent), 'Use stable inputs outside the runtime area')
    return actual


def forge_manifest(path):
    with ZipFile(path) as jar:
        text = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '')
    lines = [line.split(': ', 1)[1] for line in text.splitlines() if line.startswith('Class-Path: ')]
    need(len(lines) == 1, 'Missing the fixed Forge Class-Path')
    return lines[0]


def cached_library(path, cache, coordinate, filename):
    group, module, version = coordinate
    direct = cache / 'caches/forge_gradle/maven_downloader' / Path(*group.split('.'), module, version) / filename
    store = cache / 'caches/modules-2/files-2.1' / Path(group, module, version)
    return path == direct or (path.parent.parent == store and path.name == filename and
                              re.fullmatch(r'[0-9a-f]{1,40}', path.parent.name) is not None)


def classpath_layout(classpath, cache, header):
    need(type(header) is str and sha(header.encode('utf-8')) == FORGE_CLASS_PATH_SHA, 'Wrong pinned Forge Class-Path')
    names = [s for s in header.split() if s != 'minecraft_server.1.12.2.jar']
    need(len(classpath) == len(names) + 3 and len(set(classpath)) == len(classpath), 'Wrong Forge classpath size/order')
    need(cached_library(classpath[1], cache, ('net.minecraftforge', 'forge', FORGE), UNIVERSAL) and
         classpath[2] == cache / SERVER_CACHE, 'Forge or vanilla server outside the fixed cache layout')
    for entry, path in zip(names, classpath[3:], strict=True):
        _, *group, module, version, file = entry.split('/')
        need(cached_library(path, cache, ('.'.join(group), module, version), file), f'Wrong cached library: {path}')


def preflight(frame, port, ffd, probe, cache, probe_pin):
    port, ffd, probe = map(stable, (port, ffd, probe))
    cache = cache.resolve(strict=True)
    need(cache.is_dir() and not cache.is_relative_to(SLOT.parent), 'Use the existing external Gradle cache (no Gradle invocation)')
    pins = frame['inputs_sha256']['forge'] | {'probe': probe_pin, 'protocol': C['BASE_PROTOCOL_SHA']}
    engine = [stable(path) for path in BASE['HEADLESS']['server_classpath'](cache, probe)]
    header = forge_manifest(engine[1])
    classpath_layout(engine, cache, header)
    module_cache = cache / 'caches/modules-2/files-2.1'
    for library in engine[1:]:
        if library.is_relative_to(module_cache):
            # Gradle drops leading zeroes in this SHA-1 directory name.
            need(BASE['STOCK']['sha'](library, 'sha1') == library.parent.name.zfill(40), f'Corrupt cached library: {library}')
    paths = dict(rb=port, ffd=ffd, probe=probe, forge=engine[1], vanilla_server=engine[2], protocol=BASE['PROTOCOL'])
    BASE['check_inputs'](paths, pins)
    BASE['REF']['check_protocol']()
    with ZipFile(port) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '').replace('\n ', '')
        need('FMLCorePlugin: com.teamresourceful.resourcefulbees.core.HoneyBoatCorePlugin' in manifest.splitlines() and
             not any(name.startswith((PREFIX, REQUEST, 'xy177/', 'net/minecraft/')) or name == RESOURCE for name in jar.namelist()),
             'Expected the fixed standalone production port, not a repacked diagnostic')
    with ZipFile(probe) as jar:
        check_payload(R['payload'](jar))
    return paths, engine, header


def archive_path(value):
    need(type(value) is str and 0 < len(value) <= 2048 and not any(ord(ch) < 32 or ch == os.pathsep for ch in value),
         'Malformed archived launch path')
    path = Path(value)
    need(path.is_absolute() and re.fullmatch(r'[A-Za-z]:', path.drive) and str(path) == value and '..' not in path.parts,
         'Expected absolute normalized local Windows launch paths')
    return path


def argv(java, classpath, spec, run_id, probe_sha, log_config):
    """Exactly the staged JVM argv to bind in a future approved run; no subprocess here."""
    properties = dict(id=run_id, seedIndex=spec['seed_index'], band=spec['band'], probeSha=probe_sha)
    return [str(java), '-XX:-UsePerfData', f'-Djava.io.tmpdir={SLOT / "tmp"}', f'-Duser.home={SLOT / "home"}',
            '-Xmx2048m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
            '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Dlog4j.configurationFile={log_config.as_uri()}',
            *(f'-Drb.forgeTerrainMulti.{key}={value}' for key, value in properties.items()),
            '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
            '--tweakClass', BASE['PACKAGE'] + '.launch.TerrainTweaker', '--gameDir', str(PROFILE)]


def staged_paths(classpath):
    return dict(rb=PROFILE / 'mods' / BASE['PORT'], ffd=PROFILE / 'mods' / BASE['FFD'],
                probe=PROFILE / JAR, forge=classpath[1], vanilla_server=classpath[2], protocol=PROFILE / PROTOCOL)


def check_launch(raw, spec, rec):
    launch = C['decode'](raw, AUDIT_FILES['launch.json'], 'archived Forge launch')
    fields(launch, (*EXIT_FIELDS, 'schema', 'cwd', 'argv', 'gradle_home', 'forge_class_path', 'inputs',
                    'jvm_log_sha256'), 'Forge launch')
    need(all(type(launch[k]) is type(rec[k]) and launch[k] == rec[k] for k in EXIT_FIELDS) and
         launch['jvm_log_sha256'] == rec['files']['jvm.log'], 'Captured Forge child PID, exit or merged log disagrees')
    inputs = rec['inputs_sha256']
    need(launch['schema'] == LAUNCH_SCHEMA and launch['cwd'] == str(PROFILE), 'Wrong staged Forge profile')
    command = launch['argv']
    need(type(command) is list and len(command) == 25 and all(type(arg) is str for arg in command) and
         command.count('-cp') == 1, 'Expected the one bounded Forge launch argv')
    java = archive_path(command[0])
    need(java.name.lower() == 'java.exe' and not java.is_relative_to(SLOT.parent), 'Wrong Java executable')
    cp = [archive_path(entry) for entry in command[command.index('-cp') + 1].split(os.pathsep)]
    cache = archive_path(launch['gradle_home'])
    need(not cache.is_relative_to(SLOT.parent), 'Forge cache inside the runtime area')
    classpath_layout(cp, cache, launch['forge_class_path'])
    need(cp[0] == PROFILE / JAR, 'Diagnostic payload not on the staged classpath')
    need(command == argv(java, cp, spec, rec['run_id'], inputs['probe'], BASE['REPO'] / 'src/openWorldBeeSmoke/log4j2.xml'),
         'Forge JVM argv does not resolve this exact lane')
    pins = inputs | {'protocol': C['BASE_PROTOCOL_SHA']}
    paths = staged_paths(cp)
    fields(launch['inputs'], pins, 'before/after staged and engine inputs')
    for key, source in launch['inputs'].items():
        fields(source, ('path', 'before_sha256', 'after_sha256'), 'watched launch input')
        need(archive_path(source['path']) == paths[key] and source['before_sha256'] == pins[key] == source['after_sha256'],
             f'Wrong staged/cached provenance: {key}')


def world_regions(spec, candidate_count):
    chunks = C['chunk_set'](spec['centers_xz'][:candidate_count])
    return {f'region/r.{x >> 5}.{z >> 5}.mca' for x, z in chunks}


def replay(frame, spec, receipt_raw, files, pinset, pinset_sha):
    # Use one common replay on exactly the original bytes we inspect below; no rewritten raw data.
    seen = {}

    def bound(name, limit):
        seen[name] = files(name, limit)
        return seen[name]

    result = C['replay'](frame, spec, receipt_raw, bound, pinset['forge'])
    need(result['status'] in C['ACCEPTED'], 'FAILED is not a verified native terrain result')
    rec = C['decode'](receipt_raw, C['RECEIPT_LIMIT'], 'receipt')
    platform = C['decode'](seen['platform-receipt.json'], C['FILES']['platform-receipt.json'], 'Forge platform receipt')
    fields(platform, (*IDENTITY, *EXIT_FIELDS, 'schema', 'pinset_sha256', 'runtime', 'files', 'world_files'), 'Forge platform audit')
    C['check_identity'](platform, spec, result['run_id'])
    need(platform['schema'] == WORLD_SCHEMA and platform['pinset_sha256'] == pinset_sha and
         platform['runtime'] == {'path': str(SLOT), 'policy': 'discard_after_receipt'} and
         all(type(platform[k]) is type(rec[k]) and platform[k] == rec[k] for k in EXIT_FIELDS),
         'Forge audit pinset, slot or observed PID/exit mismatch')
    fields(platform['files'], AUDIT_FILES, 'original Forge audit files')
    audit = {}
    for name, limit in AUDIT_FILES.items():
        digest(platform['files'][name])
        data = files(name, limit)
        need(type(data) is bytes and 0 < len(data) <= limit and sha(data) == platform['files'][name], f'Changed Forge audit: {name}')
        audit[name] = data
    need(sha(audit[PROTOCOL]) == C['BASE_PROTOCOL_SHA'], 'Wrong archived parent protocol bytes')
    check_launch(audit['launch.json'], spec, rec)
    world = platform['world_files']
    lock = audit['session.lock']
    regions = world_regions(spec, result['candidate_count'])
    need(type(world) is dict and 'session.lock' in world and world.keys() <= regions | {'session.lock'} and
         len(lock) == 8 and int.from_bytes(lock, 'big', signed=True) > 0 and world['session.lock'] == sha(lock),
         'Unexpected world-write footprint/session lock')
    need(all(pin == sha(BASE['EMPTY_HEADER']) for name, pin in world.items() if name != 'session.lock'),
         'A world audit region is not an empty Anvil lookup header')
    return result | {'forge_platform_audit': 'REPLAYED', 'world_files': world}


def verify(receipt, pinset_path, pinset_sha):
    frame = C['read_frame']()
    pins = C['read_pinset'](pinset_path, pinset_sha)
    need(receipt.name == 'receipt.json', 'Expected the canonical lane receipt.json')
    receipt = receipt.absolute()
    for directory in (receipt.parent.parent, receipt.parent):
        C['plain'](directory, stat.S_ISDIR)
    need(stable(receipt) == receipt and receipt.is_relative_to(VALIDATION / 'receipts'),
         'Expected a canonical archive in validation receipts/')
    raw = C['read_file'](receipt, C['RECEIPT_LIMIT'])
    record = C['decode'](raw, C['RECEIPT_LIMIT'], 'receipt')
    spec = C['lane'](frame, 'forge', record['seed_index'], record['band'])
    need(receipt.parent.name == spec['lane_id'], 'Wrong Forge lane archive directory')
    result = replay(frame, spec, raw, lambda name, limit: C['read_file'](receipt.parent / name, limit), pins, pinset_sha)
    need(C['read_file'](receipt, C['RECEIPT_LIMIT']) == raw, 'Receipt changed during replay')
    return result
