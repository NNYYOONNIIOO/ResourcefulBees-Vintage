"""Replay the 26.3 End scout without Mojang assets, Java or a runtime slot."""

from io import BytesIO
import json
from pathlib import Path
import re
import runpy
import tomllib
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
COMMON = runpy.run_path(str(HERE.parent / 'scout_contract.py'))
PREFLIGHT = runpy.run_path(str(HERE.parents[1] / 'colonyGuiSmoke/reference/preflight.py'))
require, parse, sha, same = (COMMON[name] for name in ('require', 'parse', 'sha', 'same'))
PROTOCOL = COMMON['PROTOCOL_SHA']
PROTOCOL_PROPERTY = '-Drb26.endscout.protocol.sha256='
RECEIPT = 'rb26-end-scout-receipt/v1'
WITNESS = 'rb26-end-scout-witness/v1'
BASELINE = PREFLIGHT['REBUILD']
SIDECAR = 'rb26-end-blind-scout.jar'
MOD = 'rb26_end_blind_scout'
VERSIONS = {'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1',
            'olympus': '1.9.5', 'jei': '31.9.0.56', MOD: '1.0.0'}
WORLD = {'dimension': 'minecraft:the_end', 'preset': 'normal', 'fresh': True, 'game_mode': 'survival',
         'difficulty': 'normal', 'structures': True, 'bonus_chest': False, 'mob_spawning': True,
         'generator': 'net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator', 'noise_settings': 'minecraft:end',
         'biome_source': 'net.minecraft.world.level.biome.TheEndBiomeSource', 'min_y': 0, 'noise_height': 128,
         'same_registered_stem_and_random_state': True}
ZERO = {'server_tick', 'overworld_game_time', 'end_game_time', 'end_players', 'server_players', 'loaded_chunks',
        'visible_holders', 'updating_holders', 'pending_unloads', 'pending_generation', 'has_tickets',
        'provider_entries', 'ticket_entries', 'holder_scheduling_entries', 'chunk_load_events', 'disk_data_reads'}
LOGS = ('build.log', 'desktop.txt', 'client.log', 'latest.log', 'java.args', 'spec.json')
REQUIRED_FILES = {'protocol.json', 'preflight.json', 'end-raw.json', 'end-witness.json', SIDECAR, *LOGS} - {'latest.log'}


def protocol_sha(value):
    require(type(value) is str and re.fullmatch(r'[0-9a-fA-F]{64}', value), 'Expected a 64-digit protocol SHA-256')
    return value.lower()


def check_protocol(data, digest=PROTOCOL):
    return COMMON['validate_protocol'](data, protocol_sha(digest))


def add_protocol_options(parser):
    parser.add_argument('--protocol', type=Path, help='exact End protocol bytes for an explicit seed')
    parser.add_argument('--expected-protocol-sha256', help='externally pinned SHA-256; required with --protocol')


def requested_protocol(args):
    require((args.protocol is None) == (args.expected_protocol_sha256 is None),
            '--protocol and --expected-protocol-sha256 must be supplied together')
    if args.protocol is None:
        return COMMON['protocol_bytes'](), None
    digest = protocol_sha(args.expected_protocol_sha256)
    data = args.protocol.read_bytes()
    check_protocol(data, digest)
    return data, digest


def check_launch_arg(data, prefix, value):
    args = [json.loads(line) for line in data.decode('utf-8').splitlines()]
    main = PREFLIGHT['DEV_MAIN']
    expected = prefix + value
    require(all(type(arg) is str for arg in args) and args.count(main) == 1
            and [arg for arg in args if arg.startswith(prefix)] == [expected]
            and args.index(expected) < args.index(main), f'Archived JVM arguments did not pass {prefix}{value}')


