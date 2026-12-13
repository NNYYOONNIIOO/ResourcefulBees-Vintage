"""Observe pinned stock JEI breeding (R58) or honey mutation (R65) tooltips in the canonical slot."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
BRIDGE = runpy.run_path(str(HERE.parent / 'jeiWorldSmoke/run-client-release.py'))
STOCK, SLOT = (BRIDGE[name] for name in ('STOCK', 'SLOT'))
FORGE_SHA, JEI_SHA = (BRIDGE[name] for name in ('FORGE_SHA', 'JEI_SHA'))
VALIDATION = HERE.parents[3] / 'work/forge-validation'
sha = STOCK['sha']
PORT_SHA = '50ff5309594da090b111e03bf8a4e96de9d63b453ee8095f7a5d7f995a6b46d7'
FLAG = 'resourcefulbees.smoke.jeiBreedingTooltipV1'
PROTOCOL = 'rb-jei-breeding-tooltip-v1'
PROBE = 'local/rb112/jeibreeding/BreedingTooltipProbe'
FIXTURE = HERE / 'fixture.json'
WORLD = 'RBJeiBreedingTooltip'
OUTPUT = 'jei-breeding-tooltips'
FLUID_WORLD = 'RBJeiHoneyMutationTooltip'
FLUID_OUTPUT = 'jei-honey-mutation-tooltips'
FLUID_FLAG = 'resourcefulbees.smoke.jeiHoneyMutationTooltipV1'
FLUID_PROTOCOL = 'rb-jei-honey-mutation-tooltip-v1'
FLUID_CATEGORY = 'resourcefulbees:mutation'
FLUID_PORT_SHA = 'ee10577ecd16251999e6a921e1a6b1abff78008bf8c47fb303d33e671ed3299d'
RAINBOW, HONEY = 'resourcefulbees_rainbow_honey', 'resourcefulbees_honey'
DISPLAY = (1024, 768)
CATEGORY = 'resourcefulbees:breeding'
FOCUS = 'minecraft:dragon_breath'
JAR = 'resourcefulbees:bee_jar'
# Case -> group, slot index, direction, ingredient ID, count, JarBee.EntityType, local rect.
CASES = {
    'zero-feed': ('item', 1, True, JAR, 1, '', (0, 28, 18)),
    'captured-feed': ('item', 3, True, JAR, 3, 'resourcefulbees:coal_bee', (0, 100, 18)),
    'optional': ('item', 4, True, JAR, 1, '', (63, 55, 18)),
    'child-item': ('item', 5, False, FOCUS, 1, '', (123, 55, 18)),
    'child-entity': ('entity', 2, False, 'resourcefulbees:diamond_bee', 0, '', (124, 33, 16)),
}
# Reviewed literals, independent of both the bundled .lang table and Minecraft's live I18n.
HINTS = {
    'zh_cn': (
        ('此处可用空蜂罐或装有蜜蜂的蜂罐。', '需要匹配的物品，但不消耗。'),
        ('仅供预览：需要已捕获的蜜蜂。', '成功后消耗 3 个。', '成功后返还 3 × 玻璃瓶。'),
        ('此处可用空蜂罐；使用装有蜜蜂的蜂罐也会将其消耗。', '成功后消耗 1 个。'),
        ('选择权重：5 / 8（62.5%）', '选中后的设定成功率：12.5%'),
    ),
    'en_us': (
        ('An empty or filled jar works here.', 'Requires a matching item; none consumed.'),
        ('Preview only: requires a captured bee.', 'Consumes 3 on success.', 'Returns 3 × Glass Bottle on success.'),
        ('An empty jar works here; using a filled jar also consumes it.', 'Consumes 1 on success.'),
        ('Selection weight: 5 / 8 (62.5%)', 'Configured success chance after selection: 12.5%'),
    ),
}
FLUID_CASES = {
    'rainbow-source-input': ('fluid', 1, True, RAINBOW, 1000, '', (16, 53, 16)),
    'rainbow-flowing-output': ('fluid', 2, False, RAINBOW, 1000, '', (90, 48, 16)),
    'honey-flowing-input': ('fluid', 1, True, HONEY, 1000, '', (16, 53, 16)),
    'honey-source-output': ('fluid', 2, False, HONEY, 1000, '', (90, 48, 16)),
}
FLUID_HINTS = {
    'zh_cn': (('仅匹配流体源方块。',), ('放置一个流动的流体方块。',),
              ('仅匹配流动的流体。',), ('放置一个流体源方块。',)),
    'en_us': (('Fluid source block only.',), ('Places a flowing fluid block.',),
              ('Matches flowing fluid only.',), ('Places a fluid source block.',)),
}


def fluid_fixtures():
    def action(fluid, state):
        return {'type': 'fluid', 'fluid': f'resourcefulbees:{fluid}_fluid_{state}'}
    for name, fluid, incoming, outgoing in (('coal', 'rainbow_honey', 'source', 'flowing'),
                                            ('beeper', 'honey', 'flowing', 'source')):
        rule = {'input': dict(action(fluid, incoming), chance=1), 'outputs': [action(fluid, outgoing)]}
        data = {'type': FLUID_CATEGORY, 'mutations': [rule]}
        yield f'data/resourcefulbees/recipe/mutations/{name}.json', (json.dumps(data, indent=2) + '\n').encode()


FORMATTING = re.compile(r'§[0-9a-fk-or]', re.IGNORECASE)
ROWS = tuple((locale, case) for locale in HINTS for case in CASES)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def ints(value, length):
    return isinstance(value, list) and len(value) == length and all(type(i) is int for i in value)


def bounded(rect, size):
    return (ints(rect, 4) and rect[0] >= 0 and rect[1] >= 0 and rect[2] > 0 and rect[3] > 0
            and rect[0] + rect[2] <= size[0] and rect[1] + rect[3] <= size[1])


def validate_observations(obs, fluid=False):
    protocol = FLUID_PROTOCOL if fluid else PROTOCOL
    cases, hints = (FLUID_CASES, FLUID_HINTS) if fluid else (CASES, HINTS)
    rows_expected = tuple((locale, case) for locale in hints for case in cases)
    all_hints = frozenset(line for locale in hints.values() for case in locale for line in case)
    require(isinstance(obs, dict) and obs.get('protocol') == protocol and obs.get('display') == list(DISPLAY)
            and type(obs.get('gui_scale')) is int and obs['gui_scale'] == 1, 'Wrong evidence protocol/display')
    rows = obs.get('samples')
    require(isinstance(rows, list) and len(rows) == len(rows_expected),
            f"Expected {'eight' if fluid else 'ten'} real hover observations")
    screenshots = []
    for index, (row, (locale, case)) in enumerate(zip(rows, rows_expected)):
        label = f'{locale}/{case}'
        group, slot, input_slot, ingredient, count, species, (dx, dy, side) = cases[case]
        category, focus = (FLUID_CATEGORY, ingredient) if fluid else (CATEGORY, FOCUS)
        require(isinstance(row, dict) and (row.get('locale'), row.get('case'), row.get('category'), row.get('focus'))
                == (locale, case, category, focus), f'Wrong locale, order, category or recipe focus: {label}')
        require(row.get('group') == group and type(row.get('slot')) is int and row['slot'] == slot
                and row.get('input') is input_slot and row.get('ingredient') == ingredient
                and type(row.get('count')) is int and row['count'] == count and row.get('captured_species') == species
                and row.get('tooltip_stack') == (ingredient if group == 'item' else ''), f'Wrong native slot or tooltip hit: {label}')
        origin, cell, hover, tip = (row.get(key) for key in ('layout_origin', 'slot_rect', 'hover', 'tooltip_rect'))
        require(ints(origin, 2) and bounded(cell, DISPLAY) and cell == [origin[0] + dx, origin[1] + dy, side, side]
                and ints(hover, 2) and hover == [cell[0] + side // 2, cell[1] + side // 2]
                and bounded(tip, DISPLAY), f'Wrong slot center or clipped tooltip bounds: {label}')
        raw = row.get('lines')
        require(isinstance(raw, list) and raw and all(isinstance(line, str) for line in raw), f'No painted text: {label}')
        text = tuple(FORMATTING.sub('', line) for line in raw)
        expected = hints[locale][min(index % len(cases), len(hints[locale]) - 1)]
        require(all('gui.resourcefulbees.jei.' not in line and '%s' not in line and '%%' not in line for line in text)
                and tuple(line for line in text if line in all_hints) == expected
                and any(text[i:i+len(expected)] == expected for i in range(1, len(text))),
                f'Wrong painted hints: {label}; expected {expected!r}, got {text!r}')
        image = f'{locale}-{case}.png'
        require(row.get('screenshot') == image, f'Screenshot belongs to another hover: {label}')
        screenshots.append(image)
    return screenshots


def verify_probe(probe, fluid=False):
    with ZipFile(probe) as jar:
        names = jar.namelist()
        require(len(names) == len(set(names)) and jar.testzip() is None
                and all(name == 'META-INF/MANIFEST.MF' or re.fullmatch(re.escape(PROBE) + r'(?:\$[A-Za-z0-9_]+)?\.class', name)
                        for name in names), 'Expected only independent probe classes and manifest')
        main = jar.read(PROBE + '.class')
        observer = jar.read(PROBE + '$Observer.class')
        require(all(x in main for x in (FLAG.encode(), PROTOCOL.encode(), b'func_71410_x', b'func_71371_a', b'func_186719_a',
                                        b'func_135045_a', b'func_77989_b', b'RenderTooltipEvent$PostText'))
                and b'Lmezz/jei/api/JEIPlugin;' in observer and b'onRuntimeAvailable' in observer,
                'Expected the reobfuscated tooltip observer; rebuild before reserving a slot')
        if fluid:
            require(FLUID_FLAG.encode() in main and FLUID_PROTOCOL.encode() in main and b'FluidStack' in main,
                    'The observer must contain the SRG fluid mode')


def isolation(tmp, home):
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    isolated.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}}
    return env | isolated, ['-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}']


def check_inputs(args):
    require(os.name == 'nt', 'Requires the native Win32 private desktop; no visible fallback')
    require(args.scratch.resolve(strict=True) == (VALIDATION / 'run').resolve(strict=True), 'Use the canonical shared --scratch')
    java, cache, installer, ffd, jei, port, probe = (p.resolve(strict=True) for p in
        (args.java, args.gradle_home, args.installer, args.ffd_jar, args.jei_jar, args.port_jar, args.probe_jar))
    helper = (HERE.parent / 'smoke/tools/win_private_desktop.py').resolve(strict=True)
    hashes = {}
    require(re.fullmatch(r'[0-9a-f]{64}', args.expected_probe_sha256), 'Expected the explicit SRG artifact SHA-256')
    for path, want in ((installer, FORGE_SHA), (ffd, STOCK['FFD_SHA256']), (jei, JEI_SHA),
                       (port, FLUID_PORT_SHA if args.fluid_mutation else PORT_SHA), (probe, args.expected_probe_sha256)):
        digest = sha(path, 'sha256')
        require(digest == want, f'SHA-256 mismatch for {path}: {digest}')
        hashes[str(path)] = digest
    BRIDGE['validate_port'](port)
    verify_probe(probe, args.fluid_mutation)
    return (java, cache, installer, ffd, jei, port, probe, helper), hashes


def launch(root, inputs, proof, fluid=False):
    java, cache, installer, ffd, jei, port, probe, helper = inputs
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    env, opts = isolation(tmp, home)
    version = subprocess.run([str(java), *opts, '-version'], capture_output=True, cwd=root, env=env, timeout=20,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    proof['java_version'] = version.stderr.decode('utf-8', errors='replace')
    require(version.returncode == 0 and b'version "1.8.0_202"' in version.stderr, 'Use Java 8u202')
    for name, source in (('resourcefulbees-port.jar', port), (STOCK['FFD_FILE'], ffd),
                         ('jei_1.12.2-4.16.1.1013.jar', jei), ('rb-jei-breeding-tooltip-probe.jar', probe)):
        staged = STOCK['stage'](source, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        require(sha(staged, 'sha256') == proof['input_sha256'][str(source)], f'Staged JAR SHA mismatch: {name}')
    world, flag = (FLUID_WORLD, FLUID_FLAG) if fluid else (WORLD, FLAG)
    pack = profile / 'saves' / world / 'datapacks' / ('r65-honey-mutation-tooltip' if fluid else 'r58-tooltip')
    if fluid:
        proof['recipe_sha256'] = {}
        for name, data in fluid_fixtures():
            recipe = pack / name
            recipe.parent.mkdir(parents=True, exist_ok=True)
            recipe.write_bytes(data)
            proof['recipe_sha256'][name] = sha(recipe, 'sha256')
    else:
        recipe = pack / 'data/rbjeibreeding/recipe/tooltip.json'
        recipe.parent.mkdir(parents=True)
        shutil.copyfile(FIXTURE, recipe)
        proof['recipe_sha256'] = sha(recipe, 'sha256')
    STOCK['write_json'](pack / 'pack.mcmeta', {'pack': {'description': 'Stock tooltip smoke', 'min_format': 101, 'max_format': 101}})
    (profile / 'options.txt').write_text('lang:zh_cn\nguiScale:1\nfullscreen:false\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    args = ['-Xmx2G', *opts, f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info',
            f'-D{flag}=true', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBJeiBreedingQA',
            '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index,
            '--width', str(DISPLAY[0]), '--height', str(DISPLAY[1]), '--uuid', '4ac22b95d1f041f2bcacccb5d5738b33',
            '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
            '--versionType', 'Forge']
    spec, log, desktop = (root / n for n in ('spec.json', 'client.log', 'desktop.txt'))
    STOCK['write_json'](spec, {'executable': str(java), 'cwd': str(profile), 'args': args, 'environment': {
        'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                             '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9',
    }})
    with desktop.open('xb') as stdout:
        proof['launch_attempted'] = True
        proof['jvm_exit'] = subprocess.run([sys.executable, '-B', str(helper), str(spec), str(log)], stdin=subprocess.DEVNULL,
                                           stdout=stdout, stderr=subprocess.STDOUT, env=env, cwd=root, timeout=460,
                                           creationflags=subprocess.CREATE_NO_WINDOW).returncode


def collect(root, evidence, proof, fluid=False):
    profile = root / 'client'
    source = profile / (FLUID_OUTPUT if fluid else OUTPUT)
    raw = source / 'observations.json'
    verdict = profile / (source.name.removesuffix('s') + '-result.txt')
    # Preserve original diagnostics, images and observations on a confirmed-exited child, even if a check fails.
    candidates = [root / 'client.log', root / 'desktop.txt', verdict, raw, *sorted(source.glob('*.png'))]
    for path in candidates:
        if path.is_file():
            destination = evidence / path.name
            require(not destination.exists(), f'Evidence already exists: {destination}')
            with path.open('rb') as read, destination.open('xb') as write:
                shutil.copyfileobj(read, write)
            proof['evidence_sha256'][path.name] = sha(destination, 'sha256')
            require(proof['evidence_sha256'][path.name] == sha(path, 'sha256'), f'Evidence changed: {path.name}')
    proof['verdict'] = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else None
    require(proof['jvm_exit'] == 0 and proof['verdict'] == 'CAPTURED' and not any((profile / 'crash-reports').glob('*.txt')),
            f"JVM exit {proof['jvm_exit']}; in-game verdict: {proof['verdict']}")
    proof['observations'] = json.loads(raw.read_text(encoding='utf-8'))
    images = validate_observations(proof['observations'], fluid)
    require({p.name for p in source.glob('*.png')} == set(images), 'Missing or extra framebuffer screenshots')
    for image in images:
        BRIDGE['check_remaining_png'](source / image, DISPLAY)
    proof['status'] = 'PASS'


def run(args):
    inputs, hashes = check_inputs(args)
    fluid = args.fluid_mutation
    protocol = FLUID_PROTOCOL if fluid else PROTOCOL
    if args.check_only:
        fixture = {name: hashlib.sha256(data).hexdigest() for name, data in fluid_fixtures()} if fluid else sha(FIXTURE, 'sha256')
        print(json.dumps({'status': 'CHECKED', 'protocol': protocol, 'input_sha256': hashes,
                          'fixture_sha256': fixture}, indent=2))
        return 0
    require(re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', args.receipt_name or ''),
            'Use a new --receipt-name NAME.json')
    scratch = args.scratch.resolve(strict=True)
    directory = SLOT['receipt_directory'](scratch, None)
    receipt = directory / args.receipt_name
    evidence = receipt.with_name(receipt.stem + '-evidence')

    def fresh():
        require(not any(p.exists() or p.is_symlink() for p in (receipt, evidence)), f'Evidence already exists: {receipt}')

    fresh()
    directory.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'protocol': protocol, 'status': 'FAIL', 'input_sha256': hashes, 'evidence_directory': str(evidence),
             'forge': STOCK['FORGE'], 'ffd_file': STOCK['FFD_FILE_ID'], 'jei': '4.16.1.1013', 'runtime': str(root),
             'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None, 'evidence_sha256': {}}
    published = False
    try:
        fresh()
        evidence.mkdir()
        try:
            launch(root, inputs, proof, fluid)
        except (AssertionError, BadZipFile, OSError, KeyError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['desktop_witness'] = SLOT['log_tail'](root / 'desktop.txt')
        code = proof['jvm_exit']
        proof['child_exit_confirmed'] = (code not in (None, 259)
            and f'Private child exit: {code}' in (proof['desktop_witness'] or '').splitlines())
        if proof['child_exit_confirmed']:
            try:
                collect(root, evidence, proof, fluid)
            except (OSError, ValueError) as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        proof['runtime_cleanup'] = 'discard_after_publication' if not proof['launch_attempted'] or proof['child_exit_confirmed'] else 'retain'
        if proof['status'] != 'PASS':
            proof.setdefault('error', 'Private child exit was not confirmed')
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        draft = root / 'receipt.json'
        with draft.open('x', encoding='utf-8', newline='\n') as stream:
            json.dump(proof, stream, ensure_ascii=False, indent=2)
            stream.write('\n')
            stream.flush()
            os.fsync(stream.fileno())
        receipt.hardlink_to(draft)
        published = True
    finally:
        if not proof['launch_attempted'] or (proof['child_exit_confirmed'] and published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept the slot for unconfirmed exit or unfinished evidence publication: {root}', file=sys.stderr)
    print(f"{proof['status']}: {receipt}")
    return 0 if proof['status'] == 'PASS' else 1


def verify_fluid(receipt):
    proof = json.loads(receipt.read_text(encoding='utf-8'))
    require(proof.get('status') == 'PASS' and proof.get('protocol') == FLUID_PROTOCOL
            and proof.get('child_exit_confirmed') is True and proof.get('jvm_exit') == 0
            and proof.get('forge') == STOCK['FORGE'] and proof.get('ffd_file') == STOCK['FFD_FILE_ID']
            and 'Private child exit: 0' in proof['desktop_witness'].splitlines(), 'Not a completed R65 stock client run')
    digests = proof['input_sha256']
    require(len(digests) == 5 and {FLUID_PORT_SHA, FORGE_SHA, STOCK['FFD_SHA256'], JEI_SHA} <= set(digests.values())
            and all(sha(Path(path), 'sha256') == digest for path, digest in digests.items()), 'Input archives changed')
    evidence = receipt.with_name(receipt.stem + '-evidence')
    require(evidence.resolve() == Path(proof['evidence_directory']).resolve(), 'Wrong evidence path')
    raw = json.loads((evidence / 'observations.json').read_text(encoding='utf-8'))
    require(raw == proof['observations'], 'Raw observations no longer match the receipt')
    frames = validate_observations(raw, fluid=True)
    names = {'client.log', 'desktop.txt', 'observations.json', 'jei-honey-mutation-tooltip-result.txt', *frames}
    require(set(proof['evidence_sha256']) == names and {p.name for p in evidence.iterdir()} == names
            and all(sha(evidence / name, 'sha256') == proof['evidence_sha256'][name] for name in names), 'Evidence bytes changed')
    require(proof['recipe_sha256'] == {name: hashlib.sha256(data).hexdigest() for name, data in fluid_fixtures()}, 'Fixture changed')
    require((evidence / 'jei-honey-mutation-tooltip-result.txt').read_text(encoding='utf-8').strip() == 'CAPTURED'
            and 'Private child exit: 0' in (evidence / 'desktop.txt').read_text(encoding='utf-8').splitlines(),
            'Raw client/launcher verdict does not match the receipt')
    log = (evidence / 'client.log').read_text(encoding='utf-8', errors='replace')
    joined = next((line for line in log.splitlines() if 'Client attempting to join with' in line), '')
    require(all(token in joined for token in ('forge@14.23.5.2859', 'farmers_future_delight@1.7.1',
                                               'jei@4.16.1.1013', 'rbjeibreedingtooltipprobe@1', 'resourcefulbees@'))
            and 'Starting integrated minecraft server version 1.12.2' in log
            and FLUID_WORLD in log and 'Stopping server' in log, 'No corresponding stock Forge login and shutdown in client log')
    for frame in frames:
        BRIDGE['check_remaining_png'](evidence / frame, DISPLAY)
    print(f'PASS_REPLAY: {len(frames)} fluid hover frames: {receipt}')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    if len(sys.argv) == 3 and sys.argv[1] == 'verify-fluid':
        try:
            verify_fluid(Path(sys.argv[2]).resolve(strict=True))
            return 0
        except (KeyError, OSError, ValueError) as error:
            cli.exit(1, f'{type(error).__name__}: {error}\n')
    for name in ('java', 'gradle-home', 'installer', 'ffd-jar', 'jei-jar', 'port-jar', 'probe-jar', 'scratch'):
        cli.add_argument('--' + name, required=True, type=Path)
    cli.add_argument('--expected-probe-sha256', required=True)
    cli.add_argument('--receipt-name')
    cli.add_argument('--fluid-mutation', action='store_true', help='R65 honey mutation source/flow only; do not run R58 breeding')
    cli.add_argument('--check-only', action='store_true', help='validate inputs without reserving a slot or invoking Java')
    try:
        return run(cli.parse_args())
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
