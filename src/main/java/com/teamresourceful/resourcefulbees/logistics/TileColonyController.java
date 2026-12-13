package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Server-owned routes and upgrade slots. The Forge recovery slot is not a public capability. */
public final class TileColonyController extends TileEntity implements ITickable {
    public static final int RADIUS_SLOT = 0, ROUTES_SLOT = 1, BEES_SLOT = 2, SLOT_COUNT = 3, MAX_UPGRADES = 4;
    private static final int[] RADIUS = {16, 32, 40, 48, 64};
    private static final int[] CAPACITY = {2, 4, 8, 12, 16};
    private static final String RECOVERY = "InstantRecovery";

    private final Map<UUID, CourierRoute> routes = new LinkedHashMap<>();
    private final Map<UUID, CourierRoute> pending = new LinkedHashMap<>();
    private final CourierRouteScheduler scheduler = new CourierRouteScheduler();
    private final UpgradeInventory upgrades = new UpgradeInventory();
    private final CourierRoster couriers = new CourierRoster(this);
    private UUID colonyId = UUID.randomUUID();
    private long routeRevision;
    private int interval = CourierRouteScheduler.DEFAULT_INTERVAL;
    private int itemLimit = CourierRouteScheduler.DEFAULT_ITEM_LIMIT;
    private int fluidLimit = CourierRouteScheduler.DEFAULT_FLUID_LIMIT;
    private int energyLimit = CourierRouteScheduler.DEFAULT_ENERGY_LIMIT;
    @Nullable private Recovery recovery;
    private long nextRecovery;

    public UUID colonyId() { return colonyId; }
    public long routeRevision() { return routeRevision; }
    public Map<UUID, CourierRoute> routes() { return Collections.unmodifiableMap(routes); }
    public boolean isPending(UUID id) { return pending.containsKey(id); }
    public UpgradeInventory upgrades() { return upgrades; }
    public CourierRoster couriers() { return couriers; }
    int courierInterval() { return interval; }
    public int radius() { return RADIUS[upgradeCount(RADIUS_SLOT)]; }
    public int maxRoutes() { return CAPACITY[upgradeCount(ROUTES_SLOT)]; }
    public int maxBees() { return CAPACITY[upgradeCount(BEES_SLOT)]; }
    public boolean hasRecovery() { return recovery != null; }

    private int upgradeCount(int slot) { return Math.min(MAX_UPGRADES, upgrades.getStackInSlot(slot).getCount()); }

    public boolean withinRange(BlockPos target) { return pos.distanceSq(target) <= (double) radius() * radius(); }
    public boolean withinRange(CourierRoute route) { return withinRange(route, radius()); }

    private boolean withinRange(CourierRoute route, int range) {
        double squared = (double) range * range;
        return pos.distanceSq(route.source.pos) <= squared && pos.distanceSq(route.destination.pos) <= squared;
    }

    public boolean addRoute(CourierRoute route) {
        if (!withinRange(route) || routes.containsKey(route.id) || routes.size() >= maxRoutes()) return false;
        routes.put(route.id, route);
        routesChanged();
        return true;
    }

    public boolean removeRoute(UUID id) {
        if (pending.containsKey(id) || couriers.isActive(id) || routes.remove(id) == null) return false;
        routesChanged();
        return true;
    }

    public boolean updateRoute(CourierRoute next) {
        CourierRoute current = routes.get(next.id);
        if (current == null || pending.containsKey(next.id) || !withinRange(next)
                || !current.source.equals(next.source) || !current.destination.equals(next.destination)) return false;
        if (couriers.isActive(next.id) && (!next.enabled || next.execution != Execution.COURIER || current.resource != next.resource)) return false;
        if (!next.equals(current)) {
            routes.put(next.id, next);
            routesChanged();
        }
        return true;
    }

    public boolean queueEndpoint(UUID id, Endpoint endpoint, boolean source) {
        CourierRoute current = routes.get(id);
        if (current == null || pending.containsKey(id) || !withinRange(endpoint.pos)) return false;
        Endpoint from = source ? endpoint : current.source, to = source ? current.destination : endpoint;
        if (from.equals(to)) return false;
        pending.put(id, current.withEndpoints(from, to));
        routesChanged();
        return true;
    }

    private void applyPending() {
        for (Iterator<Map.Entry<UUID, CourierRoute>> it = pending.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, CourierRoute> entry = it.next();
            if (!routes.containsKey(entry.getKey()) || !withinRange(entry.getValue()) || !couriers.readyForEdit(entry.getKey())) continue;
            routes.put(entry.getKey(), entry.getValue());
            it.remove();
            couriers.finishEdit(entry.getKey());
            routesChanged();
        }
    }

