"""Read-only fixed-26.3 Controller preflight and opt-in staging for a caller-owned slot."""
from __future__ import annotations

import argparse
from hashlib import file_digest
import json
import locale
import os
from pathlib import Path
import re
import stat
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[4] / 'work' / 'forge-validation'
REFERENCE_ROOT = WORK / 'colony-controller-ui'
SLOT = WORK / 'run' / 'rb-active-instance'
MC, NEO, RB = '26.3', '26.3.0.46-beta', '2.0.1-alpha.1'
DISPLAY = {'full': (1024, 768), 'compact': (854, 480)}
DEFAULT_SCENES = ('01', '02', '03', '04', '05', '11')
SCENE_PNGS = {
    '01': '01-overview-empty.png', '02': '02-routes-empty.png', '03': '03-couriers-empty.png',
    '04': '04-courier-automatic.png', '05': '05-routes-unscrolled.png', '06': '06-route-dropdown-scrolled.png',
    '07': '07-route-actions-scrolled.png', '08': '08-route-confirmation.png',
    '09': '09-manual-preferred-route-dropdown.png', '10': '10-courier-manual-synced.png', '11': '11-upgrades-before.png',
    '12': '12-upgrades-synced.png', '13': '13-reopened-overview.png',
}
SCENES = tuple(SCENE_PNGS)
FIXTURE_SOURCES = tuple(HERE / name for name in ('ControllerEntry.java', 'ControllerJourney.java', 'ControllerContinuation.java'))
CLIENT_MAIN = 'net.neoforged.fml.startup.Client'
DEV_MAIN = 'net.neoforged.devlaunch.Main'
MOJANG_MAIN = 'net.minecraft.client.main.Main'
MC_CLASSES = [MOJANG_MAIN, 'net.minecraft.client.Minecraft']
RB_PACKAGE = 'com/teamresourceful/resourcefulbees/'
RB_SCREEN = RB_PACKAGE + 'client/screen/ColonyControllerScreen.class'

# Official Mojang version document retained under forge-validation/inputs. Its SHA-1
# is also in the local Mojang release manifest. Check downloads.client, never server.
VERSION_HASH = 'e2584eb4e9a7b5244b2b89ca2aee76c025e2474c1e44832a7e6f3bebc66d0070'
CLIENT_HASH = 'e877b6a07acd633fb3bb475002175cec036e7b87'
CLIENT_SIZE = 41483720
ASSET_INDEX = '34'
OFFICIAL_INDEX_HASH = '5f17bbc481450244cde803db58ecfc9c7fae2bc1'
ARCHIVED_INDEX_HASH = '68d5b466a6b00596cc86778190e8d175557cb739'
# e3301dd:observe.py (patched NeoForm client, NeoForge universal and audited RB build);
# 254b7a7:run.py (Olympus/JEI as actually loaded by the Beepedia client).
PATCHED = f'minecraft-patched-{NEO}.jar'
UNIVERSAL = f'neoforge-{NEO}-universal.jar'
RB_JAR = f'resourcefulbees-{RB}.jar'
OLYMPUS = 'olympus-neoforge-26.3-1.9.5.jar'
JEI = 'jei-26.3-neoforge-31.9.0.56.jar'
PINS = {
    PATCHED: 'f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c',
    UNIVERSAL: 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b',
    RB_JAR: 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
    OLYMPUS: 'ad98692a3001e1a0193735b52b33e2e9adae939e1c366f5d3fd096c839698a9e',
    JEI: 'f448d091c3dea967bc7ded69c116e5972e7b91534d7625a11dd2d077c4dc95b7',
}
ARGFILES = ('clientRunClasspath.txt', 'clientRunVmArgs.txt', 'clientRunProgramArgs.txt')
HISTORICAL, REBUILD = 'historical', 'source-rebuild-26.3'
# controller-client-args-1.json and its generated clientLog4j2.xml in the source rebuild.
# The RB JAR, Olympus, JEI and universal still use the historical pins above.
REBUILT_PATCHED_SHA = 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'
REBUILT_ARGS = dict(zip(ARGFILES, (
    'e01b6f14b6267e97a21d98361cea65c2d9727a394e5cf1edf125b7587897e8c6',
    '763db5d740a846c062f7c88397b43db8a413ab6d07abc07a586d901af4669592',
    '8f6ded5137d6d6b836f27d307add2f00fef43445853ef397bcab930636788a26',
), strict=True))
REBUILT_LOG_CONFIG_SHA = '6ace3dea5d4e22eed69724d67c4986516dedff218a0a974323d37b803c95bad4'
REBUILT_READY_SHA = '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'
REBUILT_VM_FLAGS = {'--sun-misc-unsafe-memory-access=allow', '-XX:StackShadowPages=32'}
JAR_ONLY = {'META-INF/MANIFEST.MF', 'META-INF/jarjar/metadata.json', f'META-INF/jarjar/{OLYMPUS}'}
PROGRAM_PREFIX = [CLIENT_MAIN, '--version', NEO, '--assetIndex', ASSET_INDEX, '--assetsDir']
EXTERNAL_PROPERTIES = {'log4j2.configurationFile', 'log4j.configurationFile'}
PROTECTED_PROPERTIES = {'user.dir', 'user.home', 'java.io.tmpdir', 'java.library.path', 'java.class.path', 'fml.modFolders',
                        'org.lwjgl.system.SharedLibraryExtractPath', 'org.lwjgl.librarypath', 'java.system.class.loader',
                        'java.awt.headless', 'http.proxyHost', 'http.proxyPort', 'https.proxyHost', 'https.proxyPort',
                        'socksProxyHost', 'socksProxyPort', 'java.net.useSystemProxies'}


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def digest(path, algo='sha256'):
    with path.open('rb') as stream:
        return file_digest(stream, algo).hexdigest()


