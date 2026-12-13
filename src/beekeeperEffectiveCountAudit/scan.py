#!/usr/bin/env python3
"""Recompute fixed 26.3 beekeeper sell counts from the shipped bytes, not authoring data."""

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


KINDS = ('villager_trade/', 'trade_set/', 'tags/villager_trade/')
DONOR_PREFIX = 'data/resourcefulbees/'
PORT_PREFIX = 'resourcefulbees-port/trades/'
TOTALS = [2, 4, 21, 70, 22]
LEGACY_TOTALS = [2, 0, 17, 0, 21]
CHANGED = {'resourcefulbees:beekeeper/1/wax', 'resourcefulbees:beekeeper/1/bee_jar'}
TSV = Path(__file__).with_name('effective-counts.tsv')


def require(test, message):
    if not test:
        raise ValueError(message)


def pin(path, expected):
    with path.open('rb') as file:
        actual = hashlib.file_digest(file, 'sha256').hexdigest()
    require(actual == expected, f'{path}: unexpected SHA-256 {actual}; want {expected}')
    return path


def input_paths(validation, mc):
    build = validation / 'colony-controller-ui/source-rebuild-26.3/build'
    return {
        'vanilla': pin(mc / 'versions/26.3/26.3.jar',
                       '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d'),
        'neoforge': pin(build / 'moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar',
                        'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c'),
        'donor': pin(build / 'libs/resourcefulbees-2.0.1-alpha.1.jar',
                     'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'),
        'dfu': pin(mc / 'libraries/com/mojang/datafixerupper/10.0.21/datafixerupper-10.0.21.jar',
                   '3547cb1da8993fb7ebd42494d0e78997d2cfbe90c421f5efd022863e6909941e'),
        'r61': pin(validation / 'inputs/resourcefulbees-1.12.2-r61-caa22635.jar',
                   'caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86'),
    }