    private void routesChanged() { ++routeRevision; markDirty(); }

    @Override public void update() {
        if (!(world instanceof WorldServer) || world.getBlockState(pos).getBlock() != ColonyContent.CONTROLLER) return;
        WorldServer server = (WorldServer) world;
        couriers.tick(server);
        applyPending();
        long now = server.getTotalWorldTime();
        boolean instantReady = recovery == null;
        if (!instantReady && now >= nextRecovery) {
            nextRecovery = now + interval;
            retryRecovery(server);
        }
        couriers.wakeForWork(server, routes.values());
        scheduler.tick(routes.values(), now, route -> withinRange(route) && !isPending(route.id)
                        && (route.execution == Execution.INSTANT ? instantReady : couriers.findCourier(server, route) != null),
                route -> { if (route.execution == Execution.INSTANT) transfer(server, route); else couriers.assign(server, route); });
        couriers.tickRecruitment(server);
    }

    private void transfer(WorldServer server, CourierRoute route) {
        final int limit;
        switch (route.resource) {
            case ITEM: limit = itemLimit; break;
            case FLUID: limit = fluidLimit; break;
            case ENERGY: limit = energyLimit; break;
            default: throw new AssertionError(route.resource);
        }
        CourierTransfer.Result result = CourierTransfer.instant(server, route, limit);
        if (result.needsRecovery()) {
            recovery = new Recovery(server.provider.getDimension(), route, CourierCargo.recovery(result));
            nextRecovery = server.getTotalWorldTime() + interval;
            markDirty();
        }
    }

    private void retryRecovery(WorldServer server) {
        Recovery held = Objects.requireNonNull(recovery);
        if (held.dimension != server.provider.getDimension()) return;
        CourierCargo left = held.cargo;
        // Return the originally rejected quantity if possible. Otherwise finish the original delivery;
        // edits/removal of the route never redirect cargo that was already withdrawn.
        if (withinRange(held.route.source.pos)) left = CourierTransfer.deposit(server, held.route.source, held.route.resource, left);
        if (left.amount() > 0 && withinRange(held.route.destination.pos)) {
            left = CourierTransfer.deposit(server, held.route.destination, held.route.resource, left);
        }
        if (left.amount() != held.cargo.amount()) {
            recovery = left.amount() == 0 ? null : new Recovery(held.dimension, held.route, left);
            markDirty();
        }
    }

    public int requiredUpgrades(int slot) {
        for (int count = 0; count < MAX_UPGRADES; ++count) if (supportsTier(slot, count)) return count;
        return MAX_UPGRADES;
    }

    private boolean supportsTier(int slot, int count) {
        if (slot == ROUTES_SLOT) return routes.size() <= CAPACITY[count];
        if (slot == BEES_SLOT) return couriers.memberCount() <= CAPACITY[count] && couriers.storedCount() <= CAPACITY[count];
        if (slot != RADIUS_SLOT) return false;
        int range = RADIUS[count];
        return routes.values().stream().allMatch(route -> withinRange(route, range))
                && pending.values().stream().allMatch(route -> withinRange(route, range));
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setUniqueId("ColonyId", colonyId);
        tag.setTag("Upgrades", upgrades.serializeNBT());
        tag.setTag("Couriers", couriers.write());
        tag.setInteger("TransferInterval", interval);
        tag.setInteger("TransferLimit", itemLimit);
        tag.setInteger("FluidTransferLimit", fluidLimit);
        tag.setInteger("EnergyTransferLimit", energyLimit);
        tag.setTag("Routes", writeRoutes(routes));
        tag.setTag("PendingRouteUpdates", writeRoutes(pending));
        if (recovery != null) tag.setTag(RECOVERY, recovery.write());
        return tag;
    }

    ItemStack recoveryDrop() {
        ItemStack stack = new ItemStack(ColonyContent.CONTROLLER);
        if (recovery != null) {
            NBTTagCompound stored = new NBTTagCompound();
            stored.setTag(RECOVERY, recovery.write());
            stack.setTagInfo("BlockEntityTag", stored);
        }
        return stack;
    }

