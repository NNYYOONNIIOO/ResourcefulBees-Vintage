package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Status;
import net.minecraft.block.BlockRedstoneComparator;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityLockableLoot;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.VanillaDoubleChestItemHandler;

import javax.annotation.Nullable;
import java.util.function.IntUnaryOperator;

/** Sided I/O for a single courier trip. Call on the server thread; no ports or simulations are cached. */
public final class CourierPorts {
    // A broken or amount-dependent handler must not make a per-tick probe retry without a budget.
    private static final int MAX_MATCH_ATTEMPTS = 16;

    private CourierPorts() {}

    public static int defaultLimit(Resource resource) {
        switch (resource) {
            case ITEM: return 16;
            case FLUID:
            case ENERGY: return 1_000;
            default: throw new AssertionError(resource);
        }
    }

    public static boolean hasPendingWork(World world, CourierRoute route) {
        return hasPendingWork(world, route, defaultLimit(route.resource));
    }

    /** Simulates both ends; a true result is not a reservation. Use the same limit at pickup. */
    public static boolean hasPendingWork(World world, CourierRoute route, int limit) {
        return !pickup(world, route, limit, PickupMode.PROBE).cargo.isEmpty();
    }

    /** Checks loaded, safe access to the exact face, not whether it is currently able to transfer. */
    public static boolean isEndpointAvailable(World world, Endpoint at, Resource resource) {
        switch (resource) {
            case ITEM: return port(world, at, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) != null;
            case FLUID: return port(world, at, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) != null;
            case ENERGY: return port(world, at, CapabilityEnergy.ENERGY) != null;
            default: throw new AssertionError(resource);
        }
    }

    /** Standalone pickup requires both endpoints to be loaded, but not receiver headroom. */
    public static PickupResult pickup(World world, CourierRoute route, int limit) {
        return pickup(world, route, limit, PickupMode.DIRECT);
    }

    /** An assigned bee can fill its own cargo while its remote receiver is temporarily unloaded. */
    static PickupResult pickupAssigned(World world, CourierRoute route, int limit) {
        return pickup(world, route, limit, PickupMode.ASSIGNED);
    }

    private enum PickupMode { PROBE, DIRECT, ASSIGNED }

    private static PickupResult pickup(World world, CourierRoute route, int limit, PickupMode mode) {
        if (!route.enabled) return stopped(Status.DISABLED);
        if (route.execution != CourierRoute.Execution.COURIER) return stopped(Status.UNSUPPORTED_RESOURCE);
        if (limit <= 0) return stopped(Status.INVALID_LIMIT);
        Endpoint from = route.source, to = route.destination;
        if (from.pos.equals(to.pos) || !loaded(world, from.pos)) return stopped(Status.SOURCE_UNAVAILABLE);
        if (world.isOutsideBuildHeight(to.pos)) return stopped(Status.DESTINATION_UNAVAILABLE);
        boolean destinationLoaded = world.isBlockLoaded(to.pos);
        if (!destinationLoaded && mode != PickupMode.ASSIGNED) return stopped(Status.DESTINATION_UNAVAILABLE);
        // Only an assigned pickup can omit the receiver capability. If it is loaded, keep the
        // existing exact-face, safe-tile and shared-handler checks; never force a chunk to check it.
        boolean simulate = mode == PickupMode.PROBE;
        switch (route.resource) {
            case ITEM:
                return pickupItems(port(world, from, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY),
                        destinationLoaded ? port(world, to, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) : null,
                        from, to, route.filter, limit, simulate, destinationLoaded);
            case FLUID:
                return pickupFluid(port(world, from, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY),
                        destinationLoaded ? port(world, to, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) : null,
                        route.filter, limit, simulate, destinationLoaded);
            case ENERGY:
                return pickupEnergy(port(world, from, CapabilityEnergy.ENERGY),
                        destinationLoaded ? port(world, to, CapabilityEnergy.ENERGY) : null, limit, simulate, destinationLoaded);
            default: throw new AssertionError(route.resource);
        }
    }

