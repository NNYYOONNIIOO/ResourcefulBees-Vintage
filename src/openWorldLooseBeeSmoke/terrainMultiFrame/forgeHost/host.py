"""One Forge lane at a time; the frozen adapter and existing slot own the respective contracts."""

from dataclasses import dataclass
from pathlib import Path
from types import FunctionType
from uuid import uuid4
from zipfile import BadZipFile
import os
import re
import runpy
import stat
import subprocess
import sys

A = runpy.run_path(str(Path(__file__).resolve().parent.parent / 'forge/adapter.py'))
C, BASE, need = A['C'], A['BASE'], A['need']
SLOT = BASE['SLOT']
RUNTIME, PROFILE = A['SLOT'], A['PROFILE']
RECEIPTS = A['VALIDATION'] / 'receipts'
LOG = 'jvm.log'
RAW = ('terrain.json', 'terrain-source.json', LOG)
WATCHED = ('rb', 'ffd', 'probe', 'forge', 'vanilla_server', 'protocol')
KILL_SECONDS = 30
SCAN_ENTRIES = 2048
SCAN_DEPTH = 12
WORLD_DIRS = ('.', 'data', 'data/functions', 'data/advancements', 'region', 'playerdata', 'structures')
WORLD_NAMES = {'world', 'saves', 'region', 'playerdata', 'session.lock', 'dim-1', 'dim1'}
CAUGHT = (OSError, ValueError, KeyError, TypeError, BadZipFile, RecursionError, subprocess.SubprocessError, KeyboardInterrupt)


def pick(frame, lane_id):
    ordered = C['schedule'](frame)
    matches = [(i, spec) for i, spec in enumerate(ordered) if spec['lane_id'] == lane_id and spec['side'] == 'forge']
    need(len(matches) == 1, 'Use one exact preregistered Forge lane ID')
    return ordered, *matches[0]


def describe(ordered, index, spec):
    return C['lane_ref'](spec) | dict(schedule_ordinal=index + 1, frame_sha256=C['FRAME_SHA'],
        preceding_lane=None if index == 0 else ordered[index - 1]['lane_id'],
        next_lane=None if index + 1 == len(ordered) else ordered[index + 1]['lane_id'])


def ordinary_dir(path):
    info = C['plain'](path, stat.S_ISDIR)
    need(path == path.resolve(strict=True), f'Redirected directory: {path}')
    return info


def owned(path, original):
    need(os.path.samestat(ordinary_dir(path), original), f'Owned directory replaced: {path}')


def campaign_dir(path):
    path = path.absolute()
    need(path.parent == RECEIPTS and re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}', path.name),
         'Supply an existing campaign directory directly under validation receipts/')
    for directory in (A['VALIDATION'], RECEIPTS, path):
        ordinary_dir(directory)
    return path


def present(path):
    try:
        path.lstat()  # even a dangling reparse point claims the name
    except FileNotFoundError:
        return False
    return True


def history(frame, ordered, index, campaign, pins):
    """An exact settled prefix, never a second attempt or another adapter's platform verdict."""
    ordinary_dir(campaign)
    ids = set()
    for i, spec in enumerate(ordered):
        lane_dir = campaign / spec['lane_id']
        exists = present(lane_dir)
        if i >= index:
            need(not exists, f'Current or later lane already claimed: {spec["lane_id"]}')
            continue
        need(exists, f'Missing preceding lane: {spec["lane_id"]}')
        receipt = lane_dir / 'receipt.json'
        ordinary_dir(lane_dir)
        raw = C['read_file'](receipt, C['RECEIPT_LIMIT'])
        prior = C['decode'](raw, C['RECEIPT_LIMIT'], 'preceding lane receipt')
        previous = C['replay'](frame, spec, raw, lambda name, limit: C['read_file'](lane_dir / name, limit), pins[spec['side']])
        need(C['read_file'](receipt, C['RECEIPT_LIMIT']) == raw, 'Preceding receipt changed while checking order')
        need(prior['child_pid'] is None or prior['child_exit_confirmed'] is True,
             f'Preceding lane has an unconfirmed child: {spec["lane_id"]}')
        need(previous['run_id'] not in ids, 'Duplicate preceding run UUID')
        ids.add(previous['run_id'])
    return ids


