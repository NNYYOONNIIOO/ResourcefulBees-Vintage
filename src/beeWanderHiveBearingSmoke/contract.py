"""Six directed selection observations, not a spawn, scheduler or path-following witness."""
import json
from math import floor
import re

PREFIX = 'WANDER_FEET_R62 '
FIXTURE = 'flat_stone_air_native_ffd_nests'
NATIVE_FFD = 'Forge loaded FFD 1.7.1 from pinned file 9983436'
DEFAULT_AI = 'unseeded Forge config loaded false'
SCENES = {
    'near-y25': (0.25, (21, -6, 0)),
    'exact-y25': (0.25, (18, 12, 4)),
    'near-y75': (0.75, (21, -6, 0)),
    'exact-y75': (0.75, (18, 12, 4)),
    'near-next-y25': (1.25, (21, -6, 0)),
    'exact-next-y25': (1.25, (18, 12, 4)),
}
# Block requests relative to the common arena base. Frozen from paired observations;
# use exact blocks, not a dot-product proxy or the reported bearing.
GREEN = ((2, 0, 4), (4, 0, -2), (2, 0, 4), (4, 0, -2), (4, 1, -3), (2, 1, 4))
RED = (*GREEN[:2], (4, 0, -3), (2, 0, 4), *GREEN[4:])
NEXT_RANDOM = 2106563691


def require(ok, detail):
    if not ok:
        raise ValueError(detail)


def point(p):
    require(isinstance(p, list) and len(p) == 3 and all(type(x) is int for x in p), f'Not a block coordinate: {p!r}')
    return tuple(p)


def length_sq(a, b):
    return sum((x - y) ** 2 for x, y in zip(a, b))


def geometry(rows):
    require([r['id'] for r in rows] == list(SCENES), 'Missing, extra, duplicate or reordered threshold observations')
    for r in rows:
        name = r['id']
        dy, hive = SCENES[name]
        xyz = r['xyz']
        require(isinstance(xyz, list) and xyz == [0.5, dy, 0.5], f'{name}: wrong measured position')
        require(point(r['hive']) == hive, f'{name}: wrong measured hive')
        feet, legacy = tuple(map(floor, xyz)), (floor(xyz[0]), floor(xyz[1] + 0.5), floor(xyz[2]))
        require((point(r['feet']), point(r['legacy'])) == (feet, legacy), f'{name}: wrong feet or legacy position')
        for key, at in (('feet_d2', feet), ('legacy_d2', legacy)):
            require(type(r[key]) is int and r[key] == length_sq(at, hive), f'{name}: wrong {key}')
        require(type(r['floor_dy']) is int and r['floor_dy'] == feet[1] - 1, f'{name}: wrong support plane')
        point(r['request'])
        rng = r['next_random']
        require(type(rng) is int and 0 <= rng < 2147483647, f'{name}: invalid RNG observation')


def targets(rows, expected):
    geometry(rows)
    for row, target in zip(rows, expected):
        require(point(row['request']) == target, f"{row['id']}: expected {target}, got {row['request']}")
        require(row['next_random'] == NEXT_RANDOM, f"{row['id']}: next RNG observation changed")


def mapped_rows(transcript, phase):
    require(phase in ('red', 'green'), 'Unknown mapped comparison phase')
    rows = [json.loads(x.removeprefix('MAPPED_ONLY ')) for x in transcript.splitlines() if x.startswith('MAPPED_ONLY ')]
    targets(rows, RED if phase == 'red' else GREEN)
    return rows


def release_receipt(receipt, *, port_sha, probe_sha, ffd_sha):
    require(receipt.get('not_stock_run') is not True, 'Mapped-only evidence is not a stock runtime receipt')
    require(receipt.get('schema') == 1 and receipt.get('phase') == 'default' and receipt.get('passed') is True,
            'Not a passing default stock launcher receipt')
    require(receipt['artifacts'] == dict(port=port_sha, probe=probe_sha, ffd=ffd_sha), 'Wrong pinned runtime artifacts')
    require((receipt['ffd_version'], receipt['ffd_curse_file']) == ('1.7.1', 9983436), 'Not official FFD 9983436')
    require(receipt['launch_attempted'] is True and receipt['child_exit_confirmed'] is True
            and type(receipt['jvm_exit']) is int and receipt['jvm_exit'] == 0, 'Unconfirmed or failing JVM exit')
    lines = receipt['desktop_tail'].splitlines()
    require(sum(bool(re.fullmatch(r'Private child PID: [1-9][0-9]*', line)) for line in lines) == 1
            and lines.count('Private child exit: 0') == 1, 'Missing matching private process PID/exit')
    require(receipt['result'] == 'PASS RB112 MANUAL MODE DEFAULT' and receipt['no_eula_or_server_properties'] is True
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Wrong managed runtime result')
    checks = receipt['checks']
    require(checks.count(NATIVE_FFD) == checks.count(DEFAULT_AI) == 1, 'Missing real FML and default-config landmarks')
    lane = [x.removeprefix(PREFIX) for x in checks if x.startswith(PREFIX)]
    require(len(lane) == len(SCENES) + 2 and lane[0].startswith('HEADER ') and lane[-1] == 'COMPLETE'
            and all(x.startswith('ROW ') for x in lane[1:-1]), 'Missing or invalid stock feet-block transcript')
    header = json.loads(lane[0].removeprefix('HEADER '))
    base = point(header['base'])
    require(header == dict(dimension=0, fixture=FIXTURE, pad_radius=16, initial_floor_dy=-1, base=list(base))
            and base[0] % 16 == base[2] % 16 == 8 and base[1] == 66, 'Wrong controlled fixture geometry')
    rows = [json.loads(row.removeprefix('ROW ')) for row in lane[1:-1]]
    targets(rows, GREEN)
    return rows
