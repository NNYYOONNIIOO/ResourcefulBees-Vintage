"""Stock breeder set predicates: pinned R63 difference, R64 intersection, or R66 compound."""
import argparse
from dataclasses import dataclass
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile, ZipFile

from check_offline import FIXTURE, HERE, REPO, ROOT, R63, R63_SHA, cp, workspace

CLASS = 'local/rb112/breederdifference/BreederDifferenceProbe'
RUNTIME = 'runtime\t1.12.2\t14.23.5.2859\t1.7.1\tintegrated-local\tsurvival\t0\tflat\t9983436\t1'
DIFFERENCE_PACK = {
    'pack.mcmeta': '97bc49fce933560c36d01309d8cd12a05552b4daf4dc658dabc7e50023b483d8',
    'data/rbdifference/recipe/flower_exclusions.json': '6e465f8c44fd8e7ee16102bd2cf6fb6f0a88a585b91ef9ff0aa5a1569a05cd81',
    'data/rbdifference/tags/item/excluded_feeds.json': '201d04d099bc61a48ea1a2c73a5d799e69b00d99793c8cab449f1900386875bd',
    'data/rbdifference/tags/item/feeds.json': '64a381d8914fab1c182d697bafeaec865e7631d6202839af5a3acde69001e250',
}


# Lane name, legacy item ID, metadata, starting count, expected match.
LANES = (('orchid', 'red_flower', 1, 5, True), ('poppy', 'red_flower', 0, 5, False), ('daisy', 'red_flower', 8, 5, False),
         ('dandelion', 'yellow_flower', 0, 5, False), ('one-orchid', 'red_flower', 1, 1, False))


@dataclass(frozen=True)
class Case:
    kind: str
    release: str
    port: str
    port_sha: str
    probe_sha: str
    recipe: str
    child: str
    fixture: Path
    pack: dict[str, str]
    lanes: tuple[tuple[str, str, int, int, bool], ...] = LANES

    @property
    def stem(self):
        return f'breeder-{self.kind}'

    @property
    def schema(self):
        return f'rb-{self.stem}/v1'

    @property
    def probe(self):
        return f'rb-{self.stem}-{self.release}-srg.jar'

    @property
    def receipt(self):
        return f'{self.stem}-{self.release}-01.json'


DIFFERENCE = Case('difference', 'r63', R63, R63_SHA,
                  'b95913c2394d71e450feb6d318b8b0967a6d671b8e2d3706912099066bc48a4b',
                  'rbdifference:flower_exclusions', 'diamond', FIXTURE, DIFFERENCE_PACK)
INTERSECTION = Case('intersection', 'r64', 'resourcefulbees-1.12.2-r64-c878423b.jar',
                    'c878423b1812f3fda82ea7d803e0efd144ee2377c6c186395e7e632bba182622',
                    '68a34ac0597ea274ccb7a5735394adaf28df7679211293ff8b39edd44d897e3c',
                    'rbintersection:approved_feed', 'emerald', REPO / 'src/test/resources/breeder/intersection-packs/apiary-feed', {
    'pack.mcmeta': '9c24f2dd8d3591ec93e34fcd721b86edc1b6fb5857075e18192ed73ba00fed40',
    'data/rbintersection/recipe/approved_feed.json': '7cc9adba34361aec3cd2e0b3044a2258a2ce90a9b6043e287b1dbf616df1b27f',
    'data/rbintersection/tags/item/apiary_stock.json': '3e01f4c5d2015c53179a15e1cff5d95c1b07b2c18684e0d932ec3db167a7fc81',
    'data/rbintersection/tags/item/breeder_flowers.json': '64a381d8914fab1c182d697bafeaec865e7631d6202839af5a3acde69001e250',
})
# From systems-ffd171-r66-build-pin.json (production 7361796b).
COMPOUND = Case('compound', 'r66', 'resourcefulbees-1.12.2-r66-7b4b7fba.jar',
                '7b4b7fbad65541d4f70d2e6670be874761211637878da868362134677b507760',
                '1cadfed1bbe8c28322895c178dcc8ae687a516c479a2ebaef29d121f74b8b29a',
                'rbcompound:feed_union', 'gold_nugget', REPO / 'src/test/resources/breeder/compound-packs/feed-union', {
    'pack.mcmeta': '7c2ba03d03bc37510ab47204fce0e2f426aa0a5f065523144cf8f9aab59b248a',
    'data/rbcompound/recipe/feed_union.json': '6ff74e214382ceebd8509d6db3a211d4be4c25c0008df4053550023501109277',
    'data/rbcompound/tags/item/apiary_feed.json': '1c31244b170bb0ff53d60b699d2036f174b89ca69c1e9de570404416923b530b',
}, (('orchid', 'red_flower', 1, 5, True), ('allium', 'red_flower', 2, 5, True), ('daisy', 'red_flower', 8, 5, True),
    ('dandelion', 'yellow_flower', 0, 5, True), ('poppy', 'red_flower', 0, 5, False), ('one-orchid', 'red_flower', 1, 1, False)))