@dataclass(frozen=True)
class Prepared:
    frame: dict
    ordered: list
    index: int
    spec: dict
    campaign: Path | None
    pinset: Path
    pinset_sha: str
    pins: dict
    paths: dict
    engine: list
    header: str
    java: Path
    cache: Path

    @property
    def inputs(self):
        return self.frame['inputs_sha256']['forge'] | {'probe': self.pins['forge']}


def prepare(args):
    frame = C['read_frame']()
    ordered, index, spec = pick(frame, args.lane_id)
    campaign = campaign_dir(args.receipts_root) if args.receipts_root is not None else None
    pinset = A['stable'](args.pinset)
    pins = C['read_pinset'](pinset, args.pinset_sha256)
    cache = args.gradle_home.resolve(strict=True)
    paths, engine, header = A['preflight'](frame, args.port_jar, args.ffd_jar, args.probe_jar, cache, pins['forge'])
    java = A['stable'](args.java)
    release = C['read_file'](java.parent.parent / 'release', 8192)
    need(java.name.lower() == 'java.exe' and java.parent.name.lower() == 'bin' and
         re.search(rb'(?m)^JAVA_VERSION="1\.8\.[0-9_]+"\r?$', release) and
         re.search(rb'(?m)^OS_ARCH="amd64"\r?$', release), 'Use the existing 64-bit Windows Java 8 JDK')
    if campaign is not None:
        history(frame, ordered, index, campaign, pins)
    return Prepared(frame, ordered, index, spec, campaign, pinset, args.pinset_sha256, pins, paths, engine, header, java, cache)


def runtime_env(slot):
    tmp, home = slot / 'tmp', slot / 'home'
    for directory in (tmp, home, home / 'appdata', home / 'localappdata'):
        directory.mkdir()
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH'}}
    env.update(TMP=str(tmp), TEMP=str(tmp), TMPDIR=str(tmp), HOME=str(home), USERPROFILE=str(home),
               APPDATA=str(home / 'appdata'), LOCALAPPDATA=str(home / 'localappdata'))
    return env


def stage(prepared):
    profile = PROFILE
    mods = profile / 'mods'
    profile.mkdir()
    mods.mkdir()
    cp = [profile / A['JAR'], *prepared.engine[1:]]
    staged = A['staged_paths'](cp)
    for key in ('rb', 'ffd', 'probe'):
        dest = staged[key]
        need(BASE['STOCK']['stage'](prepared.paths[key], dest.parent, dest.name) == dest, 'Unexpected staged destination')
    BASE['write_new'](staged['protocol'], C['read_file'](prepared.paths['protocol'], A['AUDIT_FILES'][A['PROTOCOL']]))
    return cp, staged


def snapshot(paths, pins):
    result = {}
    for key in WATCHED:
        path = paths[key]
        BASE['regular'](path)
        need(path.resolve(strict=True) == path, f'Redirected input: {key}')
        result[key] = BASE['sha'](path)
        need(result[key] == pins[key], f'{key} input digest changed: {path}')
    return result


def pid_ok(value):
    return type(value) is int and 1 <= value < (1 << 32)


def code_ok(value):
    return type(value) is int and -(1 << 31) <= value < (1 << 32)


