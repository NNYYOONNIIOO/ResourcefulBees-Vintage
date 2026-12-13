"""Offline replay contract and write-phase provisioning for the R73 survival workbench."""
import base64
import binascii
import hashlib
import json
import re
import uuid
from pathlib import Path, PurePosixPath

MOD = "resourcefulbees"
STEM = "r73_amber"
SCHEMA = "rb-r73-native-crafting/v1"
WORLD = "rb112-r73-data"
CONFIG = f"config/{MOD}"
CRAFTING = f"{CONFIG}/resources/data/{MOD}/recipe/crafting"
BOTTLE = "minecraft:glass_bottle"
BUCKET = "minecraft:bucket"
FFD_HONEY = "farmers_future_delight:honey_bottle"
HONEY_BLOCK = f"{MOD}:{STEM}_honey_block"
HONEY_BOTTLE = f"{MOD}:{STEM}_honey_bottle"
HONEY_BUCKET = f"{MOD}:{STEM}_honey_bucket"
COMB = f"{MOD}:{STEM}_honeycomb"
COMB_BLOCK = f"{MOD}:{STEM}_honeycomb_block"
COAL_COMB = f"{MOD}:coal_honeycomb"
STOCK_BUCKET = f"{MOD}:honey_bucket"
COAL_COMB_BLOCK = f"{MOD}:coal_honeycomb_block"
COAL_RECIPE = f"{MOD}:crafting/coal_honeycomb_block"

DEFINITIONS = {
    f"{CONFIG}/honey/{STEM}.json": {
        "resourcefulbees:bottle/v1": {}, "resourcefulbees:block/v1": {}, "resourcefulbees:fluid/v1": {},
    },
    f"{CONFIG}/honeycombs/{STEM}.json": {"honeycomb": {"block": True, "edible": False}},
}


def _compact(symbol, incoming, outgoing):
    return {"type": "minecraft:crafting_shaped", "category": "misc", "pattern": [symbol * 2] * 2,
            "key": {symbol: incoming}, "result": {"id": outgoing}}


def _loose(outgoing, count, *incoming):
    return {"type": "minecraft:crafting_shapeless", "category": "misc", "ingredients": list(incoming),
            "result": {"id": outgoing, **({"count": count} if count != 1 else {})}}


HONEY_EXPORTS = {
    "honey_block": _compact("H", HONEY_BOTTLE, HONEY_BLOCK),
    "honey_bottle": _loose(HONEY_BOTTLE, 4, HONEY_BLOCK, BOTTLE, BOTTLE, BOTTLE, BOTTLE),
    "bottle_to_bucket": _loose(HONEY_BUCKET, 1, BUCKET, HONEY_BOTTLE, HONEY_BOTTLE, HONEY_BOTTLE, HONEY_BOTTLE),
    "bucket_to_bottle": _loose(HONEY_BOTTLE, 4, BOTTLE, BOTTLE, BOTTLE, BOTTLE, HONEY_BUCKET),
    "block_to_bucket": _loose(HONEY_BUCKET, 1, HONEY_BLOCK, BUCKET),
    "bucket_to_block": _loose(HONEY_BLOCK, 1, HONEY_BUCKET),
}
COMB_EXPORTS = {"honeycomb_block": _compact("C", COMB, COMB_BLOCK), "honeycomb": _loose(COMB, 4, COMB_BLOCK)}
EXPORTS = {**HONEY_EXPORTS, **COMB_EXPORTS}


def _export_path(name):
    return f"{CRAFTING}/{STEM}_{name}.json"


def _recipe_id(name):
    return f"{MOD}:crafting/{STEM}_{name}"


def _stack(item, count=1):
    return {"id": item, "count": count, "meta": 0, "tagged": False}


def _grid(slots):
    return [slots.get(pos, {}) for pos in range(9)]


def _state(slots=None, recipe="", output=None, cursor=None):
    # Gson's default omits object members set to JsonNull; the sidecar emits explicit empty objects.
    return {"grid": _grid(slots or {}), "recipe": recipe, "result": output or {}, "cursor": cursor or {}}


def _at(positions, item):
    return {pos: _stack(item) for pos in positions}


