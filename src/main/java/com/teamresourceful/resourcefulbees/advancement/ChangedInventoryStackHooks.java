package com.teamresourceful.resourcefulbees.advancement;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Private logical-server state. Never read or write the native packet/listener comparison cache. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class ChangedInventoryStackHooks {
    private static final int RAW_SLOTS = 41;
    // The actual InventoryPlayer uses Object identity; entities compare equal by numeric entity ID.
    // Do not key on the entity, or retain it via a strong reference to the inventory or menu.
    private static final Map<InventoryPlayer, State> STATES = new WeakHashMap<>();

    private ChangedInventoryStackHooks() {}

    public static Pass begin(Container menu, List<IContainerListener> listeners) {
        EntityPlayerMP player = null;
        for (IContainerListener listener : listeners) {
            if (listener instanceof EntityPlayerMP && ((EntityPlayerMP) listener).openContainer == menu) {
                if (player != null) return null; // Stock/FFD views are per player. No ambiguous ownership.
                player = (EntityPlayerMP) listener;
            }
        }
        InventoryPlayer inventory = player == null ? null : ownedInventory(player);
        if (inventory == null) return null;
        long owned = ownedSlots(menu, inventory);
        if (owned == 0L) return null;
        State state = STATES.computeIfAbsent(inventory, ignored -> new State());
        View view = state.view(menu, menu == player.inventoryContainer);
        state.depth++;
        return new Pass(player, inventory, menu, state, view, owned);
    }

    public static ItemStack read(Slot slot, Pass pass) {
        ItemStack stack = slot.getStack(); // The original virtual read, exactly once, even on the client.
        if (pass == null || pass.player.openContainer != pass.menu || pass.player.inventory != pass.inventory
                || !pass.state.isCurrent(pass.view)) return stack;
        int index = rawSlot(slot, pass.inventory);
        if (index < 0 || (pass.owned & (1L << index)) == 0L) return stack;
        ItemStack previous = pass.view.seen[index];
        // Seen EMPTY is not the same as an unmapped/unseen slot at close.
        if (previous == null || !ItemStack.areItemStacksEqual(previous, stack)) {
            ItemStack snapshot = stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
            pass.view.seen[index] = snapshot;
            if (!snapshot.isEmpty()) pass.state.pending.addLast(snapshot);
        }
        return stack;
    }

    public static void end(Pass pass, boolean completed) {
        if (pass == null) return;
        State state = pass.state;
        // Keep last observed comparands (as in the native pass), but do not grant a failed invocation's
        // snapshots. A caught nested failure must not discard the enclosing invocation's earlier observations.
        if (!completed) while (state.pending.size() > pass.checkpoint) state.pending.removeLast();
        if (--state.depth != 0 || state.delivering || state.pending.isEmpty()) return;
        state.delivering = true;
        try {
            while (!state.pending.isEmpty()) {
                ChangedInventoryStackTrigger.INSTANCE.fire(pass.player.getAdvancements(), state.pending.removeFirst());
            }
        } finally {
            state.pending.clear();
            state.delivering = false;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClose(PlayerContainerEvent.Close event) {
        if (!(event.getEntityPlayer() instanceof EntityPlayerMP)) return;
        EntityPlayerMP player = (EntityPlayerMP) event.getEntityPlayer();
        Container closing = event.getContainer();
        if (player.openContainer != closing || player.inventoryContainer == closing) return;
        InventoryPlayer inventory = ownedInventory(player);
        if (inventory == null) return;
        State state = STATES.get(inventory);
        if (state == null || state.open == null || !state.open.is(closing)) return;
        // Forge has not switched openContainer yet. Keep the closing menu's comparands for
        // later Close subscribers that poll it; a different mapped menu replaces the view.
        View base = state.view(player.inventoryContainer, true);
        long shared = ownedSlots(player.inventoryContainer, inventory) & ownedSlots(closing, inventory);
        for (int i = 0; i < RAW_SLOTS; i++) {
            if ((shared & (1L << i)) != 0L && state.open.seen[i] != null) base.seen[i] = state.open.seen[i];
        }
    }

    private static InventoryPlayer ownedInventory(EntityPlayerMP player) {
        InventoryPlayer inventory = player.inventory;
        return inventory != null && inventory.getClass() == InventoryPlayer.class
                && inventory.player == player && inventory.getSizeInventory() == RAW_SLOTS ? inventory : null;
    }

    private static long ownedSlots(Container menu, InventoryPlayer inventory) {
        long seen = 0L, aliases = 0L;
        for (Slot slot : menu.inventorySlots) {
            int index = rawSlot(slot, inventory);
            if (index < 0) continue;
            long bit = 1L << index;
            aliases |= seen & bit;
            seen |= bit;
        }
        return seen & ~aliases;
    }

    private static int rawSlot(Slot slot, InventoryPlayer inventory) {
        if (inventory == null || slot.inventory != inventory || slot instanceof SlotCrafting) return -1;
        int raw = slot.getSlotIndex();
        return raw >= 0 && raw < RAW_SLOTS ? raw : -1;
    }

    // The invocation owns this strongly only until the native method exits (including exceptions).
    public static final class Pass {
        private final EntityPlayerMP player;
        private final InventoryPlayer inventory;
        private final Container menu;
        private final State state;
        private final View view;
        private final long owned;
        private final int checkpoint;

        private Pass(EntityPlayerMP player, InventoryPlayer inventory, Container menu, State state, View view, long owned) {
            this.player = player;
            this.inventory = inventory;
            this.menu = menu;
            this.state = state;
            this.view = view;
            this.owned = owned;
            this.checkpoint = state.pending.size();
        }
    }

    private static final class State {
        private final ArrayDeque<ItemStack> pending = new ArrayDeque<>();
        private View base;
        private View open;
        private int depth;
        private boolean delivering;

        private View view(Container menu, boolean isBase) {
            View view = isBase ? base : open;
            if (view != null && view.is(menu)) return view;
            view = new View(menu);
            if (isBase) base = view;
            else open = view;
            return view;
        }

        private boolean isCurrent(View view) { return base == view || open == view; }
    }

    private static final class View {
        private final WeakReference<Container> menu;
        private final ItemStack[] seen = new ItemStack[RAW_SLOTS];

        private View(Container menu) { this.menu = new WeakReference<>(menu); }
        private boolean is(Container source) { return menu.get() == source; }
    }
}
