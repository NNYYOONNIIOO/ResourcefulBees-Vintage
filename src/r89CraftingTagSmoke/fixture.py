"""R89 in-memory world packs and expected native workbench observations. No launcher."""

from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
from zipfile import ZIP_STORED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
STAGES = ('baseline', 'replace', 'empty', 'retained')
PACKS = ('00-r89-baseline.zip', '10-r89-replace.zip', '20-r89-empty.zip', '30-r89-invalid.zip')
WAX_PATH = 'data/c/tags/item/wax.json'
CHAIN_PATH = 'data/c/tags/item/chains.json'
CHAIN_LAYERS = (1, 3)
PACKAGE = 'local/rb112/r89/'
ARTIFACT = 'rb-r89-crafting-tag-srg.jar'
MARKER = '.rb-r89-crafting-tag'
TRACE = 'r89-crafting-tag-trace.json'
INVALID_PATH = 'data/rb_r89/tags/item/zzz_invalid.json'
MISSING_TAG = '#rb_r89:missing_required'
INVALID_TAG = '#rb_r89:zzz_invalid'

BEE_BOX = 'resourcefulbees:bee_box'
PLANKS = 'resourcefulbees:waxed_planks'
BUTTON = 'resourcefulbees:waxed_button'
SIGN = 'resourcefulbees:waxed_hanging_sign'
SIGN_SHAPE = ('C C', 'WWW', 'WWW')
SIGN_COUNT = 6
SHAPES = {BEE_BOX: ('PPP', 'WIW', 'PPP'), PLANKS: ('WPW', 'PWP', 'WPW')}
RESULT_COUNTS = {BEE_BOX: 1, PLANKS: 4, BUTTON: 1}
PLANK = ('minecraft:planks', 0, 1)
IRON = ('minecraft:iron_ingot', 0, 1)
WAX = ('resourcefulbees:wax', 0, 1)
RED = ('minecraft:dye', 1, 1)
BLACK = ('minecraft:dye', 0, 1)
BONE = ('minecraft:dye', 15, 1)
CHAIN = ('farmers_future_delight:iron_chain', 0, 1)
BARS = ('minecraft:iron_bars', 0, 1)
SIGN_TRIALS = {'chain': (CHAIN, CHAIN), 'bars': (BARS, BARS), 'mixed': (BARS, CHAIN), 'rejected_ingot': (IRON, IRON)}
WAX_MEMBERS = ((WAX,), (RED,), (), ())
CHAIN_MEMBERS = ((CHAIN,), (BARS,), (BARS,), (BARS,))
TRIALS = {'wax': WAX, 'red': RED, 'wrong_meta': BLACK, 'mixed_meta': RED, 'candidate_only': BONE}

WORLD = 'rb112-r89-crafting-tag'
SEED = 89011202
HOLD_TRIALS = ('wax', 'red', 'candidate_only', 'candidate_only')
TRACE_SCHEMA = 'rb-r89-crafting-tag-trace/v3'
TRACE_LIMIT = 64 * 1024  # Includes every slot of the optional chain matrix; keep compact JSON.
REJECT_CLIENT_TICKS = 40
REJECTED = 'Resourceful Bees kept the previous server resources:'


def pack_entries(index, *, chains=False):
    """Exact byte map for one staged pack; indices match R80's pack_bytes interface."""
    if type(index) is not int or not 0 <= index < len(PACKS):
        raise ValueError('Expected R89 pack index 0..3')
    root = HERE / 'fixtures' / PACKS[index][:-4]
    inputs = ['pack.mcmeta']
    if index:
        inputs.append(WAX_PATH)
    if index == 3:
        inputs.append(INVALID_PATH)
    if chains and index in CHAIN_LAYERS:
        inputs.append(CHAIN_PATH)
    return {name: (root / name).read_bytes() for name in inputs}


def pack_bytes(index, *, chains=False):
    """Build a deterministic, store-only ZIP in memory; no temporary or output files."""
    with BytesIO() as buffer:
        with ZipFile(buffer, 'w', compression=ZIP_STORED) as archive:
            for name, data in sorted(pack_entries(index, chains=chains).items()):
                member = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
                member.create_system = 0
                archive.writestr(member, data)
        return buffer.getvalue()