def pinned(path, expected, size=None, algo='sha256'):
    require(path.is_file(), f'missing {path}')
    actual_size = path.stat().st_size
    require(size is None or actual_size == size, f'{path}: expected {size} bytes, got {actual_size}')
    actual = digest(path, algo)
    require(actual == expected, f'{path}: {algo} {actual}, expected {expected}')
    return {'path': str(path), 'size': actual_size, algo: actual}


def read_metadata(path):
    details = pinned(path, VERSION_HASH)
    meta = json.loads(path.read_bytes())
    client, index = meta['downloads']['client'], meta['assetIndex']
    require((meta['id'], meta['mainClass'], meta['javaVersion']['majorVersion']) == (MC, MOJANG_MAIN, 25)
            and (client['sha1'], client['size']) == (CLIENT_HASH, CLIENT_SIZE)
            and (index['id'], index['sha1']) == (ASSET_INDEX, OFFICIAL_INDEX_HASH),
            f'{path}: not the pinned Mojang client metadata')
    return details, meta


def entry(main):
    return main.replace('.', '/') + '.class'


def client_zip(path):
    with ZipFile(path) as jar:
        names = set(jar.namelist())
        require(all(entry(cls) in names for cls in MC_CLASSES), f'{path}: lacks the Minecraft client main/classes')
        require(json.loads(jar.read('version.json'))['id'] == MC, f'{path}: wrong embedded Minecraft version')


def read_official_client(path):
    details = pinned(path, CLIENT_HASH, CLIENT_SIZE, 'sha1')
    client_zip(path)
    details['sha256'] = digest(path)
    return details


def java_version(home):
    release = home / 'release'
    metadata = dict(re.findall(r'^([A-Z_]+)="([^"\r\n]*)"\r?$', release.read_text(encoding='utf-8'), re.M))
    require(metadata['JAVA_VERSION'].split('.')[0] == '25' and metadata['OS_NAME'] == 'Windows'
            and metadata['OS_ARCH'] in ('x86_64', 'amd64'), f'{home}: expected a Windows x64 Java 25 JDK')
    for tool in ('java.exe', 'javac.exe', 'jar.exe'):
        require((home / 'bin' / tool).is_file(), f'missing {home / "bin" / tool}')
    return {'home': str(home), 'runtime_version': metadata.get('JAVA_RUNTIME_VERSION', metadata['JAVA_VERSION']),
            'release_sha256': digest(release), 'java_exe_sha256': digest(home / 'bin' / 'java.exe')}


