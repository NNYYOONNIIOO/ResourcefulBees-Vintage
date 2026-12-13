"""R88 fixture-only sidecar for the sealed R87 release; launch only from the main window."""
import argparse
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
import runpy
import sys
from types import SimpleNamespace
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
LOCAL = HERE / 'local'
R80_DIR = HERE.with_name('r80MachineReloadSmoke')
sys.path.insert(0, str(R80_DIR))  # The existing scripts import their sibling fixtures by name.
R80 = runpy.run_path(str(R80_DIR / 'run_release.py'))
F = R80['F']
BASE, SLOT, require, pin = (R80[k] for k in ('BASE', 'SLOT', 'require', 'pin'))
PORT = BASE['REPO'].parent / 'ResourcefulBees-Vintage-Forge-1.12.2-r87.jar'
PORT_SHA = '59ce3a0add45207df210b5aaedaa29e1c049d2aa670be6d997a47c8e1e8a4eb3'
DONOR = BASE['VALIDATION'] / 'tmp/r80-recipe-consume/srg-03' / F.ARTIFACT
DONOR_SHA = '502a25f292db10f7144bc1aa8822f792a010a6feaed221d476d6bf9499f25159'
RECEIPT = 'rb-r88-recipe-biome-receipt/v1'
BIOME_REGISTRY = 'minecraft:worldgen/biome'
PLAINS, CHERRY = 'minecraft:plains', 'farmers_future_delight:cherry_grove'
NS = 'rb_r88'
SELECTED, MASKED = (F.path('solidification', role) for role in F.CASES)
LIVE_SOLID = [['minecraft:gold_ingot', 5], 33]  # Independent of fixture generation.


def tag_empty(name):
    return {'type': 'neoforge:tag_empty', 'registry': BIOME_REGISTRY, 'tag': f'{NS}:{name}'}


def pack_entries(stage):
    entries = F.pack_entries(stage)
    if stage == 2:
        return entries  # Keep the signed R80 late-mutation rejection canary unchanged.
    del entries[F.PROBE_TAG_PATH]
    if stage == 0:
        tags = {
            'plains': {'values': [PLAINS]},
            'members': {'values': [f'#{NS}:plains', CHERRY]},
            'cleared': {'values': [f'#{NS}:plains']},
        }
    else:
        tags = {
            # In the candidate, members has only the official FFD key. Ignoring this
            # nested removal leaves Plains in cleared and wrongly blocks the gold recipe.
            'members': {'values': [], 'remove': [PLAINS]},
            'cleared': {'replace': True, 'values': [f'#{NS}:members'], 'remove': [CHERRY]},
        }
        payload = F.recipe('solidification', masked=False, revision=1)
        payload['result']['count'] = 5
        payload['fluid']['amount'] = 67
        entries[SELECTED] = F.json_bytes(F.wrap(payload, tag_empty('cleared'),
                                                {'type': 'neoforge:not', 'value': tag_empty('plains')}))
        # Valid upper payload; the false biome condition must hide this AND the low clay recipe.
        entries[MASKED] = F.json_bytes(F.wrap(F.recipe('solidification', masked=True, revision=2), tag_empty('members')))
    entries.update({f'data/{NS}/tags/worldgen/biome/{name}.json': F.json_bytes(tag) for name, tag in tags.items()})
    return entries


def pack_bytes(stage):
    buffer = BytesIO()
    F.archive(buffer, pack_entries(stage))
    return buffer.getvalue()


def embedded():
    return {F.PACKAGE + name: pack_bytes(i) for i, name in enumerate(F.PACKS)}


def jar_entries(jar):
    names = jar.namelist()
    require(len(names) == len(set(names)), 'Duplicate sidecar entries')
    return {name: jar.read(name) for name in names}


def candidate_entries():
    require(DONOR.resolve(strict=True) == DONOR, 'Frozen R80 sidecar has been redirected')
    pin(DONOR, DONOR_SHA)
    with ZipFile(DONOR) as jar:
        R80['verify_probe'](jar)
        original = jar_entries(jar)
    result = original | embedded()
    require(result.keys() == original.keys() and {n for n in result if result[n] != original[n]}
            == {F.PACKAGE + n for n in F.PACKS[:2]}, 'R88 must change only the first two embedded pack ZIPs')
    return result


def verify_probe(jar):
    require(jar_entries(jar) == candidate_entries(), 'Not the fixture-only R88 derivative of the pinned SRG probe')


