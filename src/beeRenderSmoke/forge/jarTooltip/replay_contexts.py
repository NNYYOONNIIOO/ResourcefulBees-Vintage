"""Cold-read a world-context session, without reserving a slot or starting Java."""
import argparse
import json
from pathlib import Path
import re
import runpy
from types import SimpleNamespace
from zipfile import BadZipFile

RUNNER = runpy.run_path(str(Path(__file__).resolve().with_name('run.py')))


def replay(session, port_sha, probe_sha):
    session = session.resolve(strict=True)
    root = session.parent
    proof = json.loads(session.read_bytes())
    exits = (proof.get('launcher_exit'), proof.get('jvm_exit'))
    if (session.name != 'session.json' or proof.get('scenario') != RUNNER['WORLD_SCENARIO']
            or proof.get('verdict') != 'CAPTURED_REVIEW_REQUIRED' or proof.get('image_review_required') is not True
            or proof.get('error') is not None or any(type(code) is not int or code != 0 for code in exits)):
        raise ValueError('Not a completed world-context capture awaiting image review')
    logs = proof['logs']
    if (set(logs) != {'desktop.txt', 'client.log'} or any(RUNNER['sha'](root / n) != h for n, h in logs.items())
            or RUNNER['confirmed_exit'](root / 'desktop.txt', proof['launcher_exit']) != 0):
        raise ValueError('World-context logs or JVM exit no longer match')
    args = SimpleNamespace(**{k: Path(proof['paths'][k]) for k in
                              ('java', 'gradle_home', 'installer', 'port_jar', 'ffd_jar', 'probe_jar')},
                           expect_port_sha256=port_sha, expect_probe_sha256=probe_sha,
                           world_contexts=True, capture_zh_cn=False, icon_animation=False)
    _, hashes = RUNNER['inputs'](args)
    if (hashes != proof['sha256'] or (proof['forge'], proof['ffd']) !=
            (RUNNER['FORGE'], f'{RUNNER["FFD"]} / {RUNNER["STOCK"]["FFD_FILE_ID"]}')):
        raise ValueError('World-context stock runtime inputs no longer match')
    captured = proof['captured']
    if (set(captured) != {'result.json', *(n + '.png' for n in RUNNER['WORLD_CASES'])}
            or any(RUNNER['sha'](root / n) != h for n, h in captured.items())):
        raise ValueError('World-context result or PNG SHA-256 mismatch')
    RUNNER['verify_world'](json.loads((root / 'result.json').read_bytes()), proof['run_id'], captured, root)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('session', type=Path)
    cli.add_argument('--expect-port-sha256', required=True)
    cli.add_argument('--expect-probe-sha256', required=True)
    args = cli.parse_args()
    pins = (args.expect_port_sha256.lower(), args.expect_probe_sha256.lower())
    if not all(re.fullmatch(r'[0-9a-f]{64}', h) for h in pins):
        cli.error('Expected complete independent port and sidecar SHA-256 pins')
    try:
        replay(args.session, *pins)
    except (BadZipFile, KeyError, OSError, TypeError, ValueError) as error:
        cli.exit(1, f'{error}\n')
    print(f'CAPTURED_REVIEW_REQUIRED (cold hashes and native stage records OK): {args.session}')


if __name__ == '__main__':
    main()
