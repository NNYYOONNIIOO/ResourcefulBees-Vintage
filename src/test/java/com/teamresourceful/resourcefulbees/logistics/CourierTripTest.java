package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CourierTripTest {
    private static final Endpoint FROM = new Endpoint(new BlockPos(2, 64, 4), EnumFacing.EAST);
    private static final Endpoint TO = new Endpoint(new BlockPos(8, 64, 4), EnumFacing.WEST);

    @BeforeClass public static void bootstrapMinecraft() { Bootstrap.register(); }

    @Test public void restoredItemCargoNeedsAMatchingWhitelistForReassignment() {
        ItemStack items = new ItemStack(Items.DYE, 7, 4);
        items.setTagCompound(marker());
        CourierTrip trip = restore(Resource.ITEM, new CourierCargo(items, null, 0), false);

        assertOnlyMatchingWhitelist(trip, Resource.ITEM, "minecraft:dye", "minecraft:coal");
        assertTrue(ItemStack.areItemStacksEqual(items, trip.cargo().items()));
    }

    @Test public void restoredFluidCargoNeedsAMatchingWhitelistForReassignment() {
        FluidStack fluid = new FluidStack(FluidRegistry.WATER, 731, marker());
        CourierTrip trip = restore(Resource.FLUID, new CourierCargo(ItemStack.EMPTY, fluid, 0), false);

        assertOnlyMatchingWhitelist(trip, Resource.FLUID, "minecraft:water", "minecraft:lava");
        assertTrue(fluid.isFluidStackIdentical(trip.cargo().fluid()));
    }

    @Test public void emptyTripsAndEnergyKeepTheirExistingEligibility() {
        Filter whitelist = filter(FilterMode.WHITELIST, "minecraft:dye");
        assertTrue(new CourierTrip().cargoFits(savedRoute(Resource.ITEM, Filter.NONE)));
        assertTrue(new CourierTrip().cargoFits(savedRoute(Resource.ITEM, whitelist)));

        CourierTrip energy = restore(Resource.ENERGY, new CourierCargo(ItemStack.EMPTY, null, 355), false);
        assertTrue(energy.cargoFits(savedRoute(Resource.ENERGY, Filter.NONE)));
        assertTrue(energy.cargoFits(savedRoute(Resource.ENERGY, whitelist)));
        assertFalse(energy.cargoFits(savedRoute(Resource.ITEM, whitelist)));
        assertEquals(355, energy.cargo().amount());
    }

    @Test public void rejectedCargoIsNotAssignableEvenWithAMatchingWhitelist() {
        CourierTrip trip = restore(Resource.ITEM, new CourierCargo(new ItemStack(Items.DYE, 7, 4), null, 0), true);
        assertTrue(trip.isRecovery());
        assertEquals(CourierTrip.State.BLOCKED, trip.state());
        assertFalse(trip.cargoFits(savedRoute(Resource.ITEM, filter(FilterMode.WHITELIST, "minecraft:dye"))));
        assertEquals(7, trip.cargo().amount());
    }

    private static void assertOnlyMatchingWhitelist(CourierTrip trip, Resource type, String cargoId, String otherId) {
        assertNull(trip.routeId());
        assertEquals(CourierTrip.State.IDLE, trip.state());
        assertTrue(trip.hasCargo());
        assertEquals("Eligibility for NONE, permissive BLACKLIST, nonmatching WHITELIST, matching WHITELIST",
                Arrays.asList(false, false, false, true), Arrays.asList(
                        trip.cargoFits(savedRoute(type, Filter.NONE)),
                        trip.cargoFits(savedRoute(type, filter(FilterMode.BLACKLIST, otherId))),
                        trip.cargoFits(savedRoute(type, filter(FilterMode.WHITELIST, otherId))),
                        trip.cargoFits(savedRoute(type, filter(FilterMode.WHITELIST, cargoId)))));
    }

    private static CourierTrip restore(Resource type, CourierCargo cargo, boolean recoveryOnly) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("CargoType", type.name());
        tag.setTag("Cargo", cargo.write());
        if (recoveryOnly) {
            tag.setBoolean("RecoveryOnly", true);
            tag.setTag("RecoverySource", FROM.write());
            tag.setInteger("RecoveryDimension", 0);
        }
        CourierTrip trip = new CourierTrip();
        trip.read(tag, true);
        return trip;
    }

    private static CourierRoute savedRoute(Resource type, Filter filter) {
        return CourierRoute.read(new CourierRoute(new UUID(0, 1), type, FROM, TO, true, 0, Execution.COURIER, filter).write());
    }

    private static Filter filter(FilterMode mode, String id) {
        return new Filter(mode, Collections.singletonList(new ResourceLocation(id)));
    }

    private static NBTTagCompound marker() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("variant", "saved cargo");
        return tag;
    }
}
