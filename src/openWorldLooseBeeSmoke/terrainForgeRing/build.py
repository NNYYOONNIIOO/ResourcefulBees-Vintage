"""Offline Java 8 pack/check of the frozen outer ring and its exact SRG admission guard."""

import argparse
from io import BytesIO
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from zipfile import BadZipFile, ZIP_DEFLATED, ZipFile, ZipInfo

import ring_runner as ring
import native_check

HERE = Path(__file__).resolve().parent
TERRAIN = HERE.parent / 'terrainForge'
PACKAGE = ring.BASE['PACKAGE']
BLIND_SOURCE = TERRAIN / 'java' / ring.PREFIX / 'BlindTerrain.java'
BLIND_SOURCE_SHA = '464517667dc2203a0b92a74bd1b7c7ae2e170172a93653c7b3f234e3cc14831c'
NATIVE_SOURCE = BLIND_SOURCE.with_name('NativeSurface.java')
NATIVE_SOURCE_SHA = '96ce53c5938c84dda5104a7963b1644f34ca8ba846b0725fa5a058eb68649038'
MAPPING_SHA = 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
MAPPING = ring.VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg'
SCRATCH = runpy.run_path(str(HERE.parent / 'offline/check_java.py'))['owned_scratch']
NAME = 'rb-open-world-loose-bee-ring-forge-geometry-v2.jar'


def replace_once(text, old, new):
    ring.need(text.count(old) == 1, f'Base source drift at {old!r}')
    return text.replace(old, new)


def selector(raw):
    raw = raw.replace(b'\r\n', b'\n')
    ring.need(ring.REF['sha'](raw) == BLIND_SOURCE_SHA, 'Base BlindTerrain source differs from the reviewed fixture')
    text = raw.decode('utf-8')
    text = replace_once(text, 'import java.util.ArrayList;\nimport java.util.Comparator;\nimport java.util.List;\n', '')
    text = replace_once(text, 'root.addProperty("schema", "rb-open-world-loose-bee-terrain/v1");',
                        f'root.addProperty("schema", "{ring.RING["TERRAIN_SCHEMA"]}");\n'
                        '        root.addProperty("frame_sha256", RingFrame.SHA);')
    text = replace_once(text, 'for (int[] candidate : lattice()) {', 'for (int[] candidate : RingFrame.centers()) {')
    start = text.index('    private static List<int[]> lattice() {')
    end = text.index('    // Scan the actual column', start)
    return text[:start] + text[end:]


def native_surface(raw):
    raw = raw.replace(b'\r\n', b'\n')
    ring.need(ring.REF['sha'](raw) == NATIVE_SOURCE_SHA, 'Base NativeSurface source differs from the reviewed fixture')
    text = raw.decode('utf-8')
    text = replace_once(text, 'Chunk chunk = chunk(x, z);\n        int y =',
                        'Chunk chunk = chunk(x, z, true);\n        int y =')
    text = replace_once(text, 'Chunk chunk = chunk(x, z);\n        return',
                        'Chunk chunk = chunk(x, z, false);\n        return')
    text = replace_once(text, 'private Chunk chunk(int x, int z) {', 'private Chunk chunk(int x, int z, boolean center) {')
    text = replace_once(text, 'Math.abs(cx) <= 23 && Math.abs(cz) <= 23', 'RingFrame.includes(x, z, center)')
    return replace_once(text, 'requested.size() <= 645', 'requested.size() <= RingFrame.chunkLimit()')


def base_payload(path):
    ring.need(ring.sha(path) == ring.BASE_SHA, 'Use the audited, unmodified Forge terrain SRG probe as base')
    with ZipFile(path) as jar:
        entries = ring.payload(jar)
    pins = ring.UNCHANGED | {ring.NATIVE_READER: ring.BASE_NATIVE_READER_SHA}
    ring.need(entries.keys() == {*pins, ring.SELECTOR}
              and all(ring.REF['sha'](entries[name]) == digest for name, digest in pins.items()),
              'Unexpected base probe contents')
    return entries


