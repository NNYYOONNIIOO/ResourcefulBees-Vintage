"""Cold contract: one real R61 integrated world, three native-tick transaction lanes."""
from hashlib import sha256
import re
from zipfile import ZipFile

SCHEMA = 'rb-breeder-repair-cost/v1'
PACKAGE = 'local/rb112/breederrepaircost'
CLASS = PACKAGE + '/BreederRepairCostProbe'
ARTIFACT = 'rb-breeder-repair-cost-r61-srg.jar'
MARKER = '.rb-breeder-repair-cost'
TRACE = 'breeder-repair-cost.tsv'
RESULT = 'breeder-repair-cost-result.txt'
FIXTURE = PACKAGE + '/fixture.json'
FIXTURE_SHA = 'edab66e54fcbef1a354ca410ff48fea2d22906cdb093e8c6e2fadd25a2bc0292'
LIMIT = 65536
RUNTIME = 'runtime\t1.12.2\t14.23.5.2859\t1.7.1\tintegrated-local\tsurvival\t0\tflat\t9983436\t1'
LANES = ('zero-fit', 'zero-capacity', 'positive-distinct')
PHASES = (('seed', 0), ('before-first', 99), ('first', 100), ('freed', 100),
          ('before-retry', 199), ('retry', 200), ('settled', 201))
RECIPE_NS = 'rbbreederrepaircost:'


def require(ok, error):
    if not ok:
        raise ValueError(error)


def verify_sidecar(path):
    with ZipFile(path) as jar:
        allowed = {'META-INF/MANIFEST.MF', FIXTURE, CLASS + '.class'}
        require(len(jar.infolist()) == len(allowed) and set(jar.namelist()) == allowed,
                'Expected only the probe class, manifest and pinned fixture')
        require(sha256(jar.read(FIXTURE)).hexdigest() == FIXTURE_SHA, 'Wrong recipe fixture bytes')
        code = jar.read(CLASS + '.class')
        require(code[:4] == b'\xca\xfe\xba\xbe' and code[6:8] == b'\x004', 'Expected Java 8 bytecode')
        # SRG launch/shutdown, world clock, native serialization, actual item-handler extraction.
        require(all(token in code for token in (b'func_71371_a', b'func_71400_g', b'func_82737_E', b'func_189515_b',
                                               b'TickEvent$WorldTickEvent', b'extractItem', SCHEMA.encode('ascii')))
                    and all(token not in code for token in (b'func_73660_a', b'func_184996_a', b'tryProcessBreed',
                                                            b'CPacketClickWindow', b'System.exit')),
                'Expected stock SRG native-tick observation, not manual advancement or clicks')


def stack(item, count, tag='~'):
    return f'minecraft:{item}@0*{count}#{tag}'


def expected_inventory(lane, phase):
    state = ['-'] * 29
    spent = (lane == 'zero-fit' and phase not in ('seed', 'before-first')) or phase in ('retry', 'settled')
    positive = lane == 'positive-distinct'
    state[1:6] = [stack('coal', 1), stack('sugar' if positive else 'paper', 3 if spent else 5), stack('clay_ball', 1),
                  stack('flint', 4 if spent else 6), stack('prismarine_shard', 2 if spent else 3)]
    state[11:14] = [stack('diamond', 64 if spent else 63), stack('iron_ingot', 64 if spent else 62),
                    stack('glass_bottle', 63 if lane == 'zero-capacity' else 62)]
    state[14:] = [stack('cobblestone', 64)] * 15
    if spent and not positive:
        state[13] = stack('glass_bottle', 64)
    if lane != 'zero-fit' and phase in ('freed', 'before-retry', 'retry', 'settled'):
        state[28] = '-'
        if spent:
            state[28] = stack('glass_bottle', 2, '{RepairCost:5}') if positive else stack('glass_bottle', 1)
    return state


def integer(token, lo, hi):
    require(re.fullmatch(r'0|-?[1-9][0-9]{0,18}', token) is not None, 'Non-canonical integer')
    value = int(token)
    require(lo <= value <= hi, 'Out-of-bounds coordinate or tick')
    return value


def parse_trace(raw, run_id):
    require(isinstance(run_id, str) and re.fullmatch(r'[0-9a-f]{32}', run_id) and len(raw) <= LIMIT
            and b'\r' not in raw and raw.endswith(b'\n'), 'Invalid instance marker or trace size/encoding')
    rows = raw.decode('ascii').split('\n')[:-1]
    require(len(rows) == 6 + len(LANES) * len(PHASES) + 2 and rows[:2] == [f'{SCHEMA}\t{run_id}', RUNTIME],
            'Missing complete stock Forge/FFD integrated witness')
    start = rows[2].split('\t')
    require(len(start) == 2 and start[0] == 'start', 'Missing initial server world tick')
    start = integer(start[1], 1, 2**63 - 202)
    result = {'start_tick': start, 'finish_tick': start + 201, 'lanes': {}}
    for i, label in enumerate(LANES):
        z = rows[3 + i].split('\t')
        recipe = RECIPE_NS + ('five' if label == 'positive-distinct' else 'zero')
        require(len(z) == 6 and z[:2] == ['tile', label] and z[-1] == recipe, 'Wrong tile lane or uniquely matched recipe')
        pos = [integer(t, -30000000, 30000000) for t in z[2:5]]
        require(pos[0] % 16 == 4 + 3 * i and pos[1] == 96 and pos[2] % 16 == 6, 'Invalid fixture positions')
        if i:
            anchor = result['lanes'][LANES[0]]['pos']
            require(pos == [anchor[0] + 3 * i, anchor[1], anchor[2]], 'Tiles must be distinct and in the same loaded chunk')
        result['lanes'][label] = {'pos': pos, 'recipe': recipe, 'boundary_slots': {}}
    j = 6
    for phase, offset in PHASES:
        tick = start + offset
        if phase == 'freed':
            for label in LANES[1:]:
                require(rows[j].split('\t') == ['withdraw', label, str(tick), '28', stack('cobblestone', 64)],
                        f'{label}: no actual full filler withdrawal after the first attempt')
                j += 1
        for label in LANES:
            sample = rows[j].split('\t')
            j += 1
            want = expected_inventory(label, phase)
            require(len(sample) == 7 and sample[:5] == ['sample', label, phase, str(tick), f'{offset % 100},100,0,0'],
                    f'{label}/{phase}: wrong world tick, lane or native breeder timers')
            require(sample[5].split(',') == want and sample[6].split(',') == want,
                    f'{label}/{phase}: wrong exact 29-slot live or tile NBT state')
            if phase in ('first', 'retry'):
                result['lanes'][label]['boundary_slots'][phase] = {
                    str(slot): want[slot] for slot in (2, 4, 5, 11, 12, 13, 28)
                }
    require(j == len(rows), 'Unexpected additional rows')
    return result
