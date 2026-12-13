"""Run the stock Forge offspring probe plus its failure-particle RNG observer."""

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
INPUTS = ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch')
HATCH_BOUNDARY = 0.25
FAILED_ROLL = HATCH_BOUNDARY + 2**-24


def f32(value):
    return struct.unpack('!f', struct.pack('!f', value))[0]


def signatures(row):
    return [(draw['source'], draw['method']) for draw in row['draws']]


def packet_matches(packet, trace, draws):
    dx, dy, dz, x, y, z = (draw['value'] for draw in draws)
    ox, oy, oz = trace['origin']
    width, height = trace['width'], trace['height']
    position = (ox + (2 * x - 1) * width, oy + y * height, oz + (2 * z - 1) * width)
    velocity = (dx * 0.02, dy * 0.02, dz * 0.02)
    return (all(0 <= value < 1 for value in (x, y, z)) and packet['count'] == 50
            and not packet['longDistance'] and packet['speed'] == f32(0.1)
            and packet['position'] == list(map(f32, position)) and packet['velocity'] == list(map(f32, velocity)))


def verify(traces, outcome_receipt):
    if len(traces) != 2 or not outcome_receipt['passed']:
        raise ValueError('Expected the two live Dragon trials and the shared Forge acceptance checks')
    success, failure = traces
    for trace, case in zip(traces, ('dragon_equal', 'dragon_above')):
        route = outcome_receipt['result']['outcomes'][case]
        if (not outcome_receipt['optional_outcomes_passed'][case] or not trace['packetFence']
                or not trace['entityRngsRestored'] or trace['initiator'] != route['initiator']
                or trace['partner'] != route['partner']):
            raise ValueError(f'Incomplete measurement of {case}')
    world_roll = ('world', 'float')
    if (signatures(success) != [world_roll] or success['draws'][0]['value'] != HATCH_BOUNDARY or success['packets']):
        raise ValueError('Equality control did not show exactly one hatch roll and no failure effects')
    if (len(failure['packets']) != 5 or not signatures(failure) or signatures(failure)[0] != world_roll
            or failure['draws'][0]['value'] != FAILED_ROLL):
        raise ValueError('Just-above trial did not show a failed hatch and five angry-particle sends')
    observed = signatures(failure)[1:]
    possible_sources = ('world', 'initiator')
    source = next((rng for rng in possible_sources
                   if observed == ([('world', 'gaussian')] * 3 + [(rng, 'double')] * 3) * 5), None)
    if source is None:
        raise ValueError(f'Unexpected RNG order/source: {observed}')
    for i, packet in enumerate(failure['packets']):
        if not packet_matches(packet, failure, failure['draws'][1 + i * 6:7 + i * 6]):
            raise ValueError(f'Angry-particle packet {i} does not match the ordered RNG draws')
    return source


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in INPUTS:
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--expect-position-rng', choices=('world', 'initiator'), default='initiator',
                        help='world reproduces the old defect; only initiator can pass parity')
    opt = parser.parse_args()
    with ZipFile(opt.probe_jar) as jar:
        if 'com/teamresourceful/resourcefulbees/smoke/naturaloffspring/FailureParticleProbe.class' not in jar.namelist():
            parser.error('--probe-jar must be built by naturalOffspringParticlesSrgProbeJar')
    args = [sys.executable, '-B', str(HERE.parent / 'natural-offspring' / 'run-client-release.py'),
            '--include-outcomes', '--include-join-rejection']
    for name in INPUTS:
        args.extend(('--' + name, str(getattr(opt, name.replace('-', '_')))))
    runtime = subprocess.run(args, check=False).returncode
    scratch = opt.scratch.resolve()
    outcome_path = scratch / 'verified-results.json'
    draw_path = scratch / 'client/natural-offspring-particles-result.json'
    if runtime != 0 or not outcome_path.is_file() or not draw_path.is_file():
        parser.exit(1, f'The shared Forge run or particle observer failed; see {scratch}\n')

    outcomes = json.loads(outcome_path.read_text(encoding='utf-8'))
    traces = json.loads(draw_path.read_text(encoding='utf-8'))
    try:
        source = verify(traces, outcomes)
    except (KeyError, ValueError, TypeError, IndexError) as exc:
        parser.exit(1, f'Particle verification failed: {exc}; see {draw_path}\n')
    passed = source == 'initiator'
    matched = source == opt.expect_position_rng
    counts = Counter(signatures(traces[1]))
    receipt = {
        'expected_position_rng': opt.expect_position_rng, 'observed_position_rng': source,
        'passed': passed, 'baseline_defect_reproduced': not passed, 'matches_expected': matched,
        'forge': outcomes['forge'], 'jvm_exit': outcomes['jvm_exit'], 'artifact_sha256': outcomes['artifact_sha256'],
        'world_gaussians': counts['world', 'gaussian'], 'world_doubles': counts['world', 'double'],
        'initiator_doubles': counts['initiator', 'double'], 'partner_doubles': counts['partner', 'double'],
        'packet_groups_matched': len(traces[1]['packets']), 'particles_per_group': 50,
        'equality_hatch_passed': outcomes['optional_outcomes_passed']['dragon_equal'],
        'just_above_failure_passed': outcomes['optional_outcomes_passed']['dragon_above'],
        'natural_control_passed': outcomes['natural_control_passed'],
        'shared_optional_outcomes': outcomes['optional_outcomes_passed'],
        'join_rejection_result': outcomes['join_rejection_result'],
        'outcomes_receipt': str(outcome_path), 'outcomes_sha256': sha(outcome_path),
        'particle_trace': str(draw_path), 'particle_trace_sha256': sha(draw_path),
        'client_log': outcomes['client_log'], 'client_log_sha256': outcomes['client_log_sha256'],
        'desktop': outcomes['desktop'], 'desktop_sha256': sha(Path(outcomes['desktop'])),
    }
    receipt_path = scratch / 'verified-particles.json'
    with receipt_path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(receipt, stream, indent=2)
        stream.write('\n')
    print(f'Particle origin RNG: {source} (expected {opt.expect_position_rng}); {receipt_path}', flush=True)
    return 0 if matched else 1


if __name__ == '__main__':
    raise SystemExit(main())
