package com.teamresourceful.resourcefulbees.breeder;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.SlotItemHandler;

import java.util.Arrays;

public final class ContainerBreeder extends Container {
    private final TileBreeder tile;
    private final int[] properties = new int[TileBreeder.ROWS * 4];
    private final int[] sent = new int[properties.length];

    public ContainerBreeder(InventoryPlayer inventory, TileBreeder tile) {
        this.tile = tile;
        Arrays.fill(sent, -1);
        machineSlot(0, 6, 18);
        for (int row = 0; row < TileBreeder.ROWS; row++) {
            for (int col = 0; col < 5; col++) machineSlot(TileBreeder.start(row) + col, 30 + col * 36, 18 + row * 20);
        }
        for (int row = 0; row < 2; row++) for (int col = 0; col < 9; col++) machineSlot(TileBreeder.OUTPUT_START + row * 9 + col, 30 + col * 18, 58 + row * 18);
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new Slot(inventory, col + row * 9 + 9, 30 + col * 18, 106 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(inventory, col, 30 + col * 18, 164));
    }

    private void machineSlot(int slot, int x, int y) {
        addSlotToContainer(new SlotItemHandler(tile.items(), slot, x, y) {
            @Override public boolean isItemValid(ItemStack stack) { return tile.items().isItemValid(slot, stack); }
            @Override public int getItemStackLimit(ItemStack stack) { return Math.min(getSlotStackLimit(), stack.getMaxStackSize()); }
            @Override public void onSlotChanged() {
                if (!tile.getWorld().isRemote) tile.slotChanged(slot);
            }
        });
    }

    public TileBreeder tile() { return tile; }
    public int elapsed(int row) { return properties[row * 4] | properties[row * 4 + 1] << 16; }
    public int end(int row) { return properties[row * 4 + 2] | properties[row * 4 + 3] << 16; }
    @Override public boolean canInteractWith(EntityPlayer player) {
        return player.world == tile.getWorld() && !tile.isInvalid() && player.world.isBlockLoaded(tile.getPos())
                && player.world.getTileEntity(tile.getPos()) == tile;
    }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index < 0 || index >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack result = stack.copy();
        if (index < TileBreeder.SLOTS) {
            if (!mergeItemStack(stack, TileBreeder.SLOTS, inventorySlots.size(), true)) return ItemStack.EMPTY;
        } else if (!mergeItemStack(stack, 0, TileBreeder.OUTPUT_START, false)) {
            // Like the donor menu, a failed insertion leaves the player slot alone.
            return ItemStack.EMPTY;
        }
        if (result.getCount() == stack.getCount()) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        slot.onTake(player, stack);
        return result;
    }

    @Override public void detectAndSendChanges() {
        super.detectAndSendChanges();
        for (int row = 0; row < TileBreeder.ROWS; row++) {
            send(row * 4, tile.elapsed(row) & 0xffff);
            send(row * 4 + 1, tile.elapsed(row) >>> 16);
            send(row * 4 + 2, tile.end(row) & 0xffff);
            send(row * 4 + 3, tile.end(row) >>> 16);
        }
    }

    private void send(int id, int data) {
        if (sent[id] == data) return;
        for (IContainerListener listener : listeners) listener.sendWindowProperty(this, id, data);
        sent[id] = data;
    }

    @Override public void updateProgressBar(int id, int data) {
        if (id >= 0 && id < properties.length) properties[id] = data & 0xffff;
    }
}
