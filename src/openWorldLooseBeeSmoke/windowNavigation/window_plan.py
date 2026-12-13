"""Read a verified base-frame receipt and render a single window plan; never stage or launch."""

import argparse
from hashlib import file_digest
from pathlib import Path
import runpy
import stat
import sys
from zipfile import BadZipFile, ZipFile

HERE = Path(__file__).resolve().parent
WORK = HERE.parents[4] / 'work/forge-validation'
REF = runpy.run_path(str(HERE.parent / 'reference/verify.py'))
need, digest = REF['need'], REF['F']['digest']
LANES = {'forge': 'terrainForge', 'reference': 'terrainReference'}
MODES = ('human-visible', 'native-keys-visible')
FORGE_PREFIX = 'com/teamresourceful/resourcefulbees/smoke/openworldloosebee/'
REFERENCE_PREFIX = 'rb26/openworldloose/'


def real_file(path):
    need(path.is_absolute() and path == path.resolve(strict=True), f'Expected a canonical absolute file: {path}')
    info = path.lstat()
    need(stat.S_ISREG(info.st_mode) and not getattr(info, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
         f'Expected a regular file without redirection: {path}')


def file_sha(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def archive(side, receipt):
    root = WORK / 'receipts'
    if side == 'forge':
        need(receipt.parent == root and receipt.suffix == '.json', 'Expected a Forge receipt directly under validation receipts')
        terrain = receipt.with_suffix('.terrain.json')
    else:
        need(receipt.parent.parent == root and receipt.name == 'receipt.json', 'Expected a 26.3 archived receipt.json')
        terrain = receipt.with_name('terrain.json')
    for path in (receipt, terrain):
        real_file(path)
    receipt_sha = file_sha(receipt)
    verifier = runpy.run_path(str(HERE.parent / LANES[side] / 'run.py'))['verify']
    accepted = verifier(receipt)
    scout = REF['read'](terrain, REF['MAX_SCOUT_BYTES'])
    need(accepted == REF['select_anchor'](scout, side) and file_sha(receipt) == receipt_sha,
         'Archived receipt or terrain changed during planning')
    return dict(side=side, protocol_sha256=REF['PROTOCOL_SHA'], receipt=str(receipt), receipt_sha256=receipt_sha,
                terrain=str(terrain), terrain_sha256=accepted['scout_sha256'], selection=accepted), scout


def checked_jar(path, expected, label):
    digest(expected)
    need(not path.is_relative_to(WORK / 'run') and path.suffix.lower() == '.jar', f'Use a stable {label} JAR outside run/')
    real_file(path)
    actual = file_sha(path)
    need(actual == expected, f'{label} SHA-256 mismatch: expected {expected}, got {actual}: {path}')
    return {'path': str(path), 'sha256': actual}


def probe_shape(path, side):
    if side == 'forge':
        prefix, main, major = FORGE_PREFIX, 'LooseBeeRecorder', 52
        required, markers = prefix + 'LooseBeeRecorder$Window.class', (b'func_82737_E', b'func_184103_al')
        allowed = {'META-INF/MANIFEST.MF'}
    else:
        prefix, main, major = REFERENCE_PREFIX, 'LooseBeeObserver', 69
        required, markers = 'META-INF/neoforge.mods.toml', (b'rb26_open_world_loose_bee_smoke',)
        allowed = {'META-INF/MANIFEST.MF', required}
    with ZipFile(path) as jar:
        entries = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
        need(len(entries) == len(set(entries)) and all(
            name in allowed or (name.startswith(prefix) and name.endswith('.class')) for name in entries),
            'Unexpected window observer payload')
        owner = prefix + main + '.class'
        need({owner, required, prefix + 'NativeJoinPath.class'} <= set(entries), 'Missing window observer entries')
        need(max(jar.getinfo(name).file_size for name in (owner, required)) <= 128 * 1024, 'Unexpectedly large observer entry')
        manifest_name = 'META-INF/MANIFEST.MF'
        if manifest_name in entries:
            need(jar.getinfo(manifest_name).file_size <= 8192, 'Unexpectedly large observer manifest')
            manifest = jar.read(manifest_name).lower()
            need(not any(key in manifest for key in (b'premain-class:', b'agent-class:', b'fmlcoreplugin:',
                                                     b'tweakclass:', b'class-path:', b'main-class:')),
                 'Window observer may not install a bootstrap or transformer')
        raw, context = jar.read(owner), jar.read(required)
        need(raw[:4] == b'\xca\xfe\xba\xbe' and int.from_bytes(raw[6:8], 'big') == major and b'PLAN_FROZEN' in raw
             and all(marker in context for marker in markers), "Expected the pinned lane's stock window observer")
        if side == 'forge':
            need(b'RB_LOOSE_WINDOW PLAN_FROZEN {} {} {}' in raw and b'RB_LOOSE_WINDOW WINDOW_COMPLETE {} {}' in context,
                 'Rebuild the Forge window observer with PID and raw witness hash markers')


def prepare(base, scout, *, run_id, world, probe_jar, probe_sha256, port_jar, input_mode):
    side = base['side']
    selection = base['selection']
    need(selection['status'] == 'ANCHOR_READY', 'No qualifying base-frame anchor; do not start a window')
    need(input_mode in MODES, 'Declare the input mode before planning')
    need((port_jar is not None) == (side == 'forge'), 'Only the Forge lane takes the terrain-pinned --port-jar')
    plan = REF['make_plan'](scout, side, run_id, world, probe_sha256)
    artifacts = {}
    if side == 'forge':
        artifacts['port'] = checked_jar(port_jar, plan['port_sha256'], 'Terrain-bound Port')
    artifacts['observer'] = checked_jar(probe_jar, probe_sha256, 'Window observer')
    probe_shape(probe_jar, side)
    raw = REF['encode'](plan)
    binding = REF['forge_binding'](raw, scout) if side == 'forge' else None
    REF['check_bound'](raw, scout, side, REF['encode'](binding) if binding is not None else None)
    return base | dict(status='PLAN_READY_NOT_STARTED', input_mode_intent=input_mode, artifacts=artifacts,
                       plan=plan, plan_sha256=REF['sha'](raw), forge_binding=binding)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    for mode in ('waypoint', 'prepare'):
        cmd = modes.add_parser(mode)
        cmd.add_argument('--side', choices=LANES, required=True)
        cmd.add_argument('--terrain-receipt', type=Path, required=True)
    for name in ('run-id', 'world', 'probe-sha256'):
        cmd.add_argument('--' + name, required=True)
    cmd.add_argument('--probe-jar', type=Path, required=True)
    cmd.add_argument('--port-jar', type=Path)
    cmd.add_argument('--input-mode', choices=MODES, required=True)
    args = parser.parse_args(argv)
    try:
        base, scout = archive(args.side, args.terrain_receipt)
        if args.mode == 'waypoint':
            status = 'WAYPOINT_READY_NOT_STARTED' if base['selection']['status'] == 'ANCHOR_READY' else 'UNAVAILABLE'
            result = base | {'status': status}
        else:
            result = prepare(base, scout, run_id=args.run_id, world=args.world, probe_jar=args.probe_jar,
                             probe_sha256=args.probe_sha256, port_jar=args.port_jar, input_mode=args.input_mode)
        sys.stdout.buffer.write(REF['encode'](result))
    except (OSError, ValueError, KeyError, RecursionError, BadZipFile) as error:
        parser.exit(2, f'Window preflight rejected: {error}\n')
    return 0


if __name__ == '__main__':
    sys.exit(main())
