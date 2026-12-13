"""Replay the R58 stock-machine locale evidence; the launch entry is ../run-release.py."""

import argparse
from hashlib import file_digest
import json
from pathlib import Path
import re
import runpy
import subprocess
from zipfile import BadZipFile

SCOPE = 'r58-locale-tanks'
SCHEMA = 'rb-machine-tank-r58-locale/v1'
RESULT = 'r58-machine-tank-text.json'
SHARED = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'solidification_scope.py'))
SLOT = SHARED['SLOT']
DISPLAY = SHARED['DISPLAY']
FORGE_INSTALLER_SHA256 = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
FFD_SHA256 = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
TEXT = {
    'en_us': ('Honey Pot', 'Honey Generator', 'Fluid:', 'Amount: ', 'Air', 'Catnip Honey', '0.5 Buckets',
              ('Tank Capacity Upgrade', 'Energy Capacity Upgrade', 'Energy Transfer Upgrade', 'Energy Generation Upgrade')),
    'zh_cn': ('蜂蜜壶', '发电机', '流体：', '数量：', '空气', '猫薄荷蜂蜜', '0.5 桶',
              ('储罐容量升级', '能量容量升级', '能量传输升级', '能量生成升级')),
}
POT = 'honey-pot-'
GEN = 'honey-generator-'
UPGRADES = ('empty-upgrade-hover', *(f'empty-upgrade-hover-{i}' for i in range(1, 4)))
COMMON = ('empty', 'empty-hover', 'outside-hover', 'half-fluid', 'filled-hover', 'filled-shift')
SCREENSHOTS = ({POT + base + '.png' for base in (*COMMON, '499-hover', '500-hover', '500-shift', '500-panel')} |
               {GEN + base + '.png' for base in (*COMMON, 'half-rf-hover', 'half-rf', *UPGRADES)})


def png(prefix, name):
    return prefix + name + '.png'


def cases(locale):
    pot, generator, fluid, amount, air, catnip, half_bucket, upgrades = TEXT[locale]

    def panel(case, mb, machine, shot):
        is_pot = machine == pot
        x, y, right = (36, 17, 129) if is_pot else (45, 18, 136)
        draws = ((machine, 8, 6, 176), (fluid, x, y, right), (f'{amount}{mb} mB', x, 39, right))
        return case, png(POT if is_pot else GEN, shot), {'painted_mb': mb}, draws

    def hover(case, mb, shift, tooltip, shot):
        return case, png(POT, shot), {'painted_mb': mb, 'server_mb': mb, 'shift': shift, 'tooltip': tooltip}, ()

    return (
        panel('pot-panel-empty', 0, pot, 'empty'), hover('pot-hover-empty', 0, False, [air, '0 mB'], 'empty-hover'),
        hover('pot-hover-499', 499, False, [catnip, '499 mB'], '499-hover'),
        hover('pot-hover-500', 500, False, [catnip, half_bucket], '500-hover'),
        hover('pot-hover-500-shift', 500, True, [catnip, '500 mB'], '500-shift'),
        panel('pot-panel-500', 500, pot, '500-panel'), panel('generator-panel-empty', 0, generator, 'empty'),
        *((f'generator-slot-{i}', png(GEN, UPGRADES[i]), {'slot': i, 'empty': True, 'tooltip': [label]}, ())
          for i, label in enumerate(upgrades)),
    )


def require_fields(record, expected, where):
    for key, value in expected.items():
        actual = record.get(key)
        if type(actual) is not type(value) or actual != value:
            raise ValueError(f'{where}: invalid {key}: {actual!r}; expected {value!r}')


