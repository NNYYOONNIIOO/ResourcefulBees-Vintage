"""Capture one modern Controller profile in the private desktop and publish the raw evidence."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import time

import preflight as p

RUNTIME = runpy.run_path(str(p.HERE.parents[1] / 'smoke/tools/runtime_slot.py'))


def write_json(path, data):
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(data, stream, indent=2)
        stream.write('\n')


def receipt_name(value):
    if not re.fullmatch(r'rb26-[a-z0-9][a-z0-9-]{0,63}', value):
        raise argparse.ArgumentTypeError('Use a new rb26-<name> directory basename')
    return value


def child_exited(path, code):
    if code is None or code == 259:  # STILL_ACTIVE is not a child exit.
        return False
    log = path.read_text(encoding='utf-8', errors='replace') if path.is_file() else ''
    return (re.findall(r'^Private child exit: (\d+)$', log, re.MULTILINE) == [str(code)]
            and len(re.findall(r'^Private child PID: [1-9]\d*$', log, re.MULTILINE)) == 1)


def preserve(runtime, evidence):
    game = runtime / 'game'
    files = {}
    for source, name in (('build.log', 'build.log'), ('desktop.txt', 'desktop.txt'), ('client.log', 'client.log'),
                         ('game/logs/latest.log', 'latest.log'), ('game/controller-entry.json', 'controller-entry.json')):
        path = runtime / source
        if path.is_file():
            final = path.rename(evidence / name)
            files[name] = p.digest(final)
    for source, name in ((game / 'screenshots', 'receipt-screenshots'), (game / 'crash-reports', 'crash-reports'),
                         (game / 'debug', 'game-debug')):
        if source.is_dir():
            final = source.rename(evidence / name)
            for path in final.iterdir():
                if path.is_file():
                    files[f'{name}/{path.name}'] = p.digest(path)
    for report in runtime.glob('hs_err_pid*.log'):
        final = report.rename(evidence / report.name)
        files[final.name] = p.digest(final)
    return files


def validated_capture(evidence, files, preflight):
    if 'controller-entry.json' not in files:
        return None
    entry = evidence / 'controller-entry.json'
    if files[entry.name] != p.digest(entry):
        return None
    data = json.loads(entry.read_bytes())
    requested = [p.SCENE_PNGS[scene] for scene in preflight['scenes']]
    status = data.get('status')
    shots = data.get('screenshots', {})
    native_unavailable = data.get('nativeUnavailable', {})
    unavailable = data.get('unavailable', {})
    if (data.get('profile') != preflight['profile'] or data.get('requested') != requested
            or set(native_unavailable) - set(requested)
            or list(shots) != [name for name in requested if name not in native_unavailable]
            or {name: unavailable[name] for name in requested if name in unavailable} != native_unavailable
            or {f'receipt-screenshots/{name}': shot['sha256'] for name, shot in shots.items()}
            != {name: sha for name, sha in files.items() if name.startswith('receipt-screenshots/')}):
        return None
    if not native_unavailable and status == 'captured_review_required':
        return {'capture_status': status}
    # A partial receipt is not a pass. Only the measured short-window preference can be omitted this way.
    if (status == 'partial_capture_review_required' and preflight['profile'] == 'compact'
            and native_unavailable == {p.SCENE_PNGS['10']: 'compact_preferred_not_reached_by_mouse_or_tab'}):
        action = data['nativeActions']['continuation']['preferredInput']
        _, _, visible_width, visible_height = action['targetVisibleBounds']
        focus_indexes = action['tabFocusIndexes']
        if (action['method'] == 'not_reached' and action['mouseClippedEvenAtMaxScroll'] is True
                and visible_width > 0 and visible_height == 0 and len(focus_indexes) == 5
                and all(type(i) is int and -1 <= i < 4 for i in focus_indexes)):
            return {'capture_status': status, 'native_unavailable': native_unavailable}
    return None


def run(args):
    p.require(os.name == 'nt', 'The modern client requires the Windows private desktop launcher')
    parent = p.REFERENCE_ROOT / 'reference-captures'
    parent.mkdir(exist_ok=True)
    p.require(parent.resolve(strict=True) == parent, f'Expected the non-linked evidence directory {parent}')
    evidence = parent / args.receipt_name
    evidence.mkdir()  # Existing evidence names are never reusable.
    receipt = evidence / 'receipt.json'
    audit = p.audit(args.build or p.default_build(args.baseline), args.version_json, args.client_jar,
                    args.java_home, args.profile, args.scenes, args.baseline)
    preflight = evidence / 'preflight.json'
    write_json(preflight, audit)
    proof = {'baseline': args.baseline, 'profile': args.profile, 'scenes': args.scenes,
             'preflight_sha256': p.digest(preflight), 'runner_sha256': p.digest(Path(__file__)),
             'runtime': str(p.SLOT), 'launch_attempted': False, 'exit_code': None, 'child_exit_confirmed': False,
             'passed': False}
    runtime, identity = None, None
    retain = False
    try:
        if audit['blockers']:
            proof['error'] = audit['blockers']
        else:
            runtime, identity = RUNTIME['reserve_runtime'](p.SLOT.parent)
            p.stage_owned_slot(audit, runtime, identity)
            print(f'Claimed {runtime}; {args.profile} -> {evidence}', flush=True)
            plan = audit['plan']
            env = {k: v for k, v in os.environ.items() if k.upper() not in plan['environment']} | plan['environment']
            launch = {'cwd': runtime, 'env': env, 'stdin': subprocess.DEVNULL,
                      'stderr': subprocess.STDOUT, 'creationflags': subprocess.CREATE_NO_WINDOW}
            with (runtime / 'build.log').open('xb') as log:
                for step in ('javac_argv', 'jar_argv'):
                    subprocess.run(plan[step], check=True, timeout=60, stdout=log, **launch)
            proof['probe_sha256'] = p.digest(runtime / 'game/mods/rb26-controller-fixture.jar')
            if args.start_delay:
                time.sleep(args.start_delay)
            with (runtime / 'desktop.txt').open('xb') as log:
                proof['launch_attempted'] = True
                proof['exit_code'] = subprocess.run(plan['private_desktop_argv'], timeout=480, stdout=log, **launch).returncode
    except (OSError, ValueError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        proof['error'] = str(error) or type(error).__name__
    finally:
        if runtime is not None:
            proof['child_exit_confirmed'] = child_exited(runtime / 'desktop.txt', proof['exit_code'])
            retain = proof['launch_attempted'] and not proof['child_exit_confirmed']
            if not retain:
                proof['files_sha256'] = preserve(runtime, evidence)
                try:
                    if proof['exit_code'] == 0 and proof['child_exit_confirmed'] and 'error' not in proof:
                        capture = validated_capture(evidence, proof['files_sha256'], audit)
                        if capture is not None:
                            proof.update(capture)
                            proof['passed'] = capture['capture_status'] == 'captured_review_required'
                except (ValueError, TypeError, KeyError) as error:
                    proof['error'] = str(error)
        proof['slot_policy'] = ('retain_unconfirmed' if retain else 'discard_after_receipt') if runtime else 'not_reserved'
        write_json(receipt, proof)
        if runtime is not None and not retain:
            RUNTIME['discard_runtime'](p.SLOT.parent, runtime, identity)
    partial = proof.get('capture_status') == 'partial_capture_review_required'
    verdict = 'CAPTURED, REVIEW REQUIRED' if proof['passed'] else 'PARTIAL CAPTURE, REVIEW REQUIRED' if partial else 'FAIL'
    print(f'{verdict} {receipt}')
    return 0 if proof['passed'] else 3 if partial else 2 if audit['blockers'] else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--receipt-name', type=receipt_name, required=True)
    parser.add_argument('--start-delay', type=int, default=0, metavar='SECONDS',
                        help='optional coordination pause after claiming the slot and compiling (0–120 seconds)')
    parser.add_argument('--baseline', choices=(p.HISTORICAL, p.REBUILD), default=p.HISTORICAL)
    parser.add_argument('--profile', choices=p.DISPLAY, required=True)
    parser.add_argument('--scenes', type=p.scene_subset, default=p.DEFAULT_SCENES, metavar=','.join(p.SCENES))
    parser.add_argument('--build', type=Path)
    parser.add_argument('--version-json', type=Path, default=p.WORK / 'inputs/mc-26.3.json')
    parser.add_argument('--client-jar', type=Path, required=True, help='Pinned unpatched Mojang client identity input')
    parser.add_argument('--java-home', type=Path, default=Path('D:/java25'))
    args = parser.parse_args()
    if not 0 <= args.start_delay <= 120:
        parser.error('--start-delay must be 0–120 seconds')
    return run(args)


if __name__ == '__main__':
    sys.exit(main())
