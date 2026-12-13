"""Fixture and handoff hooks only. No launcher, lease handling, or slot discovery."""
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
VALIDATION = ROOT / 'work/forge-validation'
PORT = ROOT / 'outputs/ResourcefulBees-Vintage-Forge-1.12.2-r90.jar'
PORT_SHA = '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
FFD = VALIDATION / ('inputs/maven/curse/maven/farmers-future-delight-1637097/'
                    '9983436/farmers-future-delight-1637097-9983436.jar')
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PACKAGE = 'local/rb112/r90book/'
MOD = 'rbr90recipebookreloadsmoke'
RECIPE = MOD + ':tag_square'
RECIPE_PATH = f'assets/{MOD}/recipes/tag_square.json'
ARTIFACT = 'rb-r90-recipe-book-reload-srg.jar'
STAGED = {'port': 'resourcefulbees-port.jar', 'ffd': 'farmers-future-delight-9983436.jar', 'probe': ARTIFACT}
WORLD, SEED = 'rb112-r90-recipe-book-reload', 90011202
MARKER, TRACE = '.rb-r90-recipe-book-reload', 'r90-recipe-book-reload-trace.json'
SCHEMA = 'rb-r90-recipe-book-reload/v1'
MODES = {'workbench': 3, 'inventory': 2}
A, B = 'minecraft:flint', 'minecraft:feather'
PACKS = ('00-r90-book-a.zip', '10-r90-book-b.zip', '15-r90-book-invalid.zip', '20-r90-book-empty.zip')
NONCE = r'[0-9a-f]{32}'


def require(condition, why):
    if not condition:
        raise ValueError(why)


def raw_json(data):
    return (json.dumps(data, separators=(',', ':')) + '\n').encode('ascii')


def archive(target, entries):
    with ZipFile(target, 'x') as jar:
        for name, contents in sorted(entries.items()):
            info = ZipInfo(name)  # fixed timestamp, no platform-dependent file metadata
            info.create_system = 0
            jar.writestr(info, contents)


def pack_bytes(name):
    members = dict(zip(PACKS, ([A], [B], [], []), strict=True))[name]
    entries = {'pack.mcmeta': raw_json({'pack': {'pack_format': 3, 'description': name}}),
               'data/c/tags/item/chains.json': raw_json({'replace': True, 'values': members})}
    if name == PACKS[2]:
        entries[f'data/{MOD}/tags/item/invalid.json'] = raw_json({'values': [f'#{MOD}:missing_required']})
    out = BytesIO()
    archive(out, entries)
    return out.getvalue()


def pack_sha256():
    return {name: sha256(pack_bytes(name)).hexdigest() for name in PACKS}


def embedded():
    # Normalize Windows checkout EOLs so the embedded recipe and its pin are portable.
    return {RECIPE_PATH: (HERE / 'resources' / RECIPE_PATH).read_text(encoding='utf-8').encode('utf-8'),
            **{PACKAGE + 'packs/' + name: pack_bytes(name) for name in PACKS}}


def verify_probe(jar):
    names = jar.namelist()
    assets = embedded()
    classes = set(names) - set(assets) - {'META-INF/MANIFEST.MF'}
    bases = ('R90RecipeBookReloadProbe', 'NativeBook')
    require(len(set(names)) == len(names) and set(names) == set(assets) | classes | {'META-INF/MANIFEST.MF'}
            and {PACKAGE + name + '.class' for name in bases} <= classes
            and all(re.fullmatch(PACKAGE + r'(?:NativeBook|R90RecipeBookReloadProbe)(?:\$[A-Za-z0-9]+)?\.class', name)
                    and jar.read(name).startswith(bytes.fromhex('cafebabe00000034')) for name in classes),
            'not the isolated Java 8 probe')
    require(all(jar.read(name) == contents for name, contents in assets.items()), 'wrong fixture bytes in probe')
    for name, markers in {'NativeBook': (b'func_194338_a', b'func_194310_f', b'func_194213_a'),
                          'R90RecipeBookReloadProbe$Run': (b'func_71556_a', b'func_192021_a', b'func_71371_a')}.items():
        contents = jar.read(PACKAGE + name + '.class')
        require(all(marker in contents for marker in markers), f'not a stock SRG probe: {name}')