def validate_result(report, locale):
    if not isinstance(report, dict) or locale not in TEXT or report.get('schema') != SCHEMA:
        raise ValueError(f'Expected {SCHEMA} and a cold en_us or zh_cn result')
    if report.get('status') != 'PASS' or 'error' in report:
        raise ValueError(f"In-game FAIL: {report.get('error', report.get('status'))}")
    require_fields(report, {key: locale for key in ('requested_locale', 'active_locale', 'options_locale')}, 'cold locale')
    screenshots = report.get('screenshots')
    if (not isinstance(screenshots, list) or len(screenshots) != len(SCREENSHOTS)
            or not all(isinstance(name, str) for name in screenshots) or set(screenshots) != SCREENSHOTS):
        raise ValueError('Wrong in-game screenshot manifest')
    rows, lanes = report.get('rows'), cases(locale)
    if not isinstance(rows, list) or len(rows) != len(lanes):
        raise ValueError('Expected 11 ordered locale observations')
    windows = []
    for row, (case, shot, fields, draws) in zip(rows, lanes):
        if not isinstance(row, dict):
            raise ValueError(f'{case}: missing row')
        require_fields(row, {'case': case, 'screenshot': shot, **fields}, case)
        window = row.get('window_id')
        if type(window) is not int or not 1 <= window <= 100:
            raise ValueError(f'{case}: invalid GUI window')
        windows.append(window)
        expected_keys = {'case', 'screenshot', 'window_id', *fields, *(['draws'] if draws else [])}
        if set(row) != expected_keys:
            raise ValueError(f'{case}: unexpected row fields')
        if draws:
            actual = row['draws']
            if not isinstance(actual, list) or len(actual) != len(draws):
                raise ValueError(f'{case}: expected three real foreground draws')
            for text, (label, x, y, right) in zip(actual, draws):
                if not isinstance(text, dict) or set(text) != {'text', 'x', 'y', 'font_width'}:
                    raise ValueError(f'{case}: missing draw metadata')
                require_fields(text, {'text': label, 'x': x, 'y': y}, case)
                width = text['font_width']
                if type(width) is not int or not 0 < width <= right - x:
                    raise ValueError(f'{case}: line does not fit before x={right}: {text!r}')
    if len(set(windows[:6])) != 1 or len(set(windows[6:])) != 1 or windows[0] == windows[6]:
        raise ValueError('Expected one continuous pot menu followed by a distinct generator menu')


def check_stock_language(cache, stock, locale):
    root = cache / 'caches/forge_gradle'
    metadata = json.loads((root / 'minecraft_repo/versions/1.12.2/version.json').read_text(encoding='utf-8'))
    index = metadata['assetIndex']
    assets = root / 'assets'
    path = assets / 'indexes' / (index['id'] + '.json')
    if stock['sha'](path, 'sha1') != index['sha1']:
        raise ValueError('Wrong cached vanilla asset index')
    if locale == 'zh_cn':
        digest = json.loads(path.read_text(encoding='utf-8'))['objects']['minecraft/lang/zh_cn.lang']['hash']
        if not re.fullmatch(r'[a-f0-9]{40}', digest) or stock['sha'](assets / 'objects' / digest[:2] / digest, 'sha1') != digest:
            raise ValueError('Missing or modified stock zh_cn language asset')


def collect(profile, proof, pictures, sha):
    # Copy only named, valid exhibit PNGs, including partial evidence on a confirmed FAIL.
    observed = {path.name: path for path in (profile / 'screenshots').glob('*.png')}
    for name in sorted(SCREENSHOTS & observed.keys()):
        SHARED['check_png'](observed[name])
        pictures.append(observed[name])
    with (profile / RESULT).open('rb') as source:
        raw = source.read(32769)
    if len(raw) > 32768:
        raise ValueError('Oversized machine text witness')
    proof['in_game'] = json.loads(raw.decode('utf-8'))
    validate_result(proof['in_game'], proof['language'])
    if observed.keys() != SCREENSHOTS:
        raise ValueError('Expected the complete set of 22 display PNGs')
    level = profile / 'saves/rb-machine-tank-gui/level.dat'
    if not level.is_file() or not level.stat().st_size:
        raise ValueError('Missing freshly created integrated-world level.dat')
    proof['level_dat_sha256'] = sha(level, 'sha256')


def run(args, stock, check_inputs, launch):
    if args.locale not in TEXT or args.long_name or args.scale != 2:
        raise ValueError('R58 requires --locale, scale 2, and no --long-name/resource packs')
    if not args.check_only and not args.receipt_name:
        raise ValueError('R58 live run requires a new --receipt-name')
    scratch = args.scratch.resolve(strict=True)
    if not scratch.is_dir() or scratch.name != 'run' or scratch.parent.name != 'forge-validation':
        raise ValueError('Use the existing forge-validation/run shared parent')
    if any((parent / '.git').exists() for parent in (scratch, *scratch.parents)):
        raise ValueError('Shared run parent must be outside the checkout')
    inputs, hashes = check_inputs(args)
    check_stock_language(inputs[1], stock, args.locale)
    if args.check_only:
        print(f'CHECK ONLY: {args.locale}; pinned production/sidecar/Forge/FFD and vanilla asset index; no slot or JVM')
        return 0
    receipts = SLOT['receipt_directory'](scratch, None).resolve(strict=True)
    try:
        receipt = receipts / SHARED['name_arg'](args.receipt_name)
    except argparse.ArgumentTypeError as error:
        raise ValueError(str(error)) from error
    image_dir = receipt.with_name(receipt.stem + '-screenshots')
    SHARED['ensure_unused'](receipt, image_dir)
    root, identity = SLOT['reserve_runtime'](scratch)
    proof = {'scope': SCOPE, 'passed': False, 'input_sha256': hashes, 'forge': stock['FORGE'],
             'ffd_version': stock['FFD_VERSION'], 'ffd_file': stock['FFD_FILE_ID'],
             'port_sha256': args.port_sha256.lower(), 'probe_sha256': args.probe_sha256.lower(),
             'display': DISPLAY, 'gui_scale': 2, 'language': args.locale, 'launch_attempted': False,
             'launcher_exit': None, 'jvm_exit': None, 'child_exit_confirmed': False,
             'in_game': None, 'level_dat_sha256': None, 'screenshot_directory': None, 'screenshots': {}, 'error': None}
    published, pictures = False, []
    try:
        SHARED['ensure_unused'](receipt, image_dir)
        try:
            proof['launcher_exit'] = launch(args, root, inputs, hashes, proof)
        except (AssertionError, OSError, ValueError, KeyError, BadZipFile, subprocess.TimeoutExpired, KeyboardInterrupt) as error:
            proof['error'] = f'{type(error).__name__}: {error}'
        witness = SLOT['log_tail'](root / 'desktop.txt')
        proof['desktop_witness'] = witness
        if proof['launch_attempted']:
            proof['jvm_exit'] = SHARED['exit_witness'](proof['launcher_exit'], witness)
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
        SHARED['publish'](root, receipt, image_dir, proof, pictures, stock['sha'])
        published = True
    finally:
        if not proof['launch_attempted'] or (published and proof['child_exit_confirmed']):
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Preserved shared slot for diagnosis: {root}')
    print(f"{'PASS' if proof['passed'] else 'FAIL'} {args.locale}: {receipt}")
    return 0 if proof['passed'] else 1


