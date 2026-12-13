"""Offline grading for the stock generated-config trade witness."""
import hashlib
import json
from pathlib import Path
import re
import uuid
from zipfile import ZipFile

ARTIFACT = 'rb-beekeeper-generated-trade-srg.jar'
NULL_BUCKET_ARTIFACT = 'rb-beekeeper-generated-trade-null-bucket-srg.jar'
NULL_BUCKET = 'null-bucket'
PACKAGE = 'com/teamresourceful/resourcefulbees/smoke/beekeepergeneratedtrade/'
PROBE = PACKAGE + 'BeekeeperGeneratedTradeProbe'
TWEAKER = PACKAGE + 'launch/BeekeeperGeneratedTradeTweaker'
WITNESS = 'beekeeper-generated-trade-witness.json'
PREFIX = 'RB_BEEKEEPER_GENERATED_TRADE'
JAVA_VERSION = '1.8.0_202'
R62_SHA = 'a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01'
R65_SHA = 'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d'
PORT = 'resourcefulbees-port.jar'
FFD = 'farmers-future-delight-9983436.jar'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
LOG_CONFIG_SHA = '468672796baff31b727bfd5f9968b40bbe0c74525ffcf1bd1e8e0cde3fca2435'
PHASES = ('before', 'written', 'reloaded', 'shadowed')
GENERATE = '/resourcefulbees generate trade beekeeper'
FEEDBACK = 'Generated Resourceful Bees beekeeper trades.'
CURRENCY = 'resourcefulbees:gold_rose_bush'
BUCKET = 'minecraft:bucket'
STEM = 'rb_generated_trade_witness'
ITEM = f'resourcefulbees:{STEM}_honeycomb'
TRADE_ID = f'resourcefulbees:beekeeper/3/{STEM}_honeycomb'
DATA = 'data/resourcefulbees/'
CONFIG = 'config/resourcefulbees/'
COMB_PATH = CONFIG + f'honeycombs/{STEM}.json'
PACK = 'beekeeper-generated-trades-world/datapacks/beekeeper-generated-trade-witness/'
DEFINITION = DATA + f'villager_trade/beekeeper/3/{STEM}_honeycomb.json'
EXPORTS = {
    'definition': CONFIG + 'resources/' + DEFINITION,
    'level3_tag': CONFIG + 'resources/' + DATA + 'tags/villager_trade/beekeeper/level_3.json',
    'level5_tag': CONFIG + 'resources/' + DATA + 'tags/villager_trade/beekeeper/level_5.json',
}
FIXTURES = {
    COMB_PATH: b'{"honeycomb":{"block":false,"edible":false,"tradeData":{"amount":2,"maxTrades":7,"xp":5}}}\n',
    PACK + 'pack.mcmeta': b'{"pack":{"pack_format":3,"description":"Beekeeper generated trade deterministic draw"}}\n',
    PACK + DATA + 'trade_set/beekeeper/level_3.json': (
        b'{"trades":"#resourcefulbees:beekeeper/level_3","amount":64,"allow_duplicates":false,'
        b'"random_sequence":"resourcefulbees:beekeeper/level_3"}\n'),
}
# The world still only expands the draw; this startup comb is the sole source of the target.
NULL_BUCKET_FIXTURES = {
    **FIXTURES,
    COMB_PATH: (b'{"honeycomb":{"block":false,"edible":false,"tradeData":{"amount":2,'
                b'"secondaryItem":"minecraft:bucket","secondaryItemCost":null,"maxTrades":6,'
                b'"xp":4,"reputationDiscount":0.125}}}\n'),
}
COVER = ('{"wants":{"id":"resourcefulbees:gold_rose_bush","count":7},'
         f'"gives":{{"id":"{ITEM}","count":5}},"max_uses":9,"xp":6}}\n').encode()
COMB_SHA, META_SHA, DRAW_SHA = (hashlib.sha256(data).hexdigest() for data in FIXTURES.values())


def sha(path):
    with Path(path).open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest()


def h(data):
    return hashlib.sha256(data).hexdigest()


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def is_digest(value):
    return isinstance(value, str) and re.fullmatch('[0-9a-f]{64}', value) is not None


def integer(value, low, high):
    return type(value) is int and low <= value <= high


def strict_json(text):
    def no_duplicates(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, f'Duplicate JSON member {key}')
            result[key] = value
        return result

    return json.loads(text, object_pairs_hook=no_duplicates)


