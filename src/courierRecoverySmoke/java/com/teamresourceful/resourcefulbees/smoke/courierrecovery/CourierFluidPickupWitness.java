package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.*;

/** Two first trips in one integrated world; only the stock controller/bee move route cargo. */
final class CourierFluidPickupWitness {
    private static final int CAPACITY = 4096, ROOM = 500, SOURCE_DOSE = 1500, LOAD = 1000;
    private static final int PREFILL = CAPACITY - ROOM;
    final Map<String, Proof> proofs = new LinkedHashMap<>();
    private Trial trial;
    private boolean done;

    CourierFluidPickupWitness(WorldServer world, EntityPlayerMP player) {
        prepareWorld(world, player);
        start(world, false);
    }

    private void start(WorldServer world, boolean fillAfterDispatch) {
        trial = new Trial(world, fillAfterDispatch);
        proofs.put(fillAfterDispatch ? "filled_after_dispatch" : "partial", trial.proof);
    }

    boolean tick(WorldServer world) {
        if (trial.tick(world)) {
            if (trial.fillAfterDispatch) done = true;
            else {
                // The first trip has finished. Remove its fixture source before starting the next lane.
                // This is teardown, not an endpoint-removal test, and no old cargo remains.
                require(((World) world).setBlockToAir(trial.route.source.pos), "Could not retire completed source fixture");
                start(world, true);
            }
        }
        return done;
    }

    boolean complete() { return done; }
    String progress() { return proofs.keySet() + " " + trial.proof.rows.keySet(); }

    private static final class Trial {
        final boolean fillAfterDispatch;
        final UUID worker;
        final CourierRoute route;
        final TileColonyController controller;
        final CourierRecoveryPort source, sink;
        final IFluidHandler input;
        final Proof proof;
        int externalFill, consumed;

        Trial(WorldServer world, boolean fillAfterDispatch) {
            this.fillAfterDispatch = fillAfterDispatch;
            BlockPos home = fillAfterDispatch ? HOME.north(16) : HOME;
            worker = fillAfterDispatch ? new UUID(0L, 0x66L) : WORKER;
            UUID routeId = fillAfterDispatch ? new UUID(0L, 0x67L) : ROUTE;
            route = new CourierRoute(routeId, Resource.FLUID, new Endpoint(home.east(4).south(4), EnumFacing.WEST),
                    new Endpoint(home.east(14).south(4), EnumFacing.WEST), true, 0, Execution.COURIER, Filter.NONE);
            World access = world;
            require(access.isAirBlock(home) && access.setBlockState(home, ColonyContent.CONTROLLER.getDefaultState()),
                    "Could not place a fresh stock controller");
            TileEntity tile = access.getTileEntity(home);
            require(tile instanceof TileColonyController, "Registered controller tile is missing");
            controller = (TileColonyController) tile;
            source = place(access, route.source, CourierRecoveryPort.Role.SOURCE, SOURCE_DOSE);
            sink = place(access, route.destination, CourierRecoveryPort.Role.OLD, CAPACITY);
            input = ((TileEntity) sink).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, route.destination.side);
            require(input != null, "Missing exact WEST receiver fluid capability");
            for (Endpoint at : new Endpoint[]{route.source, route.destination}) {
                require(CourierPorts.isEndpointAvailable(world, at, Resource.FLUID), "Missing WEST endpoint " + at.pos);
                for (EnumFacing side : EnumFacing.values()) {
                    require(side == at.side || !CourierPorts.isEndpointAvailable(world, new Endpoint(at.pos, side), Resource.FLUID),
                            "Fixture exposed an unexpected fluid face: " + side);
                }
            }
            fillFromOutside(PREFILL);
            require(CourierPorts.hasPendingWork(world, route) && controller.addRoute(route), "Initial 500 mB headroom did not allow dispatch");
            spawnWorker(world, controller, home, worker);
            proof = new Proof(worker, route, controller.colonyId());
            Row ready = observe(world);
            expect(ready, false, PREFILL, 0, 1, 0);
            require(!ready.assigned && ready.state == State.IDLE && ready.sourceDistanceSq > 4D, "Worker did not start idle, outside pickup range");
            proof.rows.put("ready", ready);
        }

