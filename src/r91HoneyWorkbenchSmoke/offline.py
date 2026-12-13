"""Read-only fixture/trace checks and an isolated javac/SRG build. No world or launcher access."""

import argparse
from collections import Counter
from copy import deepcopy
from hashlib import file_digest
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
from uuid import UUID
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
VALIDATION = ROOT / 'work/forge-validation'
PORT = ROOT / 'outputs/ResourcefulBees-Vintage-Forge-1.12.2-r91.jar'
BASELINE = ROOT / 'outputs/ResourcefulBees-Vintage-Forge-1.12.2-r90.jar'
FFD = VALIDATION / ('inputs/maven/curse/maven/farmers-future-delight-1637097/'
                    '9983436/farmers-future-delight-1637097-9983436.jar')
DONOR = VALIDATION / 'colony-controller-ui/source-rebuild-26.3/build/libs/resourcefulbees-2.0.1-alpha.1.jar'
PORT_SHA = 'ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088'
BASELINE_SHA = '8d9f2feb8b88e5e5a72dd1f790d8b0a80b8c8db297a210278a6544bbf02fe99b'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
DONOR_SHA = 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7'
PACKAGE = 'local/rb112/r91honey/'
ARTIFACT = 'rb-r91-honey-workbench-srg.jar'
LEASE, REQUEST = '.rb-r91-honey-lease', '.rb-r91-honey-request'
NONCE, WORLD = re.compile(r'[0-9a-f]{32}'), re.compile(r'rb112-[a-z0-9_-]{1,52}')
LAYOUTS = ((0, 2, 4, 6, 8), (7, 5, 3, 1, 0))
MODES = ('PICKUP', 'QUICK_MOVE')
TYPE = 'minecraft:crafting_shapeless'
RECIPE_CLASS = 'net.minecraft.item.crafting.ShapelessRecipes'
PORT_PREFIX = 'assets/resourcefulbees/recipes/'


def need(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as file:
        return file_digest(file, 'sha256').hexdigest()


def unique(pairs):
    obj = dict(pairs)
    need(len(pairs) == len(obj), 'duplicate JSON key')
    return obj


def parse(data):
    return json.loads(data, object_pairs_hook=unique)


def exact(actual, expected, label):
    # Strict JSON equality, including number vs boolean and explicit null vs missing key.
    need(json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True), f'wrong {label}: {actual!r}')


# Keep the same oracle bytes when Git checks out JSON with CRLF on Windows.
CATALOG_BYTES = (HERE / 'cases.json').read_text(encoding='utf-8').encode('utf-8')
CASES = parse(CATALOG_BYTES)


def switches(profile, nonce, world):
    """Add to the existing stock transport's JVM options; this does not open a save."""
    need(NONCE.fullmatch(nonce) and WORLD.fullmatch(world), 'bad phase nonce/world')
    need(profile.is_absolute() and profile.name == 'client', 'expected the leased stock client path')
    return [f'-Drb.r91Honey.{key}={value}' for key, value in {'run': nonce, 'world': world, 'game': profile}.items()]


def names(jar):
    files = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
    need(len(files) == len(set(files)), 'ambiguous duplicate JAR member')
    return set(files)


