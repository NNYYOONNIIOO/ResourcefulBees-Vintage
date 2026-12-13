"""Evidence and single-slot lifecycle for the optional solidification release scope."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
from zipfile import BadZipFile

SCOPE = 'solidification-components'
SCHEMA = 'rb-solidification-components/v1'
WORLD = 'rb-solidification-components'
MARKER = '.rb-solidification-components-fixture'
DISPLAY = (1024, 768)
RESULT = 'solidification-components-result.json'
SLOT = runpy.run_path(str(Path(__file__).resolve().parent.parent / 'smoke/tools/runtime_slot.py'))


def snapshot(mb, item, count, repair_cost=0, damage=0, unbreakable=False):
    return {'honey_mb': mb, 'output': {'item': f'minecraft:{item}', 'count': count, 'damage': damage,
                                      'repair_cost': repair_cost, 'unbreakable': unbreakable}}


AIR = snapshot(1000, 'air', 0)
TOOL = snapshot(750, 'iron_pickaxe', 1, repair_cost=3, damage=7, unbreakable=True)
WRONG_NBT = snapshot(1000, 'iron_ingot', 62, repair_cost=4)
NO_SPACE = snapshot(1000, 'iron_ingot', 63, repair_cost=3)
INGOTS = snapshot(1000, 'iron_ingot', 62, repair_cost=3)
MERGED = snapshot(750, 'iron_ingot', 64, repair_cost=3)
CASES = (('tool', AIR, TOOL, 'Iron Pickaxe'), ('different-nbt', WRONG_NBT, WRONG_NBT, 'Iron Ingot'),
         ('no-space', NO_SPACE, NO_SPACE, 'Iron Ingot'), ('merged', INGOTS, MERGED, 'Iron Ingot'))


def screenshot_name(case):
    return f'{SCOPE}-{case}.png'


def validate_result(report):
    if not isinstance(report, dict) or report.get('schema') != SCHEMA:
        raise ValueError(f'Expected in-game schema {SCHEMA}')
    if report.get('status') != 'PASS' or 'error' in report:
        raise ValueError(f"In-game probe failed: {report.get('error', report.get('status'))}")
    rows = report.get('rows')
    if not isinstance(rows, list) or len(rows) != len(CASES):
        raise ValueError('Expected four separate ordered in-game rows')
    for row, (case, before, after, tooltip) in zip(rows, CASES):
        if not isinstance(row, dict):
            raise ValueError(f'{case}: missing in-game witness')
        ticks, window = row.get('elapsed_world_ticks'), row.get('window_id')
        if type(ticks) is not int or ticks < 6 or type(window) is not int or not 1 <= window <= 100:
            raise ValueError(f'{case}: missing natural tick or matching window witness')
        expected = {'case': case, 'before': before, 'server': after, 'client': after,
                    'tooltip': tooltip, 'screenshot': screenshot_name(case)}
        for key, value in expected.items():
            # JSON type matters: False, 0 and 0.0 are numerically equal in Python, but are different evidence.
            if json.dumps(row.get(key), sort_keys=True) != json.dumps(value, sort_keys=True):
                raise ValueError(f'{case}: wrong {key}: {row.get(key)!r}; expected {value!r}')
    if rows[0]['window_id'] == rows[1]['window_id'] or len({row['window_id'] for row in rows[1:]}) != 1:
        raise ValueError('Expected a new chamber menu after the ingot reload, then the same window for all stack controls')


def name_arg(value):
    if not re.fullmatch(r'[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,95}\.json', value):
        raise argparse.ArgumentTypeError('Use a simple receipt .json filename (no path)')
    return value


def exit_witness(launcher_exit, text):
    exits = [line.removeprefix('Private child exit: ') for line in (text or '').splitlines()
             if re.fullmatch(r'Private child exit: [0-9]+', line)]
    if len(exits) != 1 or int(exits[0]) == 259 or launcher_exit != int(exits[0]):
        return None
    return int(exits[0])


def check_png(path):
    with path.open('rb') as stream:
        head = stream.read(24)
        if (len(head) != 24 or head[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR'
                or struct.unpack('>II', head[16:]) != DISPLAY or path.stat().st_size <= 45):
            raise ValueError(f'Wrong PNG header/display: {path.name}')
        stream.seek(-12, os.SEEK_END)
        if stream.read() != b'\x00\x00\x00\x00IEND\xaeB`\x82':
            raise ValueError(f'Truncated PNG: {path.name}')


def collect(profile, proof, pictures, sha):
    # Only called after a matching JVM-exit witness. Keep valid partial captures from a failed assertion too.
    expected = {screenshot_name(case) for case, *_ in CASES}
    observed = {path.name: path for path in (profile / 'screenshots').glob('*.png')}
    picture_error = None
    for name in sorted(expected & observed.keys()):
        try:
            check_png(observed[name])
        except (ValueError, OSError) as error:
            picture_error = str(error)
        else:
            pictures.append(observed[name])
    level = profile / 'saves' / WORLD / 'level.dat'
    if level.is_file() and level.stat().st_size > 0:
        proof['level_dat_sha256'] = sha(level, 'sha256')
    with (profile / RESULT).open('rb') as stream:
        raw = stream.read(32769)
    if len(raw) > 32768:
        raise ValueError('Oversized in-game result')
    proof['in_game'] = json.loads(raw.decode('utf-8'))
    validate_result(proof['in_game'])
    if set(observed) != expected or len(pictures) != len(CASES):
        raise ValueError(picture_error or 'Expected exactly the four scoped PNGs')
    if not proof['level_dat_sha256']:
        raise ValueError('Missing integrated world level.dat')


def ensure_unused(receipt, image_dir):
    if any(path.exists() or path.is_symlink() for path in (receipt, image_dir)):
        raise FileExistsError(f'Receipt or screenshot directory already exists for {receipt.name}')


def publish(root, receipt, image_dir, proof, pictures, sha):
    if pictures:
        image_dir.mkdir()
        proof['screenshot_directory'] = str(image_dir)
        for path in pictures:
            digest = sha(path, 'sha256')
            target = image_dir / path.name
            with target.open('xb') as out, path.open('rb') as source:
                shutil.copyfileobj(source, out)
                out.flush()
                os.fsync(out.fileno())
            if sha(target, 'sha256') != digest:
                raise ValueError(f'Screenshot changed while publishing {path.name}')
            proof['screenshots'][path.name] = digest
    draft = root / 'solidification-receipt.json'
    with draft.open('x', encoding='utf-8', newline='\n') as file:
        json.dump(proof, file, indent=2, ensure_ascii=False)
        file.write('\n')
        file.flush()
        os.fsync(file.fileno())
    receipt.hardlink_to(draft)  # Atomic publication, outside the slot, without overwriting an existing receipt.


def run(args, stock, check_inputs, launch):
    if not args.receipt_name or args.long_name or args.scale != 2:
        raise ValueError(f'{SCOPE} needs --receipt-name, scale 2, and no --long-name')
    scratch = args.scratch.resolve(strict=True)
    if not scratch.is_dir() or scratch.name != 'run' or scratch.parent.name != 'forge-validation':
        raise ValueError(f'{SCOPE} requires the existing forge-validation/run parent')
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    if not receipts.is_dir():
        raise ValueError('Use the existing sibling receipts directory')
    receipt = receipts / name_arg(args.receipt_name)
    image_dir = receipt.with_name(receipt.stem + '-screenshots')
    ensure_unused(receipt, image_dir)
    inputs, hashes = check_inputs(args)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'scope': SCOPE, 'passed': False, 'input_sha256': hashes, 'forge': stock['FORGE'],
             'ffd_version': stock['FFD_VERSION'], 'ffd_file': stock['FFD_FILE_ID'], 'display': DISPLAY,
             'gui_scale': 2, 'language': 'en_us', 'launch_attempted': False, 'launcher_exit': None, 'jvm_exit': None,
             'child_exit_confirmed': False, 'in_game': None, 'level_dat_sha256': None,
             'screenshot_directory': None, 'screenshots': {}, 'error': None}
    published = False
    pictures = []
    try:
        ensure_unused(receipt, image_dir)
        try:
            proof['launcher_exit'] = launch(args, root, inputs, hashes, proof)
        except (AssertionError, OSError, ValueError, KeyError, subprocess.TimeoutExpired, BadZipFile, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        witness = SLOT['log_tail'](root / 'desktop.txt')
        proof['desktop_witness'] = witness
        proof['jvm_exit'] = exit_witness(proof['launcher_exit'], witness) if proof['launch_attempted'] else None
        proof['child_exit_confirmed'] = proof['jvm_exit'] is not None
        if proof['child_exit_confirmed']:
            try:
                collect(root / 'client', proof, pictures, stock['sha'])
            except (ValueError, OSError) as error:
                proof['error'] = f'{type(error).__name__}: {error}'
            if proof['jvm_exit'] != 0:
                proof['error'] = f"JVM exited {proof['jvm_exit']}; {proof['error'] or 'see client log'}"
            proof['passed'] = proof['jvm_exit'] == 0 and proof['error'] is None
        elif proof['error'] is None:
            proof['error'] = 'Private JVM exit was not confirmed'
        if not proof['passed']:
            proof['client_log_tail'] = SLOT['log_tail'](root / 'client.log', limit=16384)
        cleanup = not proof['launch_attempted'] or proof['child_exit_confirmed']
        proof['runtime'] = {'path': str(root), 'policy': 'discard_after_receipt' if cleanup else 'retain'}
        publish(root, receipt, image_dir, proof, pictures, stock['sha'])
        published = True
    finally:
        if not proof['launch_attempted'] or (published and proof['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Preserved shared slot for diagnosis: {root}')
    print(f"{'PASS' if proof['passed'] else 'FAIL'}: {receipt}")
    return 0 if proof['passed'] else 1
