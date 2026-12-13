package com.teamresourceful.resourcefulbees.breeder;

import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;

public final class TileBreeder extends TileEntity implements ITickable {
    public static final int ROWS = 2;
    public static final int OUTPUT_START = 11;
    public static final int SLOTS = 29;
    private final Inventory inventory = new Inventory();
    private final BreederRecipes.Recipe[] cached = new BreederRecipes.Recipe[ROWS];
    private final int[] elapsed = new int[ROWS];
    private final int[] end = new int[ROWS];
    private boolean firstTick = true;
    private boolean committing;

    public static int start(int row) { return 1 + row * 5; }
    public ItemStackHandler items() { return inventory; }
    public int elapsed(int row) { return elapsed[row]; }
    public int end(int row) { return end[row]; }
    public NBTTagCompound inventoryTag() { return inventory.serializeNBT(); }
    public boolean hasItems() {
        for (int i = 0; i < SLOTS; i++) if (!inventory.getStackInSlot(i).isEmpty()) return true;
        return false;
    }

    @Override public void update() {
        if (world == null || world.isRemote) return;
        if (firstTick) {
            // Use the current recipes even if a slot change warmed the cache before the first tick.
            refreshRecipes();
            firstTick = false;
        }
        boolean changed = false;
        for (int row = 0; row < ROWS; row++) {
            if (cached[row] == null) {
                if (elapsed[row] != 0 || end[row] != 0) changed = true;
                elapsed[row] = end[row] = 0;
                continue;
            }
            changed = true;
            if (++elapsed[row] >= end[row]) {
                elapsed[row] = 0;
                process(row, cached[row]);
            }
        }
        if (changed) markDirty();
    }

    private void refreshRecipes() {
        for (int row = 0; row < ROWS; row++) {
            int start = start(row);
            cached[row] = BreederRecipes.find(stack(start), stack(start + 1), stack(start + 2), stack(start + 3), stack(start + 4));
        }
        refreshTimes();
    }

    private void refreshTimes() {
        ItemStack upgrade = stack(0);
        int count = upgrade.getItem() == BreederContent.TIME_UPGRADE ? Math.min(8, upgrade.getCount()) : 0;
        for (int row = 0; row < ROWS; row++) {
            if (cached[row] != null) end[row] = (int) Math.round(cached[row].time * (1D - count * .1D));
        }
    }

    private ItemStack stack(int slot) { return inventory.getStackInSlot(slot); }

    private void process(int row, BreederRecipes.Recipe recipe) {
        BreederRecipes.Output output = recipe.choose(world.rand);
        if (output.chance < world.rand.nextFloat()) return;
        int start = start(row);
        if (!recipe.matches(stack(start), stack(start + 1), stack(start + 2), stack(start + 3), stack(start + 4))) {
            refreshRecipes();
            return;
        }
        boolean normal = recipe.normalOrder(stack(start), stack(start + 1), stack(start + 2), stack(start + 3));
        BreederRecipes.Parent first = normal ? recipe.first : recipe.second;
        BreederRecipes.Parent second = normal ? recipe.second : recipe.first;

        // Stage the entire transaction in upstream transfer order. Forge reports invalid
        // feed transfers instead of propagating the modern ticking exception.
        ItemStack[] next = new ItemStack[SLOTS - OUTPUT_START];
        for (int i = 0; i < next.length; i++) next[i] = stack(OUTPUT_START + i).copy();
        if (!insert(next, output.stack, 1)) return;
        ItemStack extra = extract(stack(start + 4), 1);
        if (extra == null) return;
        ItemStack feed1 = extractFeed(recipe, start + 1, first.amount);
        if (feed1 == null) return;
        ItemStack feed2 = extractFeed(recipe, start + 3, second.amount);
        if (feed2 == null) return;
        if (!deliverReturn(next, recipe, start + 1, first) || !deliverReturn(next, recipe, start + 3, second)) return;

        committing = true;
        try {
            inventory.setStackInSlot(start + 4, extra);
            inventory.setStackInSlot(start + 1, feed1);
            inventory.setStackInSlot(start + 3, feed2);
            for (int i = 0; i < next.length; i++) if (!ItemStack.areItemStacksEqual(next[i], stack(OUTPUT_START + i))) {
                inventory.setStackInSlot(OUTPUT_START + i, next[i]);
            }
        } finally { committing = false; }
        refreshRecipes();
    }

    @Nullable
    private ItemStack extractFeed(BreederRecipes.Recipe recipe, int slot, int count) {
        if (count < 0) {
            recipe.warnInvalidFeed(pos, slot, "negative feedAmount " + count);
            return null;
        }
        return extract(stack(slot), count);
    }

    @Nullable
    private static ItemStack extract(ItemStack from, int count) {
        if (from.isEmpty() || from.getCount() < count) return null;
        // ItemStackHandler.extractItem caps each extraction at the item's stack limit. The
        // breeder instead uses the actual stored count, including a programmatically set overstack.
        if (count == 0) return from;
        if (from.getCount() == count) return ItemStack.EMPTY;
        ItemStack remaining = from.copy();
        remaining.shrink(count);
        return remaining;
    }

    private boolean deliverReturn(ItemStack[] next, BreederRecipes.Recipe recipe, int slot, BreederRecipes.Parent parent) {
        if (parent.returnItem.isEmpty()) return true;
        if (parent.amount == 0) {
            recipe.warnInvalidFeed(pos, slot, "feedAmount 0 with a returnItem");
            return false;
        }
        return insert(next, parent.returnItem, parent.amount);
    }

    private boolean insert(ItemStack[] next, ItemStack item, int count) {
        if (item.isEmpty()) return false;
        for (int i = 0; i < next.length && count > 0; i++) {
            if (!next[i].isEmpty() && !ItemHandlerHelper.canItemStacksStack(item, next[i])) continue;
            int limit = Math.min(item.getMaxStackSize(), inventory.getSlotLimit(OUTPUT_START + i));
            int moved = Math.min(count, limit - next[i].getCount());
            if (moved <= 0) continue;
            if (next[i].isEmpty()) {
                next[i] = item.copy();
                next[i].setCount(moved);
            } else next[i].grow(moved);
            count -= moved;
        }
        return count == 0;
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("Items", inventoryTag());
        tag.setIntArray("Times", elapsed.clone());
        tag.setIntArray("EndTimes", end.clone());
        return tag;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        NBTTagCompound items = tag.getCompoundTag("Items").copy();
        items.setInteger("Size", SLOTS);
        inventory.deserializeNBT(items);
        copyTimes(tag.getIntArray("Times"), elapsed);
        copyTimes(tag.getIntArray("EndTimes"), end);
        firstTick = true;
    }

    private static void copyTimes(int[] from, int[] to) {
        for (int i = 0; i < to.length; i++) to[i] = i < from.length ? MathHelper.clamp(from[i], 0, 72000) : 0;
    }

    void slotChanged(int slot) {
        if (committing || world == null || world.isRemote) return;
        if (slot == 0) refreshTimes();
        else if (slot < OUTPUT_START) refreshRecipes();
        markDirty();
    }

    private final class Inventory extends ItemStackHandler {
        Inventory() { super(SLOTS); }
        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return slot < OUTPUT_START && (slot != 0 || stack.getItem() == BreederContent.TIME_UPGRADE);
        }
        @Override public int getSlotLimit(int slot) { return slot == 0 ? 8 : super.getSlotLimit(slot); }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return isItemValid(slot, stack) ? super.insertItem(slot, stack, simulate) : stack;
        }
        @Override protected void onContentsChanged(int slot) { slotChanged(slot); }
    }
}
