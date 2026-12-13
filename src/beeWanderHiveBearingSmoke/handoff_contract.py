"""Cold-check a controlled WANDER handoff, not an open-world observation."""
import json
import math
import re

from contract import DEFAULT_AI, NATIVE_FFD, point, require

PREFIX = 'WANDER_HANDOFF '
HOME = (0, 0, -6)
ENTRANCE = (0, 0, -7)
BAIT = (5, 0, 0)
SAME_PATH = ('length', 'end')


def frame(row, key, *, owner, same, hive, active=True):
    f = row[key]
    require(f['owner'] == owner and f['same_wander'] is same, f'{key}: wrong MOVE owner or path identity')
    address = None if f['hive'] is None else point(f['hive'])
    require(address == hive, f'{key}: wrong hive address')
    age, index, length = f['age'], f['index'], f['length']
    require(all(type(n) is int for n in (age, index, length)) and 3 <= age <= 101 and length > 0
            and (0 <= index < length if active else index == length), f'{key}: not the expected path phase')
    point(f['end'])
    if active:
        point(f['node'])
    else:
        require(f['node'] is None, 'Finished wander must have no current node')
    pos = f['pos']
    require(isinstance(pos, list) and len(pos) == 3 and all(type(n) in (int, float) and math.isfinite(n) for n in pos),
            f'{key}: missing measured flight position')
    return f


def trajectories(rows):
    require([r['case'] for r in rows] == ['return', 'tempt'], 'Need one return case and one alternate-goal case in order')
    returning, tempting = rows
    for row in rows:
        ret = row is returning
        start = frame(row, 'opening', owner='wander', same=True, hive=None)
        after = frame(row, 'handoff', owner=row['case'], same=ret, hive=HOME if ret else None)
        require(start['age'] == 3 and after['age'] == 4 and start['pos'] == after['pos']
                and 0 < start['index'] < start['length'] - 1, 'Not a same-position handoff from an active intermediate node')
        if ret:
            require(all(start[k] == after[k] for k in (*SAME_PATH, 'index', 'node')) and point(start['end'])[2] > 0,
                    'Return changed the active route/current node, or WANDER was not aimed away from the hive')
        else:
            require(point(after['end']) == BAIT and after['end'] != start['end'], 'Tempt did not install a distinct live route to bait')
    start = returning['opening']
    require(start == tempting['opening'], 'Control did not start from the same unassigned flight')
    advanced = frame(returning, 'progressed', owner='return', same=True, hive=HOME)
    finished = frame(returning, 'finished', owner='return', same=True, hive=HOME, active=False)
    home = frame(returning, 'home_route', owner='return', same=False, hive=HOME)
    require(4 <= advanced['age'] < finished['age'] < home['age']
            and home['age'] == (finished['age'] // 2 + 1) * 2, 'Return did not wait until the first eligible step after completion')
    require(all(start[k] == advanced[k] == finished[k] for k in SAME_PATH)
            and advanced['index'] > start['index'] and advanced['node'] != start['node']
            and finished['pos'][2] > start['pos'][2], 'No follower-driven progress along the retained old flight')
    require(home['pos'] == finished['pos'] and point(home['end']) == ENTRANCE, 'No separate live route to the native nest entrance')
    return rows


def release_receipt(receipt, *, port_sha, probe_sha, ffd_sha):
    require(receipt.get('schema') == 1 and receipt.get('phase') == 'default' and receipt.get('passed') is True
            and receipt.get('not_stock_run') is not True, 'Not a passing stock default launcher receipt')
    require(receipt['artifacts'] == dict(port=port_sha, probe=probe_sha, ffd=ffd_sha), 'Wrong runtime artifact fingerprints')
    require((receipt['ffd_version'], receipt['ffd_curse_file']) == ('1.7.1', 9983436), 'Wrong FFD runtime; use official 9983436')
    require(receipt['launch_attempted'] is True and receipt['child_exit_confirmed'] is True
            and type(receipt['jvm_exit']) is int and receipt['jvm_exit'] == 0, 'Unconfirmed or failing JVM exit')
    desktop = receipt['desktop_tail'].splitlines()
    require(sum(bool(re.fullmatch(r'Private child PID: [1-9][0-9]*', line)) for line in desktop) == 1
            and [line for line in desktop if line.startswith('Private child exit: ')] == ['Private child exit: 0'],
            'Missing private slot PID or clean exit')
    require(receipt['result'] == 'PASS RB112 MANUAL MODE DEFAULT' and receipt['no_eula_or_server_properties'] is True
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Not a successful discardable integrated-world result')
    checks = receipt['checks']
    require(checks.count(NATIVE_FFD) == checks.count(DEFAULT_AI) == 1, 'Missing real FML or default-config landmark')
    lane = [line.removeprefix(PREFIX) for line in checks if line.startswith(PREFIX)]
    require(len(lane) == 4 and lane[0].startswith('HEADER ') and lane[-1] == 'COMPLETE'
            and all(x.startswith('ROW ') for x in lane[1:3]), 'Missing controlled WANDER_HANDOFF transcript')
    header = json.loads(lane[0].removeprefix('HEADER '))
    base = point(header['base'])
    require(header == dict(fixture='flat_pad_split_living_step', dimension=0, base=list(base),
                           species='resourcefulbees:coal_bee', seed=0, entity_id=100000)
            and base[0] % 16 == base[2] % 16 == 8 and base[1] == 66, 'Wrong controlled pad or registered bee')
    return trajectories([json.loads(line.removeprefix('ROW ')) for line in lane[1:3]])
