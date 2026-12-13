"""Offline verifier for one R75 arm and for a pair of independently produced receipts."""
import argparse
from copy import deepcopy
from hashlib import file_digest
import json
from pathlib import Path, PureWindowsPath
import re
import sys
from uuid import UUID
from zipfile import BadZipFile, ZipFile

PROBE_SCHEMA = 'r75-beekeeper-restock/v1'
RECEIPT_SCHEMA = 'r75-beekeeper-slot/v1'
FFD_VERSION, FFD_FILE = '1.7.1', 9983436
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
INSTALLER_SHA = 'dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76'
CONFIG_SHA = '2757fe254e89e35c7c8127ed46f712c65b3d71c062c13beb8fb25b734c9ba356'
FORGE, JAVA, SEED = '14.23.5.2859', '1.8.0_202', 9963505
WORLD, SLOT = 'R75BeekeeperRestock', 'rb-active-instance'
AGE_LIMIT, COOLDOWN, EARLY_WINDOW = 12000, 300, 20
WORK_RADIUS_SQ = 1.73 ** 2
MODERN, OFFER, CHECK = 'modern_trades', 'farmers_future_delight:offer', 'lastWorkCheck'
WAX, JAR, ROSE = 'resourcefulbees:wax', 'resourcefulbees:bee_jar', 'resourcefulbees:gold_rose_bush'
PACKAGE = 'com/teamresourceful/resourcefulbees/'
HOOK_CLASSES = tuple(PACKAGE + 'trade/' + name + '.class' for name in ('BeekeeperHarvestGoal', 'FfdBeekeeperWork'))
PROBE_CLASS = PACKAGE + 'smoke/R75BeekeeperRestockProbe.class'
HEX = re.compile(r'[0-9a-f]{64}')
RUN_ID = re.compile(r'[0-9a-f]{32}')
INPUTS = {'java', 'installer', 'ffd', 'probe', 'port', 'stock_classpath'}
CHECKPOINT = ('level.dat', 'data/farmers_future_delight_workstations.dat')


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def _entries(archive):
    entries = {}
    for member in archive.infolist():
        if member.is_dir():
            continue
        require(member.filename not in entries, 'Duplicate JAR member: ' + member.filename)
        with archive.open(member) as stream:
            entries[member.filename] = file_digest(stream, 'sha256').hexdigest()
    return entries


def hook_delta(a, b):
    """Uncompressed entry bytes, not ZIP timestamps. Source/build provenance is separate."""
    with ZipFile(a) as old, ZipFile(b) as new:
        left, right = _entries(old), _entries(new)
        require(left.keys() == right.keys(), 'Production JARs have different entry sets')
        require(PROBE_CLASS not in left and all(name in left for name in HOOK_CLASSES), 'Not two production-only port JARs')
        changed = {name for name in left if left[name] != right[name]}
        require(changed == set(HOOK_CLASSES), 'Production JAR delta is not exactly the two hook classes')
        for name in HOOK_CLASSES:
            old_class, new_class = old.read(name), new.read(name)
            require(old_class.startswith(b'\xca\xfe\xba\xbe') and new_class.startswith(b'\xca\xfe\xba\xbe')
                    and b'resetWorkCheckOnLoad' not in old_class and b'resetWorkCheckOnLoad' in new_class,
                    'Unexpected retained/reset hook class markers')
        return {name: {'A': left[name], 'B': right[name]} for name in HOOK_CLASSES}


def load(path):
    def unique(pairs):
        row = {}
        for key, value in pairs:
            require(key not in row, 'Duplicate JSON key: ' + key)
            row[key] = value
        return row

    def reject(token):
        raise ValueError('Non-finite JSON number: ' + token)

    return json.loads(path.read_text(encoding='utf-8'), object_pairs_hook=unique, parse_constant=reject)


def integer(value, lo, hi):
    return type(value) is int and lo <= value <= hi


def tick(value):
    return integer(value, 0, AGE_LIMIT - 1)


def position(value):
    return (type(value) is list and len(value) == 3 and integer(value[0], -29999999, 29999999)
            and integer(value[1], 0, 255) and integer(value[2], -29999999, 29999999))


def nbt_int(value, suffix=''):
    require(type(value) is str and re.fullmatch(r'(0|-?[1-9][0-9]{0,18})' + suffix, value), 'Invalid typed NBT number')
    return int(value.removesuffix(suffix))


