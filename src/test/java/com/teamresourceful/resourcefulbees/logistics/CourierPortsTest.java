package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.PickupResult;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Status;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class CourierPortsTest {
    private static final Endpoint FROM = new Endpoint(new BlockPos(6, 64, 6), EnumFacing.EAST);
    private static final Endpoint TO = new Endpoint(new BlockPos(10, 64, 9), EnumFacing.WEST);

    @BeforeClass public static void bootstrapForge() {
        Bootstrap.register();
        // Use Forge's real capability registration/injection, without launching FML or a game.
        ASMDataTable data = new ASMDataTable();
        capField(data, CapabilityItemHandler.class, "ITEM_HANDLER_CAPABILITY", IItemHandler.class);
        capField(data, CapabilityFluidHandler.class, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
        capField(data, CapabilityEnergy.class, "ENERGY", IEnergyStorage.class);
        CapabilityManager.INSTANCE.injectCapabilities(data);
        CapabilityItemHandler.register();
        CapabilityFluidHandler.register();
        CapabilityEnergy.register();
        assertNotNull(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY);
        assertNotNull(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY);
        assertNotNull(CapabilityEnergy.ENERGY);
    }

    @Test public void itemPickupUsesFirstExactSidedSourceStackAndDepositReturnsOnlyTheActualRemainder() {
        TestWorld world = new TestWorld();
        ItemStackHandler source = new ItemStackHandler(4), destination = new ItemStackHandler(1);
        source.setStackInSlot(0, new ItemStack(Items.EMERALD, 10));
        source.setStackInSlot(1, dye(24, 3, "keep"));
        source.setStackInSlot(2, dye(24, 4, "wrong tag"));
        source.setStackInSlot(3, dye(24, 4, "keep"));
        destination.setStackInSlot(0, dye(60, 4, "unmatched"));
        world.port(FROM, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, destination);
        Filter whitelist = filter(FilterMode.WHITELIST, "minecraft:dye");
        CourierRoute route = route(Resource.ITEM, FROM, TO, whitelist);
        assertEquals(16, CourierPorts.defaultLimit(Resource.ITEM));
        assertTrue(CourierPorts.isEndpointAvailable(world, FROM, Resource.ITEM));
        assertFalse(CourierPorts.isEndpointAvailable(world, face(FROM, EnumFacing.DOWN), Resource.ITEM));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route.withEndpoints(face(FROM, EnumFacing.DOWN), TO), 16).status);
        assertEquals(Status.DESTINATION_UNAVAILABLE, CourierPorts.pickup(world, route.withEndpoints(FROM, face(TO, EnumFacing.UP)), 16).status);

        assertFalse(CourierPorts.hasPendingWork(world, route));
        destination.setStackInSlot(0, dye(60, 4, "keep"));
        assertFalse(CourierPorts.hasPendingWork(world, route.withSettings(Resource.ITEM, true, 0, Execution.COURIER,
                filter(FilterMode.BLACKLIST, "minecraft:dye"))));
        assertTrue(CourierPorts.hasPendingWork(world, route)); // Only slot 3 fits the receiver.
        assertEquals(24, source.getStackInSlot(3).getCount());
        assertEquals(60, destination.getStackInSlot(0).getCount());
        PickupResult pickup = CourierPorts.pickup(world, route, 16);
        assertEquals(Status.SUCCESS, pickup.status);
        assertFalse(pickup.recoveryOnly);
        assertEquals(Resource.ITEM, pickup.cargo.resource());
        assertEquals(16, pickup.cargo.amount());
        assertEquals(10, source.getStackInSlot(0).getCount());
        assertEquals(8, source.getStackInSlot(1).getCount());
        assertEquals(24, source.getStackInSlot(2).getCount());
        assertEquals(24, source.getStackInSlot(3).getCount());
        assertEquals(60, destination.getStackInSlot(0).getCount());
        Cargo carried = Cargo.read(pickup.cargo.write(), Resource.ITEM);
        ItemStack detached = carried.items();
        detached.setCount(99);
        detached.getTagCompound().setString("variant", "mutated copy");
        assertTrue(ItemStack.areItemStacksEqual(dye(16, 3, "keep"), carried.items()));
        assertSame(carried, CourierPorts.deposit(world, face(TO, EnumFacing.UP), carried, 16));
        assertSame(carried, CourierPorts.deposit(world, TO, carried, 16)); // Different metadata.
        destination.setStackInSlot(0, dye(60, 3, "wrong tag"));
        assertSame(carried, CourierPorts.deposit(world, TO, carried, 16));
        destination.setStackInSlot(0, dye(63, 3, "keep"));
        carried = CourierPorts.deposit(world, TO, carried, 16);
        assertEquals(64, destination.getStackInSlot(0).getCount());
        assertEquals(15, carried.amount());
        destination.setStackInSlot(0, ItemStack.EMPTY);
        carried = CourierPorts.deposit(world, TO, carried, 2);
        assertEquals(13, carried.amount());
        assertEquals(2, destination.getStackInSlot(0).getCount());
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, carried, 16));
        assertTrue(ItemStack.areItemStacksEqual(dye(15, 3, "keep"), destination.getStackInSlot(0)));
        assertEquals(8, source.getStackInSlot(1).getCount());
    }

    @Test public void itemDispatchProbeRetestsTheExactReducedRequestWithoutWithdrawing() {
        TestWorld world = new TestWorld();
        ItemStackHandler source = new ItemStackHandler(1) {
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                assertTrue("Dispatch must never commit at the source", simulate);
                return super.extractItem(slot, amount, simulate);
            }
        };
        // This receiver simulates a partial acceptance but does not accept the reduced request yet.
        AtomicInteger min = new AtomicInteger(16);
        ItemStackHandler destination = new ItemStackHandler(1) {
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                assertTrue("Dispatch must never commit at the destination", simulate);
                if (stack.getCount() < min.get()) return stack;
                return ItemHandlerHelper.copyStackWithSize(stack, Math.max(0, stack.getCount() - 4));
            }
        };
        source.setStackInSlot(0, dye(24, 4, "variant"));
        world.port(FROM, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.ITEM, FROM, TO, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        min.set(4);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(24, source.getStackInSlot(0).getCount());
        assertTrue(destination.getStackInSlot(0).isEmpty());
    }

    @Test public void dispatchedItemCourierPicksUpAfterDestinationFills() {
        TestWorld world = new TestWorld();
        AtomicInteger committedRequest = new AtomicInteger();
        ItemStackHandler source = new ItemStackHandler(1) {
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                if (!simulate) assertTrue(committedRequest.compareAndSet(0, amount));
                return super.extractItem(slot, amount, simulate);
            }
        };
        ItemStackHandler destination = new ItemStackHandler(1);
        source.setStackInSlot(0, dye(24, 4, "cargo"));
        destination.setStackInSlot(0, dye(60, 4, "cargo"));
        world.port(FROM, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.ITEM, FROM, TO, Filter.NONE);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(60, destination.getStackInSlot(0).getCount());
        destination.setStackInSlot(0, dye(64, 4, "cargo"));
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(0, committedRequest.get());
        assertEquals(24, source.getStackInSlot(0).getCount());

        PickupResult pickup = CourierPorts.pickup(world, route, 16);
        assertEquals(Status.SUCCESS, pickup.status);
        assertEquals(16, committedRequest.get());
        assertEquals(8, source.getStackInSlot(0).getCount());
        assertEquals(64, destination.getStackInSlot(0).getCount());
        assertTrue(ItemStack.areItemStacksEqual(dye(16, 4, "cargo"), pickup.cargo.items()));
        assertSame(pickup.cargo, CourierPorts.deposit(world, TO, pickup.cargo, 16));

        destination.setStackInSlot(0, ItemStack.EMPTY);
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, pickup.cargo, 16));
        assertTrue(ItemStack.areItemStacksEqual(dye(16, 4, "cargo"), destination.getStackInSlot(0)));
    }

    @Test public void itemPickupCommitsThePreviewedSourceRequestAndKeepsOverdrawForRecovery() {
        TestWorld world = new TestWorld();
        AtomicInteger committedRequest = new AtomicInteger();
        ItemStackHandler source = new ItemStackHandler(1) {
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                if (!simulate) assertTrue(committedRequest.compareAndSet(0, amount));
                return super.extractItem(slot, Math.min(amount, simulate ? 7 : 9), simulate);
            }
        };
        source.setStackInSlot(0, dye(24, 4, "cargo"));
        world.port(FROM, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, new ItemStackHandler(1));
        PickupResult pickup = CourierPorts.pickup(world, route(Resource.ITEM, FROM, TO, Filter.NONE), 16);
        assertTrue(pickup.recoveryOnly);
        assertEquals(Status.SOURCE_UNAVAILABLE, pickup.status);
        assertEquals(16, committedRequest.get());
        assertTrue(ItemStack.areItemStacksEqual(dye(9, 4, "cargo"), pickup.cargo.items()));
        assertEquals(15, source.getStackInSlot(0).getCount());
    }

    @Test public void fluidPickupFiltersByIdButKeepsTheSingleTaggedVariant() {
        TestWorld world = new TestWorld();
        FluidTank lava = new FluidTank(new FluidStack(FluidRegistry.LAVA, 1_500), 2_000);
        FluidTank source = new FluidTank(water(1_500, "keep"), 2_000);
        FluidTank otherWater = new FluidTank(water(1_500, "other"), 2_000);
        FluidTank destination = new FluidTank(water(100, "keep"), 600);
        world.port(FROM, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, new TankArray(lava, source, otherWater));
        world.port(TO, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.FLUID, FROM, TO, filter(FilterMode.WHITELIST, "minecraft:water"));
        assertEquals(1_000, CourierPorts.defaultLimit(Resource.FLUID));
        assertFalse(CourierPorts.hasPendingWork(world, route.withEndpoints(face(FROM, EnumFacing.NORTH), TO)));
        assertFalse(CourierPorts.hasPendingWork(world, route.withSettings(Resource.FLUID, true, 0, Execution.COURIER,
                filter(FilterMode.BLACKLIST, "minecraft:water"))));
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(1_500, source.getFluidAmount());
        assertEquals(100, destination.getFluidAmount());

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Take a full source batch despite just 500 mB of receiver headroom", 1_000, pickup.cargo.amount());
        assertEquals(Status.SUCCESS, pickup.status);
        assertFalse(pickup.recoveryOnly);
        assertEquals(500, source.getFluidAmount());
        assertEquals(1_500, otherWater.getFluidAmount());
        assertEquals(1_500, lava.getFluidAmount());
        assertEquals(100, destination.getFluidAmount());
        Cargo carried = Cargo.read(pickup.cargo.write(), Resource.FLUID);
        assertTrue(water(1_000, "keep").isFluidStackIdentical(carried.fluid()));
        carried.fluid().tag.setString("variant", "mutated copy");
        carried.write().getCompoundTag("Fluid").getCompoundTag("Tag").setString("variant", "mutated save tag");
        assertSame(carried, CourierPorts.deposit(world, face(TO, EnumFacing.UP), carried, 1_000));

        Cargo remainder = CourierPorts.deposit(world, TO, carried, 1_000);
        assertTrue(water(500, "keep").isFluidStackIdentical(remainder.fluid()));
        assertTrue(water(600, "keep").isFluidStackIdentical(destination.getFluid()));
        assertEquals(1_600, source.getFluidAmount() + remainder.amount() + destination.getFluidAmount());
        FluidStack used = destination.drain(600, true);
        assertTrue(water(600, "keep").isFluidStackIdentical(used));
        assertEquals(150, destination.fill(water(150, "other"), true));
        assertSame(remainder, CourierPorts.deposit(world, TO, remainder, 1_000));
        assertTrue(water(150, "other").isFluidStackIdentical(destination.drain(150, true)));
        remainder = CourierPorts.deposit(world, TO, remainder, 300);
        assertTrue(water(200, "keep").isFluidStackIdentical(remainder.fluid()));
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, remainder, 1_000));
        assertTrue(water(500, "keep").isFluidStackIdentical(destination.getFluid()));
        assertEquals(500, source.getFluidAmount());
        assertEquals(1_600, source.getFluidAmount() + used.amount + destination.getFluidAmount());
    }

    @Test public void fluidPickupAfterDestinationFillsKeepsCargoAndRejectsMissingFace() {
        TestWorld world = new TestWorld();
        FluidTank source = new FluidTank(water(820, "keep"), 1_200);
        FluidTank destination = new FluidTank(500);
        world.port(FROM, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.FLUID, FROM, TO, Filter.NONE);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(500, destination.fill(water(500, "keep"), true));
        assertFalse("A full receiver must not allow a new dispatch", CourierPorts.hasPendingWork(world, route));
        assertTrue(CourierPorts.isEndpointAvailable(world, TO, Resource.FLUID));
        Endpoint wrongFace = face(TO, EnumFacing.UP);
        assertFalse(CourierPorts.isEndpointAvailable(world, wrongFace, Resource.FLUID));
        assertEquals(Status.DESTINATION_UNAVAILABLE, CourierPorts.pickup(world, route.withEndpoints(FROM, wrongFace), 1_000).status);
        assertEquals(820, source.getFluidAmount());

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Already dispatched: a full port is not a missing port", 820, pickup.cargo.amount());
        assertEquals(Status.PARTIAL, pickup.status);
        assertFalse(pickup.recoveryOnly);
        assertTrue(water(820, "keep").isFluidStackIdentical(pickup.cargo.fluid()));
        assertSame(pickup.cargo, CourierPorts.deposit(world, TO, pickup.cargo, 1_000));
        assertTrue(water(500, "keep").isFluidStackIdentical(destination.getFluid()));
        assertEquals(0, source.getFluidAmount());
    }

    @Test public void fluidPickupUsesFirstDrainableSourceVariantNotDispatchPreviewVariant() {
        TestWorld world = new TestWorld();
        FluidTank locked = new FluidTank(water(300, "locked"), 600);
        locked.setCanDrain(false);
        FluidTank first = new FluidTank(water(240, "first"), 600);
        FluidTank later = new FluidTank(water(550, "later"), 600);
        FluidTank destination = new FluidTank(water(100, "later"), 600);
        world.port(FROM, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, new TankArray(locked, first, later));
        world.port(TO, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.FLUID, FROM, TO, filter(FilterMode.WHITELIST, "minecraft:water"));
        assertTrue("Only the later tagged variant fits the receiver", CourierPorts.hasPendingWork(world, route));

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Dispatch does not reserve the later variant", 240, pickup.cargo.amount());
        assertEquals(Status.PARTIAL, pickup.status);
        assertFalse(pickup.recoveryOnly);
        assertTrue(water(240, "first").isFluidStackIdentical(pickup.cargo.fluid()));
        assertEquals(0, first.getFluidAmount());
        assertEquals(300, locked.getFluidAmount());
        assertEquals(550, later.getFluidAmount());
        assertSame(pickup.cargo, CourierPorts.deposit(world, TO, pickup.cargo, 1_000));
        assertTrue(water(100, "later").isFluidStackIdentical(destination.getFluid()));

        later.setCanDrain(false);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        PickupResult waiting = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Do not release an assignment just because its source is temporarily locked",
                Status.DESTINATION_FULL, waiting.status);
        assertSame(Cargo.EMPTY, waiting.cargo);
        assertEquals(300, locked.getFluidAmount());
        assertEquals(550, later.getFluidAmount());
    }

    @Test public void fluidPickupCommitsThePreviewedRequestAndKeepsAnInvalidOverdrawForRecovery() {
        TestWorld world = new TestWorld();
        AtomicInteger committedRequest = new AtomicInteger();
        FluidTank source = new FluidTank(water(1_500, "keep"), 2_000) {
            @Override public FluidStack drain(FluidStack request, boolean commit) {
                if (!commit) return super.drain(new FluidStack(request, Math.min(request.amount, 400)), false);
                assertEquals("One real drain, even on a bad response", 0, committedRequest.getAndSet(request.amount));
                return super.drain(new FluidStack(request, 600), true);
            }
        };
        FluidTank destination = new FluidTank(2_000);
        world.port(FROM, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, destination);
        CourierRoute route = route(Resource.FLUID, FROM, TO, Filter.NONE);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Commit the original simulated request, not its rate-limited return", 1_000, committedRequest.get());
        assertTrue(pickup.recoveryOnly);
        assertEquals(Status.SOURCE_UNAVAILABLE, pickup.status);
        assertTrue(water(600, "keep").isFluidStackIdentical(pickup.cargo.fluid()));
        assertEquals(900, source.getFluidAmount());
        assertEquals(0, destination.getFluidAmount());
    }

    @Test public void energyPickupRespectsSourceRateAndDepositUsesTheCommitAmount() {
        TestWorld world = new TestWorld();
        EnergyStorage source = new EnergyStorage(4_000, 0, 650, 3_500);
        EnergyStorage destination = new EnergyStorage(4_000, 900, 0) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                return super.receiveEnergy(simulate ? amount : Math.min(amount, 250), simulate);
            }
        };
        world.port(FROM, CapabilityEnergy.ENERGY, source);
        world.port(TO, CapabilityEnergy.ENERGY, destination);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, filter(FilterMode.WHITELIST, "minecraft:dye"));
        assertEquals(1_000, CourierPorts.defaultLimit(Resource.ENERGY));
        assertTrue(CourierPorts.hasPendingWork(world, route)); // RF has no variant filter.
        assertEquals(3_500, source.getEnergyStored());
        assertEquals(0, destination.getEnergyStored());
        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals(Status.PARTIAL, pickup.status);
        assertEquals(650, pickup.cargo.energy());
        assertEquals(2_850, source.getEnergyStored());
        assertEquals(0, destination.getEnergyStored());
        Cargo carried = Cargo.read(pickup.cargo.write(), Resource.ENERGY);
        carried = CourierPorts.deposit(world, TO, carried, 1_000);
        assertEquals(250, destination.getEnergyStored());
        assertEquals(400, carried.energy());
        carried = CourierPorts.deposit(world, TO, carried, 150);
        assertEquals(250, carried.energy());
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, carried, 1_000));
        assertEquals(650, destination.getEnergyStored());
        assertEquals(2_850, source.getEnergyStored());
    }

    @Test public void energyCourierPicksUpSourceBatchAndKeepsPartialDeliveryRemainder() {
        TestWorld world = new TestWorld();
        EnergyStorage source = new EnergyStorage(4_000, 0, 650, 3_500);
        AtomicInteger receiveCalls = new AtomicInteger();
        EnergyStorage destination = new EnergyStorage(500, 500, 500, 250) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                receiveCalls.incrementAndGet();
                return super.receiveEnergy(amount, simulate);
            }
        };
        world.port(FROM, CapabilityEnergy.ENERGY, source);
        world.port(TO, CapabilityEnergy.ENERGY, destination);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, Filter.NONE);
        Endpoint opposite = face(TO, TO.side.getOpposite());
        CourierRoute wrongFace = route.withEndpoints(FROM, opposite);
        assertFalse(CourierPorts.hasPendingWork(world, wrongFace));
        assertEquals(Status.DESTINATION_UNAVAILABLE, CourierPorts.pickup(world, wrongFace, 1_000).status);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(3_500, source.getEnergyStored());
        assertEquals(250, destination.getEnergyStored());
        int dispatchCalls = receiveCalls.get();
        assertTrue("Dispatch must simulate the receiving face", dispatchCalls > 0);

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals(Status.PARTIAL, pickup.status);
        assertFalse(pickup.recoveryOnly);
        assertEquals("Destination's 250 FE headroom is not the source pickup limit", 650, pickup.cargo.energy());
        assertEquals("Pickup must not simulate or commit to the receiving face", dispatchCalls, receiveCalls.get());
        assertEquals(2_850, source.getEnergyStored());
        assertEquals(250, destination.getEnergyStored());
        assertSame(pickup.cargo, CourierPorts.deposit(world, opposite, pickup.cargo, 1_000));

        Cargo remainder = CourierPorts.deposit(world, TO, pickup.cargo, 1_000);
        assertEquals(500, destination.getEnergyStored());
        assertEquals(400, remainder.energy());
        assertEquals(500, destination.extractEnergy(500, false));
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, remainder, 1_000));
        assertEquals(400, destination.getEnergyStored());
        assertEquals(2_850, source.getEnergyStored());
    }

    @Test public void dispatchedEnergyCourierCanPickUpAfterDestinationFills() {
        TestWorld world = new TestWorld();
        EnergyStorage source = new EnergyStorage(4_000, 0, 2_000, 3_500);
        EnergyStorage destination = new EnergyStorage(500, 500, 500);
        world.port(FROM, CapabilityEnergy.ENERGY, source);
        world.port(TO, CapabilityEnergy.ENERGY, destination);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, Filter.NONE);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(500, destination.receiveEnergy(500, false));
        assertFalse("No new dispatch while destination is full", CourierPorts.hasPendingWork(world, route));
        assertEquals(3_500, source.getEnergyStored());
        assertTrue(CourierPorts.isEndpointAvailable(world, TO, Resource.ENERGY));

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertEquals("Already dispatched: a full port is not a missing port", Status.SUCCESS, pickup.status);
        assertEquals(1_000, pickup.cargo.energy());
        assertEquals(2_500, source.getEnergyStored());
        assertSame(pickup.cargo, CourierPorts.deposit(world, TO, pickup.cargo, 1_000));
        assertEquals(500, destination.getEnergyStored());
        assertEquals(2_500, source.getEnergyStored());
    }

    @Test public void energyDispatchCanCarryASourcePacketLargerThanReceiverHeadroom() {
        TestWorld world = new TestWorld();
        EnergyStorage source = new EnergyStorage(4_000, 0, 650, 3_500) {
            @Override public int extractEnergy(int amount, boolean simulate) {
                return amount >= 650 ? super.extractEnergy(amount, simulate) : 0;
            }
        };
        EnergyStorage destination = new EnergyStorage(500, 500, 500, 250);
        world.port(FROM, CapabilityEnergy.ENERGY, source);
        world.port(TO, CapabilityEnergy.ENERGY, destination);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, Filter.NONE);

        assertTrue("The receiver need not take the whole packet on the first delivery",
                CourierPorts.hasPendingWork(world, route));
        assertEquals(3_500, source.getEnergyStored());
        assertEquals(250, destination.getEnergyStored());

        PickupResult pickup = CourierPorts.pickup(world, route, 1_000);
        assertFalse(pickup.recoveryOnly);
        assertEquals(650, pickup.cargo.energy());
        assertEquals(2_850, source.getEnergyStored());
        Cargo remainder = CourierPorts.deposit(world, TO, pickup.cargo, 1_000);
        assertEquals(500, destination.getEnergyStored());
        assertEquals(400, remainder.energy());
        assertEquals(500, destination.extractEnergy(500, false));
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, remainder, 1_000));
        assertEquals(400, destination.getEnergyStored());
        assertEquals(2_850, source.getEnergyStored());
    }

    @Test public void amountDependentEnergyDispatchProbeSimulatesOnlyOneOffer() {
        TestWorld world = new TestWorld();
        AtomicInteger extractions = new AtomicInteger();
        EnergyStorage source = new EnergyStorage(5_000, 0, 5_000, 4_000) {
            @Override public int extractEnergy(int amount, boolean simulate) {
                assertTrue(simulate);
                extractions.incrementAndGet();
                return super.extractEnergy(amount, true);
            }
        };
        AtomicInteger previews = new AtomicInteger();
        EnergyStorage destination = new EnergyStorage(5_000) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                assertTrue(simulate);
                previews.incrementAndGet();
                return amount - 1;
            }
        };
        world.port(FROM, CapabilityEnergy.ENERGY, source);
        world.port(TO, CapabilityEnergy.ENERGY, destination);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, Filter.NONE);
        assertTrue(CourierPorts.hasPendingWork(world, route, Integer.MAX_VALUE));
        assertEquals(1, extractions.get());
        assertEquals(1, previews.get());
        assertEquals(4_000, source.getEnergyStored());
        assertEquals(0, destination.getEnergyStored());
    }

    @Test public void nonCourierSamePositionAndIdenticalHandlerRoutesCannotWithdraw() {
        TestWorld world = new TestWorld();
        EnergyStorage shared = new EnergyStorage(5_000, 5_000, 5_000, 4_000);
        world.port(FROM, CapabilityEnergy.ENERGY, shared);
        world.port(TO, CapabilityEnergy.ENERGY, shared);
        CourierRoute route = route(Resource.ENERGY, FROM, TO, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route, 1_000).status);
        CourierRoute samePosition = route.withEndpoints(FROM, face(FROM, EnumFacing.WEST));
        assertFalse(CourierPorts.hasPendingWork(world, samePosition));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, samePosition, 1_000).status);
        CourierRoute disabled = route.withSettings(Resource.ENERGY, false, 0, Execution.COURIER, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, disabled));
        assertEquals(Status.DISABLED, CourierPorts.pickup(world, disabled, 1_000).status);
        CourierRoute instant = route.withSettings(Resource.ENERGY, true, 0, Execution.INSTANT, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, instant));
        assertEquals(Status.UNSUPPORTED_RESOURCE, CourierPorts.pickup(world, instant, 1_000).status);
        assertEquals(Status.INVALID_LIMIT, CourierPorts.pickup(world, route, 0).status);
        assertEquals(4_000, shared.getEnergyStored());
    }

    @Test public void unloadedEndpointsAreNotLookedUpAndKeepCargo() {
        TestWorld world = new TestWorld();
        Endpoint away = new Endpoint(new BlockPos(-33, 64, 6), EnumFacing.UP);
        world.port(FROM, CapabilityEnergy.ENERGY, new EnergyStorage(5_000, 0, 5_000, 3_000));
        CourierRoute route = route(Resource.ENERGY, FROM, away, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(Status.DESTINATION_UNAVAILABLE, CourierPorts.pickup(world, route, 1_000).status);
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route.withEndpoints(away, FROM), 1_000).status);
        assertFalse(CourierPorts.isEndpointAvailable(world, away, Resource.ENERGY));
        Cargo cargo = carried(new CourierCargo(ItemStack.EMPTY, null, 50), Resource.ENERGY);
        assertSame(cargo, CourierPorts.deposit(world, away, cargo, 1_000));
        assertFalse(world.isBlockLoaded(away.pos));
    }

    @Test public void actualDoubleChestSpansLoadedChunksButNeverLoadsTheOtherHalf() {
        TestWorld world = new TestWorld();
        Endpoint west = new Endpoint(new BlockPos(15, 64, 8), EnumFacing.UP);
        Endpoint east = new Endpoint(west.pos.east(), EnumFacing.DOWN);
        TileEntityChest westChest = world.chest(west);
        ItemStackHandler sink = new ItemStackHandler(1);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, sink);
        CourierRoute route = route(Resource.ITEM, west, TO, Filter.NONE);
        Cargo cargo = carried(new CourierCargo(dye(3, 4, "keep"), null, 0), Resource.ITEM);
        assertFalse(CourierPorts.isEndpointAvailable(world, west, Resource.ITEM));
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route, 16).status);
        assertSame(cargo, CourierPorts.deposit(world, west, cargo, 16));
        assertFalse(world.isBlockLoaded(east.pos));

        world.load(1, 0);
        TileEntityChest eastChest = world.chest(east);
        eastChest.setInventorySlotContents(0, dye(30, 4, "keep"));
        assertTrue(CourierPorts.isEndpointAvailable(world, west, Resource.ITEM));
        assertNotSame(westChest.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, west.side),
                eastChest.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, east.side));
        CourierRoute self = route.withEndpoints(west, east);
        assertFalse(CourierPorts.hasPendingWork(world, self));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, self, 16).status);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        PickupResult pickup = CourierPorts.pickup(world, route, 16);
        assertEquals(Status.SUCCESS, pickup.status);
        assertEquals(16, pickup.cargo.amount());
        assertEquals(14, eastChest.getStackInSlot(0).getCount());
        assertSame(Cargo.EMPTY, CourierPorts.deposit(world, TO, pickup.cargo, 16));
        assertEquals(16, sink.getStackInSlot(0).getCount());

        // Even a previously cached wrapper cannot be used after the neighbour unloads.
        world.chunks.loaded.remove(ChunkPos.asLong(1, 0));
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertSame(cargo, CourierPorts.deposit(world, west, cargo, 16));
    }

    @Test public void doubleChestCommitChecksComparatorReachAndProbeDoesNotOpenLoot() {
        TestWorld world = new TestWorld();
        Endpoint west = new Endpoint(new BlockPos(13, 64, 8), EnumFacing.UP);
        Endpoint east = new Endpoint(west.pos.east(), EnumFacing.UP);
        world.chest(west);
        TileEntityChest eastChest = world.chest(east);
        eastChest.setInventorySlotContents(0, dye(24, 4, "keep"));
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, new ItemStackHandler(1));
        CourierRoute route = route(Resource.ITEM, west, TO, Filter.NONE);
        world.block(east.pos.east(), Blocks.STONE.getDefaultState());
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route, 16).status);
        assertEquals(24, eastChest.getStackInSlot(0).getCount());
        assertFalse(world.isBlockLoaded(east.pos.east(2)));

        world.block(east.pos.east(), Blocks.AIR.getDefaultState());
        ResourceLocation loot = new ResourceLocation("minecraft:chests/simple_dungeon");
        eastChest.setLootTable(loot, 1L);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(loot, eastChest.getLootTable());
        eastChest.setLootTable(null, 0L);
        assertTrue(CourierPorts.hasPendingWork(world, route));
        assertEquals(16, CourierPorts.pickup(world, route, 16).cargo.amount());
        assertEquals(8, eastChest.getStackInSlot(0).getCount());
    }

    @Test public void comparatorNextToAChestCannotReachAcrossAnUnloadedChunkOnCommit() {
        TestWorld world = new TestWorld();
        Endpoint chest = new Endpoint(new BlockPos(14, 64, 8), EnumFacing.UP);
        TileEntityChest source = world.chest(chest);
        source.setInventorySlotContents(0, dye(20, 4, "keep"));
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, new ItemStackHandler(1));
        BlockPos comparator = chest.pos.east();
        world.block(comparator.down(), Blocks.STONE.getDefaultState());
        world.block(comparator, Blocks.UNPOWERED_COMPARATOR.getDefaultState().withProperty(BlockHorizontal.FACING, EnumFacing.EAST));
        CourierRoute route = route(Resource.ITEM, chest, TO, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, route));
        assertEquals(Status.SOURCE_UNAVAILABLE, CourierPorts.pickup(world, route, 16).status);
        assertFalse(world.isBlockLoaded(comparator.east()));
        assertEquals(20, source.getStackInSlot(0).getCount());
    }

    @Test public void vanillaFurnaceHonorsItsSideAndProbeDoesNotCreateAMissingTile() {
        TestWorld world = new TestWorld();
        world.block(FROM.pos, Blocks.FURNACE.getDefaultState());
        assertFalse(CourierPorts.isEndpointAvailable(world, FROM, Resource.ITEM));
        assertNull(world.chunks.getLoadedChunk(0, 0).getTileEntity(FROM.pos, Chunk.EnumCreateEntityType.CHECK));
        TileEntityFurnace furnace = new TileEntityFurnace();
        world.place(FROM.pos, Blocks.FURNACE.getDefaultState(), furnace);
        furnace.setInventorySlotContents(2, new ItemStack(Items.IRON_INGOT, 12));
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, new ItemStackHandler(1));
        CourierRoute input = route(Resource.ITEM, face(FROM, EnumFacing.UP), TO, Filter.NONE);
        assertFalse(CourierPorts.hasPendingWork(world, input));
        assertTrue(CourierPorts.pickup(world, input, 16).cargo.isEmpty());
        CourierRoute output = input.withEndpoints(face(FROM, EnumFacing.DOWN), TO);
        assertTrue(CourierPorts.hasPendingWork(world, output));
        assertEquals(12, CourierPorts.pickup(world, output, 16).cargo.amount());
        assertTrue(furnace.getStackInSlot(2).isEmpty());
    }

    @Test public void invalidCommitProducesRecoveryCargoAndKeepsTheExistingLargeCountFormat() {
        TestWorld world = new TestWorld();
        ItemStackHandler source = new ItemStackHandler(1) {
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                ItemStack result = super.extractItem(slot, amount, simulate);
                if (!simulate && !result.isEmpty()) result.getTagCompound().setString("variant", "handler changed its answer");
                return result;
            }
        };
        source.setStackInSlot(0, dye(24, 4, "keep"));
        world.port(FROM, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, source);
        world.port(TO, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, new ItemStackHandler(1));
        PickupResult pickup = CourierPorts.pickup(world, route(Resource.ITEM, FROM, TO, Filter.NONE), 16);
        assertTrue(pickup.recoveryOnly);
        assertEquals(Status.SOURCE_UNAVAILABLE, pickup.status);
        assertEquals(16, pickup.cargo.amount());
        assertEquals(8, source.getStackInSlot(0).getCount());
        assertEquals("handler changed its answer", pickup.cargo.items().getTagCompound().getString("variant"));
        ItemStack original = dye(211, 4, "large stack");
        Cargo read = carried(new CourierCargo(original, null, 0), Resource.ITEM);
        assertEquals(211, read.amount());
        assertTrue(ItemHandlerHelper.canItemStacksStack(original, read.items()));
        assertEquals(211, CourierCargo.read(read.write(), Resource.ITEM).amount());
    }

    private static void capField(ASMDataTable data, Class<?> owner, String field, Class<?> type) {
        data.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                Collections.singletonMap("value", Type.getType(type)));
    }

    private static CourierRoute route(Resource resource, Endpoint from, Endpoint to, Filter filter) {
        return new CourierRoute(new UUID(0, 1), resource, from, to, true, 0, Execution.COURIER, filter);
    }

    private static Endpoint face(Endpoint at, EnumFacing side) { return new Endpoint(at.pos, side); }

    private static Filter filter(FilterMode mode, String id) {
        return new Filter(mode, Collections.singletonList(new ResourceLocation(id)));
    }

    private static Cargo carried(CourierCargo legacy, Resource resource) { return Cargo.read(legacy.write(), resource); }

    private static NBTTagCompound variant(String name) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("variant", name);
        return tag;
    }

    private static ItemStack dye(int count, int meta, String name) {
        ItemStack stack = new ItemStack(Items.DYE, count, meta);
        stack.setTagCompound(variant(name));
        return stack;
    }

    private static FluidStack water(int amount, String name) {
        return new FluidStack(FluidRegistry.WATER, amount, variant(name));
    }

    private static final class TankArray implements IFluidHandler {
        private final FluidTank[] tanks;
        TankArray(FluidTank... tanks) { this.tanks = tanks; }
        @Override public IFluidTankProperties[] getTankProperties() {
            IFluidTankProperties[] properties = new IFluidTankProperties[tanks.length];
            for (int i = 0; i < tanks.length; i++) properties[i] = tanks[i].getTankProperties()[0];
            return properties;
        }
        @Override public int fill(FluidStack stack, boolean commit) { return 0; }
        @Override public FluidStack drain(FluidStack stack, boolean commit) {
            for (FluidTank tank : tanks) {
                FluidStack drained = tank.drain(stack, commit);
                if (drained != null) return drained;
            }
            return null;
        }
        @Override public FluidStack drain(int amount, boolean commit) { throw new AssertionError("Drain must specify a variant"); }
    }

    private static final class TestWorld extends World {
        final GuardedChunks chunks = new GuardedChunks();

        TestWorld() {
            super(null, null, new WorldProviderSurface(), new Profiler(), false);
            chunkProvider = createChunkProvider();
            load(0, 0);
        }

        @Override protected IChunkProvider createChunkProvider() { return chunks; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return chunks.getLoadedChunk(x, z) != null; }

        void load(int x, int z) { chunks.loaded.put(ChunkPos.asLong(x, z), new TestChunk(this, x, z)); }
        void block(BlockPos pos, IBlockState state) { chunks.getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4).states.put(pos, state); }
        void place(BlockPos pos, IBlockState state, TileEntity tile) {
            block(pos, state);
            chunks.getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4).addTileEntity(pos, tile);
        }
        TileEntityChest chest(Endpoint at) {
            TileEntityChest tile = new TileEntityChest();
            place(at.pos, Blocks.CHEST.getDefaultState(), tile);
            return tile;
        }
        <H> void port(Endpoint at, Capability<H> capability, H handler) {
            place(at.pos, Blocks.FURNACE.getDefaultState(), new TileEntity() {
                @Nullable @Override public <T> T getCapability(Capability<T> requested, @Nullable EnumFacing side) {
                    return requested == capability && side == at.side ? capability.cast(handler) : null;
                }
            });
        }
    }

    private static final class TestChunk extends Chunk {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        TestChunk(World world, int x, int z) { super(world, x, z); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
    }

    /** World/Forge code may provide an already-loaded chunk, but it must never ask to load a new one. */
    private static final class GuardedChunks implements IChunkProvider {
        final Map<Long, TestChunk> loaded = new HashMap<>();
        @Nullable @Override public TestChunk getLoadedChunk(int x, int z) { return loaded.get(ChunkPos.asLong(x, z)); }
        @Override public Chunk provideChunk(int x, int z) {
            Chunk chunk = getLoadedChunk(x, z);
            if (chunk == null) throw new AssertionError("Asked to force-load chunk " + x + "," + z);
            return chunk;
        }
        @Override public boolean tick() { return false; }
        @Override public String makeString() { return "courier port fixtures"; }
        @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
    }
}
