"""Run the separate R88 bone-reload matrix in the shared stock window; --check-only is read-only."""
import argparse
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from uuid import uuid4
from zipfile import BadZipFile

import common as c
import verify

SLOT = runpy.run_path(str(c.SRC / 'smoke/tools/runtime_slot.py'))
LAUNCHER = c.SRC / 'smoke/tools/win_private_desktop.py'
LOG4J = c.SRC / 'beekeeperSaveSmoke/log4j2-headless.xml'
SENTINEL = 'CAPTURED RB112 ANGRY RESOURCE PACK '  # Frozen BeeRenderProbe branch; witness also requires its own nonce/protocol.
OUTPUTS = ('live-bone.json', 'live-bone-frames.gz', 'bee-render-result.txt')
JAVA_ENV = {'_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'CLASSPATH'}


def stage(root, probe, proof):
    profile, home, tmp = (root / name for name in ('client', 'home', 'tmp'))
    mods = profile / 'mods'
    mods.mkdir(parents=True)
    home.mkdir()
    tmp.mkdir()
    for source, name, digest in ((c.PORT, 'resourcefulbees.jar', c.PORT_SHA),
                                 (c.FFD, c.STOCK['FFD_FILE'], c.STOCK['FFD_SHA256']),
                                 (probe, c.PROBE_JAR, proof['probe_sha256'])):
        c.pin(c.STOCK['stage'](source, mods, name), digest)
    proof['fixtures'] = c.stage_fixtures(profile, c.PORT)
    (profile / 'options.txt').write_text('fullscreen:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n'
                                         'renderDistance:3\nmaxFps:30\nclouds:false\nfboEnable:true\n', encoding='ascii')
    cp, natives, assets, index, forge = c.STOCK['organize'](c.GRADLE_HOME, c.INSTALLER, profile)
    env = {**dict.fromkeys(('HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA'), str(home)),
           **dict.fromkeys(('TEMP', 'TMP', 'TMPDIR'), str(tmp)),
           'JAVA_TOOL_OPTIONS': '-Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9 '
                                '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9'}
    args = ['-Xmx2G', '-XX:-UsePerfData', '-Drb112.beeRenderProbe.angryResourcePack=true', f'-Drb112.liveBone.run={proof["run"]}',
            f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}', f'-Dio.netty.native.workdir={tmp}', f'-Djava.library.path={natives}',
            f'-Dorg.lwjgl.librarypath={natives}', f'-Dnet.java.games.input.librarypath={natives}',
            f'-Dlog4j.configurationFile={LOG4J.as_uri()}', '-Dfile.encoding=UTF-8', '-cp', os.pathsep.join(map(str, cp)),
            forge['mainClass'], '--username', 'RBLiveBone', '--version', forge['id'], '--gameDir', str(profile),
            '--assetsDir', str(assets), '--assetIndex', index, '--uuid', 'dac57211bb754b2e91a32c95f734b6b0', '--accessToken', '0',
            '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--versionType', 'Forge',
            '--width', '640', '--height', '480']
    spec = root / 'spec.json'
    c.STOCK['write_json'](spec, dict(executable=str(c.JAVA_HOME / 'java.exe'), cwd=str(profile), args=args, environment=env))
    return profile, spec


def confirmed_exit(path, launcher_code):
    text = path.read_text(encoding='utf-8', errors='replace')
    layout = re.findall(r'^Input desktop: ([^\r\n]+); private child desktop: ([^\r\n]+)$', text, re.MULTILINE)
    pid = re.findall(r'^Private child PID: [1-9][0-9]*$', text, re.MULTILINE)
    code = re.findall(r'^Private child exit: ([0-9]+)$', text, re.MULTILINE)
    if len(layout) == len(pid) == len(code) == 1:
        n = int(code[0])
        if n != 259 and n == (launcher_code & 0xffffffff) and layout[0][0].casefold() != layout[0][1].rsplit('\\', 1)[-1].casefold():
            return n
    return None


def verify_evidence(evidence, proof):
    witness = json.loads((evidence / OUTPUTS[0]).read_text(encoding='utf-8'))
    c.require((evidence / OUTPUTS[2]).read_text(encoding='utf-8').strip() == SENTINEL + witness['gpu'],
              'Missing frozen host capture sentinel')
    c.require(proof['jvm_exit'] == confirmed_exit(evidence / 'desktop.txt', proof['launcher_exit']) == 0,
              'Did not observe a clean private JVM exit')
    return verify.verify(witness, evidence / OUTPUTS[1], proof['run'], proof['fixtures'])


