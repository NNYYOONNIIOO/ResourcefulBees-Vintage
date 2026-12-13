"""Fixed 26.3 outer-ring terrain sidecar; reuse the frozen native scout and guarded runner."""

import argparse
from io import BytesIO
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
BASE = HERE.parent / 'terrainReference'
BASE_RUNNER_SHA = 'e01913a724a58781390eabb599f70c358a4c1b96b41659c44484773c452be987'
SELECTOR_SHA = '20ef94984dcff4a745d3a85cbb5daaa397320e6e045d769964ec95a360dbccc9'
BASE_PROBE_SHA = '1706970dcde2360d306e63785a2db9402db5148b100f7d536e81665bd0a609e8'
PROBE_SHA = 'c3c66ebba16226335acbacf91c81efcac08ee4f8ba832e4fb9b2298b5508e753'
NAME = 'rb26-open-world-loose-bee-ring-terrain.jar'
RECEIPT_SCHEMA = 'rb26-open-world-loose-bee-ring-terrain-receipt/v1'
FRAME_RESOURCE = 'META-INF/rb-loose-bee-outer-ring.json'
RING = runpy.run_path(str(HERE.parent / 'windowNavigation/outer_ring.py'))
V = RING['REF']
need, sha = V['need'], V['sha']
FRAME_SHA = RING['FRAME_SHA']


def pinned_source(path, expected):
    raw = path.read_bytes().replace(b'\r\n', b'\n')
    need(sha(raw) == expected, f'Frozen source changed: {path}')
    return raw.decode('utf-8')


def load_base():
    path = BASE / 'run.py'
    pinned_source(path, BASE_RUNNER_SHA)
    return runpy.run_path(str(path))


ORIGINAL = load_base()
WORK, PACKAGE = ORIGINAL['WORK'], ORIGINAL['PACKAGE']
BASE_PROBE = WORK / 'tools' / ORIGINAL['NAME']
PROBE = WORK / 'tools' / NAME
SELECTOR = {PACKAGE + name + '.class' for name in ('BlindTerrain', 'BlindTerrain$Survey')}


def frame():
    raw = V['read'](RING['FRAME_PATH'], 8192)
    return raw, RING['parse_frame'](raw)


def replace_once(text, old, new):
    need(text.count(old) == 1, f'Frozen selector changed at {old!r}')
    return text.replace(old, new)


def ring_selector(source, parsed):
    need(sha(source.encode('utf-8')) == SELECTOR_SHA, 'Use the reviewed original selector only')
    centers = parsed['centers_xz']
    need(len(centers) == 40, 'Wrong frozen ring size')
    points = ',\n                '.join(f'new Xz({x}, {z})' for x, z in centers)
    source = replace_once(source, 'import java.util.Comparator;\n', '')
    source = replace_once(source, f'"{V["TERRAIN"]}"', f'"{RING["TERRAIN_SCHEMA"]}"')
    source = replace_once(source, '"protocol_sha256", PROTOCOL, "artifacts", artifacts, "candidates", candidates);',
                          f'"protocol_sha256", PROTOCOL, "frame_sha256", "{FRAME_SHA}",\n'
                          '                    "artifacts", artifacts, "candidates", candidates);')
    old_start = source.index('    private static List<Xz> candidates() {')
    old_end = source.index('    private static List<Xz> offsets() {', old_start)
    source = (source[:old_start] + '    private static List<Xz> candidates() {\n'
              f'        return List.of(\n                {points});\n    }}\n\n' + source[old_end:])
    return replace_once(source, 'CANDIDATES.size() == 81', 'CANDIDATES.size() == 40')


def pack(entries):
    buffer = BytesIO()
    with ZipFile(buffer, 'w') as jar:
        for name, content in sorted(entries.items()):
            header = ZipInfo(name, date_time=(2000, 1, 1, 0, 0, 0))
            header.create_system = 0
            jar.writestr(header, content)  # Stored, deterministic across deflate implementations.
    return buffer.getvalue()


def base_payload():
    raw = ORIGINAL['raw_file'](BASE_PROBE, 1024 * 1024)
    need(sha(raw) == BASE_PROBE_SHA, 'Original 81-point source-rebuild probe SHA differs')
    ORIGINAL['jar_metadata'](BytesIO(raw))
    with ZipFile(BytesIO(raw)) as jar:
        return {entry.filename: jar.read(entry) for entry in jar.infolist() if not entry.is_dir()}


def jar_metadata(archive):
    need(sha(archive.getvalue()) == PROBE_SHA, 'Expected only the fixed 26.3 outer-ring probe')
    with ZipFile(archive) as jar:
        need(jar.read(FRAME_RESOURCE) == frame()[0], 'Outer-ring resource differs from the frozen frame')


def check_terrain(raw):
    return RING['check_terrain'](raw, 'reference', frame()[1])


def fixture_checks(tmp):
    first, exhausted = (check_terrain(ORIGINAL['raw_file'](tmp / f'fixture-{name}.json', V['MAX_SCOUT_BYTES']))
                        for name in ('first', 'exhausted'))
    need(first['status'] == 'ANCHOR_READY' and first['candidate_count'] == 4 and first['column_count'] == 208
         and first['anchor'] == [0, 70, 320] and first['survey'] == {'cells': 52, 'focal_cells': 39}
         and exhausted['status'] == 'UNAVAILABLE' and exhausted['candidate_count'] == 40
         and exhausted['column_count'] == 2080 and 'anchor' not in exhausted,
         'Frozen outer-ring contract rejected Java producer fixture')


