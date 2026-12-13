package com.teamresourceful.resourcefulbees.centrifuge;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.SlotItemHandler;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;

public final class ContainerCentrifuge extends Container {
    public static final int TANK_COUNT = CentrifugeTanks.COUNT;
    public static final int TANK_CAPACITY = CentrifugeTanks.CAPACITY;
    private final TileCentrifuge tile;
    private final int[] fluidIds = new int[TANK_COUNT];
    private final int[] amounts = new int[TANK_COUNT];

    public ContainerCentrifuge(InventoryPlayer player, TileCentrifuge tile) {
        this.tile = tile;
        Arrays.fill(fluidIds, -1);
        addSlotToContainer(new MachineSlot(0, 26, 11));
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 4; col++) addSlotToContainer(new MachineSlot(1 + col + row * 4, 62 + col * 18, 11 + row * 18));
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, 9 + col + row * 9, 8 + col * 18, 84 + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player, col, 8 + col * 18, 142));
    }

    @Override
    public boolean canInteractWith(EntityPlayer player) {
        return !tile.isInvalid() && player.world.getTileEntity(tile.getPos()) == tile
                && player.getDistanceSqToCenter(tile.getPos()) <= 64D;
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        Slot slot = getSlot(index);
        if (!slot.getHasStack()) return ItemStack.EMPTY;
        ItemStack stack = slot.getStack();
        ItemStack old = stack.copy();
        if (index < TileCentrifuge.SLOTS ? !mergeItemStack(stack, TileCentrifuge.SLOTS, inventorySlots.size(), true)
                : !mergeItemStack(stack, 0, 1, false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.putStack(ItemStack.EMPTY);
        else slot.onSlotChanged();
        return old;
    }

    @Override
    public void addListener(IContainerListener listener) {
        super.addListener(listener);
        IFluidTankProperties[] tanks = tile.tanks().getTankProperties();
        for (int i = 0; i < TANK_COUNT; i++) sendTank(listener, i, tanks[i].getContents());
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        IFluidTankProperties[] tanks = tile.tanks().getTankProperties();
        for (int i = 0; i < TANK_COUNT; i++) {
            FluidStack stack = tanks[i].getContents();
            int id = fluidId(stack);
            int amount = stack == null ? 0 : stack.amount;
            if (id == fluidIds[i] && amount == amounts[i]) continue;
            for (IContainerListener listener : listeners) sendTank(listener, i, stack);
            fluidIds[i] = id;
            amounts[i] = amount;
        }
    }

    private static int fluidId(@Nullable FluidStack stack) {
        // FML synchronizes this ID table at login. These recipes only produce untagged fluids.
        return stack == null ? -1 : FluidRegistry.getRegisteredFluidIDs().getOrDefault(stack.getFluid(), -1);
    }

    private void sendTank(IContainerListener listener, int tank, @Nullable FluidStack stack) {
        listener.sendWindowProperty(this, tank * 2, fluidId(stack) + 1);
        listener.sendWindowProperty(this, tank * 2 + 1, stack == null ? 0 : stack.amount);
    }

    @Override
    public void updateProgressBar(int id, int data) {
        if (id < 0 || id >= TANK_COUNT * 2) return;
        if ((id & 1) == 0) fluidIds[id / 2] = (data & 0xFFFF) - 1;
        else amounts[id / 2] = Math.max(0, Math.min(TANK_CAPACITY, data));
    }

    @Nullable
    public FluidStack displayedFluid(int tank) {
        if (amounts[tank] == 0 || fluidIds[tank] < 0) return null;
        for (Map.Entry<Fluid, Integer> entry : FluidRegistry.getRegisteredFluidIDs().entrySet()) {
            if (entry.getValue() == fluidIds[tank]) return new FluidStack(entry.getKey(), amounts[tank]);
        }
        return null;
    }

    private final class MachineSlot extends SlotItemHandler {
        private final int machineIndex;

        MachineSlot(int index, int x, int y) {
            super(tile.inventory(), index, x, y);
            machineIndex = index;
        }

        @Override public boolean isItemValid(ItemStack stack) { return machineIndex == 0 && super.isItemValid(stack); }
        @Override public void onSlotChanged() { tile.inventoryChanged(); }
    }
}
