"""Compare completed Forge item matrices, optionally checking the pinned NeoForge vertical results."""

import argparse
import hashlib
import math
from pathlib import Path
import re

FORGE_GUARD = {"water", "lava", "air"}
UNCHANGED = {"ordinary_lava", "scheduled_lava_bounce", "lava_with_adjacent_honey", "water_with_adjacent_honey",
             "ffd_waterlogged_stair", "ffd_waterlogged_stair_with_adjacent_honey", "ffd_sinking_rule_water",
             "heel_outside_deflated_box"}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def read(path, sentinel, counts):
    lines = path.read_text(encoding="utf-8").splitlines()
    require(lines and lines[-1] == sentinel, f"Wrong sentinel: {path}")
    rows = {}
    for line in lines:
        match = re.fullmatch(r"(item|current|control)=(\S+) case=(\S+) (.+)", line)
        if match:
            group, medium, case, data = match.groups()
            key = (group, medium, case)
            require(key not in rows, f"Duplicate {key}: {path}")
            rows[key] = data
    require(tuple(sum(key[0] == group for key in rows) for group in ("item", "current", "control")) == counts,
            f"Wrong row counts: {path}")
    return rows


def forge(path, mode):
    return read(path, f"PASS RB112 HONEY ITEM {mode}: 96 still/shifts, 6 currents, 10 controls", (96, 6, 10))


def steps(row):
    return [dict(re.findall(r"(\w+)=([^ }]+)", step)) for step in row.split(" next{")]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--before", required=True, type=Path)
    parser.add_argument("--after", required=True, type=Path)
    parser.add_argument("--other-after", type=Path, help="also require mapped and SRG outputs to be identical")
    parser.add_argument("--reference", type=Path)
    args = parser.parse_args()
    before, after = forge(args.before, "legacy"), forge(args.after, "parity")
    require(before.keys() == after.keys(), "Forge matrices use different case keys")
    if args.other_after:
        require(forge(args.other_after, "parity") == after, "Mapped and SRG results differ")
    protected = {key for key in before if (key[0] != "control" and key[1] in FORGE_GUARD) or key[2] in UNCHANGED}
    require(len(protected) == 45, "Incomplete unchanged-control matrix")
    for key in protected:
        require(before[key] == after[key], f"Unexpected changed control: {key}")
    for case in ("above", "fall", "no_gravity_deep"):
        key = ("item", "honey", case)
        require(float(steps(before[key])[0]["vy"]) != float(steps(after[key])[0]["vy"]), f"Honey did not change: {case}")
    if args.reference:
        ref = read(args.reference, "PASS RB26 HONEY ITEM: 96 still/shifts, 6 currents", (96, 6, 0))
        honey = {key for key in ref if key[1] not in FORGE_GUARD}
        require(len(honey) == 65, "Incomplete NeoForge honey matrix")
        compared = 0
        for key in honey:
            left, right = steps(ref[key]), steps(after[key])
            require(len(left) == len(right), f"Wrong tick count: {key}")
            for pre, post in zip(left, right):
                for field in ("dy", "vy"):
                    require(math.isclose(float(pre[field]), float(post[field]), rel_tol=0, abs_tol=2e-8),
                            f"Vertical mismatch: {key} {field} {pre[field]} vs {post[field]}")
                compared += 1
        print(f"PASS RB26/RB112 HONEY ITEM: {len(honey)} rows, {compared} matched vertical ticks")
    print(f"PASS RB112 HONEY ITEM REGRESSION: {len(protected)} unchanged water/lava/air/FFD and edge controls")
    for path in filter(None, (args.before, args.after, args.other_after, args.reference)):
        print(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.resolve()}")


if __name__ == "__main__":
    main()
