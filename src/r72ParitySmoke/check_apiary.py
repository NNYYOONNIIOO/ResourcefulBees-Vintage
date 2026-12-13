"""Evidence contract for the Forge 1.12.2 native Apiary release lane."""

from copy import deepcopy
import re
from uuid import UUID


SCHEMA = "r72-apiary-lane/v1"
BEE = "resourcefulbees:coal_bee"
OUTPUT = "resourcefulbees:coal_honeycomb_block"
STONE = "minecraft:stone"
RELEASE_OFFSET = 300
END_OFFSET = 400
SLOT_COUNT = 28
SLOT_LIMIT = 64
OUTPUT_COUNT = 8
PHASE_OFFSETS = {
    "sealed": 0,
    "waiting": RELEASE_OFFSET - 1,
    "boundary": RELEASE_OFFSET,
    "opened": RELEASE_OFFSET,
    "next_tick": RELEASE_OFFSET + 1,
    "end": END_OFFSET,
}
CASES = ("empty", "partial", "full", "blocked")
PHASES = tuple(PHASE_OFFSETS)


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def keys(value, expected, where):
    require(type(value) is dict, f"{where} must be an object")
    require(set(value) == set(expected), f"{where} keys differ: {sorted(value)}")


def integer(value, where, minimum=0):
    require(type(value) is int and value >= minimum, f"{where} must be an integer >= {minimum}")
    return value