def run(probe, digest, name):
    c.require(os.name == 'nt', 'Only the existing Windows private desktop launcher is supported')
    scratch = (c.VALIDATION / 'run').resolve(strict=True)
    c.require(scratch == (c.VALIDATION.resolve(strict=True) / 'run'), 'Expected the real validation run directory')
    receipts = SLOT['receipt_directory'](scratch, None)
    c.require(receipts == scratch.parent / 'receipts' and receipts.is_dir(), 'Expected the real external receipts directory')
    evidence = receipts / name
    c.require(not evidence.exists() and not evidence.is_symlink(), 'Choose a new evidence name; never overwrite a receipt')
    root, identity = SLOT['reserve_runtime'](scratch)
    attempted = False
    proof = dict(verdict='FAIL', run=uuid4().hex, forge=c.STOCK['FORGE'],
                 ffd=f'{c.STOCK["FFD_VERSION"]} / {c.STOCK["FFD_FILE_ID"]}',
                 port_sha256=c.PORT_SHA, ffd_sha256=c.STOCK['FFD_SHA256'], forge_installer_sha256=c.FORGE_SHA,
                 probe_sha256=digest, jvm_exit=None, launcher_exit=None)
    try:
        evidence.mkdir()
        try:
            profile, spec = stage(root, probe, proof)
            shutil.copyfile(spec, evidence / 'spec.json')
            desktop, log = evidence / 'desktop.txt', evidence / 'client.log'
            env = {k: v for k, v in os.environ.items() if k.upper() not in JAVA_ENV}
            with desktop.open('xb') as out:
                attempted = True
                proof['launcher_exit'] = subprocess.run([sys.executable, '-B', str(LAUNCHER), str(spec), str(log)],
                    cwd=root, env=env, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,
                    timeout=465, creationflags=subprocess.CREATE_NO_WINDOW).returncode
            proof['jvm_exit'] = confirmed_exit(desktop, proof['launcher_exit'])
            for path in (*(profile / name for name in OUTPUTS), profile / 'resourcepacks' / c.PACK,
                         *(profile / 'config/resourcefulbees/bees' / name for name in sorted(proof['fixtures']['definitions']))):
                if path.is_file():
                    shutil.copyfile(path, evidence / path.name)
            c.require(not any((profile / 'crash-reports').glob('*.txt')), 'Client wrote a crash report; inspect client.log')
            frames, proof['pixels'], proof['failures'] = verify_evidence(evidence, proof)
            verify.contact_sheet(evidence / 'contact.png', frames)
            if not proof['failures']:
                proof['verdict'] = 'PASS'
        except (AssertionError, OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as failure:
            proof['error'] = str(failure)
        finally:
            proof['evidence_sha256'] = {p.name: c.sha(p) for p in sorted(evidence.iterdir()) if p.is_file()}
            c.STOCK['write_json'](evidence / 'session.json', proof)
        print(f'{proof["verdict"]}: {evidence / "session.json"}')
        return int(proof['verdict'] != 'PASS')
    finally:
        if not attempted or proof['jvm_exit'] is not None:
            SLOT['discard_runtime'](scratch, root, identity)
        else:
            print(f'Private JVM exit unconfirmed; retained slot {root}', file=sys.stderr)


def replay(path):
    proof = json.loads((path / 'session.json').read_text(encoding='utf-8'))
    c.require(proof['port_sha256'] == c.PORT_SHA and proof['ffd_sha256'] == c.STOCK['FFD_SHA256']
              and proof['forge_installer_sha256'] == c.FORGE_SHA, 'Unexpected archived inputs')
    required = {*OUTPUTS, 'desktop.txt', 'client.log', c.PACK, 'contact.png',
                *(c.CASE + case + '.json' for case in ('base', 'add'))}
    c.require(required <= proof['evidence_sha256'].keys(), 'Incomplete archived evidence manifest')
    for name, digest in proof['evidence_sha256'].items():
        c.require(Path(name).name == name and (path / name).resolve(strict=True).parent == path,
                  'Receipt contains a path outside its directory')
        c.pin(path / name, digest)
    c.pin(path / c.PACK, proof['fixtures']['pack'])
    for name, digest in proof['fixtures']['definitions'].items():
        c.require(name in {c.CASE + case + '.json' for case in ('base', 'add')}, 'Unexpected fixture name')
        c.pin(path / name, digest)
    _, pixels, failures = verify_evidence(path, proof)
    c.require(pixels == proof['pixels'] and failures == proof['failures'] and (not failures) == (proof['verdict'] == 'PASS'),
              'Archived verdict disagrees with replayed GPU readbacks')
    print(f'{"FAIL_REPRODUCED" if failures else "PASS_REPLAY"}: {path}')
    return int(bool(failures))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--probe', type=Path)
    cli.add_argument('--probe-sha256')
    cli.add_argument('--evidence-name')
    group = cli.add_mutually_exclusive_group()
    group.add_argument('--check-only', action='store_true')
    group.add_argument('--replay', type=Path)
    args = cli.parse_args()
    try:
        if args.replay:
            return replay(args.replay.resolve(strict=True))
        c.require(args.probe and args.probe_sha256, 'Pass --probe and the SHA-256 from offline.json')
        probe = args.probe.resolve(strict=True)
        c.stock_inputs()
        digest = c.verify_probe(probe)
        c.require(args.probe_sha256.lower() == digest, 'Probe does not match the frozen build hash')
        if args.check_only:
            source, changed, definitions = c.fixtures(c.PORT)
            print(json.dumps(dict(status='INPUTS_OK_NOT_GPU', port=c.PORT_SHA, probe=digest,
                                  ffd=c.STOCK['FFD_SHA256'], bundled_geometry=c.hash_bytes(source),
                                  packed_geometry=c.hash_bytes(changed), definitions=sorted(definitions)), indent=2))
            return 0
        c.require(args.evidence_name and re.fullmatch(r'r88-live-bone-ffd171-[a-z0-9][a-z0-9-]*', args.evidence_name),
                  'Choose --evidence-name r88-live-bone-ffd171-<new-suffix>')
        return run(probe, digest, args.evidence_name)
    except (BadZipFile, OSError, ValueError, KeyError, TypeError) as error:
        cli.exit(1, f'{error}\n')


if __name__ == '__main__':
    sys.exit(main())
