"""Offline corruption checks for the R72 Hive Break native-evidence contract."""

import copy
import unittest

from check_hivebreak import JavaRandom, NEST, TILE, TRIALS, validate


def state(rng, have_gaussian=False, next_gaussian=0.0):
    return {"seed": rng.seed, "haveGaussian": have_gaussian, "nextGaussian": next_gaussian}


def control_seed(roll):
    for seed in range(1_000_000):
        if JavaRandom(seed).next_int(100) == roll:
            return seed
    raise AssertionError(f"missing control seed for roll {roll}")


def trial(name, source, mapped, roll, x):
    seed = control_seed(roll)
    controlled = JavaRandom(seed)
    controlled.next_int(100)
    converts = mapped and roll == 0
    facing = ("north", "east", "south", "west")[controlled.next_int(4)] if converts else ""

    original = JavaRandom(81723)
    original.next_int(13)
    before = state(original, True, 0.375)
    natural = JavaRandom.from_state(before)
    natural_roll = natural.next_int(100)
    natural_draws = 1
    if mapped and natural_roll == 0:
        natural.next_int(4)
        natural_draws += 1

    after = state(controlled)
    return {
        "name": name,
        "source": source,
        "expectedNest": NEST if converts else "minecraft:air",
        "breakEvent": True,
        "breakLevel": 1,
        "breakToolDamage": 1561,
        "breakTool": "minecraft:diamond_axe",
        "toolMaxDamage": 1561,
        "captureToolEvent": True,
        "destroyItemEvent": True,
        "destroyLevel": 1,
        "destroyToolDamage": 1561,
        "destroyTool": "minecraft:diamond_axe",
        "destroyBeforeRemoval": True,
        "harvestDropsEvent": True,
        "lowestPriorityEvent": True,
        "tryHarvestReturned": True,
        "toolEmptyAfter": True,
        "toolDamageAfter": 0,
        "roll": roll,
        "expectedRandomDraws": 2 if converts else 1,
        "observedRandomDraws": 2 if converts else 1,
        "randomStateMatched": True,
        "randomRestored": True,
        "expectedFacing": facing,
        "facing": facing,
        "eventOrder": ["break-highest", "break-capture", "destroy-item", "drops-low", "drops-lowest"],
        "dropsBeforeHiveBreak": [f"{source} x1 @0"],
        "dropsAfterHiveBreak": [f"{source} x1 @0"],
        "spawnedItems": [f"{source} x1 @0"],
        "blockAfterBreak": NEST if converts else "minecraft:air",
        "tileClassAfterBreak": TILE if converts else "",
        "nestEmptyAfterBreak": converts,
        "x": x,
        "y": 64,
        "z": 20,
        "platformBelow": "minecraft:stone",
        "breakWorldTick": 112,
        "dropChance": 1.0,
        "fortuneLevel": 0,
        "silkTouching": False,
        "randomControlSeed": seed,
        "naturalRoll": natural_roll,
        "naturalRandomDraws": natural_draws,
        "randomStateBeforeHandler": before,
        "randomStateAfterHandler": after,
        "randomStateAfterRestore": state(natural, True, 0.375),
        "caseRandomReferenceRestored": True,
        "caseRandomStateBefore": state(JavaRandom(456), True, -0.25),
        "caseRandomStateAfter": state(JavaRandom(456), True, -0.25),
        "spawnedItemEntityCount": 1,
        "itemCleanupWorldTick": 112,
        "spawnedItemEntityDeadCountAfterCleanup": 1,
        "spawnedItemEntityDeadAt400": [True],
        "spawnedItemEntityLoadedCountAt400": 0,
        "endWorldTick": 511,
        "endBlock": NEST if converts else "minecraft:air",
        "endTileClass": TILE if converts else "",
        "endNestEmpty": converts,
        "endFacing": facing,
    }


class HiveBreakContractTest(unittest.TestCase):
    def setUp(self):
        self.world = {
            "world": "rb112-r72-parity",
            "seed": 9983436,
            "transport": "integrated_local_channel",
            "terrain": "prepared_stone_platforms",
            "start_tick": 111,
            "native_reload_tick": 111,
            "end_tick": 511,
            "vanilla_loot_refreshed": True,
        }
        names = ((name, source, mapped, roll, x) for (name, source, mapped, roll), x
                 in zip(TRIALS, (8, 10, 12)))
        self.row = {
            "schema": "r72-hivebreak-lane/v1",
            "startWorldTick": 111,
            "endWorldTick": 511,
            "probeWorldTick": 511,
            "siteX": 10,
            "siteY": 64,
            "siteZ": 20,
            "trials": [trial(name, source, mapped, roll, x)
                       for name, source, mapped, roll, x in names],
        }

    def test_complete_native_contract(self):
        validate(self.row, self.world)

    def test_mapping_failed_roll_and_event_order_are_measured(self):
        mutations = (
            lambda row: row["trials"][0].update(source="farmers_future_delight:warped_hyphae"),
            lambda row: row["trials"][1].update(blockAfterBreak=NEST),
            lambda row: row["trials"][2].update(roll=0),
            lambda row: row["trials"][0].update(eventOrder=list(reversed(row["trials"][0]["eventOrder"]))),
            lambda row: row["trials"][0].update(facing="south" if row["trials"][0]["facing"] != "south" else "north"),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                validate(row, self.world)

    def test_final_use_drops_tiles_and_restore_stream_are_checked(self):
        mutations = (
            lambda row: row["trials"][0].update(destroyToolDamage=1560),
            lambda row: row["trials"][1].update(toolEmptyAfter=False),
            lambda row: row["trials"][0].update(dropsAfterHiveBreak=[]),
            lambda row: row["trials"][0].update(spawnedItems=[]),
            lambda row: row["trials"][0].update(endNestEmpty=False),
            lambda row: row["trials"][0].update(observedRandomDraws=1),
            lambda row: row["trials"][1]["randomStateAfterRestore"].update(seed=0),
            lambda row: row.update(endWorldTick=510),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                validate(row, self.world)


    def test_case_rng_must_be_restored_even_when_event_rng_is_correct(self):
        mutations = (
            lambda row: row["trials"][0]["caseRandomStateAfter"].update(seed=0),
            lambda row: row["trials"][0]["caseRandomStateAfter"].update(haveGaussian=False),
            lambda row: row["trials"][0]["caseRandomStateAfter"].update(nextGaussian=0.25),
            lambda row: row["trials"][1].update(caseRandomReferenceRestored=False),
            lambda row: row["trials"][1].update(caseRandomStateBefore=state(JavaRandom(0)),
                                                  caseRandomStateAfter=state(JavaRandom(0))),
        )
        for mutate in mutations:
            with self.subTest(mutate=mutate), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                mutate(row)
                validate(row, self.world)

    def test_item_death_and_unload_must_cover_each_witnessed_drop(self):
        for field, value in (
            ("spawnedItemEntityCount", 0),
            ("itemCleanupWorldTick", 511),
            ("spawnedItemEntityDeadCountAfterCleanup", 0),
            ("spawnedItemEntityDeadAt400", []),
            ("spawnedItemEntityDeadAt400", [False]),
            ("spawnedItemEntityDeadAt400", [1]),
            ("spawnedItemEntityLoadedCountAt400", 1),
        ):
            with self.subTest(field=field, value=value), self.assertRaises(AssertionError):
                row = copy.deepcopy(self.row)
                row["trials"][2][field] = value
                validate(row, self.world)


if __name__ == "__main__":
    unittest.main()