# Original cold contract names still describe the default case.
SCHEMA, PACK = DIFFERENCE.schema, DIFFERENCE.pack
PHASES = (('seed', 0), ('before', 99), ('first', 100))
ERRORS = (OSError, ValueError, KeyError, AssertionError, BadZipFile, subprocess.SubprocessError)
LIMIT = 16384


def require(ok, message):
    if not ok:
        raise ValueError(message)


def transport():
    # Reuse the already exercised stock integrated breeder transport. Do not call its R61 run/preflight/replay.
    signed = REPO / 'src/breederRepairCostSmoke'
    sys.path.insert(0, str(signed))  # its sibling `contract` import
    try:
        wire = runpy.run_path(str(signed / 'run.py'))
    finally:
        sys.path.pop(0)
    require(Path(wire['c'].__file__).resolve() == signed / 'contract.py'
            and wire['c'].MARKER == '.rb-breeder-repair-cost', 'Unexpected signed launcher contract')
    return wire


def token(item, count, damage=0):
    return f'minecraft:{item}@{damage}*{count}#~'


def parse(raw, run_id, case=DIFFERENCE):
    require(isinstance(run_id, str) and re.fullmatch(r'[0-9a-f]{32}', run_id)
            and len(raw) <= LIMIT and b'\r' not in raw and raw.endswith(b'\n'), 'Wrong run ID or trace framing')
    rows = raw.decode('ascii').split('\n')[:-1]
    lanes = case.lanes
    require(len(rows) == 3 + len(PHASES) * len(lanes) and rows[:2] == [f'{case.schema}\t{run_id}', RUNTIME],
            'Missing/wrong runtime header or incomplete/duplicate observations')
    reload = rows[2].split('\t')
    require(len(reload) == 7 and reload[0] == 'reload' and re.fullmatch(r'[1-9][0-9]{0,6}', reload[1])
            and reload[2:] == ['1', '20', '21', '1', case.recipe], 'Native /reload did not publish exactly the expected recipe')
    start = int(reload[1])
    for k, (phase, offset) in enumerate(PHASES):
        for i, (lane, flower, damage, count, matches) in enumerate(lanes):
            slots = ['-'] * 29
            commit = matches and offset == 100
            slots[1:6] = [token('coal', 1), token(flower, count - 2 if commit else count, damage), token('clay_ball', 1),
                          token('flint', 3 if commit else 4), token('prismarine_shard', 2 if commit else 3)]
            if commit:
                slots[11:13] = [token(case.child, 1), token('glass_bottle', 2)]
            fields = [phase, str(start + offset), lane, '99' if matches and offset == 99 else '0',
                      '100' if matches else '0', '0', '0', ','.join(slots)]
            require(rows[3 + k * len(lanes) + i] == '\t'.join(fields), f'Unexpected tick, timer or serialized slots: {phase}/{lane}')
    allowed = [lane[0] for lane in lanes if lane[4]]
    return {'reload_tick': start, 'before_tick': start + 99, 'commit_tick': start + 100,
            'allowed': allowed if case.kind == 'compound' else allowed[0],  # preserve signed R63/R64 witness shape
            'denied': [lane[0] for lane in lanes if not lane[4]], 'machines': len(lanes), 'slots_per_machine': 29}


