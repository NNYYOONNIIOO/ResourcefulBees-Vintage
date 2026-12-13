"""Evidence contract for the Forge 1.12.2 native Honey Pot lane."""

import re


DIRECTIONS = {"down", "up", "north", "south", "west", "east"}
SAMPLE_MB = 250
CAPACITY_MB = 1_024_000
HONEY_FLUID = "resourcefulbees:honey_fluid_source"
HONEY_BUCKET = "resourcefulbees:honey_bucket"
HONEY_BOTTLE = "farmers_future_delight:honey_bottle"
POT_ITEM = "resourcefulbees:honey_pot"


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


def item_id(value, where, expected=None, path=None):
    require(type(value) is str and re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", value) is not None,
            f"{where} is not a namespaced item id: {value!r}")
    if expected is not None:
        require(value == expected, f"{where}: expected {expected}, got {value}")
    if path is not None:
        require(value.split(":", 1)[1] == path, f"{where}: expected item path {path}, got {value}")
    return value


def side_rows(value, kind):
    require(type(value) is list and len(value) == len(DIRECTIONS) + 1,
            f"{kind} must measure six sided handlers and the unsided handler")
    names = [entry.get("side") if type(entry) is dict else None for entry in value]
    require(all(type(name) is str for name in names) and set(names) == DIRECTIONS | {"unsided"},
            f"{kind} has wrong or duplicate side names: {names!r}")
    for entry in value:
        side = entry["side"]
        if kind == "tagged_positive":
            keys(entry, {"side", "water_simulated_mb", "water_accepted_mb", "tank_before_mb", "tank_after_mb"},
                 f"{kind}[{side}]")
            equal(entry, "water_simulated_mb", SAMPLE_MB, f"{kind}[{side}]")
            equal(entry, "water_accepted_mb", SAMPLE_MB, f"{kind}[{side}]")
            before = entry.get("tank_before_mb")
            after = entry.get("tank_after_mb")
            require(type(before) is int and type(after) is int and after - before == SAMPLE_MB,
                    f"{kind}[{side}] did not add exactly {SAMPLE_MB} mB: {before!r}->{after!r}")
        else:
            keys(entry, {"side", "lava_simulated_mb", "lava_accepted_mb", "tank_before_mb", "tank_after_mb"},
                 f"{kind}[{side}]")
            equal(entry, "lava_simulated_mb", 0, f"{kind}[{side}]")
            equal(entry, "lava_accepted_mb", 0, f"{kind}[{side}]")
            equal(entry, "tank_before_mb", 0, f"{kind}[{side}]")
            equal(entry, "tank_after_mb", 0, f"{kind}[{side}]")
    if kind == "tagged_positive":
        before_values = sorted(entry["tank_before_mb"] for entry in value)
        require(before_values == list(range(0, SAMPLE_MB * len(value), SAMPLE_MB)),
                f"{kind} tank measurements are not cumulative: {before_values}")


