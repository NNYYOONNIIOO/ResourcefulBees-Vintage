"""Run the stock Forge Apiary screen probe in the single shared validation slot."""
import argparse
import json
import os
from hashlib import sha256
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE.parent / 'smoke/tools/runtime_slot.py'))
FORGE_SHA256 = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
APIARY_ATLAS = 'assets/resourcefulbees/textures/gui/sprites/apiary/background.png'
APIARY_ATLAS_SHA256 = '5e24f617e4f0e40267bd21b8d891bd25f59cb4ee379ba7820ea6b3547489a480'
PORT = 'com/teamresourceful/resourcefulbees/client/'
ZH_PROPERTY = 'resourcefulbees.smoke.apiaryGui.zhHover'
ITEM_PROPERTY = 'resourcefulbees.smoke.apiaryGui.itemHover'
ZH_VERDICT = 'PASS: zh_cn native Apiary hover (new coal, legacy FFD, nickname, live occupied and remaining ticks)'
ITEM_VERDICT = 'PASS: zh_cn Apiary item tooltips (four empty tiers and one harvested occupied stack)'
ITEM_SCENES = (('tier1-empty', 0, 8, -20), ('tier2-empty', 0, 12, -30), ('tier3-empty', 0, 16, -40),
               ('tier4-empty', 0, 20, -50), ('tier1-picked', 1, 8, -20))
ITEM_PICTURES = {'01-item-empty.png', '02-item-picked.png'}
DISPLAY = (854, 480)
ZH_NAMES = {'01-zh-coal.png': '煤炭蜜蜂', '02-zh-legacy-ffd.png': '蜜蜂', '03-zh-nickname.png': 'Coal Bee'}
EN_PICTURES = {'01-empty.png', '02-populated.png', '03-hover-first.png', '04-fractional-drag.png',
               '05-bottom-hover.png', '06-locked-scrolled-row.png', '07-roster-shrank.png'}


def pinned_inputs(args):
    java, cache, installer, port, ffd, probe, launcher = (p.resolve(strict=True) for p in (
        args.java, args.gradle_home, args.installer, args.port_jar, args.ffd_jar, args.probe_jar, args.private_launcher))
    sha = STOCK['sha']
    STOCK['pinned_ffd'](ffd)
    hashes = {str(path): sha(path, 'sha256') for path in (java, installer, port, probe, launcher)}
    hashes[str(ffd)] = STOCK['FFD_SHA256']
    if hashes[str(installer)] != FORGE_SHA256:
        raise ValueError('Unpinned Forge installer')
    with ZipFile(port) as jar, ZipFile(probe) as test:
        probe_class = test.read(PORT + 'ApiaryGuiProbe.class')
        if (b'func_73863_a' not in jar.read(PORT + 'GuiApiary.class')
                or PORT + 'ApiaryGuiProbe.class' in jar.namelist() or b'func_71410_x' not in probe_class
                or (args.zh_hover and ZH_PROPERTY.encode() not in probe_class)):
            raise ValueError('Expected separate, reobfuscated port and current test JARs')
        if args.item_hover:
            item_probe = PORT + 'ApiaryItemTooltipProbe.class'
            if (item_probe in jar.namelist() or item_probe not in test.namelist() or
                    b'func_71410_x' not in test.read(item_probe) or
                    not any(ITEM_PROPERTY.encode() in code for code in (probe_class, test.read(item_probe)))):
                raise ValueError('Expected the separate SRG Apiary item-tooltip scope')
        if sha256(jar.read(APIARY_ATLAS)).hexdigest() != APIARY_ATLAS_SHA256:
            raise ValueError('Apiary screen atlas differs from the pinned 26.3 PNG')
    return (java, cache, installer, port, ffd, probe, launcher), hashes


