package com.teamresourceful.resourcefulbees.apiary;

import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.SlotItemHandler;

import java.util.Arrays;
import java.util.UUID;

public final class ContainerApiary extends Container {
    private final TileApiary tile;
    private final int[] lastTicks = new int[ApiaryTier.FOUR.capacity()];

    public ContainerApiary(InventoryPlayer inventory, TileApiary tile) {
        this.tile = tile;
        Arrays.fill(lastTicks, -1);
        addSlotToContainer(new SlotItemHandler(tile.items(), 0, 5, 5) {
            @Override public boolean isItemValid(ItemStack stack) { return tile.items().isItemValid(0, stack); }
            @Override public int getItemStackLimit(ItemStack stack) { return 1; }
        });
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new SlotItemHandler(tile.items(), 1 + row * 9 + col, 56 + col * 18, 18 + row * 18) {
                @Override public boolean isItemValid(ItemStack stack) { return false; }
            });
        }
        for (int row = 0; row < 3; row++) for (int col = 0; col < 9; col++) {
            addSlotToContainer(new Slot(inventory, col + row * 9 + 9, 56 + col * 18, 86 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(inventory, col, 56 + col * 18, 144));
    }

    public TileApiary tile() { return tile; }
    @Override public boolean canInteractWith(EntityPlayer player) {
        // The original menu has no distance gate; it must still refer to a live tile in this world.
        return player.world == tile.getWorld() && !tile.isInvalid() && player.world.isBlockLoaded(tile.getPos())
                && player.world.getTileEntity(tile.getPos()) == tile;
    }

    public boolean toggle(EntityPlayer player, UUID bee) { return canInteractWith(player) && tile.toggle(bee); }

    @Override public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (index < 0 || index >= inventorySlots.size()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        ItemStack stack = slot.getStack();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack result = stack.copy();
        if (index < TileApiary.SLOTS) {
            if (!mergeItemStack(stack, TileApiary.SLOTS, inventorySlots.size(), true)) return ItemStack.EMPTY;
        } else if (!mergeItemStack(stack, 0, 1, false)) {
            int mainEnd = TileApiary.SLOTS + 27;
            if (!(index < mainEnd ? mergeItemStack(stack, mainEnd, inventorySlots.size(), false)
                    : mergeItemStack(stack, TileApiary.SLOTS, mainEnd, false))) return ItemStack.EMPTY;
        }
        if (stack.getCount() == result.getCount()) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        slot.onTake(player, stack);
        return result;
    }

    @Override public void detectAndSendChanges() {
        super.detectAndSendChanges();
        // Use two signed-short window properties for the elapsed ticks, not a full bee NBT per tick.
        for (int i = 0; i < lastTicks.length; i++) {
            if (i >= tile.bees().size()) { lastTicks[i] = -1; continue; }
            int ticks = tile.bees().get(i).ticks();
            if (lastTicks[i] == ticks) continue;
            for (IContainerListener listener : listeners) {
                if ((lastTicks[i] >>> 16) != (ticks >>> 16)) listener.sendWindowProperty(this, i * 2 + 1, ticks >>> 16);
                listener.sendWindowProperty(this, i * 2, ticks & 0xffff);
            }
            lastTicks[i] = ticks;
        }
    }

    @Override public void updateProgressBar(int id, int data) {
        int index = id >>> 1;
        if (index >= tile.bees().size()) return;
        ApiaryOccupant occupant = tile.bees().get(index);
        occupant.syncTicks((id & 1) == 0 ? (occupant.ticks() & 0xffff0000) | (data & 0xffff)
                : (occupant.ticks() & 0xffff) | ((data & 0xffff) << 16));
    }
}
