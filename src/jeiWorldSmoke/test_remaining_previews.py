"""No-client contract checks for the optional remaining-bee receipt."""
from io import BytesIO
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile

RUNNER = runpy.run_path(str(Path(__file__).with_name("run-client-release.py")))
CHECK = RUNNER["check_remaining"]
MUTATION = "resourcefulbees:mutation"


class ReceiptTest(unittest.TestCase):
    def setUp(self):
        grid, recipe = RUNNER["REMAINING_GRID"], RUNNER["REMAINING_RECIPE"]
        self.locale = {f"entity.resourcefulbees.{bee}.name": f"translated {bee}" for bee in grid}
        self.locale[RUNNER["REMAINING_NECTAR"]] = "nectar hint"
        self.rows = [self.sample(bee, "grid") for bee in sorted(grid)]
        self.rows += [self.sample(bee, category, local) for (bee, category), local in recipe.items()]
        self.report = {"protocol": RUNNER["REMAINING_PROTOCOL"], "display": list(RUNNER["REMAINING_DISPLAY"]),
                       "gui_scale": 1, "language": "zh_cn", "enableDevBees": True, "enableSupporterBees": True,
                       "samples": self.rows, "unreachable": []}

    def sample(self, bee, surface, local=None):
        x, y = (660, 88) if local is None else (470, 155)
        lines = [self.locale[f"entity.resourcefulbees.{bee}.name"]]
        if surface == MUTATION:
            lines.append(self.locale[RUNNER["REMAINING_NECTAR"]])
        return {"id": bee, "surface": surface, "slot": [x, y, 16, 16], "hover": [x + 8, y + 8], "local": local,
                "cell": [x - 1, y - 1, 18, 18] if local is None else [x, y, 16, 16],
                "renderer": "com.teamresourceful.resourcefulbees.client.jei.EntityIngredientRenderer",
                "bounds": [1, 0, 15, 12], "pixels": 49, "tooltip": lines}

    def test_complete_and_duplicate(self):
        self.assertEqual(CHECK(self.report, self.locale), 25)
        self.rows.append(self.rows[0])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            CHECK(self.report, self.locale)

    def test_disabled_requires_matching_config_and_evidence(self):
        self.rows[:] = [row for row in self.rows if row["id"] != "abbee_bee"]
        with self.assertRaisesRegex(ValueError, "Missing actual preview rows"):
            CHECK(self.report, self.locale)
        self.report["unreachable"] = [{"id": "abbee_bee", "reason": "enableSupporterBees=false"}]
        with self.assertRaisesRegex(ValueError, "Unexplained missing"):
            CHECK(self.report, self.locale)
        self.report["enableSupporterBees"] = False
        self.assertEqual(CHECK(self.report, self.locale), 24)

    def test_rejects_wrong_screen_cell_clipping_name_and_mutation_callback(self):
        for index, key, value, message in ((0, "cell", [500, 80, 18, 18], "right-grid"),
                                            (-3, "local", [0, 0], "registered recipe slot"),
                                            (1, "bounds", [0, -1, 14, 14], "overflowing"),
                                            (2, "pixels", 0, "footprint"), (3, "tooltip", ["resourcefulbees:x"], "zh_CN"),
                                            (-1, "tooltip", ["translated gold_bee"], "Mutation nectar")):
            with self.subTest(field=key):
                old = self.rows[index][key]
                self.rows[index][key] = value
                with self.assertRaisesRegex(ValueError, message):
                    CHECK(self.report, self.locale)
                self.rows[index][key] = old

    def test_probe_marker_rejects_legacy_or_mapped(self):
        for main_flag, mode, valid in ((False, None, False), (True, b"createScreenshot", False),
                                       (True, b"func_186719_a", True)):
            with self.subTest(main_flag=main_flag, mode=mode):
                data = BytesIO()
                with ZipFile(data, "w") as jar:
                    jar.writestr(RUNNER["PROBE"], b"func_71410_x" + (RUNNER["REMAINING_FLAG"].encode() if main_flag else b""))
                    if mode is not None:
                        jar.writestr(RUNNER["REMAINING_CLASS"], RUNNER["REMAINING_PROTOCOL"].encode() + mode)
                RUNNER["validate_probe"](data, False)
                if valid:
                    RUNNER["validate_probe"](data, True)
                else:
                    with self.assertRaisesRegex(ValueError, "Stale or mapped"):
                        RUNNER["validate_probe"](data, True)


if __name__ == "__main__":
    unittest.main()