@dataclass
class Child:
    attempted: bool = False  # set before Popen: an interrupted/ambiguous spawn is not safe proof of no child
    pid: int | None = None
    code: int | None = None
    natural_wait: bool = False

    @property
    def confirmed(self):
        return pid_ok(self.pid) and code_ok(self.code)

    def fields(self):
        return dict(child_pid=self.pid if pid_ok(self.pid) else None,
                    child_exit_confirmed=self.confirmed, jvm_exit=self.code if self.confirmed else None)

    def normal(self):
        need(self.attempted and self.natural_wait and self.confirmed and self.code == 0,
             f'Expected normal exit 0 from the actual Forge child; {self.fields()}')

    def can_reclaim(self, *, claimed, persisted):
        return (not self.attempted or self.confirmed) and (not claimed or persisted)


def wait_child(child, state, seconds):
    # Only the Popen handle for this command is ever waited on or killed; never a PID lookup.
    try:
        state.pid = child.pid
        need(pid_ok(state.pid), 'No valid Forge child PID')
        code = child.wait(timeout=seconds)
        need(code_ok(code) and child.poll() == code, 'Forge wait and poll disagree')
        state.natural_wait = True
    finally:
        try:
            if child.poll() is None:
                child.kill()
                child.wait(timeout=KILL_SECONDS)
        finally:
            observed = child.poll()
            if pid_ok(state.pid) and code_ok(observed):
                state.code = observed