def args_from(path):
    require(path.is_file(), f'missing {path}')
    # ModDev writes one argument per line, with full-line comments and doubled
    # backslashes even on unquoted Windows paths. Do not use shell/shlex parsing.
    raw = path.read_bytes()
    try:
        text = raw.decode('utf-8-sig')
    except UnicodeDecodeError:
        text = raw.decode(locale.getpreferredencoding(False))
    result = []
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith('#'):
            continue
        if line.startswith('"') and line.endswith('"'):
            line = line[1:-1]
        else:
            require(not any(c.isspace() for c in line) and '#' not in line, f'{path}: not one ModDev argument per line')
        line = re.sub(r'\\([\\"])', r'\1', line)
        require(line and not line.startswith('@') and not any(c in line for c in ('"', '\x00', '\t')),
                f'{path}: unsupported ModDev argument syntax')
        result.append(line)
    return result


def absolute(value):
    path = Path(value)
    require(path.is_absolute() and not any(c in value for c in ('*', '?', '\x00')), f'not an absolute literal path: {value}')
    path = path.resolve()
    require(not path.is_relative_to(SLOT), f'input must not live in the disposable slot: {path}')
    return path


def split_paths(value):
    paths = [absolute(v) for v in value.split(';')]
    require(len(paths) == len(set(paths)), 'duplicate classpath/module-path entry')
    return paths


def program_args(tokens):
    require(len(tokens) == 7 and tokens[:6] == PROGRAM_PREFIX,
            f'expected only {CLIENT_MAIN} / {NEO} / asset index {ASSET_INDEX}; not a server, data run or custom launcher')
    return absolute(tokens[6])


def vm_args(tokens, source_rebuild=False):
    """Keep the generated client VM options; stage exactly one controlled launch/main."""
    remaining = iter(tokens)
    normalized, modules, extra = [], [], []
    seen = set()
    for arg in remaining:
        flag, sep, value = arg.partition('=')
        if flag in ('-p', '--module-path'):
            require(not modules, 'duplicate VM module path')
            modules = split_paths(value if sep else next(remaining, ''))
            normalized += ['--module-path', ';'.join(p.as_posix() for p in modules)]
        elif flag in ('--add-modules', '--add-opens', '--add-exports', '--add-reads', '--enable-native-access'):
            target = value if sep else next(remaining, '')
            require(re.fullmatch(r'[A-Za-z0-9_.,/=-]+', target) and not target.startswith('-'),
                    f'missing/invalid JVM value for {flag}')
            normalized += [f'{flag}={target}']
        elif arg.startswith('-D'):
            key = flag[2:]
            require(re.fullmatch(r'[A-Za-z0-9_.-]+', key) and key not in seen and key not in PROTECTED_PROPERTIES
                    and not key.startswith(('rb26.', 'jdk.module.', 'sun.java.command', 'javax.net.ssl.')),
                    f'unsupported or overriding VM property {flag}')
            seen.add(key)
            if key in EXTERNAL_PROPERTIES or key == 'legacyClassPath.file':
                p = absolute(value)
                require(p.is_file(), f'missing VM input {p}')
                extra.append(p)
                if key == 'legacyClassPath.file':
                    # This exact client uses the generated runtime classpath. Do not
                    # silently inject a second, unverified legacy runtime classpath.
                    raise ValueError(f'unexpected legacy classpath for fixed 26.3 client: {p}')
                value = p.as_uri()  # Log4j needs a file URI with Windows drive letters.
            normalized.append(flag + (sep + value if sep else ''))
        elif source_rebuild and arg in REBUILT_VM_FLAGS:
            normalized.append(arg)
        elif (arg in ('-ea', '-enableassertions', '--enable-preview')
              or re.fullmatch(r'-Xm[sx][1-9][0-9]*[kKmMgG]?', arg)
              or re.fullmatch(r'-XX:[+-](?:EnableDynamicAgentLoading|UseG1GC|AllowEnhancedClassRedefinition)', arg)):
            normalized.append(arg)
        else:
            raise ValueError(f'unsupported generated VM option {arg!r}; inspect the original ModDev client args')
    return normalized, modules, extra


