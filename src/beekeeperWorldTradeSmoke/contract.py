"""Cold contract for one Forge 2859 beekeeper directory-pack /reload sequence."""
import hashlib
import json
from pathlib import Path
import re
import uuid
from zipfile import ZipFile

ARTIFACT = 'rb-beekeeper-world-trade-srg.jar'
PACKAGE = 'com/teamresourceful/resourcefulbees/smoke/beekeeperworldtrade/'
PROBE = PACKAGE + 'BeekeeperWorldTradeProbe'
TWEAKER = PACKAGE + 'launch/BeekeeperWorldTradeTweaker'
WITNESS = 'beekeeper-world-trade-witness.json'
PREFIX = 'RB_BEEKEEPER_WORLD_TRADE'
JAVA_VERSION = '1.8.0_202'
R60_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
PORT = 'resourcefulbees-port.jar'
FFD = 'farmers-future-delight-9983436.jar'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
REJECTION = 'Resourceful Bees kept the previous server resources:'
PHASES = ('initial', 'edited', 'applied', 'rejected', 'restored')
PACK_META = b'{"pack":{"pack_format":3,"description":"Beekeeper world trade stock witness"}}\n'
TRADE_SET = b'{"trades":["rb_trade_witness:paper"],"amount":1}\n'
TRADE = (b'{"wants":{"id":"resourcefulbees:gold_rose_bush","count":2},'
         b'"gives":{"id":"minecraft:paper","count":1},"max_uses":7,"xp":5,'
         b'"given_item_modifier":{"type":"minecraft:set_count","count":3}}\n')
BROKEN_TRADE = TRADE.replace(b'minecraft:set_count', b'rb_trade_witness:not_a_modifier')
CURRENCY = 'resourcefulbees:gold_rose_bush'


def sha(path):
    with Path(path).open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest()


def h(data):
    return hashlib.sha256(data).hexdigest()


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def is_digest(text):
    return isinstance(text, str) and re.fullmatch('[0-9a-f]{64}', text) is not None


