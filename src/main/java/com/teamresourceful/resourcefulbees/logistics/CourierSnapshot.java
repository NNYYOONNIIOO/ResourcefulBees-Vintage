package com.teamresourceful.resourcefulbees.logistics;

import javax.annotation.Nullable;
import java.util.Objects;
import java.util.UUID;

/** A menu-only projection of active, stored, and currently unloaded courier bees. */
public final class CourierSnapshot {
    public enum Location { ACTIVE, STORED, UNLOADED }

    public final UUID id;
    public final String name;
    public final Location location;
    @Nullable public final UUID route, preferred;
    @Nullable public final CourierTrip.State state;
    public final String cargoName;
    public final int cargoAmount;
    public final boolean manual;

    public CourierSnapshot(UUID id, String name, Location location, @Nullable UUID route, @Nullable CourierTrip.State state,
                           String cargoName, int cargoAmount, boolean manual, @Nullable UUID preferred) {
        this.id = id; this.name = name; this.location = location; this.route = route; this.state = state;
        this.cargoName = cargoName; this.cargoAmount = cargoAmount; this.manual = manual; this.preferred = preferred;
    }

    @Override public boolean equals(Object obj) {
        if (!(obj instanceof CourierSnapshot)) return false;
        CourierSnapshot other = (CourierSnapshot) obj;
        return id.equals(other.id) && name.equals(other.name) && location == other.location && Objects.equals(route, other.route)
                && state == other.state && cargoName.equals(other.cargoName) && cargoAmount == other.cargoAmount
                && manual == other.manual && Objects.equals(preferred, other.preferred);
    }

    @Override public int hashCode() { return Objects.hash(id, name, location, route, state, cargoName, cargoAmount, manual, preferred); }
}
