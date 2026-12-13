"""Validate the native wet/dry phases of six honey contact scenes."""

import argparse
from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
import struct


RESULT = 'honey-contact-result.txt'
PASS = 'PASS HONEY ITEM CONTACT: 6 cases, 12 ticks, 24 native samples'
REBUILD_READY = '92eb218355b0561d4f566e79c7df6f7cdbfc9786bde598516b5a2179a597731c'
TOP = struct.unpack('<f', struct.pack('<f', 8 / 9))[0]
# GameTest can spawn at ±14,999,992. Allow rounding of world X + item offset
# and its AABB edge, plus the transcript's 12-decimal serialization.
START_ROUNDING = 2 * math.ulp(15_000_000.0) + .5e-12
START = {
    'honey_enter': (.625, TOP + .002),
    'honey_exit': (.625, TOP - .02),
    'stone_enter': (.0005, .02),
    'stone_exit': (.0104, .02),
    'water_deep': (.625, .5),
    'stone_dry': (.0005, .02),
}
# Three phases: before tick 1, after tick 1 (also before tick 2), after tick 2.
PARITY = {
    'honey_enter': (False, True, True),
    'honey_exit': (True, False, False),
    'stone_enter': (False, True, True),
    'stone_exit': (True, False, False),
    'water_deep': (True, True, True),
    'stone_dry': (False, False, False),
}
LEGACY = {**PARITY, 'honey_enter': (True, True, True), 'honey_exit': (True, True, True),
          'stone_enter': (True, True, True), 'stone_exit': (True, True, False)}


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


@dataclass(frozen=True)
class Sample:
    reach: float  # item AABB maxX relative to the west side of the source cell
    y: float      # item AABB minY relative to the bottom of the source cell
    ground: bool
    wet: bool


def sample(fields):
    reach, y, ground, wet = fields
    x, y = float(reach), float(y)
    require(math.isfinite(x) and math.isfinite(y) and {ground, wet} <= {'true', 'false'}, 'Invalid native sample')
    return Sample(x, y, ground == 'true', wet == 'true')


def validate_rows(rows, mode):
    require(mode in {'legacy', 'parity'} and len(rows) == 12, 'Expected two ticks for each of six scenes')
    pairs = {}
    for index, (name, (reach, y)) in enumerate(START.items()):
        frames = []
        for tick in (1, 2):
            fields = rows[2 * index + tick - 1].split('\t')
            require(len(fields) == 11 and fields[:3] == [f'contact={name}', str(tick), '2'],
                    f'{name} tick {tick}: expected two ordered native samples')
            frames.extend((sample(fields[3:7]), sample(fields[7:11])))
        start, first, second_start, end = frames
        require(not start.ground and abs(start.reach - reach) <= START_ROUNDING and abs(start.y - y) <= START_ROUNDING,
                f'{name}: wrong starting pose {start}, expected reach={reach}, y={y}, ground=false')
        require(first == second_start, f'{name}: tick 2 did not continue the same contact and pose')
        if name.startswith('stone_'):
            require(first.ground and first.y == 0, f'{name}: first step did not land on stone')
        else:
            require(all(not point.ground and 0 < point.y < 1 and point.reach == reach for point in frames),
                    f'{name}: unexpected motion outside the isolated source column')
        if name == 'honey_enter':
            require(0 < end.y < first.y < TOP - .001, f'{name}: iron did not descend through the surface')
        elif name == 'honey_exit':
            require(first.y > TOP and end.y > TOP, f'{name}: iron did not leave the surface')
        elif name in {'stone_enter', 'stone_dry'}:
            require(.001 < first.reach < end.reach < .125, f'{name}: iron did not move over the edge')
        elif name == 'stone_exit':
            require(0 < first.reach < .001 and end.reach < 0, f'{name}: missing edge sliver before clearing the cell')
        actual = (start.wet, first.wet, end.wet)
        wanted = (LEGACY if mode == 'legacy' else PARITY)[name]
        require(actual == wanted, f'{name}: wet phases {actual}, expected {wanted} ({mode})')
        pairs[name] = frames
    return pairs


def validate_matrix(matrix, mode):
    require(matrix['sentinel'] == PASS, 'Missing contact sentinel')
    rows = matrix['rows']
    payload = ('\n'.join([*rows, PASS]) + '\n').encode('utf-8')
    require(hashlib.sha256(payload).hexdigest() == matrix['sha256'], 'Contact transcript digest mismatch')
    return validate_rows(rows, mode)


def receipt(path, mode, reference=False):
    data = json.loads(path.read_bytes())
    require(data['status'] == 'PASS' and data['jvm_exit'] == 0 and data['child_exit_confirmed'] is True
            and data['eula_or_server_properties_found'] is False, f'{path}: expected a completed isolated JVM')
    if reference:
        require(data['baseline'] == 'source-rebuild-26.3' and data['sha256']['ready'] == REBUILD_READY,
                f'{path}: unknown 26.3 inputs')
    else:
        require(data['settings']['rb.item.contact'] == mode, f'{path}: wrong Forge expectation')
    validate_matrix(data['matrices']['contact'], mode)
    return data['sha256']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', required=True, type=Path)
    parser.add_argument('--forge-before', required=True, type=Path)
    parser.add_argument('--forge-after', required=True, type=Path)
    args = parser.parse_args()
    try:
        reference = receipt(args.reference, 'parity', reference=True)
        before, after = receipt(args.forge_before, 'legacy'), receipt(args.forge_after, 'parity')
        for key in ('forge', 'minecraft_server', 'ffd_1.7.1_9983436', 'srg_probe'):
            require(before[key] == after[key], f'Forge A/B input changed: {key}')
        require(before['release'] != after['release'], 'Forge A/B used the same release')
    except (OSError, KeyError, ValueError) as error:
        parser.exit(1, f'{error}\n')
    print(f'PASS contact stages: 26.3 patched {reference["patched"]}; Forge {before["release"]} -> {after["release"]}')


if __name__ == '__main__':
    main()