    private static NBTTagList writeRoutes(Map<UUID, CourierRoute> entries) {
        NBTTagList list = new NBTTagList();
        entries.values().forEach(route -> list.appendTag(route.write()));
        return list;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        if (tag.hasUniqueId("ColonyId")) colonyId = tag.getUniqueId("ColonyId");
        upgrades.deserializeNBT(tag.getCompoundTag("Upgrades"));
        interval = positive(tag, "TransferInterval", CourierRouteScheduler.DEFAULT_INTERVAL);
        itemLimit = positive(tag, "TransferLimit", CourierRouteScheduler.DEFAULT_ITEM_LIMIT);
        fluidLimit = tag.hasKey("FluidTransferLimit", NBT.TAG_INT) ? Math.max(1, tag.getInteger("FluidTransferLimit")) : CourierRouteScheduler.DEFAULT_FLUID_LIMIT;
        energyLimit = tag.hasKey("EnergyTransferLimit", NBT.TAG_INT) ? Math.max(1, tag.getInteger("EnergyTransferLimit")) : CourierRouteScheduler.DEFAULT_ENERGY_LIMIT;
        scheduler.setInterval(interval);
        scheduler.reset();
        readRoutes(tag.getTagList("Routes", NBT.TAG_COMPOUND), routes, false);
        readRoutes(tag.getTagList("PendingRouteUpdates", NBT.TAG_COMPOUND), pending, true);
        couriers.read(tag.getCompoundTag("Couriers"));
        recovery = Recovery.read(tag.getCompoundTag(RECOVERY));
        nextRecovery = 0;
        ++routeRevision;
    }

    private static int positive(NBTTagCompound tag, String key, int fallback) {
        int value = tag.getInteger(key);
        return value > 0 ? value : fallback;
    }

    private void readRoutes(NBTTagList list, Map<UUID, CourierRoute> output, boolean edits) {
        output.clear();
        for (int i = 0; i < list.tagCount() && output.size() < CAPACITY[CAPACITY.length - 1]; ++i) {
            try {
                CourierRoute route = CourierRoute.read(list.getCompoundTagAt(i));
                CourierRoute prior = routes.get(route.id);
                boolean sameSettings = prior != null && prior.resource == route.resource && prior.execution == route.execution
                        && prior.enabled == route.enabled && prior.priority == route.priority && prior.filter.equals(route.filter);
                if (withinRange(route) && (!edits || sameSettings)) output.putIfAbsent(route.id, route);
            } catch (IllegalArgumentException ignored) { /* Don't invent endpoints or discard intact routes. */ }
        }
    }

    public final class UpgradeInventory extends ItemStackHandler {
        private UpgradeInventory() { super(SLOT_COUNT); }
        @Override public int getSlotLimit(int slot) { return MAX_UPGRADES; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return stack.getItem() == ColonyContent.upgrade(slot); }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return stack.isEmpty() || isItemValid(slot, stack) ? super.insertItem(slot, stack, simulate) : stack;
        }
        @Override protected void onContentsChanged(int slot) { markDirty(); }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            int allowed = Math.max(0, Math.min(amount, upgradeCount(slot) - requiredUpgrades(slot)));
            return allowed == 0 ? ItemStack.EMPTY : super.extractItem(slot, allowed, simulate);
        }
        @Override public void deserializeNBT(NBTTagCompound tag) {
            for (int slot = 0; slot < SLOT_COUNT; ++slot) stacks.set(slot, ItemStack.EMPTY);
            NBTTagList items = tag.getTagList("Items", NBT.TAG_COMPOUND);
            for (int i = 0; i < items.tagCount(); ++i) {
                NBTTagCompound entry = items.getCompoundTagAt(i);
                int slot = entry.getInteger("Slot");
                ItemStack stack = new ItemStack(entry);
                if (slot >= 0 && slot < SLOT_COUNT && !stack.isEmpty() && isItemValid(slot, stack)) {
                    stack.setCount(Math.min(MAX_UPGRADES, stack.getCount()));
                    stacks.set(slot, stack);
                }
            }
        }
    }

    private static final class Recovery {
        final int dimension;
        final CourierRoute route;
        final CourierCargo cargo;

        Recovery(int dimension, CourierRoute route, CourierCargo cargo) {
            this.dimension = dimension;
            this.route = route;
            this.cargo = cargo;
        }

        NBTTagCompound write() {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setInteger("Dimension", dimension);
            tag.setTag("Route", route.write());
            tag.setTag("Cargo", cargo.write());
            return tag;
        }

        @Nullable static Recovery read(NBTTagCompound tag) {
            if (!tag.hasKey("Dimension", NBT.TAG_INT) || !tag.hasKey("Route", NBT.TAG_COMPOUND)) return null;
            try {
                CourierRoute route = CourierRoute.read(tag.getCompoundTag("Route"));
                CourierCargo cargo = CourierCargo.read(tag.getCompoundTag("Cargo"), route.resource);
                return cargo.amount() > 0 ? new Recovery(tag.getInteger("Dimension"), route, cargo) : null;
            } catch (IllegalArgumentException invalid) { return null; }
        }
    }
}
