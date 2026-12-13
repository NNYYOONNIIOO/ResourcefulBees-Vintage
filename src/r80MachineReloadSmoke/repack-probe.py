"""Repackage the pinned srg-02 witness with new fixtures only. No JVM or runtime slot."""
import argparse
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

import fixtures as F
from run_release import VALIDATION, pin, require, verify_probe

JOB = VALIDATION / 'tmp/r80-recipe-consume'
BASE = JOB / 'srg-02' / F.ARTIFACT
BASE_SHA = 'ad3bc12285cb6780db30c96da7132462f97a973551aa6b387f8127bfd081a51b'


def repack(out_dir):
    require(JOB.resolve(strict=True) == JOB, 'Use the existing validation tmp, without redirection')
    out = out_dir.resolve()
    require(out.is_relative_to(JOB) and out != JOB and not out.exists(), f'Use a fresh output subdirectory of {JOB}')
    require(BASE.resolve(strict=True) == BASE, 'Frozen srg-02 has been redirected')
    pin(BASE, BASE_SHA)
    with ZipFile(BASE) as jar:
        original = {entry.filename: jar.read(entry) for entry in jar.infolist()}
    packs = F.embedded()
    require(set(packs).issubset(original), 'Missing previous embedded fixture')
    changed = {name for name, raw in packs.items() if original[name] != raw}
    require(changed == {F.PACKAGE + name for name in F.PACKS[:2]}, 'Only the baseline and accepted fixture ZIPs may change')
    out.mkdir()
    artifact = out / F.ARTIFACT
    F.archive(artifact, original | packs, 'x')
    with ZipFile(artifact) as jar:
        verify_probe(jar)
        final = {entry.filename: jar.read(entry) for entry in jar.infolist()}
    require(original.keys() == final.keys() and {name for name in final if final[name] != original[name]} == changed,
            'Repack changed classes, manifest, invalid fixture, or other entries')
    pin(BASE, BASE_SHA)
    print(f'FIXTURE_ONLY_SRG_OK {sha256(artifact.read_bytes()).hexdigest()} {artifact}')
    print('Changed ZIP entries only: ' + ', '.join(sorted(changed)))
    return artifact


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--out-dir', type=Path, required=True)
    repack(cli.parse_args().out_dir)


if __name__ == '__main__':
    main()