def pack(entries):
    output = BytesIO()
    with ZipFile(output, 'w') as jar:
        for name in sorted(entries):
            header = ZipInfo(name, date_time=(2000, 1, 1, 0, 0, 0))
            header.create_system = 0
            jar.writestr(header, entries[name], compress_type=ZIP_DEFLATED, compresslevel=9)
    return output.getvalue()


def check_synthetic(log):
    cases = {}
    for line in log.splitlines():
        name, raw = line.split(b'\t', 1)
        ring.need(name not in cases, 'Repeated offline fixture label')
        cases[name] = ring.RING['check_terrain'](raw, 'forge', ring.RING['parse_frame'](ring.frame_bytes()))
    ring.need(cases.keys() == {b'first', b'boundary', b'exhausted'}, 'Incomplete selector fixture matrix')
    for label, count, xyz in ((b'first', 1, [0, 64, -320]), (b'boundary', 4, [0, 64, 320]), (b'exhausted', 40, None)):
        result = cases[label]
        ring.need(result['candidate_count'] == count and result['column_count'] == 52 * count
                  and result.get('anchor') == xyz and result['status'] == ('ANCHOR_READY' if xyz is not None else 'UNAVAILABLE'),
                  f'Unexpected synthetic ring {label!r}: {result}')
        if xyz is not None:
            ring.need(result['survey'] == {'cells': 52, 'focal_cells': 39}, 'Synthetic selector accepted the wrong coverage')
    return [label.decode('ascii') for label in cases]


