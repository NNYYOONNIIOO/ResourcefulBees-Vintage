"""Deterministic world packs; nested in the sidecar, never top-level mod data."""
import io
import json
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

NS = 'rb_r80'
PACKAGE = 'local/rb112/r80/'
ARTIFACT = 'rb-r80-machine-reload-srg.jar'
MAIN = PACKAGE + 'R80Probe'
WORLD = 'rb112-r80-machine-reload'
MARKER = '.rb-r80-machine-reload'
TRACE = 'r80-machine-reload-trace.json'
SCHEMA = 'rb-r80-machine-reload/v1'
SEED = 80011202  # World seed, not a dependency/file ID.
WINDOW = 105
LANES = ('solidification', 'generation', 'breeding', 'flow', 'hive', 'mutation')
CASES = ('selected', 'masked')
PACKS = ('00-r80-baseline.zip', '10-r80-conditional.zip', '20-r80-invalid.zip')
INVALID_ID = f'{NS}:mutation/zzz_invalid'
BAD_TYPE = f'{NS}:unsupported_test_condition'
COND, VALUE = 'neoforge:conditions', 'neoforge:value'
PROBE_TAG = f'{NS}:candidate_only'
PROBE_TAG_PATH = f'data/{NS}/tags/item/candidate_only.json'
FFD_BEE = 'farmers_future_delight:bee'
HONEY = 'resourcefulbees:honey_fluid_source'
COAL, REDSTONE = 'resourcefulbees:coal_bee', 'resourcefulbees:redstone_bee'


def json_bytes(value):
    return (json.dumps(value, indent=2, allow_nan=False) + '\n').encode('ascii')


def archive(stream, entries, mode='w'):
    with ZipFile(stream, mode) as jar:
        for name, data in sorted(entries.items()):
            entry = ZipInfo(name)  # Fixed timestamp, same as the other standalone probes.
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def path(lane, case):
    return f'data/{NS}/recipe/{lane}/{case}.json'


def recipe(lane, *, masked, revision):
    # revision=0 is the live lower pack. 1 is the accepted candidate; 2 would produce a
    # different result with fresh inputs, but belongs to the rejected transaction.
    fluid = 'minecraft:lava' if masked else 'minecraft:water'
    minecraft = lambda name: 'minecraft:' + name
    stack = lambda name, count: {'id': minecraft(name), 'count': count}
    if lane == 'solidification':
        result = (('clay_ball', 4), ('clay_ball', 4), ('emerald', 5)) if masked else (
            ('iron_ingot', 2), ('gold_ingot', 3), ('diamond', 4))
        return {'type': 'resourcefulbees:solidification', 'time': 3,
                'fluid': {'ingredient': fluid, 'amount': (75, 75, 80)[revision] if masked else (60, 65, 70)[revision]},
                'result': stack(*result[revision])}
    if lane == 'generation':
        energy, drain = (((313, 23), (313, 23), (515, 25)) if masked else ((211, 17), (421, 19), (613, 21)))[revision]
        return {'type': 'resourcefulbees:honey_gen', 'honey': fluid, 'energyFillRate': energy, 'honeyDrainRate': drain}
    if lane == 'breeding':
        jar = 'resourcefulbees:bee_jar'
        species = ((REDSTONE, REDSTONE, COAL) if masked else (COAL, REDSTONE, 'resourcefulbees:iron_bee'))[revision]
        return {'type': 'resourcefulbees:breeder', 'time': 100, 'optional': 'minecraft:prismarine_shard',
                'parent1': {'parent': jar, 'feedItems': 'minecraft:redstone' if masked else 'minecraft:paper', 'feedAmount': 2},
                'parent2': {'parent': jar, 'feedItems': 'minecraft:flint'},
                'outputs': [{'child': {'id': jar, 'components': {'resourcefulbees:jar_bee': {
                    'entity_type': species, 'insertion_game_time': 0,
                    'display_name': f'R80 {revision} {int(masked)}', 'color': '#edc343'}}}}]}
    if lane == 'flow':
        amount = ((451, 451, 651) if masked else (351, 551, 751))[revision]
        return {'type': 'resourcefulbees:flow_hive', 'bees': COAL if masked else 'minecraft:bee',
                'fluid': {'id': HONEY, 'amount': amount}}
    if lane == 'hive':
        item, nest, apiary = ((('clay_ball', 2, 7), ('clay_ball', 2, 7), ('emerald', 4, 16)) if masked else (
            ('iron_ingot', 2, 3), ('gold_ingot', 3, 5), ('diamond', 4, 6)))[revision]
        return {'type': 'resourcefulbees:hive', 'bees': REDSTONE if masked else COAL,
                'hiveCombs': {'resourcefulbees:t1': stack(item, nest)},
                'apiaryCombs': {'resourcefulbees:t1': stack(item, apiary)}}
    if lane == 'mutation':
        output = (('iron_block', 'iron_block', 'lapis_block') if masked else ('gold_block', 'diamond_block', 'emerald_block'))[revision]
        return {'type': 'resourcefulbees:mutation', 'mutations': [{
            'input': {'type': 'block', 'block': {'id': 'minecraft:stone'}},
            'outputs': [{'type': 'block', 'block': {'id': minecraft(output)}}]}]}
    raise ValueError(lane)


