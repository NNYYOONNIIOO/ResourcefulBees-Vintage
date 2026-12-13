package com.teamresourceful.resourcefulbees.beecon;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

public final class ContainerBeecon extends Container {
    private final TileBeecon tile;

    public ContainerBeecon(InventoryPlayer inventory, TileBeecon tile) {
        this.tile = tile;
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new Slot(inventory, col + row * 9 + 9, 36 + col * 18, 118 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(inventory, col, 36 + col * 18, 176));
    }

    public TileBeecon tile() { return tile; }

    @Override public boolean canInteractWith(EntityPlayer player) { return true; }

    public void change(EntityPlayer player, TileBeecon.Setting setting, int value, float cost) {
        World world = player.world;
        if (world == tile.getWorld() && world.isBlockLoaded(tile.getPos()) && world.getTileEntity(tile.getPos()) == tile) {
            tile.change(setting, value, cost);
        }
    }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index < 0 || index >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack copy = stack.copy();
        // The pinned menu has no machine slots but uses 2 and 1 as its quick-move limits.
        if (!(index < 2 ? mergeItemStack(stack, 2, 36, true) : mergeItemStack(stack, 0, 1, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        return copy;
    }
}
