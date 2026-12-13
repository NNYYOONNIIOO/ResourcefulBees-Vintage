package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.items.SlotItemHandler;

import javax.annotation.Nullable;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

public final class ContainerColonyController extends Container {
    public static final int OVERVIEW = 0, ROUTES = 1, COURIERS = 2, UPGRADES = 3;
    public static final int INVENTORY_START = TileColonyController.SLOT_COUNT;
    public static final int OFFHAND_SWAP_SLOT = 40; // InventoryPlayer: 36 main + 4 armor, then offhand
    private final TileColonyController colony;
    private final EntityPlayer player;
    private final int[] originalY = new int[INVENTORY_START + 36];
    private int tab;
    private boolean applyingOffhandSwap;
    private int lastTiers = -1;
    private long lastRevision = Long.MIN_VALUE;
    private List<CourierSnapshot> lastCouriers = Collections.emptyList();
    private ColonyNetwork.View view = new ColonyNetwork.View(16, 2, 2, 0, 0, Collections.emptyList(), Collections.emptyList());

    public ContainerColonyController(InventoryPlayer inventory, TileColonyController colony) {
        this.player = inventory.player;
        this.colony = colony;
        for (int i = 0; i < INVENTORY_START; ++i) {
            final int upgrade = i;
            add(new SlotItemHandler(colony.upgrades(), i, 62 + i * 57, 183) {
                @Override public boolean isEnabled() { return upgradesVisible(); }
                @Override public boolean canTakeStack(EntityPlayer player) { return upgradesVisible() && !extractUpgrades(upgrade, 1, true).isEmpty(); }
                @Override public ItemStack decrStackSize(int amount) { return extractUpgrades(upgrade, amount, false); }
                @Override public boolean isItemValid(ItemStack stack) { return upgradesVisible() && colony.upgrades().isItemValid(upgrade, stack); }
                @Override public int getItemStackLimit(ItemStack stack) { return Math.min(getSlotStackLimit(), stack.getMaxStackSize()); }
                @Override public void onSlotChanged() { if (!player.world.isRemote) colony.markDirty(); }
            });
        }
        for (int i = 0; i < 36; ++i) {
            int slot = i < 27 ? i + 9 : i - 27;
            add(new Slot(inventory, slot, 47 + 18 * (i % 9), i < 27 ? 216 + 18 * (i / 9) : 274) {
                @Override public boolean isEnabled() { return upgradesVisible(); }
            });
        }
    }

    private void add(Slot slot) { originalY[inventorySlots.size()] = slot.yPos; addSlotToContainer(slot); }

    public void layoutSlots(int offset) {
        for (int i = 0; i < inventorySlots.size(); ++i) inventorySlots.get(i).yPos = originalY[i] + offset;
    }

    public int tab() { return tab; }
    public boolean upgradesVisible() { return tab == UPGRADES; }
    public void selectTab(int tab) {
        if (tab < OVERVIEW || tab > UPGRADES || this.tab == tab) return;
        resetDrag();
        this.tab = tab;
    }
    public ColonyNetwork.View view() { return view; }
    public void receiveView(ColonyNetwork.View view) { if (player.world.isRemote) this.view = view; }

    @Override public boolean canInteractWith(EntityPlayer player) {
        return !colony.isInvalid() && player.world == colony.getWorld() && player.world.isBlockLoaded(colony.getPos())
                && player.world.getTileEntity(colony.getPos()) == colony && player.getDistanceSqToCenter(colony.getPos()) <= 64.0;
    }

    @Override public void detectAndSendChanges() {
        super.detectAndSendChanges();
        if (!(player instanceof EntityPlayerMP) || player.openContainer != this || !canInteractWith(player)) return;
        int tiers = (colony.radius() << 20) | (colony.maxRoutes() << 15) | (colony.maxBees() << 10)
                | (colony.couriers().memberCount() << 5) | colony.couriers().storedCount();
        List<CourierSnapshot> couriers = colony.couriers().snapshots((WorldServer) player.world);
        if (lastRevision == colony.routeRevision() && lastTiers == tiers && lastCouriers.equals(couriers)) return;
        ColonyNetwork.syncView((EntityPlayerMP) player, windowId, colony, couriers);
        lastCouriers = couriers;
        lastRevision = colony.routeRevision();
        lastTiers = tiers;
    }

    public void action(EntityPlayerMP player, ColonyNetwork.Action action, @Nullable UUID routeId, int value) {
        if (player.openContainer != this || !canInteractWith(player)) return;
        if (action == ColonyNetwork.Action.TAB) { selectTab(value); return; }
        if (tab != ROUTES || routeId == null) return;
        CourierRoute route = colony.routes().get(routeId);
        if (route == null) return;
        switch (action) {
            case ENABLED:
                if (value == 0 || value == 1) colony.updateRoute(route.withSettings(route.resource, value == 1, route.priority, route.execution, route.filter));
                break;
            case PRIORITY:
                if (value >= 0 && value <= 100) colony.updateRoute(route.withSettings(route.resource, route.enabled, value, route.execution, route.filter));
                break;
            case DELETE: colony.removeRoute(routeId); break;
            case EDIT_SOURCE:
            case EDIT_DESTINATION:
                DipperLogistics.beginEdit(player, colony, routeId, action == ColonyNetwork.Action.EDIT_SOURCE);
                player.closeScreen();
                break;
            default: break;
        }
    }

