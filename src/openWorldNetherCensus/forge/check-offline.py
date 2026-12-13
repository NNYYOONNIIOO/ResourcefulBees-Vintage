#!/usr/bin/env python3
"""Javac, SpecialSource, native ABI inspection and optional scout-plan replay; never launches Forge."""

import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

import census_contract as c
import verify as v


HERE = Path(__file__).resolve().parent
RUNNER = runpy.run_path(str(HERE / 'run-census.py'))
FORGE = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
FFD = '9983436_mapped_snapshot_20171003-1.12'
HOST_ABI = ('net/minecraft/world/gen/ChunkProviderServer.class', 'net/minecraft/world/chunk/Chunk.class')


def check(args):
    parent = v.checked_root(RUNNER['VALIDATION'] / 'tmp')
    root = Path(tempfile.mkdtemp(prefix='nether-census-forge-offline-', dir=parent))
    print(f'Offline scratch: {root}', flush=True)
    classes, checks = root / 'classes', root / 'checks'
    classes.mkdir()
    checks.mkdir()
    jdk, gradle, build, port = (getattr(args, k).resolve(strict=True) for k in ('jdk', 'gradle_home', 'build', 'port_jar'))
    cache = gradle / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{FORGE}/forge-{FORGE}.jar'
    mapped_ffd = (cache / f'deobf_dependencies/curse/maven/farmers-future-delight-1637097/{FFD}'
                  / f'farmers-future-delight-1637097-{FFD}.jar')
    official_ffd = RUNNER['VALIDATION'] / v.FFD
    v.pinned(official_ffd, RUNNER['PINNED_ENGINE']['ffd'])
    tool = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    mapping = build / 'createMcpToSrg/output.tsrg'
    deps = RUNNER['HEADLESS']['server_classpath'](gradle, forge)[2:]
    asm, = (p for p in deps if p.name == 'asm-debug-all-5.2.jar')
    gson = deps[0]  # Stock 1.12.2 server bundles Gson; no engine classes are loaded.
    classpath = [build / 'classes/java/main', forge, mapped_ffd, *deps]
    exe = '.exe' if os.name == 'nt' else ''
    java, javac = (jdk / f'bin/{name}{exe}' for name in ('java', 'javac'))
    for path in (java, javac, tool, mapping, *classpath):
        path.resolve(strict=True)
    env = {k: val for k, val in os.environ.items() if k.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update({key: str(root) for key in ('TMP', 'TEMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA')})
    opts = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']

    def call(*command):
        subprocess.run(list(map(str, command)), cwd=root, env=env, check=True, timeout=180)

    def path_list(paths):
        return os.pathsep.join(map(str, paths))

    def compile_to(out, cp, sources):
        call(javac, *('-J' + o for o in opts), '-encoding', 'UTF-8', '-source', '8', '-target', '8',
             '-cp', path_list(cp), '-d', out, *sources)

    def remap(src, dst):
        call(java, *opts, '-cp', path_list([tool, *classpath]), 'net.md_5.specialsource.SpecialSource',
             '--in-jar', src, '--out-jar', dst, '--srg-in', mapping, '--live')

    sources = sorted((HERE / 'java').rglob('*.java')) + sorted((c.SCOUT_ROOT / 'java').rglob('*.java'))
    compile_to(classes, classpath, sources)
    print('PASS Java 8 compile (cached Forge 2859 + FFD 9983436 MCP)', flush=True)
    mcp, srg = root / 'census-mcp.jar', root / 'census-srg.jar'
    with ZipFile(mcp, 'x', ZIP_DEFLATED) as jar:
        jar.writestr('META-INF/MANIFEST.MF', f'Manifest-Version: 1.0\r\nPremain-Class: {c.AGENT}\r\n\r\n')
        for cls in sorted(classes.rglob('*.class')):
            jar.write(cls, cls.relative_to(classes).as_posix())
    remap(mcp, srg)
    RUNNER['check_probe'](srg)
    try:
        RUNNER['check_probe'](mcp)
    except ValueError as error:
        v.require('not the development jar' in str(error), 'Wrong MCP variant rejection')
    else:
        raise ValueError('The development JAR passed the SRG release gate')
    print('PASS SRG probe gate; development JAR rejected', flush=True)

    host, host_srg = root / 'forge-abi-mcp.jar', root / 'forge-abi-srg.jar'
    with ZipFile(forge) as source, ZipFile(host, 'x', ZIP_DEFLATED) as jar:
        for name in HOST_ABI:
            jar.writestr(name, source.read(name))
    remap(host, host_srg)
    compile_to(checks, [srg, gson, asm], sorted((HERE / 'offline').glob('*.java')))
    cp = path_list([checks, srg, gson, asm])
    call(java, *opts, '-cp', cp, c.PACKAGE + '.launch.NetherCensusAbiCheck', host_srg, port, official_ffd)
    protocol_check = c.PACKAGE + '.CensusPlanOfflineCheck'

    def check_protocol(path, pin, *, seed=None, reject=None):
        test = subprocess.run([str(java), *opts, '-cp', cp, protocol_check, str(path), pin], cwd=root, env=env,
                              capture_output=True, timeout=30)
        if reject is None:
            v.require(test.returncode == 0 and test.stdout.strip() == str(seed).encode('ascii'),
                      f'Java rejected or misread frozen world seed {seed}: {test.stderr!r}')
        else:
            v.require(test.returncode != 0 and reject in test.stderr, f'Java did not reject {path.name}: {test.stderr!r}')

    for seed, pin in c.PROTOCOL_PINS.items():
        protocol = c.protocol_bytes(seed)
        path = root / f'protocol-seed-{seed}.json'
        path.write_bytes(protocol)
        check_protocol(path, pin, seed=seed)
        check_protocol(path, c.protocol_pin(0 if seed == c.PILOT_SEED else c.PILOT_SEED),
                       reject=b'Wrong frozen Nether protocol SHA-256')
    seed0 = c.protocol_bytes(0)
    changed = root / 'protocol-changed-draw.json'
    edited = seed0.replace(b'"draw_count": 128', b'"draw_count": 127')
    changed.write_bytes(edited)
    check_protocol(changed, c.sha(edited), reject=b'differs from the pilot outside world_seed')
    changed = root / 'protocol-unknown-seed.json'
    edited = seed0.replace(b'"world_seed": 0', b'"world_seed": 1')
    changed.write_bytes(edited)
    check_protocol(changed, c.sha(edited), reject=b'Missing a pre-frozen Nether world seed')
    print('PASS Java protocol: pilot and both frozen seeds, wrong SHA/changed rules/unfrozen seed rejected', flush=True)
    if args.scout_raw:
        raw_path = args.scout_raw.resolve(strict=True)
        raw = json.loads(raw_path.read_bytes())
        call(java, *opts, '-cp', cp, protocol_check, v.PROTOCOL, c.PROTOCOL_SHA256, raw_path)
        plan = (root / 'nether-census.plan.json').read_bytes()
        targets, requests, _ = c.validate_plan(v.load_protocol(), raw['run_id'], dict(
            plan_sha256=v.sha(plan), frame_chunks=len(raw['frame']), xyz_queries=raw['xyz_queries']), plan)
        print(f'PASS archived scout frame replay: {len(raw["frame"])} eligible, {len(targets)} targets, {len(requests)} requests; no census')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('jdk', 'gradle-home', 'build', 'port-jar'):
        parser.add_argument('--' + flag, required=True, type=Path)
    parser.add_argument('--scout-raw', type=Path, help='Optional previously archived raw scout for offline draw replay only')
    check(parser.parse_args())
