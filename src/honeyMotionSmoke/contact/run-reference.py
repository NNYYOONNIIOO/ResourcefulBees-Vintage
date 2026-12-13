"""Run the fixed source-rebuild 26.3 contact GameTest in the shared validation slot."""

import argparse
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
from zipfile import BadZipFile, ZipFile


HERE = Path(__file__).resolve().parent
SMOKE = HERE.parents[1]
REFERENCE = HERE.parent / 'item-reference'
SHARED_JAVA = HERE.parent / 'java/com/teamresourceful/resourcefulbees/smoke/motion'
REFERENCE_TOOLS = runpy.run_path(str(REFERENCE / 'run.py'))
PREFLIGHT = runpy.run_path(str(SMOKE / 'colonyGuiSmoke/reference/preflight.py'))
SLOT = runpy.run_path(str(SMOKE / 'smoke/tools/runtime_slot.py'))
RECEIPTS = runpy.run_path(str(SMOKE / 'sculkSmoke/run-release.py'))
CONTACT = runpy.run_path(str(HERE / 'verify.py'))
PIN = PREFLIGHT['pinned']
SHA = PREFLIGHT['digest']
require = CONTACT['require']
LAUNCHER = 'local.rb26.item.HeadlessGameTestLaunch'


def fixed_inputs(ready_path):
    ready_pin = PIN(ready_path, CONTACT['REBUILD_READY'])
    ready = json.loads(ready_path.read_bytes())
    require(ready['baseline'] == 'source-rebuild-26.3' and ready['status'] == 'inputs_verified_not_launched',
            'Expected the fixed 26.3 source rebuild input record')
    build = Path(ready['build']).resolve(strict=True)
    java_home = Path(ready['java']['home']).resolve(strict=True)
    java, javac = (java_home / 'bin/java.exe', java_home / 'bin/javac.exe')
    PIN(java_home / 'release', ready['java']['release_sha256'])
    PIN(java, ready['java']['java_exe_sha256'])
    require(javac.is_file(), 'No javac in the verified JDK 25')
    files = {Path(item['path']): item for item in ready['rb_and_moddev_artifacts']}
    rb = build / 'libs/resourcefulbees-2.0.1-alpha.1.jar'
    patched = build / 'moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar'
    vm_args = build / 'moddev/clientRunVmArgs.txt'
    for path in (rb, vm_args):
        PIN(path, files[path]['sha256'], files[path]['bytes'])
    require(files[patched]['sha256'] == PREFLIGHT['REBUILT_PATCHED_SHA'], 'Wrong rebuilt patched JAR')
    logger = ready['auxiliary_vm_files'][0]
    PIN(Path(logger['path']), logger['sha256'], logger['bytes'])
    source_sets = ready['source_set_files_matching_rb_jar']
    classes, resources = (build / 'classes/java/main', build / 'resources/main')
    require(PREFLIGHT['exact_source_sets'](rb, classes, resources) == source_sets, 'Unexpected exploded RB output')
    classpath = [Path(path) for path in ready['classpath']]
    pins = {Path(path): digest for path, digest in ready['classpath_audit']['jar_sha256'].items()}
    require(classpath[:2] == [classes, resources] and set(classpath[2:]) == pins.keys() and patched in pins,
            'Incomplete fixed runtime classpath')
    for path in classpath[2:]:
        PIN(path, pins[path])
    optional = REFERENCE_TOOLS['OPTIONAL_MODS']
    used = [path for path in classpath if not path.name.startswith(optional)]
    vm = [line for line in vm_args.read_text(encoding='utf-8').splitlines() if not line.startswith(
        ('-Dlog4j2.configurationFile=', '-Dneoforge.enabledGameTestNamespaces=', '-Dforge.logging.markers='))]
    hashes = {'ready': ready_pin['sha256'], 'rb': files[rb]['sha256'], 'patched': pins[patched],
              'neo': pins[next(path for path in pins if path.name == 'neoforge-26.3.0.46-beta-universal.jar')],
              'vm_args': files[vm_args]['sha256'], 'java': ready['java']['java_exe_sha256']}
    return {'build': build, 'java_home': java_home, 'java': java, 'javac': javac, 'vm': vm, 'classpath': used,
            'logger': Path(logger['path']), 'classpath_jars_verified': len(pins), 'sha256': hashes}


