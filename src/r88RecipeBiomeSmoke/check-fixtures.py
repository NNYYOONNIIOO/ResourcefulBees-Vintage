"""Exercise the exact R88 packs with mapped copies of the pinned R87/FFD archives; no game or Gradle."""
import argparse
import os
from pathlib import Path
import subprocess

import lane


def inverse_tsrg(source):
    # This mapping has identity class names, so method descriptors are unchanged.
    for line in source.read_text(encoding='ascii').splitlines():
        words = line.split()
        if line.startswith('\t'):
            lane.require(len(words) in (2, 3), 'Unexpected member mapping: ' + line)
            yield '\t' + ' '.join((words[-1], *words[1:-1], words[0]))
        else:
            lane.require(len(words) == 2 and words[0] == words[1], 'Non-identity class mapping: ' + line)
            yield line


def check(args):
    base = lane.BASE
    args.port_jar, args.port_sha256 = lane.PORT, lane.PORT_SHA
    args.probe_jar = lane.candidate_path(args.candidate)
    runner = lane.runner()
    cache, paths = runner['available'](args, runner['pins'](args))
    validation = base['VALIDATION']
    recorded = validation / 'tmp/r87-recipe-biome-tag/classpath.txt'
    # Reuse the previous offline dependency list only, not its port classes, resources
    # or mapped FFD. Both mod JARs below are derived from the pinned SRG inputs.
    deps = [p for p in map(Path, recorded.read_text(encoding='utf-8-sig').strip().split(os.pathsep))
            if p.is_relative_to(cache) and not p.name.startswith('farmers-future-delight-')]
    lane.require(sum(p.name == 'forge-1.12.2-14.23.5.2859_mapped_snapshot_20171003-1.12.jar' for p in deps) == 1,
                 'Need the cached mapped Forge 2859 dependencies from the R87 check')
    lane.require(all(p.resolve(strict=True).is_relative_to(cache) for p in deps), 'Redirected cached dependency')
    special = base['STOCK']['cached_jar'](cache, 'net.md-5/SpecialSource/1.8.3', 'SpecialSource-1.8.3-shaded.jar')

    out = lane.local_dir(args.output)
    out.mkdir(parents=True)
    temp, home, classes = (out / name for name in ('tmp', 'home', 'classes'))
    for folder in (temp, home, classes):
        folder.mkdir()
    isolated = dict.fromkeys(('TMP', 'TEMP', 'TMPDIR'), str(temp)) | dict.fromkeys(
        ('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home))
    drop = {'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH', *isolated}
    env = {key: value for key, value in os.environ.items() if key.upper() not in drop} | isolated
    log = out / 'quiet.xml'
    log.write_text('<Configuration><Loggers><Root level="error"/></Loggers></Configuration>', encoding='ascii')
    flags = ['-XX:-UsePerfData', f'-Djava.io.tmpdir={temp}', f'-Duser.home={home}', f'-Dlog4j.configurationFile={log}']
    java = base['JAVA']
    javac = java.with_name('javac.exe')
    kw = dict(env=env, cwd=out, check=True, timeout=120)
    version = subprocess.run([java, *flags, '-version'], capture_output=True, **kw).stderr
    lane.require(b'version "1.8.0_202"' in version and b'64-Bit' in version, 'Use Java 8u202 x64')
    mapping = out / 'to-mcp.tsrg'
    mapping.write_text('\n'.join(inverse_tsrg(validation / 'port-build/build/createMcpToSrg/output.tsrg')) + '\n', encoding='ascii')
    cp = os.pathsep.join(map(str, (special, paths['port'], paths['ffd'], *deps)))
    mapped = []
    for role in ('port', 'ffd'):
        output = out / f'{role}-mcp-for-offline.jar'
        subprocess.run([java, *flags, '-cp', cp, 'net.md_5.specialsource.SpecialSource', '--live',
                        '-i', paths[role], '-o', output, '-m', mapping], **kw)
        mapped.append(output)
    cp = os.pathsep.join(map(str, (*mapped, *deps)))
    subprocess.run([javac, *('-J' + flag for flag in flags), '-proc:none', '-encoding', 'UTF-8',
                    '-cp', cp, '-d', classes, lane.HERE / 'R88FixtureCheck.java'], **kw)
    subprocess.run([java, *flags, '-cp', str(classes) + os.pathsep + cp,
                    'com.teamresourceful.resourcefulbees.data.R88FixtureCheck', paths['probe'], out / 'packs'], **kw)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--candidate', type=lane.label, default='candidate-01')
    cli.add_argument('--output', type=lane.label, default='check-01')
    cli.add_argument('--probe-sha256', type=lane.BASE['CONTRACT']['digest'], required=True)
    cli.add_argument('--gradle-home', type=Path, default=lane.BASE['CACHE'])
    check(cli.parse_args())
