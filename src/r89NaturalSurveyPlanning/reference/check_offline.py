"""Build the fixed 26.3 diagnostic mod and run only engine-free offline checks."""

import copy
import hashlib
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import tomllib
from zipfile import ZIP_STORED, ZipFile, ZipInfo


HERE = Path(__file__).resolve().parent
WORK = HERE.parents[4] / 'work' / 'forge-validation'
BASE = WORK / 'colony-controller-ui' / 'source-rebuild-26.3'
JAVA = Path('D:/java25/bin')
GSON = 'gson-2.14.0.jar'
ASM = 'asm-9.10.1.jar'
ASM_TREE = 'asm-tree-9.10.1.jar'
PATCHED = 'minecraft-patched-26.3.0.46-beta.jar'
PINS = {
    PATCHED: 'c96c4110f6b40ef2b69d38939f43ad95e23eaddc3bc4f42cf77638af0ff0245c',
    'neoforge-26.3.0.46-beta-universal.jar': 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b',
    'bus-8.0.5.jar': '705e24f37752809499a5cd0c7dd31eaabf3d933c5d3b2060168e94e9ef62593a',
    'guava-33.6.0-jre.jar': 'dc573e1fca4fd5454f4a5fd3d7da2df03002876a4175bafc14a95980dd7713b3',
    'datafixerupper-10.0.21.jar': '3547cb1da8993fb7ebd42494d0e78997d2cfbe90c421f5efd022863e6909941e',
    'jspecify-1.0.0.jar': '1fad6e6be7557781e4d33729d49ae1cdc8fdda6fe477bb0cc68ce351eafdfbab',
    'mergetool-2.0.7-api.jar': 'e78f586e085206e3b5699bf0a8de3ee94c59dd34d8cd5b4033e8c58e5ac9c2ec',
    'commons-lang3-3.20.0.jar': '69e5c9fa35da7a51a5fd2099dfe56a2d8d32cf233e2f6d770e796146440263f4',
    'fastutil-8.5.18.jar': '9094ae67d01d0ad246f886f11ad557fc2e79c72cbf3feed83e1512a8ae90a74a',
    'loader-12.0.8.jar': '6f23a533f9c8380cc40072d84965b5564311cfa1983e332b49b90fc87d11ff29',
    'sponge-mixin-0.17.4+mixin.0.8.7.jar': '1f0ae44db7295f8626f33b1dc0ad7f043d8954a8d6847247875fcc5dfcecc934',
    'authlib-10.0.77.jar': '521672866582633a412c82171d3cfa416ecaccdf05a43baf809c16f9aec07068',
    'maven-artifact-3.9.16.jar': '54cc1c1ef932e3d4a903352111b42b4d3c3ed8e7a1d0de73b625309d9c3ad3e8',
    'brigadier-1.3.11.jar': '9d09cf4819de83dfcd38bcb212d5f2227131791cef3abbfca3321d6fb2b9a64d',
    ASM: 'ed825d10ab1399c8c0cb669e688cf0c8c82629b4c8399b58352b68e92ca10fcb',
    ASM_TREE: '3dfb0d5b6a106cd40b5b250e39935fbf2f927f4477546a5369a3ac609cf0506b',
    GSON: '2cbd119bf1961c28788310963dc80ba65f58cdeec1dd139c8bdb1240faa2c36f',
}


def need(condition, message):
    if not condition:
        raise ValueError(message)


def classpath():
    report = json.loads((BASE / 'controller-client-ready.json').read_bytes())
    recorded = [Path(path) for path in report['classpath_audit']['jar_sha256']]
    paths = {}
    for name, digest in PINS.items():
        hit = [path for path in recorded if path.name == name]
        need(len(hit) == 1 and hit[0].is_absolute(), f'Missing/ambiguous fixed input: {name}')
        path, = hit
        need(hashlib.sha256(path.read_bytes()).hexdigest() == digest, f'Wrong SHA-256 for {path}')
        paths[name] = path
    need(paths[PATCHED].parent == BASE / 'build' / 'moddev' / 'artifacts',
         'Patched jar must come from the fixed source rebuild')
    return paths