def asset_objects(directory, official, source_rebuild=False):
    index = directory / 'indexes' / f'{ASSET_INDEX}.json'
    index_hash = digest(index, 'sha1')
    if index_hash == OFFICIAL_INDEX_HASH:
        require(index.stat().st_size == official['size'], f'{index}: official index size differs')
        variant = 'official_mojang_metadata'
    else:
        require(not source_rebuild and index_hash == ARCHIVED_INDEX_HASH,
                f'{index}: unpinned asset index {index_hash} for this baseline')
        variant = 'archived_moddev_index'
    names = json.loads(index.read_bytes())['objects']
    require(names and (variant != 'archived_moddev_index' or len(names) == 5149), f'{index}: unexpected object table')
    objects = {}
    for value in names.values():
        key, size = value['hash'], value['size']
        require(re.fullmatch(r'[0-9a-f]{40}', key) and type(size) is int and size >= 0
                and objects.setdefault(key, size) == size, f'{index}: bad asset object descriptor')
    failures, first = 0, []
    for key, size in objects.items():
        path = directory / 'objects' / key[:2] / key
        try:
            pinned(path, key, size, 'sha1')
        except (ValueError, OSError) as exc:
            failures += 1
            if len(first) < 3:
                first.append(str(exc))
    require(not failures, f'{index}: {failures}/{len(objects)} object failures; ' + '; '.join(first))
    return {'path': str(index), 'sha1': index_hash, 'variant': variant, 'object_files_verified': len(objects)}


def exact_source_sets(rb, classes, resources):
    compared, counts = set(), {}
    with ZipFile(rb) as jar:
        names = {item.filename for item in jar.infolist() if not item.is_dir()}
        require({RB_SCREEN, RB_PACKAGE + 'common/menus/ColonyControllerMenu.class',
                 RB_PACKAGE + 'common/blocks/ColonyControllerBlock.class'} <= names, f'{rb}: missing Controller code')
        for folder in (classes, resources):
            count = 0
            for path in folder.rglob('*'):
                require(not path.is_symlink() and not path.is_junction(), f'linked source output {path}')
                if path.is_file():
                    name = path.relative_to(folder).as_posix()
                    require(name in names - compared and jar.read(name) == path.read_bytes(),
                            f'{path}: unexpected output or different bytes from pinned RB JAR')
                    compared.add(name)
                    count += 1
            require(count, f'{folder}: no compiled outputs')
            counts[str(folder)] = count
        require(names - compared == JAR_ONLY, f'{rb}: missing exploded output(s): {sorted((names - compared) ^ JAR_ONLY)[:8]}')
    return counts


def inspect_classpath(paths, modules, build, patched, classes, resources):
    require({classes, resources, patched} <= set(paths), 'ModDev runtime classpath lacks the fixed patched client or RB source sets')
    require(not (set(paths) & set(modules)), 'same jar in classpath and module path')
    wanted = {UNIVERSAL, OLYMPUS, JEI}
    libs, seen, owners = {}, {}, {entry(name): [] for name in (*MC_CLASSES, CLIENT_MAIN, DEV_MAIN)}
    owners[RB_SCREEN] = []
    for p in (*paths, *modules):
        if p in (classes, resources):
            continue
        require(p.suffix.lower() == '.jar' and p.is_file(), f'classpath/module input missing or not a JAR: {p}')
        key = p.name.lower()
        require(key not in seen and key != RB_JAR and p != build / 'libs' / RB_JAR,
                f'duplicate classpath name or packaged RB alongside dev outputs: {p}')
        seen[key] = p
        with ZipFile(p) as jar:
            names = set(jar.namelist())
            for target in owners.keys() & names:
                owners[target].append(p)
        libs[str(p)] = (pinned(p, PINS[key])['sha256'] if key in wanted else digest(p))
    require(wanted <= seen.keys(), f'ModDev classpath missing pinned artifacts: {sorted(wanted - seen.keys())}')
    require(all(seen[name] in paths for name in wanted), 'pinned NeoForge/Olympus/JEI must be on the client runtime classpath')
    require(all(owners[entry(name)] == [patched] for name in MC_CLASSES) and not owners[RB_SCREEN]
            and len(owners[entry(CLIENT_MAIN)]) == 1 and len(owners[entry(DEV_MAIN)]) == 1
            and owners[entry(DEV_MAIN)][0] in paths, 'ambiguous/missing client or DevLaunch class origin, or shadowed Controller screen')
    return {'jar_sha256': libs, 'startup_class_sources': {name: str(files[0]) for name, files in owners.items() if files}}


