"""Cold-check one human-visible Forge base-frame window; never stage, launch, or access a save."""

import argparse
from io import BytesIO
from pathlib import Path
import re
import sys

from window_plan import REF, WORK, archive, real_file

F = REF['F']
need, fields, integer = REF['need'], REF['fields'], REF['integer']
read, decode, sha = REF['read'], REF['decode'], REF['sha']
SCHEMA = 'rb-forge-open-world-loose-bee-window-receipt/v1'
CLIENT_SHA = '8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f'
RECEIPTS = WORK / 'receipts'
SLOT = WORK / 'run/rb-active-instance'
LIMITS = {'plan': 8192, 'binding': 8192, 'witness': F['MAX_WITNESS_BYTES'], 'log': 32 * 1024 * 1024}
SUFFIXES = {'plan': '.plan.json', 'binding': '.binding.json', 'witness': '.witness.json', 'log': '.forge.log'}
OBSERVER = b'rb_open_world_loose_bee_smoke'
# The pinned Forge universal JAR's stock console layout, not the headless runner's log4j config.
LOG_LINE = re.compile(rb'\[\d\d:\d\d:\d\d\] \[([^\]/]+)/([A-Z]+)\] \[([^\]]+)\]: (.*)')
LAUNCH = (b'main', b'INFO', b'LaunchWrapper', b'Launching wrapped minecraft {net.minecraft.client.main.Main}')
INTEGRATED = (b'Server thread', b'INFO', b'minecraft/IntegratedServer',
              b'Starting integrated minecraft server version 1.12.2')
STOP = {(b'Server thread', b'INFO', b'minecraft/MinecraftServer', b'Stopping server'),
        (b'Client thread', b'INFO', b'minecraft/Minecraft', b'Stopping!')}


def check_log(raw, *, run, plan_sha, witness_sha, pid, arm_tick):
    need(raw.endswith(b'\n'), 'Expected a complete stock console log')
    frozen = f'RB_LOOSE_WINDOW PLAN_FROZEN {run} {plan_sha} {pid}'.encode('ascii')
    start = f'RB_LOOSE_WINDOW WINDOW_START {run} {arm_tick}'.encode('ascii')
    complete = f'RB_LOOSE_WINDOW WINDOW_COMPLETE {run} {witness_sha}'.encode('ascii')
    ordered = [LAUNCH, (b'Client thread', b'INFO', OBSERVER, frozen), INTEGRATED,
               (b'Server thread', b'INFO', OBSERVER, start), (b'Server thread', b'INFO', OBSERVER, complete)]
    count, stops = 0, set()
    for line in BytesIO(raw):
        matched = LOG_LINE.fullmatch(line.rstrip(b'\r\n'))
        if matched is None:
            continue
        row = matched.groups()
        _, _, logger, message = row
        if (logger == OBSERVER and message.startswith(b'RB_LOOSE_WINDOW ')
                or logger == LAUNCH[2] and message.startswith(b'Launching wrapped minecraft ')
                or logger == INTEGRATED[2] and message.startswith(b'Starting integrated minecraft server version ')):
            need(count < len(ordered) and row == ordered[count], 'Wrong or repeated stock/observer log marker')
            count += 1
        elif row in STOP:
            need(count == len(ordered) and row not in stops, 'Early or repeated stock shutdown marker')
            stops.add(row)
    need(count == len(ordered) and stops == STOP, 'Missing stock/observer startup, window, or shutdown marker')


def checked_receipt(raw, pin):
    F['digest'](pin)
    need(len(raw) <= 8192 and sha(raw) == pin, 'Wrong independently recorded window receipt SHA-256 or byte budget')
    receipt = decode(raw, 8192, 'window receipt')
    need(type(receipt) is dict and receipt.get('schema') == SCHEMA,
         'Expected a human-visible Forge window receipt (not a scout or fixture)')
    fields(receipt, 'schema run_id world runtime wall_ms inputs_sha256 files_sha256'.split(), 'window receipt')
    return receipt