        boolean tick(WorldServer world) {
            Row seen = observe(world);
            Map<String, Row> rows = proof.rows;
            if (!rows.containsKey("assigned")) {
                expect(seen, false, PREFILL, 0, 1, 0);
                if (!seen.assigned) return false;
                require(seen.state == State.TRAVELING_TO_SOURCE && seen.sourceDistanceSq > 4D,
                        "Dispatch was not observed before entering pickup range");
                rows.put("assigned", seen);
                if (fillAfterDispatch) {
                    fillFromOutside(ROOM);
                    require(CourierPorts.isEndpointAvailable(world, route.destination, Resource.FLUID)
                            && !CourierPorts.hasPendingWork(world, route), "Just-filled but still present WEST port allowed another dispatch");
                    Row filled = observe(world);
                    expect(filled, false, CAPACITY, 0, 2, 0);
                    rows.put("after_fill", filled);
                }
                return false;
            }
            require(seen.assigned, "Live courier lost this route during the first trip");
            int initialSink = fillAfterDispatch ? CAPACITY : PREFILL;
            int initialInserts = fillAfterDispatch ? 2 : 1;
            if (!rows.containsKey("pickup")) {
                if (seen.counts[3] == 0) {
                    expect(seen, false, initialSink, 0, initialInserts, 0);
                    return false;
                }
                expect(seen, true, initialSink, LOAD, initialInserts, 0);
                require(seen.state == State.TRAVELING_TO_DESTINATION && seen.sourceDistanceSq <= 4D, "A real first pickup must be at its source");
                rows.put("pickup", seen);
                return false;
            }
            if (!fillAfterDispatch && !rows.containsKey("first_delivery")) {
                if (seen.counts[4] == initialInserts) {
                    expect(seen, true, PREFILL, LOAD, initialInserts, 0);
                    return false;
                }
                expect(seen, true, CAPACITY, LOAD - ROOM, 2, 0);
                require(seen.state == State.DELIVERING && seen.sinkDistanceSq <= 4D, "First delivery did not occur at the receiver");
                rows.put("first_delivery", seen);
                return false;
            }
            int remainder = fillAfterDispatch ? LOAD : LOAD - ROOM;
            if (!rows.containsKey("room_reopened")) {
                int rejected = seen.counts[5];
                expect(seen, true, CAPACITY, remainder, 2, rejected);
                if (rejected == 0) return false;
                require(seen.state == State.BLOCKED && seen.sinkDistanceSq <= 4D, "Full receiver did not leave this bee loaded and blocked in range");
                Row first = rows.get("first_reject");
                if (first == null) {
                    require(rejected == 1, "Missed first actual rejected fill");
                    rows.put("first_reject", seen);
                } else if (rejected > 1 && seen.tick - first.tick >= HOLD_TICKS) {
                    rows.put("full_retry", seen);
                    sink.consumeFullFluid(remainder);
                    consumed = remainder;
                    Row room = observe(world);
                    expect(room, true, CAPACITY - remainder, remainder, 2, rejected);
                    rows.put("room_reopened", room);
                }
                return false;
            }
            int rejected = rows.get("full_retry").counts[5];
            if (seen.counts[2] > 0) {
                expect(seen, true, CAPACITY - remainder, remainder, 2, rejected);
                return false;
            }
            expect(seen, true, CAPACITY, 0, 3, rejected);
            require(seen.state == State.RETURNING && seen.sinkDistanceSq <= 4D, "The live bee did not deliver its entire remainder in range");
            rows.put("delivered", seen);
            return true;
        }

        private void fillFromOutside(int amount) {
            require(input.fill(CourierRecoveryPort.fluid(amount), true) == amount, "Could not fill receiver with exact tagged water");
            externalFill += amount;
        }

