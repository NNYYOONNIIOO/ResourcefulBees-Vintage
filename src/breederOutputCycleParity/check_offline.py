"""Offline R60 breeder output/capacity audit. Only Java tools; no Gradle, Minecraft launcher, or save files."""
import argparse
from contextlib import contextmanager
from hashlib import file_digest, sha256
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import mkdtemp

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
VALIDATION = REPO.parents[1] / 'work/forge-validation'
RB_JAVA = 'src/main/java/com/teamresourceful/resourcefulbees'
COMPONENTS = f'{RB_JAVA}/breeder/BreederItemComponents.java'
IO = f'{RB_JAVA}/common/blockentities/base/IOResourceHandler.java'
TILE = f'{RB_JAVA}/common/blockentities/BreederBlockEntity.java'
RECIPE = f'{RB_JAVA}/common/recipes/breeder/BreederRecipe.java'
DONOR = {
    IO: '3f5c4f2f4987079e0056812e3472e6571d94ff58f2c8523cf39c828c2b165d96',
    TILE: '713c5b4c87cb8f8cdfd65a74728e1fcf6694d63011968e61186495f418579d46',
    RECIPE: 'be3d6595512775e368ee6de215ce90c598402380f092efd2ad8a1b8ba98e8b64',
}
R60 = 'inputs/resourcefulbees-1.12.2-r60-48e333dd.jar'
R60_SHA = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
FFD = 'inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
MAPPED = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
NEO = '26.3.0.46-beta'
PATCH = HERE / 'repair-cost-zero-projection.patch'
FIXTURE = HERE / 'recipe.json'
FORGE_LIBS = '''
 com.google.code.findbugs/jsr305/3.0.2 com.google.guava/guava/21.0 com.google.code.gson/gson/2.8.0
 com.mojang/authlib/1.5.25 io.netty/netty-all/4.1.9.Final it.unimi.dsi/fastutil/7.1.0
 commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5 commons-codec/commons-codec/1.10
 org.apache.logging.log4j/log4j-api/2.15.0 org.apache.logging.log4j/log4j-core/2.15.0
 org.ow2.asm/asm-debug-all/5.2 net.minecraft/launchwrapper/1.12 net.sf.trove4j/trove4j/3.0.3
 org.apache.maven/maven-artifact/3.5.3 java3d/vecmath/1.5.2 net.sf.jopt-simple/jopt-simple/5.0.3
 org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209 org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209
'''.split()


def pin(path, expected):
    path = path.resolve(strict=True)
    with path.open('rb') as stream:
        digest = file_digest(stream, 'sha256' if len(expected) == 64 else 'sha1').hexdigest()
    if digest != expected:
        raise ValueError(f'Wrong bytes for {path}: {digest}')
    return path


def library(cache, coord, name=None):
    group, artifact, version = coord.split('/')
    name = name or f'{artifact}-{version}.jar'
    downloaded = cache / 'caches/forge_gradle/maven_downloader' / Path(*group.split('.'), artifact, version, name)
    paths = [downloaded, *(cache / 'caches/modules-2/files-2.1' / coord).glob(f'*/{name}')]
    for candidate in paths:
        if candidate.is_file():
            return candidate.resolve(strict=True)
    raise ValueError(f'Missing local dependency: {coord}/{name}')


@contextmanager
def workspace():
    root = VALIDATION.resolve(strict=True)
    base = root / 'tmp'
    if base.resolve(strict=True) != base or not base.is_dir() or any((p / '.git').exists() for p in (base, *base.parents)):
        raise ValueError('Use the existing external validation tmp directory')
    wd = Path(mkdtemp(prefix='breeder-output-cycle-', dir=base))
    try:
        yield wd
    finally:
        if wd.resolve(strict=True) != wd or wd.parent != base or not wd.name.startswith('breeder-output-cycle-'):
            raise ValueError(f'Refusing to remove relocated scratch: {wd}')
        shutil.rmtree(wd)


