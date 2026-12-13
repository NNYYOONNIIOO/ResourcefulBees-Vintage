"""Run the natural-breeding AI probe on the stock Forge client, on a private desktop."""

import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
MARKER = '.rb-natural-breed-release'
RESULT = 'natural-breed-goal-result.json'
PROBE_PACKAGE = 'com/teamresourceful/resourcefulbees/smoke/naturalbreed/'
COURTSHIP = ['EARLIEST', 'STRICT_DISTANCE', 'LAST_CHANCE', 'INITIATOR_LOSES_LOVE', 'PARTNER_LOSES_LOVE',
             'EXACT_SEARCH_RANGE', 'OUTSIDE_SEARCH_RANGE', 'PANICKING_CANDIDATE', 'PARTNER_STARTS_PANIC']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--expect', choices=('pass', 'baseline'), default='pass',
                        help='baseline only accepts the reproduced old partner-selection defect, not arbitrary failures')
    parser.add_argument('--include-visibility', action='store_true', help='also measure invisible versus visible acquisition')
    parser.add_argument('--include-courtship', action='store_true', help='also verify exact range, cadence and continuation')
    options = parser.parse_args()
    scratch = options.scratch.resolve()
    if scratch.exists() or any((parent / '.git').exists() for parent in scratch.parents):
        parser.error('--scratch must be a new directory outside Git')
    for key in vars(options).keys() - {'scratch', 'expect', 'include_visibility', 'include_courtship'}:
        setattr(options, key, getattr(options, key).resolve(strict=True))

    stock = runpy.run_path(str(HERE.parent / 'honey-boating' / 'stage-release.py'))
    sha, write_json = stock['sha'], stock['write_json']
    try:
        stock['pinned_ffd'](options.ffd_jar)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    with ZipFile(options.port_jar) as jar:
        if (b'func_73863_a' not in jar.read('com/teamresourceful/resourcefulbees/client/GuiBeepedia.class')
                or any(name.startswith(PROBE_PACKAGE) for name in jar.namelist())):
            parser.error('--port-jar must be the reobfuscated release JAR without the probe')
    with ZipFile(options.probe_jar) as jar:
        if b'func_71410_x' not in jar.read(PROBE_PACKAGE + 'NaturalBreedGoalProbe.class'):
            parser.error('--probe-jar must be built by naturalBreedGoalSrgProbeJar')

    scratch.mkdir(parents=True)
    client, home, tmp = (scratch / path for path in ('client', 'home', 'tmp'))
    mods = client / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    (client / MARKER).touch(exist_ok=False)
    artifacts = {}
    for name, original in (('resourcefulbees-port.jar', options.port_jar),
                           (stock['FFD_FILE'], options.ffd_jar),
                           ('rb-natural-breed-goal-probe.jar', options.probe_jar)):
        staged = stock['stage'](original, mods, name, reuse_input=name == stock['FFD_FILE'])
        artifacts[name] = sha(staged, 'sha256')
        if artifacts[name] != sha(original, 'sha256'):
            raise RuntimeError(f'Staging changed {original}')
    (client / 'options.txt').write_text('lang:en_us\nguiScale:2\noverrideWidth:854\noverrideHeight:480\n'
                                        'fullscreen:false\nmaxFps:30\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = stock['organize'](options.gradle_home, options.installer, client)
    args = ['-Xmx2G', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Djava.library.path={natives}',
            f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}', '-Dfile.encoding=UTF-8',
            '-Dforge.logging.console.level=info', '-Dresourcefulbees.smoke.naturalBreedGoal=true', '-cp',
            os.pathsep.join(map(str, cp)), forge['mainClass'], '--version', forge['id'], '--username', 'RBNaturalProbe',
            '--gameDir', str(client), '--assetsDir', str(assets), '--assetIndex', index,
            '--uuid', '08bac560c7d8401eb4d6b63ab9aee395', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    if options.include_visibility:
        args.insert(1, '-Dresourcefulbees.smoke.naturalBreedVisibility=true')
    if options.include_courtship:
        args.insert(1, '-Dresourcefulbees.smoke.naturalBreedCourtship=true')
    spec, log, desktop = (scratch / name for name in ('spec.json', 'client.log', 'desktop.txt'))
    write_json(spec, {'executable': str(options.java), 'cwd': str(client), 'args': args, 'environment': {
        'TMP': str(tmp), 'TEMP': str(tmp),
        'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                             '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    env = {key: value for key, value in os.environ.items() if key.upper() not in ('_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS')}
    with desktop.open('wb') as output:
        rc = subprocess.run([sys.executable, '-B', str(options.private_launcher), str(spec), str(log)],
                            stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT, env=env, timeout=460).returncode

    result_path = client / RESULT
    result = json.loads(result_path.read_text(encoding='utf-8')) if result_path.is_file() else {}
    cases = result.get('cases', [])
    visibility = result.get('visibility')
    courtship = result.get('courtship', [])
    valid = (rc == 0 and not result.get('error') and [case['id'] for case in cases] ==
             ['nearer-incompatible-rb', 'unmasked-open-pair'])
    reproduced = False
    control_span = None
    if valid:
        blocked, control = cases
        start = blocked.get('firstActive', {})
        old_birth = blocked.get('firstBirth', {})
        control_span = control.get('firstBirth', {}).get('activeWorldTicks')
        reproduced = (not result['pass'] and not control['failures'] and control_span == 60
                      and blocked['subjectTicks'] == 72
                      and blocked['incorrectCoalStarts'] > 0 and start.get('decoySq', 65) < start.get('mateSq', 0)
                      and old_birth.get('activeWorldTicks') == 60 and old_birth.get('spawned')
                      and blocked['qualifiedBeforeTick'] >= old_birth['tick']
                      and old_birth.get('initiator') == 'resourcefulbees:coal_bee'
                      and old_birth.get('partner') == 'resourcefulbees:skeleton_bee'
                      and old_birth.get('child') == 'resourcefulbees:wither_bee')
    if options.include_visibility:
        reproduced = (reproduced and visibility is not None and visibility['qualifiedInvisibleTicks'] == 72
                      and visibility['qualifiedVisibleTicks'] == 12 and visibility['invisibleActiveTicks'] > 0
                      and visibility['visibleActiveTicks'] > 0 and visibility['birthAttempts'] == 0)
        valid = valid and visibility is not None and not visibility['failures']
    if options.include_courtship:
        courtship_complete = [case['scenario'] for case in courtship] == COURTSHIP
        valid = valid and courtship_complete and not any(case['failures'] for case in courtship)
        reproduced = reproduced and courtship_complete and all(courtship[i]['failures'] for i in (0, 1, 2, 3, 4, 6, 7, 8))
    passed = bool(valid and result['pass'] and control_span == 59
                  and not any(case['failures'] for case in cases))
    matched = passed if options.expect == 'pass' else bool(reproduced)
    receipt = {'forge': forge['id'], 'jvm_exit': rc, 'expected': options.expect, 'passed': passed,
               'visibility_enabled': options.include_visibility, 'courtship_enabled': options.include_courtship,
               'baseline_defect_reproduced': bool(reproduced), 'matches_expected': matched,
               'open_pair_active_world_ticks_at_birth': control_span,
               'artifact_sha256': artifacts, 'result': result,
               'result_sha256': sha(result_path, 'sha256') if result_path.is_file() else None,
               'client_log_sha256': sha(log, 'sha256') if log.is_file() else None,
               'client_log': str(log), 'desktop': str(desktop)}
    write_json(scratch / 'verified-results.json', receipt)
    for case in cases:
        print(f"{case['id']}: {case['worldTicks']} ticks, {case['coalActiveWorldTicks']} Coal active world ticks, "
              f"{case['birthAttempts']} birth attempts, failures: {case['failures']}")
    if visibility is not None:
        print(f"visibility: {visibility['invisibleActiveTicks']} invisible active ticks, "
              f"{visibility['visibleActiveTicks']} visible active ticks, failures: {visibility['failures']}")
    for case in courtship:
        print(f"{case['scenario']}: first={case['firstActive']} birth={case['firstBirth']} stop={case['firstStop']} "
              f"panic={case['firstPanic']} failures: {case['failures']}")
    verdict = 'PASS' if passed else 'BASELINE DEFECT' if reproduced else 'FAIL'
    print(f'{verdict} (JVM {rc}, expected {options.expect}): {scratch / "verified-results.json"}')
    return 0 if matched else 1


if __name__ == '__main__':
    sys.exit(main())