def compile_fixture(inputs, directory, env, log):
    cp = directory / 'compile-classpath.args'
    REFERENCE_TOOLS['cp_argfile'](cp, inputs['classpath'])
    launcher, probe = directory / 'launcher', directory / 'probe'
    sources = {
        launcher: [REFERENCE / 'HeadlessGameTestLaunch.java'],
        probe: [REFERENCE / name for name in ('HoneyItemProbe.java', 'HoneyHorizontalReference.java', 'HoneyContactReference.java')]
        + [SHARED_JAVA / name for name in ('HorizontalCase.java', 'HoneyContactCase.java')],
    }
    with log.open('ab') as output:
        for destination, files in sources.items():
            destination.mkdir()
            options = ['-J-XX:-UsePerfData', '-J-Dfile.encoding=UTF-8', f'-J-Djava.io.tmpdir={env["TMP"]}',
                       '@' + str(cp), '--release', '25', '-proc:none', '-encoding', 'UTF-8', '-d', str(destination)]
            subprocess.run([str(inputs['javac']), *options, *map(str, files)], cwd=directory, env=env,
                           stdout=output, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=45, check=True,
                           creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    return launcher, probe


def launch(cmd, profile, env, log, receipt):
    with log.open('ab') as output:
        child = subprocess.Popen(cmd, cwd=profile, env=env, stdin=subprocess.DEVNULL, stdout=output,
                                 stderr=subprocess.STDOUT, creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        receipt['launch_attempted'] = True
        try:
            child.wait(timeout=180)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait(timeout=10)
            raise
        finally:
            receipt['jvm_exit'] = child.poll()
            receipt['child_exit_confirmed'] = child.returncode is not None


def run(args, inputs):
    scratch = args.scratch.resolve(strict=True)
    require(scratch == inputs['build'].parents[2] / 'run', 'Use the canonical forge-validation/run slot parent')
    results = SLOT['receipt_directory'](scratch, None)
    receipt = results / args.receipt_name
    failure_log = results / f'{receipt.stem}-failed.log'
    require(not any(p.exists() or p.is_symlink() for p in (receipt, failure_log)), 'Use a fresh receipt name')
    results.mkdir(exist_ok=True)
    slot, identity = SLOT['reserve_runtime'](scratch)
    proof = {'schema': 1, 'status': 'FAIL', 'baseline': 'source-rebuild-26.3', 'execution': 'unpublished GameTestServer',
             'sha256': inputs['sha256'].copy(), 'classpath_jars_verified': inputs['classpath_jars_verified'],
             'launch_attempted': False, 'child_exit_confirmed': False, 'jvm_exit': None}
    log = slot / 'neoforge.log'
    published = False
    try:
        try:
            profile, tmp = slot / 'profile', slot / 'tmp'
            REFERENCE_TOOLS['stage_profile'](profile)
            tmp.mkdir()
            home = profile / 'home'
            env = {key: value for key, value in os.environ.items() if key.upper() not in
                   {'CLASSPATH', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS'}}
            env.update(JAVA_HOME=str(inputs['java_home']), TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp),
                       USERPROFILE=str(home), HOME=str(home), APPDATA=str(home), LOCALAPPDATA=str(home))
            launcher, probe = compile_fixture(inputs, slot, env, log)
            jar = profile / 'mods/rb26-honey-item-probe.jar'
            with ZipFile(jar, 'x') as mod:
                mod.writestr('META-INF/neoforge.mods.toml', REFERENCE_TOOLS['MOD_METADATA'])
                for file in sorted(probe.rglob('*.class')):
                    mod.write(file, file.relative_to(probe).as_posix())
            proof['sha256']['fixture'] = SHA(jar)
            proof['sha256']['bootstrap_class'] = SHA(launcher / (LAUNCHER.replace('.', '/') + '.class'))
            cp = slot / 'runtime-classpath.args'
            REFERENCE_TOOLS['cp_argfile'](cp, [launcher, *inputs['classpath']])
            mod_folders = ';'.join(f'resourcefulbees%%{p.as_posix()}' for p in inputs['classpath'][:2])
            cmd = [str(inputs['java']), '@' + str(cp), *inputs['vm'], '-Djava.awt.headless=true',
                   '-Drb.reference.honeyContact=true', '-Dneoforge.enableGameTest=true', '-XX:ActiveProcessorCount=4',
                   '-XX:-UsePerfData', '-Xmx2G', '-Dfile.encoding=UTF-8', '-Djava.net.useSystemProxies=false',
                   '-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9',
                   f'-Dlog4j2.configurationFile={inputs["logger"].as_uri()}', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
                   f'-Dfml.modFolders={mod_folders}', LAUNCHER, '--gameDir', str(profile)]
            proof['command'] = cmd
            launch(cmd, profile, env, log, proof)
            proof['eula_or_server_properties_found'] = any(p.name.lower() in {'eula.txt', 'server.properties'}
                                                          for p in profile.rglob('*'))
            text = log.read_text(encoding='utf-8', errors='replace')
            require(proof['child_exit_confirmed'] and proof['jvm_exit'] == 0 and 'All 1 required tests passed' in text
                    and not proof['eula_or_server_properties_found'] and not (profile / 'crash-reports').exists(),
                    'Expected one successful unpublished GameTest with no dedicated settings')
            require((profile / 'config/resourceful-config-web.json').read_text(encoding='utf-8') == REFERENCE_TOOLS['CONFIG_WEB']
                    and not any(msg in text for msg in ('Resourceful Config Web Server started',
                                                       'Failed to start Resourceful Config Web Server')),
                    'Resourceful Config Web was not disabled')
            transcript = profile / CONTACT['RESULT']
            rows = transcript.read_text(encoding='utf-8').splitlines()
            require(rows, 'Empty modern contact transcript')
            matrix = {'sentinel': rows[-1], 'sha256': SHA(transcript), 'rows': rows[:-1]}
            proof['matrices'] = {'contact': matrix}
            CONTACT['validate_matrix'](matrix, 'parity')
            proof['status'] = 'PASS'
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        proof['log_tail'] = SLOT['log_tail'](log, 16000)
        safe = not proof['launch_attempted'] or proof['child_exit_confirmed']
        proof['runtime'] = {'path': str(slot), 'policy': 'discard_after_receipt' if safe else 'retain'}
        if proof['status'] != 'PASS' and log.is_file():
            with log.open('rb') as source, failure_log.open('xb') as target:
                shutil.copyfileobj(source, target)
            proof['failure_log'] = str(failure_log)
        RECEIPTS['publish_receipt'](slot, receipt, proof)
        published = True
    finally:
        if published and (not proof['launch_attempted'] or proof['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, slot, identity)
        else:
            print(f'Kept diagnostics or unconfirmed JVM at {slot}')
    print(f'{proof["status"]}: {receipt}')
    return 0 if proof['status'] == 'PASS' else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ready', required=True, type=Path)
    parser.add_argument('--check-inputs', action='store_true', help='Hash the existing inputs without using the runtime slot')
    parser.add_argument('--scratch', type=Path)
    parser.add_argument('--receipt-name', type=RECEIPTS['receipt_name'])
    args = parser.parse_args()
    if not args.check_inputs and (args.scratch is None or args.receipt_name is None):
        parser.error('A launch needs --scratch and --receipt-name')
    try:
        inputs = fixed_inputs(args.ready.resolve(strict=True))
        if args.check_inputs:
            print(json.dumps({'baseline': 'source-rebuild-26.3', 'classpath_jars_verified': inputs['classpath_jars_verified'],
                              'sha256': inputs['sha256']}, indent=2))
            return 0
        return run(args, inputs)
    except (OSError, ValueError, KeyError, BadZipFile, StopIteration) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