def validate(row, world):
    """Raise unless raw native Apiary measurements satisfy the timed inventory contract."""
    keys(row, {"schema", *PHASES}, "evidence")
    require(row["schema"] == SCHEMA, f"wrong Apiary schema: {row['schema']!r}")
    require(type(world) is dict, "world metadata must be an object")
    start = integer(world.get("start_tick"), "world.start_tick", 1)
    end = integer(world.get("end_tick"), "world.end_tick", 1)
    require(end - start == END_OFFSET, "native world clock must cover exactly 400 ticks")
    require(integer(world.get("native_reload_tick"), "world.native_reload_tick", 1) == start,
            "native /reload tick must match the lane start")
    require(world.get("world") == "rb112-r72-parity" and type(world.get("seed")) is int
            and world.get("seed") == 9983436,
            "unexpected world or fixed seed")

    samples = {}
    for phase, offset in PHASE_OFFSETS.items():
        sample = row[phase]
        keys(sample, {"world_tick", "nearby_item_entities", "cases"}, f"evidence.{phase}")
        require(integer(sample["world_tick"], f"{phase}.world_tick", 1) == start + offset,
                f"{phase} is not at native offset +{offset}")
        require(integer(sample["nearby_item_entities"], f"{phase}.nearby_item_entities") == 0,
                f"{phase}: Apiary fixture contains unexpected item entities")
        keys(sample["cases"], CASES, f"{phase}.cases")
        samples[phase] = {}
        for name in CASES:
            snap = sample["cases"][name]
            keys(snap, {"tier", "apiary_output", "exit_block", "occupants", "released",
                        "slot_count", "slots"}, f"{phase}.{name}")
            require(type(snap["tier"]) is int and snap["tier"] == 4, f"{phase}.{name} is not tier four")
            require(integer(snap["slot_count"], f"{phase}.{name}.slot_count") == SLOT_COUNT,
                    f"{phase}.{name} inventory must contain 28 slots")
            output = snap["apiary_output"]
            keys(output, {"item", "meta", "tagged", "count"}, f"{phase}.{name}.apiary_output")
            require(type(output["item"]) is str and output["item"] == OUTPUT
                    and type(output["meta"]) is int and output["meta"] == 0
                    and type(output["tagged"]) is bool and output["tagged"] is False
                    and type(output["count"]) is int and output["count"] == OUTPUT_COUNT,
                    f"{phase}.{name} resolved an unexpected coal Apiary output: {output!r}")
            require(type(snap["exit_block"]) is str, f"{phase}.{name}.exit_block must be a registry id")
            slots = _decode_slots(snap["slots"], f"{phase}.{name}.slots")
            occupants = _decode_occupants(snap["occupants"], f"{phase}.{name}.occupants")
            released = _decode_released(snap["released"], f"{phase}.{name}.released")
            samples[phase][name] = {"raw": snap, "slots": slots, "occupants": occupants,
                                    "released": released, "output": output}

    identities = _validate_sealed(samples["sealed"])
    expected_insertions = {}
    seeded = {name: deepcopy(samples["sealed"][name]["slots"]) for name in CASES}
    for name in CASES:
        expected_slots, inserted = _insert_first_fit(seeded[name], samples["sealed"][name]["output"])
        expected_insertions[name] = inserted
        require(inserted == {"empty": 8, "partial": 4, "full": 0, "blocked": 8}[name],
                f"{name} fixture did not provide its intended output capacity: inserted {inserted}")

    release_sets = {
        "sealed": set(),
        "waiting": set(),
        "boundary": {"empty", "partial", "full"},
        "opened": {"empty", "partial", "full"},
        "next_tick": set(CASES),
        "end": set(CASES),
    }
    for phase in PHASES:
        offset = PHASE_OFFSETS[phase]
        for name in CASES:
            observed = samples[phase][name]
            expected_slots = deepcopy(seeded[name])
            if name in release_sets[phase]:
                expected_slots, inserted = _insert_first_fit(expected_slots, observed["output"])
                require(inserted == expected_insertions[name], f"{phase}.{name} output capacity changed")
            if phase in {"opened", "next_tick", "end"} and name in {"partial", "full"}:
                removed = expected_slots.pop(27, None)
                require(removed == _stack(STONE, 64), f"{phase}.{name} did not start with the planned clear slot")
            require(observed["slots"] == expected_slots,
                    f"{phase}.{name} slots differ from sealed inventory plus first-fit output: "
                    f"expected {expected_slots!r}, got {observed['slots']!r}")

            blocked_exit = name == "blocked" and phase in {"sealed", "waiting", "boundary"}
            expected_exit = "minecraft:stone" if blocked_exit else "minecraft:air"
            require(observed["raw"]["exit_block"] == expected_exit,
                    f"{phase}.{name} exit should be {expected_exit}")

            should_wait = phase in {"sealed", "waiting"} or (name == "blocked" and phase in {"boundary", "opened"})
            expected_occupants = 1 if should_wait else 0
            require(len(observed["occupants"]) == expected_occupants,
                    f"{phase}.{name} has {len(observed['occupants'])} stored bees, expected {expected_occupants}")
            if should_wait:
                occupant = observed["occupants"][0]
                bee_id = identities[name]
                expected_ticks = offset
                require(occupant == {"uuid": bee_id, "species": BEE, "ticks": expected_ticks,
                                     "duration": RELEASE_OFFSET, "nectar": True, "locked": False},
                        f"{phase}.{name} stored bee timing or state changed: {occupant!r}")

            should_be_released = name in release_sets[phase]
            released = observed["released"]
            if should_be_released:
                require(released == {"uuid": identities[name], "species": BEE,
                                     "nectar": False, "home_matches": True},
                        f"{phase}.{name} did not preserve and release the expected bee: {released!r}")
            else:
                require(released == {}, f"{phase}.{name} released before its exit opened: {released!r}")

    return True


def _decode_slots(value, where):
    require(type(value) is list, f"{where} must be an array")
    result = {}
    order = []
    for index, entry in enumerate(value):
        item_where = f"{where}[{index}]"
        keys(entry, {"slot", "item", "meta", "tagged", "count"}, item_where)
        slot = integer(entry["slot"], f"{item_where}.slot")
        require(1 <= slot < SLOT_COUNT and slot not in result, f"{item_where}.slot is invalid or duplicated")
        item = entry["item"]
        require(type(item) is str and re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", item) is not None,
                f"{item_where}.item is not a namespaced id")
        meta = integer(entry["meta"], f"{item_where}.meta")
        require(type(entry["tagged"]) is bool, f"{item_where}.tagged must be boolean")
        count = integer(entry["count"], f"{item_where}.count", 1)
        require(count <= SLOT_LIMIT, f"{item_where}.count exceeds the fixture stack limit")
        result[slot] = _stack(item, count, meta, entry["tagged"])
        order.append(slot)
    require(order == sorted(order), f"{where} must be ordered by slot")
    return result


