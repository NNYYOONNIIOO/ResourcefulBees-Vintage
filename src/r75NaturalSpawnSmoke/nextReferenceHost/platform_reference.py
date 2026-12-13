"""26.3 next-frame platform adapter. Only a caller-held slot can be staged/launched."""

import argparse
from dataclasses import dataclass
from io import BytesIO
import json
import os
from pathlib import Path
import re
import stat
import sys
import tomllib
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
PARENT = HERE.parent
if str(PARENT) not in sys.path:
    sys.path.insert(0, str(PARENT))
import next_frame as N
if __package__:
    from . import private_desktop as desktop
else:
    from nextReferenceHost import private_desktop as desktop

C = N.C
WORK = HERE.parents[4] / 'work' / 'forge-validation'
SLOT = WORK / 'run' / 'rb-active-instance'
BUILD = WORK / 'colony-controller-ui/source-rebuild-26.3/build'
PREFLIGHT = HERE.parents[1] / 'colonyGuiSmoke/reference/preflight.py'
PREFLIGHT_SHA = '65f08527a442eaa03e80bff334091d6105db98229ff3e2cb777adbe940b27ed9'
JAVA = Path(r'D:\java25')
CLIENT = Path(r'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
PROBE_NAME = 'rb-r75-next-reference.jar'
PROBE = WORK / 'tools' / PROBE_NAME
FOLLOWUP_PROBE = WORK / 'inputs/r75-bootstrap-followup' / PROBE_NAME
PROBES = {'next': PROBE, 'bootstrap-followup': FOLLOWUP_PROBE,
          N.R85_FRAME: WORK / 'inputs/r85-natural-spread' / PROBE_NAME}
FRAME_ENTRY = 'META-INF/rb-r75-next-frame.json'
FRAME_MAX = 64 * 1024
PROBE_MOD = 'rb_r75_next_reference'
PROBE_MAX = 4 * 1024**2
RUNTIME_MAX = 8192
PREFLIGHT_MAX = 1024 * 1024
MODS = {'minecraft': '26.3', 'neoforge': '26.3.0.46-beta', 'resourcefulbees': '2.0.1-alpha.1',
        'olympus': '1.9.5', 'resourcefullib': '6.0.1', 'geckolib': '5.5.7', 'resourcefulconfig': '6.0.1',
        'jade': '26.3.1+neoforge', 'pipez': '1.2.33+26.3', 'jei': '31.9.0.56', 'mezz_config': '0.6.6',
        PROBE_MOD: '1.0.0'}
OPTIONS = b'renderDistance:10\nsimulationDistance:10\npauseOnLostFocus:true\n'
STAGED_NAMES = {'java.args', 'spec.json', 'game/options.txt', 'game/request.json', 'game/mods/' + PROBE_NAME}
SAFE_ENV = ('SYSTEMDRIVE', 'OS', 'PROCESSOR_ARCHITECTURE', 'PROCESSOR_IDENTIFIER', 'NUMBER_OF_PROCESSORS')
SAVE_LIMITS = dict(entries=2048, depth=12, path_utf8_bytes=240, file_bytes=64 * 1024**2, total_bytes=256 * 1024**2)
ARCHIVE = {'reference-audit.json': PREFLIGHT_MAX, 'reference-preflight.json': PREFLIGHT_MAX,
           'reference-runtime.json': RUNTIME_MAX, 'reference-save-inventory.json': 2 * 1024**2,
           'reference-java.args': 128 * 1024, 'reference-launch.json': 64 * 1024, 'reference-options.txt': 1024}


def need(condition, message):
    C.need(condition, '26.3 reference: ' + message)


def canonical(path, predicate):
    need(path.is_absolute() and path.resolve(strict=True) == path, f'noncanonical input: {path}')
    return N.plain(path, predicate)


def read_local(path, limit, *, single_link=False):
    info = canonical(path, stat.S_ISREG)
    need(not single_link or info.st_nlink == 1, f'hardlinked slot file: {path}')
    need(0 < info.st_size <= limit, f'invalid file size: {path}')
    with path.open('rb') as stream:
        current = os.fstat(stream.fileno())
        need(os.path.samestat(current, info) and current.st_size == info.st_size,
             f'file replaced before read: {path}')
        raw = stream.read(limit + 1)
        final = os.fstat(stream.fileno())
    need(len(raw) == info.st_size == final.st_size and info.st_mtime_ns == final.st_mtime_ns
         and os.path.samestat(canonical(path, stat.S_ISREG), info), f'file changed during read: {path}')
    return raw


def exclusive_write(path, raw):
    with path.open('xb') as output:
        output.write(raw)
        output.flush()
        os.fsync(output.fileno())


def exists(path):
    try:
        path.lstat()
    except FileNotFoundError:
        return False
    return True


def preflight_api():
    raw = read_local(PREFLIGHT, 64 * 1024)
    need(C.sha(raw) == PREFLIGHT_SHA, 'fixed ModDev preflight source changed')
    result = {'__file__': str(PREFLIGHT), '__name__': '_r75_fixed_moddev_preflight'}
    exec(compile(raw, str(PREFLIGHT), 'exec'), result)
    return result


def exact_rb_outputs(jar_path, classes, resources, jar_only):
    """Check the precise split closure against the canonical RB JAR, not its path or version alone."""
    closure = {}
    seen = set()
    with ZipFile(jar_path) as jar:
        names = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
        need(len(names) == len(set(names)) == len({name.casefold() for name in names}), 'ambiguous canonical RB JAR entries')
        wanted = set(names)
        for key, folder, witness in (
                ('rb_classes', classes, 'com/teamresourceful/resourcefulbees/ResourcefulBees.class'),
                ('rb_resources', resources, 'META-INF/neoforge.mods.toml')):
            tree = {}
            pending = [folder]
            while pending:
                current = pending.pop()
                canonical(current, stat.S_ISDIR)
                for path in current.iterdir():
                    info = path.lstat()
                    if stat.S_ISDIR(info.st_mode):
                        canonical(path, stat.S_ISDIR)
                        pending.append(path)
                        continue
                    name = path.relative_to(folder).as_posix()
                    need(name in wanted - seen and name not in jar_only, f'extra or duplicate exploded RB entry: {name}')
                    raw = read_local(path, max(1, jar.getinfo(name).file_size)) if info.st_size else None
                    if raw is None:  # A true zero-byte entry still belongs to the closure.
                        checked = canonical(path, stat.S_ISREG)
                        need(checked.st_size == 0, f'RB entry changed: {name}')
                        raw = b''
                    need(raw == jar.read(name), f'exploded RB bytes differ: {name}')
                    tree[name] = C.sha(raw)
                    seen.add(name)
            need(witness in tree, f'RB witness missing from its effective {key} root')
            closure[key] = {'path': str(folder), 'entry_count': len(tree), 'entries_sha256': C.sha(C.encode(tree))}
        need(wanted - seen == jar_only, 'effective exploded RB trees do not cover the canonical JAR exactly')
    return closure


def only_named_classpath_entry(paths, name):
    matches = [path for path in paths if path.name == name]
    need(len(matches) == 1, f'missing or ambiguous real classpath JAR: {name}')
    return matches[0]


def check_cache(java_home, client, fixed):
    """Read-only stock preflight and independent source-tree proof; never opens the slot."""
    need(os.name == 'nt' and java_home == JAVA and client == CLIENT,
         'use the fixed Windows Java 25 and official 26.3 client cache paths')
    canonical(java_home, stat.S_ISDIR)
    canonical(client, stat.S_ISREG)
    p = preflight_api()
    need((p['WORK'], p['SLOT'], p['default_build'](p['REBUILD'])) == (WORK, SLOT, BUILD), 'cache/slot layout changed')
    desktop.launcher_source()
    report = p['audit'](BUILD, WORK / 'inputs/mc-26.3.json', client, java_home, 'compact', baseline=p['REBUILD'])
    need(report['status'] == 'inputs_verified_not_launched' and not report['blockers'], str(report['blockers']))
    verified = report['verified']
    expected_classes, expected_resources = BUILD / 'classes/java/main', BUILD / 'resources/main'
    cp = [Path(value) for value in verified['client_classpath_paths']]
    need(cp.count(expected_classes) == cp.count(expected_resources) == 1, 'audited classpath is missing the two RB source roots')
    rb = BUILD / 'libs' / p['RB_JAR']
    need(rb not in cp and verified['fixed_rb_jar']['path'] == str(rb), 'canonical RB JAR is a pin, not a run classpath entry')
    jars = {'rb': rb, **{key: only_named_classpath_entry(cp, p[api_name]) for key, api_name in (
        ('patched', 'PATCHED'), ('neoforge', 'UNIVERSAL'), ('olympus', 'OLYMPUS'))}}
    need(jars['patched'] == BUILD / 'moddev/artifacts' / p['PATCHED'], 'patched client did not come from the frozen rebuild')
    effective_hashes = verified['effective_jar_classpath']['jar_sha256']
    for key, path in jars.items():
        measured = verified['fixed_rb_jar']['sha256'] if key == 'rb' else effective_hashes.get(str(path))
        need(measured == fixed[key], f'{key} audit did not use the design SHA-256')
        N.check_jar(path, fixed[key], key)
    rb_outputs = exact_rb_outputs(rb, expected_classes, expected_resources, p['JAR_ONLY'])
    inputs = {key: {'path': str(path), 'sha256': fixed[key]} for key, path in jars.items()}
    sources = dict(rb_classes=expected_classes, rb_resources=expected_resources, probe=SLOT / 'game/mods' / PROBE_NAME,
                   **{key: path for key, path in jars.items() if key != 'rb'})
    java_exe = java_home / 'bin/java.exe'
    canonical(java_exe, stat.S_ISREG)
    proof = {'schema': N.schema('reference-preflight'), 'original_artifacts': inputs,
             'exploded_outputs': rb_outputs, 'stock_preflight': report, 'fixed_private_launcher_sha256': desktop.LAUNCHER_SHA,
             'fixed_stock_preflight_sha256': PREFLIGHT_SHA}
    proof_raw = C.encode(proof)
    need(len(proof_raw) <= PREFLIGHT_MAX, 'preflight report exceeds bound')
    return proof_raw, sources, report['plan'], p['argfile'], p['DEV_MAIN']


def registered_probe(path, pin, frame_sha):
    frame_id = N.frame_id_for_sha(frame_sha)
    places = (PROBE, WORK / 'inputs' / PROBE_NAME) if frame_id == 'next' else (PROBES[frame_id],)
    need(path in places, f'use the canonical reference probe path for {frame_id}: {PROBES[frame_id]}')
    raw = read_local(path, PROBE_MAX)
    need(C.sha(raw) == pin, 'reference probe does not match the registered SHA-256')
    meta = 'META-INF/neoforge.mods.toml'
    with ZipFile(BytesIO(raw)) as jar:
        members = jar.infolist()
        names = [item.filename for item in members]
        need(len(names) <= 128 and len({name.casefold() for name in names}) == len(names) and meta in names
             and any(name.endswith('.class') for name in names)
             and sum(item.file_size for item in members) <= 2 * PROBE_MAX
             and all(not re.search(r'(^|/)\.{1,2}(/|$)|[\\:\x00]|^/', name) for name in names), 'invalid reference probe ZIP')
        need(0 < jar.getinfo(meta).file_size <= 8192, 'reference probe metadata outside bounds')
        metadata = tomllib.loads(jar.read(meta).decode('utf-8'))
        mods = metadata.get('mods')
        need(type(mods) is list and len(mods) == 1 and mods[0].get('modId') == PROBE_MOD
             and mods[0].get('version') == MODS[PROBE_MOD], 'not the new reference-only scout mod')
        need(FRAME_ENTRY in names and 0 < jar.getinfo(FRAME_ENTRY).file_size <= FRAME_MAX,
             'missing or oversized reference probe frame')
        frozen = jar.read(FRAME_ENTRY)
        need(C.sha(frozen) == frame_sha and frozen == C.encode(N.frozen_frame(frame_id)),
             'embedded reference probe frame does not match the request frame')
    return raw


def check_request(req):
    frame = N.frozen_frame(N.frame_id_for_sha(req['frame_sha256']))
    need(req['side'] == 'reference' and req['lane'] in ('s01-reference', 's02-reference'), 'not a frozen reference lane')
    C.digest(req['registration_sha256'], 'registration')
    probe = req['inputs_sha256']['probe']
    C.digest(probe, 'registered reference probe')
    planned = N.request(frame, req['registration_sha256'], {'reference_probe': probe}, req['lane'])
    request_raw = C.encode(req)
    need(request_raw == C.encode(planned), 'request differs from the registered geometry, inputs, fresh save or time budget')
    return request_raw, frame['platforms']['reference']['fixed_sha256']


def clean_env(overlay, inherited):
    # Keep Windows runtime essentials only. No inherited Java, proxy, path, heap,
    # GPU override, launcher or profile injection. The original plan owns home/temp.
    inherited = {key.upper(): value for key, value in inherited.items()}
    system = Path(inherited.get('SYSTEMROOT', ''))
    need(system.is_absolute() and system.is_dir(), 'missing Windows SystemRoot')
    out = {key: inherited[key] for key in SAFE_ENV if key in inherited}
    out.update(SYSTEMROOT=str(system), WINDIR=str(system), COMSPEC=str(system / 'System32/cmd.exe'),
               PATH=os.pathsep.join(map(str, (system / 'System32', system))))
    out.update({key.upper(): value for key, value in overlay.items()})
    need(all(type(value) is str and '\x00' not in value for value in out.values()), 'invalid environment value')
    return out


@dataclass(frozen=True)
class Prepared:
    java_home: Path
    client_jar: Path
    probe_jar: Path
    request_raw: bytes
    probe_raw: bytes
    fixed: dict
    preflight_raw: bytes
    sources: dict
    plan: dict
    argfile: object
    main_class: str


def add_arguments(parser):
    parser.add_argument('--reference-java-home', type=Path, default=JAVA)
    parser.add_argument('--reference-client-jar', type=Path, default=CLIENT)
    parser.add_argument('--reference-probe-jar', type=Path, help='default: canonical probe for the registered frame')


def prepare(args, req):
    request_raw, fixed = check_request(req)
    java_home, client = args.reference_java_home, args.reference_client_jar
    frame_sha = req['frame_sha256']
    probe = args.reference_probe_jar or PROBES[N.frame_id_for_sha(frame_sha)]
    probe_raw = registered_probe(probe, req['inputs_sha256']['probe'], frame_sha)
    preflight, sources, plan, argfile, main = check_cache(java_home, client, fixed)
    return Prepared(java_home, client, probe, request_raw, probe_raw, fixed, preflight, sources, plan, argfile, main)


def summary(prepared):
    """For a shared CLI; JSON serializable and never asserts launch approval."""
    return {'status': 'REFERENCE_INPUTS_CHECKED_NOT_LAUNCHED', 'slot': str(SLOT),
            'code_sources': {key: str(value) for key, value in prepared.sources.items()},
            'request_sha256': C.sha(prepared.request_raw), 'preflight_sha256': C.sha(prepared.preflight_raw),
            'probe_sha256': C.sha(prepared.probe_raw), 'private_desktop_required': True}


def launch_files(prepared, request_raw, request_sha, run_id, env):
    C.canonical_uuid(run_id, 'reference run ID')
    C.digest(request_sha, 'reference request')
    need(request_raw == prepared.request_raw and C.sha(request_raw) == request_sha, 'the staged request bytes are not the preflight request')
    template = prepared.plan['files']['java.args']
    tokens = [json.loads(line) for line in template.splitlines()]
    main = prepared.main_class
    game = SLOT / 'game'
    old = [token for token in tokens if token.startswith('-Drb26.controller.')]
    need(len(old) == 3 and {token.split('=', 1)[0] for token in old} == {
        '-Drb26.controller.game', '-Drb26.controller.profile', '-Drb26.controller.scenes'}
        and all(tokens.count(token) == 1 for token in (main, '--gameDir', '--username', '--offlineDeveloperMode'))
        and tokens[tokens.index('--gameDir') + 1] == game.as_posix(), 'unexpected original compact launch template')
    tokens = [token for token in tokens if token not in old]
    need(all(not token.startswith(('-Drb.', '-Drb26.', '--quickPlay')) for token in tokens), 'inherited a foreign scout/observer property')
    i = tokens.index(main)
    tokens[i:i] = [f'-Drb.r75.next.requestSha={request_sha}', f'-Drb.r75.next.run={run_id}']
    tokens[tokens.index('--username') + 1] = 'RB26_R75_Next'
    argv = [str(prepared.java_home / 'bin/java.exe'), '@' + str(SLOT / 'java.args')]
    spec = {'schema': N.schema('reference-launch'), 'argv': argv, 'cwd': str(game), 'environment': env,
            'runner': 'direct_win32_private_desktop', 'jvm_log': str(SLOT / 'jvm.log')}
    return argv, {'java.args': prepared.argfile(tokens).encode('utf-8'), 'spec.json': C.encode(spec),
                  'game/options.txt': OPTIONS, 'game/request.json': request_raw, 'game/mods/' + PROBE_NAME: prepared.probe_raw}


def owns_staged_dirs(staged):
    for path, before in staged['_dirs'].items():
        need(os.path.samestat(canonical(path, stat.S_ISDIR), before), f'owned slot directory changed: {path}')


def check_staged_bytes(staged, *, prelaunch):
    owns_staged_dirs(staged)
    for name, raw in staged['_files'].items():
        if prelaunch or name != 'game/options.txt':
            path = SLOT / name
            need(read_local(path, len(raw), single_link=True) == raw, f'changed staged bytes: {name}')
            need(os.path.samestat(canonical(path, stat.S_ISREG), staged['_file_ids'][name]), f'replaced staged file: {name}')
    mods = staged['raw_dir'] / 'mods'
    need({path.name for path in mods.iterdir()} == {PROBE_NAME}, 'unexpected staged game/mods content')
    if prelaunch:
        need(not exists(staged['raw_dir'] / 'saves') and all(not exists(staged['raw_dir'] / name)
             for name in ('terrain.json', 'source.json', 'runtime.json')), 'reused a save or native artifact')


def stage(slot: Path, prepared, req: dict, request_raw: bytes, request_sha: str, run_id: str) -> dict:
    slot = Path(slot)
    need(slot == SLOT, 'expected the one canonical slot')
    dirs = {slot: canonical(slot, stat.S_ISDIR)}
    need(next(slot.iterdir(), None) is None, 'slot is not freshly reserved and empty')
    need(C.encode(req) == prepared.request_raw, 'different request passed to stage')
    game = slot / 'game'
    env = clean_env(prepared.plan['environment'], os.environ)
    argv, files = launch_files(prepared, request_raw, request_sha, run_id, env)
    need(files.keys() == STAGED_NAMES, 'invalid launch byte inventory')
    for path in (game, game / 'mods', slot / 'home', slot / 'tmp'):
        path.mkdir()
        dirs[path] = canonical(path, stat.S_ISDIR)
    file_ids = {}
    for name, raw in files.items():
        path = slot / name
        exclusive_write(path, raw)
        file_ids[name] = canonical(path, stat.S_ISREG)
    staged = {'argv': argv, 'cwd': game, 'env': env, 'log': slot / 'jvm.log', 'raw_dir': game,
              '_dirs': dirs, '_files': files, '_file_ids': file_ids, '_attempted': False, '_child': None}
    check_staged_bytes(staged, prelaunch=True)
    need(not exists(staged['log']), 'shared JVM log must not already exist')
    return staged


def spawn(staged, log_stream):
    """Opt-in shared-host hook; JVM is the direct Win32 child, not a wrapper."""
    need(staged['_attempted'] is False, 'cannot attempt this staged lane twice')
    staged['_attempted'] = True
    check_staged_bytes(staged, prelaunch=True)
    spec = C.decode(staged['_files']['spec.json'], ARCHIVE['reference-launch.json'], 'staged launch spec')
    need(staged['argv'] == spec['argv'] and str(staged['cwd']) == spec['cwd']
         and staged['env'] == spec['environment'] and str(staged['log']) == spec['jvm_log'], 'staged launch was changed')
    file_id = canonical(staged['log'], stat.S_ISREG)
    need(file_id.st_size == 0 and file_id.st_nlink == 1 and os.path.samestat(file_id, os.fstat(log_stream.fileno())),
         'host must supply the new, still-empty canonical raw JVM stream')
    staged['_log_id'] = file_id
    child = desktop.start(staged['argv'], staged['cwd'], staged['env'], log_stream)
    staged['_child'] = child
    return child


def validate_relative(name):
    need(type(name) is str and 0 < len(name.encode('utf-8')) <= SAVE_LIMITS['path_utf8_bytes'], 'invalid save path length')
    bits = name.split('/')
    need(len(bits) <= SAVE_LIMITS['depth'] and all(bit and not bit.endswith((' ', '.')) and
        not re.search(r'[<>:"\\|?*\x00-\x1f\x7f]', bit) and not re.fullmatch(
            r'(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\..*)?', bit, re.IGNORECASE) for bit in bits),
         'unsafe or over-deep save path')
    return bits


def inventory(save, entries):
    rows, dirs, seen, total = [], set(), set(), 0
    for row in entries:
        need(len(rows) < SAVE_LIMITS['entries'], 'save entry count exceeds bound')
        C.fields(row, ('path', 'kind', 'bytes'), 'save row')
        name, kind, size = row['path'], row['kind'], row['bytes']
        validate_relative(name)
        need(name.casefold() not in seen, 'duplicate save path')
        seen.add(name.casefold())
        if kind == 'directory':
            C.integer(size, 0, 0, 'directory logical bytes')
            dirs.add(name)
        else:
            need(kind == 'file', 'unexpected save entry kind')
            total += C.integer(size, 0, SAVE_LIMITS['file_bytes'], 'save file logical bytes')
            need(total <= SAVE_LIMITS['total_bytes'], 'save total logical bytes exceed bound')
        rows.append(row)
    need(all('/' not in r['path'] or r['path'].rsplit('/', 1)[0] in dirs for r in rows), 'orphaned save path')
    need(any(r['path'] == 'level.dat' and r['kind'] == 'file' and r['bytes'] > 0 for r in rows),
         'missing normal exit save level.dat')
    return {'schema': N.schema('reference-save-inventory'), 'slot_relative_root': f'game/saves/{save}',
            'phase': 'post_confirmed_java_exit_not_native_write_chronology', 'limits': SAVE_LIMITS,
            'files': len(rows) - len(dirs), 'dirs': len(dirs), 'logical_bytes': total, 'contents_archived': False,
            'entries': sorted(rows, key=lambda row: row['path'])}


def save_rows(path, prefix=''):
    canonical(path, stat.S_ISDIR)
    for entry in path.iterdir():
        relative = prefix + entry.name
        validate_relative(relative)
        info = entry.lstat()
        need(not (getattr(info, 'st_file_attributes', 0) & N.REPARSE), f'reparsed save entry: {entry}')
        if stat.S_ISDIR(info.st_mode):
            yield {'path': relative, 'kind': 'directory', 'bytes': 0}
            yield from save_rows(entry, relative + '/')
        else:
            need(stat.S_ISREG(info.st_mode) and info.st_nlink == 1, f'nonordinary or linked save file: {entry}')
            yield {'path': relative, 'kind': 'file', 'bytes': info.st_size}


def inspect_save(game, save):
    canonical(game, stat.S_ISDIR)
    need(validate_relative(save) == [save], 'fresh save should be a single directory name')
    saves = game / 'saves'
    canonical(saves, stat.S_ISDIR)
    entries = iter(saves.iterdir())
    first = next(entries, None)
    need(first is not None and first.name == save and next(entries, None) is None, 'not the only new registered save')
    return inventory(save, save_rows(first))


def verify_runtime(prepared, req, run_id, pid, raw, replay, native_raw):
    native = C.decode(native_raw, RUNTIME_MAX, 'reference native runtime')
    C.fields(native, ('schema', 'request_sha256', 'run_id', 'pid', 'terrain_sha256', 'source_sha256',
                     'active_mods', 'code_sources', 'seed_readback', 'reader_counts'), 'reference runtime')
    request_sha = C.sha(prepared.request_raw)
    need(C.encode(req) == prepared.request_raw, 'runtime request differs from prepared request')
    need(replay['status'] in ('ANCHOR_READY', 'UNAVAILABLE')
         and replay['run_id'] == run_id and replay['request_sha256'] == request_sha and
         replay['terrain_sha256'] == C.sha(raw['terrain.json']) and replay['source_sha256'] == C.sha(raw['source.json']) and
         replay['log_sha256'] == C.sha(raw['jvm.log']), 'runtime does not match the successful common replay')
    N.check_log(raw['jvm.log'], N.markers(req, request_sha, {'run_id': run_id, 'pid': pid},
                replay['terrain_sha256'], replay['source_sha256']))
    paths = native['code_sources']
    C.fields(paths, prepared.sources.keys(), 'loaded reference code sources')
    for key, path in prepared.sources.items():
        actual = paths[key]
        need(type(actual) is str and '\x00' not in actual and Path(actual).is_absolute() and Path(actual) == path,
             f'loaded {key} is not the audited path')
    expected = {'schema': N.schema('reference-runtime'), 'request_sha256': request_sha, 'run_id': run_id, 'pid': pid,
                'terrain_sha256': replay['terrain_sha256'], 'source_sha256': replay['source_sha256'], 'active_mods': MODS,
                'code_sources': paths, 'seed_readback': {'level': req['seed'], 'options': req['seed']},
                'reader_counts': {'centers': replay['candidate_count'], 'columns': replay['survey_columns']}}
    need(C.encode(native) == C.encode(expected), 'runtime PID, raw bytes, active mods, native counts or seeds differ')
    return native


def verify(prepared, staged, req, run_id, pid, raw, replay):
    """Post-exit verification only. Returns platform attachments for the shared archive."""
    C.canonical_uuid(run_id, 'reference run ID')
    C.integer(pid, 1, 2**32 - 1, 'reference Java PID')
    child = staged['_child']
    need(child is not None and child.pid == pid and type(child.returncode) is int and child.returncode == 0
         and child.kill_requested is False, 'not the naturally exited direct Java handle')
    private = child.private_desktop
    need(type(child.input_desktop) is str and bool(child.input_desktop) and type(private) is str and
         re.fullmatch(r'[^\\\r\n]{1,127}\\' + desktop.DESKTOP_PREFIX + '[0-9a-f]{32}', private) and
         child.input_desktop.casefold() != private.rsplit('\\', 1)[1].casefold(), 'expected separate private and input desktops')
    check_staged_bytes(staged, prelaunch=False)
    game = staged['raw_dir']
    need(game == SLOT / 'game' and staged['log'] == SLOT / 'jvm.log', 'platform paths changed')
    request_sha = C.sha(prepared.request_raw)
    argv, planned = launch_files(prepared, prepared.request_raw, request_sha, run_id, staged['env'])
    need(list(child.args) == argv == staged['argv'] and staged['_files'] == planned, 'archiving different launch input bytes')
    need(os.path.samestat(staged['_log_id'], canonical(staged['log'], stat.S_ISREG)), 'JVM capture replaced after spawn')
    C.fields(raw, N.FILES, 'reference common raw bytes')
    for name, limit in N.FILES.items():
        path = staged['log'] if name == 'jvm.log' else game / name
        need(read_local(path, limit, single_link=True) == raw[name], f'common capture changed: {name}')
    crashes = game / 'crash-reports'
    if exists(crashes):
        canonical(crashes, stat.S_ISDIR)
        need(next(crashes.iterdir(), None) is None, 'native client produced a crash report')
    need(not exists(SLOT / f'hs_err_pid{pid}.log'), 'JVM produced a fatal error report')
    native_raw = read_local(game / 'runtime.json', RUNTIME_MAX, single_link=True)
    verify_runtime(prepared, req, run_id, pid, raw, replay, native_raw)
    saves = inspect_save(game, req['scout_save'])
    after_probe = registered_probe(prepared.probe_jar, req['inputs_sha256']['probe'], req['frame_sha256'])
    need(after_probe == prepared.probe_raw, 'registered reference probe changed after staging')
    after_preflight, paths, *_ = check_cache(prepared.java_home, prepared.client_jar, prepared.fixed)
    need(after_preflight == prepared.preflight_raw and paths == prepared.sources, 'pinned cache or exploded RB inputs changed')
    attachments = {'reference-preflight.json': prepared.preflight_raw, 'reference-runtime.json': native_raw,
                   'reference-save-inventory.json': C.encode(saves), 'reference-java.args': planned['java.args'],
                   'reference-launch.json': planned['spec.json'], 'reference-options.txt': planned['game/options.txt']}
    attachments['reference-audit.json'] = C.encode({'schema': N.schema('reference-audit'), 'request_sha256': request_sha,
        'run_id': run_id, 'pid': pid, 'jvm_exit': child.returncode, 'process_scope': 'direct_java_handle',
        'input_desktop': child.input_desktop, 'private_desktop': private, 'save': req['scout_save'],
        'fresh_save': True, 'saves_existed_at_spawn': False,
        'common_files_sha256': {name: C.sha(data) for name, data in raw.items()},
        'staged_files_sha256': {name: C.sha(data) for name, data in planned.items()},
        'files_sha256': {name: C.sha(data) for name, data in attachments.items()}})
    need(attachments.keys() == ARCHIVE.keys() and all(0 < len(raw) <= ARCHIVE[name] for name, raw in attachments.items()),
         'invalid platform archive bytes')
    return attachments


def main(argv=None):
    parser = argparse.ArgumentParser(description='Read-only reference cache audit (does not stage or launch)')
    parser.add_argument('mode', choices=('check-cache',))
    parser.add_argument('--frame', choices=N.FRAME_IDS, default='next')
    args = parser.parse_args(argv)
    if args.mode == 'check-cache':
        try:
            fixed = N.frozen_frame(args.frame)['platforms']['reference']['fixed_sha256']
            raw, *_ = check_cache(JAVA, CLIENT, fixed)
            record = C.decode(raw, PREFLIGHT_MAX, 'reference preflight')
            record.pop('stock_preflight')
            record['status'] = 'REFERENCE_CACHE_CHECKED_NOT_LAUNCHED'
        except (OSError, ValueError, TypeError, KeyError, BadZipFile) as error:
            print(str(error), file=sys.stderr)
            return 2
        sys.stdout.buffer.write(C.encode(record))
    return 0


if __name__ == '__main__':
    sys.exit(main())