def optional_number(state, key, suffix=''):
    return nbt_int(state[key], suffix) if key in state else 0


def _state(state, villager, xp):
    modern = state[MODERN]
    require(state['villager'] == villager and integer(state['xp'], xp, xp) and optional_number(modern, 'experience') == xp
            and integer(state['rank'], 1, 1) and nbt_int(modern['level']) == 1
            and integer(state['career_level'], 1, 1) and modern['enabled'] == '1b', 'Wrong villager XP/rank/state')
    require(state['binding']['profession'] == 'resourcefulbees:beekeeper' and state['binding']['career'] == 'beekeeper',
            'Missing native beekeeper binding')
    require(type(state['offers']) is list and len(state['offers']) == 2 and tick(state['last_worked']), 'Missing novice offer NBT')
    require(tick(optional_number(modern, 'lastRestock', 'L')) and 0 <= optional_number(modern, 'restocksToday') <= 2
            and optional_number(modern, 'lastCheckDay', 'L') == 0, 'Invalid native restock budget or day')
    return modern


def _sound(sound, villager, site, at):
    require(sound['id'] == 'minecraft:item.bottle.fill' and sound['category'] == 'neutral'
            and integer(sound['tick'], at, at) and integer(sound['count'], 1, 1)
            and sound['villager'] == villager and sound['site'] == site
            and type(sound['distance_sq']) in (float, int) and 0 <= sound['distance_sq'] < WORK_RADIUS_SQ
            and type(sound['volume']) in (float, int) and sound['volume'] == 1
            and type(sound['pitch']) in (float, int) and 0.8 <= sound['pitch'] <= 1.2, 'Wrong scheduled work sound')


def _identity(witness, arm, phase, run_id):
    require(witness['schema'] == PROBE_SCHEMA and witness['phase'] == phase and witness['arm'] == arm and witness['run_id'] == run_id
            and witness['forge'] == FORGE and witness['ffd'] == FFD_VERSION and witness['java'] == JAVA
            and type(witness['jvm_start_ms']) is int and witness['jvm_start_ms'] > 0, 'Wrong probe identity/runtime/phase')


def verify_writer(w, arm, run_id):
    _identity(w, arm, 'write', run_id)
    require(w['status'] == 'PASS' and w['vanilla_stop_observed'] is True and w['closed_ui'] is True, 'Writer did not close and stop normally')
    villager, site, pos, row = w['villager'], w['site'], w['entity_pos'], w['wax_row']
    require(type(villager) is str and UUID(villager).int != 0 and str(UUID(villager)) == villager
            and position(site) and position(pos) and integer(row, 0, 1) and integer(w['window'], 1, 127), 'Invalid writer fixture identity')
    unused, warm, saved = (w[key] for key in ('unused', 'warm', 'saved'))
    for state, xp in ((unused, 0), (warm, 0), (saved, 9)):
        _state(state, villager, xp)
        require(state['binding'] == unused['binding'], 'Changed native workstation binding')
    check, saved_tick, close_tick = w['warm_tick'], w['save_tick'], w['closed_tick']
    require(tick(check) and check >= COOLDOWN and tick(close_tick) and tick(saved_tick)
            and check < close_tick <= saved_tick and saved_tick + EARLY_WINDOW < check + COOLDOWN,
            'The save does not preserve an early window before the retained boundary')
    require(unused['last_worked'] == 0 and warm['last_worked'] == saved['last_worked'] == check
            and nbt_int(warm[MODERN][CHECK], 'L') == nbt_int(saved[MODERN][CHECK], 'L') == check,
            'Missing recent pre-sale native work check')
    _sound(w['warm_sound'], villager, site, check)
    for state in (unused, warm, saved):
        require(optional_number(state[MODERN], 'lastRestock', 'L') == optional_number(state[MODERN], 'restocksToday') == 0,
                'Writer consumed the native restock budget')
    require(unused['offers'] == warm['offers'], 'Pre-sale work changed an unused offer')
    require(all(nbt_int(offer[OFFER]['demand']) == 0 and integer(nbt_int(offer['maxUses']), 1, 2147483647)
                for offer in warm['offers']), 'Expected two novice offers with original demand and max uses')
    require(all(nbt_int(offer['uses']) == 0 for offer in warm['offers']), 'Expected two unused offers before the GUI')
    wax = warm['offers'][row]
    cost = nbt_int(wax['buy']['Count'], 'b')
    goods = nbt_int(wax['sell']['Count'], 'b')
    require(wax['sell']['id'] == WAX and warm['offers'][1 - row]['sell']['id'] == JAR and wax['buy']['id'] == ROSE
            and 'buyB' not in wax and 1 <= cost <= 2 and 1 <= goods <= 4
            and nbt_int(wax['maxUses']) == 12 and nbt_int(wax[OFFER]['experience']) == 3
            and nbt_int(wax[OFFER]['demand']) == 0, 'Unexpected original wax quote')
    expected = deepcopy(warm['offers'])
    expected[row]['uses'] = '3'
    require(saved['offers'] == expected, 'GUI changed the offer list beyond wax uses 0 -> 3')
    require(type(w['sales']) is list and len(w['sales']) == 3 and integer(w['gui_rank_at_nine_xp'], 1, 1), 'Missing three GUI clicks or client rank')
    previous, balance = check, 32
    for i, sale in enumerate(w['sales'], 1):
        at = sale['tick']
        require(tick(at) and previous < at < close_tick and integer(sale['payment'], cost, cost)
                and integer(sale['balance_before'], balance, balance) and integer(sale['balance_after'], balance - cost, balance - cost)
                and integer(sale['wax_received'], goods, goods) and integer(sale['trade_stat_delta'], i, i)
                and integer(sale['xp'], 3 * i, 3 * i) and integer(sale['uses'], i, i), 'Wrong native result-click accounting')
        previous, balance = at, balance - cost
    require(integer(w['closed_balance'], balance, balance), 'Unreturned merchant payment')
    anvil = w['anvil']
    require(anvil['state'] == saved and anvil['ticket_owner'] == villager and anvil['ticket_site'] == site
            and integer(anvil['tick'], saved_tick, saved_tick) and integer(anvil['day_time'], 1000, 1000)
            and integer(anvil['seed'], SEED, SEED) and anvil['region'] == f'region/r.{pos[0] >> 9}.{pos[2] >> 9}.mca',
            'Anvil did not preserve the saved offers, ticket, seed or time')