def scene_subset(value):
    ids = value.split(',')
    if len(ids) != len(set(ids)) or not set(ids) <= set(SCENES):
        raise argparse.ArgumentTypeError(f"Expected distinct scene IDs from {','.join(SCENES)}")
    return tuple(scene for scene in SCENES if scene in ids)


def audit(build, version_json, official_client, java_home, profile, scenes=DEFAULT_SCENES, baseline=HISTORICAL):
    require(baseline in (HISTORICAL, REBUILD), f'Unknown baseline {baseline!r}')
    source_rebuild = baseline == REBUILD
    jar_pins = PINS | ({PATCHED: REBUILT_PATCHED_SHA} if source_rebuild else {})
    scenes = scene_subset(','.join(scenes))
    build, version_json, official_client, java_home = map(lambda p: Path(p).resolve(),
                                                         (build, version_json, official_client, java_home))
    moddev = build / 'moddev'
    classes, resources = build / 'classes/java/main', build / 'resources/main'
    patched, rb = moddev / 'artifacts' / PATCHED, build / 'libs' / RB_JAR
    report = {'minecraft': MC, 'neoforge': NEO, 'resourcefulbees': RB, 'profile': profile,
              'display': DISPLAY[profile], 'scenes': scenes, 'capture': 'not_run',
              'canonical_slot': str(SLOT), 'build': str(build), 'baseline': baseline,
              'pins_from': ['Mojang version metadata 1b9e8c024b5f63994b6fe842d1adec0ea25bc264',
                            'e3301dd:observe.py', '254b7a7:run.py'],
              'required_pins': {'official_mojang_client_sha1': CLIENT_HASH, 'asset_index_official_sha1': OFFICIAL_INDEX_HASH,
                                'asset_index_archived_sha1': ARCHIVED_INDEX_HASH, 'fixed_jars_sha256': jar_pins},
              'verified': {}, 'blockers': {}}
    if source_rebuild:
        report['pins_from'].append('source-rebuild-26.3/controller-client-args-1.json and generated clientLog4j2.xml')
        report['required_pins'].update({'rebuild_moddev_args_sha256': REBUILT_ARGS,
                                        'rebuild_log_config_sha256': REBUILT_LOG_CONFIG_SHA,
                                        'source_rebuild_ready_sha256': REBUILT_READY_SHA})
    ok, errors = report['verified'], report['blockers']

    def check(label, action, summarize=lambda x: x):
        try:
            value = action()
            ok[label] = summarize(value)
            return value
        except (OSError, ValueError, KeyError, TypeError, BadZipFile) as exc:
            errors[label] = str(exc)
            return None

    def read_ready():
        path = build.parent / 'controller-client-ready.json'
        identity = pinned(path, REBUILT_READY_SHA)
        ready = json.loads(path.read_bytes())
        require(ready['baseline'] == REBUILD and ready['status'] == 'inputs_verified_not_launched'
                and absolute(ready['build']) == build, 'source rebuild handoff does not describe this build')
        return ready, identity

    ready_record = check('source_rebuild_ready', read_ready, lambda value: value[1]) if source_rebuild else None
    ready = ready_record[0] if ready_record else None

    metadata = check('mojang_version_json', lambda: read_metadata(version_json), lambda value: value[0])
    check('mojang_client_jar', lambda: read_official_client(official_client))
    def read_java():
        actual = java_version(java_home)
        if ready:
            require(all(actual[k] == ready['java'][k] for k in ('release_sha256', 'java_exe_sha256')),
                    'JDK differs from the source rebuild handoff')
        return actual

    check('java_25', read_java)
    if check('patched_dev_jar', lambda: pinned(patched, jar_pins[PATCHED])):
        check('patched_client_classes', lambda: (client_zip(patched), MC_CLASSES)[1])
    rb_good = check('fixed_rb_jar', lambda: pinned(rb, PINS[RB_JAR]))
    if rb_good:
        check('exploded_source_sets', lambda: exact_source_sets(rb, classes, resources))

    def read_moddev(name):
        path = moddev / name
        identity = pinned(path, REBUILT_ARGS[name]) if source_rebuild else {'path': str(path), 'sha256': digest(path)}
        tokens = args_from(path)
        return tokens, identity | {'args': len(tokens)}

    args = {name: check(name, lambda: read_moddev(name), lambda value: value[1]) for name in ARGFILES}
    args = {name: value[0] if value is not None else None for name, value in args.items()}
    cp = args[ARGFILES[0]]
    paths = None
    if cp is not None:
        def discover_classpath():
            require(len(cp) == 2 and cp[0] == '-classpath', 'not a generated ModDev client classpath file')
            return split_paths(cp[1])
        paths = check('client_classpath_paths', discover_classpath, lambda value: [str(p) for p in value])
    jvm = args[ARGFILES[1]]
    def read_vm():
        parsed = vm_args(jvm, source_rebuild)
        if source_rebuild:
            log_config = (moddev / 'clientLog4j2.xml').resolve()
            require(parsed[2] == [log_config], 'expected the generated rebuild clientLog4j2.xml')
            pinned(log_config, REBUILT_LOG_CONFIG_SHA)
        return parsed

    vm = check('client_vm', read_vm,
               lambda value: {'auxiliary_sha256': {str(p): digest(p) for p in value[2]}}) if jvm is not None else None
    if paths is not None and vm is not None:
        def read_closure():
            actual = inspect_classpath(paths, vm[1], build, patched, classes, resources)
            if ready:
                require((paths, vm[1]) == tuple([absolute(path) for path in ready[key]] for key in ('classpath', 'module_path')),
                        'classpath or module order differs from the source rebuild handoff')
                require(actual == ready['classpath_audit'], 'classpath bytes or startup class origins differ from the source rebuild handoff')
            return actual

        check('effective_jar_classpath', read_closure)
    program = args[ARGFILES[2]]
    if program is not None:
        assets = check('client_startup', lambda: program_args(program),
                       lambda value: {'main': CLIENT_MAIN, 'assets_root': str(value), 'asset_index': ASSET_INDEX})
        if assets is not None and metadata:
            check('assets', lambda: asset_objects(assets, metadata[1]['assetIndex'], source_rebuild))
    if not errors:
        fixture_files = [Path(__file__).resolve(), *FIXTURE_SOURCES, HERE / 'META-INF/neoforge.mods.toml', launcher_path()]
        check('sidecar_and_private_launcher', lambda: {str(p): digest(p) for p in fixture_files})
    report['status'] = 'blocked' if errors else 'inputs_verified_not_launched'
    if not errors:
        report['plan'] = plan(java_home, classes, resources, paths, vm[0], assets, profile, scenes)
    return report


