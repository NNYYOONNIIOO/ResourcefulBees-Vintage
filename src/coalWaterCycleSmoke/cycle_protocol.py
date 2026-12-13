"""Strict parser/comparison for actual engine frames. This module never starts a JVM."""

from dataclasses import dataclass
import hashlib
import math
import re

SCHEMA = 'coal-water-cycle-v1'
WITNESS = 'coal-water-cycle-result.txt'
RECEIPT_SCHEMA = f'{SCHEMA}/receipt'
REPORT_SCHEMA = f'{SCHEMA}/comparison'
FIRST_AIR, REENTER, FINAL_AIR, BREATH_TICKS = 327, 339, 415, 500
FLOAT_LANES, FLOAT_TICKS, WET_FLOAT_TICKS = 6, 32, 9
ACTORS = {'forge': ('rb', 'ffd'), 'reference': ('ref',)}
LANES = ('breath', *(f'float{i}' for i in range(FLOAT_LANES)))
FORGE = '1.12.2-14.23.5.2859'
UNIVERSAL_SHA = 'bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d'
SERVER_SHA = 'fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e'
FFD = '9983436'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
BUNDLE_SHA = 'd052f14d7a173734fba553711e5b570162e2f2a313267ee31a21b975a679be64'
INNER_SHA = 'a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6'
DONOR = {
    'src/main/resources/data/resourcefulbees/defaults/default_bees/Coal.json':
        '0c440ffbb0a10b41a94b3b7431a082edeb2bc894dd6f1794bf4b96f76b83ef2f',
    'src/main/java/com/teamresourceful/resourcefulbees/common/entities/entity/CustomBeeEntity.java':
        '310014066aaad92511de49811c8c05a9bd6b74809b5f2a10572588713465ef4a',
    'src/main/java/com/teamresourceful/resourcefulbees/common/entities/entity/ResourcefulBee.java':
        '574777e8a64b9fb450c2d55059b26b4e7fa305c3d80fa406a0bd1f02e52dda76',
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(rows):
    return hashlib.sha256(('\n'.join(rows) + '\n').encode('utf-8')).hexdigest()


def finite(value):
    number = float(value)
    require(math.isfinite(number), f'Nonfinite sample {value}')
    return number


def flag(value):
    require(value in ('true', 'false'), f'Invalid flag {value}')
    return value == 'true'


def amounts(value):
    if value == '-':
        return ()
    result = tuple(map(finite, value.split(',')))
    require(0 < len(result) <= 2 and all(0 < num <= 2 for num in result), f'Invalid damage amounts {value}')
    return result


def phase(lane, tick):
    if lane == 'breath':
        return ('submerged' if tick < FIRST_AIR else 'air' if tick < REENTER
                else 'resubmerged' if tick < FINAL_AIR else 'final_air')
    start = 7 + int(lane[-1])
    return 'warmup' if tick < start else 'wet' if tick < start + WET_FLOAT_TICKS else 'exit'


@dataclass(frozen=True)
class Frame:
    tick: int
    phase: str
    body: bool
    eye: bool
    wet_ticks: int
    air: int
    health: float
    resistant: int
    hurt: int
    running: bool
    jump: bool
    position: tuple
    velocity: tuple
    attempts: tuple
    losses: tuple
    row: str


def expected_keys(engine):
    for tick in range(1, BREATH_TICKS + 1):
        for actor in ACTORS[engine]:
            for lane in LANES if tick <= FLOAT_TICKS else ('breath',):
                yield actor, lane, tick


def parse(rows, engine):
    require(engine in ACTORS, f'Unknown engine {engine}')
    require(isinstance(rows, list) and all(isinstance(line, str) for line in rows), 'Expected raw text rows')
    keys = list(expected_keys(engine))
    require(len(rows) == len(keys) + 2 and rows[0] == f'{SCHEMA}\t{engine}' and rows[-1] == f'PASS\t{SCHEMA}',
            f'{engine}: expected {len(keys)} tick rows, matching header and final sentinel')
    result = {actor: {lane: [] for lane in LANES} for actor in ACTORS[engine]}
    for row, (actor, lane, tick) in zip(rows[1:-1], keys):
        label = f'{actor}/{lane}/{tick}'
        cols = row.split('\t')
        expected_phase = phase(lane, tick)
        expected_id = 41000 + (32 if actor == 'ffd' else 0) + 2 * LANES.index(lane)
        require(len(cols) == 24 and cols[:7] == ['tick', actor, lane, str(tick), expected_phase, str(tick), str(expected_id)],
                f'{label}: incorrect row, phase, age or entity identity')
        f = Frame(tick, expected_phase, flag(cols[7]), flag(cols[8]), int(cols[9]), int(cols[10]), finite(cols[11]),
                  int(cols[12]), int(cols[13]), flag(cols[14]), flag(cols[15]), tuple(map(finite, cols[16:19])),
                  tuple(map(finite, cols[19:22])), amounts(cols[22]), amounts(cols[23]), row)
        prior = result[actor][lane]
        require(0 <= f.wet_ticks <= tick and -19 <= f.air <= 300 and 0 < f.health <= 80
                and 0 <= f.resistant <= 20 and 0 <= f.hurt <= 10, f'{label}: out-of-range physiology')
        require(not prior or math.isclose(prior[-1].health - f.health, sum(f.losses), abs_tol=1e-6),
                f'{label}: reported damage does not match actual health change')
        prior.append(f)
    for actor, lanes in result.items():
        check_exercise(actor, lanes)
    return result


def check_exercise(actor, lanes):
    breath = lanes['breath']
    for f in breath:
        wet = f.phase in ('submerged', 'resubmerged')
        require(f.body == wet and f.eye == wet, f'{actor}/breath/{f.tick}: expected real full immersion or dry air')
        require((f.wet_ticks > 0) == wet, f'{actor}/breath/{f.tick}: Bee body drowning counter did not exercise')
    submerged = breath[:FIRST_AIR - 1]
    require(submerged[0].health == 80 and min(f.air for f in submerged) <= -19
            and any(1.0 in f.attempts for f in submerged) and any(2.0 in f.attempts for f in submerged)
            and any(f.losses for f in submerged), f'{actor}: both native drowning sources must exercise after full air')
    require(breath[REENTER - 1].air < breath[REENTER - 2].air and breath[-1].air == 300,
            f'{actor}: second drain and final air cap did not exercise')
    for lane in LANES[1:]:
        frames = lanes[lane]
        dry, wet, after = ([f for f in frames if f.phase == name] for name in ('warmup', 'wet', 'exit'))
        require(not any(f.body or f.running for f in dry) and wet[0].body and not after[0].body,
                f'{actor}/{lane}: incorrect water entry or exit')
        require(any(f.body and f.running and f.jump for f in wet) and any(f.position[1] > 0.125 and f.velocity[1] > 0 for f in wet),
                f'{actor}/{lane}: no real active FloatGoal jump and ascent')
        require(not after[-1].running and not after[-1].body, f'{actor}/{lane}: did not finish in dry air, inactive')


def sample(f):
    return dict(tick=f.tick, phase=f.phase, air=f.air, wet_ticks=f.wet_ticks, health=f.health,
                resistant=f.resistant, hurt=f.hurt, attempts=f.attempts, applied=f.losses)


def summarize(lanes):
    breath = lanes['breath']
    floats = {}
    for lane in LANES[1:]:
        frames = lanes[lane]
        wet = [f for f in frames if f.phase == 'wet']
        after = [f for f in frames if f.phase == 'exit']
        start = next(f.tick for f in wet if f.body and f.running)
        stop = next(f.tick for f in after if not f.running)
        floats[lane] = dict(entry=wet[0].tick, first_running=start, start_delay=start - wet[0].tick,
                            dry=after[0].tick, first_inactive_in_air=stop, dry_stop_delay=stop - after[0].tick,
                            running_before_exit=wet[-1].running, jump_ticks=[f.tick for f in wet if f.body and f.running and f.jump],
                            max_relative_y=max(f.position[1] for f in wet))
    points = (FIRST_AIR - 1, FIRST_AIR, FIRST_AIR + 1, REENTER - 1, REENTER, FINAL_AIR - 1, FINAL_AIR, BREATH_TICKS)
    return dict(breath={str(t): sample(breath[t - 1]) for t in points},
                air_empty_pulse_ticks=[f.tick for f in breath if 2.0 in f.attempts],
                body_drown_first=next(f.tick for f in breath if 1.0 in f.attempts),
                health_loss_ticks=[f.tick for f in breath if f.losses], floats=floats)


def diff_air(ref, rb):
    for fr, fb in zip(ref, rb):
        if fr.air != fb.air:
            return {'tick': fr.tick, 'phase': fr.phase, 'reference': fr.air, 'rb': fb.air}
    return None


def first_breath_differences(ref, rb):
    differences = {}
    for name in ('body', 'eye', 'wet_ticks', 'resistant', 'hurt', 'health', 'attempts', 'losses'):
        differences[name] = next((dict(tick=a.tick, phase=a.phase, reference=getattr(a, name), rb=getattr(b, name))
                                  for a, b in zip(ref, rb) if getattr(a, name) != getattr(b, name)), None)
    return differences


def baseline_recovery_witness(ref, rb):
    first = diff_air(ref, rb)
    before = ref[FIRST_AIR - 2]
    ar, ab = ref[FIRST_AIR - 1], rb[FIRST_AIR - 1]
    return bool(first and first['tick'] == FIRST_AIR and before.air < 296 and not (ar.eye or ab.eye)
                and ar.air == before.air + 4 and ab.air == 300)


def comparison(reference, baseline, candidate=None):
    ref, rb0, ffd0 = reference['ref'], baseline['rb'], baseline['ffd']
    result = {'reference': summarize(ref), 'baseline': {'rb': summarize(rb0), 'ffd': summarize(ffd0)},
              'baseline_first_rb_air_difference': diff_air(ref['breath'], rb0['breath']),
              'baseline_first_other_breath_differences': first_breath_differences(ref['breath'], rb0['breath']),
              'baseline_dry_recovery_mismatch_measured': baseline_recovery_witness(ref['breath'], rb0['breath'])}
    if candidate is None:
        result['passed'] = result['baseline_dry_recovery_mismatch_measured']
        return result
    rb1, ffd1 = candidate['rb'], candidate['ffd']
    ffd_diff = next(({'lane': lane, 'tick': old.tick, 'baseline_row': old.row, 'candidate_row': new.row}
                     for lane in LANES for old, new in zip(ffd0[lane], ffd1[lane]) if old.row != new.row), None)
    unchanged_pre_air = all(
        (old.body, old.eye, old.wet_ticks, old.air, old.health, old.resistant, old.hurt, old.attempts, old.losses)
        == (new.body, new.eye, new.wet_ticks, new.air, new.health, new.resistant, new.hurt, new.attempts, new.losses)
        for old, new in zip(rb0['breath'][:FIRST_AIR - 1], rb1['breath'][:FIRST_AIR - 1]))
    unchanged_float_schedule = all(
        (old.body, old.eye, old.running, old.jump) == (new.body, new.eye, new.running, new.jump)
        for lane in LANES[1:] for old, new in zip(rb0[lane], rb1[lane]))
    first = diff_air(ref['breath'], rb1['breath'])
    result.update(candidate={'rb': summarize(rb1), 'ffd': summarize(ffd1)},
                  candidate_first_rb_air_difference=first, unchanged_rb_pre_recovery=unchanged_pre_air,
                  unchanged_rb_float_schedule=unchanged_float_schedule, first_ffd_difference=ffd_diff,
                  ffd_identical=(ffd_diff is None))
    result['passed'] = (result['baseline_dry_recovery_mismatch_measured'] and first is None and ffd_diff is None
                        and unchanged_pre_air and unchanged_float_schedule)
    return result


def exact_regression(reference, baseline, candidate):
    """Check an already accepted baseline without requiring the original air bug."""
    verified_rows, differences = {}, {}
    for actor in ACTORS['forge']:
        verified_rows[actor] = 0
        differences[actor] = None
        for lane in LANES:
            for old, new in zip(baseline[actor][lane], candidate[actor][lane], strict=True):
                if old.row == new.row:
                    verified_rows[actor] += 1
                elif differences[actor] is None:
                    differences[actor] = dict(lane=lane, tick=old.tick, baseline_row=old.row, candidate_row=new.row)
    reference_air = reference['ref']['breath']
    candidate_air = candidate['rb']['breath']
    matched_air = sum(a.air == b.air for a, b in zip(reference_air, candidate_air, strict=True))
    return dict(comparison_mode='exact_regression', matched_forge_rows=verified_rows,
                first_forge_difference=differences, matched_reference_air_rows=matched_air,
                candidate_first_rb_air_difference=diff_air(reference_air, candidate_air),
                passed=(not any(differences.values()) and matched_air == BREATH_TICKS))


def verified_receipt(receipt, engine):
    require(receipt.get('schema') == RECEIPT_SCHEMA and receipt.get('engine') == engine
            and receipt.get('passed') is True and receipt.get('exit_code') == 0 and receipt.get('child_exit_confirmed') is True,
            f'Expected a successful {engine} capture receipt')
    inputs = receipt['inputs']
    if engine == 'forge':
        source = receipt.get('source', {})
        commit, candidate = source.get('port_commit'), source.get('port_candidate')
        require(inputs.get('ffd_file') == FFD and inputs.get('ffd_sha256') == FFD_SHA and inputs.get('forge') == FORGE
                and inputs.get('universal_sha256') == UNIVERSAL_SHA and inputs.get('server_sha256') == SERVER_SHA
                and receipt.get('capture') == 'forge-srg-registered-bees'
                and ((commit is None) != (candidate is None))
                and (commit is None or bool(re.fullmatch(r'[0-9a-f]{40}', commit)))
                and (candidate is None or bool(re.fullmatch(r'[A-Za-z0-9_.-]{1,80}', candidate))), 'Unpinned/mislabeled Forge inputs')
        names = ('port_sha256', 'probe_sha256', 'universal_sha256', 'server_sha256')
    else:
        require(inputs.get('bundle_sha256') == BUNDLE_SHA and inputs.get('inner_sha256') == INNER_SHA
                and inputs.get('donor_sha256') == DONOR and receipt.get('capture') == '26.3-coal-inheritance-proxy',
                'Unpinned/mislabeled reference inputs')
        names = ('fixture_sha256', 'trace_source_sha256')
    require(all(re.fullmatch(r'[0-9a-f]{64}', inputs.get(name, '')) for name in names)
            and bool(re.fullmatch(r'[0-9a-f]{64}', receipt.get('log_sha256', ''))), 'Missing artifact or log digest')
    rows = receipt['rows']
    data = parse(rows, engine)
    require(receipt.get('witness_sha256') == digest(rows), 'Witness digest does not match the raw receipt rows')
    return data
