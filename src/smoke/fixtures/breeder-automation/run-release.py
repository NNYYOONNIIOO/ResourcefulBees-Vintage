"""Run only the breeder witness from the existing beepediaLocalSrgProbeJar."""

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile, ZIP_DEFLATED


SHARED = runpy.run_path(str(Path(__file__).resolve().parent.parent / 'beepedia-zh-cn/run-release.py'))
SLOT, STOCK, sha = (SHARED[key] for key in ('SLOT', 'STOCK', 'sha'))
BASE = 'com/teamresourceful/resourcefulbees/'
ENTRY = BASE + 'smoke/BeeBreederProbe.class'
SCHEMA = 'breeder-automation/v1'
ANVIL_SCHEMA = 'breeder-anvil/v1'
ANVIL_WORLD = 'BreederAnvilFixture'
RESULT = 'breeder-automation-result.json'
HOPPERS = {'down': [0, 1], **dict.fromkeys(('up', 'north', 'south', 'west', 'east'), [2, 1])}
ERRORS = (BadZipFile, KeyError, OSError, ValueError, subprocess.TimeoutExpired, KeyboardInterrupt)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_inputs(args):
    paths = {key: path.resolve(strict=True) for key, path in {
        'java': args.java, 'gradle_home': args.gradle_home, 'installer': args.installer,
        'port': args.port_jar, 'ffd': args.ffd_jar, 'sidecar': args.probe_jar, 'launcher': SHARED['LAUNCHER'],
    }.items()}
    STOCK['pinned_ffd'](paths['ffd'])
    hashes = {key: sha(path) for key, path in paths.items() if key != 'gradle_home'}
    require(hashes['port'] == args.expected_port_sha256, f"Unexpected release hash: {hashes['port']}")
    require(hashes['installer'] == SHARED['PROFILE']['FORGE_SHA'], 'Expected the pinned Forge 2859 installer')
    with ZipFile(paths['port']) as port, ZipFile(paths['sidecar']) as sidecar:
        entries = set(port.namelist())
        require(ENTRY not in entries and not any(name.startswith('xy177/') for name in entries),
                'Production JAR must not bundle the probe or FFD')
        require(b'func_73660_a' in port.read(BASE + 'breeder/TileBreeder.class'), 'Expected SRG production TileBreeder')
        # The one class has no nested classes or assets. Keep the existing Coal/Beepedia mods out of this run.
        require(sidecar.namelist().count(ENTRY) == 1, 'Rebuild the existing beepediaLocalSrgProbeJar with BeeBreederProbe')
        probe = sidecar.read(ENTRY)
        require(all(symbol in probe for symbol in (b'func_71371_a', b'func_82737_E', SCHEMA.encode())),
                'Expected the stock SRG BeeBreederProbe, not the mapped sidecar')
        if args.anvil:
            require(all(symbol in probe for symbol in (ANVIL_SCHEMA.encode(), b'func_74796_a', b'func_76704_a',
                                                        b'field_73010_i', b'vanilla_stop_observed')),
                    'Rebuild the SRG BeeBreederProbe with the Anvil shutdown fix')
    return paths, hashes, probe


def validate(game, run_id):
    expected = dict(schema=SCHEMA, run_id=run_id, forge='14.23.5.2859', ffd='1.7.1',
                    java='1.8.0_202', port='resourcefulbees-port.jar', child='minecraft:diamond')
    require(isinstance(game, dict) and game.get('schema') == SCHEMA and game.get('run_id') == run_id,
            'Missing or stale breeder result')
    require(game.get('status') == 'PASS', f"{game.get('stage', 'probe')}: {game.get('error', 'missing PASS')}")
    require(all(game.get(key) == value for key, value in expected.items()), 'Wrong release identity or child')
    warm, before, after = (game.get(key) for key in ('warm_start', 'before_tick', 'after_tick'))
    require(all(type(tick) is int for tick in (warm, before, after)) and warm >= 0
            and before == warm + 130 and after == before + 1, 'Wrong natural world tick interval')

    def row(actual, wanted):
        return isinstance(actual, list) and actual == wanted and all(type(value) is int for value in actual)

    for key, wanted in (('reopened_timers', [130, 40, 200, 200]), ('first_tick_timers', [0, 0, 100, 0]),
                        ('remaining_inputs', [2, 1, 0, 4, 2, 1])):
        require(row(game.get(key), wanted), f"Wrong {key}: {game.get(key)!r}")
    sides = game.get('hoppers')
    require(game.get('hopper_breeder_unchanged') is True and isinstance(sides, dict) and sides.keys() == HOPPERS.keys()
            and all(row(sides[key], wanted) for key, wanted in HOPPERS.items()), 'Wrong hopper or chest control result')


