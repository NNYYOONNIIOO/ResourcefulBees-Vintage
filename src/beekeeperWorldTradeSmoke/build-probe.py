#!/usr/bin/env python3
"""Cold-build the one stock SRG sidecar from immutable local Java/Forge caches."""
import argparse
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from contract import ARTIFACT, JAVA_VERSION, R60_SHA, require, sha, verify_sidecar

HERE = Path(__file__).resolve().parent
VALIDATION = HERE.parents[3] / 'work/forge-validation'
JAVA_HOME = Path('C:/Program Files/Java/jdk1.8.0_202')
R60 = VALIDATION / 'inputs/resourcefulbees-1.12.2-r60-48e333dd.jar'


def archive(path, classes, manifest=False):
    with ZipFile(path, 'x') as jar:
        if manifest:
            classes['META-INF/MANIFEST.MF'] = b'Manifest-Version: 1.0\r\n\r\n'
        for name, data in sorted(classes.items()):
            entry = ZipInfo(name)
            entry.compress_type = ZIP_DEFLATED
            jar.writestr(entry, data)


def build(args):
    tmp = VALIDATION / 'tmp'
    require(tmp.resolve(strict=True) == tmp and tmp.is_dir(), 'Expected the existing validation tmp, without links')
    target = VALIDATION / 'inputs' / ARTIFACT
    if not args.compile_only:
        require(target.parent.resolve(strict=True) == target.parent and not os.path.lexists(target),
                f'Immutable export exists or its parent is linked: {target}; use --compile-only for checks')
    cache = args.gradle_home.resolve(strict=True)
    mapped = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
    forge = (cache / f'caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{mapped}/forge-{mapped}.jar').resolve(strict=True)
    require(forge.is_relative_to(cache), 'Expected cached mapped Forge')
    # Skip the mapped FFD and rolling main.output entries: no Java source links either of them.
    files = args.classpath.read_text(encoding='utf-8-sig').strip().split(os.pathsep)
    require(len(files) > 3 and Path(files[0]).resolve(strict=True) == forge, 'Expected the existing cached Forge classpath list')
    libraries = [Path(file).resolve(strict=True) for file in files[3:]]
    require(all(lib.is_file() and lib.suffix == '.jar' and lib.is_relative_to(cache) for lib in libraries),
            'Expected only existing Forge cache libraries')
    r60 = R60.resolve(strict=True)
    require(r60 == R60 and sha(r60) == R60_SHA, 'Wrong R60 signature input; never use a rolling build or call it a baseline')
    cp = os.pathsep.join(map(str, (forge, *libraries, r60)))
    special = (cache / 'caches/forge_gradle/maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar').resolve(strict=True)
    mapping = args.mapping.resolve(strict=True)
    require(mapping.is_file() and mapping.is_relative_to(VALIDATION), 'Expected existing MCP-to-SRG mapping under validation')
    java_home = args.java_home.resolve(strict=True)
    java, javac = (java_home / 'bin' / f'{tool}.exe' for tool in ('java', 'javac'))
    temp = Path(tempfile.mkdtemp(prefix='rb-beekeeper-world-trade-', dir=tmp))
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
        require(f'java version "{JAVA_VERSION}"' in version.stderr.decode().splitlines(), 'Expected Java 8u202')
        sources = sorted((HERE / 'java').rglob('*.java'))
        subprocess.run([str(javac), *[f'-J{flag}' for flag in flags], '-proc:none', '-encoding', 'UTF-8',
                        '-cp', cp, '-d', str(classes), *map(str, sources)], cwd=temp, env=env, check=True, timeout=60)
        raw, srg, artifact = (temp / name for name in ('mcp.jar', 'remapped.jar', ARTIFACT))
        archive(raw, {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
        subprocess.run([str(java), *flags, '-cp', f'{special}{os.pathsep}{cp}', 'net.md_5.specialsource.SpecialSource',
                        '--live', '-i', str(raw), '-o', str(srg), '-m', str(mapping)],
                       cwd=temp, env=env, check=True, timeout=60)
        with ZipFile(srg) as jar:
            archive(artifact, {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}, manifest=True)
        verify_sidecar(artifact)
        digest = sha(artifact)
        if args.compile_only:
            print(f'SRG_COMPILED_ONLY {digest}; R60 signature input only; no sidecar retained')
        else:
            target.hardlink_to(artifact)
            print(f'{digest}  {target} (R60 signature input only, no JVM witness)')
    finally:
        current = temp.lstat()
        require(temp.resolve(strict=True) == temp and temp.parent == tmp and stat.S_ISDIR(current.st_mode)
                and not getattr(current, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                and os.path.samestat(identity, current), f'Will not remove a changed compile directory: {temp}')
        shutil.rmtree(temp)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--java-home', type=Path, default=JAVA_HOME)
    p.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    p.add_argument('--classpath', type=Path, default=VALIDATION / 'coal-water-cycle-static/forge.cp')
    p.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    p.add_argument('--compile-only', action='store_true', help='validate and discard the SRG export as well')
    try:
        build(p.parse_args())
    except (OSError, ValueError, subprocess.SubprocessError) as failure:
        p.exit(1, f'{type(failure).__name__}: {failure}\n')


if __name__ == '__main__':
    main()
