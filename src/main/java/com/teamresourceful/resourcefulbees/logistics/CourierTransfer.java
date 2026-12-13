package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

import javax.annotation.Nullable;

/** Instant transfer against Forge's sided, simulate/commit (not transactional) capabilities. */
public final class CourierTransfer {
    // ITEM/FLUID can retry shrinking offers upstream. Bound that work on the server thread.
    private static final int MAX_MATCH_ATTEMPTS = 16;
    // The upstream ENERGY engine probes the receiver, then allows one attempt and one retry.
    private static final int ENERGY_MATCH_ATTEMPTS = 2;

    private CourierTransfer() {}

    public enum Status {
        SUCCESS, PARTIAL, DISABLED, UNSUPPORTED_RESOURCE, INVALID_LIMIT,
        SOURCE_UNAVAILABLE, DESTINATION_UNAVAILABLE, SOURCE_EMPTY, DESTINATION_FULL
    }

    /**
     * Recovery belongs to the caller: a handler changed its answer between simulation and commit and
     * the source could not take the rejected cargo back. Keep it in escrow; never retry the extraction
     * as though nothing happened. Recovered amounts are not counted as delivered.
     */
    public static final class Result {
        public final Status status;
        public final int moved;
        private final ItemStack items;
        @Nullable private final FluidStack fluid;
        private final int energy;

        private Result(Status status, int moved, ItemStack items, @Nullable FluidStack fluid, int energy) {
            this.status = status;
            this.moved = moved;
            this.items = items.copy();
            this.fluid = fluid == null ? null : fluid.copy();
            this.energy = energy;
        }

        public ItemStack recoverItems() { return items.copy(); }
        @Nullable public FluidStack recoverFluid() { return fluid == null ? null : fluid.copy(); }
        public int recoverEnergy() { return energy; }
        public boolean needsRecovery() { return !items.isEmpty() || fluid != null || energy > 0; }
    }

    public static Result instant(WorldServer world, CourierRoute route, int limit) {
        if (!route.enabled) return empty(Status.DISABLED);
        if (route.execution != CourierRoute.Execution.INSTANT) return empty(Status.UNSUPPORTED_RESOURCE);
        if (limit <= 0) return empty(Status.INVALID_LIMIT);
        Endpoint from = route.source, to = route.destination;
        if (from.pos.equals(to.pos) || !world.isBlockLoaded(from.pos)) return empty(Status.SOURCE_UNAVAILABLE);
        if (!world.isBlockLoaded(to.pos)) return empty(Status.DESTINATION_UNAVAILABLE);
        TileEntity source = world.getTileEntity(from.pos);
        TileEntity destination = world.getTileEntity(to.pos);
        switch (route.resource) {
            case ITEM:
                if (sameChest(source, destination, from, to) || !chestNeighborsLoaded(world, source, from)) return empty(Status.SOURCE_UNAVAILABLE);
                if (!chestNeighborsLoaded(world, destination, to)) return empty(Status.DESTINATION_UNAVAILABLE);
                return items(capability(source, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, from.side),
                        capability(destination, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, to.side), limit, route.filter);
            case FLUID:
                return fluids(capability(source, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, from.side),
                        capability(destination, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, to.side), limit, route.filter);
            case ENERGY:
                return energy(capability(source, CapabilityEnergy.ENERGY, from.side), capability(destination, CapabilityEnergy.ENERGY, to.side), limit);
            default: throw new AssertionError(route.resource);
        }
    }

    private static boolean sameChest(@Nullable TileEntity source, @Nullable TileEntity dest, Endpoint from, Endpoint to) {
        return source instanceof TileEntityChest && dest instanceof TileEntityChest && source.getBlockType() == dest.getBlockType()
                && from.pos.getY() == to.pos.getY() && from.pos.distanceSq(to.pos) == 1D;
    }

    private static boolean chestNeighborsLoaded(WorldServer world, @Nullable TileEntity tile, Endpoint endpoint) {
        // Forge's double chest wrapper checks neighbouring tiles; don't force a chunk for that lookup.
        if (tile instanceof TileEntityChest) for (EnumFacing side : EnumFacing.HORIZONTALS) {
            if (!world.isBlockLoaded(endpoint.pos.offset(side))) return false;
        }
        return true;
    }

    @Nullable private static <T> T capability(@Nullable TileEntity tile, Capability<T> capability, EnumFacing side) {
        return tile == null || tile.isInvalid() ? null : tile.getCapability(capability, side);
    }

