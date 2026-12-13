package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.Constants.NBT;

import javax.annotation.Nullable;
import java.util.UUID;

/** The bee side of the colony binding. A block position alone never confers membership. */
public final class CourierData {
    @Nullable private UUID colony;
    @Nullable private BlockPos controller;
    private int dimension;
    private int returnGrace;
    private final CourierTrip trip = new CourierTrip();

    public boolean isMember() { return colony != null && controller != null; }
    @Nullable public UUID colonyId() { return colony; }
    @Nullable public BlockPos controllerPos() { return controller; }
    public int dimension() { return dimension; }
    public CourierTrip trip() { return trip; }
    public boolean canReturn() { return returnGrace <= 0; }
    void delayReturn(int ticks) { returnGrace = Math.max(returnGrace, ticks); }

    public boolean belongsTo(TileColonyController tile) {
        return tile.getWorld() != null && tile.getWorld().provider.getDimension() == dimension
                && tile.colonyId().equals(colony) && tile.getPos().equals(controller);
    }

    void bind(TileColonyController tile) {
        colony = tile.colonyId();
        controller = tile.getPos().toImmutable();
        dimension = tile.getWorld().provider.getDimension();
        // A live transfer keeps the grace from the last release; binding is not a release.
        trip.clearAssignment(); // Cargo belongs to the bee even if its colony changes.
    }

    void leave() {
        colony = null;
        controller = null;
        returnGrace = 0;
        trip.clearAssignment();
    }

    @Nullable public TileColonyController loadedController(WorldServer world) {
        if (controller == null || world.provider.getDimension() != dimension || !world.isBlockLoaded(controller)) return null;
        TileEntity tile = world.getTileEntity(controller);
        return tile instanceof TileColonyController && !tile.isInvalid() && belongsTo((TileColonyController) tile)
                ? (TileColonyController) tile : null;
    }

    @Nullable public CourierRoute assignedRoute(WorldServer world, UUID bee) {
        TileColonyController tile = loadedController(world);
        UUID id = trip.routeId();
        if (tile == null || id == null || !id.equals(tile.couriers().assignment(bee))) return null;
        CourierRoute route = tile.routes().get(id);
        return route != null && route.enabled && route.execution == CourierRoute.Execution.COURIER && tile.withinRange(route) ? route : null;
    }

    public void tick(EntityResourcefulBee bee) {
        if (returnGrace > 0) --returnGrace;
        if (!(bee.world instanceof WorldServer) || !isMember() || bee.world.getTotalWorldTime() % 20 != 0) return;
        WorldServer world = (WorldServer) bee.world;
        if (world.provider.getDimension() != dimension) {
            notifyDeparture(world, bee.getUniqueID());
            leave();
            return;
        }
        if (!world.isBlockLoaded(controller)) return;
        TileColonyController tile = loadedController(world);
        if (tile == null || !tile.couriers().contains(bee.getUniqueID()) || !bee.hasCourierAbility()) {
            if (tile != null) tile.couriers().removeMember(bee.getUniqueID());
            leave();
            bee.getNavigator().clearPath();
            return;
        }
        UUID beeId = bee.getUniqueID();
        UUID active = tile.couriers().assignment(beeId);
        CourierRoute assigned = assignedRoute(world, beeId);
        if (active != null && (assigned == null || !active.equals(trip.routeId()))) tile.couriers().forgetAssignment(beeId);
        if (trip.routeId() != null && assigned == null) {
            trip.clearAssignment();
            bee.getNavigator().clearPath();
        } else if (assigned != null && trip.state() == CourierTrip.State.WAITING_FOR_ROUTE_UPDATE && !trip.hasCargo()) {
            if (tile.isPending(assigned.id)) tile.couriers().acknowledgeEdit(assigned.id, beeId);
            else trip.state(CourierTrip.State.TRAVELING_TO_SOURCE);
        }
    }

    public void notifyDeparture(WorldServer world, UUID bee) {
        if (!isMember()) return;
        CourierDepartures.get(world).record(dimension, colony, controller, bee);
        WorldServer homeWorld = DimensionManager.getWorld(dimension);
        TileColonyController tile = homeWorld == null ? null : loadedController(homeWorld);
        if (tile != null) tile.couriers().processDepartures(homeWorld);
    }

    public void write(NBTTagCompound entity) {
        NBTTagCompound tag = new NBTTagCompound();
        if (isMember()) {
            tag.setUniqueId("ColonyId", colony);
            tag.setLong("ControllerPos", controller.toLong());
            tag.setInteger("Dimension", dimension);
        }
        trip.write(tag);
        if (!tag.hasNoTags()) entity.setTag("Courier", tag);
    }

    public void read(NBTTagCompound entity) {
        leave();
        NBTTagCompound tag = entity.getCompoundTag("Courier");
        if (tag.hasUniqueId("ColonyId") && tag.hasKey("ControllerPos", NBT.TAG_LONG) && tag.hasKey("Dimension", NBT.TAG_INT)) {
            colony = tag.getUniqueId("ColonyId");
            controller = BlockPos.fromLong(tag.getLong("ControllerPos"));
            dimension = tag.getInteger("Dimension");
        }
        trip.read(tag, isMember());
    }
}
