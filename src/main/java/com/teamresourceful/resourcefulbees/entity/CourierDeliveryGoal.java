package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import net.minecraft.block.Block;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;

import javax.annotation.Nullable;

/** Physically travels to both endpoints; only a nearby bee can move cargo. */
final class CourierDeliveryGoal extends EntityAIBase {
    private static final int RETRY = 20;
    private final EntityResourcefulBee bee;
    private CourierFlightPath flight;
    private int repath, transfer, collisionTicks, avoidTicks;
    @Nullable private Vec3d avoidance;

    CourierDeliveryGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override public boolean shouldExecute() {
        if (!(bee.world instanceof WorldServer) || bee.isAIDisabled() || !bee.hasCourierAbility() || !bee.isEntityAlive()) return false;
        CourierTrip trip = bee.courier().trip();
        WorldServer world = (WorldServer) bee.world;
        if (trip.isRecovery()) return trip.recoveryEndpoint(world) != null;
        return trip.state() != State.WAITING_FOR_ROUTE_UPDATE && bee.courier().assignedRoute(world, bee.getUniqueID()) != null;
    }

    @Override public boolean shouldContinueExecuting() { return shouldExecute(); }

    @Override public void startExecuting() {
        flight = new CourierFlightPath(bee, (WorldServer) bee.world);
        repath = transfer = collisionTicks = avoidTicks = 0;
        avoidance = null;
    }

    @Override public void updateTask() {
        if (!(bee.world instanceof WorldServer)) return;
        WorldServer world = (WorldServer) bee.world;
        CourierTrip trip = bee.courier().trip();
        if (trip.isRecovery()) {
            Endpoint source = trip.recoveryEndpoint(world);
            if (source != null && approach(world, source) && readyToTransfer()) {
                trip.returnRejected(world, CourierPorts.defaultLimit(trip.cargo().resource()));
                if (!trip.hasCargo()) next(trip, trip.routeId() == null ? State.IDLE : State.TRAVELING_TO_SOURCE);
                else trip.state(State.BLOCKED);
            }
            return;
        }
        TileColonyController controller = bee.courier().loadedController(world);
        CourierRoute route = bee.courier().assignedRoute(world, bee.getUniqueID());
        if (controller == null || route == null) { stopMoving(); return; }
        if (controller.isPending(route.id) && !trip.hasCargo()) {
            next(trip, State.WAITING_FOR_ROUTE_UPDATE);
            stopMoving();
            controller.couriers().acknowledgeEdit(route.id, bee.getUniqueID());
            return;
        }
        if (!trip.hasCargo() && world.isBlockLoaded(route.source.pos) && world.isBlockLoaded(route.destination.pos)
                && (!CourierPorts.isEndpointAvailable(world, route.source, route.resource) || !CourierPorts.isEndpointAvailable(world, route.destination, route.resource))) {
            controller.couriers().releaseAssignment(bee, route.id);
            stopMoving();
            return;
        }
        int limit = CourierPorts.defaultLimit(route.resource);
        switch (trip.state()) {
            case TRAVELING_TO_SOURCE:
                if (approach(world, route.source)) next(trip, trip.hasCargo() ? State.TRAVELING_TO_DESTINATION : State.PICKING_UP);
                break;
            case PICKING_UP:
                if (!inRange(route.source)) { next(trip, State.TRAVELING_TO_SOURCE); break; }
                stopMoving();
                if (trip.hasCargo()) { next(trip, State.TRAVELING_TO_DESTINATION); break; }
                if (readyToTransfer()) {
                    CourierTransfer.Status result = trip.pickup(world, route, limit);
                    if (trip.hasCargo()) next(trip, trip.isRecovery() ? State.BLOCKED : State.TRAVELING_TO_DESTINATION);
                    else if (result == CourierTransfer.Status.SOURCE_EMPTY) controller.couriers().releaseAssignment(bee, route.id);
                }
                break;
            case TRAVELING_TO_DESTINATION:
                if (approach(world, route.destination)) next(trip, State.DELIVERING);
                break;
            case DELIVERING:
                if (!inRange(route.destination)) { resumeLeg(trip, State.TRAVELING_TO_DESTINATION); break; }
                stopMoving();
                if (!readyToTransfer()) break;
                int moved = trip.hasCargo() ? trip.deliver(world, route, limit) : 0;
                if (!trip.hasCargo()) resumeLeg(trip, State.RETURNING);
                else if (moved == 0) trip.state(State.BLOCKED);
                break;
            case BLOCKED:
                stopMoving();
                if (!readyToTransfer()) break;
                // Expiry only re-arms delivery. Keep the refreshed cooldown unless a later arrival resets it.
                if (!trip.hasCargo()) resumeLeg(trip, State.RETURNING);
                else if (!inRange(route.destination)) resumeLeg(trip, State.TRAVELING_TO_DESTINATION);
                else trip.state(State.DELIVERING);
                break;
            case RETURNING:
                if (approach(world, route.source)) {
                    if (controller.couriers().shouldReassign(bee.getUniqueID(), route.id)) controller.couriers().releaseAssignment(bee, route.id);
                    else next(trip, State.TRAVELING_TO_SOURCE);
                }
                break;
            default: stopMoving(); break;
        }
    }