def audit_bytecode(paths, javap, tmp):
    def disassemble(jar, cls):
        return subprocess.run([str(javap), '-J-XX:-UsePerfData', f'-J-Djava.io.tmpdir={tmp}',
                               '-J-Duser.language=en', '-p', '-c', '-classpath', str(paths[jar]), cls],
                              check=True, capture_output=True, text=True, encoding='utf-8', timeout=20).stdout

    def method(text, signature):
        # Match a specific javap declaration (an overload must be disambiguated).
        declarations = re.findall(r'^  (\S[^\n]*);\n    Code:\n(.*?)(?=\n\n|\Z)', text, re.M | re.S)
        bodies = [body for header, body in declarations if signature in header]
        require(len(bodies) == 1, f'Expected one javap body for {signature}; found {len(bodies)}')
        return bodies[0]

    def ordered(body, *patterns):
        for pattern in patterns:
            match = re.search(pattern, body)
            require(match is not None, f'Missing ordered javap anchor: {pattern!r}')
            body = body[match.end():]

    dfu = disassemble('dfu', 'com.mojang.serialization.Codec')
    ordered(method(dfu, ' optionalFieldOf(java.lang.String)'), r'iconst_0', r'optionalField:\(')
    ordered(method(dfu, ' optionalField(java.lang.String,'), r'class com/mojang/serialization/codecs/OptionalFieldCodec',
            r'OptionalFieldCodec\."<init>"')
    ordered(method(dfu, ' optionalFieldOf(java.lang.String, A)'), r'optionalFieldOf:\(')
    ordered(method(dfu, ' lambda$optionalFieldOf$11('), r'Optional\.orElse:', r'areturn')
    optional = disassemble('dfu', 'com.mojang.serialization.codecs.OptionalFieldCodec')
    ordered(method(optional, ' decode(com.mojang.serialization.DynamicOps<T>,'),
            r'Field name:', r'MapLike\.get:', r'ifnonnull', r'Optional\.empty:', r'DataResult\.success:', r'areturn')

    for jar in ('vanilla', 'neoforge'):
        villager_trade = disassemble(jar, 'net.minecraft.world.item.trading.VillagerTrade')
        require('given_item_modifiers' not in villager_trade, f'{jar}: unexpected plural-key alias')
        ordered(method(villager_trade, ' lambda$static$0('),
                r'ItemStackTemplate\.CODEC:', r'String gives\n', r'Codec\.fieldOf:',
                r'LootItemFunctions\.CODEC:', r'String given_item_modifier\n',
                r'Codec\.optionalFieldOf:\(Ljava/lang/String;\)')
        offer = method(villager_trade, ' getOffer(')
        ordered(offer, r'ItemStackTemplate\.create:[^\n]*\n\s*\d+: astore_2',
                r'Field givenItemModifier:', r'Optional\.isPresent:', r'LootItemFunction\.apply:',
                r'class net/minecraft/world/item/trading/MerchantOffer\n', r'aload_2', r'Field maxUses:',
                r'MerchantOffer\."<init>"', r'areturn')
        guard = re.search(r'Field givenItemModifier:[^\n]*\n[^\n]*Optional\.isPresent:[^\n]*\n\s*(\d+): ifeq\s+(\d+)', offer)
        call = re.search(r'^\s*(\d+): invokeinterface[^\n]*LootItemFunction\.apply:', offer, re.M)
        require(guard and call and int(guard[1]) < int(call[1]) < int(guard[2]),
                f'{jar}: givenItemModifier must be skipped when absent')
        require(set(re.findall(r'Method net/minecraft/world/item/ItemStack\.(\w+):', offer))
                == {'isEmpty', 'remove', 'get'}, f'{jar}: unexpected result stack operations')
        template = disassemble(jar, 'net.minecraft.world.item.ItemStackTemplate')
        ordered(method(template, ' lambda$static$0('),
                r'iconst_1\n[^\n]*bipush\s+99\n[^\n]*ExtraCodecs\.intRange:',
                r'String count\n[^\n]*iconst_1\n[^\n]*Integer\.valueOf:',
                r'Codec\.optionalFieldOf:\(Ljava/lang/String;Ljava/lang/Object;\)')
        ordered(method(template, ' create()'), r'Field count:I', r'ItemStack\."<init>"', r'Method validate:', r'areturn')
        ordered(method(template, ' validate('), r'ItemStack\.validateStrict:', r'Field net/minecraft/world/item/ItemStack\.EMPTY:',
                r'areturn', r'aload_1', r'areturn')
        merchant_offer = disassemble(jar, 'net.minecraft.world.item.trading.MerchantOffer')
        ordered(method(merchant_offer, ', int, int, boolean, int, int, float, int)'),
                r'aload_3\n[^\n]*putfield[^\n]*Field result:', r'return')
        ordered(method(merchant_offer, ' getResult()'), r'getfield[^\n]*Field result:', r'areturn')
        ordered(method(merchant_offer, ' assemble()'), r'getfield[^\n]*Field result:', r'ItemStack\.copy:', r'areturn')

    port = 'com.teamresourceful.resourcefulbees.trade.'
    table = disassemble('r61', port + 'BeekeeperTradeTable')
    ordered(method(table, ' loadTrade('), r'String given_item_modifiers\n', r'getAsJsonArray:',
            r'new[^\n]*class [^\n]*BeekeeperTradeTable\$Stack', r'String function\n', r'Method modifier:',
            r'BeekeeperTradeTable\$Stack\."<init>"', r'astore\s+5')
    ordered(method(table, ' modifier(com.google.gson.JsonObject, java.lang.String)'),
            r'String minecraft:set_count\n', r'String count\n', r'BeekeeperTradeTable\$Count.access\$300:')
    stack = disassemble('r61', port + 'BeekeeperTradeTable$Stack')
    ordered(method(stack, ' read('), r'String count\n[^\n]*JsonObject\.get:[^\n]*\n[^\n]*iconst_1',
            r'BeekeeperTradeTable\$Count\.access\$300:')
    trade = disassemble('r61', port + 'BeekeeperTradeTable$Trade')
    ordered(method(trade, ' resultCount('), r'Field gives:', r'BeekeeperTradeTable\$Stack\.count:',
            r'BeekeeperTradeTable\$Count\.roll:')
    count = disassemble('r61', port + 'BeekeeperTradeTable$Count')
    ordered(method(count, ' read('), r'ifnonnull', r'Method fixed:', r'String minecraft:uniform\n',
            r'String min\n', r'String max\n')
    ordered(method(count, ' roll('), r'Field min:I', r'Field max:I', r'if_icmpne', r'Field min:I', r'goto',
            r'Field min:I', r'Field max:I', r'Field min:I', r'isub', r'iconst_1', r'iadd', r'Random\.nextInt:', r'iadd', r'ireturn')
    legacy = disassemble('r61', port + 'LegacyTradeOffers')
    ordered(method(legacy, ' offer('), r'ResolvedTrade\.gives:', r'BeekeeperTradeTable\$Trade\.resultCount:',
            r'Method sized:', r'astore\s+5', r'ResolvedTrade\.wants:', r'aload\s+5\n[^\n]*iconst_0',
            r'MerchantRecipe\."<init>"')
    ordered(method(legacy, ' sized('), r'ItemStack\.func_77976_d:', r'Math\.min:', r'ItemStack\.func_190920_e:')
    item = 'com.teamresourceful.resourcefulbees.item.'
    jar = disassemble('r61', item + 'ItemBeeJar')
    ordered(method(jar, '.ItemBeeJar()'), r'bipush\s+16', r'func_77625_d:')
    wax = disassemble('r61', item + 'ItemWax')
    ordered(method(wax, '.ItemWax()'), r'LegacyNamedItem\.\"<init>\"', r'return')
    named = disassemble('r61', item + 'LegacyNamedItem')
    ordered(method(named, '.LegacyNamedItem()'), r'net/minecraft/item/Item\.\"<init>\"', r'return')
    for cls in (jar, wax, named):
        require(not any(symbol in cls for symbol in (' getItemStackLimit(', ' func_77639_j(')),
                'Unexpected R61 output item stack limit override')


