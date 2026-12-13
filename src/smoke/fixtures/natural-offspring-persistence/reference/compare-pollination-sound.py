"""Compare a naturally emitted Forge sound's active Paulscode source to the pinned 26.3 range."""

import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

from flight_reference_runtime import require, sha


BASELINE = '9aaeff42bf445b06d1b4b046974444e7a2e443379230c3c262d17b723ebc774e'  # 4ab458e
PREFIX = 'pollination-sound '
STAGES = ('resourceful-far', 'resourceful-near', 'ffd-near')
FFD_EVENT = 'farmers_future_delight:entity.bee.pollinate'
PORT_EVENT = 'resourcefulbees:entity.bee.pollinate'
OPENAL = 'paulscode.sound.libraries.LibraryLWJGLOpenAL'
FFD = {9963505: '1.7.0', 9983436: '1.7.1'}
REFERENCE = Path(__file__).resolve().parents[1] / 'evidence/pollination-sound-range-26_3.json'


def verify_clips(jar, reference):
    with ZipFile(jar) as archive:
        definitions = json.loads(archive.read('assets/farmers_future_delight/sounds.json'))[reference['event']]
        require(definitions['subtitle'] == reference['subtitle'], 'FFD subtitle mismatch')
        expected = {clip['id'].split(':', 1)[1]: clip for clip in reference['clips']}
        bound = {}
        for clip in definitions['sounds']:
            namespace, name = clip['name'].split(':', 1)
            ogg = archive.read(f'assets/{namespace}/sounds/{name}.ogg')
            digest = hashlib.sha1(ogg).hexdigest()
            require(namespace == 'farmers_future_delight' and expected[name]['oggSha1'] == digest
                    and expected[name]['parsedRange'] == clip['attenuation_distance'] and clip['volume'] == 0.8
                    and clip.get('pitch', 1) == 1 and clip.get('weight', 1) == 1 and not clip.get('stream', False),
                    f'FFD clip asset differs for {clip["name"]}')
            bound[clip['name']] = digest
        require(len(bound) == len(definitions['sounds']) == len(expected), 'Incomplete four-clip binding')
        return bound


def forge(path, reference, ffd_clips, baseline):
    receipt = json.loads(path.read_bytes())
    require(receipt['pollination_sound'] and receipt['passed'] and receipt['child_exit_confirmed']
            and receipt['jvm_exit'] == 0 and receipt['phase'] == 'default' and receipt['no_eula_or_server_properties']
            and receipt['runtime']['policy'] == 'discard_after_receipt', 'Expected the default Forge sound witness')
    version, artifacts, release = receipt['ffd_version'], receipt['artifacts'], receipt['ffd_curse_file']
    require(FFD[release] == version and (artifacts['port'] == BASELINE) == baseline and artifacts['ffd'] in ffd_clips,
            'Unexpected build or FFD file')
    rows = [json.loads(row[len(PREFIX):]) for row in receipt['checks'] if row.startswith(PREFIX)]
    require([row['stage'] for row in rows] == list(STAGES)
            and 0 < rows[0]['worldTicks'] < rows[1]['worldTicks'] < rows[2]['worldTicks'],
            'Expected the same integrated client to observe the two actors in order')
    stock_radii = {clip['oggSha1']: clip['eventVolume'] for clip in reference['clips']}
    for row in rows:
        source = row['source']
        resourceful = row['stage'] != 'ffd-near'
        radius = stock_radii[ffd_clips[artifacts['ffd']][source['clip']]] if resourceful and not baseline else 16.0
        event = PORT_EVENT if resourceful and not baseline else FFD_EVENT
        distance = source['distance']
        require(source['event'] == event and source['backend'] == OPENAL and source['attenuation'] == 2
                and abs(source['volume'] - 0.8) < 1e-6 and source['pitch'] == 1 and source['category'] == 'neutral',
                f'Unexpected sound identity or playback settings in {version}/{row["stage"]}: {source}')
        require((12 < distance < 16 if row['stage'] == 'resourceful-far' else 4 <= distance <= 8)
                and radius == source['radius'] and abs(source['gain'] - max(0, 1 - distance / radius)) < 1e-5,
                f'Unexpected linear radius/gain at the real listener in {version}/{row["stage"]}: {source}')
    return dict(ffd=version, ffd_curse_file=release, artifacts=artifacts, receipt_sha256=sha(path), frames=rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', action='append', type=Path, default=[])
    parser.add_argument('--candidate', action='append', type=Path, default=[])
    parser.add_argument('--prior', type=Path, help='committed baseline report instead of raw receipts')
    parser.add_argument('--ffd', action='append', type=Path, required=True)
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    require((args.prior is None) != (not args.baseline), 'Pass either raw baseline receipts or one archived baseline')
    reference = json.loads(REFERENCE.read_bytes())
    clips = {sha(jar): verify_clips(jar, reference) for jar in args.ffd}
    require(len(clips) == 2, 'Expected one original JAR for each FFD release')
    if args.prior:
        prior = json.loads(args.prior.read_bytes())
        require(prior['schema'] == 1 and prior['reference_sha256'] == sha(REFERENCE), 'Mismatched baseline')
        baseline = prior['baseline']
    else:
        baseline = [forge(path, reference, clips, baseline=True) for path in args.baseline]
    require(len(baseline) == 2 and {row['ffd'] for row in baseline} == set(FFD.values())
            and {row['artifacts']['ffd'] for row in baseline} == clips.keys(), 'Expected old Forge results for both FFD versions')
    candidates = [forge(path, reference, clips, baseline=False) for path in args.candidate]
    if candidates:
        require(len(candidates) == 2 and {row['ffd'] for row in candidates} == set(FFD.values())
                and {row['artifacts']['ffd'] for row in candidates} == clips.keys()
                and len({row['artifacts']['port'] for row in candidates}) == 1
                and len({row['artifacts']['probe'] for row in (*baseline, *candidates)}) == 1,
                'Use the same probe and both FFD input JARs for old and new builds')
    report = dict(schema=1, scope='Natural unassigned block flower visits in Forge; real OpenAL source parameters, not '
                  'speaker output. The pinned 26.3 client supplies parsed range/linear attenuation semantics; no '
                  '26.3 world or client playback. Does not compare sound scheduling, UI subtitles or manual-mode AI.',
                  reference_sha256=sha(REFERENCE), ffd_clip_sha1=clips, baseline=baseline, candidates=candidates,
                  passed=bool(candidates) if candidates else None)
    with args.report.open('x', encoding='utf-8', newline='\n') as out:
        json.dump(report, out, indent=2, allow_nan=False)
        out.write('\n')
    for label, rows in (('old', baseline), ('candidate', candidates)):
        for row in rows:
            ranges = [(frame['stage'], frame['source']['radius'], frame['source']['gain']) for frame in row['frames']]
            print(f"{label} FFD {row['ffd']}: {ranges}")
    print(f'Recorded {args.report}')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
