"""Offline R86 Forge observer ABI check; writes only under its validation scratch, never launches a host."""

import hashlib
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
SMOKE = HERE.parent
REPO = SMOKE.parents[1]
LAB = REPO.parent.parent / 'work/forge-validation'
SCRATCH = LAB / 'tmp/r86-observer-forge'
PACKAGE = 'com.teamresourceful.resourcefulbees.smoke.openworldloosebee'
PREFIX = PACKAGE.replace('.', '/') + '/'
RECORDER = PACKAGE + '.LooseBeeRecorder'
FORGE = '1.12.2-14.23.5.2859'
MAPPED = FORGE + '_mapped_snapshot_20171003-1.12'
FFD_COORD = 'farmers-future-delight-1637097'
FFD_MAPPED = '9983436_mapped_snapshot_20171003-1.12'
FFD_SHA = '6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76'
PORT_SHA = '5f7de7671626edcda6f020fc0eca574223acb26e1f3fb11acfe541ef3be5e41a'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def checked_dir(path):
    require(path.is_dir() and path.resolve(strict=True) == path
            and not getattr(path.lstat(), 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
            f'Use a non-redirected directory: {path}')


def method(disassembly, signature):
    header = '\n  ' + signature + '\n'
    require(header in disassembly, 'Missing ' + signature)
    return disassembly.split(header, 1)[1].split('\n\n', 1)[0]


def ordered(body, *tokens):
    for token in tokens:
        index = body.find(token)
        require(index >= 0, 'Missing ordered ABI edge ' + token)
        body = body[index + len(token):]


def verify_binding(recorder, window):
    init = method(window, 'com.teamresourceful.resourcefulbees.smoke.openworldloosebee.LooseBeeRecorder$Window('
                  'java.lang.String, java.lang.String) throws java.io.IOException;')
    raw = re.search(r'Files\.readAllBytes:.*\n\s*\d+: astore\s+(\d+)', init)
    require(raw is not None, 'Expected unmodified plan bytes in a local')
    slot = raw[1]
    for consumer in ('java/security/MessageDigest.digest', PREFIX + 'ForgeObserverPlan.read'):
        require(re.search(rf'\d+: aload\s+{slot}\s*\n\s*\d+: invoke\w+\s+#\d+\s+// Method '
                          + re.escape(consumer) + r':\(\[B\)', init) is not None,
                'Plan hashing and parsing must receive the same raw bytes: ' + consumer)
    call = re.search(r'LooseBeeRecorder\.(access\$\d+):\(Ljava/lang/String;Ljava/lang/String;J\)Lcom/google/gson/JsonObject;', init)
    require(call is not None, 'The frozen long must feed runtime identity')
    identity_bridge = method(recorder, f'static com.google.gson.JsonObject {call[1]}(java.lang.String, java.lang.String, long)'
                             ' throws java.io.IOException;')
    ordered(identity_bridge, 'lload_2', 'Method identity:')
    ordered(init, 'MessageDigest.digest:([B)[B', 'Field planHash:Ljava/lang/String;',
            'ForgeObserverPlan.read:([B)', 'ForgeObserverPlan.worldSeed:J', call[0],
            'String rb-forge-open-world-loose-bee-witness/v1', 'String plan_sha256',
            'Field planHash:Ljava/lang/String;', 'JsonObject.addProperty:')
    tick = method(window, 'public void tick(net.minecraftforge.fml.common.gameevent.TickEvent$WorldTickEvent);')
    ordered(tick, 'IntegratedServer', 'TickEvent$Phase.START', 'ISaveHandler.func_75765_b:()', 'File.getName:()',
            'WorldServer.func_72905_C:()J', 'ForgeObserverPlan.permitsStart:(Ljava/lang/String;J)Z',
            'availablePlayer:', 'RB_LOOSE_WINDOW WINDOW_START', 'publish:')
    gate = re.search(r'ForgeObserverPlan\.permitsStart:[^\n]+\n\s*\d+: ifne\s+(\d+)'
                     r'\s*\n\s*\d+: return\s*\n\s*(\d+):', tick)
    require(gate is not None and gate[1] == gate[2], 'A stale/wrong binding must return before player/collection/publish')
    settings = method(recorder, 'private static boolean settings(net.minecraft.world.WorldServer, '
                      + PACKAGE + '.ForgeObserverPlan);')
    ordered(settings, 'WorldServer.func_72905_C:()J', 'ForgeObserverPlan.matchesSeed:(J)Z', 'ifeq')
    calls = re.findall(r'LooseBeeRecorder\.(access\$\d+):\(Lnet/minecraft/world/WorldServer;L'
                       + PREFIX + r'ForgeObserverPlan;\)Z', tick)
    require(len(calls) == 2 and calls[0] == calls[1], 'Both initial and ongoing settings must take the frozen seed')
    settings_bridge = method(recorder, f'static boolean {calls[0]}(net.minecraft.world.WorldServer, '
                             + PACKAGE + '.ForgeObserverPlan);')
    ordered(settings_bridge, 'Method settings:')
    identity = method(recorder, 'private static com.google.gson.JsonObject identity(java.lang.String, java.lang.String, long)'
                      ' throws java.io.IOException;')
    ordered(identity, 'String seed', 'lload_2', 'Long.valueOf:(J)Ljava/lang/Long;',
            'JsonObject.addProperty:(Ljava/lang/String;Ljava/lang/Number;)V')
    require('terrain_pair_sha256' not in recorder + window, 'The observer must not claim pair validation in the witness')


def main():
    checked_dir(SCRATCH.parent)
    SCRATCH.mkdir(exist_ok=True)
    checked_dir(SCRATCH)
    root = Path(tempfile.mkdtemp(dir=SCRATCH, prefix='verify-'))
    print(f'R86 scratch: {root}', flush=True)
    gradle = Path(os.environ['USERPROFILE']) / '.gradle'
    jdk = Path('C:/Program Files/Java/jdk1.8.0_202/bin')
    cache = gradle / 'caches/forge_gradle'
    forge_home = cache / 'minecraft_user_repo/net/minecraftforge/forge'
    forge = forge_home / MAPPED / f'forge-{MAPPED}.jar'
    srg_forge = forge_home / FORGE / f'forge-{FORGE}-srg.jar'
    ffd = cache / f'deobf_dependencies/curse/maven/{FFD_COORD}/{FFD_MAPPED}/{FFD_COORD}-{FFD_MAPPED}.jar'
    official_ffd = LAB / f'inputs/maven/curse/maven/{FFD_COORD}/9983436/{FFD_COORD}-9983436.jar'
    special_source = cache / 'maven_downloader/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar'
    mapping = LAB / 'port-build/build/createMcpToSrg/output.tsrg'
    port = REPO.parent / 'ResourcefulBees-Vintage-Forge-1.12.2-r85.jar'
    require(sha(official_ffd) == FFD_SHA and sha(port) == PORT_SHA, 'Expected the verified FFD 9983436 and frozen R85 port')
    native = runpy.run_path(str(SMOKE / 'offline/check_java.py'))
    deps = runpy.run_path(str(REPO / 'src/sculkSmoke/run-release.py'))['server_classpath'](gradle, forge)[2:]
    for path in (forge, srg_forge, ffd, official_ffd, port, special_source, mapping):
        print(f'{sha(path)}  {path.name}')

    classes, tests = root / 'classes', root / 'tests'
    classes.mkdir()
    tests.mkdir()
    env = {key: val for key, val in os.environ.items() if key.upper() not in
           {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}}
    env.update(TEMP=str(root), TMP=str(root), TMPDIR=str(root))
    log_config = root / 'offline-log4j2.xml'
    log_config.write_text('<Configuration><Appenders><Console name="out"><PatternLayout pattern="%m%n"/>'
                          '</Console></Appenders><Loggers><Root level="warn"><AppenderRef ref="out"/>'
                          '</Root></Loggers></Configuration>', encoding='utf-8')
    opts = ['-XX:-UsePerfData', '-Djava.io.tmpdir=' + str(root), '-Duser.home=' + str(root),
            '-Dlog4j.configurationFile=' + log_config.as_uri()]
    jopts = ['-J' + opt for opt in opts]

    def checked(tool, *cmd, show=True):
        result = subprocess.run([str(jdk / (tool + '.exe')), *map(str, cmd)], cwd=root, env=env, timeout=120,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding='utf-8', errors='replace')
        if show or result.returncode:
            print(result.stdout, end='', flush=True)
        result.check_returncode()
        return result.stdout

    def cp(paths):
        return os.pathsep.join(map(str, paths))

    require('version "1.8.0_202"' in checked('java', *opts, '-version'), 'Expected Java 8u202')
    classpath = [port, forge, ffd, *deps]
    sources = sorted((SMOKE / 'java' / PREFIX).glob('*.java'))
    flags = ['-encoding', 'UTF-8', '-source', '1.8', '-target', '1.8', '-proc:none']
    checked('javac', *jopts, *flags, '-cp', cp(classpath), '-d', classes, *sources)
    print('PASS: compiled the Forge observer against cached MCP inputs', flush=True)
    checked('javac', *jopts, *flags, '-cp', cp([classes, *classpath]), '-d', tests,
            HERE / 'ForgeObserverPlanCases.java', SMOKE / 'offline/CheckNativePath.java')
    checked('java', *opts, '-cp', cp([tests, classes, *classpath]), PACKAGE + '.ForgeObserverPlanCases', root)
    checked('java', *opts, '-cp', cp([tests, classes, official_ffd, port, srg_forge, *deps]),
            PACKAGE + '.CheckNativePath', srg_forge)

    mcp, srg = root / 'observer-mcp.jar', root / 'rb-open-world-loose-bee-probe.jar'
    with ZipFile(mcp, 'x', ZIP_DEFLATED) as jar:
        for entry in sorted(classes.rglob('*.class')):
            jar.writestr(ZipInfo(entry.relative_to(classes).as_posix()), entry.read_bytes(), ZIP_DEFLATED)
    checked('java', *opts, '-cp', cp([special_source, *classpath]), 'net.md_5.specialsource.SpecialSource',
            '--in-jar', mcp, '--out-jar', srg, '--srg-in', mapping, '--live')
    with ZipFile(mcp) as source, ZipFile(srg) as mapped:
        payload = [f for f in mapped.namelist() if not f.endswith('/') and f != 'META-INF/MANIFEST.MF']
        require(sorted(payload) == sorted(source.namelist()) and all(
            name.startswith(PREFIX) and mapped.read(name)[:8] == b'\xca\xfe\xba\xbe\0\0\0\x34' for name in payload),
            'Unexpected SRG payload or non-Java-8 observer class')
    recorder, window, candidate = (checked('javap', *jopts, '-classpath', srg, '-c', '-p', RECORDER + suffix, show=False)
                                   for suffix in ('', '$Window', '$Candidate'))
    (root / 'observer-srg.javap.txt').write_text(recorder + window + candidate, encoding='utf-8')
    native['verify_srg'](recorder + window + candidate)
    verify_binding(recorder, window)
    print('PASS: SRG getSeed + wrong-world early return, both settings gates, raw plan digest, witness/v1 numeric seed, no pair claim')
    srg_cases = root / 'srg-cases'
    srg_cases.mkdir()
    print('Running the plan cases again against the SRG observer and Forge', flush=True)
    checked('java', *opts, '-cp', cp([tests, srg, official_ffd, port, srg_forge, *deps]),
            PACKAGE + '.ForgeObserverPlanCases', srg_cases)
    print(f'SRG SHA-256 {sha(srg)}  {srg}', flush=True)


if __name__ == '__main__':
    main()