# Hand-specified grid snapshots. Do not derive post-click grids from recipe JSON or item code;
# this is the independent accounting oracle for native SlotCrafting and its remainders.
GRIDS = {
    "honey_block": (_at((0, 1, 3, 4), HONEY_BOTTLE), _at((0, 1, 3, 4), BOTTLE)),
    "honey_bottle": ({**_at((2, 4, 6), BOTTLE), 0: _stack(BOTTLE, 2), 8: _stack(HONEY_BLOCK, 2)},
                     {0: _stack(BOTTLE), 8: _stack(HONEY_BLOCK)}),
    "bottle_to_bucket": ({**_at((0, 2, 6, 8), HONEY_BOTTLE), 4: _stack(BUCKET)}, _at((0, 2, 6, 8), BOTTLE)),
    "bucket_to_bottle": ({**_at((1, 3, 5, 7), BOTTLE), 4: _stack(HONEY_BUCKET)}, {4: _stack(BUCKET)}),
    "block_to_bucket": ({0: _stack(BUCKET, 2), 7: _stack(HONEY_BLOCK)}, {0: _stack(BUCKET)}),
    "bucket_to_block": ({8: _stack(HONEY_BUCKET)}, {8: _stack(BUCKET)}),
    "honeycomb_block": ({**_at((5, 7, 8), COMB), 4: _stack(COMB, 2)}, {4: _stack(COMB)}),
    "honeycomb": ({6: _stack(COMB_BLOCK, 2)}, {6: _stack(COMB_BLOCK)}),
    "bundled_coal_comb": (_at((0, 1, 3, 4), COAL_COMB), {}),
    "bundled_honey_bucket": ({**_at((0, 2, 6, 8), FFD_HONEY), 4: _stack(BUCKET)}, _at((0, 2, 6, 8), BOTTLE)),
    "reject_missing_bottle": ({**_at((0, 2, 6), HONEY_BOTTLE), 4: _stack(BUCKET)}, None),
    "reject_comb_shape": (_at((0, 1, 3, 8), COMB), None),
}


def _expected_results(name, *, loaded):
    if name == "bundled_coal_comb":
        return COAL_RECIPE, _stack(COAL_COMB_BLOCK)
    if name == "bundled_honey_bucket":
        return STOCK_BUCKET, _stack(STOCK_BUCKET)
    if loaded and name in EXPORTS:
        result = EXPORTS[name]["result"]
        return _recipe_id(name), _stack(result["id"], result.get("count", 1))
    return "", {}


def _require(condition, message):
    if not condition:
        raise ValueError(f"R73 crafting: {message}")


def _equal(actual, expected, label):
    # bool and float must not stand in for measured integer item counts, window IDs or success counts.
    _require(type(actual) is type(expected), f"{label}: wrong value type")
    if type(expected) is dict:
        _require(actual.keys() == expected.keys(), f"{label}: wrong fields")
        for key, value in expected.items():
            _equal(actual[key], value, f"{label}.{key}")
    elif type(expected) is list:
        _require(len(actual) == len(expected), f"{label}: wrong length")
        for i, (observed, required) in enumerate(zip(actual, expected)):
            _equal(observed, required, f"{label}[{i}]")
    else:
        _require(actual == expected, f"{label}: expected {expected!r}, got {actual!r}")


def _check_real_path(root, relative, *, create=False):
    current = root
    for part in PurePosixPath(relative).parts:
        current = current / part
        _require(not current.is_symlink() and current.resolve() == current, f"linked config directory: {current}")
        if create:
            current.mkdir(exist_ok=True)
        _require(not current.exists() or current.is_dir(), f"not a config directory: {current}")
    return current


def prepare(profile: Path):
    """Seed only the local honey and comb definitions; never write exported crafting recipes."""
    _require(profile.is_dir() and not profile.is_symlink(), "expected an existing test profile directory")
    root = profile.resolve(strict=True)
    craft = _check_real_path(root, CRAFTING)
    _require(not any(craft.rglob(f"{STEM}_*.json")), "stale generated recipes before writer startup")
    for relative in DEFINITIONS:
        _check_real_path(root, PurePosixPath(relative).parent.as_posix())
        path = root / relative
        _require(not path.exists() and not path.is_symlink(), f"fixture already exists: {relative}")
    for relative, value in DEFINITIONS.items():
        _check_real_path(root, PurePosixPath(relative).parent.as_posix(), create=True)
        with (root / relative).open("xb") as fixture:
            fixture.write((json.dumps(value, separators=(",", ":")) + "\n").encode("utf-8"))


def _unique_object(pairs):
    value = {}
    for key, item in pairs:
        _require(key not in value, f"duplicate JSON key {key!r}")
        value[key] = item
    return value


