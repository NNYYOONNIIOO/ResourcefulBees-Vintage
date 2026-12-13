"""Independent R72 Beepedia server and client evidence checks."""

from __future__ import annotations

import base64
import binascii
import gzip
import io
import struct
import zlib
from typing import Any, BinaryIO, Mapping
from uuid import UUID

BEE = "resourcefulbees:wither_bee"
TRAIT = "resourcefulbees:nether"
DISCOVERY_KEY = "resourcefulbees:bee_discovery"
MAX_COMPRESSED_NBT = 32 * 1024
MAX_PLAYER_NBT = 256 * 1024


def _require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError("R72 Beepedia: " + message)


def _read_exact(stream: BinaryIO, size: int) -> bytes:
    data = stream.read(size)
    if len(data) != size:
        raise ValueError("R72 Beepedia: truncated player NBT")
    return data


def _unpack(stream: BinaryIO, fmt: str) -> Any:
    return struct.unpack(fmt, _read_exact(stream, struct.calcsize(fmt)))[0]


def _read_string(stream: BinaryIO) -> str:
    size = _unpack(stream, ">H")
    return _read_exact(stream, size).decode("utf-8", errors="replace")


def _payload(stream: BinaryIO, tag: int, depth: int = 0) -> Any:
    _require(depth <= 64, "player NBT is nested too deeply")
    if tag == 1:
        return _unpack(stream, ">b")
    if tag == 2:
        return _unpack(stream, ">h")
    if tag == 3:
        return _unpack(stream, ">i")
    if tag == 4:
        return _unpack(stream, ">q")
    if tag == 5:
        return _unpack(stream, ">f")
    if tag == 6:
        return _unpack(stream, ">d")
    if tag == 7:
        size = _unpack(stream, ">i")
        _require(0 <= size <= 16_000_000, "invalid NBT byte array length")
        return _read_exact(stream, size)
    if tag == 8:
        return _read_string(stream)
    if tag == 9:
        item_tag = _unpack(stream, ">B")
        size = _unpack(stream, ">i")
        _require(0 <= size <= 1_000_000, "invalid NBT list length")
        return [_payload(stream, item_tag, depth + 1) for _ in range(size)]
    if tag == 10:
        compound = {}
        while True:
            child = _unpack(stream, ">B")
            if child == 0:
                return compound
            _require(1 <= child <= 12, f"invalid NBT tag type {child}")
            name = _read_string(stream)
            _require(name not in compound, f"duplicate player NBT key {name!r}")
            compound[name] = (child, _payload(stream, child, depth + 1))
    if tag in (11, 12):
        size = _unpack(stream, ">i")
        _require(0 <= size <= 16_000_000, "invalid NBT array length")
        width = 4 if tag == 11 else 8
        raw = _read_exact(stream, size * width)
        code = ">i" if tag == 11 else ">q"
        return list(struct.unpack(f">{size}{code[1:]}", raw)) if size else []
    raise ValueError(f"R72 Beepedia: unsupported NBT tag type {tag}")