def runner():
    # runpy gives this invocation a private R80 runner namespace. Keep its transport,
    # game command, lease, save and trace checks; only bind R88 fixtures and expectations.
    ns = runpy.run_path(str(R80_DIR / 'run_release.py'))['run'].__globals__
    ns.update(F=SimpleNamespace(**(vars(F) | {'pack_bytes': pack_bytes})),
              LIVE_SELECTED=R80['LIVE_SELECTED'] | {'solidification': LIVE_SOLID},
              RECEIPT=RECEIPT, verify_probe=verify_probe)
    return ns


def label(value):
    if not re.fullmatch(r'[a-z0-9][a-z0-9-]{0,39}', value):
        raise argparse.ArgumentTypeError('Use a fresh short lowercase label of letters, digits and hyphens')
    return value


def local_dir(name):
    folder = LOCAL / label(name)
    require(folder.resolve() == folder, 'R88 output must stay on its own path')
    return folder


def candidate_path(name):
    jar = local_dir(name) / F.ARTIFACT
    require(jar.resolve(strict=True) == jar, 'R88 candidate has been redirected')
    return jar


def repack(name):
    entries = candidate_entries()
    out = local_dir(name)
    out.mkdir(parents=True)  # Never replace an earlier candidate.
    jar = out / F.ARTIFACT
    F.archive(jar, entries, 'x')
    with ZipFile(jar) as actual:
        verify_probe(actual)
    print(f'FIXTURE_ONLY_SRG_OK {sha256(jar.read_bytes()).hexdigest()} {jar}')
    print('Changed ZIP entries only: ' + ', '.join(F.PACKAGE + n for n in F.PACKS[:2]))


def compile_witness(cache, name):
    # Offline only: reuse the original javac/SpecialSource recipe, with all output
    # under R88. The shipping sidecar is the repack, not these rebuild bytes.
    build = runpy.run_path(str(R80_DIR / 'build-probe.py'))['build']
    build.__globals__['JOB'] = LOCAL
    out = local_dir(name)
    LOCAL.mkdir(exist_ok=True)
    result = build(argparse.Namespace(out_dir=out, port_jar=PORT, port_sha256=PORT_SHA, gradle_home=cache,
                                      java_home=BASE['JAVA'].parents[1],
                                      mapping=BASE['VALIDATION'] / 'port-build/build/createMcpToSrg/output.tsrg'))
    print(f'OFFLINE_SRG_OK {sha256(result.read_bytes()).hexdigest()} {result}')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    verbs = cli.add_subparsers(dest='verb', required=True)
    for verb in ('repack', 'compile', 'preflight', 'run', 'verify'):
        sub = verbs.add_parser(verb, help={
            'repack': 'repackage only two fixture entries, no JVM',
            'compile': 'compile/remap the reused witness offline against pinned R87',
            'preflight': 'check the exact input JARs without accessing the slot',
            'run': 'main window only: run in the canonical single slot',
            'verify': 'cold-replay the archived run/trace, no JVM or slot',
        }[verb])
        if verb in ('run', 'verify'):
            sub.add_argument('--attempt', type=label, required=True)
        if verb in ('preflight', 'run', 'verify'):
            sub.add_argument('--probe-sha256', type=BASE['CONTRACT']['digest'], required=True)
        if verb != 'repack':
            sub.add_argument('--gradle-home', type=Path, default=BASE['CACHE'])
        sub.add_argument('--candidate', type=label, default='compile-01' if verb == 'compile' else 'candidate-01')
    args = cli.parse_args()
    try:
        if args.verb == 'repack':
            return repack(args.candidate)
        if args.verb == 'compile':
            return compile_witness(args.gradle_home, args.candidate)
        lane = runner()
        args.port_jar = PORT
        args.port_sha256 = PORT_SHA
        args.probe_jar = candidate_path(args.candidate)
        pins = lane['pins'](args)
        cache, paths = lane['available'](args, pins)
        if args.verb == 'preflight':
            print(json.dumps({'status': 'PINNED_INPUTS_OK_NOT_LAUNCHED', 'sha256': pins,
                              'donor_sha256': DONOR_SHA, 'pack_sha256': lane['checksums']()}, indent=2))
            return 0
        args.receipt_name = f'r88-recipe-biome-{args.attempt}.json'
        if args.verb == 'verify':
            return lane['verify'](SLOT['receipt_directory'](BASE['SCRATCH'], None) / args.receipt_name, pins)
        return lane['run'](args, pins, cache, paths)
    except BASE['EXPECTED'] as failure:
        cli.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    raise SystemExit(main())
