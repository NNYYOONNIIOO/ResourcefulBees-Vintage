"""Independent numeric contract for the native R72 cross-chunk courier witness."""

import math


def _need(condition, message):
    if not condition:
        raise AssertionError(message)


def _integer(value, name):
    _need(type(value) is int, f"{name} must be an integer")
    return value


def _number(value, name):
    _need(type(value) in (int, float) and math.isfinite(value), f"{name} must be a finite number")
    return value


def _phase(row, name):
    value = row.get(name)
    _need(type(value) is dict, f"missing {name} phase")
    offset = _integer(value.get("offset"), f"{name}.offset")
    tick = _integer(value.get("worldTick"), f"{name}.worldTick")
    for coordinate in ("x", "z"):
        _number(value.get(coordinate), f"{name}.{coordinate}")
    return value, offset, tick


def _cargo(value, name):
    _need(type(value) is dict, f"missing {name}")
    _need(value.get("id") == "minecraft:coal" and value.get("count") == 16
          and value.get("marker") == "cross-chunk-trip", f"{name} lost the tagged cargo")


def validate(row, world):
    """Raise on any failed measurement, independent of the Java lane's PASS verdict."""
    _need(type(row) is dict, "courier evidence must be an object")
    _need(type(world) is dict, "world evidence must be an object")
    start = _integer(world.get("start_tick"), "world.start_tick")
    end = _integer(world.get("end_tick"), "world.end_tick")
    _need(start > 0 and end - start == 400, "world clock must cover exactly 400 native ticks")
    _need(row.get("schema") == "r72-courier-lane/v1", "wrong courier evidence schema")
    _need(_integer(row.get("startWorldTick"), "startWorldTick") == start
          and _integer(row.get("endWorldTick"), "endWorldTick") == end,
          "courier evidence does not span the native world interval")

    route_distance = _number(row.get("routeDistance"), "routeDistance")
    search_range = _number(row.get("searchRange"), "searchRange")
    _need(route_distance >= 48.0, "route must be a meaningful long flight (at least 48 blocks)")
    _need(search_range == 32.0 and route_distance > search_range - 2.0,
          "route must exceed the native path search range threshold")
    _need(type(row.get("controllerRadius")) is int and row["controllerRadius"] == 64,
          "long route must be within the upgraded native controller radius")
    source_x = _integer(row.get("sourceX"), "sourceX")
    destination_x = _integer(row.get("destinationX"), "destinationX")
    _need(destination_x - source_x >= 48 and math.isclose(route_distance, destination_x - source_x, abs_tol=0.1),
          "measured flight distance does not match the forward X route")
    source_chunk = _integer(row.get("sourceChunkX"), "sourceChunkX")
    destination_chunk = _integer(row.get("destinationChunkX"), "destinationChunkX")
    _need(source_chunk == source_x >> 4 and destination_chunk == destination_x >> 4
          and destination_chunk - source_chunk >= 3,
          "route endpoints must span at least three X chunk boundaries")
    visited = row.get("visitedChunkXs")
    _need(type(visited) is list and all(type(c) is int for c in visited), "missing observed flight chunks")
    _need(len(set(visited)) >= 3 and all(source_chunk <= c <= destination_chunk for c in visited),
          "native courier did not traverse at least three route X chunks")

    assigned, assigned_at, assigned_tick = _phase(row, "assigned")
    pickup, pickup_at, pickup_tick = _phase(row, "pickup")
    leg, leg_at, leg_tick = _phase(row, "longLegPath")
    transit, transit_at, transit_tick = _phase(row, "transit")
    delivery, delivery_at, delivery_tick = _phase(row, "delivery")
    _need(0 < assigned_at < pickup_at < leg_at < transit_at < delivery_at <= 400,
          "assignment, pickup, transit and delivery offsets are out of order")
    _need((assigned_tick, pickup_tick, leg_tick, transit_tick, delivery_tick)
          == tuple(start + offset for offset in (assigned_at, pickup_at, leg_at, transit_at, delivery_at)),
          "phase world ticks do not match native offsets")
    _need(assigned.get("state") == "TRAVELING_TO_SOURCE"
          and pickup.get("state") == "TRAVELING_TO_DESTINATION"
          and leg.get("state") == "TRAVELING_TO_DESTINATION",
          "courier did not follow the expected assigned and loaded trip states")
    _integer(pickup.get("sourceCount"), "pickup.sourceCount")
    _need(pickup["sourceCount"] == 0, "source still contains cargo after pickup")
    _cargo(pickup.get("cargo"), "pickup cargo")

    leg_distance = _number(leg.get("distanceFromBee"), "longLegPath.distanceFromBee")
    leg_nodes = _integer(leg.get("pathNodes"), "longLegPath.pathNodes")
    _need(leg_distance >= search_range * 0.80 and leg_nodes > 1,
          "native long-leg path did not use the range-bounded planner toward the real endpoint")
    leg_to_destination = _number(leg.get("distanceToDestination"), "longLegPath.distanceToDestination")
    final_x = _integer(leg.get("finalX"), "longLegPath.finalX")
    _integer(leg.get("finalY"), "longLegPath.finalY")
    _integer(leg.get("finalZ"), "longLegPath.finalZ")
    _need(source_x < final_x < destination_x and leg_to_destination >= route_distance - search_range * 0.85,
          "first native long-leg path did not point down-route toward the distant endpoint")
    _cargo(transit.get("cargo"), "transit cargo")
    _cargo(delivery.get("destinationCargo"), "delivered cargo")

    transit_distance = _number(transit.get("distanceFromSource"), "transit.distanceFromSource")
    max_distance = _number(row.get("maxDistanceFromSource"), "maxDistanceFromSource")
    delivery_distance = _number(delivery.get("distanceFromSource"), "delivery.distanceFromSource")
    to_destination = _number(delivery.get("distanceToDestination"), "delivery.distanceToDestination")
    _need(transit_distance >= route_distance * 0.5 and max_distance >= route_distance * 0.8,
          "tagged courier cargo did not make meaningful native flight progress")
    _need(transit["x"] > pickup["x"] + route_distance * 0.4
          and delivery["x"] >= destination_x - 3 and delivery_distance >= route_distance * 0.8
          and to_destination <= 2.0,
          "tagged cargo did not reach the far delivery endpoint")
    return True
