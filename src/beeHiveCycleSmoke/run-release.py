"""Run the same isolated integrated-world bee cycle against stock Forge or a Cleanroom template."""
import argparse
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile

STOCK = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'smoke/fixtures/honey-boating/stage-release.py'))
FORGE = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
MOD = 'com/teamresourceful/resourcefulbees/'
MARKER = MOD + 'smoke/hivecycle/BeeHiveCycleProbe.class'
OPT = '-Dresourcefulbees.smoke.hiveCycle'


def digest(path):
    return STOCK['sha'](path, 'sha256')


def stage(src, mods, name, *, reuse_input=False):
    target = STOCK['stage'](src, mods, name, reuse_input=reuse_input)
    if digest(target) != digest(src):
        raise ValueError(f'Input changed during staging: {src}')
    return target


def pinned(path, expected):
    resolved = path.resolve(strict=True)
    if digest(resolved) != expected:
        raise ValueError(f'Expected the pinned archive, got {resolved}')
    return resolved


def prepare_forge(args, run, props):
    if not all((args.java, args.gradle_home, args.installer, args.ffd_jar)):
        raise ValueError('Forge requires --java, --gradle-home, --installer and --ffd-jar')
    installer = pinned(args.installer, FORGE)
    ffd = STOCK['pinned_ffd'](args.ffd_jar.resolve(strict=True))
    java, cache = args.java.resolve(strict=True), args.gradle_home.resolve(strict=True)
    profile, home, temp = (run / name for name in ('profile', 'home', 'tmp'))
    (profile / 'mods').mkdir(parents=True)
    home.mkdir()
    temp.mkdir()
    stage(ffd, profile / 'mods', STOCK['FFD_FILE'], reuse_input=True)
    cp, natives, assets, index, forge = STOCK['organize'](cache, installer, profile)
    command = ['-Xmx2G', '-XX:ActiveProcessorCount=4', f'-Duser.home={home}', f'-Djava.io.tmpdir={temp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', *props, '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'],
               '--username', 'RBHiveCycleQA', '--version', forge['id'], '--gameDir', str(profile),
               '--assetsDir', str(assets), '--assetIndex', str(index), '--width', '854', '--height', '480',
               '--uuid', '00000000000040008000000000000001', '--accessToken', '0', '--userType', 'legacy',
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec = {'executable': str(java), 'args': command, 'cwd': str(profile), 'environment': {'TEMP': str(temp), 'TMP': str(temp)}}
    return spec, profile, [installer, ffd]


def prepare_cleanroom(args, run, props):
    if not args.cleanroom_template:
        raise ValueError('Cleanroom requires --cleanroom-template (an isolated preconfigured 0.6.5-alpha release)')
    base = args.cleanroom_template.resolve(strict=True)
    spec = json.loads((base / 'launch.json').read_text(encoding='utf-8-sig'))
    arguments = (base / 'java.args').read_text(encoding='utf-8-sig')
    if 'Cleanroom-0.6.5-alpha' not in arguments or not (base / 'assets').is_dir():
        raise ValueError('Expected the Cleanroom 0.6.5-alpha isolated template')
    source_mods = base / 'profile/mods'
    ffd = STOCK['pinned_ffd'](source_mods / f"farmers-future-delight-{STOCK['FFD_VERSION']}.jar")
    cleanroom = base / 'libraries/com/cleanroommc/cleanroom/0.6.5-alpha/cleanroom-0.6.5-alpha.jar'
    support = [source_mods / name for name in ('+Fugue-0.23.7.jar', 'Scalar Legacy-1.0.1.jar')]
    profile = run / 'profile'
    for directory in ('home/AppData/Roaming', 'home/AppData/Local', 'tmp', 'profile/mods'):
        (run / directory).mkdir(parents=True)
    shutil.copytree(base / 'natives', run / 'natives')
    for mod in [ffd, *support]:
        stage(mod, profile / 'mods', mod.name, reuse_input=mod == ffd)
    for directory in ('tmp', 'home', 'natives', 'profile'):
        arguments = arguments.replace((base / directory).as_posix(), (run / directory).as_posix())
    if arguments == (base / 'java.args').read_text(encoding='utf-8-sig'):
        raise ValueError('Could not redirect the isolated Cleanroom paths')
    spec['environment'] = {key: value.replace(str(base), str(run)).replace(str(base)[2:], str(run)[2:])
                           for key, value in spec['environment'].items()}
    spec['cwd'] = str(profile)
    argfile = run / 'java.args'
    argfile.write_text(''.join(f'"{prop}"\n' for prop in props) + arguments, encoding='utf-8')
    spec['args'] = ['@' + str(argfile)]
    return spec, profile, [cleanroom, ffd, *support]


