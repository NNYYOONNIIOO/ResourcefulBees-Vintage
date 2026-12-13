"""Strict raw-evidence contract for the native Forge 1.12.2 Hive Break lane."""

import math


NEST = "resourcefulbees:nest/warped/1"
AIR = "minecraft:air"
TILE = "com.teamresourceful.resourcefulbees.hive.TileResourcefulNest"
STONE = "minecraft:stone"
HORIZONTAL = ("north", "east", "south", "west")
EVENT_ORDER = ["break-highest", "break-capture", "destroy-item", "drops-low", "drops-lowest"]
TRIALS = (
    ("mapped_stem_success", "farmers_future_delight:warped_stem", True, 0),
    ("unmapped_hyphae_success", "farmers_future_delight:warped_hyphae", False, 0),
    ("mapped_stem_failed_roll", "farmers_future_delight:warped_stem", True, 99),
)
JAVA_MULTIPLIER = 0x5DEECE66D
JAVA_ADDEND = 0xB
JAVA_MASK = (1 << 48) - 1


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def keys(value, expected, where):
    require(type(value) is dict, f"{where} must be an object")
    require(set(value) == set(expected), f"{where} keys differ: {sorted(value)}")


def equal(value, key, expected, where):
    actual = value.get(key)
    require(type(actual) is type(expected) and actual == expected,
            f"{where}.{key}: expected {expected!r}, got {actual!r}")


class JavaRandom:
    """The stock Java 8 Random LCG, including nextInt(bound) rejection behavior."""

    def __init__(self, seed):
        self.seed = (seed ^ JAVA_MULTIPLIER) & JAVA_MASK

    @classmethod
    def from_state(cls, state):
        result = cls(0)
        result.seed = state["seed"]
        return result

    def next(self, bits):
        self.seed = (self.seed * JAVA_MULTIPLIER + JAVA_ADDEND) & JAVA_MASK
        return self.seed >> (48 - bits)

    def next_int(self, bound):
        require(type(bound) is int and bound > 0, f"invalid Java Random bound {bound!r}")
        if bound & (bound - 1) == 0:
            return (bound * self.next(31)) >> 31
        while True:
            bits = self.next(31)
            value = bits % bound
            if bits - value + (bound - 1) < (1 << 31):
                return value


def random_state(value, where):
    keys(value, {"seed", "haveGaussian", "nextGaussian"}, where)
    require(type(value["seed"]) is int and 0 <= value["seed"] <= JAVA_MASK,
            f"{where}.seed is outside the Java 8 Random internal seed range")
    require(type(value["haveGaussian"]) is bool, f"{where}.haveGaussian must be boolean")
    gaussian = value["nextGaussian"]
    require(type(gaussian) in (float, int) and math.isfinite(gaussian),
            f"{where}.nextGaussian must be finite")


def state_matches(value, rng, gaussian_state, where):
    expected = {"seed": rng.seed, "haveGaussian": gaussian_state[0], "nextGaussian": gaussian_state[1]}
    require(value == expected, f"{where}: expected raw Java Random state {expected!r}, got {value!r}")


