"""Compare the fixed 26.3 and before/after Forge physical move matrices."""

import argparse
import hashlib
import math
from pathlib import Path
import runpy


ITEM = runpy.run_path(str(Path(__file__).resolve().parent.parent / "item-reference/compare.py"))
require = ITEM["require"]


def matrix(path, sentinel):
    lines = path.read_text(encoding="utf-8").splitlines()
    require(lines and lines[-1] == sentinel, f"Wrong horizontal sentinel: {path}")
    rows = {}
    for line in lines:
        if line.startswith("speed="):
            row = dict(field.split("=", 1) for field in line.split())
            name = row.pop("speed")
            require(name not in rows and set(row) == {"dx", "dy", "dz", "vx", "vy", "vz", "ground"},
                    f"Bad or duplicate horizontal row {name}: {path}")
            rows[name] = row
    require(len(rows) == 28, f"Incomplete horizontal matrix: {path}")
    return rows


def close(left, right):
    return math.isclose(float(left), float(right), rel_tol=0, abs_tol=1e-9)


def compare_speed(before, after, reference):
    require(before.keys() == after.keys() == reference.keys(), "Different move matrices")
    changed = set()
    for key, new in after.items():
        old, modern = before[key], reference[key]
        require(all(old[f] == new[f] for f in ("dx", "dy", "dz", "vy", "ground")), f"Forge move/vertical changed: {key}")
        require(all(close(new[f], modern[f]) for f in ("dx", "dy", "dz", "vx", "vz")) and new["ground"] == modern["ground"],
                f"Reference horizontal mismatch: {key}")
        if key != "bubble_over_honey":  # FFD applies bubble vertical speed inside the legacy move callback.
            require(close(new["vy"], modern["vy"]), f"Reference vertical mismatch: {key}")
        if (old["vx"], old["vz"]) != (new["vx"], new["vz"]):
            changed.add(key)
    require(changed == {"ordinary_item", "rainbow_pig", "custom_no_push", "custom_no_swim", "flow_above_surface",
                       "enter", "zero_self_move", "pig_below_inside_cutoff", "item_below_inside_cutoff",
                       "orb_below_inside_cutoff", "player", "piston_move"}, f"Wrong cases changed: {sorted(changed)}")
    print("PASS RB26/RB112 HONEY HORIZONTAL: 28 matched moves; 12 speed changes; 16 unchanged controls")


def compare_regression(before, after):
    before_motion, after_motion = [p / "honey-motion-result.txt" for p in (before, after)]
    motion = [p.read_text(encoding="utf-8").splitlines()[1:] for p in (before_motion, after_motion)]
    require(motion[0] == motion[1] and len(motion[0]) == 46, "Original current/drop/basic item evidence changed")
    before_items, after_items = [p / "honey-item-result.txt" for p in (before, after)]
    old, new = [ITEM["forge"](p, "parity") for p in (before_items, after_items)]
    require(old.keys() == new.keys(), "Different dropped-item matrices")
    ticks = 0
    for key, data in old.items():
        old_steps, new_steps = ITEM["steps"](data), ITEM["steps"](new[key])
        require(len(old_steps) == len(new_steps), f"Dropped item tick count changed: {key}")
        for prior, current in zip(old_steps, new_steps):
            fields = ("dy", "vy", "vy0", "wetBefore", "wet", "dead", "depth", "noGravity")
            require(all(prior[f] == current[f] for f in fields), f"Dropped item vertical/contact changed: {key}")
            ticks += 1
    key = ("current", "honey", "stream")
    print("Ordinary honey stream end vx: " + ITEM["steps"](old[key])[0]["vx"] + " -> " + ITEM["steps"](new[key])[0]["vx"])
    print(f"PASS RB112 HONEY HORIZONTAL REGRESSION: 45 unchanged motion rows; {ticks} unchanged vertical/contact item ticks")
    return (before_motion, after_motion, before_items, after_items)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("before", "after", "reference"):
        parser.add_argument("--" + name, required=True, type=Path)
    parser.add_argument("--regression-before", type=Path, help="profile directory with full original matrices")
    parser.add_argument("--regression-after", type=Path)
    args = parser.parse_args()
    if bool(args.regression_before) != bool(args.regression_after):
        parser.error("provide both regression profiles or neither")
    paths = (args.before, args.after, args.reference)
    compare_speed(matrix(args.before, "PASS RB112 HONEY HORIZONTAL baseline: 28 moves"),
                  matrix(args.after, "PASS RB112 HONEY HORIZONTAL parity: 28 moves"),
                  matrix(args.reference, "PASS RB26 HONEY HORIZONTAL: 28 moves"))
    if args.regression_before:
        paths += compare_regression(args.regression_before, args.regression_after)
    for path in paths:
        print(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.resolve()}")


if __name__ == "__main__":
    main()
