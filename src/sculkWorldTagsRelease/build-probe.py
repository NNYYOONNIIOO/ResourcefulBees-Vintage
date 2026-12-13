#!/usr/bin/env python3
"""Build one cached Java 8u202 / SpecialSource SRG sidecar without Gradle or a runtime slot."""
import argparse
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from contract import ARTIFACT, COLLISION_ARTIFACT, JAVA_VERSION, sha, verify_sidecar

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
BUILD_DIR = VALIDATION / 'sculk-world-tags-release'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202')
MAPPED_FFD = 'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'


def archive(path, entries):
    with ZipFile(path, 'x') as jar:
        for name, body in sorted(entries.items()):
            info = ZipInfo(name)  # Fixed timestamp; class files only, no dependency JARs.
            info.compress_type = ZIP_DEFLATED
            jar.writestr(info, body)


def work_parent(path):
    if path.resolve(strict=True) != path or path.parent != VALIDATION or not path.is_dir():
        raise ValueError(f'Expected ordinary validation directory, not a symlink/junction: {path}')
    return path


def build(a):
    tmp_parent = work_parent(VALIDATION / 'tmp')
    artifact_name = COLLISION_ARTIFACT if a.stair_collision else ARTIFACT
    if not a.compile_only:
        BUILD_DIR.mkdir(exist_ok=True)
        work_parent(BUILD_DIR)
        if (BUILD_DIR / artifact_name).exists():
            raise FileExistsError(f'Immutable sidecar already exists: {BUILD_DIR / artifact_name}; use --compile-only for checks')
    cache = a.gradle_home.resolve(strict=True)
    mapping = a.mapping.resolve(strict=True)
    cp = [Path(p).resolve(strict=True) for p in a.classpath.read_text(encoding='utf-8-sig').strip().split(os.pathsep)]
    main = (VALIDATION / 'port-build/build/classes/java/main').resolve(strict=True)
    if len(cp) < 3 or cp[2] != main or not (main / 'com/teamresourceful/resourcefulbees/entity/BeeSculkCursor.class').is_file():
        raise ValueError('Use the existing mapped classpath with production main output')
    if (not cp[0].is_relative_to(cache) or '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12' not in cp[0].name
            or not cp[1].is_relative_to(cache) or '9983436_mapped_snapshot_20171003-1.12' not in cp[1].name
            or sha(cp[1]) != MAPPED_FFD):
        raise ValueError('Expected mapped Forge 2859 and pinned mapped FFD 9983436')
    special = (cache / 'caches/forge_gradle/maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar').resolve(strict=True)
    java, javac = (a.java_home.resolve(strict=True) / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    temp = Path(tempfile.mkdtemp(prefix='rb-sculk-world-tags-', dir=tmp_parent))
    identity = temp.lstat()
    try:
        home, classes = temp / 'home', temp / 'classes'
        home.mkdir()
        classes.mkdir()
        local = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp))
        local.update(dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)))
        env = {k: v for k, v in os.environ.items()
               if k.upper() not in {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *local}} | local
        flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
        version = subprocess.run([str(java), *flags, '-version'], capture_output=True, cwd=temp, env=env, check=True, timeout=20)
        if JAVA_VERSION not in version.stderr.decode('utf-8', errors='replace').splitlines():
            raise ValueError('Expected Java 8u202')
        sources = sorted((HERE / 'java').rglob('*.java'))
        subprocess.run([str(javac), *[f'-J{flag}' for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                        '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), *map(str, sources)],
                       cwd=temp, env=env, check=True, timeout=60)
        raw, remapped, artifact = (temp / name for name in ('mcp.jar', 'remapped.jar', artifact_name))
        archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        subprocess.run([str(java), *flags, '-cp', os.pathsep.join(map(str, (special, *cp))),
                        'net.md_5.specialsource.SpecialSource', '--live', '-i', str(raw), '-o', str(remapped), '-m', str(mapping)],
                       cwd=temp, env=env, check=True, timeout=60)
        with ZipFile(remapped) as jar:
            entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
        entries['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
        archive(artifact, entries)
        verify_sidecar(artifact, stair_collision=a.stair_collision)
        digest = sha(artifact)
        if a.compile_only:
            print(f'SRG_COMPILED_ONLY {digest}; no sidecar retained')
        else:
            out = BUILD_DIR / artifact_name
            out.hardlink_to(artifact)
            print(f'{digest}  {out}')
    finally:
        current = temp.lstat()
        if (temp.resolve(strict=True) != temp or temp.parent != tmp_parent or not stat.S_ISDIR(current.st_mode)
                or getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or not os.path.samestat(identity, current)):
            raise ValueError(f'Will not remove changed compile directory {temp}')
        shutil.rmtree(temp)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--java-home', type=Path, default=JAVA_HOME)
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    p.add_argument('--classpath', type=Path, default=VALIDATION / 'coal-water-cycle-static/forge.cp')
    p.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    p.add_argument('--stair-collision', action='store_true', help='emit under the separate R87 collision artifact name')
    p.add_argument('--compile-only', action='store_true', help='validate then discard even the SRG export')
    try:
        build(p.parse_args())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as failure:
        p.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    main()
