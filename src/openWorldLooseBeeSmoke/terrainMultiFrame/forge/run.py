#!/usr/bin/env python3
"""Offline Forge multiframe build/check/verify; deliberately no game launcher or slot operations."""

import argparse
import json
from pathlib import Path
import subprocess
import sys
from zipfile import BadZipFile

sys.dont_write_bytecode = True
import adapter as a


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    modes = cli.add_subparsers(dest='mode', required=True)
    builder = modes.add_parser('build', help='compile, remap and check using cached Java 8; no game')
    for key in ('jdk', 'gradle-home', 'base-probe'):
        builder.add_argument('--' + key, type=Path, required=True)
    builder.add_argument('--mapping', type=Path, default=a.VALIDATION / 'port-build/build/createMcpToSrg/output.tsrg')
    builder.add_argument('--ffd-jar', type=Path, default=a.FFD)
    builder.add_argument('--jar-out', type=Path)
    check = modes.add_parser('check', help='check the frozen inputs and external two-probe pinset; no slot')
    check.add_argument('--seed-index', type=int, choices=range(1, 5), required=True)
    check.add_argument('--band', choices=list('NMF'), required=True)
    for key in ('gradle-home', 'port-jar', 'ffd-jar', 'probe-jar'):
        check.add_argument('--' + key, type=Path, required=True)
    verify = modes.add_parser('verify', help='replay both common raw data and archived Forge audit; no slot')
    verify.add_argument('--receipt', type=Path, required=True)
    for subcommand in (check, verify):
        subcommand.add_argument('--pinset', type=Path, required=True)
        subcommand.add_argument('--pinset-sha256', required=True)
    args = cli.parse_args(argv)
    try:
        if args.mode == 'build':
            from build import build
            result = build(args)
        elif args.mode == 'check':
            frame = a.C['read_frame']()
            spec = a.C['lane'](frame, 'forge', args.seed_index, args.band)
            pins = a.C['read_pinset'](a.stable(args.pinset), args.pinset_sha256)
            paths, classpath, _ = a.preflight(frame, args.port_jar, args.ffd_jar, args.probe_jar, args.gradle_home, pins['forge'])
            result = a.C['lane_ref'](spec) | dict(status='INPUTS_CHECKED_NOT_OBSERVED', frame_sha256=a.C['FRAME_SHA'],
                         pinset_sha256=args.pinset_sha256, probe_sha256=pins['forge'],
                         inputs={key: str(path) for key, path in paths.items()}, classpath_count=len(classpath),
                         forge_chunk_limit=spec['forge_chunk_limit'])
        else:
            result = a.verify(args.receipt, a.stable(args.pinset), args.pinset_sha256)
        print(json.dumps(result, indent=2))
        return 0
    except (ValueError, TypeError, OSError, KeyError, BadZipFile, subprocess.SubprocessError) as error:
        cli.exit(2, f'Forge multiframe {args.mode} rejected: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
