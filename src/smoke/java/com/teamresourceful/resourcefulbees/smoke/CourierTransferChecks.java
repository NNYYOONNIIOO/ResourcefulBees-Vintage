package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Result;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Status;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class CourierTransferChecks {
    private CourierTransferChecks() {}

    static void verify(WorldServer world, BlockPos origin) {
        itemPorts(world, origin);
        fluidPorts(world, origin.up(4));
        energyPorts(world, origin.up(8));
        changedAnswers();
        FMLLog.log.info("[coal smoke] Verified instant ITEM/FLUID/ENERGY routes on real sided capabilities and exact remainder recovery");
    }

    private static void itemPorts(WorldServer world, BlockPos from) {
        BlockPos to = from.east(4), otherHalf = from.east(), furnace = from.north(3);
        IBlockState start = world.getBlockState(from), end = world.getBlockState(to);
        IBlockState beforeHalf = world.getBlockState(otherHalf), beforeFurnace = world.getBlockState(furnace);
        try {
            world.setBlockState(from, Blocks.CHEST.getDefaultState(), 3);
            world.setBlockState(to, Blocks.CHEST.getDefaultState(), 3);
            TileEntityChest source = (TileEntityChest) world.getTileEntity(from), dest = (TileEntityChest) world.getTileEntity(to);
            ItemStack tagged = new ItemStack(Items.COAL, 30, 1);
            NBTTagCompound nbt = new NBTTagCompound(); nbt.setString("Source", "courier"); tagged.setTagCompound(nbt);
            source.setInventorySlotContents(0, new ItemStack(Items.STICK, 30));
            source.setInventorySlotContents(1, tagged);
            ItemStack capacity = tagged.copy(); capacity.setCount(60);
            dest.setInventorySlotContents(0, capacity);
            for (int i = 1; i < dest.getSizeInventory(); ++i) dest.setInventorySlotContents(i, new ItemStack(Blocks.DIRT, 64));
            Filter filter = new Filter(FilterMode.WHITELIST, Collections.singletonList(Items.COAL.getRegistryName()));
            CourierRoute route = route(Resource.ITEM, from, EnumFacing.UP, to, EnumFacing.WEST, filter);
            result(CourierTransfer.instant(world, route, 16), Status.PARTIAL, 4);
            require(source.getStackInSlot(0).getCount() == 30 && source.getStackInSlot(1).getCount() == 26
                    && dest.getStackInSlot(0).getCount() == 64 && dest.getStackInSlot(0).getMetadata() == 1
                    && nbt.equals(dest.getStackInSlot(0).getTagCompound()), "Item route lost count, metadata, tag or bypassed whitelist");
            result(CourierTransfer.instant(world, route, 16), Status.DESTINATION_FULL, 0);
            result(CourierTransfer.instant(world, route.withSettings(Resource.ITEM, false, 0, Execution.INSTANT, filter), 16), Status.DISABLED, 0);
            result(CourierTransfer.instant(world, route.withSettings(Resource.ITEM, true, 0, Execution.COURIER, filter), 16), Status.UNSUPPORTED_RESOURCE, 0);
            result(CourierTransfer.instant(world, route, 0), Status.INVALID_LIMIT, 0);
            result(CourierTransfer.instant(world, route.withEndpoints(route.source, new Endpoint(from, EnumFacing.DOWN)), 16), Status.SOURCE_UNAVAILABLE, 0);
            BlockPos unloaded = new BlockPos(1_000_000, from.getY(), 1_000_000);
            require(!world.isBlockLoaded(unloaded), "Unloaded route fixture was preloaded");
            result(CourierTransfer.instant(world, route.withEndpoints(route.source, new Endpoint(unloaded, EnumFacing.UP)), 16), Status.DESTINATION_UNAVAILABLE, 0);
            require(!world.isBlockLoaded(unloaded), "Route force-loaded an endpoint chunk");
            world.setBlockState(otherHalf, Blocks.CHEST.getDefaultState(), 3);
            result(CourierTransfer.instant(world, route.withEndpoints(route.source, new Endpoint(otherHalf, EnumFacing.UP)), 16), Status.SOURCE_UNAVAILABLE, 0);

            world.setBlockState(furnace, Blocks.FURNACE.getDefaultState(), 3);
            TileEntityFurnace smelter = (TileEntityFurnace) world.getTileEntity(furnace);
            smelter.setInventorySlotContents(2, new ItemStack(Items.IRON_INGOT, 23));
            dest.setInventorySlotContents(1, ItemStack.EMPTY);
            CourierRoute furnaceRoute = route(Resource.ITEM, furnace, EnumFacing.UP, to, EnumFacing.WEST, Filter.NONE);
            result(CourierTransfer.instant(world, furnaceRoute, 16), Status.SOURCE_EMPTY, 0);
            result(CourierTransfer.instant(world, furnaceRoute.withEndpoints(new Endpoint(furnace, EnumFacing.DOWN), furnaceRoute.destination), 16),
                    Status.SUCCESS, 16);
            require(smelter.getStackInSlot(2).getCount() == 7 && dest.getStackInSlot(1).getItem() == Items.IRON_INGOT,
                    "Did not bind exact furnace source side");
        } finally {
            world.setBlockState(furnace, beforeFurnace, 3);
            world.setBlockState(otherHalf, beforeHalf, 3);
            world.setBlockState(from, start, 3);
            world.setBlockState(to, end, 3);
        }
    }

    private static void fluidPorts(WorldServer world, BlockPos from) {
        BlockPos to = from.east(3);
        IBlockState start = world.getBlockState(from), end = world.getBlockState(to);
        Fluid honey = HoneyContent.fromUpstream(PortContent.id("honey_fluid_source"));
        Fluid rainbow = HoneyContent.fromUpstream(PortContent.id("rainbow_honey_fluid_source"));
        require(honey != null && rainbow != null, "Missing source fluid");
        try {
            world.setBlockState(from, HoneyPotContent.POT.getDefaultState(), 3);
            world.setBlockState(to, HoneyPotContent.POT.getDefaultState(), 3);
            TileHoneyPot source = (TileHoneyPot) world.getTileEntity(from), dest = (TileHoneyPot) world.getTileEntity(to);
            source.tank().fill(new FluidStack(honey, 1800), true);
            Filter denyHoney = new Filter(FilterMode.BLACKLIST, Collections.singletonList(PortContent.id("honey_fluid_source")));
            CourierRoute route = route(Resource.FLUID, from, EnumFacing.EAST, to, EnumFacing.WEST, denyHoney);
            result(CourierTransfer.instant(world, route, 1000), Status.SOURCE_EMPTY, 0);
            route = route.withSettings(Resource.FLUID, true, 0, Execution.INSTANT, Filter.NONE);
            dest.tank().fill(new FluidStack(rainbow, 1), true);
            result(CourierTransfer.instant(world, route, 1000), Status.DESTINATION_FULL, 0);
            dest.tank().drain(1, true);
            result(CourierTransfer.instant(world, route, 1000), Status.SUCCESS, 1000);
            result(CourierTransfer.instant(world, route, 1000), Status.PARTIAL, 800);
            require(source.tank().getFluidAmount() == 0 && dest.tank().getFluidAmount() == 1800
                    && dest.tank().getFluid().getFluid() == honey, "Fluid identity or amount changed");
        } finally {
            world.setBlockState(from, start, 3);
            world.setBlockState(to, end, 3);
        }
    }

    private static void energyPorts(WorldServer world, BlockPos from) {
        BlockPos to = from.east(3);
        PowerTile source = new PowerTile(EnumFacing.UP, new EnergyStorage(2000, 0, 2000, 2000));
        PowerTile dest = new PowerTile(EnumFacing.WEST, new EnergyStorage(550));
        IBlockState start = world.getBlockState(from), end = world.getBlockState(to);
        try {
            // A Forge chunk does not store a tile at a position whose block has no tile.
            world.setBlockState(from, Blocks.FURNACE.getDefaultState(), 3);
            world.setBlockState(to, Blocks.FURNACE.getDefaultState(), 3);
            world.setTileEntity(from, source);
            world.setTileEntity(to, dest);
            require(world.getTileEntity(from) == source && world.getTileEntity(to) == dest, "RF fixtures were not installed");
            result(CourierTransfer.instant(world, route(Resource.ENERGY, from, EnumFacing.DOWN, to, EnumFacing.WEST, Filter.NONE), 1000),
                    Status.SOURCE_UNAVAILABLE, 0);
            result(CourierTransfer.instant(world, route(Resource.ENERGY, from, EnumFacing.UP, to, EnumFacing.EAST, Filter.NONE), 1000),
                    Status.DESTINATION_UNAVAILABLE, 0);
            result(CourierTransfer.instant(world, route(Resource.ENERGY, from, EnumFacing.UP, to, EnumFacing.WEST, Filter.NONE), 1000),
                    Status.PARTIAL, 550);
            require(source.storage.getEnergyStored() == 1450 && dest.storage.getEnergyStored() == 550, "Energy transfer was not based on receiver acceptance");
        } finally {
            world.removeTileEntity(from);
            world.removeTileEntity(to);
            world.setBlockState(from, start, 3);
            world.setBlockState(to, end, 3);
        }
    }

    private static void changedAnswers() {
        ItemStackHandler extractionOnly = new ItemStackHandler(1) {
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
        };
        ItemStackHandler previewOnly = new ItemStackHandler(1) {
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return simulate ? ItemStack.EMPTY : stack; }
        };
        extractionOnly.setStackInSlot(0, new ItemStack(Items.EMERALD, 24));
        Result heldItems = CourierTransfer.items(extractionOnly, previewOnly, 16, Filter.NONE);
        require(heldItems.moved == 0 && heldItems.needsRecovery() && heldItems.recoverItems().getCount() == 16
                && heldItems.recoverItems().getItem() == Items.EMERALD && extractionOnly.getStackInSlot(0).getCount() == 8,
                "Return-only inventory lost failed item payload");
        heldItems.recoverItems().shrink(1);
        require(heldItems.recoverItems().getCount() == 16, "Mutable item escrow leaked");
        ItemStackHandler returnable = new ItemStackHandler(1);
        returnable.setStackInSlot(0, new ItemStack(Items.EMERALD, 24));
        result(CourierTransfer.items(returnable, previewOnly, 16, Filter.NONE), Status.DESTINATION_FULL, 0);
        require(returnable.getStackInSlot(0).getCount() == 24, "Failed item transfer was not reverted into its original slot");

        Fluid honey = HoneyContent.fromUpstream(PortContent.id("honey_fluid_source"));
        FluidTank tank = new FluidTank(new FluidStack(honey, 1400), 2000);
        tank.setCanFill(false);
        FluidTank optimistic = new FluidTank(2000) {
            @Override public int fill(FluidStack fluid, boolean doFill) { return doFill ? 0 : fluid.amount; }
        };
        Result heldFluid = CourierTransfer.fluids(tank, optimistic, 1000, Filter.NONE);
        FluidStack recovery = heldFluid.recoverFluid();
        require(heldFluid.moved == 0 && heldFluid.needsRecovery() && recovery != null && recovery.amount == 1000
                && recovery.getFluid() == honey && tank.getFluidAmount() == 400, "Changed-answer fluid payload was not conserved");

        EnergyStorage battery = new EnergyStorage(2000, 0, 2000, 1400);
        EnergyStorage optimism = new EnergyStorage(2000) {
            @Override public int receiveEnergy(int amount, boolean simulate) { return super.receiveEnergy(simulate ? amount : 100, simulate); }
        };
        Result heldEnergy = CourierTransfer.energy(battery, optimism, 1000);
        require(heldEnergy.status == Status.PARTIAL && heldEnergy.moved == 100 && heldEnergy.recoverEnergy() == 900
                && battery.getEnergyStored() == 400 && optimism.getEnergyStored() == 100, "Changed-answer energy payload was not conserved");
    }

    private static void result(Result result, Status status, int moved) {
        require(result.status == status && result.moved == moved && !result.needsRecovery(),
                "Route expected " + status + " " + moved + " but got " + result.status + " " + result.moved + " (recovery " + result.needsRecovery() + ")");
    }

    private static CourierRoute route(Resource resource, BlockPos from, EnumFacing out, BlockPos to, EnumFacing in, Filter filter) {
        return new CourierRoute(UUID.randomUUID(), resource, new Endpoint(from, out), new Endpoint(to, in), true, 0, Execution.INSTANT, filter);
    }

    private static final class PowerTile extends TileEntity {
        private final EnumFacing side;
        private final EnergyStorage storage;
        PowerTile(EnumFacing side, EnergyStorage storage) { this.side = side; this.storage = storage; }
        @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing face) {
            return capability == CapabilityEnergy.ENERGY && face == side ? CapabilityEnergy.ENERGY.cast(storage) : super.getCapability(capability, face);
        }
    }
}