def read_tree(jar, prefixes):
    entries = {}
    for info in jar.infolist():
        for prefix in prefixes:
            if info.filename.startswith(prefix):
                relative = info.filename[len(prefix):]
                if relative.startswith(KINDS) and relative.endswith('.json'):
                    require(relative not in entries, f'Duplicate packaged entry: {info.filename}')
                    entries[relative] = jar.read(info)
    return entries


def resource_path(resource, kind):
    require(isinstance(resource, str) and re.fullmatch(r'resourcefulbees:beekeeper(/[a-z0-9_]+)+', resource),
            f'Unexpected resource in frozen {kind} tree: {resource!r}')
    return f'{kind}{resource.split(":", 1)[1]}.json'


def legacy_range(data):
    if 'given_item_modifiers' not in data:
        return None
    values = data['given_item_modifiers']
    require(isinstance(values, list) and len(values) == 1, 'Expected one historical function')
    modifier = values[0]
    require(isinstance(modifier, dict) and set(modifier) == {'count', 'function'}
            and modifier['function'] == 'minecraft:set_count', 'Unexpected historical function')
    count = modifier['count']
    require(isinstance(count, dict) and set(count) == {'type', 'min', 'max'} and count['type'] == 'minecraft:uniform',
            'Expected a historical uniform provider')
    low, high = count['min'], count['max']
    require(all(type(n) in (int, float) and 1 <= n <= 4 and int(n) == n for n in (low, high)) and low <= high,
            f'Out-of-contract historical bounds: {low!r}, {high!r}')
    return int(low), int(high)


