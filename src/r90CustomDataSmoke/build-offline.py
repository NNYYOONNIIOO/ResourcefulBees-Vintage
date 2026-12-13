"""Build the QA observer and fixture ZIPs from pinned local inputs; never launch Forge."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[3] / 'work' / 'forge-validation'
R90 = HERE.parents[2] / 'ResourcefulBees-Vintage-Forge-1.12.2-r90.jar'
FFD = WORK / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
MAPPING = WORK / 'port-build/build/createMcpToSrg/output.tsrg'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
INPUT_SHA = {
    'r90': '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b',
    'ffd': '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
    'mapping': 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3',
    'mapped_forge': '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38',
}
LIBS = (
    ('net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar', '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd'),
    ('com.google.guava/guava/21.0', 'guava-21.0.jar', '972139718abc8a4893fa78cba8cf7b2c903f35c97aaf44fa3031b0669948b480'),
    ('com.google.code.gson/gson/2.8.0', 'gson-2.8.0.jar', 'c6221763bd79c4f1c3dc7f750b5f29a0bb38b367b81314c4f71896e340c40825'),
    ('org.apache.logging.log4j/log4j-api/2.15.0', 'log4j-api-2.15.0.jar', 'c8c33e7e8e05496dae69cf0caac8c3092cffd937a164526e92922d2d566d0a55'),
    ('io.netty/netty-all/4.1.9.Final', 'netty-all-4.1.9.Final.jar', 'fd5ad66cdd0a496d281b26c699f4511da7c3f95083659ebb7bae22dab876581a'),
    ('com.mojang/authlib/1.5.25', 'authlib-1.5.25.jar', 'c8a095123be93c59d4ac29e4a0616495b3d479ac65913cb719a81ee583e9dfcd'),
    ('net.minecraft/launchwrapper/1.12', 'launchwrapper-1.12.jar', '57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f'),
)
PACKAGE = 'local/rb112/r90custom/'
OBSERVER = PACKAGE + 'R90CustomDataObserver'
SET = 'data/resourcefulbees/trade_set/beekeeper/level_1.json'
TRADE = 'data/r90_custom/villager_trade/emeralds_for_cookies.json'
LOOT = 'data/resourcefulbees/loot_table/entities/coal_bee.json'
META = 'pack.mcmeta'


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(path):
    result = sha256()
    with path.open('rb') as file:
        for data in iter(lambda: file.read(1 << 20), b''):
            result.update(data)
    return result.hexdigest()


def pinned(path, expected):
    path = path.resolve(strict=True)
    require(digest(path) == expected, f'Unexpected pinned input SHA-256: {path}')
    return path


def cached_jar(cache, coord, name, expected):
    group, module, version = coord.split('/')
    direct = cache / 'forge_gradle/maven_downloader' / Path(*group.split('.'), module, version) / name
    indexed = (cache / 'modules-2/files-2.1' / coord).glob(f'*/{name}')
    for path in (direct, *sorted(indexed)):
        if path.is_file() and digest(path) == expected:
            return path.resolve(strict=True)
    raise ValueError(f'Missing pinned cached library: {coord}/{name}')


def read_json(data):
    def unique(pairs):
        result = dict(pairs)
        require(len(result) == len(pairs), 'Duplicate JSON property')
        return result

    def non_json(token):
        raise ValueError(f'Non-JSON number: {token}')

    return json.loads(data.decode('utf-8'), object_pairs_hook=unique, parse_constant=non_json)


def fixtures():
    def uniform(low, high):
        return {'type': 'minecraft:uniform', 'min': low, 'max': high}

    def weighted(*rows):
        return {'type': 'minecraft:weighted_list', 'distribution': [{'weight': w, 'data': d} for w, d in rows]}

    def load(directory, extra):
        folder = HERE / 'packs' / directory
        parts = {path.relative_to(folder).as_posix(): path.read_bytes().replace(b'\r\n', b'\n')
                 for path in folder.rglob('*') if path.is_file()}
        require(set(parts) == {META} | extra, f'Wrong world-pack resource set: {directory}')
        require(read_json(parts[META])['pack']['pack_format'] == 3, f'Wrong pack metadata: {directory}')
        return parts

    baseline, opt = load('baseline', set()), load('opt-in', {SET, TRADE, LOOT})
    require(read_json(opt[SET]) == {'trades': 'r90_custom:emeralds_for_cookies', 'amount': 1}, 'Wrong trade-set replacement')
    require(read_json(opt[TRADE]) == {
        'wants': {'id': 'minecraft:emerald', 'count': 3}, 'additional_wants': {'id': 'minecraft:wheat'},
        'gives': {'id': 'minecraft:cookie', 'count': 8}, 'max_uses': 6, 'xp': 4,
        'reputation_discount': weighted((2, 0.25), (0, uniform(1, 2)), (3, uniform(0.5, 1.5)), (1, 4)),
    }, 'Wrong weighted trade fixture')
    require(read_json(opt[LOOT]) == {'type': 'minecraft:entity', 'pools': [{
        'rolls': {'type': 'minecraft:binomial', 'n': uniform(2, 3), 'p': weighted((0, 0), (1, uniform(1, 1)))},
        'entries': [{'type': 'minecraft:item', 'name': 'resourcefulbees:pollen',
                     'condition': {'type': 'resourcefulbees:bee_has_nectar'},
                     'modifier': {'type': 'resourcefulbees:random_pollen_recipe'}}],
    }]}, 'Wrong nectar-gated death fixture')
    return baseline, opt


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, data in sorted(entries.items()):
            info = ZipInfo(name)
            info.create_system = 0
            jar.writestr(info, data)
    with ZipFile(path) as jar:
        require(jar.namelist() == sorted(entries) and all(jar.read(name) == data for name, data in entries.items()),
                f'ZIP contents do not round-trip: {path.name}')


def matches(text, context, *markers):
    for marker in markers:
        require(marker in text, f'{context}: missing {marker}')


def method(text, signature):
    # javap separates methods with a blank line. Inspect a particular caller, not a constant-pool hit.
    return next((part for part in text.split('\n\n') if signature in part.partition('Code:')[0]), '')


def audit_inputs(r90, ffd):
    with ZipFile(ffd) as jar:
        require(any(m.get('modid') == 'farmers_future_delight' and m.get('version') == '1.7.1'
                    for m in read_json(jar.read('mcmod.info'))), 'Expected official FFD 1.7.1 mod metadata')
    with ZipFile(r90) as jar:
        root = 'resourcefulbees-port/trades/main/'
        require(not any(name.endswith('/loot_table/entities/coal_bee.json')
                        or name.endswith('/loot_tables/entities/coal_bee.json') for name in jar.namelist()),
                'R90 was expected to ship no coal-bee table')
        base = read_json(jar.read(root + 'trade_set/beekeeper/level_1.json'))
        require(base['trades'] == '#resourcefulbees:beekeeper/level_1' and base['amount'] == 2, 'Wrong R90 stock set')
        trade_tag = read_json(jar.read(root + 'tags/villager_trade/beekeeper/level_1.json'))
        require(set(trade_tag['values']) == {'resourcefulbees:beekeeper/1/wax', 'resourcefulbees:beekeeper/1/bee_jar'},
                'Wrong R90 stock trade tag')
        for name, low, high, uses in (('wax', 1, 2, 12), ('bee_jar', 2, 4, 8)):
            offer = read_json(jar.read(root + f'villager_trade/beekeeper/1/{name}.json'))
            require(offer['wants'] == {'id': 'resourcefulbees:gold_rose_bush',
                                     'count': {'type': 'minecraft:uniform', 'min': low, 'max': high}}
                    and 'additional_wants' not in offer and offer['gives'] == {'id': f'resourcefulbees:{name}'}
                    and offer['max_uses'] == uses and offer['xp'] == 3 and offer['reputation_discount'] == 0.05,
                    f'Wrong R90 stock offer: {name}')


def audit_bytecode(dump, forge, r90, ffd, observer, observer_classes):
    rb = 'com.teamresourceful.resourcefulbees.'
    mc = 'net.minecraft.'
    runtime = dump('r90-runtime', [r90], rb + 'data.BeeTraitRuntime')
    for entry in ('void start(', 'void reload('):
        matches(method(runtime, entry), entry, 'Method prepare:', 'Method apply:')
    matches(method(runtime, 'ServerSnapshot prepare('), 'R90 snapshot',
            'LegacyDataPacks.scanWithBeeLoot:', 'BeeDeathLoot.prepare:', 'BeekeeperProfession.prepareWorldOffers:')
    career = dump('r90-career', [r90], rb + 'trade.BeekeeperProfession$Career')
    matches(method(career, 'void addOffers('), 'R90 career entry', 'modernVillagerSystem', 'LegacyTradeOffers.select:')
    offers = dump('r90-offers', [r90], rb + 'trade.LegacyTradeOffers')
    matches(offers, 'R90 offer binding', 'rollDiscount:', 'String priceMultiplier', 'FFDModernMerchantRecipe."<init>":')
    bee = dump('r90-bee', [r90], rb + 'entity.EntityResourcefulBee')
    matches(method(bee, 'void func_70628_a('), 'R90 bee death fallback', 'serverBeeDeathLoot:', 'BeeDeathLoot.dropPollen:')
    loot = dump('r90-loot', [r90], rb + 'loot.BeeDeathLoot')
    matches(method(loot, 'void dropPollen('), 'R90 death pool', 'BeeDeathLoot$Rolls.access$', 'BooleanSupplier.getAsBoolean:', 'ItemPollen.random:')

    modern = dump('ffd-offer', [ffd], 'xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe')
    matches(method(modern, 'NBTTagCompound func_77395_g('), 'FFD real NBT serializer', 'String priceMultiplier',
            'String demand', 'String experience', 'String farmers_future_delight:offer')
    ffd_types = 'xy177.farmersfuturedelight.common.'
    ffd_runtime = dump('ffd-runtime', [ffd], ffd_types + 'registry.FFDMerchantMenus', ffd_types + 'entity.EntityBee')
    matches(ffd_runtime, 'FFD native merchant lookup', 'String field_75178_e', 'ObfuscationReflectionHelper.getPrivateValue:')
    matches(method(ffd_runtime, 'void func_70014_b('), 'FFD bee writer', 'String HasNectar', 'Method hasNectar:')
    require(not method(bee, 'ResourceLocation func_184647_J(')
            and not method(ffd_runtime, 'ResourceLocation func_184647_J('), 'Unexpected native bee loot-table override')
    villager = dump('forge-villager', [forge], mc + 'entity.passive.EntityVillager')
    writer = method(villager, 'void writeEntityToNBT(')
    matches(writer, 'passive villager ledger', 'String ProfessionName', 'String CareerLevel', 'String Offers', 'getRecipiesAsTags:')
    require('getRecipes:' not in writer, 'Villager serializer must not create offers')
    matches(method(villager, 'void populateBuyingList('), 'Forge career dispatch', 'VillagerRegistry$VillagerCareer.getTrades:')
    player = dump('forge-player', [forge], mc + 'entity.player.EntityPlayerMP')
    matches(method(player, 'void displayVillagerTradeGui('), 'native merchant Open', 'PlayerContainerEvent$Open', 'IMerchant.getRecipes:')
    container = dump('forge-container', [forge], mc + 'inventory.ContainerMerchant')
    matches(container, 'native window merchant field', 'IMerchant merchant;')
    result = dump('forge-merchant-result', [forge], mc + 'inventory.SlotMerchantResult')
    matches(method(result, 'ItemStack onTake('), 'native merchant result take', 'IMerchant.useRecipe:')
    living = dump('forge-living', [forge], mc + 'entity.EntityLiving')
    matches(method(living, 'void dropLoot('), 'native table vs fallback', 'deathLootTable:', 'getLootTable:', 'EntityLivingBase.dropLoot:')
    matches(method(living, 'ResourceLocation getLootTable('), 'default native table', 'aconst_null', 'areturn')
    base = dump('forge-living-base', [forge], mc + 'entity.EntityLivingBase')
    matches(method(base, 'void dropLoot('), 'native fallback dispatch', 'dropFewItems:')
    matches(method(base, 'void onDeath('), 'native dispatch/shipping of drops',
            'ForgeHooks.onLivingDeath:', 'ForgeHooks.onLivingDrops:', 'World.spawnEntity:', 'String doMobLoot')
    commands = dump('forge-commands', [forge], mc + 'command.CommandHandler', mc + 'command.CommandReload')
    matches(method(commands, 'int executeCommand('), 'native /reload dispatch', 'CommandEvent', 'EventBus.post:')

    srg = dump('observer-srg', [observer], *observer_classes)
    matches(srg, 'observer SRG', 'Entity.func_189511_e:', 'EntityList.func_191301_a:',
            'WorldServer.func_175733_a:', 'IntegratedServer.func_71344_c:', 'IntegratedServer.func_71214_G:',
            'ContainerMerchant.func_75174_d:', 'field_75178_e', 'DamageSource.func_76346_g:',
            'LivingDeathEvent', 'LivingDropsEvent', 'PlayerContainerEvent$Open', 'CommandEvent')
    calls = re.findall(r'// (?:Interface)?Method ([^:\n]+):', srg)
    blocked = ('func_70934_b', 'func_70933_a', 'func_71556_a', 'func_184996_a', 'func_70097_a', 'func_72838_d')
    require(not any(call.rsplit('.', 1)[-1] in blocked for call in calls), 'Unexpected active call in the observer')
    require('com/teamresourceful/' not in srg and 'xy177/' not in srg, 'Observer must not link RB/FFD implementation types')


def build(args):
    require(re.fullmatch(r'r90-custom-data-[a-z0-9][a-z0-9-]{0,31}', args.label), 'Use a fresh r90-custom-data-* label')
    tmp_root = WORK / 'tmp'
    require(tmp_root.resolve(strict=True) == tmp_root, 'Expected the existing validation tmp root, not a link')
    out = tmp_root / args.label
    out.mkdir(exist_ok=False)
    temp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for path in (temp, home, classes):
        path.mkdir()
    private = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA', 'GRADLE_USER_HOME'), str(home))
    private |= {'HOMEDRIVE': home.drive, 'HOMEPATH': str(home)[len(home.drive):]}
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *private}
    env = {key: val for key, val in os.environ.items() if key.upper() not in discard} | private
    flags = ['-XX:-UsePerfData', f'-XX:ErrorFile={temp / "hs_err_pid%p.log"}', f'-Djava.io.tmpdir={temp}',
             f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    tools = args.java_home.resolve(strict=True) / 'bin'

    def run(tool, *options):
        vm_flags = flags if tool == 'java' else ['-J' + flag for flag in flags]
        result = subprocess.run([str(tools / (tool + '.exe')), *vm_flags, *map(str, options)],
                                env=env, cwd=out, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, timeout=120)
        text = result.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
        if result.returncode:
            raise ValueError(f'{tool} failed ({result.returncode}):\n{text}')
        return text

    def cp(paths):
        return os.pathsep.join(map(str, paths))

    def save(name, text):
        (out / name).write_bytes(text.encode('utf-8'))

    def dump(label, paths, *names):
        text = run('javap', '-classpath', cp(paths), '-c', '-p', *names)
        save(label + '.javap.txt', text)
        return text

    java_version = run('java', '-version')
    matches(java_version, 'fixed JDK', '"1.8.0_202"', '64-Bit')
    matches(run('javac', '-version'), 'fixed compiler', 'javac 1.8.0_202')
    save('java-version.txt', java_version)
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    mapped_path = cache / 'forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / MAPPED / f'forge-{MAPPED}.jar'
    paths = {'r90': R90, 'ffd': FFD, 'mapping': MAPPING, 'mapped_forge': mapped_path}
    inputs = {k: pinned(p, INPUT_SHA[k]) for k, p in paths.items()}
    special, *libs = [cached_jar(cache, *entry) for entry in LIBS]
    save('inputs.sha256', ''.join(f'{digest(p)}  {p}\n' for p in (*inputs.values(), special, *libs)))
    audit_inputs(inputs['r90'], inputs['ffd'])
    packs = fixtures()
    forge_cp = [inputs['mapped_forge'], *libs]
    source = HERE / 'java' / (OBSERVER + '.java')
    save('javac.log', run('javac', '-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
                          '-sourcepath', classes, '-classpath', cp(forge_cp), '-d', classes, source))
    mcp, raw, observer = (out / name for name in ('observer-mcp.jar', 'observer-raw-srg.jar', 'r90-custom-data-observer-srg.jar'))
    compiled = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}
    archive(mcp, compiled)
    save('remap.log', run('java', '-cp', cp([special, *forge_cp]), 'net.md_5.specialsource.SpecialSource',
                         '--live', '-i', mcp, '-o', raw, '-m', inputs['mapping']))
    with ZipFile(raw) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    require(set(compiled) == set(entries) and OBSERVER + '.class' in entries and all(
        re.fullmatch(re.escape(OBSERVER) + r'(?:\$[\w$]+)?\.class', name) and data.startswith(bytes.fromhex('cafebabe00000034'))
        for name, data in entries.items()), 'Expected only private Java 8 observer classes')
    archive(observer, entries | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    audit_bytecode(dump, inputs['mapped_forge'], inputs['r90'], inputs['ffd'], observer,
                   [name[:-6].replace('/', '.') for name in sorted(entries)])
    artifacts = [observer]
    for name, entries in zip(('r90-custom-data-baseline.zip', 'r90-custom-data-opt-in.zip'), packs):
        artifacts.append(out / name)
        archive(artifacts[-1], entries)
    hashes = ''.join(f'{digest(p)}  {p.name}\n' for p in artifacts)
    save('artifacts.sha256', hashes)
    print(f'OFFLINE_ONLY_OK {out}\n{hashes}NO_WORLD_LAUNCHED; LIVE_WITNESSES_NOT_OBSERVED', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--label', required=True)
    parser.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle', help='Read-only local cache location')
    try:
        build(parser.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
