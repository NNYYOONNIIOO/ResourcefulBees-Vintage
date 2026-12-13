"""Strict R72 native centrifuge and live JEI evidence contract."""

import math


SCHEMA = "r72-centrifuge-lane/v1"
CLIENT_SCHEMA = "r72-centrifuge-jei-client/v1"
RECIPE_ID = "r72_centrifuge:cranked"
JEI_RECIPE_ID = "r72_centrifuge:named_alternatives"
NAMED_OUTPUT = "R72 Kiln Charcoal"


def need(ok, message):
    if not ok:
        raise AssertionError(message)


def object_value(value, where, expected_keys=None):
    need(type(value) is dict, f"{where} must be an object")
    if expected_keys is not None:
        need(set(value) == set(expected_keys),
             f"{where} keys differ: expected {sorted(expected_keys)}, got {sorted(value)}")
    return value


def integer(value, expected, where):
    need(type(value) is int and value == expected,
         f"{where}: expected integer {expected!r}, got {value!r}")


def number(value, expected, where):
    need(type(value) in (int, float) and math.isfinite(value) and math.isclose(value, expected, rel_tol=0, abs_tol=1e-9),
         f"{where}: expected {expected!r}, got {value!r}")


def item_stack(value, where, item_id=None, count=None, metadata=None, custom_name=None):
    object_value(value, where)
    need(type(value.get("count")) is int, f"{where}.count must be an integer")
    if count is not None:
        integer(value["count"], count, f"{where}.count")
    if count == 0:
        need(set(value) == {"count"}, f"{where} empty stack has unexpected data: {value!r}")
        return
    need(set(value) in ({"count", "id", "metadata", "display_name"},
                        {"count", "id", "metadata", "display_name", "custom_name"}),
         f"{where} nonempty stack is missing observable identity/name fields: {value!r}")
    need(type(value.get("id")) is str and value["id"], f"{where}.id must be a registry id")
    need(type(value.get("metadata")) is int, f"{where}.metadata must be an integer")
    need(type(value.get("display_name")) is str and value["display_name"],
         f"{where}.display_name must be observed")
    if item_id is not None:
        need(value["id"] == item_id, f"{where}.id: expected {item_id!r}, got {value['id']!r}")
    if metadata is not None:
        integer(value["metadata"], metadata, f"{where}.metadata")
    if custom_name is not None:
        need(value.get("custom_name") == custom_name and value["display_name"] == custom_name,
             f"{where} lost custom display name {custom_name!r}")


def fluid_stack(value, where, fluid_id, amount):
    object_value(value, where, {"id", "amount_mb", "localized_name"})
    need(value["id"] == fluid_id, f"{where}.id: expected {fluid_id!r}, got {value['id']!r}")
    integer(value["amount_mb"], amount, f"{where}.amount_mb")
    need(type(value["localized_name"]) is str and value["localized_name"],
         f"{where}.localized_name must be observed")


def snapshot(value, where, tick, input_id, input_count, rotation, usable,
             output=None, fluid=None):
    object_value(value, where, {"world_tick", "rotation", "usable", "input", "outputs", "tanks"})
    integer(value["world_tick"], tick, f"{where}.world_tick")
    integer(value["rotation"], rotation, f"{where}.rotation")
    need(type(value["usable"]) is bool and value["usable"] is usable,
         f"{where}.usable: expected {usable}, got {value['usable']!r}")
    item_stack(value["input"], f"{where}.input", input_id, input_count, 0)
    outputs = value["outputs"]
    need(type(outputs) is list and len(outputs) == 12, f"{where}.outputs must contain 12 machine slots")
    for index, stack in enumerate(outputs):
        if output is not None and index == 0:
            item_stack(stack, f"{where}.outputs[{index}]", output[0], output[1], output[2], output[3])
        else:
            item_stack(stack, f"{where}.outputs[{index}]", count=0)
    tanks = value["tanks"]
    need(type(tanks) is list and len(tanks) == 6, f"{where}.tanks must contain six tanks")
    for index, tank in enumerate(tanks):
        if fluid is not None and index == 0:
            fluid_stack(tank, f"{where}.tanks[{index}]", fluid[0], fluid[1])
        else:
            need(tank is None, f"{where}.tanks[{index}] must be empty, got {tank!r}")