def verify_capture(receipt, receipt_sha, terrain, scout, raw):
    """Recompute the sidecars with a checked receipt and terrain already cold-verified by archive()."""
    protocol = REF['check_protocol']()
    fields(raw, LIMITS, 'archived window files')
    need(all(type(raw[k]) is bytes and 0 < len(raw[k]) <= limit for k, limit in LIMITS.items()),
         'Window sidecar exceeds its byte budget or is empty')
    need(receipt['files_sha256'] == {name: sha(data) for name, data in raw.items()}, 'Archived window sidecar bytes changed')
    need(terrain['selection']['status'] == 'ANCHOR_READY' and sha(scout) == terrain['terrain_sha256'],
         'No matching certified Forge base-frame anchor')
    plan = F['check_plan'](raw['plan'])
    need((receipt['run_id'], receipt['world']) == (plan['run_id'], plan['world']), 'Receipt names a different window/save')
    inputs = dict(forge=REF['FORGE_SHA'], vanilla_client=CLIENT_SHA, ffd=F['FFD_SHA'], rb=plan['port_sha256'],
                  probe=plan['probe_sha256'], protocol=REF['PROTOCOL_SHA'], terrain_receipt=terrain['receipt_sha256'])
    need(receipt['inputs_sha256'] == inputs, 'Wrong stock client, observer, Port, FFD, protocol or terrain receipt pins')
    flags = dict(path=str(SLOT), host='stock_forge_integrated', input_mode='human-visible', fresh_save=True,
                 normal_ui_exit=True, child_exit_confirmed=True, jvm_exit=0)
    runtime = receipt['runtime']
    fields(runtime, ('pid', *flags), 'runtime')
    need(all(type(runtime[k]) is type(v) and runtime[k] == v for k, v in flags.items()),
         'Expected the single stock GUI slot, human controls, fresh save and confirmed normal zero exit')
    pid = integer(runtime['pid'], 1, (1 << 32) - 1, 'actual child JVM PID')
    budgets = protocol['wall_budget_seconds']
    elapsed = receipt['wall_ms']
    fields(elapsed, budgets, 'monotonic wall durations')
    for name, seconds in budgets.items():
        integer(elapsed[name], 0, seconds * 1000, name + ' wall ms')
    result = REF['verify_lane'](raw['plan'], scout, raw['witness'], 'forge', raw['binding'])
    witness = decode(raw['witness'], LIMITS['witness'], 'raw witness')
    check_log(raw['log'], run=plan['run_id'], plan_sha=result['plan_sha256'], witness_sha=result['witness_sha256'],
              pid=pid, arm_tick=witness['ticks'][0][0])
    return dict(scope='forge_base_frame_single_window', paired=False, receipt_sha256=receipt_sha,
                terrain_receipt_sha256=inputs['terrain_receipt'], child_pid=pid, **result)


def verify_archive(receipt, receipt_sha, terrain_receipt):
    need(receipt.parent == RECEIPTS and receipt.suffix == '.json', 'Read a host receipt from the validation receipts directory')
    real_file(receipt)
    # Check the external pin before reading other files. No filename comes from the receipt.
    checked = checked_receipt(read(receipt, 8192), receipt_sha)
    terrain, scout = archive('forge', terrain_receipt)
    raw = {}
    for name, suffix in SUFFIXES.items():
        path = receipt.with_suffix(suffix)
        real_file(path)
        raw[name] = read(path, LIMITS[name])
    return verify_capture(checked, receipt_sha, terrain, scout, raw)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--receipt', type=Path, required=True)
    parser.add_argument('--receipt-sha256', required=True, help='Host receipt pin independently recorded after the real JVM exited')
    parser.add_argument('--terrain-receipt', type=Path, required=True, help='Original certified Forge base-frame terrain receipt')
    args = parser.parse_args(argv)
    try:
        result = verify_archive(args.receipt, args.receipt_sha256, args.terrain_receipt)
    except (ValueError, OSError, RecursionError) as problem:
        parser.exit(2, f'Forge window archive rejected: {problem}\n')
    sys.stdout.buffer.write(REF['encode'](result))
    return 0


if __name__ == '__main__':
    sys.exit(main())