def scan_tables(donor_path, port_path):
    with ZipFile(donor_path) as donor, ZipFile(port_path) as port:
        source = read_tree(donor, (DONOR_PREFIX,))
        bundled = read_tree(port, (PORT_PREFIX + 'main/', PORT_PREFIX + 'generated/'))
        require(len(source) == 130 and source == bundled, 'Expected 130 byte-identical source/port trade entries')
        mixins = donor.read('resourcefulbees.mixins.json')
        require(hashlib.sha256(mixins).hexdigest() == '08a583317c225ae675cb80b514b0189e6f91d10a7669552c4adecd3edc52d2d7',
                'Unexpected source-rebuild mixin manifest')
        entries = {path: json.loads(data) for path, data in source.items()}

    visited = set()

    def expand(tag, parents):
        path = resource_path(tag, 'tags/villager_trade/')
        require(path not in parents, f'Cyclic tag {tag}')
        visited.add(path)
        data = entries[path]
        require(set(data) <= {'values', 'replace'} and data.get('replace', False) is False
                and isinstance(data.get('values'), list), f'Unexpected frozen tag form: {tag}')
        ids = []
        for entry in data['values']:
            require(isinstance(entry, str), f'Unexpected frozen tag entry in {tag}: {entry!r}')
            if entry.startswith('#'):
                ids.extend(expand(entry[1:], (*parents, path)))
            else:
                ids.append(entry)
        return ids

    lines = ['rank\ttrade_id\tgives_id\tgives_count\tgiven_item_modifier\tlegacy_plural_set_count\t26_3_sell_count\tr61_sell_count']
    seen = set()
    changed = set()
    legacy_counts = Counter()
    tiered = 'resourcefulbees:beekeeper/tiered_hives'
    require(len(expand(tiered, ())) == 68, 'Expected 68 generated nest rows in tiered_hives')
    for rank in range(1, 6):
        root = f'resourcefulbees:beekeeper/level_{rank}'
        path = resource_path(root, 'trade_set/')
        visited.add(path)
        data = entries[path]
        require(data == {'trades': f'#{root}', 'amount': 2, 'allow_duplicates': False, 'random_sequence': root},
                f'Unexpected frozen rank-{rank} set: {data}')
        tag = entries[resource_path(root, 'tags/villager_trade/')]
        require([v for v in tag['values'] if v.startswith('#')] == ([f'#{tiered}'] if rank == 4 else []),
                f'Unexpected nested rank-{rank} tag')
        ids = expand(root, ())
        require(len(ids) == TOTALS[rank - 1] and len(ids) == len(set(ids)), f'Unexpected rank-{rank} closure')
        for trade in sorted(ids):
            path = resource_path(trade, 'villager_trade/')
            require(trade.startswith(f'resourcefulbees:beekeeper/{rank}/') and trade not in seen,
                    f'Wrong rank or duplicate candidate: {trade}')
            visited.add(path)
            seen.add(trade)
            offer = entries[path]
            gives = offer['gives']
            require('count' not in gives, f'Unexpected explicit gives.count: {trade}')
            require('given_item_modifier' not in offer, f'Unexpected active singular modifier: {trade}')
            require(re.fullmatch(r'[a-z0-9_]+:[a-z0-9_/]+', gives['id']), f'Bad result ID: {trade}')
            historical = legacy_range(offer)
            if historical is not None:
                legacy_counts[rank] += 1
            modern = gives.get('count', 1)  # Native template default; no singular modifier to run.
            old = historical or (modern, modern)  # Archived R61 consumes the plural before making an offer.
            if old != (modern, modern):
                require(old == (1, 4) and gives['id'] == 'resourcefulbees:' + trade.rsplit('/', 1)[1],
                        f'Unexpected historical result range: {trade}')
                changed.add(trade)
            r61 = str(old[0]) if old[0] == old[1] else f'{old[0]}..{old[1]}'
            plural = 'absent' if historical is None else f'uniform({historical[0]},{historical[1]})'
            lines.append(f'{rank}\t{trade}\t{gives["id"]}\tabsent\tabsent\t{plural}\t{modern}\t{r61}')
    require(visited == set(entries) and len(seen) == 119, 'Expected the complete 119-row candidate pool, no orphans')
    require([legacy_counts[rank] for rank in range(1, 6)] == LEGACY_TOTALS, 'Unexpected historical-key distribution')
    require(changed == CHANGED, f'Unexpected production count delta: {sorted(changed)}')
    return ('\n'.join(lines) + '\n').encode('ascii')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation-root', type=Path, required=True, help='existing work/forge-validation')
    parser.add_argument('--mc-install', type=Path, default=Path('D:/curseforge/minecraft/Install'))
    parser.add_argument('--javap', type=Path, default=Path('D:/java25/bin/javap.exe'))
    parser.add_argument('--print-tsv', action='store_true', help='write recomputed canonical TSV to stdout instead of diffing it')
    args = parser.parse_args()
    try:
        validation = args.validation_root.resolve(strict=True)
        tmp = (validation / 'tmp').resolve(strict=True)
        require(tmp.is_dir() and tmp.is_relative_to(validation), 'Use the existing tmp inside the validation root')
        paths = input_paths(validation, args.mc_install)
        data = scan_tables(paths['donor'], paths['r61'])
        audit_bytecode(paths, args.javap.resolve(strict=True), tmp)
        if args.print_tsv:
            sys.stdout.buffer.write(data)
        else:
            require(TSV.read_bytes() == data, f'Recomputed TSV differs from {TSV}')
            print('PASS: Mojang/NeoForge 26.3, same-source RB, DFU and R61 pins; compiled count paths and 130 identical trade resources')
            print('PASS: 119 candidates (2/4/21/70/22), 40 plural (2/0/17/0/21), 0 explicit gives.count, 0 singular')
            print('PASS: two changed result ranges (wax and empty bee jar, R61 1..4 vs 26.3 exactly 1)')
            print(f'TSV SHA-256: {hashlib.sha256(data).hexdigest()}')
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as error:
        print(f'FAIL: {error}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
