#!/usr/bin/env python3
"""One preregistered Forge terrain lane; plan/check never start a process or reserve a slot."""

import argparse
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
import host as h


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest='mode')
    plan = commands.add_parser('plan', help='print the frozen lane and its global schedule neighbors')
    plan.add_argument('--lane-id', required=True)
    for mode in ('check', 'run'):
        cmd = commands.add_parser(mode, help=('read-only input and optional archive-prefix preflight' if mode == 'check'
                                            else 'live only when explicitly authorized by main'))
        cmd.add_argument('--lane-id', required=True)
        cmd.add_argument('--receipts-root', type=Path, required=(mode == 'run'))
        for name in ('java', 'gradle-home', 'port-jar', 'ffd-jar', 'probe-jar', 'pinset'):
            cmd.add_argument('--' + name, type=Path, required=True)
        cmd.add_argument('--pinset-sha256', required=True)
        if mode == 'run':
            cmd.add_argument('--execute', action='store_true', required=True, help='explicit live authorization; never implied by plan/check')
    args = cli.parse_args(argv)
    if args.mode is None:
        cli.print_help()
        return 0
    try:
        if args.mode == 'plan':
            result = h.describe(*h.pick(h.C['read_frame'](), args.lane_id)) | dict(status='PLAN_NOT_LAUNCHED', run_authorized=False)
        else:
            prepared = h.prepare(args)
            if args.mode == 'check':
                result = h.describe(prepared.ordered, prepared.index, prepared.spec) | dict(
                    status='INPUTS_CHECKED_NOT_LAUNCHED', run_authorized=False,
                    schedule_prefix='checked' if prepared.campaign is not None else 'not_checked',
                    pinset_sha256=prepared.pinset_sha, inputs_sha256=prepared.inputs,
                    classpath_count=len(prepared.engine), java=str(prepared.java))
            else:
                result = h.run_lane(prepared, execute=args.execute)
        print(json.dumps(result, indent=2))
        return 2 if result['status'] == h.C['FAILED'] else 0
    except h.CAUGHT as error:
        cli.exit(2, f'Forge host {args.mode} rejected: {type(error).__name__}: {error}\n')


if __name__ == '__main__':
    sys.exit(main())