def _file_contents(observed, expected, label):
    _require(type(observed) is dict and observed.keys() == expected.keys(), f"{label}: wrong file set")
    for path, definition in expected.items():
        entry = observed[path]
        _require(type(entry) is dict and set(entry) == {"size", "sha256", "bytes_b64"}, f"{path}: wrong fingerprint fields")
        count, digest, encoded = entry["size"], entry["sha256"], entry["bytes_b64"]
        _require(type(count) is int and 0 < count <= 4096 and type(digest) is str and type(encoded) is str
                 and len(encoded) == 4 * ((count + 2) // 3), f"{path}: invalid fingerprint sizes or types")
        try:
            raw = base64.b64decode(encoded, validate=True)
        except (binascii.Error, ValueError) as problem:
            raise ValueError(f"{path}: invalid base64 evidence") from problem
        _require(len(raw) == count and hashlib.sha256(raw).hexdigest() == digest
                 and base64.b64encode(raw).decode("ascii") == encoded, f"{path}: file bytes do not match their fingerprint")
        _equal(json.loads(raw.decode("utf-8"), object_pairs_hook=_unique_object), definition, path)


def _validate_identity(proof, meta, phase):
    _require(type(proof) is dict and type(meta) is dict, f"{phase}: expected evidence and run metadata objects")
    nonce, player, tick = meta.get("run"), meta.get("player"), meta.get("world_tick")
    _require(type(nonce) is str and re.fullmatch(r"[0-9a-f]{32}", nonce), f"{phase}: wrong run nonce")
    _require(type(player) is str and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", player)
             and uuid.UUID(player).int != 0, f"{phase}: wrong player UUID")
    _require(type(tick) is int and 0 < tick < 2**63, f"{phase}: wrong world tick")
    _require(meta.get("phase") == phase and meta.get("world") == WORLD, f"{phase}: wrong world or phase metadata")
    _equal({key: proof.get(key) for key in ("schema", "phase", "world", "player", "world_tick")},
           {"schema": SCHEMA, "phase": phase, "world": WORLD, "player": player, "world_tick": tick}, phase)


def _validate_workbench(proof, writing):
    bench = proof.get("workbench")
    _require(type(bench) is dict, "missing native workbench evidence")
    window = bench.get("window_id")
    _require(type(window) is int and 1 <= window <= 100, "invalid native window ID")
    states = {"on_open": _state(), "before_close": _state()}
    if writing:
        states.update(before_commands=_state(), after_commands=_state())
    _equal(bench, {"block": "minecraft:crafting_table", "container": "net.minecraft.inventory.ContainerWorkbench",
                   "result_slot": "net.minecraft.inventory.SlotCrafting", "window_id": window,
                   "closed_and_restored": True, **states}, f"{proof['phase']}.workbench")


def validate_pair(write_evidence, read_evidence, write_meta, read_meta):
    """Require real export-only write behavior, then native output picks from those exact files on reboot."""
    _validate_identity(write_evidence, write_meta, "write")
    _validate_identity(read_evidence, read_meta, "read")
    _require(read_meta["run"] == write_meta["run"] and read_meta["player"] == write_meta["player"]
             and read_meta["world_tick"] > write_meta["world_tick"], "reader did not resume the writer's player/world")
    common = {"schema", "phase", "world", "player", "world_tick", "fixtures", "workbench", "files", "registry"}
    _require(set(write_evidence) == common | {"files_before", "registry_before", "commands", "before", "after"}
             and set(read_evidence) == common | {"cases"}, "wrong lane fields for write/read")
    _validate_workbench(write_evidence, True)
    _validate_workbench(read_evidence, False)

    _file_contents(write_evidence["fixtures"], DEFINITIONS, "definitions")
    exports = {_export_path(name): value for name, value in EXPORTS.items()}
    _file_contents(write_evidence["files"], exports, "generated crafting files")
    _equal(read_evidence["fixtures"], write_evidence["fixtures"], "reader definitions byte identity")
    _equal(read_evidence["files"], write_evidence["files"], "reader recipe byte identity")
    _equal(write_evidence["files_before"], {}, "before export")
    _equal(write_evidence["commands"], [
        {"command": f"/{MOD} generate recipe {command}", "sender": "minecraft_server", "success_count": 1,
         "new_files": sorted(_export_path(name) for name in files)}
        for command, files in (("honey", HONEY_EXPORTS), ("honeycomb", COMB_EXPORTS))
    ], "write.commands")
    for proof, field, loaded in ((write_evidence, "registry_before", False), (write_evidence, "registry", False),
                                 (read_evidence, "registry", True)):
        _equal(proof[field], {_recipe_id(name): loaded for name in EXPORTS}, f"{proof['phase']}.{field}")

    previews = {name: _state(slots, *_expected_results(name, loaded=False)) for name, (slots, _) in GRIDS.items()}
    _equal(write_evidence["before"], previews, "pre-command native previews")
    _equal(write_evidence["after"], previews, "post-command native previews")

    executed = {}
    for name, (slots, remaining) in GRIDS.items():
        recipe, output = _expected_results(name, loaded=True)
        # Of these fixed grids only the two stacked comb blocks leave a complete second recipe.
        next_recipe, next_output = (recipe, output) if name == "honeycomb" else ("", None)
        executed[name] = {"filled": _state(slots, recipe, output), "clicked": output,
                          "craft_events": [output] if recipe else [], "inventory_unchanged": True,
                          "after": _state(slots if remaining is None else remaining,
                                          next_recipe, next_output, cursor=output)}
    _equal(read_evidence["cases"], executed, "native pickup/accounting")
    return True
