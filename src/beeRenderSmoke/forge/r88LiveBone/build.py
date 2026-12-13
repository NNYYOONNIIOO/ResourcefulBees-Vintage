"""Compile only this sidecar handler and fixture witness offline against pinned Forge 2859."""
import argparse
import os
from pathlib import Path
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

import common as c


def build(out):
    expected_parent = (c.VALIDATION / 'tmp').resolve(strict=True)
    c.require(expected_parent == c.VALIDATION.resolve(strict=True) / 'tmp', 'Expected the real validation tmp directory')
    c.require(out.parent.resolve(strict=True) == expected_parent and not out.exists() and not out.is_symlink(),
              'Use a new directory immediately under forge-validation/tmp')
    out.mkdir()
    out = out.resolve(strict=True)
    c.stock_inputs()
    c.pin(c.HOST, c.HOST_SHA)
    fg = c.GRADLE_HOME / 'caches/forge_gradle'
    version = '1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12'
    forge = c.pin(fg / f'minecraft_user_repo/net/minecraftforge/forge/{version}/forge-{version}.jar',
                  '7ae7275f240a61d09f64a3bd3386e3de8fad32c0ef713e439f432882f5822f38')
    srg_forge = c.pin(c.VALIDATION / 'tmp/beepedia-bee-row-input/evidence-zxvj32fs/forge-2859-srg-with-access.jar',
                      'f1ac52f6a642f7a475ef921512a0428f6bb6c8b389ba4b77975ef1c27e35c59b')
    special = c.pin(fg / 'maven_downloader/net/md-5/SpecialSource/1.11.0/SpecialSource-1.11.0-shaded.jar',
                    '1551cebac79de89602ab26ee1a7036c3831cdfaeaf3d981f5192c90181c9d03a')
    mapping = c.pin(c.VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg',
                    'a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3')
    libs = [fg / 'minecraft_repo/versions/1.12.2/client-extra.jar']
    for coord in '''
        com.google.code.findbugs/jsr305/3.0.2 org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209
        org.lwjgl.lwjgl/lwjgl_util/2.9.4-nightly-20150209 com.google.guava/guava/21.0
        com.google.code.gson/gson/2.8.0 com.mojang/authlib/1.5.25 io.netty/netty-all/4.1.9.Final
        it.unimi.dsi/fastutil/7.1.0 commons-io/commons-io/2.5 org.apache.commons/commons-lang3/3.5
        commons-codec/commons-codec/1.10 org.apache.logging.log4j/log4j-api/2.15.0
        org.apache.logging.log4j/log4j-core/2.15.0 org.ow2.asm/asm-debug-all/5.2 net.minecraft/launchwrapper/1.12
        net.sf.trove4j/trove4j/3.0.3 org.apache.maven/maven-artifact/3.5.3 java3d/vecmath/1.5.2
        net.sf.jopt-simple/jopt-simple/5.0.3 com.ibm.icu/icu4j-core-mojang/51.2
    '''.split():
        _, artifact, version = coord.split('/')
        libs.append(c.STOCK['cached_jar'](c.GRADLE_HOME, coord, f'{artifact}-{version}.jar'))
    tmp, classes = out / 'tmp', out / 'classes'
    tmp.mkdir()
    classes.mkdir()
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA',
            'CLASSPATH', '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS'}}
    env.update(dict.fromkeys(('TEMP', 'TMP', 'TMPDIR', 'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(tmp)))
    log4j = c.SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
    options = ['-XX:-UsePerfData', '-Djava.awt.headless=true', '-Dfile.encoding=UTF-8', f'-Duser.home={tmp}',
               f'-Djava.io.tmpdir={tmp}', f'-Dio.netty.native.workdir={tmp}', f'-Dlog4j.configurationFile={log4j.as_uri()}']

    def run(name, tool, *args):
        jvm = options if tool == 'java' else ['-J' + opt for opt in options]
        p = subprocess.run([str(c.JAVA_HOME / (tool + '.exe')), *jvm, *map(str, args)], cwd=out, env=env,
                           stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
        (out / (name + '.log')).write_bytes(p.stdout + f'\nEXIT {p.returncode}\n'.encode('ascii'))
        c.require(p.returncode == 0, f'{name} failed; see {out / (name + ".log")}')
        return p.stdout

    def cp(*entries):
        return os.pathsep.join(map(str, entries))

    c.require(b'1.8.0_202' in run('java-version', 'java', '-version'), 'Expected Java 8u202')
    sources = [c.HERE / name for name in ('AngryResourcePackProbe.java', 'OfflineFixtureCheck.java')]
    dependencies = [forge, c.PORT, c.HOST, c.FFD, *libs]
    run('javac', 'javac', '-encoding', 'UTF-8', '-proc:none', '-implicit:none', '-sourcepath', tmp,
        '-cp', cp(*dependencies), '-d', classes, *sources)
    mcp, srg = out / 'classes-mcp.jar', out / 'classes-srg.jar'
    with ZipFile(mcp, 'x', ZIP_DEFLATED) as jar:
        for path in sorted(classes.rglob('*.class')):
            jar.write(path, path.relative_to(classes).as_posix())
    run('remap', 'java', '-cp', cp(special, mcp, *dependencies), 'net.md_5.specialsource.SpecialSource', '--live',
        '--in-jar', mcp, '--out-jar', srg, '--srg-in', mapping)
    probe = out / c.PROBE_JAR
    with ZipFile(c.HOST) as frozen, ZipFile(srg) as patch, ZipFile(probe, 'x', ZIP_DEFLATED) as result:
        for member in frozen.infolist():
            if member.filename != c.HANDLER + '.class':
                result.writestr(member, frozen.read(member.filename))
        for name in sorted(patch.namelist()):
            if name == c.HANDLER + '.class' or name.startswith(c.HANDLER + '$'):
                result.writestr(ZipInfo(name), patch.read(name), compress_type=ZIP_DEFLATED)
    digest = c.verify_probe(probe)
    stage = out / 'fixture-inputs'  # Only JSON/pack here; no mods, saves, game or launch spec.
    receipt = c.stage_fixtures(stage, c.PORT)
    witness_class = 'com.teamresourceful.resourcefulbees.client.OfflineFixtureCheck'
    print(run('fixture-check', 'java', '-cp', cp(srg, c.PORT, srg_forge, c.FFD, *libs), witness_class, stage, c.PORT)
          .decode('utf-8', errors='replace').strip())
    pins = [c.PORT, c.FFD, c.INSTALLER, c.HOST, *sources, forge, srg_forge, special, mapping, *libs,
            *(c.HERE / name for name in ('build.py', 'common.py', 'run.py', 'verify.py', 'test_verify.py'))]
    c.STOCK['write_json'](out / 'offline.json', dict(status='OFFLINE_PASS_NOT_GPU', fixtures=receipt,
                                                    probe_sha256=digest, inputs={str(p): c.sha(p) for p in pins}))
    print(f'{digest}  {probe}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', required=True, type=Path)
    build(parser.parse_args().out.absolute())
