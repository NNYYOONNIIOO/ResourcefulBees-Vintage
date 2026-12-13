"""Find byte-identical Mojang 26.3 inputs in local launcher caches; never stage or launch."""
from __future__ import annotations

import argparse
from collections import Counter
from hashlib import file_digest, sha1, sha256
import json
from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile

WORK = Path(__file__).resolve().parents[4] / 'work' / 'forge-validation'
MC, NEO, RB = '26.3', '26.3.0.46-beta', '2.0.1-alpha.1'
MOJANG_MAIN = 'net.minecraft.client.main.Main'
CLIENT_CLASSES = {'net/minecraft/client/main/Main.class', 'net/minecraft/client/Minecraft.class'}
# Mojang release manifest -> work/forge-validation/inputs/mc-26.3.json.
MANIFEST_SHA256 = 'e2584eb4e9a7b5244b2b89ca2aee76c025e2474c1e44832a7e6f3bebc66d0070'
CLIENT_SHA1, CLIENT_SIZE = 'e877b6a07acd633fb3bb475002175cec036e7b87', 41_483_720
INDEX_ID = '34'
INDEX_SHA1, INDEX_SIZE = '5f17bbc481450244cde803db58ecfc9c7fae2bc1', 597_235
# Second accepted index from the archived ModDev environment: e3301dd:observe.py.
ARCHIVE_INDEX_SHA1, ARCHIVE_INDEX_ENTRIES = '68d5b466a6b00596cc86778190e8d175557cb739', 5149
LAUNCHER_ROOTS = (Path('D:/curseforge/minecraft/Install'), Path('D:/pcl2/.minecraft'))
EXTRA_ASSETS = (Path.home() / '.gradle/caches/unimined/assets', Path.home() / '.gradle/caches/minecraft/assets')


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def unique(paths):
    return list(dict.fromkeys(Path(path).absolute() for path in paths))


def digest(path, algorithm):
    with path.open('rb') as source:
        return file_digest(source, algorithm).hexdigest()


def exact(path, size, expected):
    try:
        return path.stat().st_size == size and digest(path, 'sha1') == expected
    except OSError:
        return False


def manifest(path):
    raw = path.read_bytes()
    require(sha256(raw).hexdigest() == MANIFEST_SHA256, f'{path}: not the fixed Mojang version manifest')
    data = json.loads(raw)
    client, index = data['downloads']['client'], data['assetIndex']
    require((data['id'], data['mainClass'], data['javaVersion']['majorVersion']) == (MC, MOJANG_MAIN, 25)
            and (client['sha1'], client['size']) == (CLIENT_SHA1, CLIENT_SIZE)
            and (index['id'], index['sha1'], index['size']) == (INDEX_ID, INDEX_SHA1, INDEX_SIZE),
            f'{path}: Minecraft client identity does not match the fixed baseline')
    return data


def installed_client(candidates):
    rejected = []
    for jar_path in candidates:
        if not jar_path.is_file():
            continue
        try:
            require(exact(jar_path, CLIENT_SIZE, CLIENT_SHA1), 'official Mojang client size or SHA-1 differs')
            with ZipFile(jar_path) as jar:
                require(CLIENT_CLASSES <= set(jar.namelist()) and json.loads(jar.read('version.json'))['id'] == MC,
                        'missing Minecraft client entry classes or wrong embedded version')
            return {'source': str(jar_path), 'bytes': CLIENT_SIZE, 'sha1': CLIENT_SHA1,
                    'sha256': digest(jar_path, 'sha256')}, rejected
        except (OSError, ValueError, KeyError, BadZipFile) as exc:
            rejected.append({'source': str(jar_path), 'reason': str(exc)})
    return None, rejected


def lookup(entries, roots, details):
    """Plan reuse by exact bytes. No copies, links, or modifications to a cache."""
    reused, missing, sources = [], [], Counter()
    for label, relative, expected, size in entries:
        item = {'input': label, 'relative_path': relative, 'bytes': size, 'sha1': expected}
        for root in roots:
            path = root / relative
            if exact(path, size, expected):
                reused.append({**item, 'source': str(path)})
                sources[str(root)] += 1
                break
        else:
            missing.append(item)
    report = {'verified': len(reused), 'verified_bytes': sum(item['bytes'] for item in reused),
              'missing': len(missing), 'missing_bytes': sum(item['bytes'] for item in missing),
              'counts_by_source_root': dict(sources)}
    if details:
        report.update(reuse=reused, missing_inputs=missing)
    elif missing:
        report['first_missing'] = missing[:5]
    return report


