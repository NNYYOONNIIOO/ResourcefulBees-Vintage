"""Check, serially run, or cold-replay just the four R60 JEI Flowers pages."""
import argparse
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
VALIDATION = HERE.parents[3] / 'work/forge-validation'
R58 = runpy.run_path(str(HERE.parent / 'jeiBreedingTooltipSmoke/run-release.py'))
STOCK, SLOT, BRIDGE, sha, isolation, require, ints, bounded, FORMATTING = (R58[name] for name in (
    'STOCK', 'SLOT', 'BRIDGE', 'sha', 'isolation', 'require', 'ints', 'bounded', 'FORMATTING'))
PORT_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
PINS = {'forge': R58['FORGE_SHA'], 'ffd': STOCK['FFD_SHA256'], 'jei': R58['JEI_SHA'], 'port': PORT_SHA}
STOCK_ZH_SHA1 = '3622414e677312c3ccd9c02cefd8e9d1d973a991'
FLAG = 'resourcefulbees.smoke.jeiFlowerTooltipV1'
PROTOCOL = 'rb-jei-flower-tooltip-v1'
PROBE = 'local/rb112/jeiflower/FlowerTooltipProbe'
PROBE_JAR = 'rb-jei-flower-tooltip-probe.jar'
VERDICT = 'jei-flower-tooltip-result.txt'
FILES = ('observations.json', VERDICT, 'desktop.txt', 'client.log')
DISPLAY = (1024, 768)
CATEGORY = 'resourcefulbees:bee_pollination_flowers'
TITLE = '授粉蜂花'
BEE_RECT, FLOWER_RECT = (41, 10, 16, 16), (40, 54, 18, 18)
MYCELIUM, PODZOL, QUARTZ = 'minecraft:mycelium@0', 'minecraft:dirt@2', 'minecraft:quartz_block@0'
CRIMSON, WARPED = 'farmers_future_delight:crimson_nylium@0', 'farmers_future_delight:warped_nylium@0'
NAMES = {MYCELIUM: '菌丝', PODZOL: '灰化土', CRIMSON: '绯红菌岩', WARPED: '诡异菌岩', QUARTZ: '石英块'}
MUSHROOM = (CRIMSON, WARPED, PODZOL, MYCELIUM)
PAGES = {
    'resourcefulbees:red_mushroom_bee': (MUSHROOM, (MYCELIUM, PODZOL)),
    'resourcefulbees:crimson_fungus_bee': (MUSHROOM, (CRIMSON,)),
    'resourcefulbees:warped_fungus_bee': (MUSHROOM, (WARPED,)),
    'resourcefulbees:nether_quartz_bee': ((QUARTZ,), (QUARTZ,)),
}
HOVERS = tuple((bee, item) for bee, (_, items) in PAGES.items() for item in items)
ERRORS = (AssertionError, BadZipFile, KeyError, OSError, ValueError, subprocess.SubprocessError)