def validate(row, world):
    """Raise AssertionError for any inconsistent native measurement or world clock."""
    keys(row, {"schema", "startWorldTick", "endWorldTick", "probeWorldTick", "siteX", "siteY", "siteZ", "trials"},
         "evidence")
    equal(row, "schema", "r72-hivebreak-lane/v1", "evidence")
    require(type(world) is dict, "world metadata must be an object")
    for field in ("start_tick", "end_tick", "native_reload_tick", "seed"):
        require(type(world.get(field)) is int, f"world.{field} must be an integer")
    require(world.get("world") == "rb112-r72-parity" and world["seed"] == 9983436
            and world.get("terrain") == "prepared_stone_platforms"
            and world.get("transport") == "integrated_local_channel"
            and world.get("vanilla_loot_refreshed") is True,
            "unexpected native world, transport, terrain, or reload evidence")
    start, end, reloaded = world["start_tick"], world["end_tick"], world["native_reload_tick"]
    require(start > 0 and end - start == 400 and reloaded == start,
            "native world clock does not cover the configured +400 window after /reload")
    for field, expected in (("startWorldTick", start), ("endWorldTick", end), ("probeWorldTick", end)):
        equal(row, field, expected, "evidence")
    for field in ("siteX", "siteY", "siteZ"):
        require(type(row[field]) is int, f"evidence.{field} must be an integer")

    trials = row["trials"]
    require(type(trials) is list and len(trials) == len(TRIALS), "evidence.trials must contain the three controlled cases")
    required = {
        "name", "source", "expectedNest", "breakEvent", "breakLevel", "breakToolDamage", "breakTool", "toolMaxDamage",
        "captureToolEvent", "destroyItemEvent", "destroyLevel", "destroyToolDamage", "destroyTool", "destroyBeforeRemoval",
        "harvestDropsEvent", "lowestPriorityEvent", "tryHarvestReturned", "toolEmptyAfter", "toolDamageAfter",
        "roll", "expectedRandomDraws", "observedRandomDraws", "randomStateMatched", "randomRestored",
        "expectedFacing", "facing", "eventOrder", "dropsBeforeHiveBreak", "dropsAfterHiveBreak", "spawnedItems",
        "blockAfterBreak", "tileClassAfterBreak", "nestEmptyAfterBreak", "x", "y", "z", "platformBelow",
        "randomControlSeed", "naturalRoll", "naturalRandomDraws", "randomStateBeforeHandler",
        "randomStateAfterHandler", "randomStateAfterRestore", "caseRandomReferenceRestored", "caseRandomStateBefore",
        "caseRandomStateAfter", "spawnedItemEntityCount", "itemCleanupWorldTick", "spawnedItemEntityDeadCountAfterCleanup",
        "spawnedItemEntityDeadAt400", "spawnedItemEntityLoadedCountAt400", "endWorldTick", "endBlock", "endTileClass",
        "endNestEmpty", "endFacing", "breakWorldTick", "dropChance", "fortuneLevel", "silkTouching",
    }
    positions = []
    previous_case_after = None
    for index, (measurement, (name, source, mapped, roll)) in enumerate(zip(trials, TRIALS)):
        where = f"trials[{index}]"
        keys(measurement, required, where)
        equal(measurement, "name", name, where)
        equal(measurement, "source", source, where)
        expected_nest = NEST if mapped and roll == 0 else AIR
        equal(measurement, "expectedNest", expected_nest, where)
        equal(measurement, "breakEvent", True, where)
        equal(measurement, "breakLevel", 1, where)
        equal(measurement, "breakTool", "minecraft:diamond_axe", where)
        equal(measurement, "captureToolEvent", True, where)
        equal(measurement, "destroyItemEvent", True, where)
        equal(measurement, "destroyLevel", 1, where)
        equal(measurement, "destroyTool", "minecraft:diamond_axe", where)
        equal(measurement, "destroyBeforeRemoval", True, where)
        equal(measurement, "harvestDropsEvent", True, where)
        equal(measurement, "lowestPriorityEvent", True, where)
        equal(measurement, "tryHarvestReturned", True, where)
        equal(measurement, "toolEmptyAfter", True, where)
        equal(measurement, "roll", roll, where)
        equal(measurement, "eventOrder", EVENT_ORDER, where)
        equal(measurement, "platformBelow", STONE, where)
        equal(measurement, "breakWorldTick", start + 1, where)
        equal(measurement, "dropChance", 1.0, where)
        equal(measurement, "fortuneLevel", 0, where)
        equal(measurement, "silkTouching", False, where)
        equal(measurement, "endWorldTick", end, where)

        for field in ("toolMaxDamage", "breakToolDamage", "destroyToolDamage"):
            equal(measurement, field, 1561, where)
        equal(measurement, "toolDamageAfter", 0, where)
        expected_draws = 2 if mapped and roll == 0 else 1
        equal(measurement, "expectedRandomDraws", expected_draws, where)

        control_seed = measurement["randomControlSeed"]
        require(type(control_seed) is int and 0 <= control_seed < 1_000_000,
                f"{where}.randomControlSeed is outside the witness search range")
        control = JavaRandom(control_seed)
        equal(measurement, "roll", control.next_int(100), where)
        expected_facing = HORIZONTAL[control.next_int(4)] if expected_draws == 2 else ""
        equal(measurement, "expectedFacing", expected_facing, where)

        before = measurement["randomStateBeforeHandler"]
        after = measurement["randomStateAfterHandler"]
        restored = measurement["randomStateAfterRestore"]
        random_state(before, f"{where}.randomStateBeforeHandler")
        random_state(after, f"{where}.randomStateAfterHandler")
        random_state(restored, f"{where}.randomStateAfterRestore")
        control_one = JavaRandom(control_seed)
        control_one.next_int(100)
        control_two = JavaRandom(control_seed)
        control_two.next_int(100)
        control_two.next_int(4)
        observed = 1 if after["seed"] == control_one.seed and after["haveGaussian"] is False \
            and after["nextGaussian"] == 0.0 else 2 if after["seed"] == control_two.seed \
            and after["haveGaussian"] is False and after["nextGaussian"] == 0.0 else -1
        equal(measurement, "observedRandomDraws", observed, where)
        equal(measurement, "randomStateMatched", observed == expected_draws, where)
        require(observed == expected_draws,
                f"{where}: handler RNG state proves {observed} draws, expected {expected_draws}")

        original = JavaRandom.from_state(before)
        natural_roll = original.next_int(100)
        natural_draws = 1
        if mapped and natural_roll < 1:
            original.next_int(4)
            natural_draws += 1
        equal(measurement, "naturalRoll", natural_roll, where)
        equal(measurement, "naturalRandomDraws", natural_draws, where)
        state_matches(restored, original, (before["haveGaussian"], before["nextGaussian"]),
                      f"{where}.randomStateAfterRestore")
        equal(measurement, "randomRestored", True, where)

        case_before = measurement["caseRandomStateBefore"]
        case_after = measurement["caseRandomStateAfter"]
        random_state(case_before, f"{where}.caseRandomStateBefore")
        random_state(case_after, f"{where}.caseRandomStateAfter")
        equal(measurement, "caseRandomReferenceRestored", True, where)
        require(case_after == case_before,
                f"{where}: original world RNG state changed during the isolated case")
        if previous_case_after is not None:
            require(case_before == previous_case_after,
                    f"{where}: world RNG state changed between cases within +1")
        previous_case_after = case_after

        expected_drop = [f"{source} x1 @0"]
        for field in ("dropsBeforeHiveBreak", "dropsAfterHiveBreak", "spawnedItems"):
            equal(measurement, field, expected_drop, where)
        spawned_count = len(measurement["spawnedItems"])
        equal(measurement, "spawnedItemEntityCount", spawned_count, where)
        equal(measurement, "itemCleanupWorldTick", start + 1, where)
        equal(measurement, "spawnedItemEntityDeadCountAfterCleanup", spawned_count, where)
        equal(measurement, "spawnedItemEntityLoadedCountAt400", 0, where)
        dead_at_400 = measurement["spawnedItemEntityDeadAt400"]
        require(type(dead_at_400) is list and len(dead_at_400) == spawned_count
                and all(dead is True for dead in dead_at_400),
                f"{where}.spawnedItemEntityDeadAt400 must prove every recorded entity was dead at +400")

        if expected_draws == 2:
            equal(measurement, "blockAfterBreak", NEST, where)
            equal(measurement, "tileClassAfterBreak", TILE, where)
            equal(measurement, "nestEmptyAfterBreak", True, where)
            equal(measurement, "facing", expected_facing, where)
            equal(measurement, "endBlock", NEST, where)
            equal(measurement, "endTileClass", TILE, where)
            equal(measurement, "endNestEmpty", True, where)
            equal(measurement, "endFacing", expected_facing, where)
        else:
            equal(measurement, "blockAfterBreak", AIR, where)
            equal(measurement, "tileClassAfterBreak", "", where)
            equal(measurement, "nestEmptyAfterBreak", False, where)
            equal(measurement, "facing", "", where)
            equal(measurement, "endBlock", AIR, where)
            equal(measurement, "endTileClass", "", where)
            equal(measurement, "endNestEmpty", False, where)
            equal(measurement, "endFacing", "", where)
        for field in ("x", "y", "z"):
            require(type(measurement[field]) is int, f"{where}.{field} must be an integer")
        positions.append((measurement["x"], measurement["y"], measurement["z"]))

    expected_positions = (
        (row["siteX"] - 2, row["siteY"], row["siteZ"]),
        (row["siteX"], row["siteY"], row["siteZ"]),
        (row["siteX"] + 2, row["siteY"], row["siteZ"]),
    )
    require(tuple(positions) == expected_positions,
            f"trial positions do not match the isolated +/-2 source matrix: {positions!r}")
