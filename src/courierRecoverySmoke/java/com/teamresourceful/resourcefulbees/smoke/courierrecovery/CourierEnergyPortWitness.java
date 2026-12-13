package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.PickupResult;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Status;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.courierrecovery.CourierRecoveryScenario.require;

/** Drives only the port contract, not a courier AI, controller, or persistence scenario. */
final class CourierEnergyPortWitness {
    static Map<String, int[]> verify(World world, BlockPos origin) {
        Map<String, int[]> rows = new LinkedHashMap<>();
        CourierRoute partial = route(1, origin);
        CourierRecoveryPort source = place(world, partial.source, CourierRecoveryPort.Role.SOURCE, 900);
        CourierRecoveryPort sink = place(world, partial.destination, CourierRecoveryPort.Role.OLD, 250);
        Endpoint wrong = new Endpoint(partial.destination.pos, EnumFacing.EAST);
        CourierRoute wrongRoute = partial.withEndpoints(partial.source, wrong);
        require(!CourierPorts.hasPendingWork(world, wrongRoute)
                && CourierPorts.pickup(world, wrongRoute, 650).status == Status.DESTINATION_UNAVAILABLE,
                "Wrong face must not dispatch or withdraw energy");
        require(CourierPorts.hasPendingWork(world, partial, 650), "Partial sink should dispatch");
        check(rows, "partial_probe", source, sink, Cargo.EMPTY, 900, 0, 0, 0, 0);

        PickupResult loaded = CourierPorts.pickup(world, partial, 650);
        check(rows, "partial_pickup", source, sink, loaded.cargo, 250, 0, 650, 1, 0);
        require(loaded.status == Status.SUCCESS && !loaded.recoveryOnly, "Expected a complete source batch");
        require(CourierPorts.deposit(world, wrong, loaded.cargo, 650) == loaded.cargo,
                "Wrong face must leave cargo intact");
        check(rows, "partial_wrong_face", source, sink, loaded.cargo, 250, 0, 650, 1, 0);
        Cargo remainder = CourierPorts.deposit(world, partial.destination, loaded.cargo, 650);
        check(rows, "partial_delivery", source, sink, remainder, 250, 250, 400, 1, 1);
        sink.setAllowance(400);
        remainder = CourierPorts.deposit(world, partial.destination, remainder, 650);
        check(rows, "partial_retry", source, sink, remainder, 250, 650, 0, 1, 2);

        CourierRoute full = route(2, origin.north(3));
        source = place(world, full.source, CourierRecoveryPort.Role.SOURCE, 1_400);
        sink = place(world, full.destination, CourierRecoveryPort.Role.OLD, 500);
        require(CourierPorts.hasPendingWork(world, full), "Expected dispatch before the sink fills");
        check(rows, "full_probe", source, sink, Cargo.EMPTY, 1_400, 0, 0, 0, 0);
        IEnergyStorage input = ((TileEntity) sink).getCapability(CapabilityEnergy.ENERGY, full.destination.side);
        require(input != null && input.receiveEnergy(500, false) == 500, "Could not fill sink from outside the shipment");
        require(!CourierPorts.hasPendingWork(world, full) && CourierPorts.isEndpointAvailable(world, full.destination, Resource.ENERGY),
                "Full but present exact face must reject new dispatch");
        check(rows, "full_after_fill", source, sink, Cargo.EMPTY, 1_400, 500, 0, 0, 1);
        loaded = CourierPorts.pickup(world, full, 1_000);
        check(rows, "full_pickup", source, sink, loaded.cargo, 400, 500, 1_000, 1, 1);
        require(loaded.status == Status.SUCCESS && !loaded.recoveryOnly, "Already-dispatched courier must fill at source");
        remainder = CourierPorts.deposit(world, full.destination, loaded.cargo, 1_000);
        check(rows, "full_delivery", source, sink, remainder, 400, 500, 1_000, 1, 1);
        return rows;
    }

    private static CourierRoute route(int id, BlockPos at) {
        return new CourierRoute(new UUID(0, id), Resource.ENERGY, new Endpoint(at, EnumFacing.WEST),
                new Endpoint(at.east(3), EnumFacing.WEST), true, 0, Execution.COURIER, Filter.NONE);
    }

    private static CourierRecoveryPort place(World world, Endpoint endpoint, CourierRecoveryPort.Role role, int units) {
        require(world.isBlockLoaded(endpoint.pos) && world.isAirBlock(endpoint.pos)
                && world.setBlockState(endpoint.pos, CourierRecoveryProbe.fixtureBlock().getDefaultState(), 2),
                "Expected a fresh loaded fixture position: " + endpoint.pos);
        TileEntity tile = world.getTileEntity(endpoint.pos);
        require(tile instanceof CourierRecoveryPort, "Expected the registered sided capability tile");
        CourierRecoveryPort port = (CourierRecoveryPort) tile;
        port.initialize(Resource.ENERGY, role, units);
        return port;
    }

    private static void check(Map<String, int[]> rows, String key, TileEntity source, TileEntity sink, Cargo cargo,
                              int... expected) {
        NBTTagCompound from = source.writeToNBT(new NBTTagCompound());
        NBTTagCompound to = sink.writeToNBT(new NBTTagCompound());
        int[] actual = {from.getInteger("Amount"), to.getInteger("Amount"), cargo.energy(),
                from.getInteger("Extracts"), to.getInteger("Inserts")};
        require(Arrays.equals(expected, actual), key + ": expected " + Arrays.toString(expected) + ", got " + Arrays.toString(actual));
        rows.put(key, actual);
    }
}
