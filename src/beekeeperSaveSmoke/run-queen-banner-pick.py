"""Use the stock SRG client for the manual or unattended queen banner pick witness."""

import argparse
import json
from pathlib import Path
import os
import re
import runpy
import shutil
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

SRC = Path(__file__).resolve().parents[1]
STOCK = runpy.run_path(str(SRC / 'smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(SRC / 'smoke/tools/runtime_slot.py'))
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
TRADE = 'com/teamresourceful/resourcefulbees/trade/'
PROBE = 'com/teamresourceful/resourcefulbees/smoke/beekeepersave/QueenBeeBannerPickProbe.class'
RESULT = 'queen-banner-pick.json'
PRIVATE = SRC / 'smoke/tools/win_private_desktop.py'
BANNER = 'minecraft:banner'
QUEEN = 'resourcefulbees:queen_bee_banner'
LANES = {'QUEEN_STANDING': ('UP', QUEEN), 'NAMED_QUEEN_WALL': ('SOUTH', QUEEN),
         'ORDINARY_STANDING': ('UP', BANNER), 'LITERAL_WALL': ('SOUTH', BANNER)}


def verified(args):
    paths = {key: getattr(args, key).resolve(strict=True)
             for key in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar')}
    hashes = {key: STOCK['sha'](path, 'sha256') for key, path in paths.items() if key != 'gradle_home'}
    for key, expected in (('installer', FORGE_SHA), ('ffd_jar', STOCK['FFD_SHA256']),
                          ('port_jar', args.expect_port_sha256.lower())):
        if hashes[key] != expected:
            raise ValueError(f'{key}: expected SHA-256 {expected}, got {hashes[key]}')
    with ZipFile(paths['port_jar']) as jar:
        observer = jar.read(TRADE + 'QueenBeeBannerClientPick.class')
        tile = jar.read(TRADE + 'QueenBeeBannerTile.class')
        if b'func_71410_x' not in observer or b'resourcefulbees:queen_bee_banner' not in tile:
            raise ValueError('Expected the reobfuscated port with the client-pick observer and banner tile')
    if args.probe_jar:
        paths['probe_jar'] = args.probe_jar.resolve(strict=True)
        hashes['probe_jar'] = STOCK['sha'](paths['probe_jar'], 'sha256')
        if hashes['probe_jar'] != args.expect_probe_sha256.lower():
            raise ValueError(f'probe_jar: expected {args.expect_probe_sha256}, got {hashes["probe_jar"]}')
        with ZipFile(paths['probe_jar']) as jar:
            probe = jar.read(PROBE)
            if b'func_71410_x' not in probe or b'rb.queenBannerPick.runId' not in probe:
                raise ValueError('Expected the rebuilt SRG beekeeper save JAR containing the client observer')
        hashes['private_launcher'] = STOCK['sha'](PRIVATE, 'sha256')
    return paths, hashes


def confirmed_exit(witness, launcher_exit):
    # Same private desktop handshake as the zh_cn Beepedia/Beecon runner.
    layout = re.search(r'^Input desktop: (.+); private child desktop: (.+)$', witness, re.MULTILINE)
    pid = re.search(r'^Private child PID: ([1-9]\d*)$', witness, re.MULTILINE)
    end = re.search(r'^Private child exit: (\d+)$', witness, re.MULTILINE)
    if launcher_exit is None or not (layout and pid and end):
        return None
    code = int(end[1])
    if code == 259 or code != (launcher_exit & 0xffffffff) or layout[1].casefold() == layout[2].rsplit('\\', 1)[-1].casefold():
        return None
    return code


def verify_result(payload, run_id, language):
    if (payload.get('passed') is not True or payload.get('run_id') != run_id or payload.get('connections') != 2
            or (payload.get('forge'), payload.get('ffd'), payload.get('language')) != ('14.23.5.2859', '1.7.1', language)
            or not payload.get('trade_stack')):
        raise ValueError(f'Incomplete or failed private client verdict: {payload.get("error")} / {payload.get("observed")}')
    placed = {(row['lane'], row['facing'], row['tile_id'], row['packet'], row['placement_action'])
              for row in payload['placements'] if row.get('tile_nbt')}
    if len(payload['placements']) != 4 or placed != {(lane, face, tile, 'type_6', 'CPacketPlayerTryUseItemOnBlock')
                                                     for lane, (face, tile) in LANES.items()}:
        raise ValueError('Did not witness all four actual native placements and type-6 updates')
    observed = set()
    for row in payload['picks']:
        ctrl, lane, phase = row['ctrl'], row['lane'], row['phase']
        tile = LANES[lane][1]
        if (type(ctrl) is not bool or phase not in {'live', 'reopen'} or row['tile_id'] != tile
                or row['packet'] != ('type_6' if phase == 'live' else 'full_chunk') or row['slot'] not in range(36, 45)
                or row['wire_embedded_id'] != (BANNER if ctrl else '') or row['server_embedded_id'] != (tile if ctrl else '')
                or not all(row[k] for k in ('client_tile', 'renderer', 'client_stack', 'wire_stack', 'server_stack'))):
            raise ValueError(f'Incomplete actual pick row: {phase}/{lane}/ctrl={ctrl}')
        observed.add((phase, lane, ctrl))
    if len(payload['picks']) != 16 or observed != {(p, l, c) for p in ('live', 'reopen') for l in LANES for c in (False, True)}:
        raise ValueError('Expected exactly sixteen actual client / wire / server pick rows')


def launch(root, evidence, paths, hashes, language, private=None):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    files = [('port_jar', 'resourcefulbees-port.jar'), ('ffd_jar', STOCK['FFD_FILE'])]
    if private is not None:
        files.append(('probe_jar', 'rb-beekeeper-save-probe.jar'))
    for key, name in files:
        out = STOCK['stage'](paths[key], mods, name)
        if STOCK['sha'](out, 'sha256') != hashes[key]:
            raise ValueError(f'Staged input changed: {name}')
    (profile / 'options.txt').write_text(
        f'lang:{language}\nfullscreen:false\nguiScale:2\nnoRealms:true\npauseOnLostFocus:false\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](paths['gradle_home'], paths['installer'], profile)
    env = {key: value for key, value in os.environ.items()
           if key.upper() not in {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    env.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)))
    env['JAVA_TOOL_OPTIONS'] = ('-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 '
                                '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1')
    run_id = uuid4().hex if private is not None else None
    properties = ([f'-Drb.queenBannerPick.runId={run_id}', f'-Drb.queenBannerPick.language={language}',
                   '-Duser.language=en', '-Duser.country=US'] if run_id else [])
    command = [str(paths['java']), *properties, '-Xmx2G', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
               f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
               '-Dfile.encoding=UTF-8', '-Dforge.logging.console.level=info', '-cp', os.pathsep.join(map(str, cp)),
               forge['mainClass'], '--username', 'RBQueenPickQA', '--version', forge['id'], '--gameDir', str(profile),
               '--assetsDir', str(assets), '--assetIndex', index, '--uuid', 'e5233d44253f44aebdf84bca885c646f6',
               '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
               '--versionType', 'Forge', '--width', '1024', '--height', '768']
    proof = {'verdict': 'manual assertions not evaluated', 'forge': forge['id'], 'ffd_file': STOCK['FFD_FILE_ID'],
             'slot': str(root), 'language': language, 'input_sha256': hashes, 'exit_code': None}
    try:
        if private is not None:
            proof.update(verdict='FAIL', run_id=run_id, launcher_exit=None, child_exit_confirmed=False)
            spec = root / 'launch.json'
            STOCK['write_json'](spec, {'executable': command[0], 'args': command[1:], 'cwd': str(profile)})
            print(f'Launching unattended on the private desktop. Evidence: {evidence}', flush=True)
            desktop = evidence / 'desktop.txt'
            try:
                with desktop.open('xb') as witness:
                    private['attempted'] = True
                    proof['launcher_exit'] = subprocess.run(
                        [sys.executable, '-B', str(PRIVATE), str(spec), str(evidence / 'client.log')],
                        cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=witness, stderr=subprocess.STDOUT,
                        timeout=480, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            except (OSError, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
                proof['error'] = f'{type(error).__name__}: {error}'
            output = (SLOT['log_tail'](desktop) or '').replace('\r\n', '\n')
            proof['exit_code'] = confirmed_exit(output, proof['launcher_exit'])
            private['confirmed'] = proof['child_exit_confirmed'] = proof['exit_code'] is not None
            if not private['confirmed']:
                proof.setdefault('error', 'Private desktop JVM exit not confirmed')
                return 1
            if (profile / RESULT).is_file():
                shutil.copy2(profile / RESULT, evidence / RESULT)
                proof['witness_sha256'] = STOCK['sha'](evidence / RESULT, 'sha256')
            try:
                if proof['exit_code'] != 0 or not (evidence / RESULT).is_file():
                    raise ValueError(f'No completed private client witness (JVM exit {proof["exit_code"]})')
                verify_result(json.loads((evidence / RESULT).read_text(encoding='utf-8')), run_id, language)
            except (KeyError, OSError, TypeError, ValueError) as error:
                proof['error'] = str(error)
                return 1
            proof['verdict'] = 'PASS'
            return 0
        print(f'Use the visible client and follow docs/BEEKEEPER_TRADES.md. Evidence: {evidence}', flush=True)
        with (evidence / 'client.log').open('xb') as log:
            proof['exit_code'] = subprocess.run(command, cwd=profile, env=env, stdin=subprocess.DEVNULL,
                                                stdout=log, stderr=subprocess.STDOUT).returncode
        return proof['exit_code']
    finally:
        STOCK['write_json'](evidence / 'session.json', proof)
        if private is not None and private['attempted'] and not private['confirmed']:
            print(f'Private JVM exit unresolved; retained live diagnostics: {root}', file=sys.stderr)
        elif (profile / 'logs/latest.log').is_file():
            shutil.copy2(profile / 'logs/latest.log', evidence / 'latest.log')
        if (private is None or private['confirmed']) and (profile / 'screenshots').is_dir():
            shutil.copytree(profile / 'screenshots', evidence / 'screenshots')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    for key in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'scratch'):
        cli.add_argument('--' + key, required=True, type=Path)
    cli.add_argument('--expect-port-sha256', required=True)
    cli.add_argument('--probe-jar', type=Path, help='Enable the unattended check using beekeeperSaveSrgProbeJar')
    cli.add_argument('--expect-probe-sha256', help='Pin the rebuilt SRG probe (required with --probe-jar)')
    cli.add_argument('--evidence-name', required=True, help='New receipt directory basename, under the canonical receipts root')
    cli.add_argument('--language', choices=('en_us', 'zh_cn'), default='en_us')
    cli.add_argument('--check-only', action='store_true', help='Verify pinned input files only; no slot, staging or JVM')
    args = cli.parse_args()
    if not re.fullmatch(r'[0-9a-fA-F]{64}', args.expect_port_sha256):
        cli.error('--expect-port-sha256 must be a full SHA-256')
    if bool(args.probe_jar) != bool(args.expect_probe_sha256) or (args.expect_probe_sha256 and not
                                                                re.fullmatch(r'[0-9a-fA-F]{64}', args.expect_probe_sha256)):
        cli.error('--probe-jar and a full --expect-probe-sha256 are required together')
    if not re.fullmatch(r'queen-banner-pick-[a-z0-9-]+', args.evidence_name):
        cli.error('--evidence-name must start with queen-banner-pick- and be a simple basename')
    try:
        if os.name != 'nt':
            raise ValueError('Requires the existing Windows stock Forge client cache')
        paths, hashes = verified(args)
        if args.check_only:
            print(f'Pinned input files verified: {hashes["port_jar"]}; no client launched')
            return 0
        scratch = args.scratch.resolve(strict=True)
        evidence = SLOT['receipt_directory'](scratch, None).resolve(strict=True) / args.evidence_name
        if evidence.exists() or evidence.is_symlink():
            raise FileExistsError(f'Evidence already exists: {evidence}')
        if not args.probe_jar:
            with SLOT['disposable_runtime'](scratch) as root:
                evidence.mkdir()
                return launch(root, evidence, paths, hashes, args.language)
        root, identity = SLOT['reserve_runtime'](scratch)
        private = {'attempted': False, 'confirmed': False}
        try:
            evidence.mkdir()
            result = launch(root, evidence, paths, hashes, args.language, private)
            print(f'{"PASS" if result == 0 else "FAIL"}: {evidence / "session.json"}')
            return result
        finally:
            if not private['attempted'] or private['confirmed']:
                SLOT['discard_runtime'](scratch, root, identity)
    except (AssertionError, BadZipFile, KeyError, OSError, ValueError) as exc:
        cli.exit(1, f'{exc or "Invalid pinned stock client input"}\n')


if __name__ == '__main__':
    raise SystemExit(main())