def argfile(args):
    return ''.join('"' + arg.replace('\\', '\\\\').replace('"', '\\"') + '"\n' for arg in args)


def launcher_path():
    return HERE.parents[1] / 'smoke/tools/win_private_desktop.py'


def plan(java_home, classes, resources, cp, jvm, assets, profile, scenes):
    slot = SLOT
    game, home, tmp = (slot / name for name in ('game', 'home', 'tmp'))
    w, h = DISPLAY[profile]
    classpath = ';'.join(p.as_posix() for p in cp)
    mods = ';'.join('resourcefulbees%%' + p.as_posix() for p in (classes, resources))
    require('%%' not in (classes.as_posix() + resources.as_posix()), 'invalid ModDev source-set folder separator')
    env = dict.fromkeys(('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'), '')
    env.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)))
    java = java_home / 'bin'
    args = ['-classpath', classpath, *jvm, '-Xmx3G', '-XX:ActiveProcessorCount=4', '-XX:-UsePerfData',
            '-Djava.net.useSystemProxies=false', '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9',
            '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-DsocksProxyHost=127.0.0.1', '-DsocksProxyPort=9',
            '-Dfml.modFolders=' + mods, '-Duser.home=' + home.as_posix(), '-Djava.io.tmpdir=' + tmp.as_posix(),
            '-Dorg.lwjgl.system.SharedLibraryExtractPath=' + (tmp / 'lwjgl').as_posix(),
            '-XX:ErrorFile=' + (slot / 'hs_err_pid%p.log').as_posix(), '-Drb26.controller.game=' + game.as_posix(),
            '-Drb26.controller.profile=' + profile, '-Drb26.controller.scenes=' + ','.join(scenes),
            DEV_MAIN, *PROGRAM_PREFIX, assets.as_posix(),
            '--gameDir', game.as_posix(), '--width', str(w), '--height', str(h),
            '--offlineDeveloperMode', '--username', 'RB26_Controller', '--proxyHost', '127.0.0.1', '--proxyPort', '9']
    spec = {'executable': str(java / 'java.exe'), 'args': ['@' + str(slot / 'java.args')], 'cwd': str(game), 'environment': env}
    return {
        'files': {'java.args': argfile(args), 'spec.json': json.dumps(spec, indent=2) + '\n',
                  'fixture-javac.args': argfile(['-classpath', classpath, '--release', '25', '-proc:none', '-encoding', 'UTF-8',
                                               '-d', (slot / 'fixture-classes').as_posix(), *(source.as_posix() for source in FIXTURE_SOURCES)]),
                  'game/options.txt': ('guiScale:2\nlang:en_us\nfullscreen:false\npauseOnLostFocus:false\nenableVsync:false\n'
                                       'renderDistance:4\nsimulationDistance:5\nmaxFps:30\ntutorialStep:none\n'),
                  'game/.rb26-controller-fixture': 'Private integrated controller fixture; no player saves.\n'},
        'javac_argv': [str(java / 'javac.exe'), '-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp),
                       '@' + str(slot / 'fixture-javac.args')],
        'jar_argv': [str(java / 'jar.exe'), '-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp), '--create', '--file', str(game / 'mods/rb26-controller-fixture.jar'),
                     '-C', str(slot / 'fixture-classes'), '.', '-C', str(HERE), 'META-INF/neoforge.mods.toml'],
        'private_desktop_argv': [sys.executable, '-B', str(launcher_path()),
                                 str(slot / 'spec.json'), str(slot / 'client.log')],
        'environment': env,
    }