def run(args):
    run = args.scratch.resolve()
    if os.name != 'nt' or run.exists() or any((p / '.git').exists() for p in run.parents):
        raise ValueError('Use Windows with a new run directory outside Git')
    port, probe, launcher = (p.resolve(strict=True) for p in (args.port_jar, args.probe_jar, args.private_launcher))
    with ZipFile(port) as prod, ZipFile(probe) as test:
        if (MARKER in prod.namelist() or b'func_70636_d' not in prod.read(MOD + 'entity/EntityResourcefulBee.class')
                or b'func_71410_x' not in test.read(MARKER)):
            raise ValueError('Expected separate reobfuscated production and test JARs')
    props = [OPT + '=true']
    if args.reference:
        props.append(OPT + '.reference=true')
    if args.flowers:
        props.append(OPT + '.flowers=true')
    prepare = prepare_forge if args.runtime == 'forge' else prepare_cleanroom
    spec, profile, runtime = prepare(args, run, props)
    stage(port, profile / 'mods', 'resourcefulbees-port.jar')
    stage(probe, profile / 'mods', 'rb-bee-hive-cycle-probe.jar')
    (profile / 'options.txt').write_text('lang:en_us\nfullscreen:false\nrenderDistance:6\nfboEnable:true\n', encoding='utf-8')
    spec_path = run / 'spec.json'
    spec_path.write_text(json.dumps(spec, indent=2), encoding='utf-8')
    client_log = run / 'client.log'
    env = {k: v for k, v in os.environ.items() if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    with (run / 'desktop.txt').open('w', encoding='utf-8') as desktop:
        process = subprocess.run([sys.executable, '-B', str(launcher), str(spec_path), str(client_log)], env=env,
                                 stdout=desktop, stderr=subprocess.STDOUT, timeout=450, creationflags=subprocess.CREATE_NO_WINDOW)
    verdict_file = profile / 'bee-hive-cycle-result.txt'
    if not verdict_file.is_file():
        raise RuntimeError(f'No in-game result (exit {process.returncode}); see {client_log}')
    verdict, version, *lanes = verdict_file.read_text(encoding='utf-8').splitlines()
    expected_lanes = (
        {f'{bee}-{source}' for bee in ('red_mushroom', 'crimson_fungus', 'warped_fungus')
         for source in ('mycelium', 'podzol', 'crimson_nylium', 'warped_nylium')} | {'nether_quartz-quartz_block', 'coal-coal_block'}
        if args.flowers else {'nest', 'nest-existing', 'apiary', 'flow-hive-existing', 'ffd-hive'}
    )
    if (process.returncode or verdict != ('REPRODUCED' if args.reference else 'PASS')
            or len(lanes) != len(expected_lanes) or {line.split()[0] for line in lanes if line.strip()} != expected_lanes):
        raise RuntimeError(f'{verdict}; {lanes}; see {client_log}')
    receipt = {'verdict': verdict, 'runtime': args.runtime, 'versions': version,
               'scenario': 'flower-matrix' if args.flowers else 'hive-cycle',
               'input_sha256': {str(path): digest(path) for path in (*runtime, port, probe)}, 'lanes': lanes}
    (run / 'verified-results.json').write_text(json.dumps(receipt, indent=2), encoding='utf-8')
    print(verdict, version, *lanes, sep='\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', choices=('forge', 'cleanroom'), required=True)
    for arg in ('port-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument('--' + arg, type=Path, required=True)
    for arg in ('java', 'gradle-home', 'installer', 'ffd-jar', 'cleanroom-template'):
        parser.add_argument('--' + arg, type=Path)
    scenario = parser.add_mutually_exclusive_group()
    scenario.add_argument('--reference', action='store_true', help='expect all five cases to reproduce the old loop')
    scenario.add_argument('--flowers', action='store_true', help='test all 14 default flower and bee pairs with real nectar and hive return')
    run(parser.parse_args())