def replay_synthetic(plan, design, scratch):
    for i in range(1, 5):
        lane_id = f's{i:02d}-reference'
        lane = next(lane for lane in design['lanes_in_order'] if lane['lane'] == lane_id)
        cohort = design['cohorts'][i - 1]
        path = scratch / lane_id
        screen, shortlist, exact = ((path / f'{lane_id}.{name}.json').read_bytes() for name in ('screen', 'shortlist', 'exact'))
        request, cache = plan['shortlist'](cohort, lane, screen)
        need(shortlist == plan['encode'](request), f'{lane_id}: shortlist bytes differ from Python')
        confirmation = plan['confirm'](lane, request, cache, exact)
        rows = plan['decode'](exact)['candidates']
        need(screen == plan['encode'](plan['decode'](screen)) and exact == plan['encode'](plan['decode'](exact)),
             f'{lane_id}: projection bytes are not canonical')
        expected = [['SCREEN_SURFACE', list(p)] for p in cohort['screen_xz']]
        for pick in request['finalists'][:len(rows)]:
            expected.append(['EXACT_CENTER', list(pick['center_xz'])])
            expected.extend(['EXACT_SURFACE', list(p)] for p in pick['new_surface_xz'])
        need(expected == json.loads((path / 'reads.fixture.json').read_bytes())
             and len(expected) == confirmation['expected_native_reads'], f'{lane_id}: actual ordered reads differ')
        expected_status = plan['ANCHOR'] if i in (1, 3) else plan['EXHAUSTED']
        need(confirmation['status'] == expected_status and len(rows) == (3, 12, 1, 12)[i - 1],
             f'{lane_id}: wrong synthetic stop')
        scores = [sum(cell['biome'] == plan['PLAINS'] for cell in row['cells']) for row in rows]
        if i == 1:
            need(rows[0]['standing'] == 'unsafe' and rows[1]['biome'] != plan['PLAINS'] and scores == [52] * 3,
                 'Unsafe and non-Plains centers must still have full exact rows')
        elif i == 3:
            need(request['finalists'][0]['coarse_plains'] == 0 and scores == [39], 'Need exact 39 with zero proxy')
        elif i == 4:
            need(scores[0] == 38 and max(scores) == 38, 'Need to reject exact 38/52')



def package(classes, design, scratch):
    meta = (HERE / 'resources/META-INF/neoforge.mods.toml').read_bytes()
    mixins = (HERE / 'resources/rb_r89_reference.mixins.json').read_bytes()
    config = json.loads(mixins)
    mod = tomllib.loads(meta.decode('utf-8'))
    need(mod['mods'][0]['modId'] == 'rb_r89_reference' and mod['mixins'] == [{'config': 'rb_r89_reference.mixins.json'}]
         and config['required'] is True and config['compatibilityLevel'] == 'JAVA_25'
         and config['package'] == 'rb26.r89survey.mixin' and config['injectors']['defaultRequire'] == 1
         and config['client'] == ['OverworldCheckpoint', 'NoChunkScheduling', 'NoChunkTicks'], 'Wrong packaged mixin registration')
    entries = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')}
    need(all(p.startswith('rb26/r89survey/') for p in entries) and 'rb26/r89survey/ReferenceEntry.class' in entries,
         'Packaged diagnostic has an unexpected class root')
    entries.update({'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n',
                    'META-INF/neoforge.mods.toml': meta, 'META-INF/rb-r89-design.json': design,
                    'rb_r89_reference.mixins.json': mixins})
    jar = scratch / 'rb-r89-reference.jar'
    with ZipFile(jar, 'x', compression=ZIP_STORED) as dest:
        for name, raw in sorted(entries.items()):
            dest.writestr(ZipInfo(name), raw)
    return jar