def pack_member(index, *, chains=False):
    directory = 'chain-packs/' if chains and index in CHAIN_LAYERS else 'packs/'
    return PACKAGE + directory + PACKS[index]


def embedded_packs():
    return ({pack_member(i): pack_bytes(i) for i in range(len(PACKS))}
            | {pack_member(i, chains=True): pack_bytes(i, chains=True) for i in CHAIN_LAYERS})


def pack_sha256(*, chains=False):
    return {name: sha256(pack_bytes(index, chains=chains)).hexdigest() for index, name in enumerate(PACKS)}


def verify_upstream(root):
    """Read-only provenance check of the selected sources in the 26.3 checkout."""
    generated = Path(root) / 'src/generated/resources/data'
    recipes = generated / 'resourcefulbees/recipe'
    for recipe, shape in SHAPES.items():
        name = recipe.split(':')[1]
        source = json.loads((recipes / f'{name}.json').read_bytes())
        key = {'P': '#minecraft:planks', 'W': '#c:wax'}
        if recipe == BEE_BOX:
            key['I'] = 'minecraft:iron_ingot'
        require(source['type'] == 'minecraft:crafting_shaped' and source['key'] == key
                and source['pattern'] == list(shape) and source['result']['id'] == recipe
                and source['result'].get('count', 1) == RESULT_COUNTS[recipe], f'Changed upstream recipe: {recipe}')
    source = json.loads((recipes / 'waxed_button.json').read_bytes())
    require(source['type'] == 'minecraft:crafting_shapeless' and source['ingredients'] == [PLANKS]
            and source['result']['id'] == BUTTON and source['result'].get('count', 1) == 1,
            'Changed upstream shapeless control')
    sign = json.loads((recipes / 'waxed_hanging_sign.json').read_bytes())
    require(sign == {'type': 'minecraft:crafting_shaped', 'key': {'C': '#c:chains', 'W': PLANKS},
                     'pattern': list(SIGN_SHAPE), 'result': {'id': SIGN, 'count': SIGN_COUNT}},
            'Changed upstream hanging sign control')
    require(json.loads((generated / 'c/tags/item/wax.json').read_bytes()) == {'values': [WAX[0]]},
            'Changed upstream wax baseline')


def trials(recipe):
    if recipe == SIGN:
        return tuple(SIGN_TRIALS)
    return ('plank',) if recipe == BUTTON else tuple(TRIALS)


def expected_trial(recipe, trial, stage):
    """Expected values only. The sidecar must sample actual grid, cursor and craft events."""
    if recipe == BUTTON:
        if trial != 'plank':
            raise ValueError('Unexpected button trial')
        grid = [None] * 8 + [[PLANKS, 0, 1]]
        matches = True
    elif recipe == SIGN:
        left, right = SIGN_TRIALS[trial]
        grid = [list(left), None, list(right)] + [[PLANKS, 0, 1] for _ in range(6)]
        matches = trial == ('chain' if stage == 'baseline' else 'bars')
    else:
        wax = TRIALS[trial]
        key = {'W': wax, 'P': PLANK, 'I': IRON}
        pattern = ''.join(SHAPES[recipe])
        grid = [list(key[symbol]) for symbol in pattern]
        if trial == 'mixed_meta':
            grid[pattern.rindex('W')] = list(BLACK)
        matches = (stage, trial) in (('baseline', 'wax'), ('replace', 'red'))
    output = [recipe, 0, SIGN_COUNT if recipe == SIGN else RESULT_COUNTS[recipe]] if matches else None
    return {'before': grid, 'recipe': recipe if matches else None, 'result': output, 'taken': output,
            'after': [None] * 9 if matches else grid, 'craft_events': int(matches)}


def expected_open(index, window):
    """The held waxed-planks matrix at the end of a stage, before any next reload."""
    trial = expected_trial(PLANKS, HOLD_TRIALS[index], STAGES[index])
    return {'window': window, 'grid': trial['before'], 'result': trial['result']}


