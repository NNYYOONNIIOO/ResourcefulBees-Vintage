"""Opt-in contract for the production hooks exercised inside Forge 2859 and FFD 9983436."""
from contract import (TWO_ROOMS, equal, lane, require, validate_counts, validate_lane_inputs,
                      validate_lanes, validate_packs, validate_room)

PRODUCTION_SCOPE = 'controlled_live_forge_ffd_production_loose_bee_budget'
ADJACENT_PLAYERS = [[4, 8], [5, 8]]
SEPARATED_PLAYERS = [[4, 8], [44, 8]]
SEPARATED_ROOMS = [[8, 8], [48, 8]]


def production_lane(id_, budgets=(4, 4, 4), *, cancel_first_join=False, **kwargs):
    return dict(lane(id_, budgets, **kwargs), cancel_first_join=cancel_first_join)


PRODUCTION_MATRIX = (
    production_lane('dungeon-fixed-one', dimension=0),
    production_lane('gold-cancel-first-join', cancel_first_join=True, chunk_override=1),
    *(production_lane(f'gold-world-draw-{i}', (-1, -1, -1)) for i in range(1, 9)),
    production_lane('unsent-chunk', sent=False),
    production_lane('outside-local-radius', rooms=[[10, 14]]),
    production_lane('global-one-at-cap', ordinary=20),
    production_lane('local-close-after-insert', rooms=TWO_ROOMS, ordinary=19, persistent=1),
    production_lane('overlap-at-global-cap', rooms=TWO_ROOMS, players=ADJACENT_PLAYERS, ordinary=21),
    production_lane('overlap-at-local-cap', rooms=TWO_ROOMS, players=ADJACENT_PLAYERS, ordinary=20),
    production_lane('separated-at-global-cap', rooms=SEPARATED_ROOMS, players=SEPARATED_PLAYERS, ordinary=40),
    production_lane('separated-local-admission', rooms=SEPARATED_ROOMS, players=SEPARATED_PLAYERS, ordinary=39),
)


def validate_production_witness(report, run_id):
    equal(report.get('mode') if isinstance(report, dict) else None, 'production', 'Witness mode')
    gold_samples = set()

    def validate_case(spec, row, index):
        validate_production_lane(spec, row, index, gold_samples)

    validate_lanes(report, run_id, PRODUCTION_MATRIX, validate_case)
    equal(sorted(gold_samples), [1, 2, 3], 'Completed live Gold packs cover all three selected counts')


def validate_production_lane(spec, row, index, gold_samples):
    ordinary, persistent = validate_lane_inputs(spec, row, index)
    id_ = spec['id']
    legacy_scan, union = (576, 306) if spec['players'] == ADJACENT_PLAYERS else (
        (578, 578) if spec['players'] == SEPARATED_PLAYERS else (289, 289))
    modern_limit = 20 * union // 289
    eligible = len(spec['rooms']) if spec['sent'] else 0
    gate_passed = ordinary < modern_limit
    equal(row['cap'], dict(before=ordinary, limit=modern_limit - 1, scan_count=legacy_scan,
                           eligible=eligible, local_gate_reached=gate_passed),
          f'Effective global comparison and local iterator entry (union is {union})')

    rooms, entities, inserted, groups = [], set(), set(), set()
    for chunk in row['chunks']:
        origin, pos = validate_room(spec, chunk)
        rooms.append(pos)
        validate_packs(spec, origin, chunk['packs'], entities, inserted, groups, gold_samples=gold_samples)
    if not gate_passed or not eligible or id_ in {'outside-local-radius', 'overlap-at-local-cap'}:
        equal(rooms, [], 'Rejected before the FFD sampler')
    elif id_ == 'local-close-after-insert':
        require(len(rooms) == 1 and rooms[0] in spec['rooms'], 'First shuffled room fills the local cap before the next room')
        require(len(inserted) > 1, 'An admitted room can continue its packs after reaching the local cap')
    elif id_ == 'separated-local-admission':
        equal(rooms, [SEPARATED_ROOMS[1]], 'Only the room near the under-cap player is visited')
    else:
        equal(sorted(rooms), sorted(spec['rooms']), 'All sent rooms are visited')
    if spec['cancel_first_join']:
        equal(len(inserted), 1, 'An actual insertion still fits after the cancelled first join')
    validate_counts(row, ordinary, persistent, inserted)