    public void schedule(EntityPlayerMP player, UUID bee, boolean manual, @Nullable UUID route) {
        if (player.openContainer == this && tab == COURIERS && canInteractWith(player)) colony.couriers().setScheduling(bee, manual, route);
    }

    private ItemStack extractUpgrades(int slot, int amount, boolean simulate) {
        if (player.world.isRemote) {
            amount = Math.min(amount, colony.upgrades().getStackInSlot(slot).getCount() - view.requiredUpgrades(slot));
        }
        return amount <= 0 ? ItemStack.EMPTY : colony.upgrades().extractItem(slot, amount, simulate);
    }

    @Override public ItemStack slotClick(int slotId, int dragType, ClickType type, EntityPlayer player) {
        if (applyingOffhandSwap) return ItemStack.EMPTY; // Forge drop events can call back into this window.
        if (type == ClickType.SWAP && dragType == OFFHAND_SWAP_SLOT) {
            // windowClick calls this on the client as well. Do not predict outside the window's synchronized slots.
            if (player instanceof EntityPlayerMP && !player.world.isRemote) swapOffhand(slotId, (EntityPlayerMP) player);
            return ItemStack.EMPTY; // the vanilla SWAP transaction result, not a stack supplied by the client
        }
        if (!upgradesVisible() || !canInteractWith(player) || slotId >= inventorySlots.size()
                || (slotId < -1 && slotId != -999) || (type == ClickType.SWAP && (slotId < 0 || dragType < 0 || dragType > 8))) return ItemStack.EMPTY;
        if (slotId >= 0 && slotId < INVENTORY_START) {
            ItemStack installed = colony.upgrades().getStackInSlot(slotId);
            ItemStack carried = player.inventory.getItemStack();
            boolean matches = !carried.isEmpty() && ItemStack.areItemsEqual(installed, carried) && ItemStack.areItemStackTagsEqual(installed, carried);
            // Vanilla's number-key swap and mismatching cursor replacements skip decrStackSize.
            boolean replaces = type == ClickType.SWAP || (type == ClickType.PICKUP && !carried.isEmpty() && !matches);
            if (replaces && !installed.isEmpty() && extractUpgrades(slotId, installed.getCount(), true).getCount() < installed.getCount()) {
                return ItemStack.EMPTY;
            }
            // A locked tier still accepts matching upgrades; vanilla requires canTakeStack even to add.
            if (type == ClickType.PICKUP && matches && (dragType == 0 || dragType == 1) && extractUpgrades(slotId, 1, true).isEmpty()) {
                ItemStack original = installed.copy();
                ItemStack offered = carried.copy();
                if (dragType == 1) offered.setCount(1);
                carried.shrink(offered.getCount() - colony.upgrades().insertItem(slotId, offered, false).getCount());
                return original;
            }
        }
        return super.slotClick(slotId, dragType, type, player);
    }

    private void swapOffhand(int slotId, EntityPlayerMP actor) {
        // All 39 slots created by this menu share the Upgrades gate. Slot.isEnabled() is client-only in 1.12.
        if (actor != player || actor.openContainer != this || actor.connection == null || actor.isSpectator()
                || !upgradesVisible() || !canInteractWith(actor) || !getCanCraft(actor)
                || !actor.inventory.getItemStack().isEmpty()
                || slotId < 0 || slotId >= originalY.length || slotId >= inventorySlots.size()) return;
        Slot target = inventorySlots.get(slotId);
        ItemStack installed = target.getStack();
        if (slotId < INVENTORY_START && !installed.isEmpty()
                && extractUpgrades(slotId, installed.getCount(), true).getCount() < installed.getCount()) return;
        BitSet changed;
        applyingOffhandSwap = true;
        try {
            changed = exchangeOffhand(actor.inventory, target, overflow -> dropOffhandOverflow(actor, overflow));
        } finally {
            applyingOffhandSwap = false;
        }
        if (changed == null) return;
        // A successful vanilla ClickWindow normally assumes prediction. Sync every changed inventory index
        // even if the window closes, and address the controller slot by the actual window when applicable.
        changed.stream().forEach(index -> actor.connection.sendPacket(
                new SPacketSetSlot(-2, index, actor.inventory.getStackInSlot(index))));
        if (slotId < INVENTORY_START) actor.connection.sendPacket(new SPacketSetSlot(windowId, slotId, target.getStack()));
    }

    private static boolean dropOffhandOverflow(EntityPlayerMP actor, ItemStack overflow) {
        // The normal Forge toss posts ItemTossEvent but ignores a failed World.spawnEntity.
        // Do not interfere with an enclosing drop capture; commit only on actual world admission.
        if (actor.captureDrops) return false;
        EntityItem dropped = ForgeHooks.onPlayerTossEvent(actor, overflow, false);
        return dropped != null && dropped.isAddedToWorld();
    }

