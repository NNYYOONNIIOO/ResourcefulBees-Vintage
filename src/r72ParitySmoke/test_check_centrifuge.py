"""Adversarial contract tests for the R72 centrifuge witnesses."""

import copy
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_centrifuge


def stack(item_id, count=1, metadata=0, name=None):
    value = {"count": count, "id": item_id, "metadata": metadata,
             "display_name": name or item_id.rsplit(":", 1)[-1].replace("_", " ").title()}
    if name is not None:
        value["custom_name"] = name
    return value


def empty_stack():
    return {"count": 0}


def machine(tick, input_id, input_count, rotation, usable, output=None, fluid=None):
    outputs = [empty_stack() for _ in range(12)]
    if output is not None:
        outputs[0] = stack(*output)
    tanks = [None for _ in range(6)]
    if fluid is not None:
        tanks[0] = {"id": fluid[0], "amount_mb": fluid[1], "localized_name": fluid[0].title()}
    return {"world_tick": tick, "rotation": rotation, "usable": usable,
            "input": empty_stack() if input_count == 0 else stack(input_id, input_count),
            "outputs": outputs, "tanks": tanks}


def item_pool(chance, rows):
    return {"chance": chance, "weights": [row["weight"] for row in rows],
            "outputs": [stack(row["id"], row["count"], row["metadata"], row.get("name")) for row in rows]}


def fluid_pool(chance, rows):
    return {"chance": chance, "weights": [row["weight"] for row in rows],
            "outputs": [{"id": row["id"], "amount_mb": row["amount"], "localized_name": row["id"].title()} for row in rows]}


