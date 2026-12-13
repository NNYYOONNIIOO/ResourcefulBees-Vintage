"""Evidence for a real custom_data output and, optionally, a second Forge client's Anvil reopen."""
import json
from pathlib import Path
import runpy
import subprocess
from zipfile import BadZipFile

SHARED = runpy.run_path(str(Path(__file__).resolve().with_name('solidification_scope.py')))
SLOT = SHARED['SLOT']
SCOPE = 'solidification-custom-data'
WORLD = f'rb-{SCOPE}'
SCHEMA = f'{WORLD}/v1'
TOOL_DATA = {'quest_batch': [8, 'rainbow'], 'serial': [4, 4294967337], 'Damage': [1, 91],
             'RepairCost': [1, 77], 'Unbreakable': [1, 0], 'display': [10, {'Name': [8, 'Payload only']}]}
ERRORS = (AssertionError, OSError, ValueError, KeyError, subprocess.TimeoutExpired, BadZipFile, KeyboardInterrupt)


def snapshot(mb, item, count, payload=None, **fields):
    state = SHARED['snapshot'](mb, item, count, **fields)
    state['output']['custom_data'] = payload
    return state


def ingots(mb, count, batch):
    return snapshot(mb, 'iron_ingot', count, {'quest_batch': [8, batch]})


AIR = snapshot(1000, 'air', 0)
TOOL = snapshot(750, 'iron_pickaxe', 1, TOOL_DATA, repair_cost=3, damage=7, unbreakable=True)
DIFFERENT = ingots(1000, 62, 'other')
MERGE_INPUT = ingots(1000, 62, 'rainbow')
MERGED = ingots(750, 64, 'rainbow')
CASES = (('custom-tool', AIR, TOOL, 'Iron Pickaxe'), ('custom-different-batch', DIFFERENT, DIFFERENT, 'Iron Ingot'),
         ('custom-merged', MERGE_INPUT, MERGED, 'Iron Ingot'))


def screenshot(case):
    return f'{SCOPE}-{case}.png'


def require(value, reason):
    if not value:
        raise ValueError(reason)


def equal(actual, expected, what):
    # A receipt that replaces a Boolean, integer, or typed tag with a numerically equal JSON value still fails.
    require(json.dumps(actual, sort_keys=True) == json.dumps(expected, sort_keys=True),
            f'{what}: wanted {expected!r}, got {actual!r}')


def rows_for(report, phase, count):
    require(isinstance(report, dict) and report.get('schema') == SCHEMA and report.get('phase') == phase,
            f'Missing {SCHEMA} {phase} evidence')
    require(report.get('status') == 'PASS' and 'error' not in report,
            f"{phase} probe failed: {report.get('error', report.get('status'))}")
    started, rows = report.get('jvm_started_at_ms'), report.get('rows')
    require(type(started) is int and started > 0, f'{phase}: missing JVM start witness')
    require(isinstance(rows, list) and len(rows) == count and all(isinstance(row, dict) for row in rows),
            f'{phase}: expected {count} ordered rows')
    return rows


def valid_pos(pos):
    return (isinstance(pos, list) and len(pos) == 3 and all(type(n) is int for n in pos)
            and abs(pos[0]) < 30000000 and 0 <= pos[1] < 256 and abs(pos[2]) < 30000000)


def validate_write(report):
    rows = rows_for(report, 'write', len(CASES))
    require(report.get('flushed') is True, 'Custom_data writer did not flush the saved world')
    for row, (name, before, after, tooltip) in zip(rows, CASES):
        elapsed, window = row.get('elapsed_world_ticks'), row.get('window_id')
        require(type(elapsed) is int and elapsed >= 6 and type(window) is int and 1 <= window <= 100,
                f'{name}: missing natural ticks or production window')
        require(valid_pos(row.get('pos')), f'{name}: invalid Overworld block position')
        expected = dict(case=name, before=before, server=after, client=after, tooltip=tooltip, screenshot=screenshot(name))
        for key, want in expected.items():
            equal(row.get(key), want, f'{name} writer {key}')
    for key in ('pos', 'window_id'):
        require(rows[0][key] != rows[1][key] == rows[2][key], f'Wrong tool/ingot chamber boundary: {key}')
    return rows


def validate_read(report, writer):
    rows = rows_for(report, 'read', 2)
    require(report['jvm_started_at_ms'] > writer['jvm_started_at_ms'], 'Reader must be a new JVM after the writer')
    for row, expected in zip(rows, (writer['rows'][0], writer['rows'][2])):
        equal(row.get('case'), expected['case'], 'Reopened case')
        equal(row.get('pos'), expected['pos'], f"{expected['case']} reopened position")
        for key in ('anvil', 'reopened'):
            equal(row.get(key), expected['server'], f"{expected['case']} {key}")


def written_world(profile, rows, sha):
    world = profile / 'saves' / WORLD
    level = world / 'level.dat'
    require(level.is_file() and level.stat().st_size > 0, 'Missing writer level.dat')
    names = {f"r.{row['pos'][0] >> 9}.{row['pos'][2] >> 9}.mca" for row in (rows[0], rows[2])}
    digests = {}
    for name in sorted(names):
        region = world / 'region' / name
        require(region.is_file() and region.stat().st_size > 8192, f'Missing nonempty writer Anvil region {name}')
        digests[name] = sha(region, 'sha256')
    return {'level_dat_sha256': sha(level, 'sha256'), 'region_sha256': digests}