    /** Returns the changed raw inventory indices, or null with all slots unchanged.
     * The authoritative caller must accept the overflow into the world before returning true. */
    @Nullable static BitSet exchangeOffhand(InventoryPlayer inventory, Slot target, Predicate<ItemStack> dropOverflow) {
        int targetIndex = target.inventory == inventory ? target.getSlotIndex() : -1;
        if (target.inventory == inventory && (targetIndex < 0 || targetIndex >= inventory.mainInventory.size())) return null;
        ItemStack offhand = inventory.getStackInSlot(OFFHAND_SWAP_SLOT), installed = target.getStack();
        if (offhand.isEmpty() && installed.isEmpty()) return null;
        if (!installed.isEmpty() && !target.canTakeStack(inventory.player)) return null;
        if (!offhand.isEmpty() && !target.isItemValid(offhand)) return null;
        int limit = offhand.isEmpty() ? 0 : Math.min(target.getItemStackLimit(offhand), offhand.getMaxStackSize());
        if (limit <= 0 && !offhand.isEmpty()) return null;

        BitSet changed = new BitSet();
        ItemStack nextSlot = offhand, nextHand = installed;
        InventoryPlayer staged = null;
        if (offhand.getCount() > limit) {
            nextHand = offhand.copy();
            nextSlot = nextHand.splitStack(limit);
            if (!installed.isEmpty()) {
                // Keep the hand remainder and plan placement of the displaced stack before touching live slots.
                staged = new InventoryPlayer(inventory.player);
                staged.copyInventory(inventory);
                staged.setInventorySlotContents(OFFHAND_SWAP_SLOT, nextHand);
                if (targetIndex >= 0) staged.setInventorySlotContents(targetIndex, nextSlot);
                ItemStack overflow = installed.copy();
                stowDisplaced(staged, overflow, changed);
                if (!overflow.isEmpty() && !dropOverflow.test(overflow)) return null;
                nextHand = staged.getStackInSlot(OFFHAND_SWAP_SLOT);
                if (targetIndex >= 0) nextSlot = staged.getStackInSlot(targetIndex);
            }
        } else if (installed.getCount() > Math.min(inventory.getInventoryStackLimit(), installed.getMaxStackSize())) {
            return null;
        }

        target.putStack(nextSlot);
        inventory.setInventorySlotContents(OFFHAND_SWAP_SLOT, nextHand);
        if (!installed.isEmpty()) target.onTake(inventory.player, installed);
        if (staged != null) {
            for (int index = changed.nextSetBit(0); index >= 0; index = changed.nextSetBit(index + 1)) {
                if (index != OFFHAND_SWAP_SLOT && index != targetIndex) {
                    inventory.setInventorySlotContents(index, staged.getStackInSlot(index));
                }
            }
        }
        inventory.markDirty();
        changed.set(OFFHAND_SWAP_SLOT);
        if (targetIndex >= 0) changed.set(targetIndex);
        return changed;
    }

    private static void stowDisplaced(InventoryPlayer staged, ItemStack remaining, BitSet changed) {
        while (!remaining.isEmpty()) {
            int index = staged.storeItemStack(remaining); // vanilla merge order: selected, offhand, main inventory
            if (index < 0) index = staged.getFirstEmptyStack();
            // Preserve the remainder for the toss; armor and creative voiding are not destinations.
            if (index < 0 || (index >= staged.mainInventory.size() && index != OFFHAND_SWAP_SLOT)) return;
            ItemStack stored = staged.getStackInSlot(index);
            int space = Math.min(staged.getInventoryStackLimit(), remaining.getMaxStackSize()) - stored.getCount();
            if (space <= 0) return;
            int count = Math.min(space, remaining.getCount());
            if (stored.isEmpty()) staged.setInventorySlotContents(index, remaining.splitStack(count));
            else {
                // InventoryPlayer.copyInventory copies slot references, not the ItemStacks.
                ItemStack merged = stored.copy();
                merged.grow(count);
                staged.setInventorySlotContents(index, merged);
                remaining.shrink(count);
            }
            changed.set(index);
        }
    }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int slotId) {
        if (!upgradesVisible() || !canInteractWith(player) || slotId < 0 || slotId >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = inventorySlots.get(slotId);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack original = stack.copy();
        if (slotId < INVENTORY_START) {
            // Forge may return its live stack for a full simulated extraction; merging mutates the argument.
            ItemStack extractable = extractUpgrades(slotId, stack.getCount(), true).copy();
            int before = extractable.getCount();
            if (before == 0 || !mergeItemStack(extractable, INVENTORY_START, inventorySlots.size(), true)) return ItemStack.EMPTY;
            extractUpgrades(slotId, before - extractable.getCount(), false);
        } else {
            int target = 0;
            while (target < INVENTORY_START && stack.getItem() != ColonyContent.upgrade(target)) ++target;
            if (target >= INVENTORY_START) return ItemStack.EMPTY;
            ItemStack left = colony.upgrades().insertItem(target, stack.copy(), false);
            if (left.getCount() == stack.getCount()) return ItemStack.EMPTY;
            slot.putStack(left);
        }
        return original;
    }
}
