"""Forge platform boundary for the frozen R75 next frame; never owns or launches a JVM."""

from dataclasses import dataclass
import hashlib
from io import BytesIO
import os
from pathlib import Path
import re
import runpy
import stat
from zipfile import BadZipFile, ZipFile

import next_frame as N

C = N.C
HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
VALIDATION = REPO.parent.parent / 'work/forge-validation'
RUN_ROOT = VALIDATION / 'run'
SLOT = RUN_ROOT / 'rb-active-instance'
HEADLESS = runpy.run_path(str(REPO / 'src/sculkSmoke/run-release.py'))
STOCK = HEADLESS['STOCK']
LOG_CONFIG = REPO / 'src/openWorldBeeSmoke/log4j2.xml'
CONSOLE_LOG_SHA = '2bbe2f15db0ae9ec0e56035d84e131f4b945fbe88cc68e7753a8d5eee1be31b1'
FORGE = '1.12.2-14.23.5.2859'
SERVER_CACHE = Path('caches/forge_gradle/mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar')
FORGE_CLASS_PATH_SHA = '4e50c2a65323989de3572673078a1be81b3b5adbb052737939066a633b6fe8e9'
PORT_JAR = 'resourcefulbees-port.jar'
FFD_JAR = 'farmers-future-delight-9983436.jar'
PROBE_JAR = 'rb-r75-next-forge.jar'
PROBE_PACKAGE = 'com/teamresourceful/resourcefulbees/smoke/nextforge/'
PROBE_TWEAKER = 'launch/NextForgeTweaker'
JVM_MAIN = 'net.minecraft.launchwrapper.Launch'
TWEAKER = (PROBE_PACKAGE + PROBE_TWEAKER).replace('/', '.')
MANIFEST = 'META-INF/MANIFEST.MF'
JAVA_8_CLASS = b'\xca\xfe\xba\xbe\x00\x00\x00\x34'
JAVA_PINS = {
    'bin/java.exe': 'c2d63ebea9083233fd24d0b6f149655311592b17bff684e252b8e73b14809f47',
    'release': 'a532820381a9e74ad2b23589b8ce20cc61f7dd8d884ee8e79af856fc64711253',
    'jre/bin/server/jvm.dll': '8f45418f17cf57bc774aa91d69a26b99fbab9d68c3e17fc3db9f4bc1cff1d668',
    'jre/bin/java.dll': '673a929017fe33438e386db5c5084c628eefe7f6c635ca579cb78b4650004877',
    'jre/lib/amd64/jvm.cfg': '80847ed146dbc5a9f604b07ec887737fc266699abba266177b553149487ce9eb',
}
# Install metadata for the same local 2859 release supplies these SHA-1s. This
# also covers maven_downloader paths (which have no hashed directory name).
ENGINE_SHA1 = dict(line.split() for line in '''
asm-debug-all-5.2.jar 3354e11e2b34215f06dab629ab88e06aca477c19
launchwrapper-1.12.jar 111e7bea9c968cdb3d06ef4632bf7ff0824d0f36
jline-3.5.1.jar 51800e9d7a13608894a5a28eed0f5c7fa2f300fb
akka-actor_2.11-2.3.3.jar ed62e9fc709ca0f2ff1a3220daa8b70a2870078e
config-1.2.1.jar f771f71fdae3df231bcd54d5ca2d57f0bf93f467
scala-actors-migration_2.11-1.1.0.jar dfa8bc42b181d5b9f1a5dd147f8ae308b893eb6f
scala-compiler-2.11.1.jar 56ea2e6c025e0821f28d73ca271218b8dd04926a
scala-continuations-library_2.11-1.0.2_mc.jar 0e517c53a7e9acd6b1668c5a35eccbaa3bab9aac
scala-continuations-plugin_2.11.1-1.0.2_mc.jar f361a3283452c57fa30c1ee69448995de23c60f7
scala-library-2.11.1.jar 0e11da23da3eabab9f4777b9220e60d44c1aab6a
scala-parser-combinators_2.11-1.0.1.jar f05d7345bf5a58924f2837c6c1f4d73a938e1ff0
scala-reflect-2.11.1.jar 6580347e61cc7f8e802941e7fde40fa83b8badeb
scala-swing_2.11-1.0.1.jar b1cdd92bd47b1e1837139c1c53020e86bb9112ae
scala-xml_2.11-1.0.2.jar 7a80ec00aec122fba7cd4e0d4cdd87ff7e4cb6d0
lzma-0.0.1.jar 521616dc7487b42bef0e803bd2fa3faf668101d7
vecmath-1.5.2.jar 79846ba34cbd89e2422d74d53752f993dcc2ccaf
trove4j-3.0.3.jar 42ccaf4761f0dfdfa805c9e340d99a755907e2dd
maven-artifact-3.5.3.jar 7dc72b6d6d8a6dced3d294ed54c2cc3515ade9f4
jopt-simple-5.0.3.jar cdd846cfc4e0f7eefafc02c0f5dce32b9303aa2a
log4j-api-2.15.0.jar 4a5aa7e55a29391c6f66e0b259d5189aa11e45d0
log4j-core-2.15.0.jar ba55c13d7ac2fd44df9cc8074455719a33f375b9
log4j-slf4j18-impl-2.15.0.jar 88f72ad364bfc3a7cf43186fc17212f2b4bb8d97
'''.strip().splitlines())
EMPTY_ANVIL = bytes(8192)
WORLD_DIRS = {'data', 'data/functions', 'data/advancements', 'region', 'playerdata', 'structures'}
SCAN_ENTRIES, SCAN_DEPTH = 2048, 12
AUDIT_JSON = 'forge-audit.json'
AUDIT_LIMIT = 64 * 1024


