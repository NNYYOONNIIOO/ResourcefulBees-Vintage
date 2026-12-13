"""Run the pinned 26.3 CPU-side GeckoLib controller and bone pipeline; never start a game."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
MODDEV = Path('source/build/moddev')
RB26 = 'source/build/libs/resourcefulbees-2.0.1-alpha.1.jar'
PINNED = {
    'resourcefulbees-2.0.1-alpha.1.jar': 'c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7',
    'geckolib-neoforge-26.3-5.5.7.jar': '0ec0677c0e2f24fd5925aabe999dd2af2393662a26b16b00f688cf38838b08e3',
    'minecraft-patched-26.3.0.46-beta.jar': 'f54f851487025489c782acf64dacc36cfee5cc6b65276c1ba1e620ec50d5cd2c',
    'neoforge-26.3.0.46-beta-universal.jar': 'eb2d6034bc8c4c602f530d1268abdf013cf830539beb4d8d664ce5272f50c81b',
}
MOD_METADATA = '''modLoader="javafml"
loaderVersion="[1,)"
license="MIT"
[[mods]]
modId="rb26_wing_probe"
version="1.0.0"
displayName="RB26 Headless Wing Probe"
'''


def verify(path):
    with path.open('rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    if digest != PINNED[path.name]:
        raise SystemExit(f'Incorrect pinned input {path}: {digest}')
    print(f'RB26_BEE_WING_PIN {digest} {path}', flush=True)


def quoted_path(path):
    return '"' + path.as_posix() + '"'


def classpath(entries):
    return '"' + ';'.join(p.as_posix() for p in entries) + '"'


def run(tool, flags, scratch, name, env):
    argfile = scratch / (name + '.args')
    argfile.write_text('\n'.join(flags), encoding='utf-8')
    log = scratch / (name + '.log')
    with log.open('wb') as output:
        result = subprocess.run([str(tool), '@' + str(argfile)], cwd=scratch, env=env,
                                stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT,
                                creationflags=subprocess.CREATE_NO_WINDOW, timeout=90)
    print(log.read_text(encoding='utf-8', errors='replace'), end='', flush=True)
    if result.returncode:
        raise SystemExit(f'{tool.name} exited {result.returncode}: {log}')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--baseline', type=Path, required=True, help='fixed agent-rb26-baseline build and runtime inputs')
    cli.add_argument('--jdk', type=Path, required=True, help='Java 25 JDK directory')
    cli.add_argument('--scratch', type=Path, required=True, help='a fresh directory outside any checkout')
    args = cli.parse_args()
    baseline = args.baseline.resolve(strict=True)
    scratch = args.scratch.resolve()
    if scratch.is_relative_to(baseline) or any((p / '.git').exists() for p in (scratch, *scratch.parents)):
        cli.error('choose an external scratch directory')
    scratch.mkdir(parents=True, exist_ok=False)
    mod = baseline / RB26
    verify(mod)
    with ZipFile(mod) as jar:
        for name in ('assets/resourcefulbees/geckolib/models/ore.geo.json',
                     'assets/resourcefulbees/geckolib/animations/bee.animation.json',
                     'data/resourcefulbees/defaults/default_bees/Coal.json'):
            if jar.read(name) != (REPO / 'upstream/26.3/main' / name).read_bytes():
                raise SystemExit(f'Forge and reference have different asset bytes: {name}')
    cp_file = baseline / MODDEV / 'clientRunClasspath.txt'
    option, cp_line = cp_file.read_text(encoding='utf-8').splitlines()
    if option != '-classpath':
        raise SystemExit(f'Unexpected classpath argfile: {cp_file}')
    jars = [Path(s.replace('\\\\', '\\')).resolve(strict=True) for s in cp_line.strip('"').split(';') if s.endswith('.jar')]
    jars = [p for p in jars if not p.name.startswith(('jade-', 'iRmWy6ga-', 'jei-', 'mezz_config-'))]
    for artifact in PINNED.keys() - {mod.name}:
        (pinned,) = [p for p in jars if p.name == artifact]
        verify(pinned)

    java_bin = args.jdk.resolve(strict=True) / 'bin'
    env = {k: v for k, v in os.environ.items() if k not in (
        'JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', 'CLASSPATH')}
    launcher, probe, mods, home, tmp = (scratch / name for name in ('launcher', 'probe', 'mods', 'home', 'tmp'))
    for path in (launcher, probe, mods, home, tmp):
        path.mkdir()
    env.update(JAVA_HOME=str(java_bin.parent), USERPROFILE=str(home), APPDATA=str(home), LOCALAPPDATA=str(home),
               TMP=str(tmp), TEMP=str(tmp))
    for output, source in ((launcher, 'HeadlessWingLaunch.java'), (probe, 'PinnedBeeWingProbe.java')):
        run(java_bin / 'javac.exe', ['-proc:none', '-encoding', 'UTF-8', '-classpath', classpath([mod, *jars]),
                                   '-d', quoted_path(output), quoted_path(HERE / source)], scratch, output.name, env)
    with ZipFile(mods / 'rb26_wing_probe.jar', 'w') as z:
        z.writestr('META-INF/neoforge.mods.toml', MOD_METADATA)
        for fixture in ('bee-fly-clock-frames.csv', 'bee-bob-clock-frames.csv'):
            z.write(REPO / 'src/test/resources' / fixture, fixture)
        for cls in probe.rglob('*.class'):
            z.write(cls, cls.relative_to(probe).as_posix())
    run(java_bin / 'java.exe', ['-Djava.awt.headless=true', '--sun-misc-unsafe-memory-access=allow',
                              '--enable-native-access=ALL-UNNAMED', '--add-opens=java.base/java.lang.invoke=ALL-UNNAMED',
                              '--add-exports=jdk.naming.dns/com.sun.jndi.dns=java.naming', '-XX:ActiveProcessorCount=4',
                              '"-Duser.home=' + home.as_posix() + '"', '"-Djava.io.tmpdir=' + tmp.as_posix() + '"',
                              '-classpath', classpath([launcher, mod, *jars]), 'local.rb26.wings.HeadlessWingLaunch',
                              quoted_path(mod)], scratch, 'java', env)
    if any(scratch.rglob('eula.txt')) or any(scratch.rglob('server.properties')):
        raise SystemExit('Unexpected server files in scratch')


if __name__ == '__main__':
    main()
