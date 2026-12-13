"""Use the verified 26.3 ModDev inputs read-only to run the EULA-free GameTest."""
import json
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

here = Path(__file__).resolve().parent
observer = Path(sys.argv[1]).resolve(strict=True)
scratch = Path(sys.argv[2]).resolve()
journey_range = int(sys.argv[3]) if len(sys.argv) > 3 else 6
scenario = sys.argv[4] if len(sys.argv) > 4 else 'unassigned_nectar'
if not 3 <= journey_range <= 26 or (scenario.startswith('unassigned_') and journey_range > 15):
    raise ValueError('Unsupported Flow Hive distance for this fixture')
if scenario not in {'unassigned_nectar', 'assigned_nectar', 'assigned_empty_cooldown', 'unassigned_tired_empty'}:
    raise ValueError('Unknown Flow Hive scenario')
sys.dont_write_bytecode = True
sys.path.insert(0, str(observer))
import observe

pins = observe.inspect_pins()
scratch.mkdir()  # Never reuse an existing game or server directory.
launch = scratch / 'launcher-classes'
probe = scratch / 'probe-classes'
launch.mkdir()
probe.mkdir()
java = observe.JAVA
args = observe.MODDEV
for target, name in ((launch, 'HeadlessFlowHivePoiLaunch.java'), (probe, 'FlowHivePoiProbe.java')):
    subprocess.run([str(java / 'javac.exe'), '@' + str(args / observe.ARGFILES[0]), '--release', '25',
                    '-proc:none', '-encoding', 'UTF-8', '-d', str(target), str(here / name)],
                   env=observe.transport_env(), check=True, timeout=40, cwd=scratch)
original = observe.tokens(args / observe.ARGFILES[0])[1].strip('"')
classpath = scratch / 'classpath.txt'
classpath.write_text(f'-classpath\n"{launch.as_posix()};{original}"\n', encoding='utf-8')
game = scratch / 'game'
(game / 'mods').mkdir(parents=True)
(game / 'config').mkdir()
(game / '.rb26-flowhive-discovery').touch()
(game / 'config/resourceful-config-web.json').write_text('{"enabled":false,"validator":{"type":"false"}}\n', encoding='utf-8')
with ZipFile(game / 'mods/rb26-flowhive-discovery.jar', 'w') as jar:
    jar.write(here / 'neoforge.mods.toml', 'META-INF/neoforge.mods.toml')
    for file in probe.rglob('*.class'):
        jar.write(file, file.relative_to(probe).as_posix())
cmd = [str(java / 'java.exe'), '@' + str(classpath), '@' + str(args / observe.ARGFILES[1]),
       f'-Drb26.flowhive.range={journey_range}', f'-Drb26.flowhive.scenario={scenario}', '-Djava.awt.headless=true', '-Dneoforge.enableGameTest=true', '-XX:ActiveProcessorCount=6', '-Xmx2G',
       '-Dfml.modFolders=' + pins['modFolders'], 'local.rb26.discovery.HeadlessFlowHivePoiLaunch', '--gameDir', str(game)]
(scratch / 'launch.json').write_text(json.dumps(cmd, indent=2), encoding='utf-8')
log = scratch / 'game.log'
with log.open('wb') as out:
    status = subprocess.run(cmd, cwd=game, env=observe.transport_env(), stdin=subprocess.DEVNULL, stdout=out,
                            stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW, timeout=115).returncode
log_text = log.read_text(encoding='utf-8', errors='replace')
result = game / 'flowhive-poi-result.txt'
ok = (status == 0 and result.is_file() and result.read_text(encoding='utf-8').startswith('PASS:')
      and 'All 1 required tests passed' in log_text
      and not any(p.name in {'eula.txt', 'server.properties'} for p in game.rglob('*')))
print('PASS' if ok else 'FAIL', 'JVM exit', status, log)
if ok:
    print(result.read_text(encoding='utf-8').strip())
sys.exit(not ok)
