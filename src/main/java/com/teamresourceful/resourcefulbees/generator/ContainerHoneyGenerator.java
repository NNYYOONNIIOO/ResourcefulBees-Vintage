package com.teamresourceful.resourcefulbees.generator;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.SlotItemHandler;

public final class ContainerHoneyGenerator extends Container {
    private final TileHoneyGenerator tile;

    public ContainerHoneyGenerator(InventoryPlayer player, TileHoneyGenerator tile) {
        this.tile = tile;
        for (int i = 0; i < 4; i++) {
            final int slot = i;
            addSlotToContainer(new SlotItemHandler(tile.upgrades(), slot, 53 + 18 * slot, 54) {
                // Default Forge slot validation temporarily swaps out the existing stack. Never drop capacities on a probe.
                @Override public boolean isItemValid(ItemStack stack) { return tile.upgrades().isItemValid(slot, stack); }
                @Override public int getItemStackLimit(ItemStack stack) { return Math.min(getSlotStackLimit(), stack.getMaxStackSize()); }
                @Override public void onSlotChanged() { tile.refreshUpgrade(slot); }
            });
        }
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new Slot(player, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, col, 8 + col * 18, 142));
    }

    public TileHoneyGenerator tile() { return tile; }
    @Override public boolean canInteractWith(EntityPlayer player) { return true; }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index < 0 || index >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack result = stack.copy();
        boolean moved = index < 4 ? mergeItemStack(stack, 4, 40, true) : mergeItemStack(stack, 0, 4, false);
        if (!moved || result.getCount() == stack.getCount()) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        return result;
    }
}