def build(args):
    entries = base_payload(args.base_probe)
    engine = ring.BASE['HEADLESS']['server_classpath'](args.gradle_home, args.base_probe)
    vanilla = engine[2]  # The exact pinned server supplies the Gson ABI; no server class is run.
    links = [path for path in engine if path.name.startswith(('launchwrapper-', 'log4j-'))]
    cache = args.gradle_home / 'caches/forge_gradle'
    mapped = cache / f'minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar'
    version = MAPPED.split('_', 1)[0]
    srg_forge = mapped.parent.parent / version / f'forge-{version}-srg.jar'
    remapper = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    java, javac, javap = (args.jdk / 'bin' / (name + '.exe') for name in ('java', 'javac', 'javap'))
    for path in (java, javac, javap, mapped, srg_forge, remapper, args.mapping):
        ring.BASE['regular'](path)
    if args.jar_out is not None:
        path = args.jar_out
        ring.need(path.is_absolute() and path.parent == ring.VALIDATION / 'tools' and path.name == NAME
                  and path.parent.resolve(strict=True) == path.parent and not path.exists() and not path.is_symlink(),
                  'Export only a new ring JAR at the exact name under validation tools/')
    with SCRATCH() as root:
        env = {key: value for key, value in os.environ.items() if key.upper() not in
               {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
        env.update(TMP=str(root), TEMP=str(root), TMPDIR=str(root))
        vm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={root}', f'-Duser.home={root}']
        javm = ['-J' + option for option in vm]

        def checked(*command):
            child = subprocess.run([str(item) for item in command], cwd=root, env=env, stdin=subprocess.DEVNULL,
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=90)
            ring.need(child.returncode == 0, child.stderr.decode(encoding='utf-8', errors='replace')[-4000:])
            return child.stdout, child.stderr

        out, err = checked(javac, *javm, '-version')
        ring.need(b'javac 1.8.' in (out + err), 'Use the already installed JDK 8')
        classes, tests = root / 'classes', root / 'tests'
        classes.mkdir()
        tests.mkdir()
        src = root / 'BlindTerrain.java'
        src.write_text(selector(BLIND_SOURCE.read_bytes()), encoding='utf-8', newline='\n')
        native_src = root / 'NativeSurface.java'
        native_src.write_text(native_surface(NATIVE_SOURCE.read_bytes()), encoding='utf-8', newline='\n')
        mapping_bytes = args.mapping.read_bytes().replace(b'\r\n', b'\n')
        ring.need(ring.REF['sha'](mapping_bytes) == MAPPING_SHA, 'Expected the frozen MCP-to-SRG mapping')
        mapping = root / 'mcp-to-srg.tsrg'
        mapping.write_bytes(mapping_bytes)
        javac_flags = ['-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8']

        def cp(paths):
            return os.pathsep.join(map(str, paths))

        compile_cp = [mapped, *engine[2:]]
        checked(javac, *javm, *javac_flags, '-cp', cp(compile_cp), '-d', classes,
                src, native_src, HERE / 'RingFrame.java')
        mapped_reader, srg_reader = root / 'native-mapped.jar', root / 'native-srg.jar'
        column_access = ring.PREFIX + 'NativeSurface$ColumnAccess.class'
        mapped_reader.write_bytes(pack({name: (classes / name).read_bytes() for name in (ring.NATIVE_READER, column_access)}))
        checked(java, *vm, '-cp', cp([remapper, *compile_cp]), 'net.md_5.specialsource.SpecialSource',
                '--in-jar', mapped_reader, '--out-jar', srg_reader, '--srg-in', mapping, '--live')
        with ZipFile(srg_reader) as jar:
            patched = ring.payload(jar)
        ring.need(patched.keys() == {ring.NATIVE_READER, column_access}, 'Unexpected SRG reader outputs')
        entries[ring.NATIVE_READER] = patched[ring.NATIVE_READER]
        for name in (ring.SELECTOR, ring.PARAMETERS, ring.FRAME_STATE):
            entries[name] = (classes / name).read_bytes()
        entries[ring.FRAME_RESOURCE] = ring.frame_bytes()
        artifact = pack(entries)
        jar = root / NAME
        jar.write_bytes(artifact)
        ring.check_probe(jar)
        links = os.pathsep.join(map(str, [jar, vanilla, *links]))
        # Use the existing three-lane Java fixture; only its terminal count and resource check differ.
        fixture_file = root / 'BlindTerrainCases.java'
        fixture = (TERRAIN / 'offline/BlindTerrainCases.java').read_text(encoding='utf-8')
        fixture = replace_once(fixture, 'emit("exhausted", 81);', 'emit("exhausted", 40);')
        fixture = replace_once(fixture, 'Class<?> wrapped = Class.forName(name, false, launch);',
                               'Class<?> wrapped = Class.forName(name, false, launch);\n'
                               '            verify(launch.findResource(RingFrame.RESOURCE) != null, "LaunchWrapper must see the ring resource");')
        fixture_file.write_text(fixture, encoding='utf-8', newline='\n')
        checked(javac, *javm, *javac_flags, '-cp', links, '-d', tests, fixture_file)
        stdout, _ = checked(java, *vm, '-cp', str(tests) + os.pathsep + links, PACKAGE + '.BlindTerrainCases', jar)
        cases = check_synthetic(stdout)
        geometry = native_check.run(root, args.base_probe, jar, engine, srg_forge, java, javac, javap, vm, javm, javac_flags, checked)
    if args.jar_out is not None:
        with args.jar_out.open('xb') as output:
            output.write(artifact)
    return dict(status='RING_GEOMETRY_CHECKED_NOT_LAUNCHED', base_probe_sha256=ring.BASE_SHA, frame_sha256=ring.FRAME_SHA,
                probe_sha256=ring.REF['sha'](artifact), synthetic_cases=cases, native_geometry=geometry,
                jar_out=str(args.jar_out) if args.jar_out is not None else None)


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    for key in ('jdk', 'gradle-home', 'base-probe'):
        cli.add_argument('--' + key, type=Path, required=True)
    cli.add_argument('--mapping', type=Path, default=MAPPING)
    cli.add_argument('--jar-out', type=Path)
    args = cli.parse_args(argv)
    try:
        print(json.dumps(build(args), indent=2))
    except (ValueError, OSError, KeyError, BadZipFile, subprocess.SubprocessError) as error:
        cli.exit(2, f'Forge ring offline build rejected: {error}\n')
    return 0


if __name__ == '__main__':
    sys.exit(main())
