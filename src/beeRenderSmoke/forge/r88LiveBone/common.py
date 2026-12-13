"""Shared inputs and minimal fixtures. Importing this module never touches the runtime slot."""
import hashlib
import json
from pathlib import Path
import runpy
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[2]
REPO = SRC.parent
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
VALIDATION = REPO.parents[1] / 'work/forge-validation'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202/bin')
GRADLE_HOME = Path('C:/Users/wubid/.gradle')
PORT = REPO.parent / 'ResourcefulBees-Vintage-Forge-1.12.2-r87.jar'
PORT_SHA = '59ce3a0add45207df210b5aaedaa29e1c049d2aa670be6d997a47c8e1e8a4eb3'
FFD = VALIDATION / 'inputs/maven/curse/maven' / 'farmers-future-delight-1637097/9983436' / 'farmers-future-delight-1637097-9983436.jar'
INSTALLER = VALIDATION / 'inputs/forge-installer.jar'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
HOST = VALIDATION / 'tmp/r88-enchanted-main/bee-render-r87-corrected-fixture-srg.jar'
HOST_SHA = '388f451f35b8456e46b9068d45388ca0d44bcca8f12382efe1e297f7519d4b86'
PROBE_JAR = 'rb-r88-live-bone-srg.jar'
PACKAGE = 'local/rb112/beerender/'
HANDLER = PACKAGE + 'AngryResourcePackProbe'
PACK = 'rb-r88-live-bone.zip'
MODEL = 'assets/resourcefulbees/geckolib/models/crystal.geo.json'
RENDERING = 'resourcefulbees:rendering/v1'
CASE = 'rb112_r88_live_'
PHASES = ('bundled', 'enabled', 'restored')
LANES = ('base', 'add-full', 'remove-full', 'add-only', 'remove-only')
EDGE = 512
MATTE = 24


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def hash_bytes(data):
    return hashlib.sha256(data).hexdigest()


def pin(path, expected):
    require(sha(path) == expected, f'SHA-256 mismatch: {path} (expected {expected})')
    return path


def stock_inputs():
    pin(PORT, PORT_SHA)
    pin(INSTALLER, FORGE_SHA)
    STOCK['pinned_ffd'](FFD)


def fixtures(port):
    with ZipFile(port) as jar:
        source = jar.read(MODEL)
        diamond = jar.read('resourcefulbees-port/defaults/default_bees/Diamond.json')
    packed = json.loads(source)
    geometries = packed['minecraft:geometry']
    require(len(geometries) == 1, 'Expected the one bundled crystal geometry')
    bones = geometries[0]['bones']
    targets = [bone for bone in bones if bone['name'] == 'crystals']
    require(len(targets) == 1 and len(targets[0]['cubes']) == 7
            and not any(bone.get('parent') == 'crystals' or bone['name'] == 'r88_live_crystals' for bone in bones),
            'Expected the bundled seven-cuboid leaf bone')
    targets[0]['name'] = 'r88_live_crystals'
    # The pack changes the bone identity only; all geometry, UVs and animation inputs are held fixed.
    changed = (json.dumps(packed, ensure_ascii=True, separators=(',', ':')) + '\n').encode('ascii')
    definitions = {}
    for case in ('base', 'add'):
        raw = json.loads(diamond)
        render = raw[RENDERING]
        original, *remaining = render['layers']
        require(original == {'layerEffect': 'ENCHANTED', 'texture': 'ores/diamond/diamond_bee_glint', 'bone': 'crystals'},
                'Unexpected stock Diamond enchanted descriptor')
        render['layers'] = remaining if case == 'base' else [dict(original, bone='r88_live_crystals'), *remaining]
        config = {'resourcefulbees:core/v1': raw['resourcefulbees:core/v1'], RENDERING: render}
        definitions[CASE + case + '.json'] = (json.dumps(config, indent=2) + '\n').encode('ascii')
    return source, changed, definitions


def stage_fixtures(profile, port):
    source, changed, definitions = fixtures(port)
    cfg = profile / 'config/resourcefulbees/bees'
    packs = profile / 'resourcepacks'
    cfg.mkdir(parents=True)
    packs.mkdir()
    for name, data in definitions.items():
        (cfg / name).write_bytes(data)
    with ZipFile(packs / PACK, 'x') as pack:
        pack.writestr(ZipInfo('pack.mcmeta'), b'{"pack":{"pack_format":3,"description":"R88 live bone name only"}}\n')
        pack.writestr(ZipInfo(MODEL), changed)
    return dict(bundled_geometry=hash_bytes(source), packed_geometry=hash_bytes(changed),
                pack=sha(packs / PACK), definitions={name: hash_bytes(data) for name, data in definitions.items()})


def verify_probe(path):
    """The only differences from the signed host must be the new pack handler and its helper."""
    pin(HOST, HOST_SHA)
    with ZipFile(HOST) as frozen, ZipFile(path) as candidate:
        old = set(frozen.namelist())
        names = candidate.namelist()
        wanted = {HANDLER + '.class', HANDLER + '$TransparentBase.class'}
        actual = {n for n in names if n.startswith(HANDLER + '$') or n == HANDLER + '.class'}
        require(len(names) == len(set(names)) and actual == wanted and not any(n.startswith('assets/') for n in names),
                'Expected only the dedicated SRG probe, no duplicate or production assets')
        require(set(names) - actual == old - {HANDLER + '.class'}, 'Unexpected changes to shared probe entries')
        for name in set(names) - actual:
            require(candidate.read(name) == frozen.read(name), f'Frozen host entry changed: {name}')
        require(all(token in candidate.read(HANDLER + '.class') for token in
                    (b'func_110436_a', b'func_76986_a', b'glReadPixels', b'rb112-live-bone/v1')),
                'Missing SRG reload/render/readback links')
    return sha(path)