def read(path, limit=LIMIT):
    with path.open('rb') as stream:
        data = stream.read(limit + 1)
    require(len(data) <= limit, f'Oversized evidence: {path.name}')
    return data


def fixture_bytes(case=DIFFERENCE):
    data = {f'{CLASS.rsplit("/", 1)[0]}/fixture/{name}': (case.fixture / name).read_bytes().replace(b'\r\n', b'\n')
            for name in case.pack}
    require(list(sha256(b).hexdigest() for b in data.values()) == list(case.pack.values()), 'Frozen fixture bytes changed')
    return data


def check_probe(path, case=DIFFERENCE):
    files = fixture_bytes(case)
    entries = {'META-INF/MANIFEST.MF', CLASS + '.class', *files}
    with ZipFile(path) as probe:
        require(set(probe.namelist()) == entries and len(probe.namelist()) == len(entries), 'Non-isolated sidecar')
        require(all(probe.read(name) == body for name, body in files.items()), 'Sidecar fixture mismatch')
        require(probe.read(CLASS + '.class')[:8] == bytes.fromhex('cafebabe00000034'), 'Expected Java 8 sidecar')


def java_array(values):
    return '{' + ', '.join(map(json.dumps, values)) + '}'


def probe_source(folder, case):
    source = HERE / f'java/{CLASS}.java'
    if case is DIFFERENCE:
        return source  # byte-for-byte rebuild of the original R63 probe
    require(case is INTERSECTION or case is COMPOUND, 'Unknown stock breeder case')
    template = source.read_text(encoding='utf-8')
    require(sha256(template.encode('utf-8')).hexdigest() == '294087b7ced438a798ee776a9f2e2956ff64bbac21663fafb0b877c88f3173c0',
            'The signed five-lane Java source changed')
    # Bind only case literals and (for compound) seed slots. The hooks and observer stay unmodified.
    old_ns, old_id = DIFFERENCE.recipe.split(':')
    ns, recipe_id = case.recipe.split(':')
    literals = {
        f'"{old_ns}", "{old_id}"': f'"{ns}", "{recipe_id}"',
        '"datapacks/flower-exclusions"': f'"datapacks/{case.fixture.name}"',
        '"rbbreederdifference"': f'"rbbreeder{case.kind}"',
        '"RB Breeder Difference Probe"': f'"RB Breeder {case.kind.title()} Probe"',
    }
    if case is INTERSECTION:
        literals.update({f'"{old}"': f'"{new}"' for old, new in zip(DIFFERENCE.pack, case.pack, strict=True) if old != new})
    else:
        lanes = case.lanes
        require(all(lane[1] in ('red_flower', 'yellow_flower') for lane in lanes), 'Unsupported compound seed item')
        literals.update({
            '{"pack.mcmeta", "data/rbdifference/recipe/flower_exclusions.json",\n'
            '            "data/rbdifference/tags/item/feeds.json", "data/rbdifference/tags/item/excluded_feeds.json"}': java_array(case.pack),
            '{"orchid", "poppy", "daisy", "dandelion", "one-orchid"}': java_array(lane[0] for lane in lanes),
            'private static final int[] METADATA = {1, 0, 8, 0, 1};': (
                f'private static final int[] METADATA = {java_array(lane[2] for lane in lanes)};\n'
                f'    private static final int[] COUNTS = {java_array(lane[3] for lane in lanes)};\n'
                f'    private static final boolean[] YELLOW = {java_array(lane[1] == "yellow_flower" for lane in lanes)};'
            ),
            'i == 3 ? Blocks.YELLOW_FLOWER : Blocks.RED_FLOWER, i == 4 ? 1 : 5, METADATA[i]':
                'YELLOW[i] ? Blocks.YELLOW_FLOWER : Blocks.RED_FLOWER, COUNTS[i], METADATA[i]',
        })
    for old, new in literals.items():
        require(template.count(old) == 1, f'Unexpected probe binding: {old}')
        template = template.replace(old, new)
    template = template.replace(DIFFERENCE.stem, case.stem).replace('[breeder difference]', f'[breeder {case.kind}]')
    derived = folder / source.name
    derived.write_text(template, encoding='utf-8', newline='\n')
    return derived