def exact_row(actual, wanted):
    return isinstance(actual, list) and actual == wanted and all(type(value) is int for value in actual)


def validate_anvil(game, phase, run_id, writer=None):
    identity = dict(schema=ANVIL_SCHEMA, phase=phase, run_id=run_id, forge='14.23.5.2859', ffd='1.7.1',
                    java='1.8.0_202', port='resourcefulbees-port.jar')
    require(isinstance(game, dict) and all(game.get(key) == value for key, value in identity.items()),
            f'{phase}: wrong, missing or stale game proof')
    require(game.get('status') == 'PASS' and 'error' not in game,
            f"{phase}/{game.get('stage', 'probe')}: {game.get('error', 'missing PASS')}")
    started, pos, saved = (game.get(key) for key in ('jvm_started_at_ms', 'pos', 'saved_tick'))
    require(type(started) is int and started > 0 and type(saved) is int and saved > 0, f'{phase}: missing JVM or world clock')
    require(isinstance(pos, list) and len(pos) == 3 and all(type(value) is int for value in pos)
            and abs(pos[0]) < 30000000 and abs(pos[2]) < 30000000
            and pos[0] % 16 == 4 and pos[1] == 96 and pos[2] % 16 == 11, f'{phase}: wrong breeder position')
    if phase == 'write':
        require(game.get('vanilla_stop_observed') is True, 'Writer did not complete the vanilla stop lifecycle')
        start = game.get('warm_start')
        require(type(start) is int and 0 <= start and 130 <= saved - start < 400, 'Wrong nonzero writer tick interval')
        age = saved - start
        require(exact_row(game.get('saved_timers'), [age, age - 90, 400, 500])
                and game.get('saved_inventory_verified') is True, 'Writer did not save both work rows and their inputs')
        return
    require(started > writer['jvm_started_at_ms'] and pos == writer['pos'] and saved == writer['saved_tick'],
            'Cold reader does not match the saved world or was not a new JVM')
    before, after = game.get('before_tick'), game.get('after_tick')
    require(type(before) is int and type(after) is int and (before, after) == (saved, saved + 1),
            'Not the first natural tick after reopening')
    for key, want in (('anvil_timers', writer['saved_timers']), ('reopened_timers', writer['saved_timers']),
                      ('first_tick_timers', [0, 0, 100, 0]), ('remaining_inputs', [2, 1, 0, 4, 2, 1])):
        require(exact_row(game.get(key), want), f'Cold reader: wrong {key}: {game.get(key)!r}')
    require(game.get('child') == 'minecraft:diamond'
            and all(game.get(key) is True for key in ('anvil_inventory_verified', 'reopened_inventory_verified',
                                                     'first_tick_inventory_verified')), 'Wrong child or inventory in cold reader')


def anvil_hashes(profile, writer):
    save = profile / 'saves' / ANVIL_WORLD
    x, _, z = writer['pos']
    level, region = save / 'level.dat', save / 'region' / f'r.{x >> 9}.{z >> 9}.mca'
    require(all(path.is_file() and not path.is_symlink() for path in (level, region)), 'Missing writer level.dat or Anvil region')
    size = region.stat().st_size
    require(level.stat().st_size > 0 and size > 8192 and size % 4096 == 0, 'Empty or incomplete writer Anvil files')
    return {path.relative_to(save).as_posix(): sha(path) for path in (level, region)}