@dataclass(frozen=True)
class InputFile:
    path: Path
    sha256: str
    stat: os.stat_result

    def identity(self):
        return {'path': str(self.path), 'sha256': self.sha256, 'bytes': self.stat.st_size}


@dataclass(frozen=True)
class Prepared:
    request_sha: str
    cache: Path
    java: tuple  # java.exe first, then the pinned JDK/JRE identity files
    engine: tuple  # stock Forge, vanilla and manifest libraries, excluding the staged probe
    rb: InputFile
    ffd: InputFile
    probe: InputFile
    logging: InputFile

    def inputs(self):
        return (self.rb, self.ffd, self.probe, self.logging, *self.java, *self.engine)


@dataclass(frozen=True)
class Staged:
    prepared: Prepared
    run: str
    world: Path
    dirs: tuple
    files: tuple
    argv: tuple
    env: tuple


def add_arguments(parser) -> None:
    for name in ('java', 'gradle-home', 'port-jar', 'ffd-jar', 'probe-jar'):
        parser.add_argument('--' + name, type=Path, required=True)


def absent(path):
    try:
        path.lstat()
    except FileNotFoundError:
        return True
    return False  # includes a dangling link


def ordinary(path, predicate):
    C.need(path.is_absolute() and '..' not in path.parts
           and (os.name != 'nt' or re.fullmatch(r'[A-Za-z]:', path.drive))
           and not any(ch in str(path) for ch in ('\r', '\n', '"', os.pathsep)),
           f'Expected an absolute local path: {path}')
    info = N.plain(path, predicate)
    C.need(path.resolve(strict=True) == path, f'Redirected path: {path}')
    return info


def stable_input(path, predicate):
    ordinary(path, predicate)
    C.need(not path.is_relative_to(RUN_ROOT), f'Input is not outside the runtime area: {path}')
    return path


def same_file(a, b):
    return (os.path.samestat(a, b) and a.st_size == b.st_size and a.st_mtime_ns == b.st_mtime_ns)


def fingerprint(path, *, expected=None, sha1=None, limit=N.JAR_LIMIT, private=False):
    before = ordinary(path, stat.S_ISREG)
    C.need(0 < before.st_size <= limit, f'Invalid input size: {path}')
    C.need(not private or before.st_nlink == 1, f'Staged output must not be a hard link: {path}')
    digest = hashlib.sha256()
    installer_digest = hashlib.sha1() if sha1 is not None else None
    with path.open('rb') as source:
        C.need(same_file(before, os.fstat(source.fileno())), f'Input replaced before reading: {path}')
        for block in iter(lambda: source.read(1024 * 1024), b''):
            C.need(source.tell() <= before.st_size, f'Input grew during read: {path}')
            digest.update(block)
            if installer_digest is not None:
                installer_digest.update(block)
        C.need(source.tell() == before.st_size, f'Input shortened during read: {path}')
    C.need(same_file(before, ordinary(path, stat.S_ISREG)), f'Input changed during read: {path}')
    actual = digest.hexdigest()
    C.need((expected is None or actual == expected)
           and (installer_digest is None or installer_digest.hexdigest() == sha1), f'Wrong artifact digest: {path}')
    return InputFile(path, actual, before)


def recheck(item, *, private=False):
    current = fingerprint(item.path, expected=item.sha256, limit=item.stat.st_size, private=private)
    C.need(same_file(current.stat, item.stat), f'File identity changed: {item.path}')


