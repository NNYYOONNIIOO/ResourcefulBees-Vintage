"""Build only the optional R91 witness against pinned, read-only caches; never launch."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import runpy
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
S = runpy.run_path(str(HERE / 'stock.py'))
API = runpy.run_path(str(HERE.with_name('r89CraftingTagSmoke') / 'build-probe.py'))
V = S['VALIDATION']


def build(args):
    tmp = V / 'tmp'
    out = args.out_dir.absolute()
    if (tmp.resolve(strict=True) != tmp or out.resolve() != out or not out.is_relative_to(tmp)
            or out == tmp or not out.parent.is_dir() or os.path.lexists(out)):
        raise ValueError('Use a fresh output directory strictly below the existing validation tmp')
    pin = API['pinned']
    digest = API['digest']
    cache = args.gradle_home.resolve(strict=True) / 'caches'
    deps = cache / 'forge_gradle/deobf_dependencies'
    mapped = 'mapped_snapshot_20171003-1.12'
    forge = API['MAPPED']
    jei = '4.16.1.1013_' + mapped
    ffd = '9983436_' + mapped
    inputs = {
        'port': pin(HERE.parents[2] / 'ResourcefulBees-Vintage-Forge-1.12.2-r91.jar', S['PORT_SHA']),
        'forge_mapped': pin(cache / f'forge_gradle/minecraft_user_repo/net/minecraftforge/forge/{forge}/forge-{forge}.jar', API['MAPPED_SHA']),
        'jei_mapped': pin(deps / f'mezz/jei/jei_1.12.2/{jei}/jei_1.12.2-{jei}.jar',
                          'ee2762df8c1eea1ac6051d6bfd97d68c43b8abda92e382fcfa862add3d2fe0bd'),
        'ffd_mapped': pin(deps / f'curse/maven/farmers-future-delight-1637097/{ffd}/farmers-future-delight-1637097-{ffd}.jar',
                          'ce0574bcd7133ab1999a084412f23b1f552c2cc139e269462fb10943570d98f7'),
        'ffd_stock': pin(V / 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar', S['FFD_SHA']),
        'jei_stock': API['cached_jar'](cache, 'mezz.jei/jei_1.12.2/4.16.1.1013', S['STAGED']['jei'], S['JEI_SHA']),
        'mapping': pin(V / 'port-build/build/createMcpToSrg/output.tsrg', API['MAPPING_SHA']),
        'lwjgl': API['cached_jar'](cache, 'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209', 'lwjgl-2.9.4-nightly-20150209.jar',
                                   '833e721817f70d1445eec13d8ce5a86e12af70efac5014356302e2bbc68b3fe2'),
    }
    special, *libs = (API['cached_jar'](cache, *entry) for entry in API['LIBS'])
    cp = [inputs[name] for name in ('forge_mapped', 'jei_mapped', 'ffd_mapped', 'lwjgl')] + libs
    classes, temp, home = (out / name for name in ('classes', 'tmp', 'home'))
    out.mkdir()
    for directory in (classes, temp, home):
        directory.mkdir()
    local = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    discard = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH', *local}
    env = {key: value for key, value in os.environ.items() if key.upper() not in discard} | local
    jdk = args.java_home.resolve(strict=True) / 'bin'
    java, javac, javap = (str(jdk / f'{tool}.exe') for tool in ('java', 'javac', 'javap'))
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}']
    jflags = [f'-J{flag}' for flag in flags]

    def run(tag, command):
        result = subprocess.run(command, cwd=out, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
        (out / f'{tag}.log').write_bytes(result.stdout)
        if result.returncode:
            raise ValueError(f'{tag} exited {result.returncode}; see {out / (tag + ".log")}')
        return result.stdout

    version = run('java-version', [java, *flags, '-version'])
    if b'version "1.8.0_202"' not in version or b'64-Bit' not in version:
        raise ValueError('Use cached Java 8u202 x64')
    sources = sorted((HERE / 'java' / S['PACKAGE']).glob('*.java'))
    if [source.name for source in sources] != ['NativeJei.java', 'R91WorkbenchJeiSmoke.java']:
        raise ValueError('Unexpected sidecar source set')
    run('javac', [javac, *jflags, '-proc:none', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:unchecked',
                  '-sourcepath', str(classes), '-cp', os.pathsep.join(map(str, cp)), '-d', str(classes), *map(str, sources)])
    archive = API['archive']
    mcp, srg, artifact = (out / name for name in ('probe-mcp.jar', 'probe-srg-raw.jar', S['PROBE']))
    archive(mcp, {path.relative_to(classes).as_posix(): path.read_bytes() for path in classes.rglob('*.class')})
    run('remap', [java, *flags, '-cp', os.pathsep.join(map(str, (special, *cp))), 'net.md_5.specialsource.SpecialSource',
                  '--live', '-i', str(mcp), '-o', str(srg), '-m', str(inputs['mapping'])])
    with ZipFile(srg) as jar:
        entries = {name: jar.read(name) for name in jar.namelist() if name.endswith('.class')}
    prefix = S['PACKAGE']
    java8 = bytes.fromhex('cafebabe00000034')
    if not entries or not all(name.startswith(prefix) and data.startswith(java8) for name, data in entries.items()):
        raise ValueError('SRG sidecar must contain only local, Java 8 classes')
    core = 'R91WorkbenchJeiSmoke'
    data = entries[prefix + core + '.class']
    if not all(marker in data for marker in (b'func_71410_x', b'func_71556_a', b'func_77973_b')):
        raise ValueError('Missing production SRG references')
    for pack, item in (('BASELINE', 'A'), ('REPLACE', 'B')):
        entries[prefix + S[pack]] = S['pack'](S[item])
    archive(artifact, entries | {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'})
    run('javap-srg', [javap, *jflags, '-p', '-c', '-classpath', str(artifact), prefix.replace('/', '.') + core])
    result = {'status': 'BUILT_SRG_NOT_LAUNCHED', 'artifact': str(artifact), 'sha256': digest(artifact),
              'inputs': {k: {'file': str(p), 'sha256': digest(p)} for k, p in inputs.items()},
              'fixture_sha256': {S[key]: sha256(entries[prefix + S[key]]).hexdigest()
                                 for key in ('BASELINE', 'REPLACE')}}
    (out / 'build.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print(f"{result['status']} {result['sha256']} {artifact}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out-dir', type=Path, required=True)
    parser.add_argument('--gradle-home', type=Path, default=Path.home() / '.gradle')
    parser.add_argument('--java-home', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    try:
        build(parser.parse_args())
    except (OSError, KeyError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f'{type(error).__name__}: {error}\n')


if __name__ == '__main__':
    main()