def verify_receipt(path, locale):
    path = path.resolve(strict=True)
    receipt = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(receipt, dict):
        raise ValueError('Invalid receipt')
    require_fields(receipt, {'scope': SCOPE, 'language': locale, 'passed': True, 'launch_attempted': True,
                            'child_exit_confirmed': True, 'launcher_exit': 0, 'jvm_exit': 0, 'gui_scale': 2,
                            'display': list(DISPLAY), 'forge': '1.12.2-14.23.5.2859', 'ffd_version': '1.7.1',
                            'ffd_file': 9983436, 'error': None}, path.name)
    witness = receipt.get('desktop_witness')
    if not isinstance(witness, str) or SHARED['exit_witness'](receipt['launcher_exit'], witness) != 0:
        raise ValueError(f'{path.name}: no matching JVM exit witness')
    validate_result(receipt.get('in_game'), locale)
    files = receipt.get('screenshots')
    folder = path.with_name(path.stem + '-screenshots')
    if not isinstance(files, dict) or files.keys() != SCREENSHOTS or receipt.get('screenshot_directory') != str(folder):
        raise ValueError(f'{path.name}: invalid published screenshot binding')
    if folder.resolve(strict=True) != folder or {p.name for p in folder.glob('*.png')} != SCREENSHOTS:
        raise ValueError(f'{path.name}: inconsistent published screenshot directory')
    for name, digest in files.items():
        image = folder / name
        if not image.is_file() or image.resolve(strict=True) != image:
            raise ValueError(f'{path.name}: unexpected screenshot path: {name}')
        SHARED['check_png'](image)
        with image.open('rb') as source:
            if file_digest(source, 'sha256').hexdigest() != digest:
                raise ValueError(f'{path.name}: screenshot changed: {name}')
    inputs = receipt.get('input_sha256')
    if not isinstance(inputs, dict) or len(inputs) != 4:
        raise ValueError(f'{path.name}: incomplete pinned inputs')
    for key in ('port_sha256', 'probe_sha256', 'level_dat_sha256'):
        digest = receipt.get(key)
        if not isinstance(digest, str) or not re.fullmatch('[a-f0-9]{64}', digest):
            raise ValueError(f'{path.name}: missing {key}')
    pins = {receipt['port_sha256'], receipt['probe_sha256'], FFD_SHA256, FORGE_INSTALLER_SHA256}
    if len(pins) != 4 or not all(isinstance(value, str) for value in inputs.values()) or pins != set(inputs.values()):
        raise ValueError(f'{path.name}: inconsistent input pins')
    return receipt


def verify_pair(zh, en):
    left, right = verify_receipt(zh, 'zh_cn'), verify_receipt(en, 'en_us')
    for key in ('port_sha256', 'probe_sha256', 'input_sha256'):
        if left[key] != right[key]:
            raise ValueError(f'Bilingual pair had different {key}')
    print(f'PASS bilingual: 11 witnessed rows and 22 intact PNGs per locale, production SHA-256 {left["port_sha256"]}')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('command', choices=('verify-pair',))
    cli.add_argument('--zh', type=Path, required=True)
    cli.add_argument('--en', type=Path, required=True)
    args = cli.parse_args()
    try:
        verify_pair(args.zh, args.en)
    except (OSError, ValueError, KeyError) as error:
        cli.exit(1, f'FAIL: {error}\n')
