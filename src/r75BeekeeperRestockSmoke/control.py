"""Reconstruct the frozen R75 arm A offline. No Gradle, game, or slot access."""
import argparse
from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
from zipfile import BadZipFile, ZipFile
import zlib

REPO = Path(__file__).resolve().parents[2]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
CONTROL = VALIDATION / 'tmp/r75-beekeeper-control'
PORT_LIBS = VALIDATION / 'port-build/build/libs'
LEGACY_B_ARCHIVE = CONTROL / 'resourcefulbees-r75-frozen-b-srg.jar'
SNAPSHOT = '9e993d5a88cf9d477dbf7765038083378544206a'
FIX = 'f502997bdbd77b62b340cb32d12ad0754aa171ff'
ARM_B = PORT_LIBS / 'resourcefulbees-1.12.2-0.1.0-dev.jar'
ARM_B_SHA = '18db036e077713ee31a8752434552eb44c618c15c6b1a82a71fd7a4a66b326b7'
MCP_TO_SRG = 'port-build/build/createMcpToSrg/output.tsrg'
FFD = ('inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/'
       'farmers-future-delight-1637097-9983436.jar')
PINS = {FFD: '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76',
        MCP_TO_SRG: 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3'}
HEX = re.compile(r'[0-9a-f]{64}')
COMMIT = re.compile(r'[0-9a-f]{40}')
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
PACKAGE = 'com/teamresourceful/resourcefulbees/trade/'
CLASSES = tuple(PACKAGE + name + '.class' for name in ('BeekeeperHarvestGoal', 'FfdBeekeeperWork'))
SOURCES = tuple('src/main/java/' + name.removesuffix('.class') + '.java' for name in CLASSES)
MARKER = b'resetWorkCheckOnLoad'
A_NAME = 'resourcefulbees-r75-beekeeper-control-a-srg.jar'
LOCAL = struct.Struct('<4s5H3I2H')
CENTRAL = struct.Struct('<4s6H3I5H2I')
END = struct.Struct('<4s4H2IH')
DESCRIPTOR = struct.Struct('<4s3I')


def need(condition, reason):
    if not condition:
        raise ValueError(reason)


def digest(raw):
    return sha256(raw).hexdigest()


def new(path, data):
    with path.open('xb') as stream:
        stream.write(data)
    return path


def layout(raw, jar):
    """Accept only the exact non-ZIP64/no-comment layout of the frozen B archive."""
    cols, spans = {}, {}
    infos = jar.infolist()
    count = len(infos)
    start = jar.start_dir
    end = len(raw) - END.size
    need(not jar.comment and END.unpack_from(raw, end) == (b'PK\x05\x06', 0, 0, count, count, end - start, start, 0),
         'Unexpected ZIP end-of-directory layout')
    need(not infos or min(info.header_offset for info in infos) == 0, 'Unexpected prefix before ZIP members')
    offs = start
    for info in infos:
        row = CENTRAL.unpack_from(raw, offs)
        stop = offs + CENTRAL.size + row[10] + row[11] + row[12]
        need(row[0] == b'PK\x01\x02' and row[13] == 0 and stop <= end and row[16] == info.header_offset
             and info.filename not in cols and row[3] == 0x808 and row[4] == 8, 'Unexpected/duplicate ZIP member')
        name_bytes = raw[offs + CENTRAL.size:offs + CENTRAL.size + row[10]]
        need(name_bytes.decode('utf-8') == info.filename, 'Unexpected ZIP central member name')
        cols[info.filename] = raw[offs:stop]
        offs = stop
    need(offs == end, 'Unexpected data after ZIP directory')
    limit = start
    for info in sorted(infos, key=lambda item: item.header_offset, reverse=True):
        offset = info.header_offset
        header = LOCAL.unpack_from(raw, offset)
        compressed_start = offset + LOCAL.size + header[-2] + header[-1]
        descriptor = compressed_start + info.compress_size
        need(0 <= offset < compressed_start <= descriptor and descriptor + DESCRIPTOR.size == limit
             and header[:4] == (b'PK\x03\x04', 20, 0x808, 8) and header[6:9] == (0, 0, 0)
             and DESCRIPTOR.unpack_from(raw, descriptor) == (b'PK\x07\x08', info.CRC, info.compress_size, info.file_size),
             'Unexpected ZIP local record/data descriptor: ' + info.filename)
        spans[info.filename] = (offset, compressed_start, limit)
        limit = offset
    return cols, spans


def replace_members(raw, replacements):
    need(replacements.keys() == set(CLASSES), 'Exactly two allowed ZIP replacements required')
    with ZipFile(BytesIO(raw)) as jar:
        central, spans = layout(raw, jar)
        need(replacements.keys() <= central.keys(), 'Missing classes in frozen B')
    output = bytearray()
    changed = {}
    offsets = {}
    for name, (start, data, stop) in sorted(spans.items(), key=lambda item: item[1][0]):
        offsets[name] = len(output)
        if name not in replacements:
            output.extend(raw[start:stop])
            continue
        value = replacements[name]
        compressor = zlib.compressobj(level=6, wbits=-15)
        packed = compressor.compress(value) + compressor.flush()
        crc = zlib.crc32(value)
        changed[name] = (crc, len(packed), len(value))
        output.extend(raw[start:data])  # Same flags (data descriptor), path, timestamp and local metadata.
        output.extend(packed)
        output.extend(DESCRIPTOR.pack(b'PK\x07\x08', *changed[name]))
    start = len(output)
    for name, record in central.items():
        record = bytearray(record)
        struct.pack_into('<I', record, 42, offsets[name])
        if name in changed:
            struct.pack_into('<3I', record, 16, *changed[name])
        output.extend(record)
    count = len(central)
    output.extend(END.pack(b'PK\x05\x06', 0, 0, count, count, len(output) - start, start, 0))
    return bytes(output)


def verify_members(b_raw, a_raw):
    with ZipFile(BytesIO(b_raw)) as b, ZipFile(BytesIO(a_raw)) as a:
        bc, bs = layout(b_raw, b)
        ac, ars = layout(a_raw, a)
        need(b.namelist() == a.namelist() and a.testzip() is None, 'Member order or CRC changed unexpectedly')
        changed = {}
        for name in b.namelist():
            original, candidate = b.read(name), a.read(name)
            if name in CLASSES:
                need(original != candidate and MARKER in original and MARKER not in candidate, 'Wrong control hook: ' + name)
                need(candidate[:8] == original[:8] == b'\xca\xfe\xba\xbe\x00\x00\x004', 'Expected Java 8 class: ' + name)
                changed[name] = {'A': digest(candidate), 'B': digest(original)}
            else:
                bstart, _, bstop = bs[name]
                astart, _, astop = ars[name]
                need(original == candidate and b_raw[bstart:bstop] == a_raw[astart:astop]
                     and bc[name][:42] + bc[name][46:] == ac[name][:42] + ac[name][46:],
                     'An unrelated member changed: ' + name)
        return len(b.namelist()), changed


def cache_paths(gradle):
    cache = gradle / 'caches/forge_gradle'
    forge = cache / f'minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar'
    remap = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    # Vanilla 1.12.2's bundled libraries and compile-time Nullable annotation.
    libraries = [cache / 'mcp_repo/de/oceanlabs/mcp/mcp_config/1.12.2/joined/downloadServer/server.jar',
                 gradle / ('caches/modules-2/files-2.1/com.google.code.findbugs/jsr305/3.0.2/'
                           '25ea2e8b0c338a877313bd4672d3fe056ea78f0d/jsr305-3.0.2.jar')]
    return forge, remap, libraries


def resolve_b_input(opt):
    """Use the old freeze or require all three pins for a new one."""
    supplied = [pin is not None for pin in (opt.b_jar, opt.b_sha256, opt.snapshot)]
    need(all(supplied) or not any(supplied), 'A new B requires --b-jar, --b-sha256, and --snapshot together')
    if all(supplied):
        candidate, expected, snapshot = opt.b_jar, opt.b_sha256.lower(), opt.snapshot.lower()
        need(HEX.fullmatch(expected) is not None, 'The new B SHA-256 must have 64 hex digits')
        need(COMMIT.fullmatch(snapshot) is not None, 'The new source snapshot must be a full Git commit SHA')
    else:
        candidate = LEGACY_B_ARCHIVE if LEGACY_B_ARCHIVE.exists() else ARM_B
        expected, snapshot = ARM_B_SHA, SNAPSHOT

    need(candidate.is_absolute() and candidate.parent in (PORT_LIBS, CONTROL)
         and candidate.suffix.lower() == '.jar' and ':' not in candidate.name,
         'B must be an absolute path to a JAR directly in port-build/build/libs or the control root')
    need(candidate.resolve(strict=True) == candidate and candidate.is_file(), 'Pinned B JAR is missing or redirected')
    raw = candidate.read_bytes()
    need(digest(raw) == expected, 'The selected B JAR SHA-256 does not match its pin: ' + str(candidate))
    return candidate, raw, expected, snapshot


def build(opt):
    need(re.fullmatch(r'[a-z0-9][a-z0-9-]{0,31}', opt.label) is not None, 'Use a simple lowercase attempt label')
    # The one authorized scratch tree. Do not follow a symlink/junction to another tree.
    need(CONTROL.parent.resolve(strict=True) == CONTROL.parent, 'Expected existing canonical forge-validation/tmp')
    CONTROL.mkdir(exist_ok=True)
    need(CONTROL.resolve(strict=True) == CONTROL and not CONTROL.is_symlink(), 'Control root redirected')
    b_jar, b_raw, b_sha, snapshot = resolve_b_input(opt)
    root = CONTROL / opt.label
    root.mkdir()
    home = root / 'local-home'
    home.mkdir()
    env = {key: val for key, val in os.environ.items() if key.upper() not in
           {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'}}
    for key in ('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'):
        env[key] = str(home)
    env['GIT_OPTIONAL_LOCKS'] = '0'
    env['GIT_NO_REPLACE_OBJECTS'] = '1'
    jvm = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={home}', f'-Duser.home={home}']
    jtool = ['-J' + flag for flag in jvm]
    exe = '.exe' if os.name == 'nt' else ''
    java, javac, javap = (opt.jdk.resolve(strict=True) / f'bin/{name}{exe}' for name in ('java', 'javac', 'javap'))

    def run(*argv, cwd=root):
        result = subprocess.run(list(map(str, argv)), cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                                capture_output=True, timeout=120)
        if result.returncode:
            raise ValueError(f'{argv[0]} exited {result.returncode}: {result.stderr.decode(errors="replace")} '
                             f'{result.stdout.decode(errors="replace")}')
        return result.stdout, result.stderr

    def git(*args):
        return run('git', '-C', REPO, '--no-pager', *args)[0]

    for relative, expected in PINS.items():
        actual = digest((VALIDATION / relative).read_bytes())
        need(actual == expected, 'Frozen input SHA-256 differs: ' + relative)
    with ZipFile(VALIDATION / FFD) as official_ffd:
        metadata = json.loads(official_ffd.read('mcmod.info'))
        need(any(mod.get('modid') == 'farmers_future_delight' and mod.get('version') == '1.7.1'
                 and mod.get('mcversion') == '1.12.2' for mod in metadata), 'Wrong official FFD release metadata')
    mapping = new(root / 'mcp-to-srg.tsrg', (VALIDATION / MCP_TO_SRG).read_bytes())
    need(digest(mapping.read_bytes()) == PINS[MCP_TO_SRG], 'Cached mapping changed during capture')
    version = b''.join(run(javac, *jtool, '-version')).decode('ascii').strip()
    need(version == 'javac 1.8.0_202', 'Expected JDK 1.8.0_202')
    forge, special_source, dependencies = cache_paths(opt.gradle_home.resolve(strict=True))
    # The selected B is compile-time context; only the two pinned source files are compiled.
    classpath = [forge, VALIDATION / FFD, b_jar, *dependencies]
    for input_jar in [*classpath, special_source]:
        need(input_jar.is_file(), f'Missing cached dependency {input_jar}')
    need(git('cat-file', '-t', snapshot).strip() == b'commit', 'The source snapshot is not a Git commit')
    need(git('merge-base', '--is-ancestor', FIX, snapshot) == b'', 'The production fix is not in the pinned source snapshot')
    source_bytes = {path: git('show', f'{snapshot}:{path}') for path in SOURCES}
    for path, raw in source_bytes.items():
        need(raw == git('show', f'{FIX}:{path}'), 'Later edits in a hook source: ' + path)

    def write_sources(arm):
        source = root / (arm + '-source')
        for path, raw in source_bytes.items():
            target = source / path
            target.parent.mkdir(parents=True, exist_ok=True)
            new(target, raw)
        return source

    cp = lambda paths: os.pathsep.join(map(str, paths))

    def compile_two(arm, src):
        classes = root / (arm + '-mcp-classes')
        classes.mkdir()
        run(javac, *jtool, '-g', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-proc:none', '-implicit:none',
            '-sourcepath', src, '-d', classes, '-classpath', cp(classpath), *(src / path for path in SOURCES))
        need({p.relative_to(classes).as_posix() for p in classes.rglob('*.class')} == set(CLASSES), 'Compiler emitted extra classes')
        mcp, srg = root / (arm + '-mcp-classes.jar'), root / (arm + '-srg-classes.jar')
        with ZipFile(mcp, 'x') as out:
            for name in CLASSES:
                out.write(classes / name, name)
        run(java, *jvm, '-cp', cp([special_source, *classpath]), 'net.md_5.specialsource.SpecialSource',
            '--in-jar', mcp, '--out-jar', srg, '--srg-in', mapping, '--live')
        with ZipFile(srg) as out:
            need({name for name in out.namelist() if name.endswith('.class')} == set(CLASSES), 'Remapper emitted extra classes')
            return {name: out.read(name) for name in CLASSES}

    with ZipFile(BytesIO(b_raw)) as jar:
        layout(b_raw, jar)
        need(set(CLASSES) <= set(jar.namelist()), 'Missing hook classes in the pinned B JAR')
        actual_b = {name: jar.read(name) for name in CLASSES}
    rebuilt_b = compile_two('B', write_sources('B'))
    for name, rebuilt in rebuilt_b.items():
        need(actual_b[name] == rebuilt, 'Build calibration did not reproduce the pinned B class bytes: ' + name)
    need(digest(b_jar.read_bytes()) == b_sha, 'Pinned B moved during bytecode calibration')

    a_source = write_sources('A')
    patch = new(root / 'reverse-f502997b.patch', git('diff', '--no-ext-diff', '--no-textconv', '--full-index',
                                                     '--binary', FIX, FIX + '^', '--', *SOURCES))
    run('git', '-c', 'core.autocrlf=false', 'apply', '--check', patch, cwd=a_source)
    run('git', '-c', 'core.autocrlf=false', 'apply', patch, cwd=a_source)
    for path in SOURCES:
        need((a_source / path).read_bytes() == git('show', f'{FIX}^:{path}'), 'Reversed more than the two fixed hunks: ' + path)
    replacements = compile_two('A', a_source)
    a_raw = replace_members(b_raw, replacements)
    count, changes = verify_members(b_raw, a_raw)
    pending = new(root / 'A-verified-members.jar', a_raw)
    for arm, artifact in (('A', pending), ('B', b_jar)):
        for name in CLASSES:
            binary_name = name.removesuffix('.class').replace('/', '.')
            text, _ = run(javap, *jtool, '-classpath', artifact, '-p', '-c', '-v', binary_name)
            need((MARKER in text) == (arm == 'B'), f'Unexpected {arm} hook in javap: {binary_name}')
            native = (b'EntityAITasks.func_75776_a' if name.endswith('BeekeeperHarvestGoal.class')
                      else b'EntityVillager.func_70681_au')
            need(native in text and b'major version: 52' in text, 'Missing native SRG call / Java 8 class: ' + binary_name)
            new(root / f'{arm}-{binary_name.rsplit(".", 1)[1]}.javap.txt', text)
    need(digest(b_jar.read_bytes()) == b_sha and digest((VALIDATION / FFD).read_bytes()) == PINS[FFD],
         'Pinned B or official FFD moved during reconstruction')
    report = dict(source_commit=snapshot, reversed_commit=FIX, patch_sha256=digest(patch.read_bytes()),
                  b_input_path=str(b_jar), b_sha256=b_sha, a_sha256=digest(a_raw), ffd_version='1.7.1', ffd_file=9983436,
                  ffd_sha256=PINS[FFD], mapping_sha256=PINS[MCP_TO_SRG], javac=version,
                  cached_sha256={str(p): digest(p.read_bytes()) for p in [forge, special_source, *dependencies]},
                  b_class_rebuild_byte_identical=True, changed_zip_members=changes,
                  same_raw_local_and_uncompressed_entries=count - len(changes), zip_entries=count,
                  a_jar=str(root / A_NAME))
    new(root / 'proof.json', (json.dumps(report, indent=2) + '\n').encode())
    artifact = root / A_NAME
    artifact.hardlink_to(pending)  # Publish only verified bytes; no overwrite even on an accidental rerun.
    print(f'A READY {report["a_sha256"]} {artifact}', flush=True)
    print(f'Proof: {root / "proof.json"}', flush=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--jdk', type=Path, required=True)
    cli.add_argument('--gradle-home', type=Path, required=True)
    cli.add_argument('--label', default='a01', help='New child directory under the fixed control scratch')
    cli.add_argument('--b-jar', type=Path, help='Absolute B JAR path in port-build/build/libs or the control root')
    cli.add_argument('--b-sha256', help='Expected SHA-256 for --b-jar')
    cli.add_argument('--snapshot', help='Full Git commit SHA for the matching B source snapshot')
    opt = cli.parse_args()
    try:
        build(opt)
    except (OSError, ValueError, struct.error, BadZipFile, subprocess.SubprocessError) as error:
        cli.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