    private void resumeLeg(CourierTrip trip, State state) { trip.state(state); repath = 0; }
    private void next(CourierTrip trip, State state) { resumeLeg(trip, state); transfer = 0; }

    private boolean readyToTransfer() {
        if (transfer-- > 0) return false;
        transfer = RETRY;
        return true;
    }

    private boolean inRange(Endpoint endpoint) { return bee.getDistanceSqToCenter(endpoint.pos) <= 4D; }

    private boolean approach(WorldServer world, Endpoint endpoint) {
        if (!world.isBlockLoaded(endpoint.pos)) { stopMoving(); return false; }
        if (inRange(endpoint)) { stopMoving(); avoidance = null; return true; }
        if (steerAroundObstacle()) return false;
        if (--repath > 0 && !bee.getNavigator().noPath()) return false;
        BlockPos target = approachBlock(world, endpoint);
        if (target == null) { stopMoving(); return false; }
        if (flight.moveIfClear(target)) return false;
        for (EnumFacing facing : EnumFacing.values()) {
            BlockPos other = endpoint.pos.offset(facing);
            if (!other.equals(target) && clear(world, other) && flight.moveIfClear(other)) return false;
        }
        if (repath <= 0) {
            repath = RETRY;
            flight.moveTo(target);
        }
        return false;
    }

    private boolean steerAroundObstacle() {
        if (avoidance != null && avoidTicks-- > 0 && avoidance.squareDistanceTo(bee.getPositionVector()) > .09D
                && flight.moveIfClear(avoidance)) return true;
        if (avoidance != null) { avoidance = null; collisionTicks = repath = 0; }
        if (!bee.collidedHorizontally) { collisionTicks = 0; return false; }
        if (++collisionTicks < 8) return false;
        Vec3d origin = bee.getPositionVector();
        // Detach from the obstructing block before asking the legacy navigator to plan again.
        for (EnumFacing side : new EnumFacing[] {EnumFacing.UP, EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST, EnumFacing.DOWN}) {
            Vec3d step = origin.addVector(1.6D * side.getFrontOffsetX(), 1.6D * side.getFrontOffsetY(), 1.6D * side.getFrontOffsetZ());
            if (flight.moveIfClear(step)) {
                avoidance = step;
                avoidTicks = 18;
                return true;
            }
        }
        collisionTicks = 0;
        return false;
    }

    @Nullable private BlockPos approachBlock(WorldServer world, Endpoint endpoint) {
        BlockPos preferred = endpoint.pos.offset(endpoint.side);
        if (clear(world, preferred)) return preferred;
        BlockPos closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (EnumFacing side : EnumFacing.values()) {
            BlockPos at = endpoint.pos.offset(side);
            double next = bee.getDistanceSqToCenter(at);
            if (next < distance && clear(world, at)) { distance = next; closest = at; }
        }
        return closest;
    }

    private static boolean clear(WorldServer world, BlockPos pos) {
        return world.isBlockLoaded(pos) && world.getBlockState(pos).getCollisionBoundingBox(world, pos) == Block.NULL_AABB;
    }

    private void stopMoving() { bee.getNavigator().clearPath(); }
    @Override public void resetTask() { stopMoving(); }
}