def asset_plan(index_paths, roots, details):
    candidates = []
    rejected = []
    for path in index_paths:
        if not path.is_file():
            continue
        raw = path.read_bytes()
        h = sha1(raw).hexdigest()
        item = {'source': str(path), 'bytes': len(raw), 'sha1': h}
        if h == INDEX_SHA1 and len(raw) == INDEX_SIZE:
            candidates.append((0, {**item, 'variant': 'fixed_mojang'}, raw))
        elif h == ARCHIVE_INDEX_SHA1:
            candidates.append((1, {**item, 'variant': 'archived_moddev'}, raw))
        else:
            rejected.append(item)
    if not candidates:
        return {'state': 'fixed_index_not_found', 'unaccepted_indexes': rejected,
                'expected': [{'variant': 'fixed_mojang', 'sha1': INDEX_SHA1, 'bytes': INDEX_SIZE},
                             {'variant': 'archived_moddev', 'sha1': ARCHIVE_INDEX_SHA1, 'entries': ARCHIVE_INDEX_ENTRIES}]}
    rank, item, raw = min(candidates, key=lambda value: value[0])
    objects = json.loads(raw)['objects']
    require(objects and (rank == 0 or len(objects) == ARCHIVE_INDEX_ENTRIES), 'wrong fixed asset object table')
    files = {}
    for obj in objects.values():
        h, n = obj['hash'], obj['size']
        require(re.fullmatch(r'[0-9a-f]{40}', h) and type(n) is int and n >= 0 and files.setdefault(h, n) == n,
                'invalid or conflicting asset object descriptor')
    entries = ((h, f'objects/{h[:2]}/{h}', h, n) for h, n in sorted(files.items()))
    result = lookup(entries, roots, details)
    return {'state': 'objects_missing' if result['missing'] else 'reusable_objects', 'index': item,
            'unaccepted_indexes': rejected, **result}


def windows_libraries(data):
    # This pinned manifest has only unconditional and OS-only allows. Include all
    # Windows rows (even ARM64 natives) as a cache inventory, not a JVM classpath.
    for lib in data['libraries']:
        rules = lib.get('rules', [])
        if rules and {'action': 'allow', 'os': {'name': 'windows'}} not in rules:
            continue
        d = lib['downloads']['artifact']
        yield lib['name'], d['path'], d['sha1'], d['size']


def plan(metadata, launcher_roots, asset_roots=(), index=None, details=False):
    metadata = Path(metadata).absolute()
    data = manifest(metadata)
    roots = unique(launcher_roots)
    asset_roots = unique([*(root / 'assets' for root in roots), *asset_roots])
    candidates = [root / 'versions' / MC / f'{MC}.jar' for root in roots]
    client, rejected = installed_client(candidates)
    indices = (Path(index).absolute(),) if index else [d / 'indexes' / f'{INDEX_ID}.json' for d in asset_roots]
    return {'schema': 'controller-reference-input-reuse-v1', 'minecraft': MC, 'neoforge_required': NEO,
            'resourcefulbees_required': RB, 'runtime': 'not_checked_requires_fixed_moddev_baseline',
            'capture': 'not_run', 'mojang_manifest': str(metadata), 'client_candidates': [str(p) for p in candidates],
            'official_client': client, 'rejected_client_candidates': rejected,
            'preflight_input_flags': ['--version-json', str(metadata), '--client-jar', client['source']] if client else None,
            'assets': asset_plan(indices, asset_roots, details),
            'mojang_windows_libraries_only': lookup(windows_libraries(data), [root / 'libraries' for root in roots], details)}


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--manifest', type=Path, default=WORK / 'inputs/mc-26.3.json')
    cli.add_argument('--launcher-root', type=Path, action='append', help='root with versions/, libraries/, assets/ (repeatable; overrides defaults)')
    cli.add_argument('--asset-root', type=Path, action='append', help='extra existing content-addressed assets/ root (repeatable)')
    cli.add_argument('--asset-index', type=Path, help='explicit fixed index to check instead of launcher index files')
    cli.add_argument('--details', action='store_true', help='include each verified source and missing digest')
    args = cli.parse_args(argv)
    try:
        report = plan(args.manifest, args.launcher_root or LAUNCHER_ROOTS, args.asset_root or EXTRA_ASSETS,
                      args.asset_index, args.details)
        print(json.dumps(report, indent=2))
        return 0 if report['official_client'] else 2  # Only the vanilla client input, never runtime readiness.
    except (OSError, ValueError, KeyError, TypeError) as exc:
        print(f'Controller input reuse: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