        private Row observe(WorldServer world) {
            Entity physical = world.getEntityFromUuid(worker);
            require(physical instanceof EntityResourcefulBee && physical.isEntityAlive() && SPECIES.equals(EntityList.getKey(physical))
                    && !((EntityLiving) physical).isAIDisabled(), "Expected the same live registered courier");
            EntityResourcefulBee bee = (EntityResourcefulBee) physical;
            require(controller.colonyId().toString().equals(proof.colony) && bee.courier().belongsTo(controller)
                    && controller.couriers().contains(worker) && controller.couriers().memberCount() == 1
                    && controller.couriers().storedCount() == 0 && !controller.couriers().isManual(worker)
                    && route.equals(controller.routes().get(route.id)) && !controller.isPending(route.id), "Courier or its live route changed");
            CourierTrip trip = bee.courier().trip();
            boolean assigned = trip.routeId() != null;
            require(assigned ? route.equals(bee.courier().assignedRoute(world, worker)) : controller.couriers().assignment(worker) == null,
                    "Controller and worker disagree on assignment");
            Cargo cargo = trip.cargo();
            require(!trip.isRecovery() && (cargo.isEmpty() || cargo.resource() == Resource.FLUID
                    && CourierRecoveryPort.fluid(cargo.amount()).isFluidStackIdentical(cargo.fluid())), "Courier cargo lost tagged fluid identity");
            NBTTagCompound from = ((TileEntity) source).writeToNBT(new NBTTagCompound());
            NBTTagCompound to = ((TileEntity) sink).writeToNBT(new NBTTagCompound());
            int amount = to.getInteger("Amount"), stock = from.getInteger("Amount");
            IFluidTankProperties[] tanks = input.getTankProperties();
            FluidStack actual = tanks.length == 1 ? tanks[0].getContents() : null;
            require(actual != null && CourierRecoveryPort.fluid(amount).isFluidStackIdentical(actual)
                    && tanks[0].getCapacity() == CAPACITY && to.getInteger("Allowance") == CAPACITY - amount,
                    "Receiver is not a physically capacity-bounded, exact-variant tank");
            require(stock + amount + cargo.amount() + consumed == SOURCE_DOSE + externalFill && to.getInteger("Extracts") == 0
                    && from.getInteger("Inserts") == 0, "In-flight water was not conserved");
            return new Row(((World) world).getTotalWorldTime(), trip.state(), assigned,
                    physical.getDistanceSqToCenter(route.source.pos), physical.getDistanceSqToCenter(route.destination.pos),
                    stock, amount, cargo.amount(), from.getInteger("Extracts"), to.getInteger("Inserts"), sink.rejectedFullFluidCommits());
        }

        private void expect(Row row, boolean extracted, int receiver, int cargo, int inserts, int fullRejects) {
            int[] expected = {SOURCE_DOSE - (extracted ? LOAD : 0), receiver, cargo, extracted ? 1 : 0, inserts, fullRejects};
            require(Arrays.equals(expected, row.counts), (fillAfterDispatch ? "filled-after-dispatch" : "partial")
                    + " " + proof.rows.keySet() + ": expected " + Arrays.toString(expected) + ", got " + Arrays.toString(row.counts));
        }
    }

    private static CourierRecoveryPort place(World world, Endpoint endpoint, CourierRecoveryPort.Role role, int units) {
        require(world.isBlockLoaded(endpoint.pos) && world.isAirBlock(endpoint.pos)
                && world.setBlockState(endpoint.pos, CourierRecoveryProbe.fixtureBlock().getDefaultState()), "Expected a fresh fixture at " + endpoint.pos);
        TileEntity tile = world.getTileEntity(endpoint.pos);
        require(tile instanceof CourierRecoveryPort, "Registered fluid fixture tile is missing");
        CourierRecoveryPort port = (CourierRecoveryPort) tile;
        port.initialize(Resource.FLUID, role, units);
        return port;
    }

    static final class Proof {
        final String worker, route, colony, face;
        final Map<String, Row> rows = new LinkedHashMap<>();
        Proof(UUID worker, CourierRoute route, UUID colony) {
            this.worker = worker.toString();
            this.route = route.id.toString();
            this.colony = colony.toString();
            face = route.destination.side.name();
        }
    }

    private static final class Row {
        final long tick;
        final State state;
        final boolean assigned;
        final double sourceDistanceSq, sinkDistanceSq;
        final int[] counts; // source, receiver, cargo (mB); source drains, receiver fills, full rejects (commits only)
        Row(long tick, State state, boolean assigned, double sourceDistanceSq, double sinkDistanceSq, int... counts) {
            this.tick = tick;
            this.state = state;
            this.assigned = assigned;
            this.sourceDistanceSq = sourceDistanceSq;
            this.sinkDistanceSq = sinkDistanceSq;
            this.counts = counts;
        }
    }
}