    @Nullable private static TileEntity loadedTile(WorldServer world, Endpoint at, CourierRoute.Resource resource) {
        if (!world.isBlockLoaded(at.pos)) return null;
        TileEntity tile = world.getTileEntity(at.pos);
        return resource != CourierRoute.Resource.ITEM || chestNeighborsLoaded(world, tile, at) ? tile : null;
    }

    public static boolean hasPort(WorldServer world, Endpoint at, CourierRoute.Resource resource) {
        TileEntity tile = loadedTile(world, at, resource);
        switch (resource) {
            case ITEM: return capability(tile, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, at.side) != null;
            case FLUID: return capability(tile, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, at.side) != null;
            case ENERGY: return capability(tile, CapabilityEnergy.ENERGY, at.side) != null;
            default: throw new AssertionError(resource);
        }
    }

    /** Insert-only, so retrying held cargo can never withdraw a second payload. */
    static CourierCargo deposit(WorldServer world, Endpoint at, CourierRoute.Resource resource, CourierCargo cargo) {
        if (cargo.amount() <= 0) return cargo;
        TileEntity tile = loadedTile(world, at, resource);
        if (tile == null) return cargo;
        switch (resource) {
            case ITEM:
                IItemHandler inventory = capability(tile, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, at.side);
                return inventory == null ? cargo : new CourierCargo(ItemHandlerHelper.insertItem(inventory, cargo.items(), false), null, 0);
            case FLUID:
                IFluidHandler tank = capability(tile, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, at.side);
                FluidStack fluid = cargo.fluid();
                if (tank == null || fluid == null) return cargo;
                fluid.amount -= clamp(tank.fill(fluid.copy(), true), fluid.amount);
                return new CourierCargo(ItemStack.EMPTY, fluid, 0);
            case ENERGY:
                IEnergyStorage battery = capability(tile, CapabilityEnergy.ENERGY, at.side);
                return battery == null ? cargo : new CourierCargo(ItemStack.EMPTY, null,
                        cargo.energy() - clamp(battery.receiveEnergy(cargo.energy(), false), cargo.energy()));
            default: throw new AssertionError(resource);
        }
    }

    public static Result items(@Nullable IItemHandler source, @Nullable IItemHandler destination, int limit, Filter filter) {
        if (limit <= 0) return empty(Status.INVALID_LIMIT);
        if (source == null || source == destination) return empty(Status.SOURCE_UNAVAILABLE);
        if (destination == null) return empty(Status.DESTINATION_UNAVAILABLE);
        boolean eligible = false;
        for (int slot = 0; slot < source.getSlots(); slot++) {
            ItemStack shown = source.getStackInSlot(slot).copy();
            if (shown.isEmpty() || !filter.allows(shown.getItem().getRegistryName())) continue;
            eligible = true;
            int request = Math.min(shown.getCount(), limit);
            for (int attempt = 0; request > 0 && attempt < MAX_MATCH_ATTEMPTS; attempt++) {
                ItemStack preview = source.extractItem(slot, request, true);
                if (preview.isEmpty() || !ItemHandlerHelper.canItemStacksStack(shown, preview)) break;
                int offered = Math.min(request, preview.getCount());
                int accepted = insertItems(destination, copyCount(preview, offered), true);
                if (accepted < offered) {
                    request = accepted;
                    continue;
                }

                // A rate-limited source can accept this request without accepting a request for its return value.
                ItemStack taken = source.extractItem(slot, request, false).copy();
                if (taken.isEmpty()) break;
                int committed = ItemHandlerHelper.canItemStacksStack(shown, taken)
                        ? insertItems(destination, copyCount(taken, Math.min(offered, taken.getCount())), false) : 0;
                ItemStack recover = sourceRecovery(source, slot, taken, committed);
                if (committed > 0 || !recover.isEmpty()) return result(committed, limit, recover, null, 0);
                break;
            }
        }
        return empty(eligible ? Status.DESTINATION_FULL : Status.SOURCE_EMPTY);
    }

    private static int insertItems(IItemHandler destination, ItemStack stack, boolean simulate) {
        int offered = stack.getCount();
        ItemStack left = ItemHandlerHelper.insertItem(destination, stack, simulate);
        return offered - clamp(left.getCount(), offered);
    }

    private static ItemStack sourceRecovery(IItemHandler source, int slot, ItemStack extracted, int inserted) {
        ItemStack cargo = copyCount(extracted, extracted.getCount() - inserted);
        return cargo.isEmpty() ? cargo : source.insertItem(slot, cargo, false);
    }