def verify_sidecar(path):
    with ZipFile(path) as jar:
        classes = (PROBE + '.class', PROBE + '$ProbeServer.class', TWEAKER + '.class')
        expected = {'META-INF/MANIFEST.MF', *classes}
        require(set(jar.namelist()) == expected and len(jar.namelist()) == len(expected) and jar.testzip() is None,
                'Expected only the three intact sidecar classes and a manifest')
        main, server, tweaker = (jar.read(name) for name in classes)
        require(all(data.startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x34') for data in (main, server, tweaker)),
                'Expected Java 8 class files')
        require(all(name in main for name in (b'func_71556_a', b'func_70934_b', b'func_70014_b', b'func_77395_g', b'func_72838_d'))
                and b'func_193031_aM' in server and b'func_145747_a' in server
                and b'BeeTraitRuntime' not in main and b'LegacyTradeOffers' not in main and b'BeekeeperProfession' not in main,
                'Expected remapped native reload/entity/recipe calls, not production test hooks')


def entity(sample):
    require(str(uuid.UUID(sample['uuid'])) == sample['uuid'] and type(sample['entity_id']) is int
            and sample['entity_id'] >= 0 and sample['profession'] == 'resourcefulbees:beekeeper' and sample['rank'] == 1
            and isinstance(sample['offers'], list), 'Expected real, rank-one beekeeper identity and offers')


def offer(row, item, price, count, max_uses, experience):
    buy, sell = row['buy'], row['sell']
    require(buy['id'] == CURRENCY and buy['count'] in price and buy['meta'] == 0 and row['buy_b'] is None
            and sell['id'] == item and sell['count'] in count and sell['meta'] == 0
            and row['uses'] == 0 and row['max_uses'] == max_uses and row['reward_exp'] is True
            and row['experience'] == experience and row['nbt'].startswith('{') and row['nbt'].endswith('}'),
            f'Unexpected actual offer for {item}: {row}')


def check_witness(witness, run_id, log_lines, *, fixed_defaults=False):
    require(str(uuid.UUID(run_id)) == run_id and witness['run_id'] == run_id and witness['schema'] == 1
            and witness['status'] == 'OBSERVED' and 'error' not in witness and witness['java'] == JAVA_VERSION
            and witness['forge'] == '14.23.5.2859' and witness['ffd'] == '1.7.1:9983436' and witness['port'] == PORT,
            'Wrong run or loaded stock inputs')
    rows = witness['phases']
    require(tuple(row['phase'] for row in rows) == PHASES, 'Expected exactly five ordered phases')
    lines = [line.partition(PREFIX + ' ')[2] for line in log_lines if PREFIX + ' ' in line]
    require(len(lines) == 6 and all(line.startswith('PHASE ') for line in lines[:-1])
            and lines[-1] == f'OBSERVED {run_id} phases=5', 'Missing, extra or out-of-order stock log frames')
    require([json.loads(line.removeprefix('PHASE ')) for line in lines[:-1]] == rows,
            'Archived stock log phases do not match Java witness')
    initial, edited, applied, rejected, restored = rows
    for i, row in enumerate(rows):
        phase = row['phase']
        present = 0 < i < 4
        require(row['pack_present'] is present and row['meta_sha256'] == (h(PACK_META) if present else None)
                and row['set_sha256'] == (h(TRADE_SET) if present else None)
                and row['trade_sha256'] == (h(BROKEN_TRADE if phase == 'rejected' else TRADE) if present else None),
                f'{phase}: wrong bytes read back from the directory pack')
        command = row['command']
        if i < 2:
            require(command is None, f'{phase}: no /reload allowed')
        else:
            require(command['input'] == '/reload' and command['result'] == 1, f'{phase}: invalid /reload dispatch')
            if phase == 'rejected':
                message = command['rejection']
                require(command['vanilla_completed'] == 0 and isinstance(message, str) and message.startswith(REJECTION)
                        and 'rb_trade_witness:paper' in message and 'set_count modifier' in message,
                        'Bad trade must be rejected by production before vanilla reload')
            else:
                require(command['vanilla_completed'] == 1 and command['rejection'] is None,
                        f'{phase}: vanilla reload did not complete without a production rejection')
        entity(row['fresh'])
        require(row['retained_default'] == (initial['fresh'] if i > 0 else None),
                f'{phase}: original villager or its serialized ledger changed')
        require(row['retained_applied'] == (applied['fresh'] if i > 2 else None),
                f'{phase}: previously generated custom ledger changed')
    for name in ('uuid', 'entity_id'):
        require(len({row['fresh'][name] for row in rows}) == 5, f'Expected five independently spawned villagers ({name})')
    default = initial['fresh']['offers']
    require(len(default) == 2, 'Bundled rank-one pool must produce two offers')
    by_id = {row['sell']['id']: row for row in default}
    require(set(by_id) == {'resourcefulbees:wax', 'resourcefulbees:bee_jar'}, 'Wrong bundled level-one results')
    default_count = (1,) if fixed_defaults else range(1, 5)
    offer(by_id['resourcefulbees:wax'], 'resourcefulbees:wax', range(1, 3), default_count, 12, 3)
    offer(by_id['resourcefulbees:bee_jar'], 'resourcefulbees:bee_jar', range(2, 5), default_count, 8, 3)
    require(edited['fresh']['offers'] == default, 'The pack leaked before /reload')
    custom = applied['fresh']['offers']
    require(len(custom) == 1, 'Good reload did not replace level-one offers for a fresh villager')
    offer(custom[0], 'minecraft:paper', (2,), (3,), 7, 5)
    require(rejected['fresh']['offers'] == custom, 'Invalid candidate replaced the previously published generation')
    require(restored['fresh']['offers'] == default, 'Pack deletion and /reload did not restore bundled offers')
