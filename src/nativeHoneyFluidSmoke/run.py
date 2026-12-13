"""Run the native fluid probe in a fresh private Forge or Cleanroom desktop profile."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SETUP = runpy.run_path(str(HERE.parent / 'smoke/fixtures/honey-boating/stage-release.py'))
WORK = HERE.parents[3] / 'work'
PRIVATE = WORK / 'ffd17-mutation-world-launch-20261203/private-desktop.py'
FORGE_BASE = WORK / 'bee-visual-zh-cn-20261204/baseline-final-probe'
FORGE_NATIVES = WORK / 'bee-visual-zh-cn-20261204/world-moss-after/natives'
CLEAN_BASE = WORK / 'ffd-171-min-version-release-20261204/cleanroom-ffd-171'
ACTINIUM = WORK / 'bee-hei-actinium-baseline-20261204/immediate-preview-04/profile/mods/Actinium-alpha-0.0.14-af8539ef.jar'
FFD_MAVEN = WORK / 'forge-validation/inputs/maven/curse/maven/farmers-future-delight-1637097'
FFD_DEFAULT = FFD_MAVEN / str(SETUP['FFD_FILE_ID']) / f"farmers-future-delight-1637097-{SETUP['FFD_FILE_ID']}.jar"
FFD_CLEAN_TEMPLATE = CLEAN_BASE / 'profile/mods' / f"farmers-future-delight-{SETUP['FFD_VERSION']}.jar"
WORLD = 'RB-Native-Fluid-Smoke'


def file_hash(path):
    with path.open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def json_read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def json_write(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')


def stage_forge(out, base, flags):
    spec = json_read(FORGE_BASE / 'spec.json')
    for i, arg in enumerate(spec['args']):
        if arg.startswith('-Duser.home='):
            spec['args'][i] = '-Duser.home=' + str(out / 'home')
        elif arg.startswith('-Djava.io.tmpdir='):
            spec['args'][i] = '-Djava.io.tmpdir=' + str(out / 'tmp')
        elif arg.startswith(('-Djava.library.path=', '-Dorg.lwjgl.librarypath=', '-Dnet.java.games.input.librarypath=')):
            spec['args'][i] = arg.split('=')[0] + '=' + str(FORGE_NATIVES)
        elif arg in {'--gameDir', '--width', '--height', '--username'}:
            spec['args'][i+1] = {'--gameDir': str(base), '--width': '864', '--height': '480', '--username': 'RBFluidProbe'}[arg]
    spec['args'][:0] = flags
    return spec


def stage_cleanroom(out, base, flags):
    spec = json_read(CLEAN_BASE / 'launch.json')
    args = (CLEAN_BASE / 'java.args').read_text(encoding='utf-8-sig')
    shutil.copytree(CLEAN_BASE / 'natives', out / 'natives')
    for name in ('tmp', 'home', 'natives', 'profile'):
        args = args.replace((CLEAN_BASE / name).as_posix(), (out / name).as_posix())
    for key, value in spec['environment'].items():
        spec['environment'][key] = value.replace(str(CLEAN_BASE), str(out)).replace(str(CLEAN_BASE)[2:], str(out)[2:])
    args = re.sub(r'(?m)^"--username"\n"[^"\n]+"', '"--username"\n"RBFluidProbe"', args)
    args = args.replace('"800"', '"864"').replace('"450"', '"480"')
    args = ''.join(json.dumps(s) + '\n' for s in flags) + args
    target = out / 'java.args'
    target.write_text(args, encoding='utf-8')
    spec['args'] = ['@' + str(target)]
    return spec


def old_save(path):
    path = path.resolve()
    receipt = json_read(path / 'verified-results.json')
    if receipt['mode'] != 'baseline' or receipt['result'] != 'PASS':
        raise ValueError('reopen source must be a passing isolated baseline run')
    source = path / 'profile/saves' / WORLD
    if not (source / 'level.dat').is_file():
        raise FileNotFoundError(source / 'level.dat')
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', required=True, choices=('forge', 'cleanroom'))
    parser.add_argument('--port-jar', required=True, type=Path, help='Full reobfuscated mod JAR, or isolated test fixture')
    parser.add_argument('--scratch', required=True, type=Path, help='Must be a new directory')
    parser.add_argument('--probe-jar', required=True, type=Path, help='Separate SRG probe from build-probe.py')
    parser.add_argument('--ffd-jar', type=Path,
                        help=f"original FFD {SETUP['FFD_VERSION']} ({SETUP['FFD_FILE_ID']}); defaults to the runtime's pinned input")
    parser.add_argument('--baseline', action='store_true')
    parser.add_argument('--reopen-from', type=Path, help='Passing baseline scratch directory to copy a disposable old save from')
    parser.add_argument('--without-actinium', action='store_true', help='By default the Cleanroom case loads Actinium with stock config')
    args = parser.parse_args()
    out = args.scratch.resolve()
    for path in (out, args.port_jar.resolve(), args.probe_jar.resolve()):
        if path == Path('D:/pcl2').resolve() or Path('D:/pcl2').resolve() in path.parents:
            raise ValueError('PCL must not be used: ' + str(path))
    default_ffd = FFD_DEFAULT if args.runtime == 'forge' else FFD_CLEAN_TEMPLATE
    ffd = SETUP['pinned_ffd']((args.ffd_jar or default_ffd).resolve(strict=True))
    out.mkdir(parents=True, exist_ok=False)
    profile = out / 'profile'
    for directory in ('home/AppData/Roaming', 'home/AppData/Local', 'tmp', 'profile/mods'):
        (out / directory).mkdir(parents=True, exist_ok=True)
    if args.reopen_from:
        shutil.copytree(old_save(args.reopen_from), profile / 'saves' / WORLD)
    (profile / '.rb-native-fluid-fixture').touch(exist_ok=False)
    (profile / 'options.txt').write_text('lang:en_us\nguiScale:2\nfboEnable:true\nrenderDistance:4\n'
        'fov:0.0\nenableVsync:false\nviewBobbing:false\nclouds:false\n', encoding='utf-8')
    sources = {'resourcefulbees-port.jar': args.port_jar.resolve(), SETUP['FFD_FILE']: ffd,
               'rb-native-fluid-probe.jar': args.probe_jar.resolve()}
    with ZipFile(sources['resourcefulbees-port.jar']) as jar:
        assert not any(n.startswith('rbfluidprobe/') or n.startswith('data/rbfluidprobe/') for n in jar.namelist()), 'probe must be separate from mod JAR'
    flags = []
    if args.baseline: flags.append('-Drb.fluid.baseline=true')
    if args.reopen_from: flags.append('-Drb.fluid.reopen=true')
    if args.runtime == 'forge':
        spec = stage_forge(out, profile, flags)
    else:
        for label in ('+Fugue-0.23.7.jar', 'Scalar Legacy-1.0.1.jar'):
            sources[label] = CLEAN_BASE / 'profile/mods' / label
        if not args.without_actinium:
            sources[ACTINIUM.name] = ACTINIUM
        spec = stage_cleanroom(out, profile, flags)
    mods = {}
    for label, source in sources.items():
        staged = profile / 'mods' / label
        if label == SETUP['FFD_FILE']:
            SETUP['stage'](source, staged.parent, label, reuse_input=True)
        else:
            shutil.copyfile(source, staged)
        mods[label] = {'file': str(source), 'sha256': file_hash(staged)}
    spec['cwd'] = str(profile)
    spec['environment']['TMP'] = spec['environment']['TEMP'] = str(out / 'tmp')
    manifest = {'runtime': args.runtime, 'mods': mods, 'mode': 'baseline' if args.baseline else 'candidate',
                'reopened_from': str(args.reopen_from.resolve()) if args.reopen_from else None}
    json_write(out / 'inputs.json', manifest)
    json_write(out / 'spec.json', spec)
    print(out, flush=True)
    with (out / 'desktop.txt').open('wb') as log:
        subprocess.run([sys.executable, '-B', str(PRIVATE), str(out / 'spec.json'), str(out / 'client.log')],
                       stdout=log, stderr=subprocess.STDOUT, check=True, timeout=455)
    rows_path = profile / 'rb-native-fluid-results.tsv'
    if not rows_path.is_file():
        raise SystemExit('Probe wrote no results; see ' + str(out / 'client.log'))
    raw = rows_path.read_text(encoding='utf-8').splitlines()
    if not raw or raw[0] != 'PASS':
        raise SystemExit('\n'.join(raw))
    pictures = {p.name: file_hash(p) for p in sorted((profile / 'fluid-captures').glob('*.png'))}
    if len(pictures) != 8:
        raise SystemExit(f'Expected 8 screenshots; found {len(pictures)}')
    receipt = {**manifest, 'result': 'PASS', 'screenshots_sha256': pictures, 'observations': [l.split('\t') for l in raw[1:]]}
    json_write(out / 'verified-results.json', receipt)
    for line in raw:
        if not line.startswith(('world-crop\t', 'bucket-crop\t')): print(line)


if __name__ == '__main__':
    main()