def _decode_occupants(value, where):
    require(type(value) is list, f"{where} must be an array")
    decoded = []
    for index, entry in enumerate(value):
        item_where = f"{where}[{index}]"
        keys(entry, {"uuid", "species", "ticks", "duration", "nectar", "locked"}, item_where)
        decoded.append({
            "uuid": _uuid(entry["uuid"], f"{item_where}.uuid"),
            "species": entry["species"],
            "ticks": integer(entry["ticks"], f"{item_where}.ticks"),
            "duration": integer(entry["duration"], f"{item_where}.duration"),
            "nectar": _boolean(entry["nectar"], f"{item_where}.nectar"),
            "locked": _boolean(entry["locked"], f"{item_where}.locked"),
        })
    require(len({entry["uuid"] for entry in decoded}) == len(decoded), f"{where} contains duplicate bees")
    return decoded


def _decode_released(value, where):
    require(type(value) is dict, f"{where} must be an object")
    if not value:
        return {}
    keys(value, {"uuid", "species", "nectar", "home_matches"}, where)
    return {"uuid": _uuid(value["uuid"], f"{where}.uuid"), "species": value["species"],
            "nectar": _boolean(value["nectar"], f"{where}.nectar"),
            "home_matches": _boolean(value["home_matches"], f"{where}.home_matches")}


def _validate_sealed(cases):
    identities = {}
    for name in CASES:
        measured = cases[name]
        occupants = measured["occupants"]
        require(len(occupants) == 1, f"sealed.{name} must contain one bee")
        bee_id = occupants[0]["uuid"]
        identities[name] = bee_id
        require(occupants[0] == {"uuid": bee_id, "species": BEE, "ticks": 0,
                                 "duration": RELEASE_OFFSET, "nectar": True, "locked": False},
                f"sealed.{name} has the wrong bee or initial occupation state")
        require(measured["released"] == {}, f"sealed.{name} bee is already outside")
        require(measured["raw"]["exit_block"] == ("minecraft:stone" if name == "blocked" else "minecraft:air"),
                f"sealed.{name} has the wrong initial exit")
        expected = {}
        if name in {"partial", "full"}:
            for slot in range(1, SLOT_COUNT):
                if slot in {2, 26}:
                    expected[slot] = _stack(OUTPUT, SLOT_LIMIT - 2 if name == "partial" else SLOT_LIMIT)
                else:
                    expected[slot] = _stack(STONE, SLOT_LIMIT - 1 if name == "partial" and slot == 1 else SLOT_LIMIT)
        require(measured["slots"] == expected,
                f"sealed.{name} precondition stacks differ from the planned control: {measured['slots']!r}")
    require(len(set(identities.values())) == len(CASES), "each Apiary must start with its own bee")
    return identities


def _insert_first_fit(stacks, output):
    expected = deepcopy(stacks)
    remaining = output["count"]
    resource = _stack(output["item"], 1, output["meta"], output["tagged"])
    for slot in range(1, SLOT_COUNT):
        existing = expected.get(slot)
        if existing is not None and (existing["item"], existing["meta"], existing["tagged"]) != (
                resource["item"], resource["meta"], resource["tagged"]):
            continue
        current = 0 if existing is None else existing["count"]
        inserted = min(SLOT_LIMIT - current, remaining)
        if inserted:
            expected[slot] = _stack(resource["item"], current + inserted, resource["meta"], resource["tagged"])
            remaining -= inserted
        if remaining == 0:
            break
    return expected, output["count"] - remaining


def _stack(item, count, meta=0, tagged=False):
    return {"item": item, "meta": meta, "tagged": tagged, "count": count}


def _uuid(value, where):
    require(type(value) is str, f"{where} must be a UUID string")
    try:
        canonical = str(UUID(value))
    except (ValueError, AttributeError, TypeError) as problem:
        raise AssertionError(f"{where} is not a UUID: {value!r}") from problem
    require(value == canonical, f"{where} must be lowercase canonical UUID text")
    return value


def _boolean(value, where):
    require(type(value) is bool, f"{where} must be boolean")
    return value
