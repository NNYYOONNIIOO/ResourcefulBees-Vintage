#!/usr/bin/env python3
"""Check the fixed 26.3 Accelerator evidence and the legacy fallback, without building."""

import argparse
import json
from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import upstream_assets as assets


UPSTREAM = Path(r"D:\GitHub\ResourcefulBees-26.3")
DOMAIN = "assets/resourcefulbees/"
STATE = "blockstates/accelerator.json"
DONOR = "waxed_machine_block"
DONOR_MODEL = f"models/block/{DONOR}.json"
DONOR_TEXTURE = f"textures/block/{DONOR}.png"
ID = re.compile(rb"accel(?:l)?erator", re.IGNORECASE)
ASSET_HINT = re.compile(rb"accel|time[ _-]?(?:warp|machine)|tick[ _-]?(?:boost|speed)", re.IGNORECASE)
JAVA_PREFIX = "com/teamresourceful/resourcefulbees/common/"
DECLARATIONS = {
    JAVA_PREFIX + name for name in (
        "blocks/AcceleratorBlock.java",
        "blockentities/AcceleratorBlockEntity.java",
        "registries/minecraft/ModBlockEntityTypes.java",
        "registries/minecraft/ModBlocks.java",
    )
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def matches(root, pattern):
    return {name for name, path in assets.walk_files(root)
            if pattern.search(name.encode("utf-8")) or pattern.search(path.read_bytes())}


def verify_reference(upstream):
    source = assets.file_hashes(assets.source_paths(upstream))
    archive = assets.verify_snapshot(assets.SNAPSHOT)
    differences = sorted(name for name in source.keys() | archive.keys() if source.get(name) != archive.get(name))
    require(not differences, f"fixed source and archived snapshot differ: {', '.join(differences[:8])}")
    # Scan the whole source resource roots (including datagen cache, not archived), and dev art.
    # The matching snapshot inventory/hashes above cover the archived copy of the assets.
    for directory in ("src/main/resources", "src/generated/resources", "dev_resources"):
        hits = matches(upstream / directory, ASSET_HINT)
        require(not hits, f"review potential upstream Accelerator evidence in {directory}: {', '.join(sorted(hits))}")
    references = matches(upstream / "src/main/java", ID)
    require(references == DECLARATIONS,
            f"review changed upstream Accelerator source references: {', '.join(sorted(references ^ DECLARATIONS))}")
    return len(archive)


def original(scope, name):
    return (assets.SNAPSHOT / scope / (DOMAIN + name)).read_bytes()


def verify_fallback():
    runtime = ROOT / "src/main/resources" / DOMAIN
    entries = sorted(name for name, _ in assets.walk_files(runtime) if ID.search(name.encode("utf-8")))
    require(entries == [STATE], f"expected only the legacy Accelerator blockstate, found {entries}")
    state = (runtime / STATE).read_bytes()
    require(json.loads(state) == {"variants": {"normal": {"model": f"resourcefulbees:{DONOR}"}}},
            "legacy Accelerator #normal no longer aliases the waxed machine block")
    require(json.loads(original("generated", DONOR_MODEL)) == {
        "parent": "minecraft:block/cube_all", "textures": {"all": f"resourcefulbees:block/{DONOR}"},
    }, "waxed machine model no longer resolves to the original cube and texture")
    require(original("main", DONOR_TEXTURE).startswith(b"\x89PNG\r\n\x1a\n"),
            "waxed machine donor texture is not a PNG")
    return state


def verify_package(jar, state):
    names = jar.namelist()
    entries = sorted(name for name in names if name.startswith(DOMAIN) and ID.search(name.encode("utf-8")))
    require(entries == [DOMAIN + STATE], f"expected only the packaged Accelerator blockstate, found {entries}")
    for name, expected in ((STATE, state), (DONOR_MODEL, original("generated", DONOR_MODEL)),
                           (DONOR_TEXTURE, original("main", DONOR_TEXTURE))):
        path = DOMAIN + name
        require(names.count(path) == 1, f"expected exactly one packaged {path}")
        require(jar.read(path) == expected, f"wrong bytes for packaged {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, default=UPSTREAM, help="path to the same fixed 26.3 source tree")
    parser.add_argument("--port-jar", type=Path, help="optional existing 1.12.2 JAR to inspect, not build")
    args = parser.parse_args()
    try:
        count = verify_reference(args.upstream)
        state = verify_fallback()
        if args.port_jar is not None:
            with ZipFile(args.port_jar) as jar:
                verify_package(jar, state)
    except (OSError, ValueError, BadZipFile) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    print(f"PASS: {count} fixed-source files match the verified snapshot; no Accelerator asset or new direct reference found.")
    print("PASS: legacy accelerator#normal aliases the original waxed machine cube; no separate Accelerator asset entry.")
    if args.port_jar is not None:
        print("PASS: existing JAR contains the exact alias and original waxed machine model/PNG (no client bake performed).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