def assets():
    for file, pin in ((PORT, PORT_SHA), (BASELINE, BASELINE_SHA), (FFD, FFD_SHA), (DONOR, DONOR_SHA)):
        need(sha(file) == pin, f'wrong frozen input: {file}')
    need(len(CASES) == 5, 'expected five conversions')
    paths = {rid: PORT_PREFIX + rid.split(':', 1)[1] + '.json' for rid in CASES}
    with ZipFile(PORT) as r91, ZipFile(BASELINE) as r90, ZipFile(FFD) as ffd, ZipFile(DONOR) as donor:
        new, old = ({p for p in names(zip_file) if p.startswith(PORT_PREFIX)} for zip_file in (r91, r90))
        need(new - old == set(paths.values()) and old <= new, 'R91 does not add exactly the five recipe paths')
        ffd_meta = parse(ffd.read('mcmod.info'))
        exact([(m['modid'], m['version'], m['mcversion']) for m in ffd_meta],
              [('farmers_future_delight', '1.7.1', '1.12.2')], 'official FFD metadata')
        need({'assets/farmers_future_delight/models/item/honey_block.json',
              'assets/farmers_future_delight/blockstates/sculk_catalyst.json'} <= names(ffd), 'wrong FFD assets')
        names(donor)
        for rid, spec in CASES.items():
            modern = parse(donor.read('data/resourcefulbees/recipe/' + rid.split(':', 1)[1] + '.json'))
            target = parse(r91.read(paths[rid]))
            need(modern['type'] == target['type'] == TYPE, f'not native shapeless: {rid}')
            expected_result = dict(item=spec['output'], **({'count': spec['count']} if spec['count'] != 1 else {}))
            exact(target['result'], expected_result, f'R91 result {rid}')
            donor_output = modern['result']['id']
            if rid == 'resourcefulbees:crafting/honey_bucket_to_block':
                need(donor_output == 'minecraft:honey_block', 'wrong 26.3 honey block')
                donor_output = 'farmers_future_delight:honey_block'
            exact((donor_output, modern['result'].get('count', 1)), (spec['output'], spec['count']), f'donor result {rid}')
            exact(sorted(modern['ingredients']), sorted(spec['inputs']), f'donor ingredients {rid}')
            exact(sorted(target['ingredients'], key=lambda item: item['item']),
                  [dict(item=i) for i in sorted(spec['inputs'])], f'R91 ingredients {rid}')
            exact(spec['remainders'], ['minecraft:glass_bottle' if i == 'resourcefulbees:rainbow_honey_bottle' else None
                                       for i in spec['inputs']], f'remainder oracle {rid}')
    print('OFFLINE_ASSETS_OK 5/5 sealed R91 projections from 26.3; official FFD 1.7.1/9983436; no game')


def inspect_probe(path):
    manifest = 'META-INF/MANIFEST.MF'
    markers = {
        'R91HoneyWorkbenchProbe': (b'func_187098_a', b'func_71053_j', b'func_175586_a'),
        'R91HoneyWorkbenchProbe$Wire': (b'func_148840_b', b'CPacketClickWindow', b'SPacketConfirmTransaction'),
        'NativeWorkbench': (b'field_75162_e', b'field_75160_f', b'func_192413_b', b'func_180468_a'),
    }
    catalog = PACKAGE + 'cases.json'
    with ZipFile(path) as jar:
        fields = names(jar)
        required = {manifest, catalog, *(PACKAGE + cls + '.class' for cls in markers)}
        need(required <= fields and jar.read(catalog) == CATALOG_BYTES and jar.testzip() is None, 'bad sidecar JAR')
        for name in fields - {manifest, catalog}:
            need(name.startswith(PACKAGE) and name.endswith('.class')
                 and jar.read(name).startswith(bytes.fromhex('cafebabe00000034')), 'not a private Java 8 class')
        for cls, needles in markers.items():
            need(all(tag in jar.read(PACKAGE + cls + '.class') for tag in needles), f'wrong SRG links in {cls}')
    return sha(path)