def verify_sidecar(path, *, null_bucket=False):
    with ZipFile(path) as jar:
        classes = (PROBE + '.class', PROBE + '$ProbeServer.class', TWEAKER + '.class')
        expected = {'META-INF/MANIFEST.MF', *classes}
        require(set(jar.namelist()) == expected and len(jar.namelist()) == len(expected) and jar.testzip() is None,
                'Expected only the three intact sidecar classes and a manifest')
        main, server, tweaker = (jar.read(name) for name in classes)
        require(all(data.startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x34') for data in (main, server, tweaker)),
                'Expected Java 8 class files')
        require(all(name in main for name in (b'func_71556_a', b'func_70934_b', b'func_70014_b', b'func_77395_g',
                                              b'func_72838_d', b'LivingUpdateEvent'))
                and b'func_193031_aM' in server and b'func_145747_a' in server
                and not any(name in main for name in (b'BeeTraitRuntime', b'LegacyTradeOffers', b'BeekeeperProfession', b'GenerateFiles')),
                'Expected remapped real command/entity/offer calls, not direct production test hooks')
        if null_bucket:
            require(all(name in main for name in (b'rb.beekeeperGeneratedTrade.nullBucket', b'minecraft', b'bucket',
                                                  b'priceMultiplier', b'func_74760_g')),
                    'Sidecar does not support the registered null-bucket witness (use the new SRG archive)')


def captured_bytes(entry, path, label):
    require(isinstance(entry, dict) and entry['path'] == path and isinstance(entry['text'], str)
            and h(entry['text'].encode('utf-8')) == entry['sha256'], f'Wrong disk path or hash for {label}')
    return entry['text'].encode('utf-8')


def exported_files(captures, *, null_bucket=False):
    require(set(captures) == set(EXPORTS), 'Missing generated export bytes')
    files = {key: strict_json(captured_bytes(captures[key], path, key)) for key, path in EXPORTS.items()}
    trade = files['definition']
    modifier = trade.get('given_item_modifier')
    require(trade['gives'] == {'id': ITEM} and 'given_item_modifiers' not in trade
            and isinstance(modifier, dict) and modifier.get('type') == 'minecraft:set_count'
            and integer(modifier.get('count'), 2, 2) and set(modifier) == {'type', 'count'}
            and trade['wants'] == {'id': CURRENCY, 'count': {'type': 'minecraft:uniform', 'min': 8, 'max': 16}},
            'Generated definition did not retain default base count 1 plus singular set_count 2')
    if null_bucket:
        additional = trade.get('additional_wants')
        require(isinstance(additional, dict) and set(additional) == {'id', 'count'} and additional['id'] == BUCKET,
                'Expected generated additional_wants to be the registered vanilla bucket')
        count = additional['count']
        require(isinstance(count, dict) and set(count) == {'type', 'min', 'max'} and count['type'] == 'minecraft:uniform'
                and integer(count['min'], 1, 1) and integer(count['max'], 4, 4),
                'Expected authored null cost to be written as an exact uniform 1–4 bucket cost')
        require(integer(trade['max_uses'], 6, 6) and integer(trade['xp'], 4, 4)
                and trade.get('reputation_discount') == 0.125, 'Generated definition lost other explicit trade fields')
    else:
        require('additional_wants' not in trade and integer(trade['max_uses'], 7, 7) and integer(trade['xp'], 5, 5),
                'Wrong legacy generated trade fields')
    three, five = files['level3_tag'], files['level5_tag']
    static = [f'resourcefulbees:beekeeper/3/{name}' for name in ('honeycomb', 'honey_bottle', 'honey_bucket', 'honey_block')]
    require(three['replace'] is False and three['values'][:4] == static and three['values'].count(TRADE_ID) == 1,
            'Generated L3 tag did not append the unique target after the four static references')
    require(five['replace'] is False and five['values'][0] == 'resourcefulbees:beekeeper/5/queen_bee_banner',
            'Expected the usual L5 tag as incidental write evidence, not an L5 offer test')


def sample(row, expected, *, null_bucket=False):
    require(str(uuid.UUID(row['uuid'])) == row['uuid'] and integer(row['entity_id'], 0, 2**31 - 1)
            and row['profession'] == 'resourcefulbees:beekeeper' and integer(row['rank'], 3, 3)
            and integer(row['ffd_level'], 3, 3) and integer(row['xp'], 70, 70)
            and integer(row['rank2_size'], 2, 254) and integer(row['offer_count'], row['rank2_size'] + 1, 255)
            and row['offer_count'] - row['rank2_size'] < 64 and is_digest(row['ledger_sha256']),
            'Expected indexed real rank-three trader and native ledger under modern FFD')
    target = row['target']
    if expected == 0:
        require(target == [], 'Custom offer visible before explicit reload')
        return
    require(isinstance(target, list) and len(target) == 1, 'Expected exactly one generated item in the enumerated L3 pool')
    result, = target
    buy, sell = result['buy'], result['sell']
    price = (8, 16) if expected == 2 else (7, 7)
    limit, xp = (6, 4) if null_bucket else ((7, 5) if expected == 2 else (9, 6))
    if null_bucket:
        second = result['buy_b']
        require(isinstance(second, dict) and second['id'] == BUCKET and integer(second['count'], 1, 4)
                and integer(second['meta'], 0, 0) and BUCKET in result['nbt'], 'Wrong native secondary bucket payment')
        require(result.get('price_multiplier') == 0.125, 'Wrong native FFD priceMultiplier')
    else:
        require(result['buy_b'] is None, 'Unexpected legacy secondary payment')
    require(integer(result['index'], row['rank2_size'], row['offer_count'] - 1)
            and sell['id'] == ITEM and integer(sell['count'], expected, expected) and integer(sell['meta'], 0, 0)
            and buy['id'] == CURRENCY and integer(buy['count'], *price) and integer(buy['meta'], 0, 0)
            and integer(result['uses'], 0, 0) and integer(result['max_uses'], limit, limit)
            and integer(result['experience'], xp, xp) and ITEM in result['nbt'] and 'farmers_future_delight:offer' in result['nbt'],
            f'Wrong real L3 target offer: {result}')


def check_witness(witness, captures, run_id, log_lines, *, cover=False, null_bucket=False, author_input=None):
    require(not (cover and null_bucket), 'Null-bucket mode has no shadow frame')
    require(str(uuid.UUID(run_id)) == run_id and witness['run_id'] == run_id and integer(witness['schema'], 1, 1)
            and witness.get('variant') == (NULL_BUCKET if null_bucket else None)
            and witness['status'] == 'OBSERVED' and 'error' not in witness and witness['cover'] is cover
            and witness['java'] == JAVA_VERSION and witness['forge'] == '14.23.5.2859'
            and witness['ffd'] == '1.7.1:9983436' and witness['port'] == PORT,
            'Wrong or incomplete stock witness header')
    comb_sha = COMB_SHA
    if null_bucket:
        raw = captured_bytes(author_input, COMB_PATH, 'null bucket author input')
        require(raw == NULL_BUCKET_FIXTURES[COMB_PATH], 'Wrong author input: expected explicit null with a vanilla bucket')
        require(witness.get('registered_secondary_item') == BUCKET, 'Did not witness the registered vanilla bucket')
        comb_sha = author_input['sha256']
    else:
        require(author_input is None, 'Unexpected authoring input capture on a legacy receipt')
    require(witness['registered_item'] == ITEM and witness['comb_fixture_sha256'] == comb_sha
            and witness['pack_meta_sha256'] == META_SHA and witness['draw_set_sha256'] == DRAW_SHA,
            'Wrong runtime startup comb or deterministic L3 draw fixture')
    exported_files(captures, null_bucket=null_bucket)
    phases = PHASES if cover else PHASES[:3]
    rows = witness['phases']
    require(tuple(row['phase'] for row in rows) == phases, 'Missing, duplicate, or misordered phases')
    framed = []
    sentinel = []
    for line in log_lines:
        _, sep, frame = line.partition(PREFIX + ' ')
        if not sep:
            continue
        if frame.startswith('PHASE '):
            framed.append(strict_json(frame[6:]))
        elif frame.startswith('OBSERVED '):
            sentinel.append(frame)
        else:
            raise ValueError('Unexpected framed record')
    require(framed == rows and sentinel == [f'OBSERVED {run_id} phases={len(phases)}'],
            'Full Forge transcript did not match the measured rows and unique completion sentinel')
    kept, uuids, ids = [], set(), set()
    for i, row in enumerate(rows):
        cmd = row['command']
        if i == 0:
            require(cmd is None, 'Baseline issued a command')
        else:
            require(cmd['input'] == (GENERATE if i == 1 else '/reload') and integer(cmd['result'], 1, 1)
                    and integer(cmd['vanilla_completed'], int(i >= 2), int(i >= 2))
                    and cmd['rejection'] is None and cmd['feedback'] == (FEEDBACK if i == 1 else None),
                    'Expected one real generate with no reload, or one completed and unrejected /reload')
        for key in EXPORTS:
            require(row[key + '_sha256'] == (captures[key]['sha256'] if i else None),
                    f'{key} existed before generation or diverged from the actual archived config file')
        require(row['shadow_sha256'] == (h(COVER) if i == 3 else None), 'Unexpected world definition or shadow change')
        sample(row['fresh'], (0, 0, 2, 5)[i], null_bucket=null_bucket)
        require(row['fresh']['uuid'] not in uuids and row['fresh']['entity_id'] not in ids, 'Reused a fresh villager identity')
        require(row['retained'] == kept, 'Old villagers/ledgers were replaced or recalculated')
        if i == 1:
            require(row['fresh']['offer_count'] == kept[0]['offer_count'], 'Generation changed the size of a fresh ledger before reload')
        uuids.add(row['fresh']['uuid'])
        ids.add(row['fresh']['entity_id'])
        kept.append(row['fresh'])