def _player_data(row: Mapping[str, Any]) -> Mapping[str, Any]:
    encoded = row.get("player_nbt_gzip_base64")
    _require(type(encoded) is str and 0 < len(encoded) <= ((MAX_COMPRESSED_NBT + 2) // 3) * 4,
             "bounded native player save bytes are missing")
    try:
        compressed = base64.b64decode(encoded, validate=True)
        _require(0 < len(compressed) <= MAX_COMPRESSED_NBT, "invalid compressed player save size")
        with gzip.GzipFile(fileobj=io.BytesIO(compressed), mode="rb") as stream:
            data = stream.read(MAX_PLAYER_NBT + 1)
        _require(0 < len(data) <= MAX_PLAYER_NBT, "invalid expanded player save size")
        with io.BytesIO(data) as stream:
            root_tag = _unpack(stream, ">B")
            _require(root_tag == 10, "player NBT root is not a compound")
            _read_string(stream)  # Root name is empty in vanilla, but need not be.
            root = _payload(stream, root_tag)
            _require(not stream.read(1), "unexpected data after player NBT root")
    except (binascii.Error, OSError, EOFError, struct.error, zlib.error) as exc:
        raise ValueError(f"R72 Beepedia: could not read saved player NBT: {exc}") from exc
    return root


def _tag(compound: Mapping[str, Any], key: str, expected: int, message: str) -> Any:
    kind, value = compound.get(key, (0, None))
    _require(kind == expected, message)
    return value


def _saved_discovery(row: Mapping[str, Any], player_uuid: str) -> tuple[Mapping[str, Any], int]:
    root = _player_data(row)
    uuid_bits = [_tag(root, "UUID" + half, 4, "saved player UUID is missing its NBT longs") for half in ("Most", "Least")]
    mask = (1 << 64) - 1
    _require(str(UUID(int=((uuid_bits[0] & mask) << 64) | (uuid_bits[1] & mask))) == player_uuid,
             "saved player UUID differs from the integrated owner")
    forge = _tag(root, "ForgeData", 10, "saved player has no ForgeData compound")
    persisted = _tag(forge, "PlayerPersisted", 10, "saved player has no PlayerPersisted compound")
    book = _tag(persisted, DISCOVERY_KEY, 10, "saved player has no Beepedia discovery compound")
    seen = _tag(book, BEE, 4, "saved Wither Bee discovery is missing or is not an NBT long")
    _require(seen > 0, "saved Wither Bee discovery is not positive")
    return book, seen


def _owner(row: Mapping[str, Any], world: Mapping[str, Any]) -> str:
    _require(isinstance(row, Mapping) and isinstance(world, Mapping), "expected native evidence and world metadata")
    player = world.get("player")
    _require(type(player) is str and row.get("player_uuid") == player,
             "Beepedia evidence must identify the integrated world owner")
    return player


def _results(row: Mapping[str, Any], key: str) -> list[str]:
    value = row.get(key)
    _require(type(value) is list and all(type(entry) is str and entry for entry in value), f"missing {key} list")
    return value


def validate(row: Mapping[str, Any], world: Mapping[str, Any]) -> None:
    """Validate native book discovery, repeat stability, player save NBT and context."""
    owner = _owner(row, world)
    _require(row.get("book") == "resourcefulbees:beepedia", "native lane did not use the survival Beepedia book")
    _require(row.get("bee") == BEE, "native lane used the wrong registered bee")
    _require(row.get("known_before") is False, "native discovery was not fresh")
    _require(row.get("first_interaction_handled") is True, "the actual book interaction did not handle the bee")
    _require(row.get("repeat_interaction_handled") is True, "the repeated actual book interaction was not handled")
    first = row.get("first_seen")
    _require(type(first) is int and first > 0, "first discovery epoch is missing")
    repeat = row.get("after_repeat")
    _require(type(repeat) is int and repeat == first, "repeat interaction changed the first-discovery timestamp")
    _require(row.get("book_has_nbt") is False, "discovery was stored on the book stack")
    _require(row.get("persisted_long") is True, "native saved tag was not an NBT long")
    saved_by_java = row.get("persisted_seen")
    _require(type(saved_by_java) is int and saved_by_java == first, "player-save NBT round trip lost or changed discovery")
    _require(row.get("position_unchanged") is True, "native lane changed player position")
    _require(row.get("dimension_unchanged") is True, "native lane changed player dimension")
    _require(row.get("container_unchanged") is True, "native lane changed the open container")
    start, end = row.get("native_start_tick"), row.get("native_end_tick")
    _require(type(start) is int and type(end) is int and end - start == 400
             and start == world.get("start_tick") and end == world.get("end_tick"),
             "Beepedia native tick window must match the runner's +0 to +400")
    _, saved_seen = _saved_discovery(row, owner)
    _require(saved_seen == first, "saved world's player data disagrees with native first-seen evidence")


def validate_client(row: Mapping[str, Any], world: Mapping[str, Any]) -> None:
    """Validate client sync, actual screen-handler navigation, tooltip event and capture state."""
    owner = _owner(row, world)
    _require(row.get("driver") == "scripted-gui-handlers", "client lane did not identify its scripted real-handler driver")
    _require(row.get("book") == "resourcefulbees:beepedia" and row.get("item_use_result") == "SUCCESS",
             "client did not successfully use the survival book")
    _require(row.get("creative_book") is False, "client opened a creative book")
    native = world["lanes"].get("beepedia")
    _require(isinstance(native, Mapping) and native.get("status") == "PASS", "no server Beepedia witness for client sync")
    server_row = native.get("evidence")
    _require(isinstance(server_row, Mapping) and server_row.get("player_uuid") == owner,
             "server Beepedia evidence does not identify the client player")
    saved_book, saved_seen = _saved_discovery(server_row, owner)
    client_seen = row.get("first_seen_client")
    _require(type(client_seen) is int and client_seen == saved_seen, "client discovery timestamp differs from the saved player")

    locked = row.get("locked")
    _require(isinstance(locked, Mapping), "locked-row interaction evidence is missing")
    locked_id = locked.get("id")
    _require(type(locked_id) is str and locked_id.startswith("resourcefulbees:")
             and locked_id != BEE and locked_id not in saved_book, "locked-row witness is not an undiscovered bee")
    _require(locked.get("enabled") is False and locked.get("known") is False,
             "undiscovered row was enabled or present in client discovery")
    before, after = locked.get("before_click"), locked.get("after_click")
    _require(isinstance(before, Mapping) and isinstance(after, Mapping), "locked-row handler states are missing")
    _require(before.get("page") == before.get("trait") == before.get("query") == ""
             and before.get("category") == "BEES" and before == after,
             "clicking an undiscovered row navigated the detail page")
    _require(locked.get("query") == locked_id and locked_id not in _results(locked, "results"),
             "search exposed an undiscovered bee by identifier")
    results = _results(row, "search_results")
    _require(row.get("query") == "wither_bee" and BEE in results, "search did not find the synchronized Wither Bee")

    opened = row.get("opened_bee")
    bee_traits = row.get("bee_traits")
    trait_open = row.get("trait_open")
    honey = row.get("on_honey_category")
    bees = row.get("on_bees_category")
    reselected = row.get("reselected_bee")
    final = row.get("final")
    for label, state in (("opened bee", opened), ("bee Traits", bee_traits), ("trait detail", trait_open),
                         ("Honey category", honey), ("Bees category", bees), ("reselected bee", reselected),
                         ("final trait page", final)):
        _require(isinstance(state, Mapping), f"{label} GUI state is missing")
    _require(opened.get("page") == BEE and opened.get("section") == "OVERVIEW", "search result did not open the bee overview")
    _require(bee_traits.get("page") == BEE and bee_traits.get("section") == "TRAITS", "bee Traits tab did not open")
    _require(trait_open.get("page") == TRAIT and trait_open.get("trait") == TRAIT,
             "trait card did not navigate to Nether details")
    _require(honey.get("category") == "HONEY" and honey.get("page") == honey.get("trait") == TRAIT,
             "changing sidebar category discarded the open trait detail")
    _require(bees.get("category") == "BEES" and bees.get("page") == bees.get("trait") == TRAIT,
             "returning to Bees discarded the open trait detail")
    _require(honey.get("query") == bees.get("query") == row["query"] and BEE not in _results(row, "honey_results")
             and _results(row, "restored_results") == results,
             "sidebar did not rebuild and restore search results across categories")
    _require(reselected.get("page") == BEE and reselected.get("section") == "OVERVIEW",
             "reselecting the bee did not return to Overview")
    _require(final.get("page") == TRAIT and final.get("trait") == TRAIT and final.get("category") == "BEES",
             "final screenshot state is not the Nether trait reached from the bee")
    _require(row.get("final_screen") == "GuiBeepedia", "final real Beepedia screen was not left open")
    for axis in ("width", "height"):
        gui, framebuffer = row.get(f"gui_{axis}"), row.get(f"framebuffer_{axis}")
        _require(type(gui) is int and type(framebuffer) is int and 0 < gui <= framebuffer,
                 f"actual GUI and framebuffer {axis} were not measured")
    tooltip = row.get("tooltip")
    _require(isinstance(tooltip, Mapping) and tooltip.get("event") == "RenderTooltipEvent.PostText",
             "no real rendered tooltip event was observed")
    _require(tooltip.get("stack") == "minecraft:netherrack", "tooltip came from the wrong trait icon")
    lines = tooltip.get("lines")
    _require(type(lines) is list and all(type(line) is str for line in lines) and any(line.strip() for line in lines),
             "rendered tooltip text is missing")
