"""Offline contract for the two default centrifuge workbench recipes."""

import argparse
from collections import Counter
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import unittest
import warnings
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[2]
BASE = ROOT / "upstream/26.3"
BASIC = "assets/resourcefulbees/recipes/crafting/basic_centrifuge.json"
CLASSIC = "assets/resourcefulbees/recipes/centrifuge.json"
REFERENCES = {
    BASIC: BASE / "main/data/resourcefulbees/recipe/crafting/basic_centrifuge.json",
    CLASSIC: BASE / "generated/data/resourcefulbees/recipe/centrifuge.json",
}
RESOURCE = ROOT / "src/main/resources" / BASIC
CANDIDATE = RESOURCE
ORES = {
    "#c:ingots/iron": "ingotIron",
    "#c:honeycombs": "itemHoneycomb",
    "#c:storage_blocks/honeycombs": "blockHoneycomb",
}


def expected(entry):
    modern = json.loads(REFERENCES[entry].read_bytes())
    result = {"item": modern["result"]["id"]}
    if "count" in modern["result"]:
        result["count"] = modern["result"]["count"]
    return {
        "type": modern["type"],
        "pattern": modern["pattern"],
        "key": {
            sign: {"type": "forge:ore_dict", "ore": ORES[value]}
            if value.startswith("#") else {"item": value}
            for sign, value in modern["key"].items()
        },
        "result": result,
    }


def verify_package(source):
    with ZipFile(source) as jar:
        entries = Counter(jar.namelist())
        for entry in REFERENCES:
            if entries[entry] != 1:
                raise ValueError(f"{entry}: expected exactly one entry, found {entries[entry]}")
            if json.loads(jar.read(entry)) != expected(entry):
                raise ValueError(f"{entry}: recipe differs from the fixed 26.3 conversion")


def memory_zip(entries):
    data = BytesIO()
    with ZipFile(data, "w") as jar:
        for name, contents in entries:
            jar.writestr(name, contents)
    data.seek(0)
    return data


class BasicCentrifugeContract(unittest.TestCase):
    def test_reference_recipe_bytes_are_fixed(self):
        for entry, digest in (
            (BASIC, "a451a8d2d7f8cdf01b526b024c63c5e900cb85fde82019c6d34e3e0d046b375d"),
            (CLASSIC, "b141c762af70f250629e682eebe266090bb7f8230a2ed7da471d2c6ad6ed13ca"),
        ):
            with self.subTest(entry=entry):
                self.assertEqual(sha256(REFERENCES[entry].read_bytes()).hexdigest(), digest)

    def test_static_recipe_matches_fixed_source(self):
        self.assertTrue(CANDIDATE.is_file(), f"Missing default recipe: {CANDIDATE}")
        self.assertEqual(json.loads(CANDIDATE.read_bytes()), expected(BASIC))

    def test_package_retains_both_recipe_ids(self):
        verify_package(memory_zip((entry, json.dumps(expected(entry))) for entry in REFERENCES))

    def test_package_rejects_duplicate_recipe_id(self):
        entries = [(entry, json.dumps(expected(entry))) for entry in REFERENCES]
        with warnings.catch_warnings():
            warnings.filterwarnings("ignore", "Duplicate name:", UserWarning)
            package = memory_zip([*entries, entries[0]])
        with self.assertRaisesRegex(ValueError, "found 2"):
            verify_package(package)

    def test_package_rejects_either_missing_recipe(self):
        for missing in REFERENCES:
            with self.subTest(missing=missing), self.assertRaisesRegex(ValueError, "found 0"):
                verify_package(memory_zip((entry, json.dumps(expected(entry)))
                                          for entry in REFERENCES if entry != missing))

    def test_package_rejects_wrong_ingredient_or_yield(self):
        for field, value in (
            ("key", {**expected(BASIC)["key"], "H": {"item": "farmers_future_delight:honeycomb"}}),
            ("result", {"item": "resourcefulbees:centrifuge", "count": 2}),
        ):
            with self.subTest(field=field), self.assertRaisesRegex(ValueError, "recipe differs"):
                wrong = {**expected(BASIC), field: value}
                verify_package(memory_zip([(BASIC, json.dumps(wrong)), (CLASSIC, json.dumps(expected(CLASSIC)))]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--forge-jar", type=Path, help="audit a built Forge JAR instead of running the unit tests")
    mode.add_argument("--candidate-json", type=Path, default=RESOURCE,
                      help="run the unit tests with an unmerged candidate outside src/main")
    args = parser.parse_args()
    if args.forge_jar is None:
        CANDIDATE = args.candidate_json
        unittest.main(argv=[__file__])
    else:
        try:
            verify_package(args.forge_jar)
        except (OSError, BadZipFile, ValueError) as exc:
            parser.exit(1, f"FAIL: {args.forge_jar}: {exc}\n")
        print(f"PASS: {args.forge_jar}: both default centrifuge recipe IDs match 26.3 (packaging only)")