def verify_reader(r, w, arm, run_id):
    _identity(r, arm, 'read', run_id)
    require(r['jvm_start_ms'] > w['jvm_start_ms'], 'Reader must be a later cold JVM')
    require(r['status'] in ('PASS', 'INCONCLUSIVE'), 'No cold-reader observation')
    saved, check, startup = w['saved'], w['warm_tick'], w['save_tick']
    boundary = check + COOLDOWN
    villager, site = w['villager'], w['site']
    require(r['anvil'] == w['anvil'] and integer(r['entity_ticks_on_reopen'], 0, 0)
            and integer(r['enter_work_tick'], startup, startup), 'Wrong raw checkpoint, world time or cold join')
    reopened = deepcopy(saved)
    if arm == 'B':
        del reopened[MODERN][CHECK]
    _state(r['reopened'], villager, 9)
    require(r['reopened'] == reopened, 'Cold join changed more than the expected lastWorkCheck')

    rows = r['ticks']
    require(type(rows) is list and 1 <= len(rows) <= (EARLY_WINDOW if arm == 'B' else 2 * COOLDOWN), 'Wrong work window length')
    hit = r['status'] == 'PASS'
    eligible_pre_boundary = 0
    for i, row in enumerate(rows, 1):
        now = startup + i
        require(tick(now) and integer(row['tick'], now, now) and integer(row['day_time'], 4000, 4000)
                and type(row['eligible']) is bool, 'Missing contiguous native tick in the fixed daytime window')
        if now < boundary and row['eligible']:
            eligible_pre_boundary += 1
        if arm == 'B':
            require(now < boundary and row['eligible'] is True, 'B did not observe the first contiguous eligible ticks before A’s boundary')
        else:
            require(now < boundary + COOLDOWN, 'A exceeded the late positive-control window')
            if i <= EARLY_WINDOW:
                require(row['eligible'] is True, 'A did not observe the first contiguous eligible ticks before the retained boundary')
        terminal_work = hit and i == len(rows)
        expected = (0, now, now, 1) if terminal_work else (3, check, check if arm == 'A' else 0, 0)
        require(all(integer(row[key], value, value)
                    for key, value in zip(('uses', 'last_worked', 'last_work_check', 'sounds'), expected)),
                f'Unexpected work, sound or offer uses on tick {now}')
    if not hit:
        require(arm == 'B' and len(rows) == EARLY_WINDOW and 'restocked' not in r and 'work_sound' not in r,
                'Only a complete early B window with no work is inconclusive')
        return None

    at = startup + len(rows)
    require(rows[-1]['eligible'] is True and (arm == 'B' or (at >= boundary and eligible_pre_boundary >= EARLY_WINDOW)),
            'Work lacks eligibility, A restocked early, or A had too few pre-boundary eligible observations')
    _sound(r['work_sound'], villager, site, at)
    _state(r['restocked'], villager, 9)
    expected = deepcopy(reopened)
    expected['last_worked'] = at
    expected[MODERN].update({CHECK: f'{at}L', 'lastRestock': f'{at}L', 'restocksToday': '1', 'lastCheckDay': '0L'})
    for offer in expected['offers']:
        # FFD updates demand on BOTH quotes even when the other quote was never used.
        uses = nbt_int(offer['uses'])
        maximum = nbt_int(offer['maxUses'])
        demand = nbt_int(offer[OFFER]['demand'])
        require(0 <= uses < maximum and maximum <= 2147483647 and -2147483648 <= demand <= 2147483647,
                'Invalid native offer counters')
        offer[OFFER]['demand'] = str(max(-2147483648, min(2147483647, demand + 2 * uses - maximum)))
        offer['uses'] = '0'
    require(r['restocked'] == expected, 'Native restock changed the wrong offers, demand, XP/rank, binding or restock budget')
    return at


