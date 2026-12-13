"""Protocol and bytecode checks for the private recipe-book pickup witness."""
from pathlib import Path
import re
import uuid
from zipfile import ZipFile

SCHEMA = 'rb-recipe-book-pickup-v1'
RESULT = 'recipe-book-result.tsv'
RECIPE = 'resourcefulbees:honey_bucket_to_bottles'
BUCKET = 'resourcefulbees:honey_bucket'
BOTTLE = 'farmers_future_delight:honey_bottle'
PROBE = 'com/teamresourceful/resourcefulbees/smoke/recipebook/RecipeBookProbe'
SENTINELS = {'control': 'locked', 'fixed': 'unlocked'}


def verify_sidecar(path: Path):
    # Check actual MCP -> SRG outputs, including members referenced through subclasses.
    pins = {
        '': (b'func_71410_x', b'func_193830_f', b'func_193373_a', b'resourcefulbees.smoke.recipeBookPickup'),
        '$Trial': (b'func_72838_d', b'func_180468_a', b'field_75160_f', b'func_193055_i', b'func_193830_f'),
        '$PacketTap': (b'func_192595_a', b'func_194151_e', b'SPacketRecipeBook'),
    }
    with ZipFile(path) as jar:
        for suffix, tokens in pins.items():
            raw = jar.read(PROBE + suffix + '.class')
            if raw[:4] != b'\xca\xfe\xba\xbe' or raw[6:8] != b'\x004' or not all(t in raw for t in tokens):
                raise ValueError(f'Expected Java 8 SRG witness in {path}: {suffix or PROBE}')
        if any(not (name == 'META-INF/MANIFEST.MF' or name.startswith(PROBE) and name.endswith('.class'))
               for name in jar.namelist()):
            raise ValueError('Expected a sidecar-only probe JAR')


def parse_witness(raw: bytes, mode: str):
    rows = raw.decode('utf-8').splitlines()
    if len(rows) != 7 or rows[:2] != [SCHEMA, 'runtime\tsrg\tintegrated-local\tsurvival'] or not raw.endswith(b'\n'):
        raise ValueError('No complete stock-client recipe witness')
    state = SENTINELS[mode]
    before, after, adds = ('absent', 'absent', '0') if mode == 'control' else ('pending', 'inventory', '1')
    if rows[2].split('\t') != ['before', RECIPE, 'locked', 'locked', before]:
        raise ValueError('Recipe was not initially locked on both sides or wrong hidden advancement baseline')
    pickup = rows[3].split('\t')
    if len(pickup) != 5 or pickup[0] != 'pickup' or pickup[2:4] != [BUCKET, '1']:
        raise ValueError('Wrong EntityItem pickup witness')
    entity = uuid.UUID(pickup[1])
    if not entity.int or str(entity) != pickup[1] or not re.fullmatch(r'[1-9][0-9]{0,4}', pickup[4]) or int(pickup[4]) < 60:
        raise ValueError('Missing real pickup identity or observation window')
    if rows[4].split('\t') != ['book', RECIPE, state, state, adds, '0', after]:
        raise ValueError('Wrong exact recipe, server/client book, ADD count, or inventory criterion')
    craft = rows[5].split('\t')
    if len(craft) != 7 or craft[:6] != ['workbench', RECIPE, BOTTLE, '4', BOTTLE, '4']:
        raise ValueError('Wrong native recipe or server/client crafting result')
    if not re.fullmatch(r'[1-9][0-9]{0,2}', craft[6]) or int(craft[6]) > 100:
        raise ValueError('No synchronized workbench window')
    if rows[6] != f'PASS WITNESS {state}':
        raise ValueError('Wrong probe verdict')
    return {'schema': SCHEMA, 'observed': state, 'recipe': RECIPE, 'pickup_uuid': str(entity),
            'server_ticks_after_pickup': int(pickup[4]), 'target_add_packets': int(adds),
            'advancement': after, 'workbench_window': int(craft[6]), 'result': f'{BOTTLE} x4', 'rows': rows}
