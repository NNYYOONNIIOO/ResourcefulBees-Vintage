"""Use a replay-verified 26.3 End scout's complete central frame for a native nest census."""

import argparse
from io import BytesIO
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import UUID, uuid4
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REFERENCE = HERE.parent / 'reference'
PLAINS = HERE.parents[1] / 'openWorldBeeSmoke/reference'
sys.dont_write_bytecode = True
sys.path.insert(0, str(REFERENCE))
S = runpy.run_path(str(REFERENCE / 'run-reference.py'))
C, P, RUNTIME = (S[key] for key in ('c', 'P', 'RUNTIME'))
WORK, SLOT = S['WORK'], S['SLOT']
require, parse, sha = C.require, C.parse, C.sha
publish, encoded, utc = (S[key] for key in ('publish', 'encoded', 'utc'))
SCOUT_RECEIPT = WORK / 'receipts/rb26-end-scout-pilot-01/receipt.json'
SCOUT_SHA = '9eecf865affab18521d25614528fc9ce4075e289c1b13c379b298fddc6030fbf'
RAW_SHA = '31bfa6e3168441209eff05ba45da5a85fd0c2154fb12eb64bc8dff76d34fb23f'
PROBE = 'rb26-end-central-nest-census.jar'
RECEIPT = 'rb26-end-central-nest-receipt/v1'
FULL, FEATURES = 'minecraft:full', 'minecraft:features'
FEATURE_OR_LATER = {FEATURES, 'minecraft:initialize_light', 'minecraft:light', 'minecraft:spawn', FULL}
MOD = 'rb26_end_nest_census'
SOURCE = 'end-nests.json'
PLAN = 'end-plan.json'
PROTOCOL_FILE = 'protocol.json'
PLAN_PROPERTY = '-Drb26.endscout.census.plan_sha256='
PILOT = C.parse(C.COMMON['protocol_bytes']())
CENTRAL_RULES = PILOT['layers']['central_end']
CENTRAL_CELLS = frozenset(C.COMMON['candidate_positions'](CENTRAL_RULES))
JAVA = [*sorted((HERE / 'java').rglob('*.java')),
        *(path for path in S['SOURCES'] if path.name != 'EndScoutEntry.java'),
        *(PLAINS / 'java/rb26/openworld' / name for name in ('NativeNestTrace.java', 'mixin/WorldGenRegionObserver.java'))]
RESOURCES = [(HERE / 'resources', 'META-INF/neoforge.mods.toml'),
             (REFERENCE / 'resources', 'rb26_end_blind_scout.mixins.json'),
             (PLAINS / 'resources', 'rb26_open_world_census.mixins.json')]
REPLAY_FILES = {PLAN, SOURCE, PROBE, 'preflight.json', 'desktop.txt', 'client.log'}


def request_rows(targets):
    require(type(targets) is list and CENTRAL_RULES['minimum_frame_chunks'] <= len(targets) <= len(CENTRAL_CELLS),
            'Central frame outside the admitted target count')
    require(all(type(cell) is list and len(cell) == 2 and all(type(n) is int for n in cell)
                and tuple(cell) in CENTRAL_CELLS for cell in targets), 'Target outside the central geometry')
    ordered = list(map(tuple, targets))
    cells = set(ordered)
    order = lambda p: (p[1], p[0])
    require(ordered == sorted(cells, key=order), 'Expected unique targets in the frozen central frame order')
    halo = {(x + dx, z + dz) for x, z in cells for dz in (-1, 0, 1) for dx in (-1, 0, 1)}
    return [[x, z, FULL if (x, z) in cells else FEATURES] for x, z in sorted(halo, key=order)]


def plan_for(targets, run_id, *, seed=PILOT['world']['world_seed'], digest=None, scout_sha=SCOUT_SHA, raw_sha=RAW_SHA):
    require(str(UUID(run_id)) == run_id, 'Invalid census UUID')
    requests = request_rows(targets)
    if digest is None:
        require(len(targets) == 113 and len(requests) == 171, 'Expected the frozen pilot 113 targets and 171 requests')
    return {'schema': 'rb26-end-central-nest-plan/v1', 'run_id': run_id, 'world_seed': seed,
            'protocol_sha256': digest or C.PROTOCOL, 'scout_receipt_sha256': scout_sha, 'scout_raw_sha256': raw_sha,
            'targets': targets, 'requests': requests}