def archive_cases(plan, scratch):
    api = runpy.run_path(str(HERE / 'archive.py'))
    encode, sha, quiet, checkpoint = (api[k] for k in ('encode', 'sha', 'QUIET', 'CHECKPOINT'))
    lane, run = 's01-reference', '00000000-0000-0000-0000-000000000089'
    fake = scratch / lane
    archive = scratch / 'SYNTHETIC-archive-fixture'
    archive.mkdir()
    (archive / 'FIXTURE_ONLY.txt').write_text('Engine-free, not native evidence.\n', encoding='utf-8')
    projections = {part: (fake / f'{lane}.{part}.json').read_bytes() for part in ('screen', 'shortlist', 'exact')}
    for part, raw in projections.items():
        (archive / f'{lane}.{part}.json').write_bytes(raw)
    request = encode(api['request'](lane, run))
    (archive / 'request.json').write_bytes(request)
    seed, save = '2055415904035814620', 'rb-r89-' + run
    ident = dict(design_sha256=api['PIN'], lane=lane, world_seed=seed, pid=89)
    audit_ident = ident | dict(run_id=run, save_id=save, request_sha256=sha(request))
    start = encode(audit_ident | dict(schema=plan['schema']('reference-start'), runtime_version='25.0.3+9-LTS',
                                      loaded_versions={'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1', 'olympus': '1.9.5'},
                                      code_sources={kind: 'fixture:' + kind for kind in ('entry', 'minecraft', 'neoforge')}))
    (archive / 'reference.start.json').write_bytes(start)
    reads = [dict(phase=phase, xz=point, before=quiet.copy(), after=quiet.copy())
             for phase, point in json.loads((fake / 'reads.fixture.json').read_bytes())]
    rows = plan['decode'](projections['exact'])['candidates']
    terrain = ident | dict(schema=plan['schema']('reference-preinit-terrain'), checkpoint=checkpoint,
                           phase='pre_initialization_noise_column', evidence='local_capture_requires_host_attestation',
                           observation=plan['NOT_OBSERVED'], before=quiet, after=quiet, reads=reads,
                           surface_reads=len(reads) - len(rows), center_reads=len(rows), qualified=True, candidates=rows,
                           world=dict(save=save, dimension='minecraft:overworld', preset='minecraft:normal', structures=True,
                                      bonus_chest=False, height_bounds=[-64, 319],
                                      seed_readback={k: seed for k in ('level', 'options', 'random_state')}))
    terrain.update({f'{part}_sha256': sha(raw) for part, raw in projections.items()})
    stop = audit_ident | dict(schema=plan['schema']('reference-stop'), status='SERVER_STOPPED_CLIENT_STOP_REQUESTED',
                             checkpoint=checkpoint, trace=api['TRACE'], forbidden_attempts=0, start_sha256=sha(start),
                             before_stop=quiet, after_stop=quiet)

    def write_terrain(t):
        raw = encode(t)
        (archive / 'terrain.json').write_bytes(raw)
        return sha(raw)

    def rejected():
        try:
            api['audit'](archive)
        except (ValueError, OSError):
            return
        raise ValueError('Invalid synthetic archive passed')

    digest = write_terrain(terrain)
    rejected()  # Also rejects an otherwise complete read with no stop marker.
    stop_raw = encode(stop | {'terrain_sha256': digest})
    (archive / 'reference.stop.json').write_bytes(stop_raw)
    need(api['audit'](archive)['status'] == 'REFERENCE_ARCHIVE_STRUCTURALLY_REPLAYED_NOT_ATTESTED', 'Wrong archive status')
    for case in ('extra', 'holder', 'order', 'seed'):
        bad = copy.deepcopy(terrain)
        if case == 'extra':
            bad['reads'].append(bad['reads'][-1])
        elif case == 'holder':
            bad['reads'][0]['after']['visible_holders'] = 1
        elif case == 'order':
            bad['reads'][0], bad['reads'][1] = bad['reads'][1], bad['reads'][0]
        else:
            bad['world']['seed_readback']['random_state'] = '0'
        (archive / 'reference.stop.json').write_bytes(encode(stop | {'terrain_sha256': write_terrain(bad)}))
        rejected()
    write_terrain(terrain)
    (archive / 'reference.stop.json').write_bytes(encode(stop | {'terrain_sha256': digest, 'forbidden_attempts': 1}))
    rejected()
    (archive / 'reference.stop.json').write_bytes(stop_raw)
    (archive / f'{lane}.shortlist.json').write_bytes(projections['shortlist'] + b'\n')
    rejected()
    print('FIXTURE_ONLY: 1 structural archive replay, 7 archive rejections')