def _hash(value):
    return type(value) is str and HEX.fullmatch(value) is not None


def confirmed_child(returncode, text):
    """A helper return alone is not evidence that the actual Win32 JVM stopped."""
    lines = (text or '').splitlines()
    pids = [m[1] for line in lines if (m := re.fullmatch(r'Private child PID: ([1-9][0-9]{0,9})', line))]
    exits = [m[1] for line in lines if (m := re.fullmatch(r'Private child exit: ([0-9]+)', line))]
    if len(pids) == len(exits) == 1 and 0 < int(pids[0]) <= 4294967295 and returncode not in (None, 259) and str(returncode) == exits[0]:
        return int(pids[0]), returncode
    return None, None


def verify_receipt(receipt):
    arm, run_id = receipt['arm'], receipt['run_id']
    require(receipt['schema'] == RECEIPT_SCHEMA and arm in ('A', 'B') and type(run_id) is str and RUN_ID.fullmatch(run_id)
            and receipt['status'] in ('PASS', 'INCONCLUSIVE'), 'Wrong receipt identity or incomplete run')
    require(receipt['ffd_version'] == FFD_VERSION and integer(receipt['ffd_file'], FFD_FILE, FFD_FILE)
            and receipt['forge'] == FORGE and receipt['java'] == JAVA, 'Unexpected runtime pins')
    inputs = receipt['input_sha256']
    require(inputs.keys() == INPUTS and all(map(_hash, inputs.values())) and inputs['installer'] == INSTALLER_SHA
            and inputs['ffd'] == FFD_SHA, 'Wrong or missing launch input hashes')
    runtime = receipt['runtime']
    path = PureWindowsPath(runtime['path'])
    require(path.is_absolute() and path.name == SLOT and runtime['policy'] == 'discard_after_receipt',
            'Not the observed managed single slot with confirmed exits')
    require(receipt['config_sha256'] == CONFIG_SHA, 'Not the pinned profession config bytes')
    require(receipt['phases'].keys() == {'write', 'read'}, 'Missing or extra phase')
    phases = receipt['phases']
    saved_files, reopened_files = receipt['written_checkpoint_sha256'], receipt['pre_read_checkpoint_sha256']
    w, r = (phases[p]['witness'] for p in ('write', 'read'))
    for phase in ('write', 'read'):
        host = phases[phase]
        require(host['launch_attempted'] is True and host['child_exit_confirmed'] is True and integer(host['jvm_exit'], 0, 0)
                and integer(host['child_pid'], 1, 4294967295) and host['no_eula_or_server_properties'] is True
                and host['no_crash_reports'] is True and host['config_sha256'] == CONFIG_SHA,
                'Missing normal JVM exit, unchanged configuration, or integrated-only isolation: ' + phase)
        require(confirmed_child(host['launcher_exit'], host['desktop_tail']) == (host['child_pid'], 0),
                'Launcher transcript does not confirm the actual JVM exit: ' + phase)
        start, end, jvm = host['started_ms'], host['exited_ms'], host['witness']['jvm_start_ms']
        require(type(start) is type(end) is type(jvm) is int and 0 < start <= jvm <= end,
                'Invalid host/JVM chronology: ' + phase)
        require(host['staged_sha256'] == {key: inputs[key] for key in ('port', 'ffd', 'probe')}, 'Staged mods do not match launch inputs')
    require(phases['write']['exited_ms'] <= phases['read']['started_ms'], 'Writer and cold reader overlapped')
    verify_writer(w, arm, run_id)
    require(saved_files.keys() == {*CHECKPOINT, w['anvil']['region']} and all(map(_hash, saved_files.values()))
            and saved_files == reopened_files, 'Reader did not receive the exact writer checkpoint files')
    at = verify_reader(r, w, arm, run_id)
    require(receipt['status'] == r['status'], 'Receipt status does not match the read phase')
    return {'arm': arm, 'status': r['status'], 'boundary': w['warm_tick'] + COOLDOWN, 'restock_tick': at}