def wrap(payload, *conditions):
    # The outer type is deliberately not an RB machine type. It is not the recipe.
    return {'type': 'minecraft:crafting_shapeless', COND: list(conditions), VALUE: payload}


def pack_entries(revision):
    entries = {'pack.mcmeta': {'pack': {'pack_format': 1, 'description': PACKS[revision]}}}
    actual_ffd = {'type': 'neoforge:mod_loaded', 'modid': 'farmers_future_delight'}
    accepted_gates = {
        # Query the modern block ID projected to the real FFD registration, not an item or mod-id proxy.
        'generation': {'type': 'neoforge:registered', 'registry': 'minecraft:block', 'value': 'minecraft:sculk_catalyst'},
        # Deliberately omit registry: NeoForge defaults to minecraft:item.
        'solidification': {'type': 'neoforge:tag_empty', 'tag': PROBE_TAG},
    }
    for lane in LANES:
        for case in CASES:
            masked = case == 'masked'
            payload = recipe(lane, masked=masked, revision=revision)
            if revision == 0:
                value = payload
            elif revision == 1 and masked:
                # Intentionally no root type, and deliberately undecodable carrier. `never`
                # must be checked before decode; this winning file still masks the lower ID.
                value = {COND: [{'type': 'neoforge:never'}], VALUE: 'not a recipe object'}
            else:
                extra = [accepted_gates[lane]] if revision == 1 and lane in accepted_gates else []
                value = wrap(payload, actual_ffd, *extra)
            entries[path(lane, case)] = value
    if revision == 0:
        entries[PROBE_TAG_PATH] = {'values': ['minecraft:stick']}
        # Use otherwise-unmatched real Forge water/lava to make both machines' masked
        # cases unambiguously idle, without changing bundled keys or registering fluids.
        entries['data/c/tags/fluid/honey.json'] = {'values': ['minecraft:water', 'minecraft:lava']}
        entries['data/neoforge/recipe_priorities.json'] = {'entries': {
            f'{NS}:{lane}/{case}': 100 for lane in LANES for case in CASES
        }}
    elif revision == 1:
        # Baseline already published a nonempty tag. An old-snapshot read would disable the solidification payload.
        entries[PROBE_TAG_PATH] = {'replace': True, 'values': []}
    if revision == 2:
        # Mutations are prepared last. A typed, lexically late canary prevents any of
        # this candidate (including the six viable replacements) from being published.
        entries[path('mutation', 'zzz_invalid')] = wrap(recipe('mutation', masked=False, revision=2), {'type': BAD_TYPE})
    return {name: json_bytes(value) for name, value in entries.items()}


def pack_bytes(revision):
    buffer = io.BytesIO()
    archive(buffer, pack_entries(revision))
    return buffer.getvalue()


def embedded():
    return {PACKAGE + name: pack_bytes(revision) for revision, name in enumerate(PACKS)}