def collect_pictures(profile, pictures):
    expected = {screenshot(name) for name, *_ in CASES}
    observed = {path.name: path for path in (profile / 'screenshots').glob('*.png')}
    errors = []
    for name in sorted(expected & observed.keys()):
        try:
            SHARED['check_png'](observed[name])
        except (ValueError, OSError) as error:
            errors.append(str(error))
        else:
            pictures.append(observed[name])
    require(set(observed) == expected and len(pictures) == len(CASES),
            '; '.join(errors) or 'Expected exactly the three custom_data writer PNGs')


def run_phase(phase, proof, args, root, inputs, hashes, launch, pictures):
    entry = proof['phases'][phase] = dict(launch_attempted=False, launcher_exit=None, jvm_exit=None,
                                          child_exit_confirmed=False, desktop_witness=None, in_game=None, error=None)
    read = phase == 'read'
    profile = root / 'client'
    suffix = '-read' if read else ''
    try:
        entry['launcher_exit'] = launch(args, root, inputs, hashes, entry, read=read)
    except ERRORS as error:
        entry['error'] = f'{type(error).__name__}: {error}'
    entry['desktop_witness'] = SLOT['log_tail'](root / f'desktop{suffix}.txt')
    if entry['launch_attempted']:
        entry['jvm_exit'] = SHARED['exit_witness'](entry['launcher_exit'], entry['desktop_witness'])
    entry['child_exit_confirmed'] = entry['jvm_exit'] is not None
    try:
        if entry['child_exit_confirmed']:
            # Collect diagnostics before gating on success. In particular, retain writer PNGs after a failed assertion.
            with (profile / f'{SCOPE}-{phase}-result.json').open('rb') as stream:
                raw = stream.read(32769)
            require(len(raw) <= 32768, f'Oversized {phase} result')
            entry['in_game'] = json.loads(raw.decode('utf-8'))
    except (ValueError, OSError) as error:
        entry['error'] = entry['error'] or f'{type(error).__name__}: {error}'
    report = entry['in_game']
    if isinstance(report, dict) and report.get('status') == 'FAIL':
        entry['error'] = entry['error'] or f"Probe failed: {report.get('error', '(no diagnostic)')}"
    if entry['child_exit_confirmed'] and not read:
        try:
            collect_pictures(profile, pictures)
        except (ValueError, OSError) as error:
            entry['error'] = entry['error'] or f'{type(error).__name__}: {error}'
    if not entry['child_exit_confirmed']:
        entry['error'] = entry['error'] or 'Private JVM exit was not confirmed'
    elif entry['jvm_exit'] != 0:
        entry['error'] = f"JVM exit {entry['jvm_exit']}: {entry['error'] or 'see client log'}"
    require(entry['error'] is None, f"{phase}: {entry['error']}")
    return entry['in_game']


def run(args, stock, check_inputs, launch):
    require(args.receipt_name and args.scale == 2 and not args.long_name,
            f'{SCOPE} needs --receipt-name, scale 2, and no --long-name')
    scratch = args.scratch.resolve(strict=True)
    require(scratch.is_dir() and scratch.name == 'run' and scratch.parent.name == 'forge-validation',
            f'{SCOPE} requires the existing forge-validation/run parent')
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    require(receipts.is_dir(), 'Use the existing sibling receipts directory')
    receipt = receipts / SHARED['name_arg'](args.receipt_name)
    images = receipt.with_name(receipt.stem + '-screenshots')
    SHARED['ensure_unused'](receipt, images)
    inputs, hashes = check_inputs(args)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = dict(scope=SCOPE, reopen_requested=args.reopen, passed=False, input_sha256=hashes,
                 forge=stock['FORGE'], ffd_version=stock['FFD_VERSION'], ffd_file=stock['FFD_FILE_ID'],
                 display=SHARED['DISPLAY'], gui_scale=2, language='en_us', phases={}, written_world=None,
                 screenshot_directory=None, screenshots={}, error=None)
    saved = False
    pictures = []
    try:
        SHARED['ensure_unused'](receipt, images)
        try:
            profile, sha = root / 'client', stock['sha']
            writer = run_phase('write', proof, args, root, inputs, hashes, launch, pictures)
            rows = validate_write(writer)
            proof['written_world'] = written_world(profile, rows, sha)
            if args.reopen:
                reader = run_phase('read', proof, args, root, inputs, hashes, launch, pictures)
                validate_read(reader, writer)
            proof['passed'] = True
        except ERRORS as error:
            proof['error'] = f'{type(error).__name__}: {error}'
            for phase, entry in proof['phases'].items():
                entry['client_log_tail'] = SLOT['log_tail'](root / ('client.log' if phase == 'write' else 'client-read.log'), limit=16384)
        safe = all(not entry['launch_attempted'] or entry['child_exit_confirmed'] for entry in proof['phases'].values())
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if safe else 'retain'}
        SHARED['publish'](root, receipt, images, proof, pictures, stock['sha'])
        saved = True
    finally:
        launched = [entry for entry in proof['phases'].values() if entry['launch_attempted']]
        if not launched or (saved and all(entry['child_exit_confirmed'] for entry in launched)):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Preserved shared slot for diagnosis: {root}')
    print(f"{'PASS' if proof['passed'] else 'FAIL'}: {receipt}")
    return 0 if proof['passed'] else 1
