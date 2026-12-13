#!/usr/bin/env python3
"""Run Sculk growth/catalysts or a wet Anvil write/read pair in the shared Forge slot."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
STOCK = runpy.run_path(str(HERE / '../smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(HERE / '../smoke/tools/runtime_slot.py'))
FORGE = '1.12.2-14.23.5.2859'
FORGE_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
FFD_NAME = 'farmers-future-delight-9983436.jar'
DEFAULT_RECEIPT = 'sculk-ffd171-release.json'
PHASES = (f'fml-loaded:1.7.1:{FFD_NAME}', 'world-started', 'wet-growth-complete', 'native-catalyst-started')
PROBE = 'com.teamresourceful.resourcefulbees.smoke.growth'
ANVIL = 'com.teamresourceful.resourcefulbees.smoke.anvil'
TWEAKERS = {PROBE: 'SculkGrowthTweaker', ANVIL: 'SculkAnvilTweaker'}
LANES = {'pollination-only', 'nearest', 'inclusive-eight', 'outside-nine'}


def sha(path):
    return STOCK['sha'](path, 'sha256')


def server_classpath(cache, probe):
    forge = STOCK['cached_jar'](cache, f'net.minecraftforge/forge/{FORGE}', f'forge-{FORGE}-universal.jar')
    server = (cache / 'caches/forge_gradle/mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar')
    if sha(forge) != FORGE_SHA or sha(server) != SERVER_SHA:
        raise ValueError('Wrong pinned Forge universal or stock 1.12.2 server')
    with ZipFile(forge) as jar:
        manifest = jar.read('META-INF/MANIFEST.MF').decode('utf-8').replace('\r\n ', '')
    entries = next(line.split(': ', 1)[1].split() for line in manifest.splitlines() if line.startswith('Class-Path: '))
    classpath = [probe, forge, server]
    for entry in entries:
        if entry == 'minecraft_server.1.12.2.jar':
            continue
        parts = Path(entry).parts
        if parts[0] != 'libraries' or len(parts) < 5:
            raise ValueError(f'Unexpected Forge library: {entry}')
        coordinate = '/'.join(('.'.join(parts[1:-3]), *parts[-3:-1]))
        classpath.append(STOCK['cached_jar'](cache, coordinate, parts[-1]))
    return classpath


def launch(java, cmd, profile, env, log, state):
    version = subprocess.run([str(java), f'-Djava.io.tmpdir={env["TMP"]}', '-version'], cwd=profile,
                             env=env, capture_output=True, timeout=20)
    if version.returncode or b'version "1.8.' not in version.stderr:
        raise ValueError('Use Java 8')
    with log.open('wb') as output:
        state['launch_attempted'] = True
        with subprocess.Popen(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=output,
                stderr=subprocess.STDOUT, creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0)) as process:
            try:
                return process.wait(timeout=240)
            finally:
                try:
                    if process.poll() is None:
                        process.kill()
                        process.wait()
                finally:
                    state['child_exit_confirmed'] = process.returncode is not None


def publish_receipt(slot, receipt, proof):
    draft = slot / 'receipt.json'
    with draft.open('x', encoding='utf-8', newline='\n') as output:
        json.dump(proof, output, indent=2)
        output.write('\n')
        output.flush()
        os.fsync(output.fileno())
    receipt.hardlink_to(draft)


def receipt_name(value):
    if not re.fullmatch(r'[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a simple .json filename, not a path')
    return value


def read_evidence(profile):
    events = {kind: [] for kind in ('phase', 'growth', 'substrate', 'catalyst', 'failure')}
    path = profile / 'sculk-growth-evidence.tsv'
    if not path.is_file():
        return events
    for line in path.read_text(encoding='utf-8').splitlines():
        kind, tab, message = line.partition('\t')
        if not tab or kind not in events or not message or '\t' in message:
            raise ValueError('Malformed Sculk probe transcript')
        events[kind].append(message)
    return events


def collect_proof(profile, log, status, error, hashes):
    result = None
    events = None
    try:
        verdict = profile / 'sculk-growth-result.txt'
        result = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else None
        events = read_evidence(profile)
    except (OSError, UnicodeError, ValueError) as ex:
        error = error or f'{type(ex).__name__}: {ex}'
    events = events or {kind: [] for kind in ('phase', 'growth', 'substrate', 'catalyst', 'failure')}
    phases = events['phase']
    lanes = Counter(line.partition(':')[0] for line in events['catalyst'])
    clean = not any((profile / path).exists() for path in ('eula.txt', 'server.properties'))
    passed = (error is None and status == 0 and result == 'PASS' and phases == list(PHASES)
              and lanes == Counter(LANES) and not events['failure'] and clean)
    return {
        'schema': 2, 'passed': passed, 'exit': status, 'error': error, 'result': result,
        'phases': phases, 'fml_loaded': PHASES[0] in phases, 'world_started': PHASES[1] in phases,
        'wet_growth_complete': 'wet-growth-complete' in phases,
        'native_catalyst_started': 'native-catalyst-started' in phases, 'no_eula_or_server_properties': clean,
        'sha256': hashes, 'catalyst_cases': events['catalyst'], 'probe_failures': events['failure'],
        'substrate_and_growth': [f'[sculk {kind}] {message}' for kind in ('substrate', 'growth') for message in events[kind]],
        'log_tail': SLOT['log_tail'](log) if not passed else None,
    }


def wet_anvil(java, cmd, profile, env, slot, hashes, states):
    phases = {}
    fields = {'write': {'pollinated-tick'}, 'read': {'cursor-delay-after-tick', 'restored-water-level'}}
    for phase in ('write', 'read'):
        state = {'launch_attempted': False, 'child_exit_confirmed': False}
        states.append(state)
        log = slot / f'forge-{phase}.log'
        phase_cmd = cmd[:1] + [f'-Dresourcefulbees.sculkAnvilSmoke={phase}'] + cmd[1:]
        code, error, result, evidence = None, None, None, {}
        try:
            code = launch(java, phase_cmd, profile, env, log, state)
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
            error = f'{type(ex).__name__}: {ex}'
        try:
            verdict = profile / f'sculk-anvil-{phase}-result.txt'
            result = verdict.read_text(encoding='utf-8').strip() if verdict.is_file() else None
            transcript = profile / f'sculk-anvil-{phase}-evidence.tsv'
            if transcript.is_file():
                for line in transcript.read_text(encoding='utf-8').splitlines():
                    key, tab, value = line.partition('\t')
                    if not tab or not value or key in evidence:
                        raise ValueError(f'Malformed {phase} transcript')
                    evidence[key] = value
        except (OSError, UnicodeError, ValueError) as ex:
            error = error or f'{type(ex).__name__}: {ex}'
        passed = (error is None and code == 0 and state['child_exit_confirmed'] and result == 'PASS'
                  and evidence.keys() == {'ffd', 'jvm', 'bee', 'cursor', 'wet-faces'} | fields[phase]
                  and evidence['ffd'] == f'1.7.1:{FFD_NAME}')
        phases[phase] = {**state, 'passed': passed, 'exit': code, 'error': error, 'result': result,
                         'evidence': evidence, 'log_tail': SLOT['log_tail'](log) if not passed else None}
        if not passed:
            break  # Never read from an incomplete save, or while the writer might still be alive.
    wrote = phases['write']['evidence']
    read = phases.get('read', {}).get('evidence', {})
    clean = not any((profile / path).exists() for path in ('eula.txt', 'server.properties'))
    world = profile / 'sculk-wet-anvil-world'
    saved = (world / 'level.dat').is_file() and (world / 'region/r.0.0.mca').is_file()
    same_saved_bee = (phases['write']['passed'] and phases.get('read', {}).get('passed', False)
                      and wrote['bee'] == read['bee'] and wrote['cursor'] == read['cursor']
                      and wrote['jvm'] != read['jvm'] and wrote['wet-faces'] == read['wet-faces']
                      and read['cursor-delay-after-tick'] == read['restored-water-level'] == '0')
    return {'schema': 2, 'wet_anvil': True, 'passed': same_saved_bee and clean and saved,
            'world_saved': saved, 'same_saved_bee': same_saved_bee, 'no_eula_or_server_properties': clean,
            'sha256': hashes, 'phases': phases}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'port-jar', 'probe-jar', 'ffd-jar', 'scratch'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--wet-anvil', action='store_true', help='write and reopen a wet vein and its in-flight bee cursor')
    parser.add_argument('--receipt-name', type=receipt_name,
                        help='new JSON basename under the sibling receipts directory; existing files are never overwritten')
    args = parser.parse_args()
    scratch = args.scratch.resolve(strict=True)
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / (args.receipt_name or ('sculk-wet-anvil-ffd171.json' if args.wet_anvil else DEFAULT_RECEIPT))
    if receipt.exists() or receipt.is_symlink():
        parser.error(f'Receipt already exists: {receipt}. Supply a new --receipt-name.')
    java, cache, port, probe, ffd = (v.resolve(strict=True) for v in
            (args.java, args.gradle_home, args.port_jar, args.probe_jar, args.ffd_jar))
    if sha(ffd) != FFD_SHA:
        raise ValueError("Use the original Farmer's Future Delight 1.7.1 file 9983436")
    package = ANVIL if args.wet_anvil else PROBE
    tweaker = f'{package}.launch.{TWEAKERS[package]}'
    probe_class = package.replace('.', '/') + ('/SculkAnvilProbe.class' if args.wet_anvil else '/SculkGrowthProbe.class')
    with ZipFile(port) as release, ZipFile(probe) as witness:
        if any(v.startswith(('xy177/', PROBE.replace('.', '/') + '/', ANVIL.replace('.', '/') + '/'))
               for v in release.namelist()):
            raise ValueError('Release bundled FFD or the probe')
        bee = release.read('com/teamresourceful/resourcefulbees/entity/EntityResourcefulBee.class')
        if b'func_70636_d' not in bee or b'func_175656_a' not in witness.read(probe_class):
            raise ValueError('Build separate SRG production and probe JARs')
        witness.getinfo(tweaker.replace('.', '/') + '.class')
    classpath = server_classpath(cache, probe)
    receipts.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    states = []
    published = False
    try:
        profile, tmp, home = (slot / name for name in ('profile', 'tmp', 'home'))
        mods = profile / 'mods'
        mods.mkdir(parents=True)
        tmp.mkdir()
        home.mkdir()
        staged = (STOCK['stage'](port, mods, 'resourcefulbees-port.jar'),
                  STOCK['stage'](ffd, mods, FFD_NAME, reuse_input=True))
        hashes = {name.name: sha(name) for name in staged}
        if hashes != {staged[0].name: sha(port), FFD_NAME: FFD_SHA}:
            raise ValueError('Staged input mismatch')
        fixture = profile / 'config/resourcefulbees/bees/Sculk Smoke.json'
        fixture.parent.mkdir(parents=True)
        fixture.write_bytes((HERE / 'fixtures/Sculk Smoke.json').read_bytes())
        env = {k: v for k, v in os.environ.items() if k.upper() not in
               {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), USERPROFILE=str(home),
                   APPDATA=str(home), LOCALAPPDATA=str(home))
        cmd = [str(java), '-Xmx1500m', '-Djava.awt.headless=true', '-Djava.net.useSystemProxies=false',
               '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
               f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               '-Drb.sculkAnvil.release=true' if args.wet_anvil else '-Drb.sculkGrowth.release=true',
               '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
               '--tweakClass', tweaker, '--gameDir', str(profile)]
        hashes.update(probe=sha(probe), forge=FORGE_SHA, minecraft_server=SERVER_SHA)
        if args.wet_anvil:
            proof = wet_anvil(java, cmd, profile, env, slot, hashes, states)
        else:
            log = slot / 'forge.log'
            status, error = None, None
            state = {'launch_attempted': False, 'child_exit_confirmed': False}
            states.append(state)
            try:
                status = launch(java, cmd, profile, env, log, state)
            except (OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt) as ex:
                error = f'{type(ex).__name__}: {ex}'
            proof = collect_proof(profile, log, status, error, hashes)
        children = [state for state in states if state['launch_attempted']]
        exited = bool(children) and all(state['child_exit_confirmed'] for state in children)
        proof.update(launch_attempted=bool(children), child_exit_confirmed=exited,
                     runtime={'path': str(slot), 'policy': 'discard_after_receipt' if not children or exited else 'retain'})
        publish_receipt(slot, receipt, proof)
        published = True
    finally:
        children = [state for state in states if state['launch_attempted']]
        if not children or (published and all(state['child_exit_confirmed'] for state in children)):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept unpublished diagnostics or unconfirmed JVM at {slot}')
    print(f"{'PASS' if proof['passed'] else 'FAIL'}: {receipt}")
    return 0 if proof['passed'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