def validate(row, world):
    """Raise AssertionError unless the native lane proves its declared behavior."""
    root_keys = {
        "schema", "policy_tag", "capacity_mb", "external_fluid", "external_fluid_name", "actor",
        "start_world_tick", "placed_block", "stock_honey_bucket", "stock_honey_bottle",
        "proof_offset", "proof_world_tick", "tagged_positive", "untagged_negative",
        "update_tag_sync_contains_water", "update_tag_sync_excludes_lava", "container_stacks",
        "lid_menu_comparator", "drop_state",
    }
    keys(row, root_keys, "evidence")
    require(type(world) is dict, "world metadata must be an object")
    for field in ("start_tick", "end_tick", "native_reload_tick"):
        require(type(world.get(field)) is int, f"world.{field} must be an integer")
    start = world["start_tick"]
    end = world["end_tick"]
    require(start > 0 and end - start == 400 and world["native_reload_tick"] == start,
            "native world clock does not cover the configured 400-tick window")
    require(world.get("world") == "rb112-r72-parity" and world.get("seed") == 9983436,
            "unexpected native world or seed")

    equal(row, "schema", "r72-honeypot-lane/v1", "evidence")
    equal(row, "policy_tag", "c:honey", "evidence")
    equal(row, "capacity_mb", CAPACITY_MB, "evidence")
    equal(row, "external_fluid", "minecraft:water", "evidence")
    equal(row, "external_fluid_name", "water", "evidence")
    equal(row, "actor", "isolated_fake_player", "evidence")
    equal(row, "placed_block", POT_ITEM, "evidence")
    item_id(row.get("stock_honey_bucket"), "evidence.stock_honey_bucket", expected=HONEY_BUCKET)
    bottle_id = item_id(row.get("stock_honey_bottle"), "evidence.stock_honey_bottle", expected=HONEY_BOTTLE)

    offset = row.get("proof_offset")
    proof_tick = row.get("proof_world_tick")
    require(type(offset) is int and 0 < offset <= 400, f"proof_offset is outside the native tick window: {offset!r}")
    require(type(row.get("start_world_tick")) is int and row["start_world_tick"] == start,
            "Honey Pot lane did not start with the native world run")
    require(type(proof_tick) is int and proof_tick - row["start_world_tick"] == offset
            and proof_tick <= end, "Honey Pot evidence tick does not match its native offset")
    equal(row, "proof_offset", 4, "evidence")

    positive = row.get("tagged_positive")
    keys(positive, {"fluid", "tag_member", "simulated_mb_per_side", "committed_mb_per_side", "tank_before_mb",
                    "total_committed_mb", "tank_after_drain_mb", "sides"}, "tagged_positive")
    equal(positive, "fluid", "minecraft:water", "tagged_positive")
    equal(positive, "tag_member", True, "tagged_positive")
    equal(positive, "simulated_mb_per_side", SAMPLE_MB, "tagged_positive")
    equal(positive, "committed_mb_per_side", SAMPLE_MB, "tagged_positive")
    equal(positive, "tank_before_mb", 0, "tagged_positive")
    equal(positive, "total_committed_mb", SAMPLE_MB * 7, "tagged_positive")
    equal(positive, "tank_after_drain_mb", 0, "tagged_positive")
    side_rows(positive.get("sides"), "tagged_positive")
    require(sum(entry["water_accepted_mb"] for entry in positive["sides"]) == positive["total_committed_mb"],
            "tagged_positive total does not equal measured side insertions")

    negative = row.get("untagged_negative")
    keys(negative, {"fluid", "tag_member", "tank_before_mb", "tank_after_mb", "sides"}, "untagged_negative")
    equal(negative, "fluid", "minecraft:lava", "untagged_negative")
    equal(negative, "tag_member", False, "untagged_negative")
    equal(negative, "tank_before_mb", 0, "untagged_negative")
    equal(negative, "tank_after_mb", 0, "untagged_negative")
    side_rows(negative.get("sides"), "untagged_negative")
    equal(row, "update_tag_sync_contains_water", True, "evidence")
    equal(row, "update_tag_sync_excludes_lava", True, "evidence")

    containers = row.get("container_stacks")
    keys(containers, {
        "water_bucket_input_item", "water_bucket_fill_item", "water_bucket_fill_amount_mb",
        "water_bucket_drain_item", "water_bucket_drained_mb", "water_bucket_remaining_mb",
        "honey_bucket_input_item", "honey_bucket_fill_item", "honey_bucket_fill_amount_mb",
        "bottle_input_item", "bottle_input_count", "bottle_filled_item", "bottles_filled",
        "honey_remaining_after_fill_mb", "bottles_emptied", "empty_bottle_return_item",
        "empty_bottles_returned", "honey_after_empty_mb", "fluid",
    }, "container_stacks")
    item_id(containers.get("water_bucket_input_item"), "container_stacks.water_bucket_input_item", "minecraft:water_bucket")
    item_id(containers.get("water_bucket_fill_item"), "container_stacks.water_bucket_fill_item", "minecraft:bucket")
    equal(containers, "water_bucket_fill_amount_mb", 1000, "container_stacks")
    item_id(containers.get("water_bucket_drain_item"), "container_stacks.water_bucket_drain_item", "minecraft:water_bucket")
    equal(containers, "water_bucket_drained_mb", 1000, "container_stacks")
    equal(containers, "water_bucket_remaining_mb", 0, "container_stacks")
    item_id(containers.get("honey_bucket_input_item"), "container_stacks.honey_bucket_input_item", HONEY_BUCKET)
    item_id(containers.get("honey_bucket_fill_item"), "container_stacks.honey_bucket_fill_item", "minecraft:bucket")
    equal(containers, "honey_bucket_fill_amount_mb", 1000, "container_stacks")
    item_id(containers.get("bottle_input_item"), "container_stacks.bottle_input_item", "minecraft:glass_bottle")
    equal(containers, "bottle_input_count", 3, "container_stacks")
    item_id(containers.get("bottle_filled_item"), "container_stacks.bottle_filled_item", bottle_id)
    equal(containers, "bottles_filled", 3, "container_stacks")
    equal(containers, "honey_remaining_after_fill_mb", 250, "container_stacks")
    equal(containers, "bottles_emptied", 3, "container_stacks")
    item_id(containers.get("empty_bottle_return_item"), "container_stacks.empty_bottle_return_item", "minecraft:glass_bottle")
    equal(containers, "empty_bottles_returned", 3, "container_stacks")
    equal(containers, "honey_after_empty_mb", 1000, "container_stacks")
    equal(containers, "fluid", HONEY_FLUID, "container_stacks")

    interaction = row.get("lid_menu_comparator")
    keys(interaction, {"opened_lid_meta", "closed_lid_meta", "fluid_preserved_mb", "tile_preserved",
                       "comparator_override", "comparator_signal", "menu_id", "menu_container_class",
                       "menu_slots", "menu_valid"},
         "lid_menu_comparator")
    equal(interaction, "opened_lid_meta", 1, "lid_menu_comparator")
    equal(interaction, "closed_lid_meta", 0, "lid_menu_comparator")
    equal(interaction, "fluid_preserved_mb", 1000, "lid_menu_comparator")
    equal(interaction, "tile_preserved", True, "lid_menu_comparator")
    equal(interaction, "comparator_override", False, "lid_menu_comparator")
    equal(interaction, "comparator_signal", 0, "lid_menu_comparator")
    equal(interaction, "menu_id", 2, "lid_menu_comparator")
    equal(interaction, "menu_container_class",
          "com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot", "lid_menu_comparator")
    equal(interaction, "menu_slots", 36, "lid_menu_comparator")
    equal(interaction, "menu_valid", True, "lid_menu_comparator")

    drops = row.get("drop_state")
    keys(drops, {"saved_fluid_amount_mb", "drop_item", "drop_fluid_amount_mb", "drop_fluid",
                 "drop_capacity_mb", "placement_result", "placed_live_fluid_amount_mb", "empty_comparator_signal"},
         "drop_state")
    equal(drops, "saved_fluid_amount_mb", 1000, "drop_state")
    item_id(drops.get("drop_item"), "drop_state.drop_item", POT_ITEM)
    equal(drops, "drop_fluid_amount_mb", 1000, "drop_state")
    equal(drops, "drop_fluid", HONEY_FLUID, "drop_state")
    equal(drops, "drop_capacity_mb", CAPACITY_MB, "drop_state")
    equal(drops, "placement_result", "SUCCESS", "drop_state")
    equal(drops, "placed_live_fluid_amount_mb", 0, "drop_state")
    equal(drops, "empty_comparator_signal", 0, "drop_state")
