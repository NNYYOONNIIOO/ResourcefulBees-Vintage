"""R59 cap-only lane pair. The R25 matrix and verifier are intentionally separate."""
from contract import equal, integral, require, validate_lanes

NATIVE_CAP_SCOPE = 'controlled_live_forge_ffd_native_creature_cap'
NATIVE_CAP_MATRIX = (
    dict(id='mixed-nine-native-two-rb', cows=8, rb=2),
    dict(id='eleven-native-no-rb', cows=10, rb=0),
)


def validate_native_cap_witness(report, run_id):
    equal(report.get('mode') if isinstance(report, dict) else None, 'native-cap', 'Witness mode')
    validate_lanes(report, run_id, NATIVE_CAP_MATRIX, _validate_lane)


def _validate_lane(spec, row, _index):
    equal(row['dimension'], 0, 'Dimension')
    equal(row['player_chunk'], [4, 8], 'One synthetic non-spectator center')
    equal(row['resident_chunk'], [8, 9], 'One loaded unwatched pen')
    expected_roster = {'minecraft:cow': spec['cows'], 'farmers_future_delight:bee': 1,
                       'resourcefulbees:coal_bee': spec['rb']}
    roster = row['residents']
    equal(sorted(roster), sorted(expected_roster), 'Exact registered resident kinds')
    ids = []
    for species, population in expected_roster.items():
        group = roster[species]
        require(isinstance(group, list), 'Captured resident IDs must be a list')
        equal(len(group), population, f'Actual counts for {species}')
        ids.extend(integral(id_, 1, (1 << 31) - 1, 'Resident ID') for id_ in group)
    equal(len(set(ids)), len(ids), 'Unique resident IDs')
    native, rb = spec['cows'] + 1, spec['rb']
    counts = dict(creature=native, creature_all=native + rb, bee=rb, bee_all=rb)
    equal(row['before'], counts, 'Actual initial spawn and unfiltered populations')
    equal(row['gates'], {
        'creature': dict(before=native, limit=10, scan_count=289, eligible=0, iterator_reached=native <= 10),
        # The RB production hook translates modern <20 into the real Forge <=19 operand.
        'bee': dict(before=rb, limit=19, scan_count=289, eligible=0, iterator_reached=True),
    }, 'Live Forge operands and observed fall-through')
    equal(row['after'], counts, 'Actual final spawn and unfiltered populations')
    equal(row['roster_unchanged'], True, 'No resident was added or replaced')
    equal(row['spawner_return_not_births'], 0, 'Cap-only call must not enter a pack')
