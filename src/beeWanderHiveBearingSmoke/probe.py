"""Build, run, or cold-check the bounded R62 feet-block release witness."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
import sys
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

from contract import mapped_rows, release_receipt, require

HERE = Path(__file__).resolve().parent
SRC = HERE.parent
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
HEADLESS = runpy.run_path(str(SRC / 'beekeeperSaveSmoke/run.py'))
OLD_RUNNER = SRC / 'manualModeSmoke/forge/run.py'
WORK = 'bee-wander-hive-bearing-release'
PACKAGE = 'com/teamresourceful/resourcefulbees/entity/'
SELECTION = PACKAGE + 'WanderSelectionWitness'
TARGET = PACKAGE + 'BeeWanderTargets.class'
ENTRIES = {SELECTION + '.class', SELECTION + '$1.class'}
FTC = 'farmers-future-delight-1637097'
FORGE = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
PORT = 'resourcefulbees-1.12.2-r62-a7a1f8a8.jar'
RED = 'resourcefulbees-1.12.2-r61-caa22635.jar'
BASE = 'rb-hive-direct-r62-be90cdbe-srg.jar'
PROBE = 'rb-wander-feet-r62-srg.jar'
PINS = {
    PORT: 'a7a1f8a8690e3a541a90194c5517dc4a2736eb5e74ecc3ad78c6e8ca3ef45e01',
    RED: 'caa22635cda33b65e614d510658edc4d6fba97eb7ed2939a359595c0ac5fea86',
    BASE: 'be90cdbe29bfd244ef5f67d9886644e0dad24cd5349f25a081c0816433ffc317',
    'ffd': STOCK['FFD_SHA256'],
    'installer': 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76',
    'mapped': '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38',
    'ffd-mapped': 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7',
    'mapping': 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3',
    'specialsource': '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd',
}


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def sha(path):
    return STOCK['sha'](path, 'sha256')


def pin(path, key):
    path = path.resolve(strict=True)
    require(sha(path) == PINS[key], f'Wrong {key} SHA-256: {path}')
    return path


def jar_entries(path):
    with ZipFile(path) as jar:
        names = [e.filename for e in jar.infolist() if not e.is_dir()]
        require(len(names) == len(set(names)), f'Duplicate JAR entry in {path}')
        return {name: jar.read(name) for name in names}


def archive(out, entries):
    with ZipFile(out, 'x') as jar:
        for name, raw in sorted(entries.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, raw)


def verify_overlay(template, probe):
    replaced, base = jar_entries(probe), jar_entries(template)
    require(ENTRIES <= set(replaced) and set(base) == set(replaced), 'Wrong overlay JAR entries')
    require(all(replaced[n] == base[n] for n in base.keys() - ENTRIES), 'Modified unrelated probe JAR entries')
    require(all(replaced[n] != base[n] for n in ENTRIES), 'An old wander observer class is still present')
    body = replaced[SELECTION + '.class']
    require(all(x in body for x in (b'WANDER_FEET_R62 ', b'func_180425_c', b'func_75250_a', b'func_75249_e'))
            and b'func_179680_a' in replaced[SELECTION + '$1.class'], 'Expected SRG observer and path-request override')


def fresh_directory(parent, name):
    require(re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,39}', name), 'Use a new simple attempt name')
    root = parent / WORK
    root.mkdir(exist_ok=True)
    require(root.resolve(strict=True) == root and root.is_dir()
            and not getattr(root.lstat(), 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
            'Private build root must not be a reparse point')
    out = root / name
    out.mkdir()
    return out


def volatile_env(temp, home):
    env = {k: v for k, v in os.environ.items()
           if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH',
                                'TMP', 'TEMP', 'TMPDIR', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA', 'HOME'}}
    env.update(TMP=str(temp), TEMP=str(temp), TMPDIR=str(temp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home), LOCALAPPDATA=str(home))
    return env


def build(args, v):
    build_root = v / 'port-build/build'
    gradle = args.gradle_home.resolve(strict=True)
    cache = gradle / 'caches/forge_gradle'
    inputs = {
        BASE: pin(v / 'inputs' / BASE, BASE),
        PORT: pin(v / 'inputs' / PORT, PORT),
        RED: pin(v / 'inputs' / RED, RED),
        'ffd': pin(v / f'inputs/maven/curse/maven/{FTC}/9983436/{FTC}-9983436.jar', 'ffd'),
        'mapping': pin(build_root / 'createMcpToSrg/output.tsrg', 'mapping'),
        'mapped': pin(cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE}/forge-{FORGE}.jar', 'mapped'),
        'ffd-mapped': pin(cache / (f'deobf_dependencies/curse/maven/{FTC}/9983436_mapped_snapshot_20171003-1.12/'
                                   f'{FTC}-9983436_mapped_snapshot_20171003-1.12.jar'), 'ffd-mapped'),
        'specialsource': pin(cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar',
                             'specialsource'),
    }
    libs = [inputs['mapped'], inputs['ffd-mapped'], build_root / 'classes/java/main', build_root / 'resources/main',
            *HEADLESS['server_classpath'](gradle, inputs['mapped'])[2:]]
    for lib in libs:
        lib.resolve(strict=True)
    out = fresh_directory((v / 'tmp').resolve(strict=True), args.attempt)
    temp, home, classes, driver, empty = (out / x for x in ('tmp', 'home', 'classes', 'offline', 'empty'))
    for path in (temp, home, classes, driver, empty):
        path.mkdir()
    env = volatile_env(temp, home)
    jdk = args.java_home.resolve(strict=True) / 'bin'
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']
    java = [jdk / 'java.exe', *flags]
    javac = [jdk / 'javac.exe', *(f'-J{x}' for x in flags), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
             '-proc:none', '-sourcepath', empty]

    def cp(*front):
        return os.pathsep.join(map(str, (*front, *libs)))

    def command(name, argv):
        result = subprocess.run(list(map(str, argv)), cwd=out, env=env, stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
        with (out / (name + '.log')).open('xb') as log:
            log.write(result.stdout)
        require(result.returncode == 0, f'{name}: exit {result.returncode}, see {out / (name + ".log")}')
        return result.stdout

    def remap(before, after, name, mapping):
        command(name, [*java, '-cp', cp(inputs['specialsource']), 'net.md_5.specialsource.SpecialSource',
                       '--in-jar', before, '--out-jar', after, '--srg-in', mapping, '--live'])

    require(b'version "1.8.' in command('java-version', [*java, '-version']), 'Use Java 8')
    witness = HERE / 'java' / (SELECTION + '.java')
    offline = HERE / 'offline/OfflineWander.java'
    command('compile-probe', [*javac, '-cp', cp(), '-d', classes, witness])
    command('compile-offline', [*javac, '-cp', cp(classes), '-d', driver, offline])
    raw, part, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-part.jar', PROBE))
    archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    remap(raw, part, 'remap-probe', inputs['mapping'])
    patched = jar_entries(part)
    require(set(patched) == ENTRIES, 'Compile/remap must emit only the two observer classes')
    archive(artifact, {**jar_entries(inputs[BASE]), **patched})
    verify_overlay(inputs[BASE], artifact)

    # SpecialSource 1.8.3 cannot reverse a TSRG file directly. This pinned map has
    # identity class names; swap only member spelling and keep descriptors unchanged.
    backwards = out / 'srg-to-mcp.tsrg'
    with backwards.open('x', encoding='utf-8', newline='\n') as stream:
        for line in inputs['mapping'].read_text(encoding='utf-8').splitlines():
            fields = line.split()
            if not line.startswith('\t'):
                require(len(fields) == 2 and fields[0] == fields[1], f'Unexpected class renaming: {line}')
                stream.write(line + '\n')
            else:
                require(len(fields) in (2, 3), f'Unexpected member mapping: {line}')
                stream.write('\t' + ' '.join((fields[-1], *fields[1:-1], fields[0])) + '\n')
    observations = {}
    for phase, release in (('red', RED), ('green', PORT)):
        frozen = jar_entries(inputs[release])[TARGET]
        require(SELECTION + '.class' not in jar_entries(inputs[release]), 'Release bundles the probe')
        raw_target, mapped_target = (out / f'{phase}-{suffix}.jar' for suffix in ('srg', 'mcp'))
        archive(raw_target, {TARGET: frozen})
        remap(raw_target, mapped_target, f'remap-{phase}', backwards)
        transcript = command(phase, [*java, '-cp', cp(mapped_target, classes, driver),
                                    'com.teamresourceful.resourcefulbees.entity.OfflineWander']).decode('utf-8')
        rows = mapped_rows(transcript, phase)
        observations[phase] = dict(artifact_sha256=PINS[release], srg_class_sha256=digest(frozen),
                                   mapped_class_sha256=digest(jar_entries(mapped_target)[TARGET]), rows=rows)
    proof = dict(scope='mapped_only_srg_class_extract_red_green', not_stock_run=True,
                 inputs_sha256={name: PINS[name] for name in inputs},
                 probe_sha256=sha(artifact), sources_sha256={x.name: sha(x) for x in (witness, offline)},
                 observations=observations)
    with (out / 'offline-evidence.json').open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(proof, stream, indent=2)
        stream.write('\n')
    print(f'{proof["probe_sha256"]}  {artifact}\nOffline mapped RED and GREEN checked: {out / "offline-evidence.json"}')


def check(args, v):
    template = pin(v / 'inputs' / BASE, BASE)
    probe = args.probe.resolve(strict=True)
    require(re.fullmatch(r'[0-9a-f]{64}', args.probe_sha256) and sha(probe) == args.probe_sha256,
            'Wrong pre-frozen SRG sidecar hash')
    verify_overlay(template, probe)
    if args.action == 'run':
        port = pin(v / 'inputs' / PORT, PORT)
        ffd = pin(v / f'inputs/maven/curse/maven/{FTC}/9983436/{FTC}-9983436.jar', 'ffd')
        installer = pin(v / 'inputs/forge-installer.jar', 'installer')
        require(re.fullmatch(r'wander-feet-ffd171-r62[-a-z0-9]{0,36}', args.receipt), 'Use a new R62 witness prefix')
        slot, receipts = v / 'run', v / 'receipts'
        require(slot.resolve(strict=True) == slot and receipts.resolve(strict=True) == receipts,
                'Use the existing validation slot and receipts, not extra roots')
        receipt = receipts / f'{args.receipt}-default.json'
        require(not probe.is_relative_to(slot), 'Staged input must live outside the runtime slot')
        cmd = [sys.executable, '-B', OLD_RUNNER, '--wander-selection', '--phase', 'default', '--receipt', args.receipt,
               '--java', args.java_home / 'bin/java.exe', '--gradle-home', args.gradle_home, '--installer', installer,
               '--port-jar', port, '--ffd-jar', ffd, '--probe-jar', probe, '--scratch', slot, '--receipt-dir', receipts]
        code = subprocess.run(list(map(str, cmd))).returncode
        require(code == 0, f'Existing launcher did not pass; see {receipt}')
        for key, path in ((PORT, port), ('ffd', ffd), ('installer', installer)):
            require(sha(path) == PINS[key], f'Input changed during the witness: {path}')
        require(sha(probe) == args.probe_sha256, 'Sidecar changed during the witness')
    else:
        receipt = args.receipt.resolve(strict=True)
    raw = receipt.read_bytes()
    require(args.action == 'run' or digest(raw) == args.receipt_sha256, 'Wrong archived runtime receipt SHA-256')
    release_receipt(json.loads(raw), port_sha=PINS[PORT], probe_sha=args.probe_sha256, ffd_sha=PINS['ffd'])
    print(f'PASS R62 stock feet-block bearing, 6/6 directed selections; receipt SHA-256 {digest(raw)}: {receipt}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation', required=True, type=Path)
    parser.add_argument('--java-home', type=Path, default=Path(r'C:\Program Files\Java\jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    actions = parser.add_subparsers(dest='action', required=True)
    actions.add_parser('build', help='Offline javac, SRG remap, and mapped R61/R62 RED/GREEN').add_argument('--attempt', required=True)
    for action, note in (('check', 'Cold-check the existing durable receipt'), ('run', 'Explicitly launch the existing private client slot once')):
        sub = actions.add_parser(action, help=note)
        sub.add_argument('--probe', required=True, type=Path)
        sub.add_argument('--probe-sha256', required=True)
        sub.add_argument('--receipt', required=True, type=Path if action == 'check' else str)
        if action == 'check':
            sub.add_argument('--receipt-sha256', required=True)
    args = parser.parse_args()
    try:
        v = args.validation.resolve(strict=True)
        require(not any((p / '.git').exists() for p in (v, *v.parents)) and v.is_dir(), 'Use the external validation root')
        (build if args.action == 'build' else check)(args, v)
    except (OSError, ValueError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    main()