    private static ItemStack copyCount(ItemStack stack, int count) {
        if (count <= 0) return ItemStack.EMPTY;
        ItemStack copy = stack.copy();
        copy.setCount(count);
        return copy;
    }

    public static Result fluids(@Nullable IFluidHandler source, @Nullable IFluidHandler destination, int limit, Filter filter) {
        if (limit <= 0) return empty(Status.INVALID_LIMIT);
        if (source == null || source == destination) return empty(Status.SOURCE_UNAVAILABLE);
        if (destination == null) return empty(Status.DESTINATION_UNAVAILABLE);
        boolean eligible = false;
        for (IFluidTankProperties tank : source.getTankProperties()) {
            FluidStack shown = tank.getContents();
            if (shown == null || shown.amount <= 0 || !filter.allows(fluidId(shown.getFluid()))) continue;
            eligible = true;
            FluidStack variant = shown.copy();
            int request = Math.min(variant.amount, limit);
            for (int attempt = 0; request > 0 && attempt < MAX_MATCH_ATTEMPTS; attempt++) {
                FluidStack preview = source.drain(new FluidStack(variant, request), false);
                if (preview == null || preview.amount <= 0 || !variant.isFluidEqual(preview)) break;
                int offered = Math.min(request, preview.amount);
                int accepted = clamp(destination.fill(new FluidStack(preview, offered), false), offered);
                if (accepted < offered) {
                    request = accepted;
                    continue;
                }

                FluidStack taken = source.drain(new FluidStack(variant, request), true);
                if (taken == null || taken.amount <= 0) break;
                int inserted = 0;
                if (variant.isFluidEqual(taken)) {
                    int sent = Math.min(offered, taken.amount);
                    inserted = clamp(destination.fill(new FluidStack(taken, sent), true), sent);
                }
                int left = taken.amount - inserted;
                if (left > 0) left -= clamp(source.fill(new FluidStack(taken, left), true), left);
                if (inserted > 0 || left > 0) return result(inserted, limit, ItemStack.EMPTY, left > 0 ? new FluidStack(taken, left) : null, 0);
                break;
            }
        }
        return empty(eligible ? Status.DESTINATION_FULL : Status.SOURCE_EMPTY);
    }

    public static ResourceLocation fluidId(Fluid fluid) {
        for (HoneyContent.Variant variant : HoneyContent.variants()) {
            if (variant.fluid() == fluid) return variant.id("_fluid_source");
        }
        return new ResourceLocation(FluidRegistry.getDefaultFluidName(fluid));
    }

    public static Result energy(@Nullable IEnergyStorage source, @Nullable IEnergyStorage destination, int limit) {
        if (limit <= 0) return empty(Status.INVALID_LIMIT);
        if (source == null) return empty(Status.SOURCE_UNAVAILABLE);
        if (destination == null || source == destination) return empty(Status.DESTINATION_UNAVAILABLE);
        int available = Math.min(limit, source.getEnergyStored());
        if (available <= 0) return empty(Status.SOURCE_EMPTY);
        int request = clamp(destination.receiveEnergy(available, true), available);
        for (int attempt = 0; request > 0 && attempt < ENERGY_MATCH_ATTEMPTS; attempt++) {
            int offered = clamp(source.extractEnergy(request, true), request);
            if (offered == 0) return empty(Status.SOURCE_EMPTY);
            int accepted = clamp(destination.receiveEnergy(offered, true), offered);
            if (accepted < offered) {
                request = accepted;
                continue;
            }

            int taken = source.extractEnergy(request, false);
            if (taken <= 0) return empty(Status.SOURCE_EMPTY);
            int sent = Math.min(taken, offered);
            int inserted = clamp(destination.receiveEnergy(sent, false), sent);
            int left = taken - inserted;
            if (left > 0) left -= clamp(source.receiveEnergy(left, false), left);
            return result(inserted, limit, ItemStack.EMPTY, null, left);
        }
        return empty(Status.DESTINATION_FULL);
    }

    private static int clamp(int amount, int limit) { return Math.max(0, Math.min(amount, limit)); }
    private static Result empty(Status status) { return new Result(status, 0, ItemStack.EMPTY, null, 0); }
    private static Result result(int moved, int limit, ItemStack items, @Nullable FluidStack fluid, int energy) {
        Status status = moved == limit ? Status.SUCCESS : moved > 0 ? Status.PARTIAL : Status.DESTINATION_FULL;
        return new Result(status, moved, items, fluid, energy);
    }
}
