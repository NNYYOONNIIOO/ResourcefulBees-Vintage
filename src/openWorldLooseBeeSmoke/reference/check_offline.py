"""Audit fixed local 26.3 inputs, compile the observer and test bytecode; never launch the game."""

import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import runpy
import shutil
import stat
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile

import verify as v

HERE = Path(__file__).resolve().parent
P = runpy.run_path(str(HERE.parents[1] / 'colonyGuiSmoke/reference/preflight.py'))
WORK, SLOT = P['WORK'], P['SLOT']
JAR_NAME = 'rb26-open-world-loose-bee-probe.jar'
STRIPPED = {'-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}


def launch_layout(preflight):
    """Render only. The coordinator owns any future visible launch and slot lifecycle."""
    plan = preflight['plan']
    args = [json.loads(line) for line in plan['files']['java.args'].splitlines()]
    removed = [token for token in args if token.startswith('-Drb26.controller.')]
    v.need(len(removed) == len(STRIPPED) and {token.split('=', 1)[0] for token in removed} == STRIPPED
           and args.count(P['DEV_MAIN']) == 1 and args.count('--username') == 1
           and args[args.index('--gameDir') + 1] == (SLOT / 'game').as_posix(), 'Unexpected audited client argument shape')
    args = [token for token in args if token not in removed]
    main = args.index(P['DEV_MAIN'])
    args[main:main] = [f'-Drb26.looseBee.plan={(SLOT / "plan.json").as_posix()}',
                       f'-Drb26.looseBee.witness={(SLOT / "witness.json").as_posix()}']
    args[args.index('--username') + 1] = 'RB26_LoosePilot'
    return dict(status='LAYOUT_NOT_LAUNCHED', argvfile=P['argfile'](args), spec=json.loads(plan['files']['spec.json']),
                options='renderDistance:10\nsimulationDistance:10\npauseOnLostFocus:true\n',
                observer=str(SLOT / 'game' / 'mods' / JAR_NAME))


def directory(path):
    info = path.lstat()
    v.need(path.resolve(strict=True) == path and stat.S_ISDIR(info.st_mode)
           and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
           f'Expected unlinked validation directory: {path}')
    return info


@contextmanager
def scratch():
    parent = WORK / 'tmp'
    directory(parent)
    path = parent / ('rb26-open-world-loose-offline-' + uuid4().hex)
    path.mkdir()
    identity = directory(path)
    try:
        yield path
    finally:
        directory(parent)
        v.need(path.parent == parent and os.path.samestat(identity, directory(path)), f'Offline directory replaced: {path}')
        shutil.rmtree(path)


def build(preflight, jar_out):
    verified = preflight['verified']
    cp = [Path(value) for value in verified['client_classpath_paths']]
    javahome = Path(verified['java_25']['home'])
    patched = Path(verified['patched_dev_jar']['path'])
    bus, = [path for path in cp if path.name == 'bus-8.0.5.jar']
    asm, = [path for path in cp if path.name == 'asm-9.10.1.jar']
    bound = {name: preflight['required_pins']['fixed_jars_sha256'][P[key]] for name, key in
             [('rb', 'RB_JAR'), ('patched', 'PATCHED'), ('neoforge', 'UNIVERSAL'), ('olympus', 'OLYMPUS')]}
    v.need(bound == v.PINS26, 'Audited artifacts are not this protocol baseline')
    if jar_out is not None:
        directory(WORK / 'tools')
        v.need(jar_out == WORK / 'tools' / JAR_NAME and not os.path.lexists(jar_out),
               'Optional output must be the new canonical observer JAR in validation tools')
    with scratch() as tmp:
        classes, tests = tmp / 'classes', tmp / 'tests'
        classes.mkdir()
        tests.mkdir()
        home = tmp / 'home'
        home.mkdir()
        override = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)) | dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
        env = {k: value for k, value in os.environ.items() if k.upper() not in
               {*override, 'CLASSPATH', 'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS'}} | override
        vm = ['-XX:-UsePerfData', '-Djava.io.tmpdir=' + str(tmp), '-Duser.home=' + str(home)]
        javm = ['-J' + arg for arg in vm]

        def java(tool, *args):
            result = subprocess.run([str(javahome / 'bin' / (tool + '.exe')), *map(str, args)], cwd=tmp, env=env,
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, encoding='utf-8', errors='replace', timeout=120)
            v.need(result.returncode == 0, f'{tool} failed ({result.returncode}):\n{result.stdout[-12000:]}')
            return result.stdout

        sources = sorted((HERE / 'java').rglob('*.java'))
        flags = ['--release', '25', '-proc:none', '-encoding', 'UTF-8']
        argfile = tmp / 'javac.args'
        argfile.write_text(P['argfile'](['-classpath', os.pathsep.join(map(str, cp)), *flags, '-d', str(classes), *map(str, sources)]),
                           encoding='utf-8', newline='\n')
        java('javac', *javm, '@' + str(argfile))
        jar = tmp / JAR_NAME
        java('jar', *javm, '--create', '--date=2000-01-01T00:00:00Z', '--file', jar,
             '-C', classes, '.', '-C', HERE / 'resources', '.')
        java('javac', *javm, '-classpath', os.pathsep.join(map(str, [jar, asm])), *flags,
             '-d', tests, HERE / 'offline/CheckNative.java')
        output = java('java', *vm, '-classpath', os.pathsep.join(map(str, [tests, jar, asm])),
                      'rb26.openworldloose.CheckNative', patched, bus, jar)
        line, = [text for text in output.splitlines() if text.startswith('CANONICAL_STACK ')]
        v.need(line.split()[1:] == v.STACK26, 'Python and Java disagree on the native path')
        raw = jar.read_bytes()
        if jar_out is not None:
            directory(WORK / 'tools')
            with jar_out.open('xb') as dest:
                dest.write(raw)
        return {'status': 'COMPILED_AND_CHECKED_NOT_LAUNCHED', 'probe_sha256': v.sha(raw),
                'exported_jar': str(jar_out) if jar_out is not None else None, 'check': output.splitlines()[0]}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('java-home', 'client-jar'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--preflight-only', action='store_true')
    parser.add_argument('--jar-out', type=Path, help='opt-in export after checks, only into the existing validation tools directory')
    a = parser.parse_args(argv)
    try:
        v.check_protocol()
        v.need(not (a.preflight_only and a.jar_out is not None), 'Preflight render cannot export a jar')
        report = P['audit'](P['default_build'](P['REBUILD']), WORK / 'inputs/mc-26.3.json', a.client_jar,
                            a.java_home, 'compact', baseline=P['REBUILD'])
        v.need(report['status'] == 'inputs_verified_not_launched' and not report['blockers'], str(report['blockers']))
        layout = launch_layout(report)
        result = layout if a.preflight_only else build(report, a.jar_out)
        print(json.dumps(result, indent=2))
        return 0
    except (ValueError, OSError, KeyError, BadZipFile, subprocess.SubprocessError) as error:
        print(f'26.3 loose-bee offline check rejected: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