    private static PickupResult pickupItems(@Nullable IItemHandler source, @Nullable IItemHandler destination,
                                            Endpoint from, Endpoint to, Filter filter, int limit, boolean simulate, boolean destinationLoaded) {
        if (source == null || source == destination) return stopped(Status.SOURCE_UNAVAILABLE);
        if (destinationLoaded && destination == null) return stopped(Status.DESTINATION_UNAVAILABLE);
        // Looking up the two halves of one vanilla chest can produce different wrapper instances.
        if (containsChestAt(source, to.pos) || containsChestAt(destination, from.pos)
                || (source instanceof VanillaDoubleChestItemHandler && source.equals(destination))) {
            return stopped(Status.SOURCE_UNAVAILABLE);
        }

        boolean eligible = false;
        for (int slot = 0, slots = source.getSlots(); slot < slots; slot++) {
            ItemStack shown = source.getStackInSlot(slot).copy();
            if (shown.isEmpty() || !filter.allows(shown.getItem().getRegistryName())) continue;
            eligible = true;
            int requested = Math.min(shown.getCount(), limit);
            if (simulate) {
                final int index = slot;
                int matched = fit(requested, amount -> previewItemExtract(source, index, shown, amount),
                        amount -> amount - ItemHandlerHelper.insertItem(destination,
                                ItemHandlerHelper.copyStackWithSize(shown, amount), true).getCount());
                if (matched > 0) return picked(Cargo.ofItems(ItemHandlerHelper.copyStackWithSize(shown, matched)), limit, false);
                continue;
            }
            // Dispatch only probes for work. An assigned courier fills its own cargo at the source.
            int preview = previewItemExtract(source, slot, shown, requested);
            if (preview == 0) continue;
            // Commit the same request that was simulated, even if the source is rate-limited.
            ItemStack taken = source.extractItem(slot, requested, false);
            return picked(Cargo.ofItems(taken), limit, !sameItem(shown, taken) || taken.getCount() > preview);
        }
        return stopped(eligible ? Status.DESTINATION_FULL : Status.SOURCE_EMPTY);
    }

    private static int previewItemExtract(IItemHandler source, int slot, ItemStack variant, int amount) {
        ItemStack extracted = source.extractItem(slot, amount, true);
        return sameItem(variant, extracted) ? clamp(extracted.getCount(), amount) : 0;
    }

    private static PickupResult pickupFluid(@Nullable IFluidHandler source, @Nullable IFluidHandler destination,
                                            Filter filter, int limit, boolean simulate, boolean destinationLoaded) {
        if (source == null || source == destination) return stopped(Status.SOURCE_UNAVAILABLE);
        if (destinationLoaded && destination == null) return stopped(Status.DESTINATION_UNAVAILABLE);
        boolean eligible = false;
        for (IFluidTankProperties tank : source.getTankProperties()) {
            FluidStack contents = tank.getContents();
            if (contents == null || contents.amount <= 0 || !filter.allows(CourierTransfer.fluidId(contents.getFluid()))) continue;
            eligible = true;
            FluidStack shown = contents.copy();
            // Forge can target a variant, not a tank index. Do not request more than this tank shows.
            int requested = Math.min(shown.amount, limit);
            if (simulate) {
                int matched = fit(requested, amount -> previewFluidDrain(source, shown, amount),
                        amount -> destination.fill(new FluidStack(shown, amount), false));
                if (matched > 0) return picked(Cargo.ofFluid(new FluidStack(shown, matched)), limit, false);
                continue;
            }
            // Dispatch checks both ends, but an assigned bee fills its own cargo. The receiver may have become full.
            int preview = previewFluidDrain(source, shown, requested);
            if (preview == 0) continue;
            // Commit the same request that was simulated, even if the source is rate-limited.
            FluidStack taken = source.drain(new FluidStack(shown, requested), true);
            return picked(Cargo.ofFluid(taken), limit, taken != null && (!shown.isFluidEqual(taken) || taken.amount > preview));
        }
        // As before, an allowed but temporarily undrainable tank keeps the bee waiting.
        return stopped(eligible ? Status.DESTINATION_FULL : Status.SOURCE_EMPTY);
    }

    private static int previewFluidDrain(IFluidHandler source, FluidStack variant, int amount) {
        FluidStack drained = source.drain(new FluidStack(variant, amount), false);
        return variant.isFluidEqual(drained) ? clamp(drained.amount, amount) : 0;
    }

    private static PickupResult pickupEnergy(@Nullable IEnergyStorage source, @Nullable IEnergyStorage destination,
                                             int limit, boolean simulate, boolean destinationLoaded) {
        if (source == null || source == destination) return stopped(Status.SOURCE_UNAVAILABLE);
        if (destinationLoaded && destination == null) return stopped(Status.DESTINATION_UNAVAILABLE);
        int available = Math.min(source.getEnergyStored(), limit);
        if (available <= 0 || !source.canExtract()) return stopped(Status.SOURCE_EMPTY);
        int preview = clamp(source.extractEnergy(available, true), available);
        if (preview == 0) return stopped(Status.SOURCE_EMPTY);
        if (simulate) {
            // Upstream's FE work probe needs only a positive offer, not a matching smaller withdrawal.
            // The bee can carry the whole source packet and deliver it in parts.
            int accepted = clamp(destination.receiveEnergy(preview, true), preview);
            return accepted == 0 ? stopped(Status.DESTINATION_FULL) : picked(Cargo.ofEnergy(accepted), limit, false);
        }
        // An assigned bee fills its own cargo; the receiver may be full or accept only part on arrival.
        // Match the simulated request, not its returned amount (the source may be rate-limited).
        int taken = source.extractEnergy(available, false);
        return picked(Cargo.ofEnergy(taken), limit, taken > preview);
    }