def frozen_plan(scout_receipt, run_id, expected_protocol_sha256=None):
    scout_receipt = scout_receipt.resolve(strict=True)
    data = scout_receipt.read_bytes()
    scout_sha = sha(data)
    if expected_protocol_sha256 is None:
        require(scout_sha == SCOUT_SHA, 'Expected the frozen rb26-end-scout-pilot-01 receipt bytes')
    else:
        expected_protocol_sha256 = C.protocol_sha(expected_protocol_sha256)
    proof = parse(data)
    status, _ = C.replay(scout_receipt.parent, proof, expected_protocol_sha256)
    require(status == 'SCOUTED', f'Cannot census a native End scout with status {status}')
    raw = (scout_receipt.parent / 'end-raw.json').read_bytes()
    raw_sha = sha(raw)
    require(raw_sha == proof['files']['end-raw.json'] and (expected_protocol_sha256 is not None or raw_sha == RAW_SHA),
            'Native End scout raw bytes changed')
    sampled = parse(raw)
    return encoded(plan_for(sampled['central_end']['frame'], run_id, seed=sampled['world_seed'], digest=expected_protocol_sha256,
                            scout_sha=scout_sha, raw_sha=raw_sha))


def census_origins(preflight):
    return C.pinned_origins(preflight) | {'sidecar': str(SLOT / 'game/mods' / PROBE)}


