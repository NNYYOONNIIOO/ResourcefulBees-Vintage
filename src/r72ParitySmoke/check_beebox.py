"""R72 native Bee Box capture-to-portability-to-release receipt contract."""
from uuid import UUID


BEE = "resourcefulbees:coal_bee"
BOX = "resourcefulbees:bee_box"
TEMP = "resourcefulbees:bee_box_temp"


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def object_at(value, key, where):
    require(type(value) is dict, f"{where} must be an object")
    require(key in value and type(value[key]) is dict, f"{where}.{key} must be an object")
    return value[key]


def uuid_text(value, where):
    require(type(value) is str, f"{where} must be a UUID string")
    try:
        parsed = UUID(value)
    except (ValueError, AttributeError) as problem:
        raise AssertionError(f"{where} is not a UUID") from problem
    require(str(parsed) == value.lower(), f"{where} is not canonical")
    return value.lower()


def validate(evidence, world):
    """Reject absent, contradictory, non-native-tick, or identity-losing evidence."""
    require(type(evidence) is dict, "Bee Box evidence must be an object")
    require(type(world) is dict, "R72 world evidence must be an object")
    start = world.get("start_tick")
    end = world.get("end_tick")
    require(type(start) is int and type(end) is int and start > 0 and end - start == 400,
            "Bee Box proof requires the coordinator's consecutive +400 native window")
    require(world.get("native_reload_tick") == start and world.get("vanilla_loot_refreshed") is True,
            "Bee Box proof must follow the run's native /reload")
    require(type(evidence.get("lane_end_tick")) is int and evidence["lane_end_tick"] == end,
            "Bee Box lane evidence was not captured at the coordinator's native +400 endpoint")

    control = object_at(evidence, "temporary_control", "evidence")
    capture = object_at(evidence, "capture", "evidence")
    first = object_at(evidence, "initial_placement", "evidence")
    portable = object_at(evidence, "portable_drop", "evidence")
    placed = object_at(evidence, "portable_placement", "evidence")
    release = object_at(evidence, "release", "evidence")

    require(control.get("mode") == "temporary" and control.get("capture_accepted") is False
            and control.get("source_alive") is True and type(control.get("occupant_count")) is int
            and control.get("occupant_count") == 0
            and control.get("entity_type") == BEE,
            "Temporary-box negative control did not leave the live bee uncaptured")

    original = uuid_text(capture.get("source_uuid"), "capture.source_uuid")
    inserted = capture.get("insertion_time")
    capture_tick = capture.get("capture_tick")
    require(capture.get("method") == "ItemBeeBox.itemInteractionForEntity"
            and capture.get("accepted") is True and capture.get("source_dead") is True
            and capture.get("entity_type") == BEE and capture.get("tagged_uuid") == original
            and type(capture.get("occupant_count")) is int and capture.get("occupant_count") == 1
            and type(inserted) is int
            and type(capture_tick) is int and inserted == capture_tick == start,
            "Real reusable-box capture did not seal the live bee UUID and insertion time")

    for name, row in (("initial_placement", first), ("portable_placement", placed)):
        require(row.get("method") == "ItemBlock.onItemUse" and row.get("result") == "SUCCESS"
                and row.get("block") == BOX and type(row.get("tile_bee_count")) is int
                and row.get("tile_bee_count") == 1
                and row.get("entity_type") == BEE and row.get("tagged_uuid") == original
                and row.get("insertion_time") == inserted,
                f"{name} did not preserve the occupant in the actual placed tile")

    drop_uuid = uuid_text(portable.get("tagged_uuid"), "portable_drop.tagged_uuid")
    require(portable.get("method") == "BlockBeeBox.harvestBlock" and portable.get("sneaking") is True
            and type(portable.get("drop_entity_count")) is int and portable.get("drop_entity_count") == 1
            and portable.get("drop_entity_alive_when_observed") is True
            and portable.get("item") == BOX
            and type(portable.get("stack_count")) is int and portable["stack_count"] == 1
            and type(portable.get("occupant_count")) is int and portable["occupant_count"] == 1
            and portable.get("entity_type") == BEE
            and drop_uuid == original and portable.get("insertion_time") == inserted
            and portable.get("source_block_removed") is True,
            "Sneaking harvest did not yield one live, portable, identity-preserving Bee Box item")

    released_uuid = uuid_text(release.get("released_uuid"), "release.released_uuid")
    release_tick = release.get("tick")
    offset = release.get("offset")
    require(release.get("mode") == "standing" and release.get("method") == "BlockBeeBox.harvestBlock"
            and type(offset) is int and 20 <= offset <= 400 and type(release_tick) is int
            and release_tick == start + offset and end >= release_tick
            and release.get("source_uuid_registered_before") is False
            and release.get("block_removed") is True and release.get("source_uuid") == original
            and release.get("released_found") is True and release.get("released_alive") is True
            and release.get("released_is_new_entity") is True and released_uuid == original
            and release.get("released_type") == BEE and release.get("no_gravity") is True
            and type(release.get("occupant_count_after_summon")) is int
            and release.get("occupant_count_after_summon") == 0
            and type(release.get("ordinary_drop_count")) is int and release.get("ordinary_drop_count") == 1
            and type(release.get("ordinary_drop_occupant_count")) is int
            and release.get("ordinary_drop_occupant_count") == 0,
            "Standing harvest did not release exactly the captured bee from the placed portable box")
    return True