def pinned_origins(preflight):
    """Same artifact and source-set paths verified by the committed controller input audit."""
    p = PREFLIGHT
    pins = p['PINS'] | {p['PATCHED']: p['REBUILT_PATCHED_SHA']}
    required = preflight['required_pins']
    require(preflight['baseline'] == BASELINE and preflight['status'] == 'inputs_verified_not_launched'
            and preflight['blockers'] == {} and preflight['canonical_slot'] == str(p['SLOT'])
            and required['fixed_jars_sha256'] == pins
            and required['source_rebuild_ready_sha256'] == p['REBUILT_READY_SHA']
            and required['rebuild_moddev_args_sha256'] == p['REBUILT_ARGS']
            and required['rebuild_log_config_sha256'] == p['REBUILT_LOG_CONFIG_SHA'], 'Not the pinned source rebuild audit')
    audit = preflight['verified']
    builds = Path(preflight['build'])
    engine = str(builds / 'moddev/artifacts' / p['PATCHED'])
    rb = str(builds / 'classes/java/main')
    resources = str(builds / 'resources/main')
    jars = audit['effective_jar_classpath']['jar_sha256']
    paths = audit['client_classpath_paths']
    require(builds == p['default_build'](BASELINE) and engine in paths and audit['patched_dev_jar']['path'] == engine
            and audit['patched_dev_jar']['sha256'] == pins[p['PATCHED']]
            and audit['source_rebuild_ready']['sha256'] == p['REBUILT_READY_SHA']
            and audit['mojang_client_jar']['sha1'] == p['CLIENT_HASH']
            and audit['fixed_rb_jar']['sha256'] == pins[p['RB_JAR']]
            and {rb, resources} == audit['exploded_source_sets'].keys() and {rb, resources} <= set(paths),
            'Missing pinned engine/Resourceful Bees evidence')
    origins = {}
    for name in (p['UNIVERSAL'], p['OLYMPUS'], p['JEI']):
        matches = [path for path in paths if Path(path).name == name]
        require(len(matches) == 1 and jars.get(matches[0]) == pins[name], f'Missing audited {name}')
        origins[name] = matches[0]
    return {'engine': engine, 'rb': rb, 'neoforge': origins[p['UNIVERSAL']],
            'sidecar': str(p['SLOT'] / 'game/mods' / SIDECAR)}


def check_jar(source, *, require_protocol=False):
    prefix = 'rb26/endscout/'
    classes = {'EndScoutEntry', 'EndScoutEntry$Columns', 'EndScoutFence', 'EndScoutFence$CacheHook',
               'EndScoutFence$HolderView', 'EndScoutFence$Counts', 'mixin/EndCacheObserver', 'mixin/EndHolderObserver'}
    files = {prefix + name + '.class' for name in classes} | {'META-INF/MANIFEST.MF', 'META-INF/neoforge.mods.toml', MOD + '.mixins.json'}
    helper = prefix + 'EndProtocol.class'
    with ZipFile(source) as jar:
        names = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
        require(len(names) == len(set(names)) and (set(names) == files | {helper}
                or (not require_protocol and set(names) == files)), 'Unexpected standalone End sidecar content')
        mixins = parse(jar.read(MOD + '.mixins.json'))
        require(mixins == {'required': True, 'package': 'rb26.endscout.mixin', 'compatibilityLevel': 'JAVA_25',
                           'client': ['EndCacheObserver', 'EndHolderObserver'], 'injectors': {'defaultRequire': 1}}, 'Missing required End observers')
        mod = tomllib.loads(jar.read('META-INF/neoforge.mods.toml').decode('utf-8'))
        require(mod['mods'][0]['modId'] == MOD and mod['mods'][0]['version'] == VERSIONS[MOD]
                and mod['mixins'] == [{'config': MOD + '.mixins.json'}], 'Wrong sidecar mod metadata')
        for name in (name for name in names if name.endswith('.class')):
            require(jar.read(name).startswith(b'\xca\xfe\xba\xbe\x00\x00\x00\x45'), f'Expected Java 25 class {name}')


def child_exit(log, code):
    if type(code) is not int or code == 259:  # Windows STILL_ACTIVE
        return None
    log = log.replace('\r\n', '\n')
    pids = list(re.finditer(r'^Private child PID: ([1-9]\d*)$', log, re.M))
    exits = list(re.finditer(r'^Private child exit: (\d+)$', log, re.M))
    if len(pids) == len(exits) == 1 and pids[0].start() < exits[0].start() and exits[0][1] == str(code):
        return int(pids[0][1])
    return None


