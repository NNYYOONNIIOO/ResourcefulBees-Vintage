"""Build and cold-check the b8a0f095 handoff sidecar; only the main window uses run."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

import probe as stock
from handoff_contract import release_receipt, require

ORIGINAL = stock.ENTRIES
OVERLAY = {stock.SELECTION + '.class', stock.SELECTION + '$Flight.class'}
PROBE = 'rb-wander-handoff-srg.jar'
FFD_RELATIVE = f'inputs/maven/curse/maven/{stock.FTC}/9983436/{stock.FTC}-9983436.jar'
SHA256 = re.compile(r'[0-9a-f]{64}')


def exact_dir(root, name):
    p = root / name
    require(p.resolve(strict=True) == p and p.is_dir(), f'Use the existing validation {name} directory')
    return p


def verify_overlay(template, artifact):
    base, modified = stock.jar_entries(template), stock.jar_entries(artifact)
    kept = base.keys() - ORIGINAL
    require(ORIGINAL <= base.keys() and modified.keys() == kept | OVERLAY,
            'Only the existing witness should be replaced')
    require(all(modified[name] == base[name] for name in kept), 'An unrelated sidecar entry changed')
    body, flight = (modified[stock.SELECTION + suffix] for suffix in ('.class', '$Flight.class'))
    require(b'WANDER_HANDOFF ' in body and all(name in flight for name in
            (b'func_75774_a', b'func_75505_d', b'func_75873_e', b'func_75501_e', b'func_191986_a')),
            'Expected the SRG handoff observer and mapped selector, navigator, node, and travel calls')


def build(args, v):
    gradle = args.gradle_home.resolve(strict=True)
    cache = gradle / 'caches/forge_gradle'
    built = v / 'port-build/build'  # Read only; this source set is not a Gradle task.
    forge = stock.FORGE
    template = stock.pin(v / 'inputs' / stock.BASE, stock.BASE)
    stock.pin(v / FFD_RELATIVE, 'ffd')
    mapped = stock.pin(cache / f'minecraft_user_repo/net/minecraftforge/forge/{forge}/forge-{forge}.jar', 'mapped')
    ffd_mapped = stock.pin(cache / (f'deobf_dependencies/curse/maven/{stock.FTC}/9983436_mapped_snapshot_20171003-1.12/'
                                    f'{stock.FTC}-9983436_mapped_snapshot_20171003-1.12.jar'), 'ffd-mapped')
    mapping = stock.pin(built / 'createMcpToSrg/output.tsrg', 'mapping')
    special = stock.pin(cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar', 'specialsource')
    dev = (built / 'libs/resourcefulbees-1.12.2-0.1.0-dev.jar').resolve(strict=True)
    libs = [mapped, ffd_mapped, dev, *stock.HEADLESS['server_classpath'](gradle, mapped)[2:]]
    out = stock.fresh_directory(exact_dir(v, 'tmp'), 'handoff-' + args.attempt)
    temp, home, classes, empty = (out / name for name in ('tmp', 'home', 'classes', 'empty'))
    for path in (temp, home, classes, empty):
        path.mkdir()
    env = stock.volatile_env(temp, home)
    jdk = args.java_home.resolve(strict=True) / 'bin'
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', '-Dfile.encoding=UTF-8']

    def cp(*front):
        return os.pathsep.join(map(str, (*front, *libs)))

    def command(name, argv):
        log = out / (name + '.log')
        with log.open('xb') as stream:
            result = subprocess.run(list(map(str, argv)), cwd=out, env=env, stdin=subprocess.DEVNULL,
                                    stdout=stream, stderr=subprocess.STDOUT, timeout=90)
        require(result.returncode == 0, f'{name}: exit {result.returncode}, see {log}')
        return log.read_bytes()

    java = [jdk / 'java.exe', *flags]
    javac = [jdk / 'javac.exe', *(f'-J{flag}' for flag in flags), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
             '-proc:none', '-sourcepath', empty]
    require(b'version "1.8.' in command('java-version', [*java, '-version']), 'Use Java 8')
    witness = stock.HERE / 'handoff/java' / (stock.SELECTION + '.java')
    command('compile-probe', [*javac, '-cp', cp(), '-d', classes, witness])
    mcp, srg, artifact = (out / name for name in ('observer-mcp.jar', 'observer-srg.jar', PROBE))
    stock.archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    command('remap-probe', [*java, '-cp', cp(special), 'net.md_5.specialsource.SpecialSource', '--in-jar', mcp,
                            '--out-jar', srg, '--srg-in', mapping, '--live'])
    observer = stock.jar_entries(srg)
    require(observer.keys() == OVERLAY, 'Compile/remap produced unexpected classes')
    stock.archive(artifact, {**{name: raw for name, raw in stock.jar_entries(template).items() if name not in ORIGINAL},
                             **observer})
    verify_overlay(template, artifact)
    print(f'{stock.sha(artifact)}  {artifact}\nOffline SRG sidecar built (not a runtime receipt).')


def pinned(path, expected):
    path = path.resolve(strict=True)
    require(SHA256.fullmatch(expected) and stock.sha(path) == expected, f'Wrong SHA-256: {path}')
    return path


def verify_receipt(args, receipt):
    raw = receipt.read_bytes()
    digest = stock.digest(raw)
    if args.action == 'check':
        require(SHA256.fullmatch(args.receipt_sha256) and digest == args.receipt_sha256, 'Wrong archived receipt SHA-256')
    release_receipt(json.loads(raw), port_sha=args.port_sha256, probe_sha=args.probe_sha256, ffd_sha=stock.PINS['ffd'])
    print(f'PASS controlled native WANDER handoff 2/2; receipt SHA-256 {digest}: {receipt}')


def run(args, v):
    slot, receipts = (exact_dir(v, name) for name in ('run', 'receipts'))
    require(re.fullmatch(r'wander-handoff-ffd171-[a-z0-9][a-z0-9._-]{0,34}', args.receipt), 'Use a new handoff receipt prefix')
    port = pinned(args.port, args.port_sha256)
    artifact = pinned(args.probe, args.probe_sha256)
    require(not any(p.is_relative_to(slot) for p in (port, artifact)), 'Do not store test inputs in the shared runtime slot')
    with ZipFile(port) as release:
        require(stock.SELECTION + '.class' not in release.namelist(), 'The production input must not contain the probe')
    template = stock.pin(v / 'inputs' / stock.BASE, stock.BASE)
    verify_overlay(template, artifact)
    ffd = stock.pin(v / FFD_RELATIVE, 'ffd')
    installer = stock.pin(v / 'inputs/forge-installer.jar', 'installer')
    cmd = [sys.executable, '-B', stock.OLD_RUNNER, '--wander-selection', '--phase', 'default', '--receipt', args.receipt,
           '--java', args.java_home / 'bin/java.exe', '--gradle-home', args.gradle_home, '--installer', installer,
           '--port-jar', port, '--ffd-jar', ffd, '--probe-jar', artifact, '--scratch', slot, '--receipt-dir', receipts]
    receipt = receipts / f'{args.receipt}-default.json'
    require(subprocess.run(list(map(str, cmd))).returncode == 0, f'Existing single-slot launcher failed; see {receipt}')
    verify_receipt(args, receipt)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--validation', type=Path, help='existing forge-validation root, required for build and run')
    parser.add_argument('--java-home', type=Path, default=Path(r'C:\Program Files\Java\jdk1.8.0_202'))
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    actions = parser.add_subparsers(dest='action', required=True)
    actions.add_parser('build', help='offline javac plus SRG remap, no Gradle').add_argument('--attempt', required=True)
    for action in ('run', 'check'):
        sub = actions.add_parser(action)
        sub.add_argument('--port-sha256', required=True)
        sub.add_argument('--probe-sha256', required=True)
        sub.add_argument('--receipt', required=True, type=Path if action == 'check' else str)
        if action == 'run':
            sub.add_argument('--port', required=True, type=Path)
            sub.add_argument('--probe', required=True, type=Path)
        else:
            sub.add_argument('--receipt-sha256', required=True)
    args = parser.parse_args()
    try:
        if args.action == 'check':
            require(all(SHA256.fullmatch(p) for p in (args.port_sha256, args.probe_sha256)), 'Use independent artifact SHA-256 pins')
            verify_receipt(args, args.receipt.resolve(strict=True))
        else:
            require(args.validation is not None, 'Specify --validation for build or run')
            v = args.validation.resolve(strict=True)
            require(v.is_dir() and not any((p / '.git').exists() for p in (v, *v.parents)), 'Use the existing external validation root')
            (build if args.action == 'build' else run)(args, v)
    except (OSError, ValueError, KeyError, TypeError, OverflowError, BadZipFile, subprocess.SubprocessError) as exc:
        parser.exit(1, f'{type(exc).__name__}: {exc}\n')


if __name__ == '__main__':
    main()
