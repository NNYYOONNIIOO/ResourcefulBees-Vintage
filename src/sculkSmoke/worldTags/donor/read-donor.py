#!/usr/bin/env python3
"""Read only the fixed 26.3 CLIENT JAR tag graph; no client or loader launch."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

DONOR = Path(r'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar')
PIN = '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d'
ROOT = 'minecraft:sculk_replaceable'
ABSENT = set('minecraft:' + name for name in ('cinnabar', 'pale_moss_block', 'sulfur'))


def read(jar):
    digest = hashlib.sha256()
    with jar.open('rb') as stream:
        for part in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(part)
    if digest.hexdigest() != PIN:
        raise ValueError('wrong fixed 26.3 client JAR')
    tags, visiting, members = {}, set(), {}
    with ZipFile(jar) as source:
        def visit(tag):
            if tag in visiting:
                raise ValueError(f'cycle at {tag}')
            if tag in tags:
                return
            namespace, name = tag.split(':', 1)
            entry = f'data/{namespace}/tags/block/{name}.json'
            raw = source.read(entry)
            parsed = json.loads(raw)
            if set(parsed) != {'values'}:
                raise ValueError(f'unexpected donor fields at {entry}')
            values = parsed['values']
            tags[tag] = dict(entry=entry, sha256=hashlib.sha256(raw).hexdigest(), values=values)
            visiting.add(tag)
            for value in values:
                if value.startswith('#'):
                    visit(value[1:])
                else:
                    members[value] = None
            visiting.remove(tag)
        visit(ROOT)
    if len(tags) != 10 or len(members) != 52 or not ABSENT <= members.keys():
        raise ValueError('unexpected pinned donor closure')
    return dict(client_jar_sha256=PIN, root=ROOT, donor_count=len(members), tags=tags, donor_members=list(members),
                not_representable_on_pinned_forge_ffd=sorted(ABSENT),
                projected_count=len(members) - len(ABSENT))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=DONOR)
    parser.add_argument('--verify', action='store_true', help='check the archived donor-tags.json instead of printing JSON')
    args = parser.parse_args()
    result = read(args.jar)
    if args.verify:
        receipt = Path(__file__).with_name('donor-tags.json')
        if json.loads(receipt.read_text(encoding='utf-8')) != result:
            raise SystemExit(f'donor receipt differs: {receipt}')
        print('DONOR_OK tags=10 ids=52 projected=49 (3 unavailable)')
    else:
        print(json.dumps(result, indent=2))
