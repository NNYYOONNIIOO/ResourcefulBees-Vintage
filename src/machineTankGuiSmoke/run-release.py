"""Run stock-Forge machine GUI regressions on the Windows private desktop."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
FORGE_SHA256 = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
CLIENT_PACKAGE = 'com/teamresourceful/resourcefulbees/client/'
COMPONENT_SCOPE = 'solidification-components'
CUSTOM_SCOPE = 'solidification-custom-data'
CUSTOM_PROPERTY = 'rb.machineTankGui.solidificationCustomData'
SOLIDIFICATION_SCOPES = (COMPONENT_SCOPE, CUSTOM_SCOPE)
R58_SCOPE = 'r58-locale-tanks'
R58_PROPERTY = 'rb.machineTankGui.r58Locale'
SINGLE_SLOT_SCOPES = (*SOLIDIFICATION_SCOPES, R58_SCOPE)


def check_inputs(args):
    java, cache, installer, port, ffd, probe, launcher = (p.resolve(strict=True) for p in (
        args.java, args.gradle_home, args.installer, args.port_jar, args.ffd_jar, args.probe_jar, args.private_launcher))
    sha = STOCK['sha']
    hashes = {str(path): sha(path, 'sha256') for path in (installer, port, ffd, probe)}
    for path, expected in ((installer, FORGE_SHA256), (ffd, STOCK['FFD_SHA256'])):
        if hashes[str(path)] != expected:
            raise ValueError(f'Wrong fixture JAR: {path}; use stock Forge 2859 / official FFD {STOCK["FFD_FILE_ID"]}')
    probe_class = CLIENT_PACKAGE + 'MachineTankGuiProbe.class'
    helper_class = CLIENT_PACKAGE + 'SingleTankGui.class'
    scoped_class = CLIENT_PACKAGE + 'SolidificationComponentsProbe.class'
    if args.scope == R58_SCOPE:
        for path, pin in ((port, args.port_sha256), (probe, args.probe_sha256)):
            if not re.fullmatch(r'[a-fA-F0-9]{64}', pin or '') or hashes[str(path)] != pin.lower():
                raise ValueError(f'R58 locale scope requires the exact SHA-256 pin for {path}; got {hashes[str(path)]}')
    with ZipFile(port) as release, ZipFile(probe) as test:
        if (b'func_73863_a' not in release.read(CLIENT_PACKAGE + 'GuiHoneyPot.class')
                or helper_class not in release.namelist() or probe_class in release.namelist()
                or b'func_71410_x' not in test.read(probe_class)):
            raise ValueError('Expected separate, reobfuscated production and probe JARs')
        if args.scope in SOLIDIFICATION_SCOPES:
            if (scoped_class in release.namelist() or scoped_class not in test.namelist()
                    or b'func_71410_x' not in test.read(scoped_class)
                    or b'rb.machineTankGui.solidificationComponents' not in test.read(probe_class)):
                raise ValueError('Missing SRG solidification scope; rebuild machineTankGuiSrgProbeJar')
        if args.scope == CUSTOM_SCOPE:
            if CUSTOM_PROPERTY.encode() not in test.read(probe_class) or CUSTOM_SCOPE.encode() not in test.read(scoped_class):
                raise ValueError('Missing SRG custom_data scope; rebuild machineTankGuiSrgProbeJar')
            recipes = 'com/teamresourceful/resourcefulbees/solidification/SolidificationRecipes.class'
            if recipes not in release.namelist() or b'minecraft:custom_data' not in release.read(recipes):
                raise ValueError('Production SRG must include the custom_data recipe change; do not use the R36 production JAR')
        if args.scope == R58_SCOPE:
            text_class = CLIENT_PACKAGE + 'R58TankTextProbe.class'
            if (text_class in release.namelist() or test.namelist().count(text_class) != 1
                    or R58_PROPERTY.encode() not in test.read(probe_class)
                    or b'rb-machine-tank-r58-locale/v1' not in test.read(text_class)
                    or b'func_135041_c' not in test.read(text_class)):
                raise ValueError('Missing R58 SRG locale probe; rebuild machineTankGuiSrgProbeJar')
            if b'gui.resourcefulbees.single_tank.fluid' not in release.read(CLIENT_PACKAGE + 'GuiHoneyPot.class'):
                raise ValueError('R58 locale scope requires the production localization patch, not R56/R57')
    return (java, cache, installer, port, ffd, probe, launcher), hashes


def start_desktop(java_spec, root, launcher, env, scoped, proof, suffix=''):
    spec = root / f'spec{suffix}.json'
    spec.write_text(json.dumps(java_spec, indent=2), encoding='utf-8')
    with (root / f'desktop{suffix}.txt').open('w', encoding='utf-8') as desktop:
        if proof is not None:
            proof['launch_attempted'] = True
        return subprocess.run([sys.executable, str(launcher), str(spec), str(root / f'client{suffix}.log')],
                              env=env, stdout=desktop, stderr=subprocess.STDOUT, timeout=480 if scoped else 400,
                              creationflags=subprocess.CREATE_NO_WINDOW).returncode


def launch(args, root, inputs, hashes, proof=None, *, read=False):
    java, cache, installer, port, ffd, probe, launcher = inputs
    sha = STOCK['sha']
    env = {k: v for k, v in os.environ.items() if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    scoped = args.scope in SINGLE_SLOT_SCOPES
    r58 = args.scope == R58_SCOPE
    mods = profile / 'mods'
    staged_inputs = (('resourcefulbees-port.jar', port), (STOCK['FFD_FILE'], ffd), ('rb-machine-tank-gui-probe.jar', probe))
    if read:
        if args.scope != CUSTOM_SCOPE:
            raise ValueError('Only the custom_data scope can reopen a world')
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp))
        for name, path in staged_inputs:
            if sha(mods / name, 'sha256') != hashes[str(path)]:
                raise ValueError(f'Staged JAR changed before cold read: {name}')
        # This spec was emitted by this runner, outside the game directory in the still-owned slot.
        previous = json.loads((root / 'spec.json').read_text(encoding='utf-8'))
        writer_flag = f'-D{CUSTOM_PROPERTY}=write'
        if (previous['executable'] != str(java) or previous['cwd'] != str(profile)
                or previous['args'].count(writer_flag) != 1):
            raise ValueError('Missing matching writer launch spec')
        previous['args'][previous['args'].index(writer_flag)] = f'-D{CUSTOM_PROPERTY}=read'
        return start_desktop(previous, root, launcher, env, scoped, proof, suffix='-read')
    version_args = [str(java)]
    if scoped:
        tmp.mkdir()
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp))
        version_args += ['-XX:-UsePerfData', f'-Djava.io.tmpdir={tmp}']
    version = subprocess.run([*version_args, '-version'], capture_output=True, timeout=20, env=env,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')
    mods.mkdir(parents=True)
    home.mkdir()
    if not scoped:
        tmp.mkdir()
    for name, path in staged_inputs:
        staged = STOCK['stage'](path, mods, name, reuse_input=name == STOCK['FFD_FILE'])
        if sha(staged, 'sha256') != hashes[str(path)]:
            raise ValueError(f'Staged JAR changed: {name}')
    if args.long_name:
        pack = profile / 'resourcepacks' / 'machine-tank-long-name.zip'
        pack.parent.mkdir()
        with ZipFile(pack, 'w', ZIP_DEFLATED) as z:
            z.writestr('pack.mcmeta', json.dumps({'pack': {'pack_format': 3, 'description': 'Machine tank GUI long fluid name fixture'}}))
            z.writestr('assets/resourcefulbees/lang/en_us.lang', 'fluid.resourcefulbees.catnip_honey=Overflowing Catnip Honey from a Test Resource Pack\n')
    packs = '["machine-tank-long-name.zip"]' if args.long_name else '[]'
    locale = args.locale if r58 else 'en_us'
    (profile / 'options.txt').write_text(f'lang:{locale}\nguiScale:{args.scale}\nfullscreen:false\nnoRealms:true\nresourcePacks:{packs}\n', encoding='utf-8')
    (profile / (f'.rb-{args.scope}-fixture' if scoped and not r58 else '.rb-machine-tank-fixture')).touch()
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    # Odd physical dimensions exercise the fractional projection at scale 3 in the base scope.
    width, height = (1024, 768) if args.scale == 2 else (1025, 769)
    if r58:
        probe_args = ['-XX:-UsePerfData', f'-D{R58_PROPERTY}={args.locale}', f'-Drb.machineTankGui.scale={args.scale}']
    elif scoped:
        selector = f'{CUSTOM_PROPERTY}=write' if args.scope == CUSTOM_SCOPE else 'rb.machineTankGui.solidificationComponents=true'
        probe_args = ['-XX:-UsePerfData', f'-D{selector}']
    else:
        probe_args = [f'-Drb.machineTankGui.scale={args.scale}', f'-Drb.machineTankGui.longName={str(args.long_name).lower()}']
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', '-Duser.language=en', '-Duser.country=US', *probe_args,
               '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBTankGuiQA', '--version', forge['id'], '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', str(index),
               '--width', str(width), '--height', str(height), '--uuid', '4b48d10474ee44509c6bf2587712ce5e', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = {'executable': str(java), 'cwd': str(profile), 'args': command,
            'environment': {'TMP': str(tmp), 'TEMP': str(tmp), 'TMPDIR': str(tmp)}}
    return start_desktop(spec, root, launcher, env, scoped, proof)


def run(args):
    if os.name != 'nt':
        raise ValueError('Requires the Windows private desktop launcher')
    if getattr(args, 'reopen', False) and args.scope != CUSTOM_SCOPE:
        raise ValueError('--reopen is only for the solidification-custom-data scope')
    if args.scope == R58_SCOPE:
        scoped = runpy.run_path(str(HERE / 'r58Locale/scope.py'))
        return scoped['run'](args, STOCK, check_inputs, launch)
    if any(getattr(args, arg, None) for arg in ('locale', 'port_sha256', 'probe_sha256', 'check_only')):
        raise ValueError('Language, explicit pins and check-only are options for the R58 locale scope')
    if args.scope == CUSTOM_SCOPE:
        scoped = runpy.run_path(str(HERE / 'solidification_custom_data.py'))
        return scoped['run'](args, STOCK, check_inputs, launch)
    if args.scope == COMPONENT_SCOPE:
        scoped = runpy.run_path(str(HERE / 'solidification_scope.py'))
        return scoped['run'](args, STOCK, check_inputs, launch)
    if args.receipt_name is not None:
        raise ValueError('--receipt-name is only for solidification scopes')
    root = args.scratch.resolve()
    if root.exists() or any((p / '.git').exists() for p in root.parents):
        raise ValueError('Use a new directory outside Git for every run')
    inputs, hashes = check_inputs(args)
    code = launch(args, root, inputs, hashes)
    profile = root / 'client'
    verdict = profile / 'machine-tank-gui-result.txt'
    lines = verdict.read_text(encoding='utf-8').splitlines() if verdict.is_file() else ['Missing in-game verdict']
    screenshots = sorted((profile / 'screenshots').glob('*.png'))
    if code or lines[0] != 'PASS' or len(screenshots) != 22 or set(lines[1:]) != {p.name for p in screenshots}:
        raise RuntimeError(f'{lines[0]}; {len(screenshots)} screenshots; see {root / "client.log"}')
    sha = STOCK['sha']
    receipt = {'verdict': 'PASS', 'gui_scale': args.scale, 'long_name': args.long_name, 'input_sha256': hashes,
               'screenshots': {str(path): sha(path, 'sha256') for path in screenshots}}
    (root / 'verified-results.json').write_text(json.dumps(receipt, indent=2), encoding='utf-8')
    print(f'PASS: 3 machine GUIs, scale {args.scale}, {len(screenshots)} screenshots')
    return 0


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument(f'--{name}', type=Path, required=True)
    parser.add_argument('--scope', choices=('tanks', *SINGLE_SLOT_SCOPES), default='tanks')
    parser.add_argument('--receipt-name', help='new .json basename in the shared receipts directory (scoped runs only)')
    parser.add_argument('--locale', choices=('en_us', 'zh_cn'), help='cold client language for r58-locale-tanks')
    parser.add_argument('--port-sha256', help='pinned production JAR SHA-256 for r58-locale-tanks')
    parser.add_argument('--probe-sha256', help='pinned probe JAR SHA-256 for r58-locale-tanks')
    parser.add_argument('--check-only', action='store_true', help='audit R58 inputs without taking the slot or launching Java')
    parser.add_argument('--reopen', action='store_true', help='also cold-read the exact custom_data Anvil world in a second JVM')
    parser.add_argument('--scale', type=int, choices=(2, 3), default=2)
    parser.add_argument('--long-name', action='store_true', help='override Catnip Honey in a scratch-only resource pack to exercise clipping')
    try:
        status = run(parser.parse_args())
    except (OSError, ValueError, KeyError, BadZipFile) as error:
        parser.exit(1, f'{parser.prog}: {error}\n')
    sys.exit(status)