def validate_observations(obs):
    require(isinstance(obs, dict) and obs.get('protocol') == PROTOCOL and obs.get('locale') == 'zh_cn'
            and obs.get('client_snapshot') is True and ints(obs.get('display'), 2) and obs['display'] == list(DISPLAY)
            and type(obs.get('gui_scale')) is int and obs['gui_scale'] == 1, 'Wrong locale, snapshot, display, or protocol')
    pages, hovers = obs.get('pages'), obs.get('hovers')
    require(isinstance(pages, list) and len(pages) == len(PAGES), 'Expected four ordered live layouts')
    require(isinstance(hovers, list) and len(hovers) == len(HOVERS), 'Expected five ordered real hovers')
    centers = {}
    for row, (bee, (members, _)) in zip(pages, PAGES.items()):
        require(isinstance(row, dict) and (row.get('category'), row.get('focus_mode'), row.get('focus'))
                == (CATEGORY, 'INPUT', bee), f'Wrong page order, category or focus: {bee}')
        require(row.get('title') == TITLE, f'Wrong rendered title for {bee}: {row.get("title")!r}')
        origin = row.get('origin')
        require(ints(origin, 2), f'No real layout origin for {bee}')
        for key, rect, ingredients in (('bee_slot', BEE_RECT, (bee,)), ('flower_slot', FLOWER_RECT, members)):
            slot = row.get(key)
            require(isinstance(slot, dict) and type(slot.get('index')) is int and slot['index'] == 0
                    and slot.get('input') is True and ints(slot.get('rect'), 4) and slot['rect'] == list(rect),
                    f'Wrong native {key} index, direction, or bounds for {bee}')
            require(slot.get('ingredients') == list(ingredients),
                    f'Wrong {key} ID/meta for {bee}: expected {list(ingredients)}; got {slot.get("ingredients")!r}')
            require(bounded([origin[0] + rect[0], origin[1] + rect[1], *rect[2:]], DISPLAY), f'Clipped {key}: {bee}')
        centers[bee] = [origin[0] + FLOWER_RECT[0] + FLOWER_RECT[2] // 2,
                        origin[1] + FLOWER_RECT[1] + FLOWER_RECT[3] // 2]
    for row, (bee, item) in zip(hovers, HOVERS):
        require(isinstance(row, dict) and row.get('focus') == bee
                and all(row.get(k) == item for k in ('displayed', 'hit', 'tooltip_stack')),
                f'Wrong hover order or same-frame display/hit/PostText ID/meta: {bee} / {item}')
        require(ints(row.get('hover'), 2) and row['hover'] == centers[bee] and bounded(row.get('tooltip_rect'), DISPLAY)
                and type(row.get('post_text_events')) is int and row['post_text_events'] == 1, f'Wrong real hover geometry/event: {bee} / {item}')
        lines = row.get('lines')
        require(isinstance(lines, list) and lines and all(isinstance(line, str) for line in lines), f'No painted text: {bee} / {item}')
        text = FORMATTING.sub('', lines[0])
        require(text == NAMES[item], f'Wrong zh_cn first line for {bee} / {item}: expected {NAMES[item]!r}; got {text!r}')
    return {'pages': len(pages), 'slot_associations': sum(len(row['flower_slot']['ingredients']) for row in pages),
            'hovers': [{'bee': bee, 'stack': item, 'first_line': NAMES[item]} for bee, item in HOVERS]}


def verify_probe(path):
    with ZipFile(path) as jar:
        names = jar.namelist()
        require(len(names) == len(set(names)) and jar.testzip() is None and all(
            n == 'META-INF/MANIFEST.MF' or re.fullmatch(re.escape(PROBE) + r'(?:\$[A-Za-z0-9_]+)?\.class', n) for n in names),
            'Expected only this independent probe, not production or an older observer')
        main, observer = (jar.read(PROBE + n) for n in ('.class', '$Observer.class'))
        require(all(jar.read(n)[:8] == bytes.fromhex('cafebabe00000034') for n in names if n.endswith('.class')),
                'Probe expects Java 8 class version')
        require(all(s in main for s in (FLAG.encode(), PROTOCOL.encode(), b'func_71410_x', b'func_71371_a', b'func_135034_a',
                    b'func_77960_j', b'func_77989_b', b'RenderTooltipEvent$PostText'))
                and all(s not in main for s in (b'\x00\x0bgetMetadata', b'\x00\x0cgetMinecraft', b'\x00\x10displayGuiScreen'))
                and b'Lmezz/jei/api/JEIPlugin;' in observer, 'Expected the Java 8 SRG Flowers observer')


def check_static_languages(port, ffd, cache):
    def lang(raw):
        return dict(line.split('=', 1) for line in raw.decode('utf-8').splitlines() if '=' in line and not line.startswith('#'))

    with ZipFile(port) as jar:
        rb = lang(jar.read('assets/resourcefulbees/lang/zh_cn.lang'))
        require(rb.get('gui.resourcefulbees.jei.category.bee_pollination_flowers') == TITLE
                and all(rb.get('entity.' + bee.replace(':', '.') + '.name') for bee in PAGES), 'R60 lacks Flowers locale assets')
    with ZipFile(ffd) as jar:
        info = json.loads(jar.read('mcmod.info'))
        require(any(x['modid'] == 'farmers_future_delight' and x['version'] == '1.7.1' for x in info), 'Wrong FFD version')
        ffd_lang = lang(jar.read('assets/farmers_future_delight/lang/zh_cn.lang'))
        for item, block in ((CRIMSON, 'crimson_nylium'), (WARPED, 'warped_nylium')):
            require(ffd_lang.get('tile.farmers_future_delight.' + block + '.name') == NAMES[item]
                    and f'assets/farmers_future_delight/models/item/{block}.json' in jar.namelist(), f'Wrong FFD locale or model: {item}')
    assets = cache / 'caches/forge_gradle/assets'
    mc = json.loads((assets.parent / 'minecraft_repo/versions/1.12.2/version.json').read_text(encoding='utf-8'))
    index = assets / 'indexes' / (mc['assetIndex']['id'] + '.json')
    require(sha(index, 'sha1') == mc['assetIndex']['sha1'], 'Wrong stock assets index')
    digest = json.loads(index.read_text(encoding='utf-8'))['objects']['minecraft/lang/zh_cn.lang']['hash']
    vanilla = assets / 'objects' / digest[:2] / digest
    require(digest == STOCK_ZH_SHA1 and sha(vanilla, 'sha1') == digest, 'Wrong stock zh_cn asset')
    zh = lang(vanilla.read_bytes())
    for key, item in (('tile.mycel.name', MYCELIUM), ('tile.dirt.podzol.name', PODZOL), ('tile.quartzBlock.default.name', QUARTZ)):
        require(zh.get(key) == NAMES[item], f'Unexpected vanilla zh_cn value: {key}')
    return digest


def pins(probe_sha):
    require(re.fullmatch(r'[0-9a-f]{64}', probe_sha), 'Supply the exact SRG probe SHA-256')
    return {**PINS, 'probe': probe_sha}


def check_inputs(args):
    require(os.name == 'nt', 'Only the canonical Win32 private desktop is supported')
    java, cache, installer, ffd, jei, port, probe = (p.resolve(strict=True) for p in (
        args.java, args.gradle_home, args.installer, args.ffd_jar, args.jei_jar, args.port_jar, args.probe_jar))
    hashes = pins(args.expected_probe_sha256)
    for role, path in zip(hashes, (installer, ffd, jei, port, probe)):
        digest = sha(path, 'sha256')
        require(digest == hashes[role], f'Wrong fixed {role} SHA-256: {path} ({digest})')
    BRIDGE['validate_port'](port)
    verify_probe(probe)
    zh_asset = check_static_languages(port, ffd, cache)
    helper = (HERE.parent / 'smoke/tools/win_private_desktop.py').resolve(strict=True)
    return (java, cache, installer, ffd, jei, port, probe, helper), hashes, zh_asset


def launch(root, inputs, proof):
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
    require(version.returncode == 0 and 'version "1.8.0_202"' in proof['java_version'], 'Use Java 8u202')
    for role, source, name in (('port', port, 'resourcefulbees-port.jar'), ('ffd', ffd, STOCK['FFD_FILE']),
                               ('jei', jei, 'jei_1.12.2-4.16.1.1013.jar'), ('probe', probe, PROBE_JAR)):
        staged = STOCK['stage'](source, mods, name, reuse_input=role == 'ffd')
        require(sha(staged, 'sha256') == proof['input_sha256'][role], f'Staged JAR changed: {name}')
    # No world datapack, config override, or other observer: only the four installed JARs.
    (profile / 'options.txt').write_text('lang:zh_cn\nguiScale:1\nfullscreen:false\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    args = ['-Xmx2G', *opts, f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
            f'-Dnet.java.games.input.librarypath={natives}', '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info',
            f'-D{FLAG}=true', '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', 'RBJeiFlowersQA',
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


def private_exit(desktop, code):
    if type(code) is not int or code == 259:
        return False
    lines = desktop.splitlines()
    match = re.fullmatch(r'Input desktop: (.+); private child desktop: [^\\]+\\(RBJeiSmoke-[0-9a-f]{32})', lines[0]) if lines else None
    return bool(match and match[1].lower() != match[2].lower() and len(lines) == 3
                and re.fullmatch(r'Private child PID: [1-9][0-9]*', lines[1]) and lines[2] == f'Private child exit: {code}')


def read_evidence(evidence, hashes, jvm_exit):
    require(isinstance(hashes, dict) and hashes.keys() == set(FILES) and {p.name for p in evidence.iterdir()} == set(FILES),
            'Incomplete or extra evidence files')
    for name in FILES:
        path = evidence / name
        require(path.is_file() and not path.is_symlink() and sha(path, 'sha256') == hashes[name], f'Evidence SHA-256 mismatch: {name}')
    require(type(jvm_exit) is int and jvm_exit == 0 and private_exit((evidence / 'desktop.txt').read_text(encoding='utf-8'), jvm_exit),
            'No confirmed successful private client JVM exit')
    require((evidence / VERDICT).read_bytes() == b'CAPTURED\n', 'Missing in-game completion witness')
    return validate_observations(json.loads((evidence / 'observations.json').read_text(encoding='utf-8')))


def replay(receipt, sha256):
    proof = json.loads(receipt.read_text(encoding='utf-8'))
    require(isinstance(proof, dict) and proof.get('status') == 'PASS' and proof.get('protocol') == PROTOCOL
            and proof.get('launch_attempted') is True and proof.get('child_exit_confirmed') is True
            and proof.get('verdict') == 'CAPTURED' and proof.get('runtime_cleanup') == 'discard_after_publication'
            and proof.get('stock_zh_asset_sha1') == STOCK_ZH_SHA1 and isinstance(proof.get('java_version'), str)
            and 'version "1.8.0_202"' in proof['java_version'] and 'error' not in proof,
            'Receipt is not a successful R60 stock run')
    require(proof.get('input_sha256') == pins(sha256), 'Wrong pinned inputs or probe revision')
    evidence = receipt.with_name(receipt.stem + '-evidence')
    summary = read_evidence(evidence, proof.get('evidence_sha256'), proof.get('jvm_exit'))
    require(proof.get('summary') == summary, 'Receipt summary disagrees with the original observations')
    return {'status': 'PASS', 'mode': 'cold-replay', 'receipt': str(receipt), **summary}


def run(args, inputs, hashes, zh_asset):
    scratch = args.scratch.resolve(strict=True)
    require(scratch == (VALIDATION / 'run').resolve(strict=True), 'Use the canonical shared --scratch')
    require(re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', args.receipt_name), 'Use a new --receipt-name NAME.json')
    directory = SLOT['receipt_directory'](scratch, None)
    receipt = directory / args.receipt_name
    evidence = receipt.with_name(receipt.stem + '-evidence')
    require(not any(p.exists() or p.is_symlink() for p in (receipt, evidence)), f'Evidence already exists: {receipt}')
    directory.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'protocol': PROTOCOL, 'status': 'FAIL', 'input_sha256': hashes, 'stock_zh_asset_sha1': zh_asset,
             'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None, 'verdict': None,
             'runtime': str(root), 'evidence_sha256': {}}
    published = False
    try:
        evidence.mkdir()  # Exclusive: never overwrite a prior receipt or its witnesses.
        try:
            launch(root, inputs, proof)
        except ERRORS + (KeyboardInterrupt,) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt') or ''
        proof['child_exit_confirmed'] = private_exit(desktop, proof['jvm_exit'])
        if proof['child_exit_confirmed']:
            try:
                profile = root / 'client'
                for name in FILES:
                    source = (root if name in ('desktop.txt', 'client.log') else profile) / name
                    if source.is_file():
                        dest = evidence / name
                        with source.open('rb') as read, dest.open('xb') as write:
                            shutil.copyfileobj(read, write)
                        digest = sha(dest, 'sha256')
                        require(sha(source, 'sha256') == digest, f'Evidence changed during collection: {name}')
                        proof['evidence_sha256'][name] = digest
                verdict = evidence / VERDICT
                proof['verdict'] = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else None
                require(proof['verdict'] == 'CAPTURED', f'In-game verdict: {proof["verdict"]}')
                require(not any((profile / 'crash-reports').glob('*.txt')), 'Client produced a crash report')
                require('error' not in proof, 'Private launcher failure')
                proof['summary'] = read_evidence(evidence, proof['evidence_sha256'], proof['jvm_exit'])
                proof['status'] = 'PASS'
            except ERRORS as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        proof['runtime_cleanup'] = 'discard_after_publication' if not proof['launch_attempted'] or proof['child_exit_confirmed'] else 'retain'
        if proof['status'] != 'PASS':
            proof.setdefault('error', 'Private client exit was not confirmed')
            proof['desktop_witness'] = desktop
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        draft = root / 'receipt.json'
        with draft.open('x', encoding='utf-8', newline='\n') as stream:
            stream.write(json.dumps(proof, ensure_ascii=False, indent=2) + '\n')
            stream.flush()
            os.fsync(stream.fileno())
        receipt.hardlink_to(draft)
        published = True
    finally:
        if not proof['launch_attempted'] or (proof['child_exit_confirmed'] and published):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept slot for unconfirmed exit or unfinished evidence publication: {root}', file=sys.stderr)
    print(f'{proof["status"]}: {receipt}')
    return 0 if proof['status'] == 'PASS' else 1


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    modes = cli.add_subparsers(dest='mode', required=True)
    for mode in ('check', 'run', 'replay'):
        command = modes.add_parser(mode)
        command.add_argument('--expected-probe-sha256', required=True)
        if mode == 'replay':
            command.add_argument('--receipt', type=Path, required=True)
        else:
            for name in ('java', 'gradle-home', 'installer', 'ffd-jar', 'jei-jar', 'port-jar', 'probe-jar'):
                command.add_argument('--' + name, type=Path, required=True)
        if mode == 'run':
            command.add_argument('--scratch', type=Path, required=True)
            command.add_argument('--receipt-name', required=True)
    args = cli.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    sys.stderr.reconfigure(encoding='utf-8')
    try:
        if args.mode == 'replay':
            print(json.dumps(replay(args.receipt.resolve(strict=True), args.expected_probe_sha256), ensure_ascii=False, indent=2))
            return 0
        inputs, hashes, zh_asset = check_inputs(args)
        if args.mode == 'check':
            print(json.dumps({'status': 'CHECKED (offline)', 'protocol': PROTOCOL, 'input_sha256': hashes,
                              'stock_zh_asset_sha1': zh_asset}, indent=2))
            return 0
        return run(args, inputs, hashes, zh_asset)
    except ERRORS as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