def read_private(path, limit):
    before = ordinary(path, stat.S_ISREG)
    C.need(before.st_nlink == 1, f'Output must not be a hard link: {path}')
    C.need(0 < before.st_size <= limit, f'Invalid output size: {path}')
    with path.open('rb') as source:
        C.need(same_file(before, os.fstat(source.fileno())), f'Output replaced before reading: {path}')
        raw = source.read(limit + 1)
    current = ordinary(path, stat.S_ISREG)
    C.need(len(raw) == before.st_size and same_file(before, current) and current.st_nlink == 1,
           f'Output changed during read: {path}')
    return raw


def checked_request(req):
    C.need(type(req) is dict and req.get('side') == 'forge', 'Expected a frozen Forge request')
    frame_id = N.frame_id_for_sha(req.get('frame_sha256'))
    C.digest(req['registration_sha256'], 'registration')
    inputs = req['inputs_sha256']
    C.fields(inputs, ('rb', 'probe', 'ffd', 'forge'), 'Forge request inputs')
    for name, value in inputs.items():
        C.digest(value, name)
    C.need(inputs['rb'] != N.R50_PORT and len(set(inputs.values())) == len(inputs), 'Need distinct, non-R50 inputs')
    # The common host independently validates the whole registration, including the other side.
    pins = {'forge_port': inputs['rb'], 'forge_probe': inputs['probe']}
    expected = N.request(N.frozen_frame(frame_id), req['registration_sha256'], pins, req['lane'])
    exact = C.encode(req)
    C.need(exact == C.encode(expected), 'Request changed from the frozen Forge lane')
    return exact


def manifest(archive):
    # Forge has a large signed manifest. Only its first section defines Class-Path.
    with archive.open(MANIFEST) as source:
        limit = 8192
        raw = source.read(limit + 1)
    main, separator, _ = raw.replace(b'\r\n', b'\n').partition(b'\n\n')
    C.need(separator or len(raw) <= limit, 'Oversized JAR manifest main section')
    rows = main.decode('utf-8').replace('\n ', '').splitlines()
    pairs = [line.split(': ', 1) for line in rows]
    C.need(rows and all(len(pair) == 2 for pair in pairs), 'Malformed manifest main section')
    output = {pair[0].lower(): pair[1] for pair in pairs}
    C.need(len(output) == len(rows), 'Duplicate manifest declarations')
    return output


def jar_entries(archive, limit):
    entries = archive.infolist()
    names = {entry.filename for entry in entries}
    C.need(0 < len(entries) <= limit and len({n.casefold() for n in names}) == len(entries),
           'Oversized or duplicate JAR entries')
    for info in entries:
        name = info.filename
        C.need(all(p and p not in ('.', '..') for p in name.removesuffix('/').split('/'))
               and not any(ch in name for ch in ('\\', ':', '\x00', '\r', '\n'))
               and not info.flag_bits & 1, 'Unsafe JAR entry')
    return names


def java_class(archive, name, tokens):
    C.need(0 < archive.getinfo(name).file_size <= 512 * 1024, f'Invalid class size: {name}')
    body = archive.read(name)
    C.need(body.startswith(JAVA_8_CLASS) and all(token in body for token in tokens),
           f'Expected packaged Java 8 SRG class: {name}')
    return body


def java_string_constants(body, wanted):
    """Read the named static-final String ConstantValue fields, not loose byte markers."""
    data = BytesIO(body)

    def read(size):
        value = data.read(size)
        C.need(len(value) == size, 'Truncated Forge probe class')
        return value

    def number(size=2):
        return int.from_bytes(read(size), 'big')

    read(8)  # java_class has already checked the Java 8 header.
    pool = [None] * number()
    sizes = {3: 4, 4: 4, 7: 2, 9: 4, 10: 4, 11: 4, 12: 4, 15: 3, 16: 2, 18: 4}
    index = 1
    while index < len(pool):
        tag = number(1)
        if tag == 1:
            pool[index] = read(number())  # relevant entries are ASCII, no MUTF-8 decoding needed
        elif tag == 8:
            pool[index] = number()  # CONSTANT_String -> CONSTANT_Utf8
        elif tag in (5, 6):
            read(8)
            index += 1  # long/double reserve a second constant-pool slot
            C.need(index < len(pool), 'Invalid wide Forge probe class constant')
        else:
            C.need(tag in sizes, 'Unknown Java 8 Forge probe constant-pool tag')
            read(sizes[tag])
        index += 1

    def entry(index, kind):
        C.need(0 < index < len(pool) and type(pool[index]) is kind, 'Invalid Forge probe class constant')
        return pool[index]

    read(6)  # access flags, this_class, and super_class
    read(2 * number())  # interfaces
    values = {}
    for _ in range(number()):
        flags, name, descriptor = number(), entry(number(), bytes), entry(number(), bytes)
        if name in wanted:
            C.need(flags & 0x0018 == 0x0018 and descriptor == b'Ljava/lang/String;' and name not in values,
                   'Expected an unambiguous static final Forge probe String pin')
            values[name] = None
        for _ in range(number()):
            attr, size = entry(number(), bytes), number(4)
            if name in wanted and attr == b'ConstantValue':
                C.need(size == 2 and values[name] is None, 'Invalid Forge probe ConstantValue')
                values[name] = entry(entry(number(), int), bytes)
            else:
                read(size)
    return values