def check():
    jars = classpath()
    tmp = WORK / 'tmp'
    need(tmp.is_dir() and tmp.resolve() == tmp, 'Expected the existing canonical forge-validation/tmp')
    scratch = Path(tempfile.mkdtemp(prefix='r89-natural-reference-', dir=tmp))
    print(f'Isolated scratch: {scratch}', flush=True)
    home, classes, tests = (scratch / name for name in ('home', 'classes', 'tests'))
    for directory in (home, classes, tests):
        directory.mkdir()
    env = os.environ.copy()
    for key in ('CLASSPATH', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS'):
        env.pop(key, None)
    env.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(scratch)))
    env.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
    vm = ('-XX:-UsePerfData', '-Duser.language=en', f'-Djava.io.tmpdir={scratch}', f'-Duser.home={home}')
    javac = (JAVA / 'javac.exe', *('-J' + flag for flag in vm), '--release', '25', '-proc:none', '-encoding', 'UTF-8')

    def run(*args):
        result = subprocess.run(list(map(str, args)), cwd=scratch, env=env, stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=120, check=False)
        text = result.stdout.decode('utf-8', errors='replace')
        need(result.returncode == 0, f'{Path(args[0]).name} failed ({result.returncode}):\n{text}')
        if text:
            print(text, end='')

    sources = HERE / 'java' / 'rb26' / 'r89survey'
    run(*javac, '-classpath', os.pathsep.join(map(str, jars.values())), '-d', classes,
        *sorted(sources.rglob('*.java')))
    print('COMPILED_NOT_LAUNCHED: fixed 26.3 pre-init sources')

    plan = runpy.run_path(str(HERE.parent / 'plan.py'))
    design = plan['frozen_design'](plan['PLAN_SHA256'])
    raw_design = scratch / 'design.json'
    raw_design.write_bytes(plan['encode'](design))
    jar = package(classes, raw_design.read_bytes(), scratch)
    fixture_cp = os.pathsep.join(map(str, (jar, jars[GSON], jars[ASM], jars[ASM_TREE])))
    run(*javac, '-classpath', fixture_cp, '-d', tests, *sorted((HERE / 'offline').rglob('*.java')))
    fixture_vm = (JAVA / 'java.exe', *vm, '-classpath', str(tests) + os.pathsep + fixture_cp)
    run(*fixture_vm, 'rb26.r89survey.SurveyLaneFixture', raw_design, scratch)
    replay_synthetic(plan, design, scratch)
    print('FIXTURE_ONLY: 4 canonical shortlist/replay/read-trace comparisons passed')
    run(*fixture_vm, 'rb26.r89survey.EntryFixture', raw_design, jars[PATCHED], jar)
    archive_cases(plan, scratch)
    print(f'PACKAGED_NOT_LAUNCHED {jar} SHA256={hashlib.sha256(jar.read_bytes()).hexdigest()}')


if __name__ == '__main__':
    try:
        check()
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        print(f'R89 reference offline check failed: {error}', file=sys.stderr)
        sys.exit(2)