class CentrifugeContractTest(unittest.TestCase):
    def setUp(self):
        self.world = {"start_tick": 1000, "end_tick": 1400, "native_reload_tick": 1000,
                      "vanilla_loot_refreshed": True}
        stages = []
        paper_attempts = []
        for index in range(1, 9):
            tick = 1000 + index
            before = machine(tick, "minecraft:stick", 1, index, True)
            if index < 8:
                after = machine(tick, "minecraft:stick", 1, index + 1, True)
            else:
                after = machine(tick, "minecraft:stick", 0, 1, True,
                                ("minecraft:coal", 2, 1, check_centrifuge.NAMED_OUTPUT), ("water", 250))
            stages.append({"step": index, "world_tick": tick, "accepted": True, "before": before, "after": after})
            control = machine(tick, "minecraft:paper", 2, 1, False)
            paper_attempts.append({"step": index, "world_tick": tick, "accepted": False,
                                   "before": copy.deepcopy(control), "after": copy.deepcopy(control)})

        item_rows = [
            {"id": "minecraft:coal", "count": 2, "metadata": 1, "weight": 1,
             "name": check_centrifuge.NAMED_OUTPUT},
            {"id": "minecraft:gold_nugget", "count": 3, "metadata": 0, "weight": 3},
        ]
        self.row = {
            "schema": check_centrifuge.SCHEMA,
            "recipe_id": check_centrifuge.RECIPE_ID,
            "start_world_tick": 1000,
            "end_world_tick": 1400,
            "ticks_observed": 400,
            "world_ticks": list(range(1001, 1009)),
            "position": [20, 64, 20],
            "before": machine(1000, "minecraft:stick", 1, 1, True),
            "turns": 8,
            "crank_stages": stages,
            "settled": machine(1400, "minecraft:stick", 0, 1, True,
                                ("minecraft:coal", 2, 1, check_centrifuge.NAMED_OUTPUT), ("water", 250)),
            "machine_after": {"input": 0, "charcoal": 2, "water_mb": 250},
            "paper_control": {
                "turns": 8, "input": 2, "charcoal": 0, "water_mb": 0, "accepted": 0,
                "before": machine(1000, "minecraft:paper", 2, 1, False),
                "attempts": paper_attempts,
                "settled": machine(1400, "minecraft:paper", 2, 1, False),
            },
            "published_jei": {
                "id": check_centrifuge.JEI_RECIPE_ID,
                "inputs": [stack("minecraft:poisonous_potato", 2), stack("minecraft:potato", 2)],
                "item_pools": [item_pool(0.5, item_rows), item_pool(1.0, [
                    {"id": "minecraft:brick", "count": 1, "metadata": 0, "weight": 1},
                ])],
                "fluid_pools": [fluid_pool(0.25, [
                    {"id": "water", "amount": 250, "weight": 3},
                    {"id": "lava", "amount": 750, "weight": 1},
                ]), fluid_pool(0.4, [{"id": "lava", "amount": 134217728, "weight": 1}])],
                "ingredient_options": 2, "item_outputs": 2, "fluid_outputs": 2,
                "chance_groups": 4, "named_output": check_centrifuge.NAMED_OUTPUT,
            },
        }
        self.client = {
            "schema": check_centrifuge.CLIENT_SCHEMA,
            "screen": "mezz.jei.gui.recipes.RecipesGui",
            "category": "resourcefulbees:centrifuge",
            "recipe": "r72_centrifuge:named_alternatives",
            "ingredient_count": 2, "item_output_groups": 2, "fluid_output_groups": 2,
            "chance_groups": 2, "named_tooltip": check_centrifuge.NAMED_OUTPUT,
        }

    def test_accepts_complete_server_evidence(self):
        self.assertTrue(check_centrifuge.validate(self.row, self.world))

    def test_rejects_missing_or_wrong_native_observations(self):
        mutations = (
            lambda row: row.pop("crank_stages"),
            lambda row: row["crank_stages"].pop(),
            lambda row: row["crank_stages"][3].update(accepted=False),
            lambda row: row["crank_stages"][7]["after"]["outputs"][0].update(count=1),
            lambda row: row["settled"]["tanks"][0].update(amount_mb=249),
            lambda row: row.update(end_world_tick=1399),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                check_centrifuge.validate(row, self.world)

    def test_rejects_paper_control_that_accepts_or_changes_state(self):
        mutations = (
            lambda row: row.pop("paper_control"),
            lambda row: row["paper_control"]["attempts"][0].update(accepted=True),
            lambda row: row["paper_control"]["attempts"][2]["after"]["input"].update(count=1),
            lambda row: row["paper_control"]["settled"]["outputs"][0].update(count=1),
            lambda row: row["paper_control"].update(accepted=1),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                check_centrifuge.validate(row, self.world)

    def test_rejects_missing_or_wrong_reloaded_jei_alternatives(self):
        mutations = (
            lambda row: row["published_jei"]["inputs"].pop(),
            lambda row: row["published_jei"]["item_pools"][0]["outputs"][1].update(id="minecraft:iron_nugget"),
            lambda row: row["published_jei"]["item_pools"][0].update(chance=0.25),
            lambda row: row["published_jei"]["item_pools"][0].update(weights=[3.0, 1.0]),
            lambda row: row["published_jei"]["item_pools"][0]["outputs"][0].pop("custom_name"),
            lambda row: row["published_jei"]["fluid_pools"][0]["outputs"][0].update(amount_mb=200),
            lambda row: row["published_jei"]["fluid_pools"][1]["outputs"][0].update(amount_mb=1),
            lambda row: row["published_jei"].update(chance_groups=2),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                check_centrifuge.validate(row, self.world)

    def test_accepts_actual_jei_client_and_rejects_wrong_screen_uid_or_tooltip(self):
        self.assertTrue(check_centrifuge.validate_client(self.client, self.world))
        for key, value in (("screen", "mezz.jei.gui.GuiScreen"),
                           ("category", "resourcefulbees.centrifuge"),
                           ("named_tooltip", "Charcoal"),
                           ("fluid_output_groups", 1)):
            with self.subTest(key=key):
                row = dict(self.client)
                row[key] = value
                with self.assertRaises(AssertionError):
                    check_centrifuge.validate_client(row, self.world)


if __name__ == "__main__":
    unittest.main()