def require(ok, why):
    if not ok:
        raise ValueError(why)


def exact(actual, expected, where):
    # Python treats True and 1 as equal. JSON equality here also checks their types.
    require(json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True), f'Wrong {where}')


def strict_json(raw):
    def pairs(fields):
        out = {}
        for key, value in fields:
            require(key not in out, f'Duplicate trace key: {key}')
            out[key] = value
        return out

    def nonfinite(value):
        raise ValueError(f'Invalid trace number: {value}')

    return json.loads(raw.decode('utf-8'), object_pairs_hook=pairs, parse_constant=nonfinite)


def check_trace(raw, nonce, *, chains=False):
    """Validate the observed trace only. The stock runner still owns the signed run receipt."""
    require(isinstance(nonce, str) and re.fullmatch(r'[0-9a-f]{32}', nonce), 'Invalid run nonce')
    require(isinstance(raw, bytes) and 0 < len(raw) <= TRACE_LIMIT and raw.endswith(b'\n'), 'Invalid trace envelope')
    doc = strict_json(raw)
    require(isinstance(doc, dict) and doc.get('schema') == TRACE_SCHEMA and doc.get('run') == nonce
            and doc.get('status') == 'COMPLETE' and 'error' not in doc, 'Wrong trace identity or incomplete run')
    require(doc.get('chains') is chains, 'Wrong trace chain lane')
    require((doc.get('transport'), doc.get('forge'), doc.get('ffd')) == ('integrated-local', '14.23.5.2859', '1.7.1'),
            'Wrong transport or runtime')
    exact((doc.get('world'), doc.get('seed')), (WORLD, SEED), 'private world identity')
    player = doc.get('player')
    require(isinstance(player, str) and re.fullmatch(r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}', player),
            'Missing native player UUID')
    close = doc.get('close')
    require(isinstance(close, list) and len(close) == 2 and type(close[0]) is int and close[0] >= 1
            and close[1] is True, 'Missing native save/detach')
    stages, reloads = doc.get('stages'), doc.get('reloads')
    require(isinstance(stages, list) and len(stages) == 4 and isinstance(reloads, list) and len(reloads) == 3,
            'Expected four observations and three /reload decisions')

    server_tick = client_tick = 0
    recipe_ids = set(RESULT_COUNTS) | ({SIGN} if chains else set())
    recipe_refs = None
    packet_hashes = []
    window = None
    for index, (stage, row) in enumerate(zip(STAGES, stages)):
        require(isinstance(row, dict) and row.get('name') == stage, 'Wrong stage order')
        exact(row.get('packs'), list(PACKS[:index + 1]), f'{stage} pack stack')
        epoch = min(index + 1, 3)
        exact(row.get('server_snapshot'), epoch, f'{stage} server publication')
        refs = row.get('recipe_refs')
        require(isinstance(refs, dict) and refs.keys() == recipe_ids
                and all(type(token) is int and token > 0 for token in refs.values())
                and len(set(refs.values())) == len(recipe_ids), f'{stage}: missing registered recipe identities')
        if recipe_refs is None:
            recipe_refs = refs
        exact(refs, recipe_refs, f'{stage} recipe registry stability')
        tick = row.get('server_tick')
        require(type(tick) is int and tick > server_tick, f'{stage}: bad server tick')
        held = row.get('open')
        if index == 0:
            require(isinstance(held, dict) and isinstance(held.get('server'), dict), 'Missing original open workbench')
            window = held['server'].get('window')
            require(type(window) is int and window > 0, 'Wrong native workbench window')
        if index:
            check_reload(reloads[index - 1], index, server_tick, tick, expected_open(index - 1, window))
        expect_held = expected_open(index, window)
        exact(held, {'server': expect_held, 'client': expect_held}, f'{stage} same open workbench')
        server_tick = tick
        members = WAX_MEMBERS[index]
        exact(row.get('server_wax'), members, f'{stage} server #c:wax')
        digest = row.get('server_packet_sha256')
        require(isinstance(digest, str) and re.fullmatch(r'[0-9a-f]{64}', digest), f'{stage}: missing server packet digest')
        require(digest == packet_hashes[-1] if stage == 'retained' else digest not in packet_hashes,
                f'{stage}: server packet bytes did not track publication')
        packet_hashes.append(digest)

        client = row.get('client')
        require(isinstance(client, dict), f'{stage}: missing client observation')
        exact(client.get('connection'), 1, f'{stage} same PLAY connection')
        exact(client.get('snapshot'), epoch, f'{stage} installed client snapshot')
        exact(client.get('packets'), epoch, f'{stage} real inbound resource packets')
        exact(client.get('wire_sha256'), digest, f'{stage} server/inbound digest parity')
        require(client.get('wire_has_wax') is True, f'{stage}: missing c:wax in wire crafting_item_tags')
        exact(client.get('wax'), members, f'{stage} installed client #c:wax')
        matching = {recipe: members for recipe in SHAPES}
        if chains:
            chain_members = CHAIN_MEMBERS[index]
            exact(row.get('server_chains'), chain_members, f'{stage} server #c:chains')
            require(client.get('wire_has_chains') is True, f'{stage}: missing c:chains on wire')
            exact(client.get('chains'), chain_members, f'{stage} installed client #c:chains')
            matching[SIGN] = chain_members
        else:
            require('server_chains' not in row and not {'wire_has_chains', 'chains'} & client.keys(),
                    f'{stage}: unexpected chain evidence in wax-only lane')
        exact(client.get('matching_stacks'), matching, f'{stage} client recipe ingredients')
        tick = client.get('tick')
        require(type(tick) is int and tick > client_tick, f'{stage}: bad client tick')
        if stage == 'retained':
            waited = client.get('ticks_after_reject')
            require(type(waited) is int and REJECT_CLIENT_TICKS <= waited <= tick - client_tick,
                    'Wrong rejection observation window')
        client_tick = tick

        bench = row.get('bench')
        require(isinstance(bench, dict) and bench.keys() == recipe_ids, f'{stage}: missing native workbench recipes')
        for recipe, cases in bench.items():
            require(isinstance(cases, dict) and cases.keys() == set(trials(recipe)), f'{stage}/{recipe}: missing native trials')
            for trial, observed in cases.items():
                exact(observed, expected_trial(recipe, trial, stage), f'{stage}/{recipe}/{trial} grid, craft or remainder')
    return doc