def validate(protocol_data, raw, witness_data, run_id, origins, log, expected_protocol_sha256=None):
    digest = PROTOCOL if expected_protocol_sha256 is None else protocol_sha(expected_protocol_sha256)
    protocol = check_protocol(protocol_data, digest)
    summary = COMMON['validate_raw'](parse(raw), protocol, run_id, COMMON['REFERENCE'], protocol_sha=digest)
    frame = summary['central_end']['frame_chunks']
    status = 'SCOUTED' if frame >= protocol['layers']['central_end']['minimum_frame_chunks'] else 'UNAVAILABLE'
    expected = {'schema': WITNESS, 'status': status, 'run_id': run_id, 'protocol_sha256': digest,
                'world_seed': protocol['world']['world_seed'], 'versions': VERSIONS, 'world': WORLD, 'code_sources': origins,
                'raw_sha256': sha(raw), 'central_frame_chunks': frame,
                'native_column_reads': sum(layer['column_samples'] for layer in summary.values())}
    if status == 'UNAVAILABLE':
        expected['reason'] = 'short_central_frame'
    witness = parse(witness_data)
    require(set(witness) == expected.keys() | {'before', 'after'} and all(same(witness[k], v) for k, v in expected.items()),
            'Unexpected native End witness identity/result')
    require(all(same(witness['world'][k], v) for k, v in WORLD.items()), 'Wrong live world option types')
    for phase in ('before', 'after'):
        boundary = witness[phase]
        require(set(boundary) == ZERO and all(same(value, 0) for value in boundary.values()), f'{phase}: missing or nonzero End fence')
    markers = [line.strip() for line in log.splitlines() if line.startswith('RB26ENDSCOUT ')]
    require(markers == [f'RB26ENDSCOUT SCOUT_OPEN {run_id}', f'RB26ENDSCOUT SCOUT_CLOSED {run_id} {status} {sha(witness_data)}'],
            'Client log did not bind the End snapshot and native scout window')
    return status, summary


def replay(evidence, proof, expected_protocol_sha256=None):
    explicit = expected_protocol_sha256 is not None
    digest = protocol_sha(expected_protocol_sha256) if explicit else PROTOCOL
    require(proof['schema'] == RECEIPT and proof['protocol_sha256'] == digest and proof['baseline'] == BASELINE,
            'Wrong receipt schema or pins')
    files = proof['files']
    require(REQUIRED_FILES <= files.keys(), 'Incomplete End archive')
    allowed = REQUIRED_FILES | set(LOGS)
    bound = {}
    for name, file_digest in files.items():
        require(name in allowed or re.fullmatch(r'(crash-[a-zA-Z0-9_.-]+\.txt|hs_err_pid[0-9]+\.log)', name),
                'Unexpected archive path')
        path = evidence / name
        require(path.resolve(strict=True) == path, 'Linked evidence')
        bound[name] = path.read_bytes()
        require(sha(bound[name]) == file_digest, f'SHA-256 mismatch for {name}')
    require(proof['launch_attempted'] is True and proof['child_exit_confirmed'] is True and same(proof['exit_code'], 0)
            and proof['runtime_policy'] == 'discard_after_receipt' and same(proof['probe_sha256'], files[SIDECAR]),
            'No confirmed exit-zero private JVM or wrong sidecar SHA')
    pid = child_exit(bound['desktop.txt'].decode('utf-8', errors='replace'), proof['exit_code'])
    require(pid is not None and same(proof['child_pid'], pid), 'Desktop log did not confirm this JVM exit')
    check_jar(BytesIO(bound[SIDECAR]), require_protocol=explicit)
    if explicit:
        check_launch_arg(bound['java.args'], PROTOCOL_PROPERTY, digest)
    status, summary = validate(bound['protocol.json'], bound['end-raw.json'], bound['end-witness.json'], proof['run_id'],
                               pinned_origins(parse(bound['preflight.json'])), bound['client.log'].decode('utf-8', errors='replace'),
                               expected_protocol_sha256)
    require(proof['status'] == status and proof['summary'] == summary, 'Recorded scout result does not reproduce')
    return status, summary