class Tools:
    def __init__(self, wd):
        self.wd = wd
        sandbox = dict.fromkeys(('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(wd))
        omit = {'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH', *sandbox}
        self.env = {k: v for k, v in os.environ.items() if k.upper() not in omit} | sandbox
        self.vm = [f'-Djava.io.tmpdir={wd}', f'-Duser.home={wd}', '-Dfile.encoding=UTF-8', '-Duser.language=en', '-Duser.country=US', '-XX:-UsePerfData']

    def run(self, command, cwd=None):
        proc = subprocess.run([str(item) for item in command], cwd=cwd or self.wd, env=self.env,
                              stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              creationflags=subprocess.CREATE_NO_WINDOW, timeout=70, check=False)
        text = proc.stdout.decode('utf-8', 'replace')
        if proc.returncode:
            raise ValueError(f'{command[0]} exited {proc.returncode}:\n{text[-12000:]}')
        return text

    def javac(self, home, *args):
        return self.run([home / 'bin/javac.exe', *(f'-J{x}' for x in self.vm), '-proc:none', '-encoding', 'UTF-8', *args])

    def java(self, home, *args):
        return self.run([home / 'bin/java.exe', *self.vm, '-Xmx800m', '-Djava.awt.headless=true', *args])


def cp(entries):
    return os.pathsep.join(str(p.resolve(strict=True)) for p in entries)


def lines(text, prefix, expected):
    observed = [line for line in text.splitlines() if line.startswith(prefix)]
    if observed != expected:
        raise ValueError(f'Missing or wrong {prefix} observations: {observed!r}\n{text[-6000:]}')
    print('\n'.join(observed))


def windows_artifact(lib):
    # By design this uses only ordinary (non-classifier) Java libraries, not any client natives.
    if lib['name'].count(':') != 2:
        return None
    rules = lib.get('rules')
    if rules:
        allowed = False
        for rule in rules:
            if 'features' in rule or set(rule.get('os', {})) - {'name'}:
                raise ValueError(f'Unexpected 26.3 library rule: {rule}')
            if not rule.get('os') or rule['os']['name'] == 'windows':
                allowed = rule['action'] == 'allow'
        if not allowed:
            return None
    return lib['downloads']['artifact']


def reference(args, tools):
    for source, digest in DONOR.items():
        pin(args.reference / source, digest)
    version = args.minecraft_install / 'versions/26.3'
    client = pin(version / '26.3.jar', '4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d')
    descriptor = pin(version / '26.3.json', 'fc2263b7b01e273f1beaeb0ab5a740bb7f4e2f2e76a0f7719060979208a845e0')
    neo = pin(library(args.gradle_home, f'net.neoforged/neoforge/{NEO}', f'neoforge-{NEO}-universal.jar'),
              'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b')
    deps = [client, neo]
    for library_entry in json.loads(descriptor.read_bytes())['libraries']:
        artifact = windows_artifact(library_entry)
        if artifact:
            deps.append(pin(args.minecraft_install / 'libraries' / artifact['path'], artifact['sha1']))
    out = tools.wd / 'reference'
    out.mkdir()
    if 'version "25' not in tools.java(args.jdk25, '-version'):
        raise ValueError('Use cached JDK 25')
    tools.javac(args.jdk25, '--release', '25', '-cp', cp(deps), '-d', out,
                args.reference / IO, HERE / 'ReferenceCases.java')
    result = tools.java(args.jdk25, '-cp', cp([out, *deps]), 'local.rb.audit.breeder.ReferenceCases', FIXTURE)
    lines(result, 'REFERENCE ', [
        'REFERENCE zero-cost-fits feeds/extra=3/4/2 outputs=64/64/64/64',
        'REFERENCE true-partial rollback=29/29 recovery feeds/extra=3/4/2 outputs=64/64/64/1',
        'REFERENCE positive-cost rolls back slots=29/29',
        'REFERENCE components zero=default removal=distinct unbreakable=present glider=default wear/custom_data=kept',
    ])


def invert_tsrg(mapping):
    # The pinned ForgeGradle MCP <-> SRG mapping uses identical binary class names.
    # SpecialSource 1.8.3 accepts forward TSRG but does not reverse member lines itself.
    result = []
    for row in mapping.read_text(encoding='ascii').splitlines():
        if row.startswith('\t'):
            member, *signature, srg = row.split()
            if len(signature) > 1 or signature and not signature[0].startswith('('):
                raise ValueError(f'Unexpected TSRG member: {row}')
            result.append('\t' + ' '.join((srg, *signature, member)))
        else:
            mcp, srg = row.split()
            if mcp != srg:
                raise ValueError(f'Unexpected owner/descriptor rename in pinned TSRG: {row}')
            result.append(row)
    return '\n'.join(result) + '\n'


def forge(args, tools):
    port = pin(VALIDATION / R60, R60_SHA)
    pin(VALIDATION / FFD, FFD_SHA)  # Vanilla-only fixture: verify the fixed release input without loading it.
    engine = args.gradle_home / 'caches/forge_gradle'
    mapped = pin(engine / f'minecraft_user_repo/net/minecraftforge/forge/{MAPPED}/forge-{MAPPED}.jar',
                 '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    mapping = pin(args.mapping, 'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    special = pin(library(args.gradle_home, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar'),
                  '9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd')
    deps = [mapped, engine / 'minecraft_repo/versions/1.12.2/client-extra.jar',
            *(library(args.gradle_home, coord) for coord in FORGE_LIBS)]
    if 'version "1.8.0_202"' not in tools.java(args.jdk8, '-version'):
        raise ValueError('Use the cached Java 8u202 toolchain')
    remapped = tools.wd / 'r60-mcp.jar'
    inverse = tools.wd / 'srg-to-mcp.tsrg'
    inverse.write_text(invert_tsrg(mapping), encoding='ascii')
    tools.java(args.jdk8, '-cp', cp([special, *deps]), 'net.md_5.specialsource.SpecialSource',
               '--live', '-i', port, '-o', remapped, '-m', inverse)
    harness = tools.wd / 'harness'
    harness.mkdir()
    entries = [remapped, *deps]
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp(entries), '-d', harness, HERE / 'ForgeCases.java')
    changed = tools.wd / 'patch-copy'
    target = changed / COMPONENTS
    target.parent.mkdir(parents=True)
    baseline = subprocess.check_output(['git', '-C', str(REPO), 'show', f'e2131321:{COMPONENTS}'])
    if sha256(baseline).hexdigest() != 'd180698151c71ad23a72a6f7e98e51ba76e009f260fb26cb0730d886875c4f0d':
        raise ValueError('Wrong baseline component source from Git')
    target.write_bytes(baseline)
    stat = tools.run(['git', 'apply', '--numstat', PATCH], changed).splitlines()
    if len(stat) != 1 or stat[0].split('\t')[-1] != COMPONENTS:
        raise ValueError('Patch must touch only a scratch copy of BreederItemComponents.java')
    tools.run(['git', 'apply', '--unidiff-zero', '--whitespace=error-all', PATCH], changed)
    overlay = tools.wd / 'candidate'
    overlay.mkdir()
    tools.javac(args.jdk8, '-source', '8', '-target', '8', '-cp', cp(entries), '-d', overlay, target)
    for mode, classpath, counts in (
        ('r60', [harness, *entries], 'feeds/extra=5/6/3 outputs=63/62/62/64'),
        ('candidate', [harness, overlay, *entries], 'feeds/extra=3/4/2 outputs=64/64/64/64'),
    ):
        result = tools.java(args.jdk8, '-cp', cp(classpath), 'com.teamresourceful.resourcefulbees.breeder.ForgeCases',
                            FIXTURE, mode, remapped, overlay)
        lines(result, f'FORGE {mode} ', [
            f'FORGE {mode} zero-cost-fits {counts} nbt=exact listener=exact',
            f'FORGE {mode} true-partial rollback=29/29 recovery feeds/extra=3/4/2 outputs=64/64/64/1 nbt=exact listener=exact',
            f'FORGE {mode} positive-cost rolls back slots=29/29',
            f'FORGE {mode} components removal=rejected unbreakable=present wear/name/custom_data=kept',
        ])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, default=Path('D:/GitHub/ResourcefulBees-26.3'))
    parser.add_argument('--minecraft-install', type=Path, default=Path('D:/curseforge/minecraft/Install'))
    parser.add_argument('--gradle-home', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle'))
    parser.add_argument('--jdk25', type=Path, default=Path('D:/java25'))
    parser.add_argument('--jdk8', type=Path, default=Path('C:/Program Files/Java/jdk1.8.0_202'))
    parser.add_argument('--mapping', type=Path, default=VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    parser.add_argument('--only', choices=('reference', 'forge'))
    args = parser.parse_args()
    try:
        with workspace() as wd:
            tools = Tools(wd)
            if args.only != 'forge':
                reference(args, tools)
            if args.only != 'reference':
                forge(args, tools)
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired) as reason:
        parser.exit(1, f'FAIL: {reason}\n')


if __name__ == '__main__':
    main()
