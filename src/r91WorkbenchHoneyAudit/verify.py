"""Compare the R91 workbench assets with the fixed 26.3 and R90 JARs."""

import argparse
import json
from pathlib import Path
from zipfile import ZipFile

UPSTREAM_PATH = "data/resourcefulbees/recipe/"
PORT_PATH = "assets/resourcefulbees/recipes/"
ADDED = {
    "crafting/honey_bucket_to_block",
    "crafting/rainbow_block_to_bucket",
    "crafting/rainbow_bottle_to_bucket",
    "crafting/rainbow_bucket_to_block",
    "crafting/rainbow_bucket_to_bottle",
}
EARLY_IDS = {f"crafting/{name}": name for name in ("breeder", "breed_time_upgrade", "flow_hive")}
UNCHECKED_COMPAT = {f"compat/conversion_{mod}_bucket_to_bucket" for mod in ("cyclic", "inspirations")}
FORGE_SHAPED = {"bee_locator", "crafting/bee_locator"}
FFD_ITEMS = {f"minecraft:{item}": {"item": f"farmers_future_delight:{item}"} for item in (
    "beehive", "campfire", "honey_bottle", "crimson_planks", "warped_planks", "crimson_nylium", "warped_nylium",
)}
LEGACY_ITEMS = {
    "minecraft:grass_block": {"item": "minecraft:grass"},
    "minecraft:prismarine": {"item": "minecraft:prismarine", "data": 0},
    "minecraft:wither_skeleton_skull": {"item": "minecraft:skull", "data": 1},
    **{f"minecraft:{name}_planks": {"item": "minecraft:planks", "data": meta} for meta, name in enumerate(
        ("oak", "spruce", "birch", "jungle", "acacia", "dark_oak")
    )},
}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def read_recipes(path, prefix):
    if path.is_dir():
        folder = path / prefix
        require(folder.is_dir(), f"Missing recipe directory: {folder}")
        return {p.relative_to(folder).as_posix()[:-5]: p.read_bytes() for p in folder.rglob("*.json")}
    with ZipFile(path) as jar:
        names = [n for n in jar.namelist() if n.startswith(prefix) and n.endswith(".json")]
        require(len(set(names)) == len(names), f"Duplicate recipe members in {path}")
        return {n[len(prefix):-5]: jar.read(n) for n in names}


def ingredient(value):
    if isinstance(value, dict):
        require(value == {"neoforge:ingredient_type": "resourcefulbees:bee_jar"}, f"Unsupported component input: {value}")
        return {"type": "resourcefulbees:bee_jar"}
    if value.startswith("#"):
        return {"type": "resourcefulbees:item_tag", "tag": value[1:]}
    return LEGACY_ITEMS.get(value, FFD_ITEMS.get(value, {"item": value}))


def verify(upstream, baseline, candidate):
    require(len(baseline) == 115, "Not the R90 workbench baseline")
    require(set(candidate) - set(baseline) == ADDED,
            f"Unexpected R91 recipe additions/removals: expected new {sorted(ADDED)}, got {sorted(set(candidate) - set(baseline))}")
    changed = [name for name, raw in baseline.items() if candidate.get(name) != raw]
    require(not changed, f"Changed or removed R90 recipe assets: {changed}")
    ordinary = {name: json.loads(raw) for name, raw in upstream.items()}
    ordinary = {name: recipe for name, recipe in ordinary.items()
                if recipe["type"] in {"minecraft:crafting_shaped", "minecraft:crafting_shapeless"}}
    require(len(ordinary) == 118, "Not the fixed 26.3 workbench baseline")
    require(set(ordinary) - set(candidate) == EARLY_IDS.keys() | UNCHECKED_COMPAT, "Unexpected ID gaps in R91")
    for name, recipe in ordinary.items():
        if name in UNCHECKED_COMPAT:
            continue
        actual = json.loads(candidate[EARLY_IDS.get(name, name)])
        expected_type = "forge:ore_shaped" if name in FORGE_SHAPED else recipe["type"]
        require(actual["type"] == expected_type and actual.get("mirrored", True), f"Wrong recipe type or mirroring: {name}")
        require(not recipe.get("group") and not recipe.get("neoforge:conditions"), f"Unexpected upstream metadata: {name}")
        if "pattern" in recipe:
            require(actual["pattern"] == recipe["pattern"], f"Wrong pattern: {name}")
            require(actual["key"] == {k: ingredient(v) for k, v in recipe["key"].items()}, f"Wrong shaped inputs: {name}")
        else:
            require(actual["ingredients"] == [ingredient(v) for v in recipe["ingredients"]], f"Wrong shapeless inputs: {name}")
        expected_item = recipe["result"]["id"]
        if expected_item == "minecraft:honey_block":
            expected_item = "farmers_future_delight:honey_block"
        require(actual["result"]["item"] == expected_item, f"Wrong output item: {name}")
        require(actual["result"].get("count", 1) == recipe["result"].get("count", 1), f"Wrong output count: {name}")
        if name in ADDED:
            gated = {v["item"] for v in actual["ingredients"] + [actual["result"]] if not v["item"].startswith("minecraft:")}
            conditions = actual.get("conditions", [])
            require(len(conditions) == len(gated) and all(c.get("type") == "minecraft:item_exists" for c in conditions)
                    and {c["item"] for c in conditions} == gated, f"Incomplete registry guards: {name}")
    return len(ordinary) - len(UNCHECKED_COMPAT)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("upstream_jar", type=Path, help="fixed Resourceful Bees 26.3 reference JAR")
    p.add_argument("r90_jar", type=Path, help="sealed R90 reobfuscated release JAR")
    p.add_argument("candidate", type=Path, help="R91 JAR or processResources output directory")
    args = p.parse_args()
    try:
        count = verify(read_recipes(args.upstream_jar, UPSTREAM_PATH), read_recipes(args.r90_jar, PORT_PATH),
                       read_recipes(args.candidate, PORT_PATH))
    except (KeyError, OSError, ValueError) as exc:
        p.exit(1, f"R91 workbench audit failed: {exc}\n")
    print(f"Validated {count} fixed recipe projections (113 exact IDs, 3 retained legacy IDs); "
          "5 guarded recipes added, all 115 R90 recipe files unchanged; 2 optional integrations not validated.")


if __name__ == "__main__":
    main()