def build(args):
    assets()
    # Reuse the neighboring stock workbench's read-only mapped API/TSRG/Library pins, not its runner.
    api = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'build-probe.py'))
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    mapped_version = api['MAPPED']
    mapped = api['pinned'](cache / 'forge_gradle/minecraft_user_repo/net/minecraftforge/forge' / mapped_version
                           / f'forge-{mapped_version}.jar', api['MAPPED_SHA'])
    mapping = api['pinned'](VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg', api['MAPPING_SHA'])
    special, *libs = (api['cached_jar'](cache, *row) for row in api['LIBS'])
    classpath = (mapped, *libs)
    job = args.out_dir.absolute()
    tmp = VALIDATION / 'tmp'
    need(tmp.resolve(strict=True) == tmp and job.resolve() == job and job.is_relative_to(tmp) and job != tmp
         and job.parent.is_dir() and not os.path.lexists(job), 'build needs fresh non-redirected scratch under validation tmp')
    job.mkdir()
    classes, temp, home = (job / n for n in ('classes', 'tmp', 'home'))
    for d in classes, temp, home:
        d.mkdir()
    isolated = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *isolated}
    env = {key: value for key, value in os.environ.items() if key.upper() not in discard} | isolated
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    jdk = args.java_home.resolve(strict=True) / 'bin'

    def run(log, executable, *argv):
        result = subprocess.run([str(jdk / f'{executable}.exe'), *argv], cwd=job, env=env, capture_output=True, timeout=90)
        raw = result.stdout + result.stderr
        (job / log).write_bytes(raw)
        need(result.returncode == 0, f'{executable} failed ({result.returncode}); see {job / log}')
        return raw

    version = run('java-version.log', 'java', *flags, '-version')
    need(b'version "1.8.0_202"' in version and b'64-Bit' in version, 'need Java 8u202 x64')
    sources = sorted((HERE / 'java' / PACKAGE).glob('*.java'))
    run('javac.log', 'javac', *[f'-J{x}' for x in flags], '-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-sourcepath', str(classes), '-cp', os.pathsep.join(map(str, classpath)), '-d', str(classes), *map(str, sources))
    mcp, srg, probe = (job / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', ARTIFACT))
    archive = api['archive']
    archive(mcp, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    run('remap.log', 'java', *flags, '-cp', os.pathsep.join(map(str, (special, *classpath))),
        'net.md_5.specialsource.SpecialSource', '--live', '-i', str(mcp), '-o', str(srg), '-m', str(mapping))
    with ZipFile(srg) as jar:
        remapped = {name: jar.read(name) for name in names(jar) if name.endswith('.class')}
    archive(probe, remapped | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n', PACKAGE + 'cases.json': CATALOG_BYTES})
    digest = inspect_probe(probe)
    (job / 'inputs.sha256').write_text(''.join(f'{sha(path)}  {path}\n' for path in (PORT, BASELINE, DONOR, FFD, mapped, mapping,
                                                                                     special, *libs, *sources, HERE / 'cases.json')), encoding='utf-8')
    print(f'OFFLINE_SRG_OK {digest} {probe}; not launched')


def stack(item, count=1):
    return None if item is None else {'item': item, 'meta': 0, 'count': count}


def trial_expected(rid, spec, mode, window, action):
    normal = mode == MODES[0]
    matrix, remainder = [None] * 9, [None] * 9
    for slot, ingredient, rest in zip(LAYOUTS[0 if normal else 1], spec['inputs'], spec['remainders']):
        matrix[slot], remainder[slot] = stack(ingredient), stack(rest)
    out = stack(spec['output'], spec['count'])
    before = dict(grid=matrix, result=out, cursor=None, bag=[])
    after = dict(grid=remainder, result=None, cursor=out if normal else None, bag=[] if normal else [out])
    return dict(recipe=rid, mode=mode, registered_remainders=remainder, server_before=before, client_before=before,
                server_after=after, client_after=after, item_drops=0, craft_events=[out],
                click=dict(kind='click', window=window, slot=0, button=0, mode=mode, action=action,
                           clicked=out if normal else None),
                confirm=dict(kind='confirm', window=window, action=action, accepted=True))


def trace_expected(nonce, world, probe_hash, owner, window):
    return dict(schema='rb-r91-honey-workbench/v1', run=nonce, world=world, owner=owner, forge='14.23.5.2859', java='1.8.0_202',
                port_sha256=PORT_SHA, ffd_sha256=FFD_SHA, sidecar_sha256=probe_hash, transport='integrated-local',
                input='PlayerControllerMP.windowClick', window=window, close_packet=dict(kind='close', window=window),
                same_world_inventory_empty_table_removed=True, status='PHASE_PASS')


def check_trace(trace, nonce, world, probe_hash):
    need(NONCE.fullmatch(nonce) and WORLD.fullmatch(world), 'bad expected phase nonce/world')
    owner, window = trace['owner'], trace['window']
    need(str(UUID(owner)) == owner and type(window) is int and 0 < window <= 100, 'bad owner/window')
    exact({key: value for key, value in trace.items() if key not in ('registry', 'trials')},
          trace_expected(nonce, world, probe_hash, owner, window), 'phase header/close')
    registry, rows = trace['registry'], trace['trials']
    need(set(registry) == set(CASES) and len(rows) == 2 * len(CASES), 'need five registry rows and ten native takes')
    numbers, actions = set(), set()
    for index, (rid, spec) in enumerate(CASES.items()):
        observed = registry[rid]
        number = observed['numeric_id']
        need(type(number) is int and number >= 0 and number not in numbers, 'bad or aliased recipe numeric ID')
        numbers.add(number)
        sort_key = lambda item: json.dumps(item, sort_keys=True)
        exact(observed | {'ingredients': sorted(observed['ingredients'], key=sort_key)},
              dict(numeric_id=number, ingredients=sorted(map(stack, spec['inputs']), key=sort_key),
                   output=stack(spec['output'], spec['count']), **{'class': RECIPE_CLASS}), f'registry row {rid}')
        for i, mode in enumerate(MODES):
            row = rows[index * 2 + i]
            action = row['click']['action']
            need(type(action) is int and -32768 <= action <= 32767 and action not in actions, 'bad or repeated transaction number')
            actions.add(action)
            exact(row, trial_expected(rid, spec, mode, window, action), f'{rid} {mode}')


def verify(args):
    probe_hash = inspect_probe(args.probe)
    path = VALIDATION / 'tmp' / ('r91-honey-native-' + args.run) / 'trace.json'
    need(NONCE.fullmatch(args.run) and path.resolve(strict=True) == path and path.is_file(), 'missing or redirected phase trace')
    with path.open('rb') as stream:
        data = stream.read(65537)
    need(0 < len(data) <= 65536, 'missing/oversized phase trace')
    check_trace(parse(data), args.run, args.world, probe_hash)
    print('PHASE_TRACE_OK five registered recipes, ten accepted native takes, same-world cleanup; check host evidence separately')


def fixture_tests():
    nonce, world, probe = 'a' * 32, 'rb112-r91-fixture-only', 'b' * 64
    sample = trace_expected(nonce, world, probe, '00000000-0000-0000-0000-000000000001', 1)
    sample['registry'] = {rid: dict(numeric_id=n, ingredients=list(map(stack, spec['inputs'])),
                                   output=stack(spec['output'], spec['count']), **{'class': RECIPE_CLASS})
                          for n, (rid, spec) in enumerate(CASES.items())}
    sample['trials'] = [trial_expected(rid, spec, mode, 1, 2 * n + i + 1)
                        for n, (rid, spec) in enumerate(CASES.items()) for i, mode in enumerate(MODES)]
    sample = parse(json.dumps(sample))  # Break object aliases as in a real JSON trace.
    check_trace(sample, nonce, world, probe)
    mutations = (
        lambda t: t.update(run='0' * 32),
        lambda t: t['registry'].pop(next(iter(CASES))),
        lambda t: t['trials'].pop(),
        lambda t: t['trials'][0]['server_after']['grid'].__setitem__(0, stack('minecraft:bucket')),
        lambda t: t['trials'][4]['client_after']['grid'].__setitem__(2, None),
        lambda t: t['trials'][5]['server_after'].update(bag=[], cursor=stack('resourcefulbees:rainbow_honey_bucket')),
        lambda t: t['trials'][5]['confirm'].update(accepted=False),
        lambda t: t['trials'][9]['craft_events'].clear(),
        lambda t: t['close_packet'].update(window=2),
    )
    for mutate in mutations:
        bad = deepcopy(sample)
        mutate(bad)
        try:
            check_trace(bad, nonce, world, probe)
        except ValueError:
            continue
        raise ValueError('trace verifier accepted a mutated fixture')
    print(f'OFFLINE_TRACE_FIXTURES_OK 1 valid shape, {len(mutations)} rejected mutations (in memory; no real trace)')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('assets')
    commands.add_parser('fixture-tests')
    builder = commands.add_parser('build')
    builder.add_argument('--out-dir', type=Path, required=True)
    builder.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    builder.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    verifier = commands.add_parser('verify')
    verifier.add_argument('--probe', type=Path, required=True)
    verifier.add_argument('--run', required=True)
    verifier.add_argument('--world', required=True)
    args = parser.parse_args()
    try:
        if args.command == 'assets':
            assets()
        elif args.command == 'fixture-tests':
            fixture_tests()
        elif args.command == 'build':
            build(args)
        else:
            verify(args)
    except (OSError, ValueError, TypeError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
