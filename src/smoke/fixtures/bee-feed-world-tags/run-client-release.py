"""Stage and run only the world-feed-tag probe on the stock Forge client (Windows)."""

import argparse
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile, ZipInfo


HERE = Path(__file__).resolve().parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('java', 'gradle-home', 'installer', 'port-jar', 'ffd-jar', 'probe-jar', 'private-launcher', 'scratch'):
        parser.add_argument('--' + arg, required=True, type=Path)
    opt = parser.parse_args()
    scratch = opt.scratch.resolve()
    if scratch.exists() or any((parent / '.git').exists() for parent in scratch.parents):
        parser.error('--scratch must be a new directory outside Git')
    for key in ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar', 'private_launcher'):
        setattr(opt, key, getattr(opt, key).resolve(strict=True))

    stock = runpy.run_path(str(HERE.parent / 'honey-boating' / 'stage-release.py'))
    sha = stock['sha']
    try:
        stock['pinned_ffd'](opt.ffd_jar)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    with ZipFile(opt.port_jar) as jar:
        if b'func_73863_a' not in jar.read('com/teamresourceful/resourcefulbees/client/GuiBeepedia.class'):
            parser.error('--port-jar must be the reobfuscated release JAR')
    with ZipFile(opt.probe_jar) as jar:
        prefix = 'com/teamresourceful/resourcefulbees/smoke/'
        if (prefix + 'BeeFeedWorldTagChecks.class' not in jar.namelist()
                or b'func_71410_x' not in jar.read(prefix + 'CoalSmokeMod.class')):
            parser.error('--probe-jar must be the SRG Beepedia probe built with the world-feed smoke')

    scratch.mkdir(parents=True)
    client, home, tmp = (scratch / path for path in ('client', 'home', 'tmp'))
    mods, fixtures = client / 'mods', client / 'fixture-input'
    mods.mkdir(parents=True)
    fixtures.mkdir()
    home.mkdir()
    tmp.mkdir()
    artifacts = {}
    for name, original in (('resourcefulbees-port.jar', opt.port_jar), (stock['FFD_FILE'], opt.ffd_jar),
                           ('rb-beepedia-smoke.jar', opt.probe_jar)):
        staged = stock['stage'](original, mods, name, reuse_input=name == stock['FFD_FILE'])
        artifacts[name] = sha(staged, 'sha256')
        if artifacts[name] != sha(original, 'sha256'):
            raise RuntimeError(f'Staging changed {original}')
    shutil.copytree(HERE / 'bees', client / 'config/resourcefulbees/bees')
    packs = {}
    for source in sorted((HERE / 'packs').iterdir()):
        archive = fixtures / (source.name + '.zip')
        with ZipFile(archive, 'w') as jar:
            for path in sorted(source.rglob('*')):
                if path.is_file():
                    jar.writestr(ZipInfo(path.relative_to(source).as_posix()), path.read_bytes())
        packs[archive.name] = sha(archive, 'sha256')
    (client / 'options.txt').write_text('lang:en_us\nguiScale:2\noverrideWidth:1024\noverrideHeight:768\n'
                                        'fullscreen:false\nmaxFps:30\nnoRealms:true\n', encoding='utf-8')
    cp, natives, assets, index, forge = stock['organize'](opt.gradle_home, opt.installer, client)
    args = ['-Xmx2G', f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Djava.library.path={natives}',
            f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}', '-Dfile.encoding=UTF-8',
            '-Dforge.logging.console.level=info', '-Dresourcefulbees.smoke.beeFeedWorldTags=true', '-cp',
            os.pathsep.join(map(str, cp)), forge['mainClass'], '--version', forge['id'], '--username', 'RBFeedTagProbe',
            '--gameDir', str(client), '--assetsDir', str(assets), '--assetIndex', index,
            '--uuid', 'a0d45c9dae0f7823a17123d27719528e', '--accessToken', '0', '--userType', 'legacy',
            '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge']
    spec, log, desktop = (scratch / n for n in ('spec.json', 'client.log', 'desktop.txt'))
    stock['write_json'](spec, {'executable': str(opt.java), 'cwd': str(client), 'args': args, 'environment': {
        'TMP': str(tmp), 'TEMP': str(tmp),
        'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                             '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}})
    env = {key: value for key, value in os.environ.items() if key.upper() not in ('_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS')}
    with desktop.open('wb') as output:
        rc = subprocess.run([sys.executable, '-B', str(opt.private_launcher), str(spec), str(log)],
                            stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT, env=env, timeout=460).returncode

    sentinel = client / 'coal-smoke-result.txt'
    result = sentinel.read_text(encoding='utf-8').strip() if sentinel.is_file() else None
    prefix = '[bee feed world tags] '
    evidence = [line.split(prefix, 1)[1] for line in log.read_text(encoding='utf-8', errors='replace').splitlines()
                if prefix in line and 'world packet barrier' not in line] if log.is_file() else []
    remaining = [str(path.relative_to(client)) for path in (client / 'saves').glob('*/datapacks/*.zip') if path.name in packs]
    passed = (rc == 0 and result == 'PASS' and not remaining and any(line.startswith('PASS:') for line in evidence)
              and not any(line.startswith('MISMATCH ') for line in evidence))
    receipt = {'forge': forge['id'], 'jvm_exit': rc, 'result': result, 'passed': passed, 'artifact_sha256': artifacts,
               'pack_sha256': packs, 'remaining_fixture_packs': remaining, 'observations': evidence,
               'screenshots': {p.name: sha(p, 'sha256') for p in sorted(client.glob('world-feed-*.png'))},
               'client_log': str(log), 'sentinel': str(sentinel), 'desktop': str(desktop)}
    stock['write_json'](scratch / 'verified-results.json', receipt)
    for line in evidence:
        print(line)
    print(f'{"PASS" if passed else "FAIL"} (JVM {rc}, sentinel {result!r}): {scratch / "verified-results.json"}')
    return 0 if passed else 1


if __name__ == '__main__':
    sys.exit(main())