def build(report, jar_out):
    checked_path, write_new = (ORIGINAL[key] for key in ('checked_path', 'write_new'))
    if jar_out is not None:
        checked_path(WORK / 'tools', True)
        need(jar_out == PROBE and not os.path.lexists(jar_out), 'Export only a new canonical ring JAR under validation tools')
    verified = report['verified']
    cp = [Path(path) for path in verified['client_classpath_paths']]
    asm, = (path for path in cp if path.name == 'asm-9.10.1.jar')
    gson, = (path for path in cp if re.fullmatch(r'gson-[0-9.]+\.jar', path.name))
    raw_frame, parsed = frame()
    entries = base_payload()
    with ORIGINAL['scratch']() as tmp:
        classes, tests, home = (tmp / name for name in ('classes', 'tests', 'home'))
        for path in (classes, tests, home):
            path.mkdir()
        override = dict.fromkeys(('CLASSPATH', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS'), '')
        override.update(dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(tmp)))
        override.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
        env = ORIGINAL['environment'](override)
        bin_dir = Path(verified['java_25']['home']) / 'bin'
        vm = ['-XX:-UsePerfData', '-Djava.io.tmpdir=' + str(tmp), '-Duser.home=' + str(home)]
        javm = ['-J' + flag for flag in vm]
        flags = ['--release', '25', '-proc:none', '-encoding', 'UTF-8']

        def java(tool, *args):
            result = subprocess.run([str(bin_dir / (tool + '.exe')), *map(str, args)], cwd=tmp, env=env,
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, encoding='utf-8', errors='replace', timeout=120)
            need(result.returncode == 0, f'{tool} exit {result.returncode}: {result.stdout[-6000:]}')
            return '\n'.join(line for line in result.stdout.splitlines() if 'Picked up ' not in line).strip()

        src = tmp / 'BlindTerrain.java'
        write_new(src, ring_selector(pinned_source(BASE / 'java' / PACKAGE / 'BlindTerrain.java', SELECTOR_SHA), parsed).encode('utf-8'))
        java('javac', *javm, *flags, '-d', classes, src)
        for entry in SELECTOR:
            raw = (classes / entry).read_bytes()
            need(raw[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x45' and entry in entries, 'Wrong Java 25 selector ABI')
            entries[entry] = raw
        entries[FRAME_RESOURCE] = raw_frame
        data = pack(entries)
        jar = tmp / NAME
        write_new(jar, data)
        jar_metadata(BytesIO(data))

        survey_path = BASE / 'offline/SurveyCases.java'
        survey = pinned_source(survey_path, 'b07f6ae8f368c9dd14f2044f71742d1dea52df16da447ee745de27161968dc2d')
        survey = replace_once(survey, 'new int[]{64, 70, 0}', 'new int[]{0, 70, 320}')
        survey = replace_once(survey, 'all.reads == 81 * 52 && survey.candidates().size() == 81',
                              'all.reads == 40 * 52 && survey.candidates().size() == 40')
        native_path = BASE / 'offline/NativePath.java'
        native = pinned_source(native_path, '44c6f525d68b86586bfbef42b731943dc1f0ce04b2eba26967cb08b076650260')
        write_new(tmp / survey_path.name, survey.encode('utf-8'))
        write_new(tmp / native_path.name, native.encode('utf-8'))
        test_cp = os.pathsep.join(map(str, (tests, jar, asm, gson)))
        java('javac', *javm, *flags, '-classpath', test_cp, '-d', tests, tmp / survey_path.name, tmp / native_path.name)
        path_check = java('java', *vm, '-classpath', test_cp, 'rb26.terrainreference.NativePath', jar,
                          verified['patched_dev_jar']['path'])
        fixtures = java('java', *vm, '-classpath', test_cp, 'rb26.terrainreference.SurveyCases', tmp,
                        *(V['PINS26'][key] for key in ORIGINAL['KEYS']))
        fixture_checks(tmp)
    if jar_out is not None:
        checked_path(WORK / 'tools', True)
        write_new(jar_out, data)
    return dict(status='RING_COMPILED_AND_CHECKED_NOT_LAUNCHED', frame_sha256=FRAME_SHA, base_probe_sha256=BASE_PROBE_SHA,
                probe_sha256=sha(data), exported_jar=str(jar_out) if jar_out else None,
                checks=[path_check, fixtures, 'Fixed ring prefix and complete 40 x 52 exhaustion validated'])


def receipt_name(value):
    if not re.fullmatch(r'rb26-loose-ring320-terrain-[a-z0-9][a-z0-9-]{0,32}', value):
        raise argparse.ArgumentTypeError('Use a fresh rb26-loose-ring320-terrain-<name> receipt basename')
    return value


def adapter():
    scope = load_base()['main'].__globals__
    base_audit, base_capture = scope['audit'], scope['validate_capture']

    def audit(args):
        frame()
        report = base_audit(args)
        if args.mode == 'check':
            jar_metadata(BytesIO(ORIGINAL['raw_file'](PROBE, 1024 * 1024)))
        return report

    def select_for_base(raw, side):
        need(side == 'reference', 'Expected reference ring terrain')
        result = check_terrain(raw)
        # The frozen provenance ABI names the raw digest scout_sha256 inside Python only.
        return result | {'scout_sha256': result['terrain_sha256']}

    def validate_capture(blobs, run_id, probe_hash, report):
        need(probe_hash == PROBE_SHA, 'Receipt did not use the fixed outer-ring probe')
        result = base_capture(blobs, run_id, probe_hash, report)
        del result['scout_sha256']
        return result

    scope.update(NAME=NAME, RECEIPT_SCHEMA=RECEIPT_SCHEMA, jar_metadata=jar_metadata,
                 build=build, receipt_name=receipt_name, audit=audit, validate_capture=validate_capture,
                 V=scope['V'] | {'select_anchor': select_for_base})
    return scope


if __name__ == '__main__':
    sys.exit(adapter()['main']())