def build(args, wire, case=DIFFERENCE):
    port = wire['pin'](wire['INPUTS'] / case.port, case.port_sha)
    mapping = wire['pin'](args.mapping, wire['MAPPING_SHA'])
    cache = args.gradle_home.resolve(strict=True)
    mapped_id = wire['MAPPED']
    mapped = wire['pin'](cache / 'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge'
                         / mapped_id / f'forge-{mapped_id}.jar', wire['MAPPED_SHA'])
    stock = wire['STOCK']
    deps = [mapped, port]
    for three in ('com.google.code.gson/gson/2.8.0', 'com.google.guava/guava/21.0', 'com.mojang/authlib/1.5.25',
                  'net.minecraft/launchwrapper/1.12', 'org.apache.logging.log4j/log4j-api/2.15.0', 'io.netty/netty-all/4.1.9.Final'):
        _, lib, ver = three.split('/')
        deps.append(stock['cached_jar'](cache, three, f'{lib}-{ver}.jar'))
    special = wire['pin'](stock['cached_jar'](cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'), wire['SPECIAL_SHA'])
    output = wire['INPUTS'].resolve(strict=True) / case.probe
    with workspace() as tools:
        require('version "1.8.0_202"' in tools.java(args.java_home, '-version'), 'Use cached Java 8u202')
        temp = tools.wd
        classes = temp / 'classes'
        classes.mkdir()
        tools.javac(args.java_home, '-source', '8', '-target', '8', '-cp', cp(deps), '-d', classes, probe_source(temp, case))
        binary, srg, result = (temp / name for name in ('mcp.jar', 'remapped.jar', 'probe.jar'))
        wire['archive'](binary, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        tools.java(args.java_home, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
                   '--live', '-i', binary, '-o', srg, '-m', mapping)
        with ZipFile(srg) as archive:
            data = {name: archive.read(name) for name in archive.namelist() if name.endswith('.class')}
        wire['archive'](result, data | fixture_bytes(case) | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
        check_probe(result, case)
        code = tools.run([args.java_home / 'bin/javap.exe', *(f'-J{x}' for x in tools.vm), '-classpath', result, '-c', '-p', CLASS.replace('/', '.')])
        require(all(symbol in code for symbol in ('String /reload', 'ICommandManager.func_71556_a:',
                    'World.func_82737_E:', 'TileBreeder.func_189515_b:', 'Minecraft.func_71400_g:'))
                and not any(symbol in code for symbol in ('TileBreeder.func_73660_a:', 'BreederRecipes.prepare:',
                    'BreederRecipes.publish:', 'java/lang/System.exit:')), 'Unexpected SRG call targets')
        digest = stock['sha'](result, 'sha256')
        require(digest == case.probe_sha, f'Unexpected reproducible SRG sidecar SHA-256: got {digest}')
        if not args.check_only:
            if output.exists():
                require(stock['sha'](output, 'sha256') == digest and not output.is_symlink(), 'Refusing to replace another artifact')
            else:
                wire['LEASE']['publish'](temp, output, result.read_bytes())
        print(f'{digest}  {"SRG build check only" if args.check_only else output}')
    return 0


def hashes(wire, case=DIFFERENCE):
    return {'port_jar': case.port_sha, 'ffd_jar': wire['STOCK']['FFD_SHA256'],
            'probe_jar': case.probe_sha, 'installer': wire['LEASE']['FORGE_SHA']}


def preflight(args, wire, case=DIFFERENCE):
    archive = ROOT.resolve(strict=True) / 'inputs'
    scratch = ROOT.resolve(strict=True) / 'run'
    require(scratch.resolve(strict=True) == scratch and scratch.is_dir(), 'Use canonical validation run directory')
    require(re.fullmatch(r'[0-9a-f]{64}', case.probe_sha), 'Sidecar has not been frozen')
    pins = hashes(wire, case)
    paths = {'port_jar': archive / case.port, 'ffd_jar': wire['FFD'], 'probe_jar': archive / case.probe, 'installer': wire['INSTALLER']}
    paths = {k: wire['pin'](v, pins[k]) for k, v in paths.items()}
    paths.update(java=(args.java_home / 'bin/java.exe').resolve(strict=True), gradle_home=args.gradle_home.resolve(strict=True))
    require(all(not path.is_relative_to(scratch) for path in paths.values()) and paths['port_jar'].parent == archive
            and paths['probe_jar'].parent == archive, 'All runtime inputs must be outside the slot; use archived JARs')
    check_probe(paths['probe_jar'], case)
    with ZipFile(paths['port_jar']) as port:
        base = 'com/teamresourceful/resourcefulbees/breeder/'
        require(f'neoforge:{case.kind}'.encode('ascii') in port.read(base + 'BreederRecipeData.class')
                and b'func_73660_a' in port.read(base + 'TileBreeder.class') and CLASS + '.class' not in port.namelist(),
                f'Not the {case.release.upper()} stock SRG decoder/tile for {case.kind}')
    with workspace() as temp:
        require('version "1.8.0_202"' in temp.java(args.java_home, '-version'), 'Use cached Java 8u202')
        wire['STOCK']['organize'](paths['gradle_home'], paths['installer'], temp.wd / 'not-a-game-profile')
    return scratch, paths, pins | {'java': wire['STOCK']['sha'](paths['java'], 'sha256')}


def filename(receipt):
    return receipt.with_name(receipt.stem + '-world-ticks.tsv')


def run(args, wire, case=DIFFERENCE):
    scratch, paths, pins = preflight(args, wire, case)
    lease, slot = wire['LEASE'], wire['SLOT']
    receipt = slot['receipt_directory'](scratch, None).resolve(strict=True) / (args.receipt_name or case.receipt)
    recorded = filename(receipt)
    require(all(not path.exists() and not path.is_symlink() for path in (receipt, recorded)), 'New receipt name required')
    root, identity = slot['reserve_runtime'](scratch)
    proof = dict(schema=case.schema, release=case.release, run_id=uuid4().hex, sha256=pins,
                 inputs={k: str(v) for k, v in paths.items()}, passed=False, launch_attempted=False,
                 exit_code=None, child_exit_confirmed=False, error=None)
    published = False
    try:
        try:
            wire['launch'](root, paths, proof)
        except ERRORS + (KeyboardInterrupt,) as problem:
            proof['error'] = f'{type(problem).__name__}: {problem}'
        proof['desktop_witness'] = slot['log_tail'](root / 'desktop.txt')
        proof['child_exit_confirmed'] = lease['exit_witness'](proof['exit_code'], proof['desktop_witness'])
        if proof['child_exit_confirmed']:
            try:
                profile = root / 'client'
                raw = read(profile / f'{case.stem}.tsv')
                lease['publish'](root, recorded, raw)
                proof['trace'] = {'file': recorded.name, 'sha256': sha256(raw).hexdigest()}
                marker = read(profile / f'{case.stem}-result.txt', 128).decode('ascii')
                proof['verdict'] = marker.removesuffix('\n')
                require(proof['exit_code'] == 0 and marker == f"COMPLETE\t{proof['run_id']}\n", 'No successful recorder completion')
                proof['witness'] = parse(raw, proof['run_id'], case)
                for key in pins:
                    wire['pin'](paths[key], pins[key])
                for key, name in wire['STAGED'].items():
                    wire['pin'](profile / 'mods' / name, pins[key])
                require(sorted(p.relative_to(profile / 'mods').as_posix() for p in (profile / 'mods').rglob('*.jar'))
                        == sorted(wire['STAGED'].values()), 'Unexpected staged mod')
                pack = profile / 'saves' / f'rb112-{case.stem}' / 'datapacks' / case.fixture.name
                require({p.relative_to(pack).as_posix() for p in pack.rglob('*') if p.is_file()} == set(case.pack), 'Wrong world pack files')
                for name, digest in case.pack.items():
                    wire['pin'](pack / name, digest)
                proof['world_pack'] = case.pack
                proof['inputs_unchanged'] = True
                proof['passed'] = proof['error'] is None
            except ERRORS as problem:
                proof['error'] = proof['error'] or f'{type(problem).__name__}: {problem}'
        if not proof['passed']:
            proof['error'] = proof['error'] or 'Private JVM exit not confirmed'
            proof['client_log_tail'] = slot['log_tail'](root / 'client.log', 20000)
        proof['runtime'] = str(root)
        proof['disposition'] = 'discard_after_receipt' if lease['may_discard'](proof, True) else 'retain'
        lease['publish'](root, receipt, (json.dumps(proof, indent=2) + '\n').encode('utf-8'))
        published = True
    finally:
        if lease['may_discard'](proof, published):
            slot['discard_runtime'](scratch, root, identity)
        else:
            print(f'Retained for inspection: {root}', file=sys.stderr)
    print(f'{"PASS" if proof["passed"] else "FAIL"}: {receipt}')
    return 0 if proof['passed'] else 1


def replay(proof, raw, recorded, pins, exit_witness, case=DIFFERENCE):
    require(isinstance(proof, dict) and proof.get('schema') == case.schema and proof.get('release') == case.release
            and all(proof.get(key) is True for key in ('passed', 'launch_attempted', 'child_exit_confirmed', 'inputs_unchanged'))
            and type(proof.get('exit_code')) is int and proof['exit_code'] == 0 and proof.get('error') is None
            and proof.get('verdict') == f"COMPLETE\t{proof.get('run_id')}" and proof.get('disposition') == 'discard_after_receipt'
            and isinstance(proof.get('desktop_witness'), str) and exit_witness(0, proof['desktop_witness']), f'Not a clean {case.release.upper()} one-JVM receipt')
    require(isinstance(proof.get('sha256'), dict) and all(proof['sha256'].get(key) == value for key, value in pins.items())
            and proof.get('world_pack') == case.pack, 'Archived input or world pack pins differ')
    require(proof.get('trace') == {'file': recorded, 'sha256': sha256(raw).hexdigest()}, 'Trace filename/digest mismatch')
    witness = parse(raw, proof.get('run_id'), case)
    require(witness == proof.get('witness'), 'Witness differs from the raw tick trace')
    return witness


def main():
    wire = transport()
    cli = argparse.ArgumentParser(description=__doc__)
    cases = cli.add_mutually_exclusive_group()
    cases.add_argument('--intersection', action='store_true', help='use the pinned R64 intersection case (default: signed R63 difference)')
    cases.add_argument('--compound', action='store_true', help='use the pinned R66 six-lane compound case')
    subs = cli.add_subparsers(dest='command', required=True)
    build_cmd, pre, live, verify = (subs.add_parser(name) for name in ('build', 'preflight', 'run', 'verify'))
    for sub in (build_cmd, pre, live):
        sub.add_argument('--java-home', type=Path, default=wire['JAVA'])
        sub.add_argument('--gradle-home', type=Path, default=wire['CACHE'])
    build_cmd.add_argument('--check-only', action='store_true')
    build_cmd.add_argument('--mapping', type=Path, default=wire['MAPPING'])
    live.add_argument('--receipt-name', type=wire['LEASE']['receipt_name'])
    verify.add_argument('--receipt', type=Path)
    args = cli.parse_args()
    case = COMPOUND if args.compound else INTERSECTION if args.intersection else DIFFERENCE
    try:
        if args.command == 'build':
            return build(args, wire, case)
        if args.command == 'preflight':
            preflight(args, wire, case)
            print(f'PINNED_INPUTS_OK_NOT_LAUNCHED port={case.port_sha} probe={case.probe_sha}')
            return 0
        if args.command == 'run':
            return run(args, wire, case)
        receipt = (args.receipt or ROOT / 'receipts' / case.receipt).resolve(strict=True)
        recorded = filename(receipt)
        witness = replay(json.loads(read(receipt, 65536)), read(recorded), recorded.name, hashes(wire, case), wire['LEASE']['exit_witness'], case)
        print(f'PASS_REPLAY: {receipt} {json.dumps(witness)}')
        return 0
    except ERRORS as problem:
        cli.exit(1, f'{type(problem).__name__}: {problem}\n')


if __name__ == '__main__':
    raise SystemExit(main())