def check_reload(command, index, after_tick, before_tick, previous_open):
    require(isinstance(command, dict) and command.get('pack') == PACKS[index], 'Wrong /reload source pack')
    tick = command.get('tick')
    require(type(tick) is int and after_tick <= tick <= before_tick, 'Incorrect command boundary')
    count, diag = command.get('command_count'), command.get('diagnostic')
    require(type(count) is int and count in (0, 1) and isinstance(diag, str), 'Missing native command observations')
    accepted = index < 3
    require(command.get('vanilla_loot_refreshed') is accepted, 'Wrong vanilla loot-cache reload decision')
    if accepted:
        require(count == 1 and not diag, 'Expected successful vanilla /reload')
    else:
        # Forge 2859 can return 1 for a canceled CommandEvent; it is not the acceptance signal.
        problem = f'Unresolved or cyclic reference {MISSING_TAG} in {INVALID_TAG}'
        require(diag.startswith(REJECTED) and problem in diag and PACKS[index] in diag and INVALID_PATH in diag,
                'Missing required-item-tag rejection diagnostic')
    held = command.get('open')
    require(isinstance(held, dict), 'Missing same workbench across /reload')
    exact(held.get('before'), previous_open, 'pre-reload workbench')
    cleared = {**previous_open, 'result': None}
    exact(held.get('after'), cleared, 'untouched server workbench after /reload')
    exact(held.get('client_after'), cleared, 'untouched client workbench after /reload')
    exact(held.get('denied'), {'taken': None, 'grid': previous_open['grid'], 'craft_events': 0}, 'post-reload native pickup denial')
