"""Cached JDK 8 and 25 pure Java/Python contract check; no Minecraft or disk receipts."""

import argparse
import base64
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import contract as C

TMP = Path(r'D:\codex\2026-12-01\qi-wa\work\forge-validation\tmp')
CACHE = Path.home() / '.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson'
GSON8 = CACHE / '2.8.0/c4ba5371a29ac9b2ad6129b1d39ea38750043eff/gson-2.8.0.jar'
GSON25 = CACHE / '2.14.0/efc0e34ede4e3204eaefb84a00e55e8c86634382/gson-2.14.0.jar'
PREFIX = 'rb-loose-multiframe-cold-'
RUN = '00000000-0000-0000-0000-00000000000a'


def run(root, argv):
    env = os.environ | {key: str(root) for key in ('TMP', 'TEMP', 'TMPDIR')}
    for key in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH'):
        env.pop(key, None)
    job = subprocess.run(list(map(str, argv)), cwd=root, env=env, timeout=120, capture_output=True)
    if job.returncode:
        raise ValueError(job.stderr.decode(errors='replace').strip() or f'Command failed ({job.returncode})')
    return job.stdout


def platform(root, home, gson, frame, raw, modern):
    for path in (home / 'bin/javac.exe', home / 'bin/java.exe', gson):
        C.need(path.is_file() and path.is_absolute(), f'Missing absolute offline input: {path}')
    output = root / ('class25' if modern else 'class8')
    output.mkdir()
    source = HERE.parent / 'java/rb/openworldloose/multiframe/FrameRequest.java'
    javac = [home / 'bin/javac.exe', f'-J-Djava.io.tmpdir={root}', '-encoding', 'UTF-8']
    if modern:
        javac += ['--release', '8']
    run(root, [*javac, '-cp', gson, '-d', output, source, HERE / 'FrameRequestCheck.java'])
    embedded = output / 'META-INF/rb-loose-bee-multiframe.json'
    embedded.parent.mkdir()
    embedded.write_bytes(raw)
    java = [home / 'bin/java.exe', f'-Djava.io.tmpdir={root}', '-cp', f'{output}{os.pathsep}{gson}', 'FrameRequestCheck']
    stdout = run(root, java).splitlines()
    C.need(len(stdout) == 6, 'Expected two pure Java fixture/marker triples')
    for start, side, seed_index, band, count, status in (
        (0, 'forge', 1, 'N', 4, C.READY), (3, 'reference', 4, 'F', 12, C.UNAVAILABLE),
    ):
        tag, data = stdout[start].split(b' ', 1)
        C.need(tag == b'FIXTURE_ONLY', 'Refusing unlabeled fixture data')
        spec = C.lane(frame, side, seed_index, band)
        result = C.check_terrain(base64.b64decode(data, validate=True), spec, RUN)
        C.need(result['status'] == status and result['candidate_count'] == count, 'Java/Python selection mismatch')
        expected = C.markers(spec, RUN, {'probe': 'a' * 64}, result, C.sha(b'synthetic-only\n'))
        C.check_markers(b'\n'.join(stdout[start+1:start+3]), expected)
    embedded.write_bytes(raw + b'\n')
    C.need(run(root, [*java, 'bad-resource']) == b'', 'Bad resource path did not fail closed')
    print(f'JDK {25 if modern else 8}: compile + 24 role/seed lookups, whitelist, prefix/exhaustion, byte replay, tamper rejection PASS')


def assert_owned(root):
    C.plain(root, stat.S_ISDIR)
    C.need(root.resolve(strict=True) == root and root.parent == TMP and root.name.startswith(PREFIX),
           'Refusing to clean outside the dedicated validation scratch')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java8-home', type=Path, default=Path(r'D:\java8'))
    parser.add_argument('--java25-home', type=Path, default=Path(r'D:\java25'))
    parser.add_argument('--gson8', type=Path, default=GSON8)
    parser.add_argument('--gson25', type=Path, default=GSON25)
    args = parser.parse_args()
    try:
        frame = C.read_frame()
        raw = C.read_file(HERE.parent / 'frame.json', C.FRAME_LIMIT)
        C.need(TMP.resolve(strict=True) == TMP, 'Expected the existing canonical validation tmp directory')
        root = Path(tempfile.mkdtemp(dir=TMP, prefix=PREFIX))
        try:
            assert_owned(root)
            platform(root, args.java8_home, args.gson8, frame, raw, False)
            platform(root, args.java25_home, args.gson25, frame, raw, True)
        finally:
            assert_owned(root)
            shutil.rmtree(root)
        return 0
    except (OSError, ValueError, subprocess.TimeoutExpired) as err:
        print(f'Cold Java checks rejected: {err}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
