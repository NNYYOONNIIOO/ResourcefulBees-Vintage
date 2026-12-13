package com.teamresourceful.resourcefulbees.solidification;

import com.teamresourceful.resourcefulbees.honey.TileHoneyTank;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ITickable;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.items.ItemStackHandler;

public final class TileSolidificationChamber extends TileHoneyTank implements ITickable {
    public static final int CAPACITY = 64000;
    private final ItemStackHandler output = new ItemStackHandler(1) {
        @Override public boolean isItemValid(int slot, ItemStack stack) { return false; }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
        @Override public void setSize(int size) { super.setSize(1); }
        @Override protected void onContentsChanged(int slot) { TileSolidificationChamber.this.markDirty(); }
    };
    private FluidStack lastFluid;
    private SolidificationRecipes.Recipe recipe;
    private int processTime;

    public TileSolidificationChamber() { super(CAPACITY, true); }

    public ItemStackHandler output() { return output; }
    int processTime() { return processTime; }

    @Override public void update() {
        if (world == null || world.isRemote) return;
        if (machineHoneyIntakeChanged()) syncTank();
        FluidStack contents = tank.getFluid();
        if (contents == null || contents.amount <= 0) {
            lastFluid = null;
            recipe = null;
        } else if (lastFluid == null || !lastFluid.isFluidEqual(contents)) {
            // Upstream caches by fluid resource (not amount), even when the initial lookup missed.
            lastFluid = contents.copy();
            recipe = SolidificationRecipes.find(contents);
        }
        ItemStack existing = output.getStackInSlot(0);
        if (recipe == null || contents == null || contents.amount < recipe.amount || !canAccept(existing, recipe.result)) {
            processTime = 0;
            return;
        }
        // 26.3 ResourcefulDataSlot.increment() returns the value before incrementing.
        if (processTime++ < recipe.time) return;
        FluidStack drained = tank.drain(recipe.amount, false);
        if (drained == null || drained.amount != recipe.amount) return;
        ItemStack result = recipe.result.copy();
        result.grow(existing.getCount());
        // Commit both stores before the output dirty callback or tank update can expose either.
        int remaining = contents.amount - drained.amount;
        tank.setFluid(remaining == 0 ? null : new FluidStack(contents, remaining));
        output.setStackInSlot(0, result);
        syncTank();
        processTime = 0;
    }

    private static boolean canAccept(ItemStack existing, ItemStack result) {
        return (existing.isEmpty() || ItemStack.areItemsEqual(existing, result) && ItemStack.areItemStackTagsEqual(existing, result))
                && existing.getCount() + result.getCount() <= result.getMaxStackSize();
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        output.deserializeNBT(tag.getCompoundTag("inventory"));
        // A live /blockdata read clears the recipe cache, not this instance's transient progress.
        lastFluid = null;
        recipe = null;
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("inventory", output.serializeNBT());
        return tag;
    }
}