    private static boolean sameItem(ItemStack expected, ItemStack actual) {
        return !actual.isEmpty() && ItemHandlerHelper.canItemStacksStack(expected, actual);
    }

    private static int fit(int request, IntUnaryOperator extract, IntUnaryOperator insert) {
        for (int attempt = 0; request > 0 && attempt < MAX_MATCH_ATTEMPTS; attempt++) {
            int extracted = clamp(extract.applyAsInt(request), request);
            if (extracted == 0) return 0;
            int accepted = clamp(insert.applyAsInt(extracted), extracted);
            if (accepted == request) return request;
            // An amount-dependent handler may refuse even a smaller request, so recheck both ends.
            request = accepted;
        }
        return 0;
    }

    /** Insert only at the given face. Always replace the carried payload with the returned remainder. */
    public static Cargo deposit(World world, Endpoint at, Cargo cargo, int limit) {
        if (cargo.isEmpty() || limit <= 0) return cargo;
        int amount = Math.min(limit, cargo.amount());
        switch (cargo.resource) {
            case ITEM: {
                IItemHandler handler = port(world, at, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY);
                if (handler == null) return cargo;
                ItemStack items = cargo.items();
                ItemStack remainder = ItemHandlerHelper.insertItem(handler, ItemHandlerHelper.copyStackWithSize(items, amount), false);
                int moved = amount - clamp(remainder.getCount(), amount);
                return moved == 0 ? cargo : Cargo.ofItems(ItemHandlerHelper.copyStackWithSize(items, items.getCount() - moved));
            }
            case FLUID: {
                IFluidHandler handler = port(world, at, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY);
                if (handler == null) return cargo;
                FluidStack fluid = cargo.fluid();
                int moved = clamp(handler.fill(new FluidStack(fluid, amount), true), amount);
                return moved == 0 ? cargo : Cargo.ofFluid(new FluidStack(fluid, fluid.amount - moved));
            }
            case ENERGY: {
                IEnergyStorage handler = port(world, at, CapabilityEnergy.ENERGY);
                if (handler == null) return cargo;
                int moved = clamp(handler.receiveEnergy(amount, false), amount);
                return moved == 0 ? cargo : Cargo.ofEnergy(cargo.energy() - moved);
            }
            default: throw new AssertionError(cargo.resource);
        }
    }

    private static boolean loaded(World world, BlockPos pos) {
        return !world.isRemote && !world.isOutsideBuildHeight(pos) && world.isBlockLoaded(pos);
    }

    @Nullable private static TileEntity loadedTile(World world, BlockPos pos) {
        if (!loaded(world, pos)) return null;
        Chunk chunk = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        // Unlike World#getTileEntity, do not provide a chunk or create an absent tile as a side effect.
        return chunk == null ? null : chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
    }

    @Nullable private static <T> T port(World world, Endpoint at, Capability<T> capability) {
        TileEntity tile = loadedTile(world, at.pos);
        if (tile == null || !safeToMarkDirty(world, at.pos)) return null;
        if (capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) {
            if (unopenedLoot(tile)) return null;
            if (tile instanceof TileEntityChest) {
                // Forge builds its chest wrapper by reading neighbouring block states without a load check.
                for (EnumFacing side : EnumFacing.HORIZONTALS) {
                    if (!loaded(world, at.pos.offset(side))) return null;
                }
            }
        }
        T handler = tile.getCapability(capability, at.side);
        if (handler instanceof VanillaDoubleChestItemHandler) {
            VanillaDoubleChestItemHandler chest = (VanillaDoubleChestItemHandler) handler;
            // Real insertion/extraction can mark both halves dirty. Don't use a stale cached half.
            if (!safeChestHalf(world, chest.getChest(true)) || !safeChestHalf(world, chest.getChest(false))) return null;
        }
        return handler;
    }

