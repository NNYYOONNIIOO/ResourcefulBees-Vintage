"""Read-only resolution of the pinned, unmodified Forge 2859 installations."""

from dataclasses import dataclass
import json
from pathlib import Path, PurePosixPath
import re
import runpy
from zipfile import BadZipFile, ZipFile

from run import FFD_COORD, FFD_SHA, REPO, ROLES, plain, require, sha

STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
FORGE = '1.12.2-14.23.5.2859'
FORGE_JAR = f'forge-{FORGE}-universal.jar'
VANILLA_SERVER = 'minecraft_server.1.12.2.jar'
SERVER_MAIN = 'net.minecraftforge.fml.relauncher.ServerLaunchWrapper'
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
CLIENT_SHA = '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f'
MC_META_SHA = '56dac2e1caa872d7e37a7b5523056cd812dca94f912ad2bd652817bee60edca4'
FFD_NAME = STOCK['FFD_FILE']
RELEASE_NAME = 'resourcefulbees-port.jar'
PROBES = {role: f'rb-dedicated-stock-{role}.jar' for role in ROLES}
RB = 'com/teamresourceful/resourcefulbees/'
FIXTURE = RB + 'smoke/dedicated/'
ENTRY = {role: FIXTURE + f'DedicatedLogin{role.capitalize()}Mod.class' for role in ROLES}
SRG_CALL = {'server': b'func_71263_m', 'client': b'func_71410_x'}


def manifest(archive):
    # Manifest headers may be folded; a previous FG reobf is also known to emit CRCRLF.
    data = re.sub(rb'\r+\n', b'\n', archive.read('META-INF/MANIFEST.MF')).split(b'\n\n', 1)[0]
    return dict(line.decode('utf-8').split(': ', 1) for line in data.replace(b'\n ', b'').splitlines())


def pinned(path, expected, label):
    require(sha(path) == expected, f'Wrong pinned {label}: {path}')
    return path


@dataclass(frozen=True)
class Cache:
    java: Path
    installer: Path
    ffd: Path
    server_files: dict
    client_cp: tuple
    natives: tuple
    assets: Path
    asset_index: str
    asset_count: int
    forge_id: str


def resolve_cache(root, args):
    home = args.gradle_home.resolve(strict=True)
    java_home = args.java_home.resolve(strict=True)
    java = plain(java_home / 'bin/java.exe')
    java_release = (java_home / 'release').read_text(encoding='utf-8')
    require('JAVA_VERSION="1.8.' in java_release and 'OS_ARCH="amd64"' in java_release, 'Use 64-bit Java 8')
    installer = (args.installer or root / 'inputs/forge-installer.jar').resolve(strict=True)
    pinned(installer, INSTALLER_SHA, 'Forge 2859 installer')
    ffd = pinned(root / 'inputs/maven' / FFD_COORD, FFD_SHA, 'original FFD 1.7.1 file 9983436')
    fg = home / 'caches/forge_gradle'
    server = pinned(fg / 'mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar',
                    SERVER_SHA, 'vanilla 1.12.2 server JAR')
    forge = pinned(STOCK['cached_jar'](home, f'net.minecraftforge/forge/{FORGE}', FORGE_JAR),
                   FORGE_SHA, 'Forge 2859 universal JAR')
    with ZipFile(forge) as archive:
        attrs = manifest(archive)
    require(attrs.get('Main-Class') == SERVER_MAIN, 'Expected the unmodified Forge ServerLaunchWrapper manifest')
    with ZipFile(installer) as archive:
        spec = json.loads(archive.read('version.json'))
    require(spec['id'] == '1.12.2-forge-14.23.5.2859' and spec['inheritsFrom'] == '1.12.2'
            and spec['mainClass'] == 'net.minecraft.launchwrapper.Launch', 'Wrong stock Forge client metadata')
    server_files = {FORGE_JAR: forge, VANILLA_SERVER: server}
    libraries = {dep['downloads']['artifact']['path']: dep['downloads']['artifact'] for dep in spec['libraries']
                 if dep['name'] != f'net.minecraftforge:forge:{FORGE}'}
    manifest_entries = attrs.get('Class-Path', '').split()
    require(len(set(manifest_entries)) == len(manifest_entries)
            and set(manifest_entries) == {'libraries/' + p for p in libraries} | {VANILLA_SERVER},
            'Forge server manifest and pinned installer library paths differ')
    for entry in manifest_entries:
        if entry != VANILLA_SERVER:
            # Relative names are taken only from the byte-pinned universal/installer pair.
            download = libraries[entry.removeprefix('libraries/')]
            require('..' not in PurePosixPath(entry).parts and '\\' not in entry, f'Unsafe server library entry: {entry}')
            server_files[entry] = STOCK['stock_cached_jar'](home, download)
    mc = fg / 'minecraft_repo/versions/1.12.2'
    version = json.loads(pinned(mc / 'version.json', MC_META_SHA, 'vanilla 1.12.2 metadata').read_text(encoding='utf-8'))
    client = pinned(mc / 'client.jar', CLIENT_SHA, 'vanilla 1.12.2 client JAR')
    require(STOCK['sha'](client, 'sha1') == version['downloads']['client']['sha1'], 'Wrong vanilla 1.12.2 client JAR')
    client_libs, natives = [], []
    overrides = {dep['name'].rsplit(':', 1)[0] for dep in spec['libraries']}
    for dep in version['libraries']:
        if not STOCK['windows_entry'](dep) or dep['name'].rsplit(':', 1)[0] in overrides:
            continue
        downloads = dep['downloads']
        if 'artifact' in downloads:
            client_libs.append(STOCK['stock_cached_jar'](home, downloads['artifact']))
        if 'natives' in dep:
            classifier = dep['natives']['windows'].replace('${arch}', '64')
            natives.append(STOCK['stock_cached_jar'](home, downloads['classifiers'][classifier]))
    assets = fg / 'assets'
    index = version['assetIndex']['id']
    asset_file = assets / 'indexes' / f'{index}.json'
    require(STOCK['sha'](asset_file, 'sha1') == version['assetIndex']['sha1'], 'Wrong Minecraft asset index')
    objects = {row['hash']: row['size'] for row in json.loads(asset_file.read_text(encoding='utf-8'))['objects'].values()}
    for digest, size in objects.items():
        path = assets / 'objects' / digest[:2] / digest
        require(path.is_file() and path.stat().st_size == size, f'Missing/truncated offline asset: {path}')
    client_cp = (forge, *(path for name, path in server_files.items() if name.startswith('libraries/')),
                 *client_libs, client)
    return Cache(java, installer, ffd, server_files, tuple(dict.fromkeys(client_cp)), tuple(natives), assets,
                 index, len(objects), spec['id'])


