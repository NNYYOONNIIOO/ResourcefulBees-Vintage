"""Compare a replay resource directory or a release JAR with frozen R89 and fixed 26.3."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[2]
PORT = "assets/resourcefulbees/recipes/"
DONOR = "data/resourcefulbees/recipe/"
R89_HASH = "be08b818a1ce31289f4d7bf4983313959ff1f442be2a57543761cfbb6c2e80d3"
DONOR_HASH = "c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7"
NEW_CRANK = "crafting/centrifuge_crank.json"
CLASSIC_CRANK = "centrifuge_crank.json"
ORES = {
    "c:glass_blocks": "blockResourcefulHoneyGlassIngredient",
    "c:glass_panes": "paneGlass",
    "c:glass_panes/colorless": "paneGlassColorless",
    "c:chains": "itemResourcefulHangingSignChain",
    "c:ingots/iron": "ingotIron",
    "minecraft:planks": "plankWood",
    "minecraft:stone_tool_materials": "blockResourcefulStoneToolMaterial",
    "resourcefulbees:t2_nests": "blockResourcefulTierTwoNest",
    "resourcefulbees:t4_nests": "blockResourcefulTierFourNest",
}


def recipes(source, prefix):
    if source.is_dir():
        root = source / prefix
        return {f.relative_to(root).as_posix(): f.read_bytes() for f in root.rglob("*.json")}
    with ZipFile(source) as jar:
        assets = {}
        for name in jar.namelist():
            if name.startswith(prefix) and name.endswith(".json"):
                relative = name[len(prefix):]
                assert relative not in assets, f"Duplicate recipe ID: {name}"
                assets[relative] = jar.read(name)
        return assets


def item_tag(tag):
    return {"type": "resourcefulbees:item_tag", "tag": tag}


def expected_changes(frozen, reference):
    # Reconcile every frozen slot using these nine OreDict keys against native recipes in the fixed JAR.
    old_slots = {}
    for path, data in frozen.items():
        for sign, slot in json.loads(data).get("key", {}).items():
            if slot.get("type") == "forge:ore_dict" and slot["ore"] in ORES.values():
                old_slots[path, sign] = slot["ore"]
    native_slots = {}
    tags = {"#" + tag for tag in ORES} | {"#c:rods/wooden"}
    for path, data in reference.items():
        recipe = json.loads(data)
        if recipe.get("type") != "minecraft:crafting_shaped":
            continue
        for sign, slot in recipe["key"].items():
            if isinstance(slot, str) and slot in tags:
                legacy_id = "flow_hive.json" if path == "crafting/flow_hive.json" else path
                native_slots[legacy_id, sign] = slot[1:]
    assert set(native_slots) - set(old_slots) == {(NEW_CRANK, "I"), (NEW_CRANK, "S")}
    changes = {}
    for (path, sign), ore in old_slots.items():
        tag = native_slots[path, sign]
        assert ORES[tag] == ore, (path, sign, tag, ore)
        updated = changes.setdefault(path, json.loads(frozen[path]))
        updated["key"][sign] = item_tag(tag)
    assert len(old_slots) == 16 and len(changes) == 15, (len(old_slots), len(changes))
    return changes


def expected_crank(reference):
    archived = ROOT / "upstream/26.3/main" / DONOR / NEW_CRANK
    original = reference[NEW_CRANK]
    assert original == archived.read_bytes()
    assert sha256(original).hexdigest() == "307f887eeab890a5c319a87c1c0cff6fd1bb1d120df1a86944774434b0d6b24c"
    modern = json.loads(original)
    # No native condition to translate; any new field is cause for re-audit, not silent discard.
    assert set(modern) == {"type", "pattern", "key", "result"}
    assert modern["type"] == "minecraft:crafting_shaped"
    assert modern["pattern"] == ["S S", " I ", "S S"]
    assert modern["key"] == {"I": "#c:ingots/iron", "S": "#c:rods/wooden"}
    assert modern["result"] == {"id": "resourcefulbees:centrifuge_crank"}
    assert CLASSIC_CRANK in reference
    return {
        "type": modern["type"],
        "pattern": modern["pattern"],
        "key": {sign: item_tag(tag[1:]) for sign, tag in modern["key"].items()},
        "result": {"item": modern["result"]["id"]},
    }


def verify(candidate, baseline, donor):
    for path, digest in ((baseline, R89_HASH), (donor, DONOR_HASH)):
        assert sha256(path.read_bytes()).hexdigest() == digest, f"Unexpected pinned JAR: {path}"
    frozen = recipes(baseline, PORT)
    reference = recipes(donor, DONOR)
    actual = recipes(candidate, PORT)
    changed = expected_changes(frozen, reference)
    changed[NEW_CRANK] = expected_crank(reference)
    assert NEW_CRANK not in frozen and CLASSIC_CRANK in frozen
    expected_paths = frozen.keys() | changed.keys()
    failures = []
    for path in sorted(actual.keys() - expected_paths):
        failures.append(f"unexpected recipe ID: {path}")
    for path in sorted(expected_paths):
        if path not in actual:
            failures.append(f"missing recipe ID: {path}")
        elif path in changed and json.loads(actual[path]) != changed[path]:
            failures.append(f"wrong tag, shape, result or condition: {path}")
        elif path not in changed and actual[path] != frozen[path]:
            failures.append(f"unrelated recipe bytes changed: {path}")
    if failures:
        raise SystemExit("\n".join(failures))
    print(f"Verified {len(actual)} recipe assets: 15 recipe conversions (16 slots), one independent crank, "
          f"{len(frozen) - 15} byte-identical to R89 including the original crank.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", type=Path, help="replayed resource root or release JAR")
    parser.add_argument("baseline", type=Path, help="frozen R89 SRG JAR")
    parser.add_argument("donor", type=Path, help="fixed 26.3 Resourceful Bees source-rebuild JAR")
    args = parser.parse_args()
    verify(args.candidate, args.baseline, args.donor)
