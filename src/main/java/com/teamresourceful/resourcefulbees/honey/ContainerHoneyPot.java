package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

public final class ContainerHoneyPot extends Container {
    private final TileHoneyPot tile;

    public ContainerHoneyPot(InventoryPlayer player, TileHoneyPot tile) {
        this.tile = tile;
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new Slot(player, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, col, 8 + col * 18, 142));
    }

    public TileHoneyPot tile() { return tile; }

    @Override public boolean canInteractWith(EntityPlayer player) { return true; }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index < 0 || index >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack result = stack.copy();
        // Match the upstream quick-move indices (it excludes the last main-inventory slot).
        boolean moved = index < 27 ? mergeItemStack(stack, 27, 36, true) : mergeItemStack(stack, 0, 26, false);
        if (!moved) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        return result;
    }
}