def release_hash(path):
    with ZipFile(path) as archive:
        names = archive.namelist()
        attrs = manifest(archive)
        plugin = RB.replace('/', '.') + 'core.HoneyBoatCorePlugin'
        require(attrs.get('FMLCorePlugin') == plugin and attrs.get('FMLCorePluginContainsFMLMod') == 'true'
                and attrs.get('FMLAT') == 'resourcefulbees_at.cfg' and 'Class-Path' not in attrs,
                f'Expected the Resourceful Bees release manifest: {path}')
        meta = json.loads(archive.read('mcmod.info'))
        require(RB + 'ResourcefulBees.class' in names and isinstance(meta, list) and any(
            isinstance(row, dict) and row.get('modid') == 'resourcefulbees' and row.get('mcversion') == '1.12.2'
            for row in meta),
            f'Expected the Resourceful Bees 1.12.2 mod: {path}')
        require(not any(name.startswith((RB + 'smoke/', 'xy177/farmersfuturedelight/')) for name in names),
                f'Release bundled a smoke probe or FFD: {path}')
        require(b'func_70636_d' in archive.read(RB + 'entity/EntityResourcefulBee.class') and archive.testzip() is None,
                f'Use the reobfuscated Resourceful Bees release JAR: {path}')
    return sha(path)


def probe_hash(path, role):
    with ZipFile(path) as archive:
        entries = archive.namelist()
        attrs = manifest(archive)
        require(attrs.get('RB-Dedicated-Probe-Protocol') == 'stock-srg-v1'
                and attrs.get('RB-Dedicated-Probe-Role') == role
                and not {'TweakClass', 'FMLCorePlugin', 'Class-Path'} & attrs.keys()
                and all(entry.startswith(FIXTURE) for entry in entries if entry.endswith('.class'))
                and ENTRY[role] in entries and ENTRY['client' if role == 'server' else 'server'] not in entries,
                f'Use only the separate stock {role} witness JAR: {path}')
        require(SRG_CALL[role] in archive.read(ENTRY[role])
                and b'Stock SRG inputs' in archive.read(FIXTURE + 'DedicatedSmokeFixture.class')
                and archive.testzip() is None, f'Expected a current reobfuscated stock {role} witness: {path}')
    return sha(path)


def artifacts(root, args):
    build = root / 'port-build/build'
    candidates = {'release': args.port_jar or build / 'libs/resourcefulbees-1.12.2-0.1.0-dev.jar',
                  **{role: getattr(args, role + '_probe') or build / 'dedicated-stock/srg' / PROBES[role]
                     for role in ROLES}}
    found, errors = {}, {}
    for role, path in candidates.items():
        try:
            path = plain(path.resolve(strict=True))
            found[role] = (path, release_hash(path) if role == 'release' else probe_hash(path, role))
        except (OSError, ValueError, KeyError, BadZipFile) as failure:
            errors[role] = {'path': str(path), 'error': str(failure)}
    return found, errors
