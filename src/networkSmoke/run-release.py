"""Run one stock Forge SRG scene: integrated host and independent loopback TCP guest."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile

REPO = Path(__file__).resolve().parents[2]
STOCK = runpy.run_path(str(REPO / 'src/smoke/fixtures/honey-boating/stage-release.py'))
SLOT = runpy.run_path(str(REPO / 'src/smoke/tools/runtime_slot.py'))
CANONICAL_RUN = REPO.parents[1] / 'work/forge-validation/run'
LAUNCHER = REPO / 'src/smoke/tools/win_private_desktop.py'
FORGE_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
PROBE_CLASS = 'com/teamresourceful/resourcefulbees/smoke/RemoteTraitSmokeMod.class'
DIPPER_CLASS = 'com/teamresourceful/resourcefulbees/smoke/DipperChatScenario.class'
ROLES = {'host': 'RBNetHost', 'guest': 'RBNetGuest'}
DIPPER_CHAT = 'dipper-chat'
HOST_TRACE = 'host-dipper-state.tsv'
GUEST_TRACE = 'guest-dipper-chat.tsv'
HOST_HEADER = ('case', 'locale', 'species', 'name_kind', 'name', 'uuid', 'assignment', 'position')
GUEST_HEADER = ('case', 'action', 'type', 'key', 'name_kind', 'name_arg', 'uuid', 'text')
MESSAGE = 'items.resourcefulbees.honey_dipper.'
DIPPER_HUD = re.compile(r'^(?:已选中\[|已将\[|\[.+\] has been selected!$|(?:Flower|Hive) position for \[|'
                       + re.escape(MESSAGE) + r')')
# Case, registry species, host name, guest name, custom name, assignment, target.
SAMPLES = (
    ('coal_default', 'resourcefulbees:coal_bee', 'Coal Bee', '煤炭蜜蜂', False, 'hive_set', '8, 64, 10'),
    ('ffd_default', 'farmers_future_delight:bee', 'Bee', '蜜蜂', False, 'flower_set', '7, 64, 9'),
    ('coal_custom', 'resourcefulbees:coal_bee', 'Coal Bee', 'Coal Bee', True, 'flower_set', '9, 64, 9'),
)


def must(ok, message):
    if not ok:
        raise SystemExit(message)


def sha(path):
    return STOCK['sha'](path, 'sha256')


def locales(scenario):
    return {'host': 'en_us', 'guest': 'zh_cn' if scenario == DIPPER_CHAT else 'en_us'}


def receipt_name(value):
    if not re.fullmatch(r'dipper-chat-[A-Za-z0-9][A-Za-z0-9_-]{0,63}', value):
        raise argparse.ArgumentTypeError('Use a fresh dipper-chat-<name> without a path or extension')
    return value


def verify_dipper_evidence(host_trace, guest_trace, guest_log):
    host_rows, guest_rows = [HOST_HEADER], [GUEST_HEADER]
    for number, (case, species, en, zh, custom, assignment, position) in enumerate(SAMPLES, 1):
        uuid = f'00000000-0000-d1c2-0000-{number:012x}'
        host_rows.append((case, 'en_us', species, 'custom' if custom else 'default', en, uuid, assignment, position))
        word = '蜂巢' if assignment == 'hive_set' else '授粉'
        name_arg = en if custom else f'entity.{species.replace(":", ".")}.name'
        for action, text in (('bee_set', f'已选中[{zh}]！'), (assignment, f'已将[{zh}]的{word}位置设为 {position}。')):
            guest_rows.append((case, action, 'SYSTEM', MESSAGE + action, 'literal' if custom else 'translation', name_arg, uuid, text))
    for label, trace, rows in (('host', host_trace, host_rows), ('guest', guest_trace, guest_rows)):
        if [tuple(line.split('\t')) for line in trace.splitlines()] != rows:
            raise ValueError(f'Wrong Dipper {label} witness rows (case, order, names, IDs or positions)')
    # On Forge 2859 the normal GuiNewChat logs this after adding the message to its history.
    chat = [line.partition('[CHAT] ')[2] for line in guest_log.splitlines() if '[CHAT] ' in line]
    if [text for text in chat if DIPPER_HUD.match(text)] != [row[-1] for row in guest_rows[1:]]:
        raise ValueError('The guest must show exactly the six matching GuiNewChat [CHAT] messages in order')


def prepare(args, root, shared, role, artifacts, digests):
    side = root / role
    profile, home, tmp = (side / component for component in ('client', 'home', 'tmp'))
    for folder in (profile / 'mods', home, tmp):
        folder.mkdir(parents=True)
    for name, artifact in artifacts.items():
        staged = STOCK['stage'](artifact, profile / 'mods', name, reuse_input=name == STOCK['FFD_FILE'])
        must(sha(staged) == digests[name], f'Staging changed {name}')
    (profile / 'options.txt').write_text(f'lang:{locales(args.scenario)[role]}\nguiScale:2\noverrideWidth:800\noverrideHeight:600\n'
                                        'fullscreen:false\nmaxFps:30\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = STOCK['organize'](args.gradle_home, args.installer, profile)
    jvm = ['-Xmx1500m', '-XX:-UsePerfData', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', '-Dfile.encoding=UTF-8',
           f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
           '-Dforge.logging.console.level=info', f'-Dresourcefulbees.smoke.networkRole={role}',
           f'-Dresourcefulbees.smoke.networkScenario={args.scenario}', f'-Dresourcefulbees.smoke.networkState={shared}',
           '-cp', os.pathsep.join(map(str, cp)), forge['mainClass'], '--username', ROLES[role], '--version', forge['id'],
           '--gameDir', str(profile), '--assetsDir', str(assets), '--assetIndex', index,
           '--uuid', {'host': '88a735152ca947298a65cd40957f2c48', 'guest': '31e8ac12020149fb89d3ae8605c70b13'}[role],
           '--accessToken', '0', '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
           '--versionType', 'Forge']
    spec = root / (role + '-spec.json')
    local_env = {key: str(tmp) for key in ('TMP', 'TEMP', 'TMPDIR')}
    local_env.update({key: str(home) for key in ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')})
    STOCK['write_json'](spec, dict(executable=str(args.java.resolve()), cwd=str(profile), args=jvm,
        environment=dict(local_env, JAVA_TOOL_OPTIONS='-Djava.net.useSystemProxies=false '
            '-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9')))
    return spec


def spawn(launcher, root, role, spec):
    log = root / (role + '.log')
    desktop = root / (role + '-desktop.log')
    dropped = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', 'TMP', 'TEMP', 'TMPDIR'}
    env = {key: value for key, value in os.environ.items() if key.upper() not in dropped}
    env.update({key: str(root / role / 'tmp') for key in ('TMP', 'TEMP', 'TMPDIR')})
    with desktop.open('wb') as output:
        result = subprocess.run([sys.executable, '-B', str(launcher), str(spec), str(log)], stdin=subprocess.DEVNULL,
                                stdout=output, stderr=subprocess.STDOUT, env=env, timeout=470)
    return result.returncode


def check_srg(port_jar, probe_jar, scenario):
    with ZipFile(port_jar) as port, ZipFile(probe_jar) as probe:
        must(b'func_73863_a' in port.read('com/teamresourceful/resourcefulbees/client/GuiBeepedia.class')
             and all(name not in port.namelist() for name in (PROBE_CLASS, DIPPER_CLASS))
             and b'func_71410_x' in probe.read(PROBE_CLASS), 'Use separate SRG artifacts')
        if scenario == DIPPER_CHAT:
            must(DIPPER_CLASS in probe.namelist(), 'Build the new networkWorldSrgProbeJar for dipper-chat')
            code = probe.read(DIPPER_CLASS)
            must(all(token in code for token in (b'func_187097_a', b'func_187099_a', GUEST_TRACE.encode('ascii'))),
                 'Probe does not have the SRG entity-use and block-use entrypoints')


def run_scene(args, root, artifacts, digests):
    shared = root / 'shared'
    shared.mkdir(parents=True)
    specs = {role: prepare(args, root, shared, role, artifacts, digests) for role in ROLES}
    with ThreadPoolExecutor(max_workers=2) as children:
        processes = {role: children.submit(spawn, args.private_launcher, root, role, spec) for role, spec in specs.items()}
        exits = {role: process.result() for role, process in processes.items()}
    markers = {role: shared / (role + '-result.txt') for role in ROLES}
    logs = {role: root / (role + '.log') for role in ROLES}
    must(all(exits[role] == 0 and markers[role].is_file() and markers[role].read_text(encoding='utf-8').strip() == 'PASS'
             and not any((root / role / 'client/crash-reports').glob('*.txt')) for role in ROLES),
         f'TCP probe failed ({exits}); inspect {shared} and both logs at {root}')
    saves = root / 'guest/client/saves'
    must(not any(saves.iterdir() if saves.is_dir() else ()) and not any(p.name.lower() in {'eula.txt', 'server.properties'}
             for p in root.rglob('*')), 'Test loaded a guest save or entered the dedicated server')
    summary = dict(passed=True, topology='integrated host and independent guest JVM via IPv4 loopback',
                   jvm_exits=exits, sha256=digests, logs={role: str(log) for role, log in logs.items()})
    if args.scenario == DIPPER_CHAT:
        verify_dipper_evidence((shared / HOST_TRACE).read_text(encoding='utf-8'), (shared / GUEST_TRACE).read_text(encoding='utf-8'),
                               logs['guest'].read_text(encoding='utf-8', errors='replace'))
        return summary
    checks = {'host': ('Natural food login server: charcoal accepted=true', 'Natural food reload server: charcoal accepted=false',
                       'TCP guest received login and reload views for natural bee food'),
              'guest': ('Natural food login guest: 2 item examples; no in-process server',
                        'Natural food reload guest: 0 item examples; no in-process server',
                        'independent client observed server-only login, reload and disconnect snapshots')}
    for role, needles in checks.items():
        text = logs[role].read_text(encoding='utf-8', errors='replace')
        must(all(needle in text for needle in needles), f'Missing evidence in {logs[role]}')
    return summary


def publish_dipper(root, receipt, artifacts, results):
    """Publish a relocatable record; the caller only releases the runtime after this succeeds."""
    receipt.parent.mkdir(parents=True, exist_ok=True)
    receipt.mkdir()  # Never replace an earlier run or silently share its sidecars.
    evidence = {}
    for rel in (f'shared/{HOST_TRACE}', f'shared/{GUEST_TRACE}', *(role + suffix for role in ROLES
                 for suffix in ('.log', '-desktop.log')), *(f'shared/{role}-result.txt' for role in ROLES)):
        source, target = root / rel, receipt / Path(rel).name
        shutil.copyfile(source, target)
        digest = sha(target)
        must(digest == sha(source), f'Evidence changed during publication: {source}')
        evidence[target.name] = digest
    results.update(schema='rb-dipper-tcp-chat-v1', scenario=DIPPER_CHAT, minecraft=STOCK['MINECRAFT'], forge=STOCK['FORGE'],
                   ffd_version=STOCK['FFD_VERSION'], ffd_file_id=STOCK['FFD_FILE_ID'], languages=locales(DIPPER_CHAT),
                   installer_sha256=FORGE_SHA, input_paths={name: str(path.resolve()) for name, path in artifacts.items()},
                   logs={role: role + '.log' for role in ROLES}, evidence_sha256=evidence)
    report = receipt / 'verified-results.json'
    temp = report.with_suffix('.json.part')
    STOCK['write_json'](temp, results)
    temp.rename(report)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--scenario', choices=('traits', DIPPER_CHAT), default='traits')
    parser.add_argument('--receipt-name', type=receipt_name, help='Fresh durable result directory, dipper-chat only')
    for option in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument('--' + option, required=True, type=Path)
    args = parser.parse_args()
    scratch = args.scratch.resolve()
    must(REPO != scratch and REPO not in scratch.parents, 'Use a scratch directory outside Git')
    if args.scenario == DIPPER_CHAT:
        must(args.receipt_name and scratch == CANONICAL_RUN and scratch.is_dir(),
             f'Use --scratch "{CANONICAL_RUN}" and --receipt-name dipper-chat-<name>')
        must(args.private_launcher.resolve() == LAUNCHER.resolve(strict=True), 'Use the existing repository private desktop launcher')
        must(sha(args.installer) == FORGE_SHA, 'Use the official pinned Forge 1.12.2-14.23.5.2859 installer')
        receipt = SLOT['receipt_directory'](scratch, None) / args.receipt_name
        must(not os.path.lexists(receipt), f'Choose a new receipt name: {receipt}')
    else:
        must(not args.receipt_name and not os.path.lexists(scratch), 'Use a new scratch directory without --receipt-name for traits')
    check_srg(args.port_jar, args.probe_jar, args.scenario)
    ffd = STOCK['pinned_ffd'](args.ffd_jar)
    artifacts = {'resourcefulbees-port.jar': args.port_jar, STOCK['FFD_FILE']: ffd, 'rb-network-world-probe.jar': args.probe_jar}
    digests = {name: sha(artifact) for name, artifact in artifacts.items()}
    must(digests[STOCK['FFD_FILE']] == STOCK['FFD_SHA256'], 'FFD input changed during preflight')
    if args.scenario == DIPPER_CHAT:
        root, identity = SLOT['reserve_runtime'](scratch)
        print(f'Dipper chat runtime (retained on failure): {root}', flush=True)
        results = run_scene(args, root, artifacts, digests)
        report = publish_dipper(root, receipt, artifacts, results)
        SLOT['discard_runtime'](scratch, root, identity)
        print(f'PASS: en_us integrated host / zh_cn TCP guest Dipper chat: {report}')
    else:
        report = scratch / 'verified-results.json'
        STOCK['write_json'](report, run_scene(args, scratch, artifacts, digests))
        print(f'PASS: Forge natural food login, reload and disconnect over loopback TCP: {report}')


if __name__ == '__main__':
    main()