def launch(command, env, seconds, state):
    with (RUNTIME / LOG).open('xb') as log:
        state.attempted = True
        child = subprocess.Popen(command, cwd=PROFILE, env=env, stdin=subprocess.DEVNULL, stdout=log,
                                 stderr=subprocess.STDOUT, creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        wait_child(child, state, seconds)
        log.flush()
        os.fsync(log.fileno())
    state.normal()


def bounded_tree(root, world, regions):
    """Only traverse ordinary entries, and inspect at most SCAN_ENTRIES + 1 of them."""
    ordinary_dir(root)
    world_files = {'session.lock': 8} | {name: len(BASE['EMPTY_HEADER']) for name in regions}
    remaining = SCAN_ENTRIES
    pending = [(root, 0)]
    while pending:
        parent, depth = pending.pop()
        ordinary_dir(parent)
        with os.scandir(parent) as entries:
            for entry in entries:
                remaining -= 1
                need(remaining >= 0 and depth < SCAN_DEPTH, 'World-write audit entry/depth budget exceeded')
                path = parent / entry.name
                info = entry.stat(follow_symlinks=False)
                is_dir = stat.S_ISDIR(info.st_mode)
                need((is_dir or stat.S_ISREG(info.st_mode)) and
                     not getattr(info, 'st_file_attributes', 0) & C['REPARSE'], f'Unsafe runtime entry: {path}')
                if path.is_relative_to(world):
                    rel = path.relative_to(world).as_posix()
                    if is_dir:
                        need(rel in WORLD_DIRS, f'Unexpected scout world directory: {rel}')
                    else:
                        need(rel in world_files and info.st_size == world_files[rel], f'Unexpected scout world file/size: {rel}')
                else:
                    name = entry.name.casefold()
                    need(name not in WORLD_NAMES and not name.startswith(('rb-loose-multi-', 'level.dat')) and
                         not name.endswith(('.mca', '.mcr', '.dat', '.dat_old', '.dat_new')),
                         f'Save-like entry outside the exact scout world: {path.relative_to(root)}')
                if is_dir:
                    pending.append((path, depth + 1))


def audit_world(slot, profile, spec, run_id, count):
    C['uuid'](run_id)
    ordinary_dir(profile)
    world_name = f'rb-loose-multi-{run_id}'
    regions = A['world_regions'](spec, count)
    bounded_tree(slot, profile / world_name, regions)
    # Private globals for the old bounded-world semantics; never change the ring or its WORLD.
    old = BASE['audit_world']
    ring_audit = FunctionType(old.__code__, old.__globals__ | {'WORLD': world_name})
    world_files = ring_audit(profile, regions)
    lock = C['read_file'](profile / world_name / 'session.lock', A['AUDIT_FILES']['session.lock'])
    need(C['sha'](lock) == world_files['session.lock'], 'Session lock changed during the native audit')
    return world_files, lock


def raw_paths(profile, slot):
    return {name: slot / name if name == LOG else profile / name for name in RAW}


def capture(raw, spec, run_id, inputs, state):
    state.normal()
    result = C['check_terrain'](raw['terrain.json'], spec, run_id)
    source = raw['terrain-source.json']
    C['check_source'](source, spec, run_id, result, inputs)
    C['check_markers'](raw[LOG], C['markers'](spec, run_id, inputs, result, C['sha'](source)))
    return result


def success(prepared, run_id, raw, state, observed, command, paths, before, after, world_files, lock, protocol):
    state.normal()
    spec, inputs = prepared.spec, prepared.inputs
    evidence = raw | {A['PROTOCOL']: protocol, 'session.lock': lock}
    launch_audit = state.fields() | dict(schema=A['LAUNCH_SCHEMA'], cwd=str(PROFILE), argv=command,
        gradle_home=str(prepared.cache), forge_class_path=prepared.header, jvm_log_sha256=C['sha'](raw[LOG]),
        inputs={key: dict(path=str(paths[key]), before_sha256=before[key], after_sha256=after[key]) for key in WATCHED})
    evidence['launch.json'] = C['canonical'](launch_audit)
    identity = C['identity'](spec, run_id)
    audit = identity | state.fields() | dict(schema=A['WORLD_SCHEMA'], pinset_sha256=prepared.pinset_sha,
        runtime=dict(path=str(RUNTIME), policy='discard_after_receipt'), world_files=world_files,
        files={key: C['sha'](evidence[key]) for key in A['AUDIT_FILES']})
    evidence['platform-receipt.json'] = C['canonical'](audit)
    record = identity | state.fields() | dict(schema=C['RECEIPT_SCHEMA'], status=observed['status'],
        inputs_sha256=inputs, error=None, files={name: C['sha'](evidence[name]) for name in C['FILES']})
    encoded = C['canonical'](record)
    A['replay'](prepared.frame, spec, encoded, lambda key, limit: evidence[key], prepared.pins, prepared.pinset_sha)
    return encoded, evidence


def failure(prepared, run_id, state, error, paths):
    # A null PID in history means no spawn attempt. If Popen was interrupted before giving us
    # a handle, preserve the lane claim and slot without publishing a misleading settled receipt.
    if state.attempted and not pid_ok(state.pid):
        raise ValueError(f'Launch attempted without a usable child PID: {str(error)[:1200]}') from error
    # No snapshot of moving files if the child is unconfirmed. Never archive saves or assert a platform pass.
    evidence = {}
    if state.confirmed:
        for name, path in paths.items():
            try:
                need(path.parent.resolve(strict=True) == path.parent, 'Redirected partial evidence root')
                raw = C['read_file'](path, C['FILES'][name])
                if raw:  # the common failure ledger only admits nonempty bounded artifacts
                    evidence[name] = raw
            except (OSError, ValueError):
                pass
    record = C['identity'](prepared.spec, run_id) | state.fields() | dict(schema=C['RECEIPT_SCHEMA'], status=C['FAILED'],
        inputs_sha256=prepared.inputs, error=f'{type(error).__name__}: {error}'[:1600],
        files={name: C['sha'](raw) for name, raw in evidence.items()})
    encoded = C['canonical'](record)
    C['replay'](prepared.frame, prepared.spec, encoded, lambda key, limit: evidence[key], prepared.pins['forge'])
    return encoded, evidence


def publish(slot, lane, lane_stat, encoded, evidence):
    owned(lane, lane_stat)
    need(evidence.keys() <= {*C['FILES'], *A['AUDIT_FILES']}, 'Non-evidence output is not archivable')
    for key, raw in evidence.items():
        BASE['write_new'](lane / key, raw)
    # Exclusive final link: readers see receipt.json only after it and all evidence are flushed.
    draft = slot / 'receipt.json'
    BASE['write_new'](draft, encoded)
    receipt = lane / 'receipt.json'
    receipt.hardlink_to(draft)
    return receipt


def invoke(prepared, run_id, slot_stat, state):
    cp, staged = stage(prepared)
    pins = prepared.inputs | {'protocol': C['BASE_PROTOCOL_SHA']}
    before = snapshot(staged, pins)
    env = runtime_env(RUNTIME)
    logging = BASE['REPO'] / 'src/openWorldBeeSmoke/log4j2.xml'
    command = A['argv'](prepared.java, cp, prepared.spec, run_id, prepared.pins['forge'], logging)
    launch(command, env, prepared.frame['stops']['forge_jvm_seconds'], state)
    owned(RUNTIME, slot_stat)
    ordinary_dir(PROFILE)
    expected = dict(prepared.pins)
    need(C['read_pinset'](prepared.pinset, prepared.pinset_sha) == expected, 'External pinset changed')
    snapshot(prepared.paths, pins)
    after = snapshot(staged, pins)
    raw = {name: C['read_file'](path, C['FILES'][name]) for name, path in raw_paths(PROFILE, RUNTIME).items()}
    observed = capture(raw, prepared.spec, run_id, prepared.inputs, state)
    world_files, lock = audit_world(RUNTIME, PROFILE, prepared.spec, run_id, observed['candidate_count'])
    protocol = C['read_file'](staged['protocol'], A['AUDIT_FILES'][A['PROTOCOL']])
    return success(prepared, run_id, raw, state, observed, command, staged, before, after, world_files, lock, protocol)


def run_lane(prepared, *, execute=False):
    need(execute is True and prepared.campaign is not None, 'Live launch needs explicit authorization and an existing campaign')
    ordinary_dir(RUNTIME.parent)
    slot, slot_stat = SLOT['reserve_runtime'](RUNTIME.parent)
    state = Child()
    claimed = persisted = False
    try:
        need(slot == RUNTIME, 'Runtime helper did not return the sole global slot')
        owned(slot, slot_stat)
        campaign = campaign_dir(prepared.campaign)
        used = history(prepared.frame, prepared.ordered, prepared.index, campaign, prepared.pins)
        run_id = str(uuid4())
        need(run_id not in used, 'Run UUID duplicates the archived prefix')
        lane = campaign / prepared.spec['lane_id']
        lane.mkdir()
        claimed = True
        lane_stat = ordinary_dir(lane)
        print(f'Forge terrain {prepared.spec["lane_id"]} / {run_id} | {RUNTIME / LOG}', file=sys.stderr, flush=True)
        try:
            encoded, evidence = invoke(prepared, run_id, slot_stat, state)
            accepted = True
        except CAUGHT as error:
            owned(RUNTIME, slot_stat)
            encoded, evidence = failure(prepared, run_id, state, error, raw_paths(PROFILE, RUNTIME))
            accepted = False
        owned(RUNTIME, slot_stat)
        receipt = publish(slot, lane, lane_stat, encoded, evidence)
        if accepted:
            result = A['verify'](receipt, prepared.pinset, prepared.pinset_sha)
        else:
            result = C['archive_replay'](prepared.frame, prepared.spec, receipt, prepared.pins)
        need(C['read_file'](receipt, C['RECEIPT_LIMIT']) == encoded, 'Published receipt disagrees with the captured evidence')
        persisted = True
        return result | dict(receipt=str(receipt), **state.fields())
    finally:
        if slot == RUNTIME and state.can_reclaim(claimed=claimed, persisted=persisted):
            SLOT['discard_runtime'](RUNTIME.parent, slot, slot_stat)
        else:
            print(f'Retained unconfirmed or unpublished slot: {slot}', file=sys.stderr, flush=True)
