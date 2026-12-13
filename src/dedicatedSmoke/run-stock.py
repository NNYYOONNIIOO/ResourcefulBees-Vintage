"""Run the dedicated TCP acceptance on stock Forge 2859, never ForgeGradle (Windows)."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
from zipfile import BadZipFile, ZipFile

import run as common
import stock_inputs as stock
from windows_job import read_only_file

KIND = 'stock-forge-2859-srg'
ROLES = common.ROLES


class StockLayout(common.Layout):
    prepared_marker = '.dedicated-stock-srg-prepared'


def server_properties(port):
    return (f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenable-query=false\nenable-rcon=false\n'
            'level-name=RBDedicatedSmoke\nlevel-type=FLAT\nlevel-seed=1\nallow-nether=false\n'
            'generate-structures=false\nview-distance=4\nmax-players=1\nmotd=RB stock dedicated TCP smoke (loopback)\n')


def commands(layout, cache, release, port, scratch):
    profiles = {role: layout.game(role) for role in ROLES}
    natives = scratch / 'natives'
    logging = common.plain(Path(__file__).resolve().with_name('stock-log4j2.xml')).as_uri()

    def jvm(role):
        home, tmp = scratch / role / 'home', scratch / role / 'tmp'
        return [str(cache.java), '-Xmx1536m', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-Dfile.encoding=UTF-8',
                f'-Dlog4j.configurationFile={logging}', '-Djava.net.useSystemProxies=false',
                '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                '-Dsun.net.client.defaultConnectTimeout=3000', '-Dsun.net.client.defaultReadTimeout=3000',
                '-Drb.dedicatedSmoke.mode=stock-srg', f'-Drb.dedicatedSmoke.releaseSha256={release}',
                f'-Drb.dedicatedSmoke.runDir={profiles[role]}', f'-Drb.dedicatedSmoke.state={layout.state}']

    return {
        'server': [*jvm('server'), '-Djava.awt.headless=true', '-Dterminal.jline=false', '-Dterminal.ansi=false',
                   f'-Drb.dedicatedSmoke.eula={layout.eula}', f'-Drb.dedicatedSmoke.port={port}',
                   '-jar', str(profiles['server'] / stock.FORGE_JAR), '--gameDir', str(profiles['server']), 'nogui'],
        'client': [*jvm('client'), f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
                   f'-Dnet.java.games.input.librarypath={natives}', '-cp', os.pathsep.join(map(str, cache.client_cp)),
                   'net.minecraft.launchwrapper.Launch', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
                   '--gameDir', str(profiles['client']), '--username', 'RBDedicatedGuest', '--version', cache.forge_id,
                   '--assetsDir', str(cache.assets), '--assetIndex', cache.asset_index,
                   '--uuid', '31e8ac12020149fb89d3ae8605c70b13', '--accessToken', '0', '--userType', 'legacy',
                   '--versionType', 'Forge'],
    }


def mod_inputs(inputs, cache, role):
    return {stock.RELEASE_NAME: inputs['release'], stock.FFD_NAME: (cache.ffd, common.FFD_SHA),
            stock.PROBES[role]: inputs[role]}


def copy_pinned(source, target, expected):
    with source.open('rb') as origin, target.open('xb') as destination:
        shutil.copyfileobj(origin, destination)
    common.require(common.sha(target) == expected, f'Staged bytes differ: {target}')


def stage(layout, cache, inputs, port, scratch):
    # Only the operator may create the authorization file. Never stage it alongside the JARs.
    for name, source in cache.server_files.items():
        target = layout.game('server') / name
        target.parent.mkdir(parents=True, exist_ok=True)
        copy_pinned(source, target, stock.FORGE_SHA if name == stock.FORGE_JAR else
                    stock.SERVER_SHA if name == stock.VANILLA_SERVER else common.sha(source))
    for role in ROLES:
        mods = layout.game(role) / 'mods'
        mods.mkdir(parents=True)
        for name, (source, digest) in mod_inputs(inputs, cache, role).items():
            copy_pinned(source, mods / name, digest)
        for name in ('tmp', 'home'):
            (scratch / role / name).mkdir(parents=True)
    natives = scratch / 'natives'
    natives.mkdir()
    for path in cache.natives:
        with ZipFile(path) as archive:
            for name in archive.namelist():
                if re.fullmatch(r'[A-Za-z0-9_.-]+\.dll', name, re.IGNORECASE):
                    data = archive.read(name)
                    output = natives / name
                    if output.exists():
                        common.require(output.read_bytes() == data, f'Conflicting native DLL {name}')
                    else:
                        with output.open('xb') as dll:
                            dll.write(data)
    common.require((natives / 'lwjgl64.dll').is_file(), 'Missing Windows LWJGL 64-bit native DLL')
    with (layout.game('server') / 'server.properties').open('x', encoding='ascii', newline='\n') as stream:
        stream.write(server_properties(port))
    with (layout.game('client') / 'options.txt').open('x', encoding='ascii', newline='\n') as stream:
        stream.write('lang:en_us\nguiScale:2\noverrideWidth:800\noverrideHeight:600\nfullscreen:false\nmaxFps:30\nnoRealms:true\n')


def one_console_proof(role, log, ready, release):
    """Validate actual fixture log phases, not a port-connect or result-marker-only surrogate."""
    label = '[dedicated smoke] '
    lines = [line.split(label, 1)[1].strip() for line in common.plain(log).read_text(
        encoding='utf-8', errors='replace').splitlines() if label in line]
    common.require(not any(line.startswith(('server failed', 'client failed')) for line in lines),
                   f'{role} console reports a fixture failure')
    inputs = f'Stock SRG inputs: Forge 14.23.5.2859, Resourceful Bees SHA-256 {release}, FFD SHA-256 {common.FFD_SHA}'
    endpoint = f'127.0.0.1:{ready["port"]}'
    jvm = ready['server_jvm']
    if role == 'server':
        phases = [inputs, f'DedicatedServer JVM {jvm} ready on {endpoint}, world-only data loaded with CommonProxy',
                  'PlayerLoggedInEvent for RBDedicatedGuest over Forge TCP from ',
                  'Console reload published the new server-only snapshot',
                  'PlayerLoggedOutEvent for the same TCP guest RBDedicatedGuest',
                  'PASS: real DedicatedServer saw Forge TCP login, reload and logout; CommonProxy only']
    else:
        phases = [inputs, 'guest', 'Applied server-only login trait, flower tag, 431 mB flow and 5 lapis apiary displays',
                  'Applied replacement trait, flower tag, 723 mB flow and 7 lapis apiary displays',
                  'PASS: received both snapshots; Forge disconnect restored bundled data']
    events, cursor, guest = [], 0, None
    for phase in phases:
        while cursor < len(lines):
            line = lines[cursor]
            cursor += 1
            if phase == 'guest':
                match = re.fullmatch(r'Guest JVM (\S+) dialing DedicatedServer JVM '
                                     + re.escape(f'{jvm} on {endpoint}'), line)
                if match is None:
                    continue
                guest = match[1]
                common.require(guest != jvm, 'Guest reused the server JVM identity')
            elif phase.endswith(' from '):
                if not line.startswith(phase):
                    continue
            elif phase != line:
                continue
            events.append(line)
            break
        else:
            raise ValueError(f'{role} console missing ordered stock fixture phase: {phase}')
    return {'guest_jvm': guest, 'events': events} if guest is not None else {'events': events}


def execute(layout, args, cache, inputs, original, receipt, logs):
    common.require(layout.authorize(args.authorized_eula) == original, 'Operator EULA changed during preflight')
    scratch = layout.slot / 'stock-runner'
    release = inputs['release'][1]
    cmds = commands(layout, cache, release, args.port, scratch)
    scratch.mkdir()  # Exclusive claim. Never delete the slot, including on failure.
    ready, children, exits, stopped, errors, unchanged = None, {}, {}, True, [], False

    def start(job, role):
        tmp = scratch / role / 'tmp'
        env = {key: val for key, val in os.environ.items() if key.upper() not in
               {'CLASSPATH', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'}}
        env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp))
        return job.start(cmds[role], layout.game(role), env, logs[role])

    try:
        with read_only_file(common.plain(layout.eula)):
            common.require(common.accepted_bytes(layout.eula) == original, 'Operator EULA changed before staging')
            stage(layout, cache, inputs, args.port, scratch)
            common.require(common.accepted_bytes(layout.eula) == original, 'Operator EULA changed before server launch')
            ready, children, exits, stopped, errors = common.supervise(layout, args, start, runner='Java')
            unchanged = common.accepted_bytes(layout.eula) == original
            common.require(unchanged, 'Operator EULA changed during the run')
    except (Exception, KeyboardInterrupt) as failure:
        errors.append(f'{type(failure).__name__}: {failure}')

    sides, session_ok = {}, not errors
    for role in ROLES:
        log = logs[role]
        side = sides[role] = {'launcher_pid': children[role].pid if role in children else None,
                              'exit_code': exits.get(role), 'result': None, 'console': None, 'staged_sha256': {}}
        try:
            side['result'] = common.read_marker(layout.state / f'{role}-result.txt')
            if os.path.lexists(log):
                side['console'] = {'name': log.name, 'sha256': common.sha(log) if stopped else None}
            if stopped:
                for name, (_, digest) in mod_inputs(inputs, cache, role).items():
                    path = layout.game(role) / 'mods' / name
                    if not os.path.lexists(path) and errors:
                        continue
                    actual = side['staged_sha256'][name] = common.sha(path)
                    common.require(actual == digest, f'{role} staged input changed: {name}')
            if session_ok:
                common.require(stopped and unchanged and ready and side['exit_code'] == 0 and side['result'] == 'PASS'
                               and side['console'] and side['console']['sha256'], f'{role} lacks completion evidence')
                common.require(not any((layout.game(role) / 'crash-reports').glob('*.txt')), f'{role} has a crash report')
                side['proof'] = one_console_proof(role, log, ready, release)
        except (OSError, ValueError) as failure:
            errors.append(f'{role} evidence: {failure}')
    passed = not errors
    output = {'schema': 1, 'status': 'PASS' if passed else 'FAIL', 'acceptance': KIND,
              'standard_dedicated_tcp': passed, 'stock_srg_acceptance': passed,
              'slot': str(layout.slot), 'loopback_port': args.port, 'ready': ready,
              'server_bootstrap': stock.SERVER_MAIN, 'client_bootstrap': 'net.minecraft.launchwrapper.Launch',
              'all_children_exited': stopped, 'errors': errors,
              'operator_eula': {'path': str(layout.eula), 'input_sha256': hashlib.sha256(original).hexdigest(),
                                'unchanged': unchanged},
              'ffd': {'version': '1.7.1', 'file_id': 9983436, 'original_srg_sha256': common.FFD_SHA},
              'input_sha256': input_pins(inputs), **sides}
    common.publish(scratch, receipt, output)
    print(f'{output["status"]} ({KIND}): {receipt}')
    for error in errors:
        print(error, file=sys.stderr)
    return 0 if passed else 1


def input_pins(inputs):
    return {'installer': stock.INSTALLER_SHA, 'forge_universal': stock.FORGE_SHA, 'vanilla_server': stock.SERVER_SHA,
            'vanilla_client': stock.CLIENT_SHA,
            'original_ffd': common.FFD_SHA, **{role: digest for role, (_, digest) in inputs.items()}}


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--validation-root', type=Path, required=True)
    cli.add_argument('--java-home', type=Path, default=Path(r'C:\Program Files\Java\jdk1.8.0_202'))
    cli.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle', help='existing cache, never runs Gradle')
    for option in ('installer', 'port-jar', 'server-probe', 'client-probe'):
        cli.add_argument('--' + option, type=Path)
    actions = cli.add_subparsers(dest='action', required=True)
    actions.add_parser('inspect', help='read-only offline input check, no EULA, slot, or launch')
    actions.add_parser('prepare', help='reserve the shared slot without creating an EULA')
    launch = actions.add_parser('run', help='run both stock Java processes after explicit authorization')
    launch.add_argument('--authorized-eula', type=Path, required=True)
    launch.add_argument('--receipt-name', required=True)
    launch.add_argument('--dry-run', action='store_true', help='validate authorization and print commands only')
    launch.add_argument('--port', type=common.bounded(1, 65535), default=25567)
    launch.add_argument('--ready-seconds', type=common.bounded(1, 3600), default=300)
    launch.add_argument('--session-seconds', type=common.bounded(1, 3600), default=420)
    args = cli.parse_args(argv)
    try:
        root = common.plain(args.validation_root.absolute(), directory=True)
        if args.action != 'inspect':
            layout = StockLayout(root)
            if args.action == 'prepare':
                print(f'Stock slot reserved; nothing accepted. Operator-supplied EULA path: {layout.prepare()}')
                return 0
            original = layout.authorize(args.authorized_eula)
            common.require(re.fullmatch(r'dedicated-stock-[a-z0-9][a-z0-9-]{0,69}\.json', args.receipt_name),
                           'Use a fresh dedicated-stock-<lowercase-run-id>.json receipt name')
            receipt = common.plain(root / 'receipts', directory=True) / args.receipt_name
            logs = {role: receipt.with_suffix(f'.{role}.log') for role in ROLES}
            for path in (receipt, *logs.values()):
                common.require(not os.path.lexists(path), f'Receipt/log already exists: {path}')
        cache = stock.resolve_cache(root, args)
        inputs, unavailable = stock.artifacts(root, args)
        if args.action == 'inspect':
            print(json.dumps({'status': 'INPUTS_INCOMPLETE' if unavailable else 'INPUTS_READY', 'acceptance': KIND,
                              'stock_srg_acceptance': False, 'inputs_sha256': input_pins(inputs),
                              'resolved_artifacts': {role: str(path) for role, (path, _) in inputs.items()},
                              'unavailable': unavailable, 'server_manifest_files': len(cache.server_files),
                              'client_classpath_files': len(cache.client_cp), 'native_archives': len(cache.natives),
                              'cached_asset_objects': cache.asset_count}, indent=2))
            return 1 if unavailable else 0
        common.require(not unavailable, f'Run inspect; missing or invalid release input(s): {json.dumps(unavailable)}')
        if args.dry_run:
            print(json.dumps({'status': 'PLAN_ONLY', 'acceptance': KIND, 'stock_srg_acceptance': False,
                              'commands': commands(layout, cache, inputs['release'][1], args.port,
                                                   layout.slot / 'stock-runner')}, indent=2))
            return 0
        common.require(os.name == 'nt', 'Stock launch uses native Windows x64 libraries and job containment')
        return execute(layout, args, cache, inputs, original, receipt, logs)
    except (OSError, ValueError, KeyError, BadZipFile) as failure:
        print(f'Stock dedicated smoke refused: {failure}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
