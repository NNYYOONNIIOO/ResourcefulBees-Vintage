"""Compare the stock 26.3 path search with a completed Forge maze observation."""

import argparse
import json
from pathlib import Path

from flight_navigation_inputs import run_navigation_reference
from flight_reference_runtime import require, sha
ROUTES = {'rb_wall': True, 'rb_open': False}
GOAL = (7, 1, 0)
CONTROL = {
    'stone_below': ('WALKABLE', 'WALKABLE'),
    'water_below': ('OPEN', 'OPEN'),
    'fire_below': ('FIRE', 'FIRE'),
    'lava_below': ('FIRE', 'FIRE'),
    'fence_below': ('FENCE', 'FENCE'),
    'bee_on_fence_below': ('OPEN', 'OPEN'),
}


def read_forge(path):
    report = json.loads(path.read_text(encoding='utf-8'))
    phase = report['phases']['write']
    data = phase['result']
    require(report['flight_navigation'] and data['flightNavigation'] and phase['jvm_exit'] == 0
            and phase['child_exit_confirmed'] and data['integratedServerStopped'], 'Expected a completed Forge maze run')
    trials = data['flightNavigationResults']
    for name, wall in ROUTES.items():
        row = trials[name]
        require(row['species'] == 'resourcefulbees:diamond_bee' and row['hasWall'] is wall
                and (row['width'], row['height']) == (0.7, 0.6) and row['finishedTick'] == 160
                and coords(row['path'][0]) == (0, 1, 0) and coords(row['path'][-1]) == GOAL,
                f'Invalid Forge inputs for {name}')
    return report, trials


def coords(node):
    return tuple(node[key] for key in ('x', 'y', 'z'))


def path_nodes(encoded):
    for node in encoded.split(';'):
        x, y, z, cell, malus, cost = node.split(',')
        yield {'x': int(x), 'y': int(y), 'z': int(z), 'type': cell, 'node_malus': float(malus), 'g': float(cost)}


def read_reference(lines):
    routes, cells = {}, {}
    for row in lines:
        kind, name, a, b, *tail = row.split('\t')
        if kind == 'route':
            require(name not in routes and a == 'true' and float(b) == 48.0, f'Bad reference route: {row}')
            nodes = list(path_nodes(tail[0]))
            require(coords(nodes[0]) == (0, 1, 0) and coords(nodes[-1]) == GOAL, 'Reference did not reach exact goal')
            routes[name] = nodes
        elif kind == 'cell':
            require(name not in cells, f'Duplicate classification: {name}')
            cells[name] = {'donor': a, 'vanilla_flyer': b, 'donor_malus': float(tail[0]), 'vanilla_malus': float(tail[1])}
        else:
            raise ValueError(f'Unknown reference row: {row}')
    require(set(routes) == set(ROUTES) and len(cells) == 13, 'Missing reference rows')
    for name, expected in CONTROL.items():
        require((cells[name]['donor'], cells[name]['vanilla_flyer']) == expected, f'Unexpected control: {name}')
    return routes, cells


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('forge', 'donor-root', 'annotations', 'java', 'bundle', 'scratch', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    forge, trips = read_forge(args.forge)
    lines, reference = run_navigation_reference('FlightPlannerReference.java', args.donor_root, args.annotations,
                                                args.java, args.bundle, args.scratch)
    modern, cells = read_reference(lines)
    comparisons = {}
    for name in ROUTES:
        a = trips[name]['path']
        b = modern[name]
        first = next((index for index in range(max(len(a), len(b)))
                      if index >= min(len(a), len(b)) or coords(a[index]) != coords(b[index])), None)
        comparisons[name] = {'first_different_node': first, 'forge': a, 'donor_26_3': b,
                             'forge_arrival_tick': trips[name]['reachedAt'], 'forge_wall_hits': trips[name]['horizontalHits']}
    report = {
        'schema': 1, 'scope': 'Exact-goal path search and ordinary node classification, not travel or a ticking 26.3 world',
        'forge': {'version': forge['forge'], 'ffd_version': forge['ffd_version'], 'port_commit': forge['port_commit'],
                  'jar_sha256': forge['artifact_sha256']['resourcefulbees-port.jar'], 'receipt_sha256': sha(args.forge)},
        'reference_26_3': reference,
        'paths': comparisons, 'classification': cells,
    }
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, ensure_ascii=False)
        out.write('\n')
    print('; '.join(f'{name}: first differing node {row["first_different_node"]}' for name, row in comparisons.items()))
    print(f'Recorded {len(cells)} cell classifications and {len(comparisons)} route comparisons: {args.report}')


if __name__ == '__main__':
    main()