def stage_owned_slot(report, runtime, identity):
    """Only the coordinator can call this after reserve_runtime; never reserve, launch or remove."""
    runtime = Path(runtime)
    require(runtime == SLOT and runtime.resolve(strict=True) == SLOT, 'expected the canonical, non-linked slot')
    current = runtime.lstat()
    require(os.path.samestat(current, identity) and stat.S_ISDIR(current.st_mode)
            and not getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
            and not any(runtime.iterdir()), 'slot replaced, reparse point, or not empty')
    require(report['status'] == 'inputs_verified_not_launched' and report['canonical_slot'] == str(SLOT), 'preflight did not pass')
    files = report['plan']['files']
    require(files.keys() == {'java.args', 'spec.json', 'fixture-javac.args', 'game/options.txt', 'game/.rb26-controller-fixture'},
            'unexpected stage file list')
    for directory in ('game/mods', 'home', 'tmp', 'fixture-classes'):
        (runtime / directory).mkdir(parents=True)
    for name, text in files.items():
        with (runtime / name).open('x', encoding='utf-8', newline='\n') as output:
            output.write(text)


def default_build(baseline):
    if baseline == REBUILD:
        return REFERENCE_ROOT / 'source-rebuild-26.3/build'
    return WORK.parent / 'agent-rb26-baseline/source/build'


def main(argv=None):
    inputs = WORK / 'inputs'
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', choices=(HISTORICAL, REBUILD), default=HISTORICAL)
    parser.add_argument('--build', type=Path)
    parser.add_argument('--version-json', type=Path, default=inputs / 'mc-26.3.json')
    parser.add_argument('--client-jar', type=Path, default=inputs / 'minecraft-client-26.3.jar')
    parser.add_argument('--java-home', type=Path, default=Path('D:/java25'))
    parser.add_argument('--profile', choices=DISPLAY, default='full')
    parser.add_argument('--scenes', type=scene_subset, default=DEFAULT_SCENES, metavar=','.join(SCENES))
    args = parser.parse_args(argv)
    report = audit(args.build or default_build(args.baseline), args.version_json, args.client_jar,
                   args.java_home, args.profile, args.scenes, args.baseline)
    print(json.dumps(report, indent=2))
    return 2 if report['blockers'] else 0


if __name__ == '__main__':
    sys.exit(main())