def anvil_phase(root, paths, hashes, proof, phase):
    profile = root / 'client'
    request = profile / '.rb-breeder-anvil'
    verdict = profile / f'breeder-anvil-{phase}-result.json'
    suffix = '' if phase == 'write' else '-read'
    desktop = root / f'desktop{suffix}.txt'
    log = root / f'client{suffix}.log'
    state = proof['phases'][phase] = dict(launch_attempted=False, launcher_exit=None, jvm_exit=None,
                                        child_exit_confirmed=False, game=None)
    require(not verdict.exists(), f'{phase}: stale result file')
    with request.open('x' if phase == 'write' else 'w', encoding='ascii', newline='\n') as stream:
        stream.write(f"{phase} {proof['run_id']}\n")
    try:
        if phase == 'write':
            state.update(dict.fromkeys(('beecon_tooltips', 'localized_shell', 'lore', 'trait_labels'), False))
            SHARED['launch'](root, paths, hashes, state)
        else:
            # Reuse the same exact stock launcher spec and installed mods; only the phase request changes.
            env = {key: value for key, value in os.environ.items()
                   if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
            with desktop.open('xb') as witness:
                state['launch_attempted'] = True
                state['launcher_exit'] = subprocess.run(
                    [sys.executable, '-B', str(paths['launcher']), str(root / 'spec.json'), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=witness, stderr=subprocess.STDOUT,
                    timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode
    finally:
        witness = (SLOT['log_tail'](desktop) or '').replace('\r\n', '\n')
        state['jvm_exit'] = SHARED['confirmed_exit'](witness, state['launcher_exit'])
        state['child_exit_confirmed'] = state['jvm_exit'] is not None
        state['desktop_witness'] = witness or None
    state['pid'] = require_anvil_exit(state, witness, phase)
    with verdict.open('rb') as stream:
        raw = stream.read(16385)
    require(len(raw) <= 16384, f'{phase}: oversized game proof')
    state['game'] = json.loads(raw)
    return state['game']


def require_anvil_exit(state, witness, phase):
    require(state['child_exit_confirmed'], f'{phase}: private JVM exit not confirmed')
    require(state['launcher_exit'] == state['jvm_exit'] == 0, f'{phase}: launcher or JVM failed')
    pid = re.search(r'^Private child PID: ([1-9]\d*)$', witness, re.MULTILINE)
    return int(pid[1])  # confirmed_exit already checks the private child PID line.


def run_anvil(root, paths, hashes, proof):
    profile = root / 'client'
    writer = anvil_phase(root, paths, hashes, proof, 'write')
    validate_anvil(writer, 'write', proof['run_id'])
    proof['written_world'] = anvil_hashes(profile, writer)
    proof['launch_spec_sha256'] = sha(root / 'spec.json')
    for key, name in (('port', 'resourcefulbees-port.jar'), ('ffd', STOCK['FFD_FILE']), ('probe', 'beepedia-smoke.jar')):
        require(sha(profile / 'mods' / name) == hashes[key], f'Writer-to-reader staged input changed: {name}')
    require(anvil_hashes(profile, writer) == proof['written_world'] and sha(root / 'spec.json') == proof['launch_spec_sha256'],
            'Writer-to-reader save or launch spec changed')
    reader = anvil_phase(root, paths, hashes, proof, 'read')
    validate_anvil(reader, 'read', proof['run_id'], writer)
    require(proof['phases']['read']['pid'] != proof['phases']['write']['pid'], 'Cold reader reused the writer PID')


def run(args, paths, hashes, probe):
    scratch = args.scratch.resolve(strict=True)
    require(not any((parent / '.git').exists() for parent in (scratch, *scratch.parents)), 'Use the existing validation run parent outside Git')
    if args.anvil:
        require(os.name == 'nt' and scratch.name == 'run' and scratch.parent.name == 'forge-validation',
                'Anvil mode needs Windows and the existing forge-validation/run parent')
    receipts = SLOT['receipt_directory'](scratch, None)
    receipt = receipts / args.receipt_name
    evidence = receipt.with_name(receipt.stem + '-evidence')

    def require_new_receipt():
        require(not any(path.exists() or path.is_symlink() for path in (receipt, evidence)), 'Choose a new receipt name')

    require_new_receipt()
    receipts.mkdir(exist_ok=True)
    root, identity = SLOT['reserve_runtime'](scratch)
    profile = root / 'client'
    verdict = profile / RESULT
    run_id = uuid4().hex
    proof = dict(status='FAIL', launch_attempted=False, launcher_exit=None, jvm_exit=None, child_exit_confirmed=False,
                 input_sha256=hashes, run_id=run_id, slot=str(root), scope=SCHEMA, diagnostics={})
    # The inherited launcher uses its normal stock GUI profile, but only our filtered @Mod runs.
    proof.update(dict.fromkeys(('beecon_tooltips', 'localized_shell', 'lore', 'trait_labels'), False))
    if args.anvil:
        proof = dict(status='FAIL', scope=ANVIL_SCHEMA, run_id=run_id, slot=str(root), input_sha256=hashes,
                     phases={}, diagnostics={})

    def phases():
        return proof['phases'].values() if args.anvil else (proof,)

    published = False
    try:
        require_new_receipt()
        try:
            paths['probe'] = root / 'breeder-only.jar'
            with ZipFile(paths['probe'], 'x', ZIP_DEFLATED) as isolated:
                isolated.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\n\r\n')
                isolated.writestr(ENTRY, probe)
            hashes['probe'] = sha(paths['probe'])
            profile.mkdir()
            if args.anvil:
                run_anvil(root, paths, hashes, proof)
            else:
                (profile / '.rb-breeder-automation').write_text(run_id + '\n', encoding='ascii')
                SHARED['launch'](root, paths, hashes, proof)
                desktop = (SLOT['log_tail'](root / 'desktop.txt') or '').replace('\r\n', '\n')
                proof['jvm_exit'] = SHARED['confirmed_exit'](desktop, proof['launcher_exit'])
                proof['child_exit_confirmed'] = proof['jvm_exit'] is not None
                require(proof['child_exit_confirmed'], 'Private JVM exit not confirmed')
                require(proof['launcher_exit'] == proof['jvm_exit'] == 0, 'Stock launcher or JVM did not exit cleanly')
                with verdict.open('rb') as stream:
                    raw = stream.read(16385)
                require(len(raw) <= 16384, 'Oversized breeder proof')
                proof['game'] = json.loads(raw)
                validate(proof['game'], run_id)
            proof['status'] = 'PASS'
        except ERRORS as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        safe = all(not row['launch_attempted'] or row['child_exit_confirmed'] for row in phases())
        candidates = (root / 'desktop.txt', root / 'client.log', verdict)
        if args.anvil:
            candidates += (root / 'desktop-read.txt', root / 'client-read.log',
                           profile / 'breeder-anvil-write-result.json', profile / 'breeder-anvil-read-result.json')
        logs = [path for path in candidates if path.is_file()] if safe else []
        SHARED['publish'](root, receipt, proof, [], logs)
        published = True
    finally:
        launched = [row for row in phases() if row['launch_attempted']]
        if not launched or (published and all(row['child_exit_confirmed'] for row in launched)):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained unconfirmed or unpublished runtime: {root}', file=sys.stderr)
    print(f"{proof['status']}: {receipt}")
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--expected-port-sha256', required=True, type=str.lower)
    parser.add_argument('--scratch', type=Path, help='existing shared validation run directory')
    parser.add_argument('--receipt-name', help='new .json basename under the sibling receipts directory')
    parser.add_argument('--anvil', action='store_true', help='only run the two-JVM Anvil case, not the R53 hoppers')
    parser.add_argument('--preflight', action='store_true', help='only validate archive inputs; do not reserve or launch anything')
    args = parser.parse_args()
    if not re.fullmatch(r'[0-9a-f]{64}', args.expected_port_sha256):
        parser.error('Expected a 64-digit release SHA-256')
    if not args.preflight and (not args.scratch or not re.fullmatch(r'[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,95}\.json', args.receipt_name or '')):
        parser.error('Live mode requires --scratch and a simple --receipt-name')
    try:
        paths, hashes, probe = read_inputs(args)
        if args.preflight:
            print(json.dumps({'scope': ANVIL_SCHEMA if args.anvil else SCHEMA, 'input_sha256': hashes}, indent=2))
            return 0
        return run(args, paths, hashes, probe)
    except ERRORS as error:
        parser.exit(2, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