def one_mod(archive, modid):
    C.need(archive.getinfo('mcmod.info').file_size <= 16 * 1024, 'Oversized mod metadata')
    rows = C.decode(archive.read('mcmod.info'), 16 * 1024, 'mod metadata')
    C.need(type(rows) is list and len(rows) == 1 and type(rows[0]) is dict
           and rows[0].get('modid') == modid and rows[0].get('mcversion') == '1.12.2', f'Wrong mod: {modid}')
    return rows[0]


def check_mod_jars(port, ffd, probe, frame_id):
    with ZipFile(port) as archive:
        attrs = manifest(archive)
        names = jar_entries(archive, 16384)
        C.need(attrs.get('fmlcoreplugin') == 'com.teamresourceful.resourcefulbees.core.HoneyBoatCorePlugin'
               and attrs.get('fmlcoreplugincontainsfmlmod') == 'true'
               and not set(attrs) & {'class-path', 'tweakclass', 'agent-class', 'premain-class', 'launcher-agent-class'}
               and not any(n.startswith(('com/teamresourceful/resourcefulbees/smoke/', 'xy177/', 'net/minecraft/'))
                           for n in names), 'Wrong standalone Port release manifest/payload')
        one_mod(archive, 'resourcefulbees')
        java_class(archive, 'com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class',
                   (b'func_70014_b', b'func_70037_a', b'func_70636_d'))
    with ZipFile(ffd) as archive:
        C.need(one_mod(archive, 'farmers_future_delight').get('version') == '1.7.1'
               and archive.getinfo('assets/farmers_future_delight/blockstates/sculk_catalyst.json').file_size > 0,
               'Expected FFD 1.7.1 (9983436) with the sculk catalyst')
    check_probe(probe, frame_id)


def check_probe(probe, frame_id='next'):
    frame_sha = N.frame_sha(frame_id).encode('ascii')
    namespace = N.design_namespace(frame_id).encode('ascii')
    required = {
        PROBE_TWEAKER: (b'net/minecraftforge/fml/common/launcher/FMLServerTweaker',
                        (PROBE_PACKAGE + 'NextForgeScout').replace('/', '.').encode('ascii')),
        'NextForgeScout': (b'exitJava', b'func_72905_C', PROBE_JAR.encode('ascii')),
        'NextRequest': (b'rb.r75.next.requestSha', b'rb.r75.next.run', b'request.json'),
        'NativeSurface': (b'func_177435_g', b'func_76605_m'),
        'NativeChunkGate': (),
        'ScoutEvidence': (N.MARK.encode('ascii'),),
        'ScoutFiles': (),
    }
    extras = ('ScoutFrame', 'ScoutLifecycle')
    allowed = '|'.join(map(re.escape, (*required, *extras)))
    pattern = re.compile(re.escape(PROBE_PACKAGE) + f'(?:{allowed})(?:\\$[A-Za-z0-9_]+)*\\.class')
    with ZipFile(probe) as archive:
        names = jar_entries(archive, 128)
        C.need(all(n == MANIFEST or (n.endswith('/') and (n == 'META-INF/' or (PROBE_PACKAGE + 'launch/').startswith(n)))
                   or pattern.fullmatch(n) for n in names), 'Unexpected next-frame Forge probe payload')
        if MANIFEST in names:
            attrs = manifest(archive)
            C.need(not set(attrs) & {'class-path', 'main-class', 'fmlcoreplugin', 'tweakclass', 'agent-class',
                                    'premain-class', 'launcher-agent-class'}, 'Unexpected probe manifest bootstrap')
        C.need(all(PROBE_PACKAGE + name + '.class' in names for name in required), 'Missing next-frame Forge probe classes')
        pinned_class = PROBE_PACKAGE + 'NextRequest.class'
        body = java_class(archive, pinned_class, required['NextRequest'])
        pins = java_string_constants(body, {b'FRAME_SHA', b'DESIGN_NAMESPACE'})
        C.need(pins.get(b'FRAME_SHA') == frame_sha, 'Forge probe frame SHA does not match request')
        if frame_id != 'next':
            C.need(all(PROBE_PACKAGE + name + '.class' in names for name in extras),
                   'Missing post-bootstrap Forge probe classes')
            required['NextForgeScout'] += (b'func_71261_m', b'ScoutLifecycle')
        # Only the original frozen probe lacks the generated class and explicit namespace field.
        if frame_id != 'next' or b'DESIGN_NAMESPACE' in pins or PROBE_PACKAGE + 'ScoutFrame.class' in names:
            C.need(pins.get(b'DESIGN_NAMESPACE') == namespace, 'Forge probe design namespace does not match request')
        provider = 'NativeSurface$ProviderAccess'
        C.need(PROBE_PACKAGE + provider + '.class' in names, 'Missing native provider adapter')
        for name in names:
            if name.endswith('.class') and name != pinned_class:
                relative = name[len(PROBE_PACKAGE):].removesuffix('.class')
                tokens = ((b'func_177419_t', b'func_186025_d', b'func_186026_b') if relative == provider
                          else required.get(relative, ()))
                body = java_class(archive, name, tokens)
                if relative == 'ScoutFrame':
                    C.need(java_string_constants(body, set(pins)) == pins, 'Generated Forge probe constants disagree')


