package com.teamresourceful.resourcefulbees.solidification;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.SlotItemHandler;

public final class ContainerSolidification extends Container {
    private final TileSolidificationChamber tile;
    private int progress;

    public ContainerSolidification(InventoryPlayer player, TileSolidificationChamber tile) {
        this.tile = tile;
        addSlotToContainer(new SlotItemHandler(tile.output(), 0, 93, 54) {
            @Override public boolean isItemValid(ItemStack stack) { return false; }
            @Override public void onSlotChanged() { tile.markDirty(); }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, 9 + col + row * 9, 8 + col * 18, 84 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, col, 8 + col * 18, 142));
    }

    @Override public boolean canInteractWith(EntityPlayer player) {
        return !tile.isInvalid() && player.world.getTileEntity(tile.getPos()) == tile && player.getDistanceSqToCenter(tile.getPos()) <= 64D;
    }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index != 0 || !getSlot(0).getHasStack()) return ItemStack.EMPTY;
        Slot slot = getSlot(0);
        ItemStack stack = slot.getStack();
        ItemStack old = stack.copy();
        if (!mergeItemStack(stack, 1, inventorySlots.size(), true)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        return old;
    }

    @Override public void addListener(IContainerListener listener) {
        super.addListener(listener);
        listener.sendWindowProperty(this, 0, tile.processTime());
    }

    @Override public void detectAndSendChanges() {
        super.detectAndSendChanges();
        int time = tile.processTime();
        if (time != progress) {
            progress = time;
            for (IContainerListener listener : listeners) listener.sendWindowProperty(this, 0, progress);
        }
    }

    @Override public void updateProgressBar(int id, int value) { if (id == 0) progress = value; }
    public int progress() { return progress; }
}
