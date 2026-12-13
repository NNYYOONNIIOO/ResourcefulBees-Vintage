"""Offline-only Nether Wastes input pins and quiescent Forge world footprint audit."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import stat
import sys
from zipfile import BadZipFile, ZipFile
import zlib


PROTOCOL = Path(__file__).with_name("protocol.json")
PROTOCOL_SHA256 = "7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922"
FFD = "inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
FFD_CLASSES = ("NetherGeneration", "NetherGeneration$GenerationData", "NetherBiomeSource", "ChunkGeneratorNether")
FFD_PACKAGE = "xy177/farmersfuturedelight/common/world/nether"
REFERENCE = "colony-controller-ui/source-rebuild-26.3"
PATCHED = "build/moddev/artifacts/minecraft-patched-26.3.0.46-beta.jar"
READY = "controller-client-ready.json"

LOCK = "session.lock"
MARKER = "data/ffd_nether_generation.dat"
ENGINE = "modern_nether_v1"
# Forge MapStorage's unnamed root compound, one data compound, one string, two ENDs.
MARKER_NBT = b"\x0a\x00\x00\x0a\x00\x04data\x08\x00\x06Engine\x00\x10" + ENGINE.encode("ascii") + b"\x00\x00"
MARKER_LIMIT = 256
EMPTY_HEADER = bytes(8192)
REGION = re.compile(r"DIM-1/region/r\.(0|-?[1-9][0-9]{0,7})\.(0|-?[1-9][0-9]{0,7})\.mca")
# Ancestors of the two allowed file kinds plus the stock empty bootstrap directories.
# Forge WorldSpecificSaveHandler also creates empty DIM-1/data during the idcounts lookup.
DIRS = {"data", "data/functions", "data/advancements", "playerdata", "structures", "DIM-1", "DIM-1/data", "DIM-1/region"}
REQUIRED = {LOCK, MARKER}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def load_protocol():
    raw = PROTOCOL.read_bytes()
    require(sha(raw) == PROTOCOL_SHA256, "Frozen protocol bytes changed")
    return json.loads(raw)


def pinned(path, digest, inspect=None):
    with path.open("rb") as file:
        require(hashlib.file_digest(file, "sha256").hexdigest() == digest, f"{path}: SHA-256 mismatch")
        if inspect is not None:
            file.seek(0)
            with ZipFile(file) as jar:
                return inspect(jar)
    return None


def ffd_classes(jar):
    return {name: sha(jar.read(f"{FFD_PACKAGE}/{name}.class")) for name in FFD_CLASSES}


def reference_settings(jar):
    def data(key):
        return json.loads(jar.read(f"data/minecraft/{key}.json"))

    normal = data("worldgen/world_preset/normal")["dimensions"]["minecraft:the_nether"]
    settings = {"type": "minecraft:noise", "settings": "minecraft:nether",
                "biome_source": {"type": "minecraft:multi_noise", "preset": "minecraft:nether"}}
    require(normal == {"type": "minecraft:the_nether", "generator": settings}, "Wrong normal Nether preset")
    dimension = data("dimension_type/the_nether")
    heights = {key: dimension[key] for key in ("min_y", "height", "logical_height")}
    require(heights == {"min_y": 0, "height": 256, "logical_height": 128} and dimension["has_ceiling"] is True,
            "Wrong Nether dimension height or ceiling")
    noise = data("worldgen/noise_settings/nether")["noise"]
    require(noise["min_y"] == 0 and noise["height"] == 128, "Wrong Nether noise height")
    require(data("worldgen/multi_noise_biome_source_parameter_list/nether") == {"preset": "minecraft:nether"},
            "Wrong multi-noise parameter list")
    return {"normal_nether": normal, **heights, "noise_height": noise["height"]}


def verify_pins(root, protocol):
    ffd = protocol["forge"]
    ref = protocol["reference"]
    classes = pinned(root / FFD, ffd["ffd_sha256"], ffd_classes)
    modern = pinned(root / REFERENCE / PATCHED, ref["patched_sha256"], reference_settings)
    pinned(root / REFERENCE / READY, ref["ready_receipt_sha256"])
    return {"ffd_sha256": ffd["ffd_sha256"], "ffd_class_sha256": classes,
            "reference_patched_sha256": ref["patched_sha256"], "reference_ready_sha256": ref["ready_receipt_sha256"],
            "reference_bundled_nether": modern}


def verify_marker(raw):
    # Stock GZIPOutputStream has no filename/comment/extra flags, mtime or XFL.
    # OS byte is 0 in the pinned Forge JDK 8; 255 denotes unspecified OS in newer JDKs.
    require(18 <= len(raw) <= MARKER_LIMIT and raw[:9] == b"\x1f\x8b\x08\x00\x00\x00\x00\x00\x00"
            and raw[9] in (0, 255), f"{MARKER}: expected bounded stock-style gzip")
    decoder = zlib.decompressobj(31)
    try:
        plain = decoder.decompress(raw, len(MARKER_NBT) + 1)
    except zlib.error as error:
        raise ValueError(f"{MARKER}: invalid gzip: {error}") from error
    require(decoder.eof and not decoder.unused_data and not decoder.unconsumed_tail and plain == MARKER_NBT,
            f"{MARKER}: expected exactly one gzip member containing only data.Engine={ENGINE}")


def verify_lock(raw):
    require(len(raw) == 8 and int.from_bytes(raw, "big", signed=True) > 0,
            f"{LOCK}: expected one positive big-endian Java long")


def region_path(name):
    match = REGION.fullmatch(name)
    # RegionFileCache uses Java int chunk coordinates shifted right by 5.
    return match is not None and all(-(1 << 26) <= int(x) < (1 << 26) for x in match.groups())


def reparse(info):
    return stat.S_ISLNK(info.st_mode) or bool(
        getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def checked_root(world):
    root = world.absolute()
    require(".." not in root.parts, f"Use an explicit world path without '..': {root}")
    for path in (*reversed(root.parents), root):
        info = path.lstat()  # Do not resolve through junctions or symlinks first.
        require(stat.S_ISDIR(info.st_mode) and not reparse(info), f"Unsafe or non-directory world path: {path}")
    return root


def audit_world(world, phase):
    """Inspect a stable world directory. Never call a game save/region API."""
    require(phase in ("scout", "census"), "Expected scout or census audit phase")
    root = checked_root(world)
    files = {}

    def visit(directory):
        for path in directory.iterdir():
            name = path.relative_to(root).as_posix()
            info = path.lstat()
            require(not reparse(info), f"Unexpected symlink/reparse point: {name}")
            if stat.S_ISDIR(info.st_mode):
                require(name in DIRS, f"Unexpected directory: {name}")
                visit(path)
                continue
            require(stat.S_ISREG(info.st_mode) and info.st_nlink == 1, f"Not a plain, unlinked file: {name}")
            if name == LOCK:
                limit = 8
            elif name == MARKER:
                limit = MARKER_LIMIT
            elif phase == "census" and region_path(name):
                limit = len(EMPTY_HEADER)
            else:
                raise ValueError(f"Unexpected {phase} world file: {name}")
            with path.open("rb") as file:
                raw = file.read(limit + 1)
            if name == LOCK:
                verify_lock(raw)
            elif name == MARKER:
                verify_marker(raw)
            else:
                require(raw == EMPTY_HEADER, f"{name}: expected exactly two zero sectors (empty query header)")
            files[name] = sha(raw)

    visit(root)
    require(REQUIRED <= files.keys(), f"Missing stock initialization files: {', '.join(sorted(REQUIRED - files.keys()))}")
    return {"phase": phase, "files_sha256": files, "engine_marker": ENGINE,
            "empty_region_headers": len(files) - len(REQUIRED)}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    cmds = parser.add_subparsers(dest="command", required=True)
    pins = cmds.add_parser("pins", help="read the already cached FFD and fixed modern input artifacts")
    pins.add_argument("--validation-root", required=True, type=Path)
    footprint = cmds.add_parser("footprint", help="read a quiescent Forge Nether pilot world directory")
    footprint.add_argument("--world", required=True, type=Path)
    footprint.add_argument("--phase", required=True, choices=("scout", "census"))
    args = parser.parse_args(argv)
    try:
        protocol = load_protocol()
        if args.command == "pins":
            status = "offline_pins_match"
            evidence = verify_pins(args.validation_root, protocol)
        else:
            status = "allowed_footprint_only"
            evidence = audit_world(args.world, args.phase)
    except (OSError, ValueError, KeyError, BadZipFile) as error:
        print(f"Nether offline check rejected input: {error}", file=sys.stderr)
        return 2
    print(json.dumps({"status": status, "protocol_sha256": PROTOCOL_SHA256,
                      "runtime_observed": False, **evidence}, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