def verify_pair(a, b):
    left, right = verify_receipt(a), verify_receipt(b)
    require(left['arm'] == 'A' and right['arm'] == 'B' and a['run_id'] != b['run_id'], 'Expected separate receipts in A, B order')
    for key in INPUTS - {'port'}:
        require(a['input_sha256'][key] == b['input_sha256'][key], 'Arm mismatch for fixed input: ' + key)
    require(a['input_sha256']['port'] != b['input_sha256']['port'] and a['runtime']['path'] == b['runtime']['path'],
            'Need two production inputs in the same runtime slot')
    a_write, a_read = (a['phases'][phase] for phase in ('write', 'read'))
    b_write, b_read = (b['phases'][phase] for phase in ('write', 'read'))
    require(a_read['exited_ms'] <= b_write['started_ms'] or b_read['exited_ms'] <= a_write['started_ms'], 'Arms overlapped')
    require(a_write['witness']['villager'] != b_write['witness']['villager'], 'Arms did not have fresh, independent writer entities')
    return left, right


def assess_pair(a, b, a_jar=None, b_jar=None):
    left, right = verify_pair(a, b)
    result = {'arms': [left, right], 'acceptance': False}
    if a_jar is None and b_jar is None:
        result.update(status='DIAGNOSTIC', reason='No paired production JARs; isolation unverified')
    else:
        try:
            require(a_jar is not None and b_jar is not None, 'Supply both production JARs')
            require(sha(a_jar) == a['input_sha256']['port'] and sha(b_jar) == b['input_sha256']['port'],
                    'Production JAR hashes do not match the receipts')
            result['changed_class_entries'] = hook_delta(a_jar, b_jar)
        except (OSError, ValueError, BadZipFile) as ex:
            result.update(status='DIAGNOSTIC', reason=str(ex))
        else:
            result.update(status='INCONCLUSIVE' if right['status'] == 'INCONCLUSIVE' else 'AB_RUNTIME_CRITERIA_MET',
                          reason='JAR member isolation checked; review same-base hook-only build provenance before acceptance')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    cli = parser.add_subparsers(dest='command', required=True)
    one = cli.add_parser('receipt', help='Replay an arm receipt without starting Minecraft')
    one.add_argument('receipt', type=Path)
    pair = cli.add_parser('pair', help='Compare independently archived A/B receipts')
    pair.add_argument('a_receipt', type=Path)
    pair.add_argument('b_receipt', type=Path)
    pair.add_argument('--a-port-jar', type=Path)
    pair.add_argument('--b-port-jar', type=Path)
    args = parser.parse_args()
    try:
        result = (verify_receipt(load(args.receipt)) if args.command == 'receipt' else
                  assess_pair(load(args.a_receipt), load(args.b_receipt), args.a_port_jar, args.b_port_jar))
    except (OSError, ValueError, KeyError, TypeError, AttributeError, OverflowError, BadZipFile) as ex:
        parser.exit(1, f'{type(ex).__name__}: {ex}\n')
    print(json.dumps(result, indent=2))
    return 0 if result['status'] in ('PASS', 'AB_RUNTIME_CRITERIA_MET') else 2


if __name__ == '__main__':
    raise SystemExit(main())