def cache_location(cache, path, coordinate, filename):
    group, module, version = coordinate
    direct = cache / 'caches/forge_gradle/maven_downloader' / Path(*group.split('.'), module, version) / filename
    store = cache / 'caches/modules-2/files-2.1' / Path(group, module, version)
    return path == direct or (path.parent.parent == store and path.name == filename
                              and re.fullmatch(r'[0-9a-f]{1,40}', path.parent.name) is not None)


def check_forge_siblings(forge):
    # Java expands the Forge manifest Class-Path before later explicit entries.
    # Two untracked siblings would bypass the otherwise pinned explicit JVM classpath.
    for name in ('libraries', 'minecraft_server.1.12.2.jar'):
        C.need(absent(forge.parent / name), f'Unpinned Forge manifest classpath sibling: {forge.parent / name}')


def cached_input(cache, coordinate, filename):
    path = stable_input(STOCK['cached_jar'](cache, '/'.join(coordinate), filename), stat.S_ISREG)
    C.need(cache_location(cache, path, coordinate, filename), f'Wrong stock cache path: {path}')
    return path


def engine_inputs(cache, forge_sha):
    # Same order as run-release.py:server_classpath. Resolve through its stock
    # cache locator, but check ordinary files and size before reading any bytes.
    forge = cached_input(cache, ('net.minecraftforge', 'forge', FORGE), f'forge-{FORGE}-universal.jar')
    vanilla = stable_input(cache / SERVER_CACHE, stat.S_ISREG)
    check_forge_siblings(forge)
    engine = [fingerprint(forge, expected=forge_sha), fingerprint(vanilla, expected=HEADLESS['SERVER_SHA'])]
    with ZipFile(forge) as archive:
        header = manifest(archive).get('class-path', '')
    C.need(C.sha(header.encode('utf-8')) == FORGE_CLASS_PATH_SHA, 'Unexpected Forge manifest Class-Path')
    coordinates = [entry.split('/') for entry in header.split() if entry != 'minecraft_server.1.12.2.jar']
    for root, *group, module, version, filename in coordinates:
        C.need(root == 'libraries' and filename in ENGINE_SHA1, 'Unexpected Forge library coordinate')
        path = cached_input(cache, ('.'.join(group), module, version), filename)
        pin = ENGINE_SHA1[filename]
        if path.is_relative_to(cache / 'caches/modules-2'):
            C.need(path.parent.name.zfill(40) == pin, f'Wrong Gradle SHA-1 directory: {path}')
        engine.append(fingerprint(path, sha1=pin))
    C.need(len(engine) == len(ENGINE_SHA1) + 2 and len({f.path for f in engine}) == len(engine),
           'Unexpected stock classpath size')
    return tuple(engine)


