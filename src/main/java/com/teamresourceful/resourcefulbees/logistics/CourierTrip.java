package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.PickupResult;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;

import javax.annotation.Nullable;
import java.util.UUID;

/** Entity-owned assignment and single-type payload; moving/reloading a bee never clears its cargo. */
public final class CourierTrip {
    public enum State {
        IDLE, TRAVELING_TO_SOURCE, PICKING_UP, TRAVELING_TO_DESTINATION, DELIVERING, RETURNING, BLOCKED, WAITING_FOR_ROUTE_UPDATE
    }

    @Nullable private UUID route;
    private State state = State.IDLE;
    private Cargo cargo = Cargo.EMPTY;
    private boolean recovery;
    @Nullable private Endpoint recoverySource;
    private int recoveryDimension;

    @Nullable public UUID routeId() { return route; }
    public State state() { return state; }
    public Cargo cargo() { return cargo; }
    public boolean hasCargo() { return !cargo.isEmpty(); }
    public boolean isRecovery() { return recovery; }
    @Nullable public Endpoint recoveryEndpoint(WorldServer world) {
        return recoveryDimension == world.provider.getDimension() ? recoverySource : null;
    }
    public void state(State next) { state = next; }

    boolean assign(UUID route) {
        if (this.route != null || isRecovery()) return false;
        this.route = route;
        state = hasCargo() ? State.TRAVELING_TO_DESTINATION : State.TRAVELING_TO_SOURCE;
        return true;
    }

    void clearAssignment() {
        route = null;
        state = isRecovery() ? State.BLOCKED : State.IDLE;
    }

    boolean cargoFits(CourierRoute route) {
        if (isRecovery()) return false;
        if (cargo.isEmpty()) return true;
        if (cargo.resource() != route.resource) return false;
        // Reassignment must explicitly opt in to already-carried items or fluid.
        if (route.resource != Resource.ENERGY && route.filter.mode != FilterMode.WHITELIST) return false;
        switch (route.resource) {
            case ITEM: return route.filter.allows(cargo.items().getItem().getRegistryName());
            case FLUID: return route.filter.allows(CourierTransfer.fluidId(cargo.fluid().getFluid()));
            case ENERGY: return true;
            default: throw new AssertionError(route.resource);
        }
    }

    /** At the source with an empty payload; a matching assignment may outlive the receiver's loaded chunk. */
    public CourierTransfer.Status pickup(WorldServer world, CourierRoute route, int limit) {
        if (hasCargo()) return CourierTransfer.Status.DESTINATION_FULL;
        PickupResult result = route.id.equals(this.route)
                ? CourierPorts.pickupAssigned(world, route, limit)
                : CourierPorts.pickup(world, route, limit);
        cargo = result.cargo;
        if (result.recoveryOnly && !cargo.isEmpty()) {
            recovery = true;
            recoverySource = route.source;
            recoveryDimension = world.provider.getDimension();
        }
        return result.status;
    }

    public int deliver(WorldServer world, CourierRoute route, int limit) {
        if (isRecovery() || cargo.isEmpty() || cargo.resource() != route.resource) return 0;
        return deposit(world, route.destination, limit);
    }

    public int returnRejected(WorldServer world, int limit) {
        Endpoint origin = recoveryEndpoint(world);
        if (origin == null) return 0;
        int moved = deposit(world, origin, limit);
        if (!hasCargo()) { recovery = false; recoverySource = null; }
        return moved;
    }

    private int deposit(WorldServer world, Endpoint target, int limit) {
        int before = cargo.amount();
        cargo = CourierPorts.deposit(world, target, cargo, limit);
        return before - cargo.amount();
    }

    public ItemStack takeDeathItems() {
        if (cargo.resource() != Resource.ITEM) return ItemStack.EMPTY;
        ItemStack items = cargo.items();
        cargo = Cargo.EMPTY;
        recovery = false;
        recoverySource = null;
        return items;
    }

    void write(NBTTagCompound tag) {
        if (route != null) tag.setUniqueId("RouteId", route);
        if (hasCargo()) {
            tag.setString("CargoType", cargo.resource().name());
            tag.setTag("Cargo", cargo.write());
            if (recovery) tag.setBoolean("RecoveryOnly", true);
            if (recoverySource != null) {
                tag.setTag("RecoverySource", recoverySource.write());
                tag.setInteger("RecoveryDimension", recoveryDimension);
            }
        }
        if (route != null || hasCargo()) tag.setString("State", state.name());
    }

    void read(NBTTagCompound tag, boolean hasColony) {
        route = hasColony && tag.hasUniqueId("RouteId") ? tag.getUniqueId("RouteId") : null;
        cargo = Cargo.EMPTY;
        recovery = false;
        recoverySource = null;
        try {
            if (tag.hasKey("Cargo", NBT.TAG_COMPOUND)) cargo = Cargo.read(tag.getCompoundTag("Cargo"), Resource.valueOf(tag.getString("CargoType")));
        } catch (IllegalArgumentException ignored) { /* Invalid cargo has no recoverable typed identity. */ }
        recovery = hasCargo() && tag.getBoolean("RecoveryOnly");
        if (recovery && tag.hasKey("RecoverySource", NBT.TAG_COMPOUND) && tag.hasKey("RecoveryDimension", NBT.TAG_INT)) {
            try {
                recoverySource = Endpoint.read(tag.getCompoundTag("RecoverySource"));
                recoveryDimension = tag.getInteger("RecoveryDimension");
            } catch (IllegalArgumentException ignored) { /* Keep rejected cargo if its return address is invalid. */ }
        }
        state = State.IDLE;
        if (isRecovery()) state = State.BLOCKED;
        else if (route != null) {
            if (hasCargo()) state = State.TRAVELING_TO_DESTINATION;
            else {
                try {
                    State saved = State.valueOf(tag.getString("State"));
                    if (saved == State.PICKING_UP || saved == State.RETURNING || saved == State.WAITING_FOR_ROUTE_UPDATE) state = saved;
                } catch (IllegalArgumentException ignored) { }
                if (state == State.IDLE) state = State.TRAVELING_TO_SOURCE;
            }
        }
    }
}