    private static boolean safeChestHalf(World world, @Nullable TileEntityChest chest) {
        return chest != null && loadedTile(world, chest.getPos()) == chest && !unopenedLoot(chest)
                && safeToMarkDirty(world, chest.getPos());
    }

    private static boolean unopenedLoot(TileEntity tile) {
        // Vanilla inventory reads (even simulated transfer) can otherwise materialize pending loot.
        return tile instanceof TileEntityLockableLoot && ((TileEntityLockableLoot) tile).getLootTable() != null;
    }

    private static boolean safeToMarkDirty(World world, BlockPos pos) {
        // A vanilla comparator up to two blocks away can read up to three more blocks away
        // (e.g. its input through a solid block, then the adjacent half of that input chest).
        if (world.isAreaLoaded(pos, 5)) return true;
        for (EnumFacing side : EnumFacing.HORIZONTALS) {
            BlockPos adjacent = pos.offset(side);
            if (!world.isBlockLoaded(adjacent)) continue;
            IBlockState state = world.getBlockState(adjacent);
            if (!safeComparator(world, adjacent, state)) return false;
            if (state.getBlock().isNormalCube(state, world, adjacent)) {
                // Forge checks the immediate neighbour but can read beyond it without a load check.
                BlockPos beyond = adjacent.offset(side);
                if (!world.isBlockLoaded(beyond) || !safeComparator(world, beyond, world.getBlockState(beyond))) return false;
            }
        }
        return true;
    }

    private static boolean safeComparator(World world, BlockPos pos, IBlockState state) {
        return !(state.getBlock() instanceof BlockRedstoneComparator) || world.isAreaLoaded(pos, 3);
    }

    private static boolean containsChestAt(@Nullable IItemHandler handler, BlockPos pos) {
        if (!(handler instanceof VanillaDoubleChestItemHandler)) return false;
        VanillaDoubleChestItemHandler chest = (VanillaDoubleChestItemHandler) handler;
        return chest.getChest(true).getPos().equals(pos) || chest.getChest(false).getPos().equals(pos);
    }

    private static int clamp(int amount, int limit) { return Math.max(0, Math.min(amount, limit)); }

    private static PickupResult stopped(Status status) { return new PickupResult(status, Cargo.EMPTY, false); }

    private static PickupResult picked(Cargo cargo, int limit, boolean recoveryOnly) {
        if (cargo.isEmpty()) return stopped(Status.SOURCE_EMPTY);
        if (recoveryOnly) return new PickupResult(Status.SOURCE_UNAVAILABLE, cargo, true);
        return new PickupResult(cargo.amount() == limit ? Status.SUCCESS : Status.PARTIAL, cargo, false);
    }

    public static final class PickupResult {
        public final Status status;
        public final Cargo cargo;
        /** The handler broke its simulation contract. Retain/return this cargo separately; do not deliver it as route work. */
        public final boolean recoveryOnly;

        private PickupResult(Status status, Cargo cargo, boolean recoveryOnly) {
            this.status = status;
            this.cargo = cargo;
            this.recoveryOnly = recoveryOnly;
        }
    }

    /** Public, immutable view of the port's existing single-payload save format. */
    public static final class Cargo {
        public static final Cargo EMPTY = new Cargo(null, new CourierCargo(ItemStack.EMPTY, null, 0));
        @Nullable private final Resource resource;
        private final CourierCargo data;

        private Cargo(@Nullable Resource resource, CourierCargo data) {
            this.resource = resource;
            this.data = data;
        }

        private static Cargo wrap(Resource resource, CourierCargo data) {
            return data.amount() == 0 ? EMPTY : new Cargo(resource, data);
        }

        private static Cargo ofItems(ItemStack items) { return wrap(Resource.ITEM, new CourierCargo(items, null, 0)); }
        private static Cargo ofFluid(@Nullable FluidStack fluid) { return wrap(Resource.FLUID, new CourierCargo(ItemStack.EMPTY, fluid, 0)); }
        private static Cargo ofEnergy(int energy) { return wrap(Resource.ENERGY, new CourierCargo(ItemStack.EMPTY, null, energy)); }

        @Nullable public Resource resource() { return resource; }
        public boolean isEmpty() { return data.amount() == 0; }
        public int amount() { return data.amount(); }
        public ItemStack items() { return data.items(); }
        @Nullable public FluidStack fluid() { return data.fluid(); }
        public int energy() { return data.energy(); }
        // Forge's fluid writer can put its live tag into the returned compound.
        public NBTTagCompound write() { return data.write().copy(); }
        public static Cargo read(NBTTagCompound tag, Resource resource) { return wrap(resource, CourierCargo.read(tag, resource)); }
    }
}