def prepare(args, req: dict) -> Prepared:
    """Pure preflight: no slot reservation, files written, process, or dependency resolution from the network."""
    request = checked_request(req)
    pins = req['inputs_sha256']
    java = stable_input(args.java, stat.S_ISREG)
    C.need(java.name == 'java.exe' and java.parent.name == 'bin', 'Supply the Windows JDK 8u202 bin/java.exe')
    java_root = java.parent.parent
    java_inputs = tuple(fingerprint(stable_input(java_root / name, stat.S_ISREG), expected=pin)
                        for name, pin in JAVA_PINS.items())
    cache = stable_input(args.gradle_home, stat.S_ISDIR)
    rb, ffd, probe = (fingerprint(stable_input(path, stat.S_ISREG), expected=pins[name])
                      for name, path in (('rb', args.port_jar), ('ffd', args.ffd_jar), ('probe', args.probe_jar)))
    C.need(len({rb.path, ffd.path, probe.path}) == 3 and all(f.path.suffix.lower() == '.jar' for f in (rb, ffd, probe)),
           'Supply three distinct release JARs')
    try:
        check_mod_jars(rb.path, ffd.path, probe.path, N.frame_id_for_sha(req['frame_sha256']))
        engine = engine_inputs(cache, pins['forge'])
    except (BadZipFile, KeyError, StopIteration) as failure:
        raise ValueError(f'Invalid stock Forge classpath or release archive: {failure}') from failure
    logging = fingerprint(stable_input(LOG_CONFIG, stat.S_ISREG), limit=8192)
    cfg = N.read_file(logging.path, 8192)
    C.need(C.sha(cfg) == logging.sha256 and C.sha(cfg.replace(b'\r\n', b'\n')) == CONSOLE_LOG_SHA,
           'Expected the checked-in console-only Log4j configuration')
    return Prepared(C.sha(request), cache, java_inputs, engine, rb, ffd, probe, logging)


def summary(prepared: Prepared) -> dict:
    return {'request_sha256': prepared.request_sha, 'forge': FORGE, 'java': '1.8.0_202',
            'ffd_version': '1.7.1', 'ffd_curse_file': '9983436', 'gradle_home': str(prepared.cache),
            'jdk_files': [item.identity() for item in prepared.java],
            'engine_classpath': [item.identity() for item in prepared.engine],
            'rb': prepared.rb.identity(), 'ffd': prepared.ffd.identity(), 'probe': prepared.probe.identity(),
            'logging': prepared.logging.identity()}


def runtime_env(slot, java):
    home, tmp = slot / 'home', slot / 'tmp'
    env = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    env.update(HOME=str(home), USERPROFILE=str(home), APPDATA=str(home / 'appdata'),
               LOCALAPPDATA=str(home / 'localappdata'))
    if os.name == 'nt':
        windows = Path(os.environ.get('SYSTEMROOT', ''))
        ordinary(windows, stat.S_ISDIR)
        env.update(SYSTEMROOT=str(windows), WINDIR=str(windows), SYSTEMDRIVE=windows.drive,
                   PATH=os.pathsep.join(map(str, (java.parent, windows / 'System32', windows))),
                   HOMEDRIVE=home.drive, HOMEPATH=str(home)[len(home.drive):])
    # Start from an allowlist: no inherited JAVA_TOOL_OPTIONS, JDK_JAVA_OPTIONS,
    # _JAVA_OPTIONS, CLASSPATH, PATH, credentials or proxy environment.
    return env


def write_new(path, data):
    with path.open('xb') as output:
        output.write(data)
        output.flush()
        os.fsync(output.fileno())


def check_fresh(profile, world, log):
    paths = (world, profile / 'terrain.json', profile / 'source.json', profile / 'saves', profile / 'world',
             profile / 'server.properties', profile / 'eula.txt', profile / 'r75-next-bootstrap.properties',
             profile / 'r75-next-usercache.json', log)
    for path in paths:
        C.need(absent(path), f'Preexisting save, output or boot state: {path}')