def configure(profile, paths, receipt):
    """The existing private host calls this only after it has reserved and staged a fresh profile."""
    nonce = receipt['run']
    require(re.fullmatch(NONCE, nonce), 'bad host nonce')
    with ZipFile(paths['probe']) as jar:
        verify_probe(jar)
        baseline = jar.read(PACKAGE + 'packs/' + PACKS[0])
    with (profile / MARKER).open('xb') as marker:
        marker.write((nonce + '\n').encode('ascii'))
    packs = profile / 'saves' / WORLD / 'datapacks'
    packs.mkdir(parents=True)
    with (packs / PACKS[0]).open('xb') as stream:
        stream.write(baseline)


def switches(profile, nonce, *, mode):
    require(mode in MODES and re.fullmatch(NONCE, nonce), 'bad host mode or nonce')
    prefix = '-Drb.r90RecipeBookReload.'
    return [prefix + 'enabled=true', prefix + 'run=' + nonce, prefix + 'profile=' + str(profile), prefix + 'mode=' + mode]


def _unique(pairs):
    result = dict(pairs)
    require(len(result) == len(pairs), 'duplicate trace key')
    return result


def _one(item):
    return item + '@0x1'


def check_trace(raw, nonce, *, mode):
    """Check a raw trace, not a receipt. The existing host must bind it to a real closed run."""
    require(mode in MODES and re.fullmatch(NONCE, nonce) and 0 < len(raw) <= 32768 and raw.endswith(b'\n'), 'bad trace envelope')
    data = json.loads(raw.decode('utf-8'), object_pairs_hook=_unique)
    require((data['schema'], data['run'], data['mode'], data['status'], data['transport'], data['recipe'],
             data['world'], data['seed'], data['forge'], data['ffd']) ==
            (SCHEMA, nonce, mode, 'COMPLETE', 'integrated-local', RECIPE, WORLD, SEED, '14.23.5.2859', '1.7.1')
            and data['detached'] is True and 'error' not in data
            and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', data['player']), 'wrong or incomplete native run')
    require(data['cold_members'] in ([], ['farmers_future_delight:iron_chain@0x1']), 'A/B were not isolated from pre-login fallback')
    rows = data['rows']
    wanted = (
        ('a_ready', 1, A, A, True, None),
        ('a_ghost', 1, B, A, False, A),
        ('b_applied', 2, B, B, True, None),
        ('b_a_only_ghost', 2, A, B, False, B),
        ('b_held_ghost', 2, B, B, True, B),
        ('b_retained', 2, B, B, True, B),
        ('empty_applied', 3, B, None, False, None),
    )
    frame = tick = 0
    window = rows[0]['window'] if rows else None
    require(type(window) is int and (1 <= window <= 100 if mode == 'workbench' else window == 0), 'not a native window')
    for row, (stage, view, held, member, craftable, ghost) in zip(rows, wanted, strict=True):
        icons = ['minecraft:clock@0x1'] + [_one(ghost)] * 4 if ghost else []
        ints = ('view', 'window', 'grid', 'tick', 'frame', 'inventory_revision')
        require(all(type(row[key]) is int and row[key] >= 0 for key in ints)
                and tuple(row[key] for key in ('name', 'view', 'window', 'grid', 'inventory', 'members', 'ghost_recipe', 'ghost_icons'))
                == (stage, view, window, MODES[mode], held + '@0x4', [_one(member)] if member else [], RECIPE if ghost else None, icons)
                and all(row[key] is True for key in ('visible', 'unlocked', 'filtering'))
                and row['craftable'] is craftable and row['listed'] is craftable
                and row['frame'] > frame and row['tick'] >= tick, f'wrong native state at {stage}')
        frame, tick = row['frame'], row['tick']
    rev = [row['inventory_revision'] for row in rows]
    require(rev[0] < rev[1] == rev[2] < rev[3] < rev[4] == rev[5] == rev[6]
            and rows[5]['tick'] - rows[4]['tick'] >= 40, 'input not held across reload, or reject observation too short')
    for row, pack, expected, refreshed in zip(data['reloads'], PACKS[1:], ([_one(B)], [_one(B)], []), (True, False, True), strict=True):
        require(row['pack'] == pack and row['server_members'] == expected and row['vanilla_loot_refreshed'] is refreshed
                and type(row['command_count']) is int and (row['command_count'] == 1 if refreshed else row['command_count'] in (0, 1)),
                f'wrong native /reload outcome: {pack}')
    return data