def check_pool(value, where, chance, outputs, fluid=False):
    object_value(value, where, {"chance", "weights", "outputs"})
    number(value["chance"], chance, f"{where}.chance")
    weights = value["weights"]
    need(type(weights) is list and len(weights) == len(outputs),
         f"{where}.weights must align with every pool alternative")
    for index, weight in enumerate(weights):
        number(weight, outputs[index]["weight"], f"{where}.weights[{index}]")
    actual = value["outputs"]
    need(type(actual) is list and len(actual) == len(outputs),
         f"{where}.outputs must contain every declared alternative")
    for index, (stack, expected) in enumerate(zip(actual, outputs)):
        at = f"{where}.outputs[{index}]"
        if fluid:
            fluid_stack(stack, at, expected["id"], expected["amount"])
        else:
            item_stack(stack, at, expected["id"], expected["count"], expected["metadata"], expected.get("name"))


def validate(row, world):
    """Raise AssertionError unless native crank, rejection control, and reloaded JEI data agree."""
    object_value(row, "evidence", {
        "schema", "recipe_id", "start_world_tick", "end_world_tick", "ticks_observed", "world_ticks",
        "position", "before", "turns", "crank_stages", "settled", "machine_after", "paper_control", "published_jei",
    })
    object_value(world, "world metadata")
    need(row.get("schema") == SCHEMA, "wrong native centrifuge schema")
    need(type(world.get("start_tick")) is int and type(world.get("end_tick")) is int
         and type(world.get("native_reload_tick")) is int,
         "world start, end, and reload ticks must be integers")
    start, end = world["start_tick"], world["end_tick"]
    need(start > 0 and end - start == 400 and world["native_reload_tick"] == start
         and world.get("vanilla_loot_refreshed") is True,
         "native centrifuge window must be the 400-tick run after /reload")
    need(row["recipe_id"] == RECIPE_ID, "wrong native recipe id")
    integer(row["start_world_tick"], start, "evidence.start_world_tick")
    integer(row["end_world_tick"], end, "evidence.end_world_tick")
    integer(row["ticks_observed"], 400, "evidence.ticks_observed")
    need(type(row["position"]) is list and len(row["position"]) == 3
         and all(type(v) is int for v in row["position"]), "evidence.position must be three integer coordinates")
    need(type(row["world_ticks"]) is list and all(type(tick) is int for tick in row["world_ticks"])
         and row["world_ticks"] == list(range(start + 1, start + 9)),
         "native crank observations must cover ticks start+1 through start+8")
    integer(row["turns"], 8, "evidence.turns")

    before = row["before"]
    snapshot(before, "evidence.before", start, "minecraft:stick", 1, 1, True)
    stages = row["crank_stages"]
    need(type(stages) is list and len(stages) == 8, "evidence.crank_stages must contain all eight crank observations")
    for index, stage in enumerate(stages, 1):
        at = f"evidence.crank_stages[{index - 1}]"
        object_value(stage, at, {"step", "world_tick", "accepted", "before", "after"})
        integer(stage["step"], index, f"{at}.step")
        tick = start + index
        integer(stage["world_tick"], tick, f"{at}.world_tick")
        need(type(stage["accepted"]) is bool and stage["accepted"], f"{at} did not accept a valid stick crank")
        after_rotation = index + 1 if index < 8 else 1
        snapshot(stage["before"], f"{at}.before", tick, "minecraft:stick", 1, index, True)
        if index < 8:
            snapshot(stage["after"], f"{at}.after", tick, "minecraft:stick", 1, after_rotation, True)
        else:
            snapshot(stage["after"], f"{at}.after", tick, "minecraft:stick", 0, after_rotation, True,
                     ("minecraft:coal", 2, 1, NAMED_OUTPUT), ("water", 250))

    settled = row["settled"]
    snapshot(settled, "evidence.settled", end, "minecraft:stick", 0, 1, True,
             ("minecraft:coal", 2, 1, NAMED_OUTPUT), ("water", 250))
    summary = object_value(row["machine_after"], "evidence.machine_after", {"input", "charcoal", "water_mb"})
    integer(summary["input"], 0, "evidence.machine_after.input")
    integer(summary["charcoal"], 2, "evidence.machine_after.charcoal")
    integer(summary["water_mb"], 250, "evidence.machine_after.water_mb")

    control = object_value(row["paper_control"], "evidence.paper_control", {
        "turns", "input", "charcoal", "water_mb", "accepted", "before", "attempts", "settled",
    })
    for key, expected in (("turns", 8), ("input", 2), ("charcoal", 0), ("water_mb", 0), ("accepted", 0)):
        integer(control[key], expected, f"evidence.paper_control.{key}")
    snapshot(control["before"], "evidence.paper_control.before", start, "minecraft:paper", 2, 1, False)
    attempts = control["attempts"]
    need(type(attempts) is list and len(attempts) == 8,
         "paper negative control must record all eight rejected activations")
    for index, attempt in enumerate(attempts, 1):
        at = f"evidence.paper_control.attempts[{index - 1}]"
        object_value(attempt, at, {"step", "world_tick", "accepted", "before", "after"})
        integer(attempt["step"], index, f"{at}.step")
        integer(attempt["world_tick"], start + index, f"{at}.world_tick")
        need(type(attempt["accepted"]) is bool and not attempt["accepted"],
             f"{at} accepted an invalid paper crank")
        snapshot(attempt["before"], f"{at}.before", start + index, "minecraft:paper", 2, 1, False)
        snapshot(attempt["after"], f"{at}.after", start + index, "minecraft:paper", 2, 1, False)
        need(attempt["after"] == attempt["before"], f"{at} changed the paper control state")
    snapshot(control["settled"], "evidence.paper_control.settled", end, "minecraft:paper", 2, 1, False)
    need({k: v for k, v in control["settled"].items() if k != "world_tick"}
         == {k: v for k, v in control["before"].items() if k != "world_tick"},
         "paper negative control changed between setup and evidence capture")

    jei = object_value(row["published_jei"], "evidence.published_jei", {
        "id", "inputs", "item_pools", "fluid_pools", "ingredient_options", "item_outputs", "fluid_outputs",
        "chance_groups", "named_output",
    })
    need(jei["id"] == JEI_RECIPE_ID, "wrong reloaded JEI recipe id")
    for key, expected in (("ingredient_options", 2), ("item_outputs", 2), ("fluid_outputs", 2), ("chance_groups", 4)):
        integer(jei[key], expected, f"evidence.published_jei.{key}")
    need(jei["named_output"] == NAMED_OUTPUT, "wrong named output evidence")
    inputs = jei["inputs"]
    need(type(inputs) is list and len(inputs) == 2, "JEI recipe must expose both input alternatives")
    input_ids = set()
    for index, stack in enumerate(inputs):
        item_stack(stack, f"evidence.published_jei.inputs[{index}]", count=2, metadata=0)
        input_ids.add(stack["id"])
    need(input_ids == {"minecraft:poisonous_potato", "minecraft:potato"},
         f"JEI input alternatives differ: {sorted(input_ids)}")

    item_pools = jei["item_pools"]
    fluid_pools = jei["fluid_pools"]
    need(type(item_pools) is list and len(item_pools) == 2, "JEI item output pool alternatives are incomplete")
    need(type(fluid_pools) is list and len(fluid_pools) == 2, "JEI fluid output pool alternatives are incomplete")
    check_pool(item_pools[0], "evidence.published_jei.item_pools[0]", 0.5, [
        {"id": "minecraft:coal", "count": 2, "metadata": 1, "weight": 1, "name": NAMED_OUTPUT},
        {"id": "minecraft:gold_nugget", "count": 3, "metadata": 0, "weight": 3},
    ])
    check_pool(item_pools[1], "evidence.published_jei.item_pools[1]", 1.0, [
        {"id": "minecraft:brick", "count": 1, "metadata": 0, "weight": 1},
    ])
    check_pool(fluid_pools[0], "evidence.published_jei.fluid_pools[0]", 0.25, [
        {"id": "water", "amount": 250, "weight": 3},
        {"id": "lava", "amount": 750, "weight": 1},
    ], fluid=True)
    check_pool(fluid_pools[1], "evidence.published_jei.fluid_pools[1]", 0.4, [
        {"id": "lava", "amount": 134217728, "weight": 1},
    ], fluid=True)
    return True


def validate_client(row, world):
    """Validate the actual JEI screen/category, visible alternatives, and named hover tooltip."""
    object_value(row, "client evidence")
    need(row.get("schema") == CLIENT_SCHEMA, "wrong live JEI schema")
    need(row.get("screen") == "mezz.jei.gui.recipes.RecipesGui", "actual JEI RecipesGui screen was not observed")
    need(row.get("category") == "resourcefulbees:centrifuge", "wrong JEI category UID")
    need(row.get("recipe") == JEI_RECIPE_ID, "wrong displayed native fixture")
    for key, expected in (("ingredient_count", 2), ("item_output_groups", 2), ("fluid_output_groups", 2),
                          ("chance_groups", 2)):
        integer(row.get(key), expected, f"client evidence.{key}")
    need(row.get("named_tooltip") == NAMED_OUTPUT, "missing translated native named-output hover tooltip")
    need(type(world) is dict and type(world.get("start_tick")) is int and type(world.get("end_tick")) is int
         and world["end_tick"] - world["start_tick"] == 400, "wrong native tick span for client evidence")
    return True