def compile_probe(preflight, work):
    verified = preflight['verified']
    tmp, classes = work / 'tmp', work / 'classes'
    tmp.mkdir()
    classes.mkdir()
    args, jar = work / 'javac.args', work / PROBE
    cp = ';'.join(Path(p).as_posix() for p in verified['client_classpath_paths'])
    publish(args, P['argfile'](['--release', '25', '-proc:none', '-encoding', 'UTF-8', '-classpath', cp,
                                '-d', classes.as_posix(), *(path.as_posix() for path in JAVA)]).encode('utf-8'))
    bin_dir = Path(verified['java_25']['home']) / 'bin'
    flags = ['-J-XX:-UsePerfData', '-J-Djava.io.tmpdir=' + str(tmp)]
    env = S['env_for'](dict.fromkeys(('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'), '')
                       | dict.fromkeys(('TMP', 'TEMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(tmp)))
    with (work / 'build.log').open('xb') as log:
        opts = dict(cwd=work, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                    creationflags=subprocess.CREATE_NO_WINDOW, timeout=90, check=True)
        subprocess.run([str(bin_dir / 'javac.exe'), *flags, '@' + str(args)], **opts)
        resources = [arg for folder, name in RESOURCES for arg in ('-C', str(folder), name)]
        subprocess.run([str(bin_dir / 'jar.exe'), *flags, '--create', '--date=2000-01-01T00:00:00Z', '--file', str(jar),
                        '-C', str(classes), '.', *resources], **opts)
        S['verify_selectors'](bin_dir / 'javap.exe', opts, verified['patched_dev_jar']['path'], log, flags)
    check_jar(jar)
    return jar


def check_jar(source):
    with ZipFile(source) as archive:
        names = archive.namelist()
        contents = set(names)
        classes = {'rb26/endscout/EndCensusEntry.class', 'rb26/endscout/EndProtocol.class',
                   'rb26/openworld/NativeNestTrace.class', 'rb26/openworld/mixin/WorldGenRegionObserver.class'}
        require(len(contents) == len(names) and classes | {name for _, name in RESOURCES} <= contents
                and not {'rb26/endscout/EndScoutEntry.class', 'rb26/openworld/OpenWorldEntry.class'} & contents,
                'Wrong End census sidecar contents')
        require(all(archive.read(name).startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x45') for name in classes),
                'Expected Java 25 End census sidecar')


def launch_args(template, plan, origins):
    pinned = parse(plan)
    args = [json.loads(line) for line in S['launch_args'](template, pinned['run_id'], origins, pinned['protocol_sha256']).decode().splitlines()]
    args.insert(args.index(P['DEV_MAIN']), PLAN_PROPERTY + sha(plan))
    args[args.index('--username') + 1] = 'RB26_EndCensus'
    return P['argfile'](args).encode('utf-8')


def summarize(plan_bytes, source_bytes, origins, log):
    plan, source = parse(plan_bytes), parse(source_bytes)
    run_id, targets = plan['run_id'], plan['targets']
    require(encoded(plan['requests']) == encoded(request_rows(targets)), 'Wrong ordered End target/halo requests')
    require(source.get('status') == 'OBSERVED', 'No complete native End census: ' + str(source.get('error', source.get('status'))))
    require(source['schema'] == 'rb26-end-central-nest-source/v1' and source['run_id'] == run_id
            and source['plan_sha256'] == sha(plan_bytes) and C.same(source['world_seed'], plan['world_seed'])
            and source['dimension'] == 'minecraft:the_end' and source['code_sources'] == origins, 'Wrong native census identity')
    expected_versions = {key: value for key, value in C.VERSIONS.items() if key != C.MOD} | {MOD: '1.0.0'}
    require(source['versions'] == expected_versions, 'Wrong loaded native census versions')
    binding = source['native_binding']
    require(binding['biome'] == 'minecraft:the_end' and binding['placed'] == 'resourcefulbees:end_nests'
            and binding['configured'] == 'resourcefulbees:configured_end_nests' and binding['end_stone_placeable'] is True,
            'Missing live central nest binding')
    for phase in ('before', 'before_read', 'after_read'):
        counts = source[phase]
        zero = C.ZERO if phase == 'before' else {key for key in C.ZERO if key.endswith(('_time', '_players', '_tick', '_reads'))}
        require(set(counts) == C.ZERO and all(type(value) is int and value >= 0 for value in counts.values())
                and all(counts[key] == 0 for key in zero), f'Nonzero or missing {phase} fence')
    before_read = source['before_read']
    require(before_read == source['after_read'] and before_read['provider_entries'] >= len(plan['requests'])
            and before_read['chunk_load_events'] >= len(targets) and before_read['holder_scheduling_entries'] > 0,
            'Missing generation or activity changed during read')
    require(encoded(source['new_full_targets']) == encoded(targets), 'Missing or out-of-order fresh FULL targets')
    statuses = source['returned_statuses']
    require(len(statuses) == len(plan['requests']) and all(got == FULL if want == FULL else got in FEATURE_OR_LATER
            for got, (_, _, want) in zip(statuses, plan['requests'])), 'Incomplete native target/halo requests')
    markers = [line.strip() for line in log.splitlines() if line.startswith('RB26ENDCENSUS ')]
    require(markers and markers[0] == f'RB26ENDCENSUS PLAN_FROZEN {run_id} {sha(plan_bytes)} targets={len(targets)} requests={len(statuses)}'
            and markers[-1] == f'RB26ENDCENSUS CLOSED {run_id} OBSERVED {sha(source_bytes)}', 'Native client log did not bind the plan and census')
    require(not source['unattributed'], 'Resulting nests lack placement provenance')
    rows = source['chunks']
    require(encoded([row['chunk'] for row in rows]) == encoded(targets), 'Census must contain every ordered target, including zeros')
    positions = set()
    for row in rows:
        require(C.same(row['count'], len(row['nests'])), 'Wrong per-target nest count')
        for nest in row['nests']:
            x, y, z = nest['pos']
            require(all(type(n) is int for n in (x, y, z)) and [x // 16, z // 16] == row['chunk'] and 0 <= y < 256
                    and (x, y, z) not in positions and nest['biome'] in C.COMMON['NATIVE_BIOMES']['rb-26.3']
                    and nest['material'].startswith('resourcefulbees:') and len(nest['occupants']) <= 2
                    and all(bee.startswith('resourcefulbees:') for bee in nest['occupants']), 'Invalid or duplicate native nest row')
            positions.add((x, y, z))
    require(source['native_feature_writes'] >= len(positions), 'Insufficient native feature writes')
    occupied = sum(row['count'] > 0 for row in rows)
    return {'targets': len(rows), 'zero_targets': len(rows) - occupied, 'targets_with_nests': occupied, 'native_nests': len(positions),
            'excluded_structure_nests': len(source['excluded_structures'])}


def replay(receipt, scout_receipt, expected_protocol_sha256=None):
    proof = parse(receipt.read_bytes())
    require(proof['schema'] == RECEIPT and proof['status'] == 'OBSERVED' and C.same(proof['exit_code'], 0)
            and proof['child_exit_confirmed'] is True and proof['runtime_policy'] == 'discard_after_receipt', 'No exit-zero End census')
    required = REPLAY_FILES if expected_protocol_sha256 is None else REPLAY_FILES | {PROTOCOL_FILE, 'java.args'}
    require(required <= proof['files'].keys(), 'Missing archived census evidence')
    bound = {}
    for name, digest in proof['files'].items():
        require(re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_.-]*', name) and name != receipt.name, 'Unexpected archive path')
        path = receipt.parent / name
        require(path.resolve(strict=True) == path, 'Linked census evidence')
        data = path.read_bytes()
        require(sha(data) == digest, f'SHA-256 mismatch for {name}')
        if name in required:
            bound[name] = data
    if expected_protocol_sha256 is not None:
        digest = C.protocol_sha(expected_protocol_sha256)
        C.check_protocol(bound[PROTOCOL_FILE], digest)
        C.check_launch_arg(bound['java.args'], C.PROTOCOL_PROPERTY, digest)
        C.check_launch_arg(bound['java.args'], PLAN_PROPERTY, sha(bound[PLAN]))
        check_jar(BytesIO(bound[PROBE]))
    plan = frozen_plan(scout_receipt, proof['run_id'], expected_protocol_sha256)
    require(bound[PLAN] == plan and bound[PROBE] and proof['probe_sha256'] == sha(bound[PROBE]), 'Frozen plan or probe differs')
    require(C.same(proof['child_pid'], C.child_exit(bound['desktop.txt'].decode(errors='replace'), 0))
            and proof['child_pid'] is not None, 'Private JVM exit not confirmed')
    summary = summarize(plan, bound[SOURCE], census_origins(parse(bound['preflight.json'])), bound['client.log'].decode(errors='replace'))
    require(summary == proof['summary'], 'Census summary did not reproduce')
    return summary


def collect(args, preflight, template, plan, jar, build_log, protocol, expected_protocol_sha256):
    S['directory'](WORK / 'receipts')
    evidence = WORK / 'receipts' / args.receipt_name
    evidence.mkdir()
    receipt = evidence / 'receipt.json'
    probe = jar.read_bytes()
    proof = {'schema': RECEIPT, 'status': 'FAIL', 'run_id': parse(plan)['run_id'], 'start_utc': utc(),
             'exit_code': None, 'child_pid': None, 'probe_sha256': sha(probe)}
    for name, data in [(PLAN, plan), ('preflight.json', encoded(preflight)), ('build.log', build_log), (PROBE, probe)]:
        publish(evidence / name, data)
    if expected_protocol_sha256 is not None:
        publish(evidence / PROTOCOL_FILE, protocol)
    runtime = identity = None
    attempted = False
    try:
        runtime, identity = RUNTIME['reserve_runtime'](SLOT.parent)
        require(runtime == SLOT and os.path.samestat(S['directory'](runtime), identity), 'Unexpected runtime slot')
        origins = census_origins(preflight)
        for folder in ('game/mods', 'tmp', 'home'):
            (runtime / folder).mkdir(parents=True)
        for name, data in [('java.args', launch_args(template, plan, origins)), ('spec.json', template['files']['spec.json'].encode()),
                           ('game/options.txt', template['files']['game/options.txt'].encode()), ('game/' + PLAN, plan),
                           ('game/' + PROTOCOL_FILE, protocol),
                           ('game/.rb26-end-census', (proof['run_id'] + '\n').encode()), ('game/mods/' + PROBE, probe)]:
            publish(runtime / name, data)
        with (runtime / 'desktop.txt').open('xb') as log:
            print(f'{utc()} starting {SLOT}; receipt {receipt}', flush=True)
            attempted = True
            proof['exit_code'] = subprocess.run(template['private_desktop_argv'], cwd=runtime, env=S['env_for'](template['environment']),
                                                stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                                creationflags=subprocess.CREATE_NO_WINDOW, timeout=480).returncode
    except (*S['ERRORS'], KeyboardInterrupt) as error:
        proof['error'] = f'{type(error).__name__}: {error}'
    finally:
        safe = False
        if runtime is not None:
            try:
                paths = [runtime / name for name in ('desktop.txt', 'client.log', 'java.args', 'spec.json', 'game/logs/latest.log', 'game/' + SOURCE)]
                paths += list((runtime / 'game/crash-reports').glob('crash-*.txt')) + list(runtime.glob('hs_err_pid*.log'))
                for path in paths:
                    if path.is_file():
                        publish(evidence / path.name, path.read_bytes())
                desktop = evidence / 'desktop.txt'
                if desktop.is_file():
                    proof['child_pid'] = C.child_exit(desktop.read_text(encoding='utf-8', errors='replace'), proof['exit_code'])
                safe = not attempted or proof['child_pid'] is not None
                if 'error' not in proof:
                    require(safe and proof['exit_code'] == 0, 'Private JVM exit zero not confirmed')
                    proof['summary'] = summarize(plan, (evidence / SOURCE).read_bytes(), origins,
                                                 (evidence / 'client.log').read_text(encoding='utf-8', errors='replace'))
                    proof['status'] = 'OBSERVED'
            except S['ERRORS'] as error:
                proof['error'] = f'{type(error).__name__}: {error}'
        proof.update(end_utc=utc(), child_exit_confirmed=proof['child_pid'] is not None,
                     runtime_policy='discard_after_receipt' if safe else 'retain_if_unconfirmed' if runtime else 'not_reserved',
                     files={p.name: P['digest'](p) for p in sorted(evidence.iterdir())})
        publish(receipt, encoded(proof))
        if safe:
            RUNTIME['discard_runtime'](SLOT.parent, runtime, identity)
        elif runtime is not None:
            print(f'Retained {runtime}; check {receipt}', file=sys.stderr, flush=True)
    print(proof.get('summary', proof.get('error')), flush=True)
    print(f"{proof['status']} {receipt}", flush=True)
    return int(proof['status'] != 'OBSERVED')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--scout-receipt', type=Path, help='required with an explicit protocol; defaults to the frozen pilot')
    C.add_protocol_options(parser)
    parser.add_argument('--client-jar', type=Path, default=S['CLIENT'])
    parser.add_argument('--java-home', type=Path, default=Path('D:/java25'))
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--compile-only', action='store_true')
    mode.add_argument('--receipt-name', help='new rb26-end-census-<name> basename for the authorized one-slot run')
    mode.add_argument('--verify-receipt', type=Path, help='replay an archived receipt.json')
    args = parser.parse_args()
    protocol, expected = C.requested_protocol(args)
    require(expected is None or args.scout_receipt is not None, 'An explicit protocol requires its --scout-receipt')
    scout = args.scout_receipt if args.scout_receipt is not None else SCOUT_RECEIPT
    if args.verify_receipt is not None:
        print(json.dumps(replay(args.verify_receipt.resolve(strict=True), scout, expected), indent=2))
        return 0
    if args.receipt_name is not None and not re.fullmatch(r'rb26-end-census-[a-z0-9][a-z0-9-]{0,48}', args.receipt_name):
        parser.error('Use a new rb26-end-census-<name> basename')
    require(os.name == 'nt', 'Expected the fixed Windows 26.3 client')
    plan = frozen_plan(scout, str(uuid4()), expected)
    preflight, template, _ = S['audit'](args)
    preflight['census_sources'] = {path.relative_to(HERE.parents[1]).as_posix(): P['digest'](path)
                                 for path in [*JAVA, *(folder / name for folder, name in RESOURCES), Path(__file__).resolve()]}
    with S['compiler_work']() as work:
        try:
            jar = compile_probe(preflight, work)
        finally:
            log = RUNTIME['log_tail'](work / 'build.log')
            if log:
                print(log.rstrip(), file=sys.stderr)
        if args.compile_only:
            selected = parse(plan)
            print(f'COMPILED_OFFLINE_NOT_LAUNCHED targets={len(selected["targets"])} requests={len(selected["requests"])} '
                  f'protocol_sha256={selected["protocol_sha256"]} probe_sha256={P["digest"](jar)}')
            return 0
        return collect(args, preflight, template, plan, jar, (work / 'build.log').read_bytes(), protocol, expected)


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except S['ERRORS'] as exc:
        print(f'26.3 End census: {type(exc).__name__}: {exc}', file=sys.stderr)
        raise SystemExit(2)