def launch(args, root, inputs, proof):
    java, cache, installer, port, ffd, probe, launcher = inputs
    sha = STOCK['sha']
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    local_env = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp))
    local_env.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local_env}}
    env.update(local_env)
    jvm = ['-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}']
    version = subprocess.run([str(java), *jvm, '-version'], capture_output=True, timeout=20, cwd=root, env=env,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')
    for name, path in (('resourcefulbees-port.jar', port), (STOCK['FFD_FILE'], ffd), ('rb-apiary-gui-probe.jar', probe)):
        staged = STOCK['stage'](path, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        if sha(staged, 'sha256') != proof['input_sha256'][str(path)]:
            raise ValueError(f'Staged JAR changed: {name}')
    (profile / 'options.txt').write_text(f"lang:{proof['language']}\nguiScale:2\nfullscreen:false\nnoRealms:true\n", encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    properties = ['-Dresourcefulbees.smoke.apiaryGui=true']
    if args.zh_hover:
        properties.append(f'-D{ZH_PROPERTY}=true')
    elif args.item_hover:
        properties.append(f'-D{ITEM_PROPERTY}=true')
    elif args.reference:
        properties.append('-Dresourcefulbees.smoke.apiaryGui.reference=true')
    spec = root / 'spec.json'
    command = [*jvm, '-Xmx2G', '-XX:ActiveProcessorCount=4',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', *properties, '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBApiaryGuiQA', '--version', forge['id'], '--gameDir', str(profile),
               '--assetsDir', str(assets), '--assetIndex', str(index), '--width', str(DISPLAY[0]), '--height', str(DISPLAY[1]),
               '--uuid', '4b48d10474ee44509c6bf2587712ce5e', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec.write_text(json.dumps({'executable': str(java), 'cwd': str(profile), 'args': command,
                                'environment': local_env}, indent=2), encoding='utf-8')
    with (root / 'desktop.txt').open('x', encoding='utf-8') as desktop:
        proof['launch_attempted'] = True
        proof['exit_code'] = subprocess.run([sys.executable, '-B', str(launcher), str(spec), str(root / 'client.log')],
                                            cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=desktop,
                                            stderr=subprocess.STDOUT, timeout=480,
                                            creationflags=subprocess.CREATE_NO_WINDOW).returncode


def zh_rows(raw):
    rows = raw.decode('utf-8').splitlines()
    if not raw.endswith(b'\n') or len(rows) != len(ZH_NAMES) + 1 or rows[0] != 'rb-apiary-zh-hover-v1':
        raise ValueError('Missing three localized render witnesses')
    for row, (shot, name) in zip(rows[1:], ZH_NAMES.items()):
        fields = row.split('\t')
        if fields[:2] != [shot, name] or len(fields) != 4:
            raise ValueError(f'Wrong rendered name or frame: {row}')
        a = re.fullmatch(r'蜂箱刻数：([0-9]{1,5})', fields[2])
        b = re.fullmatch(r'剩余刻数：([0-9]{1,5})', fields[3])
        if not a or not b or int(a[1]) < 137 or int(b[1]) <= 0 or int(a[1]) + int(b[1]) != 12000:
            raise ValueError(f'Wrong rendered tick values: {row}')
    return rows[1:]


def item_rows(raw):
    rows = raw.decode('utf-8').splitlines()
    if not raw.endswith(b'\n') or len(rows) != len(ITEM_SCENES) + 1 or rows[0] != 'rb-apiary-item-hover-v1':
        raise ValueError('Missing five localized Apiary item tooltip witnesses')
    for row, (scene, bees, capacity, time_mod) in zip(rows[1:], ITEM_SCENES):
        if row.split('\t') != [scene, f'已住蜂数：{bees}', f'最大蜜蜂数：{capacity}', f'蜂巢时间修正：{time_mod}%']:
            raise ValueError(f'Wrong Apiary item tooltip or row order: {row}')
    return rows[1:]


def record_result(args, root, proof):
    profile = root / 'client'
    verdict = profile / 'apiary-gui-result.txt'
    proof['verdict'] = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else 'Missing in-game verdict'
    if proof['exit_code'] != 0 or proof['error']:
        raise ValueError('Private Forge client did not finish cleanly')
    if args.zh_hover:
        expected, correct_verdict = set(ZH_NAMES), proof['verdict'] == ZH_VERDICT
    elif args.item_hover:
        expected, correct_verdict = ITEM_PICTURES, proof['verdict'] == ITEM_VERDICT
    elif args.reference:
        expected, correct_verdict = {'01-empty.png', '02-populated.png'}, proof['verdict'].startswith('REFERENCE:')
    else:
        expected, correct_verdict = EN_PICTURES, proof['verdict'].startswith('PASS:')
    shots = sorted((profile / 'screenshots').glob('*.png'))
    if not correct_verdict or ({p.name for p in shots} != expected and not (args.item_hover and not shots)):
        raise ValueError('In-game verdict or screenshot names did not match the probe scope')
    if args.item_hover:
        proof['inventory_frames'] = 'confirmed_pair' if shots else 'not_captured'
    for img in shots:
        with img.open('rb') as stream:
            h = stream.read(24)
        if len(h) != 24 or h[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR' or struct.unpack('>II', h[16:]) != DISPLAY:
            raise ValueError(f'Unexpected framebuffer: {img.name}')
    witness = (profile / 'apiary-zh-hover.tsv' if args.zh_hover else
               profile / 'apiary-item-hover.tsv' if args.item_hover else None)
    if witness is not None:
        with witness.open('rb') as stream:
            raw = stream.read(4097)
        if len(raw) > 4096:
            raise ValueError('Oversized tooltip witness')
        if args.item_hover:
            proof['item_tooltips'] = item_rows(raw)
        else:
            proof['zh_tooltips'] = zh_rows(raw)
    return shots, witness


def publish(receipt, image_dir, proofs, root, shots, witness):
    if shots or witness is not None:
        image_dir.mkdir()
        proofs['screenshots'] = {}
        for source in shots:
            target = image_dir / source.name
            with target.open('xb') as dest, source.open('rb') as original:
                shutil.copyfileobj(original, dest)
            digest = STOCK['sha'](source, 'sha256')
            if digest != STOCK['sha'](target, 'sha256'):
                raise ValueError(f'Screenshot changed during publication: {source}')
            proofs['screenshots'][source.name] = digest
        proofs['screenshot_directory'] = str(image_dir)
    if witness is not None:
        target = image_dir / witness.name
        with target.open('xb') as dest:
            dest.write(witness.read_bytes())
        key = 'item_tooltip_sha256' if proofs['scope'] == 'item_hover' else 'zh_tooltip_sha256'
        if proofs['scope'] == 'item_hover':
            proofs['item_tooltip_path'] = str(target)
        proof_digest = STOCK['sha'](target, 'sha256')
        if proof_digest != STOCK['sha'](witness, 'sha256'):
            raise ValueError(f'Tooltip witness changed during publication: {witness}')
        proofs[key] = proof_digest
    draft = root / 'receipt.json'
    STOCK['write_json'](draft, proofs)
    receipt.hardlink_to(draft)


def child_exited(code, desktop):
    exits = re.findall(r'^Private child exit: ([0-9]+)$', '\n'.join((desktop or '').splitlines()), re.MULTILINE)
    return code not in (None, 259) and exits == [str(code)]


def run(args):
    if os.name != 'nt':
        raise ValueError('Requires the stock Windows client and private desktop launcher')
    scratch = args.scratch.resolve(strict=True)
    if scratch != (HERE.parents[3] / 'work/forge-validation/run').resolve(strict=True):
        raise ValueError('Use the existing Forge validation run directory')
    receipt = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.receipt_name
    image_dir = receipt.with_name(receipt.stem + '-screenshots')
    if any(p.exists() or p.is_symlink() for p in (receipt, image_dir)):
        raise FileExistsError(f'Use a new receipt name: {receipt}')
    inputs, hashes = pinned_inputs(args)
    root, identity = SLOT['reserve_runtime'](scratch)
    stage = 'item_hover' if args.item_hover else 'zh_hover' if args.zh_hover else 'reference' if args.reference else 'acceptance'
    proof = {'passed': False, 'scope': stage,
             'language': 'zh_cn' if args.zh_hover or args.item_hover else 'en_us', 'input_sha256': hashes, 'display': DISPLAY,
             'forge': STOCK['FORGE'], 'ffd_file': STOCK['FFD_FILE_ID'], 'atlas_sha256': APIARY_ATLAS_SHA256,
             'runtime': str(root), 'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False, 'error': None}
    published = False
    try:
        try:
            launch(args, root, inputs, proof)
        except (OSError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        desktop = SLOT['log_tail'](root / 'desktop.txt')
        proof['desktop_witness'] = desktop
        proof['child_exit_confirmed'] = child_exited(proof['exit_code'], desktop)
        retired = not proof['launch_attempted'] or proof['child_exit_confirmed']
        shots, witness = [], None
        if proof['child_exit_confirmed']:
            try:
                shots, witness = record_result(args, root, proof)
                proof['passed'] = True
            except (OSError, ValueError) as error:
                proof['error'] = proof['error'] or f'{type(error).__name__}: {error}'
                proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        elif proof['launch_attempted']:
            proof['error'] = proof['error'] or 'Private JVM exit unresolved'
        proof['runtime_policy'] = 'discard_after_receipt' if retired else 'retain_until_exit_confirmed'
        publish(receipt, image_dir, proof, root, shots, witness)
        published = True
    finally:
        if (not proof['launch_attempted'] or proof['child_exit_confirmed']) and published:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {root}', file=sys.stderr)
    print(f"{'PASS' if proof['passed'] else 'FAIL'}: {receipt}")
    return 0 if proof['passed'] else 1


def receipt_name(value):
    if not re.fullmatch(r'apiary-[a-z0-9-]{2,90}\.json', value):
        raise argparse.ArgumentTypeError('Use a simple apiary-*.json filename')
    return value


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument(f'--{name}', type=Path, required=True)
    parser.add_argument('--receipt-name', required=True, type=receipt_name)
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument('--reference', action='store_true', help='capture the two layout frames against an old release candidate')
    scope.add_argument('--zh-hover', action='store_true', help='check three actual localized occupant tooltips only')
    scope.add_argument('--item-hover', action='store_true', help='check four empty tiers and one harvested, occupied Apiary item')
    try:
        raise SystemExit(run(parser.parse_args()))
    except (OSError, ValueError, KeyError, BadZipFile) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')