def stage(slot: Path, prepared: Prepared, req: dict, request_raw: bytes, request_sha: str,
          run_id: str) -> dict:
    """Stage only within the already-held empty canonical slot; a failure never cleans it."""
    C.canonical_uuid(run_id, 'scout run ID')
    C.need(type(request_raw) is bytes and request_raw == checked_request(req)
           and C.sha(request_raw) == request_sha == prepared.request_sha, 'Request bytes/pin changed after prepare')
    C.need(slot == SLOT, 'Forge requires the only canonical shared runtime slot')
    slot_info = ordinary(slot, stat.S_ISDIR)
    with os.scandir(slot) as entries:
        C.need(next(entries, None) is None, 'Forge staging requires an empty slot held by the shared host')
    for item in prepared.inputs():
        recheck(item)
    check_forge_siblings(prepared.engine[0].path)

    profile, log = slot / 'profile', slot / 'jvm.log'
    mods, home, tmp = profile / 'mods', slot / 'home', slot / 'tmp'
    dirs = [(slot, slot_info)]
    for directory in (profile, mods, home, home / 'appdata', home / 'localappdata', tmp):
        directory.mkdir()
        dirs.append((directory, ordinary(directory, stat.S_ISDIR)))
    world = profile / req['scout_save']
    check_fresh(profile, world, log)
    copies = {}
    for key, item, target in (('rb', prepared.rb, mods / PORT_JAR), ('ffd', prepared.ffd, mods / FFD_JAR),
                              ('probe', prepared.probe, profile / PROBE_JAR)):
        C.need(STOCK['stage'](item.path, target.parent, target.name) == target, 'Stock staging path changed')
        copies[key] = fingerprint(target, expected=item.sha256, limit=item.stat.st_size, private=True)
    logging = profile / 'log4j2.xml'
    write_new(logging, N.read_file(prepared.logging.path, 8192))
    copies['logging'] = fingerprint(logging, expected=prepared.logging.sha256, limit=8192, private=True)
    request_path = profile / 'request.json'
    write_new(request_path, request_raw)
    copies['request'] = fingerprint(request_path, expected=request_sha, limit=N.REG_LIMIT, private=True)
    check_fresh(profile, world, log)
    java = prepared.java[0].path
    cp = os.pathsep.join(str(item.path) for item in (copies['probe'], *prepared.engine))
    argv = [str(java), '-server', '-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}', f'-Duser.home={home}',
            '-Xmx2048m', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', '-Dfml.noVersionCheck=true',
            '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', f'-Dlog4j.configurationFile={logging.as_uri()}',
            f'-Drb.r75.next.requestSha={request_sha}', f'-Drb.r75.next.run={run_id}',
            '-cp', cp, JVM_MAIN, '--tweakClass', TWEAKER, '--gameDir', str(profile)]
    env = runtime_env(slot, java)
    return {'argv': argv, 'cwd': profile, 'env': env, 'log': log, 'raw_dir': profile, 'fresh_save': True,
            '_forge': Staged(prepared, run_id, world, tuple(dirs), tuple(copies.items()),
                             tuple(argv), tuple(sorted(env.items())))}


def looks_like_save(name):
    name = name.casefold()
    return (name in {'saves', 'world', 'region', 'playerdata', 'session.lock', 'server.properties', 'eula.txt'}
            or name.startswith(('r75nf-', 'level.dat')) or re.fullmatch(r'dim-?\d+', name) is not None
            or name.endswith(('.mca', '.mcr', '.dat', '.dat_old', '.dat_new')))


def audit_world(slot, world, chunks):
    """Inspect the complete bounded runtime. Never open out-of-prefix saves or follow redirections."""
    ordinary(world, stat.S_ISDIR)
    allowed_regions = {f'region/r.{x >> 5}.{z >> 5}.mca' for x, z in chunks}
    allowed_files = {'session.lock': 8} | {name: len(EMPTY_ANVIL) for name in allowed_regions}
    files = {}
    budget = SCAN_ENTRIES
    pending = [(slot, 0)]
    while pending:
        parent, depth = pending.pop()
        ordinary(parent, stat.S_ISDIR)
        with os.scandir(parent) as entries:
            for entry in entries:
                budget -= 1
                C.need(budget >= 0 and depth < SCAN_DEPTH, 'Forge runtime tree exceeded the entry/depth budget')
                path = parent / entry.name
                info = entry.stat(follow_symlinks=False)
                directory = stat.S_ISDIR(info.st_mode)
                C.need((directory or stat.S_ISREG(info.st_mode))
                       and not getattr(info, 'st_file_attributes', 0) & N.REPARSE, f'Unsafe runtime entry: {path}')
                if path == world:
                    C.need(directory and path.name == world.name, 'Wrong or redirected native scout save name')
                elif path.is_relative_to(world):
                    rel = path.relative_to(world).as_posix()
                    if directory:
                        C.need(rel in WORLD_DIRS, f'Unexpected native save directory: {rel}')
                    else:
                        C.need(rel in allowed_files and info.st_size == allowed_files[rel],
                               f'Unexpected or out-of-prefix native save file: {rel}')
                        data = read_private(path, allowed_files[rel])
                        if rel == 'session.lock':
                            C.need(len(data) == 8 and int.from_bytes(data, 'big', signed=True) > 0,
                                   'Invalid native session.lock')
                        else:
                            C.need(data == EMPTY_ANVIL, f'Anvil region is not an empty lookup header: {rel}')
                        files[rel] = data
                else:
                    C.need(not looks_like_save(entry.name), f'Save-like or stock server entry outside scout save: {path}')
                if directory:
                    pending.append((path, depth + 1))
    C.need('session.lock' in files, 'Missing native session.lock for the fresh scout save')
    return files, sorted(allowed_regions)


def verify(prepared: Prepared, staged: dict, req: dict, run_id: str, pid: int,
           raw: dict[str, bytes], replay: dict) -> dict[str, bytes]:
    """Called only after the common host observed a genuine normal exit and replayed raw data."""
    request = checked_request(req)
    C.canonical_uuid(run_id, 'scout run ID')
    C.integer(pid, 1, 2**32 - 1, 'actual Forge child PID')
    state = staged['_forge']
    slot, profile, log = SLOT, SLOT / 'profile', SLOT / 'jvm.log'
    C.need(state.prepared is prepared and state.run == run_id and state.world == profile / req['scout_save']
           and staged['cwd'] == staged['raw_dir'] == profile and staged['log'] == log and staged['fresh_save'] is True
           and tuple(staged['argv']) == state.argv and tuple(sorted(staged['env'].items())) == state.env,
           'Forge launch state changed or does not belong to this scout')
    req_sha = C.sha(request)
    C.need(req_sha == prepared.request_sha == replay['request_sha256'] and replay['run_id'] == run_id
           and replay['status'] in ('ANCHOR_READY', 'UNAVAILABLE'), 'Expected the validated common replay of this lane')
    count = C.integer(replay['candidate_count'], 1, req['max_candidates'], 'replayed candidate prefix length')
    C.fields(raw, N.FILES, 'original merged log and native evidence')
    for directory, original in state.dirs:
        C.need(os.path.samestat(ordinary(directory, stat.S_ISDIR), original), f'Staged directory replaced: {directory}')
    C.need({p.name for p in (profile / 'mods').iterdir()} == {PORT_JAR, FFD_JAR}, 'Unexpected file in the Forge mods directory')
    for name, limit in N.FILES.items():
        path = log if name == 'jvm.log' else profile / name
        C.need(type(raw[name]) is bytes and raw[name] == read_private(path, limit), f'Raw artifact changed: {name}')
    hashes = {name: C.sha(data) for name, data in raw.items()}
    C.need(hashes == {'terrain.json': replay['terrain_sha256'], 'source.json': replay['source_sha256'],
                      'jvm.log': replay['log_sha256']}, 'Replay does not bind these raw bytes')
    prefix = N.select(raw['terrain.json'], req, req_sha, run_id)
    C.need(prefix['candidate_count'] == count and prefix['status'] == replay['status'], 'Replay prefix differs from raw terrain')
    N.check_source(raw['source.json'], req, req_sha, run_id, prefix)
    N.check_log(raw['jvm.log'], N.markers(req, req_sha, {'run_id': run_id, 'pid': pid},
                                          hashes['terrain.json'], hashes['source.json']))
    for item in prepared.inputs():
        recheck(item)
    check_forge_siblings(prepared.engine[0].path)
    for _, item in state.files:
        recheck(item, private=True)

    chunks = N.chunks(req['candidate_xz'][:count])
    files, allowed_regions = audit_world(slot, state.world, chunks)
    lock = files['session.lock']
    C.need(lock == read_private(state.world / 'session.lock', 8), 'Native session.lock changed after the save walk')
    audit = C.encode({'schema': N.schema('forge-platform'), 'lane': req['lane'], 'run_id': run_id, 'pid': pid,
                      'request_sha256': req_sha, 'jvm_exit': 0, 'cwd': str(profile), 'argv': list(state.argv),
                      'env': dict(state.env), 'inputs': summary(prepared), 'raw_sha256': hashes,
                      'staged': {key: item.identity() for key, item in state.files},
                      'candidate_count': count, 'requested_chunks': len(chunks),
                      'world': {'path': str(state.world), 'absent_at_stage': True,
                                'native_session_lock_ms': int.from_bytes(lock, 'big', signed=True),
                                'session_lock_raw_hex': lock.hex(),
                                'allowed_lookup_regions': allowed_regions,
                                'files_sha256': {name: C.sha(data) for name, data in files.items()}}})
    C.need(len(audit) <= AUDIT_LIMIT, 'Forge platform audit exceeded its archive budget')
    return {AUDIT_JSON: audit}
