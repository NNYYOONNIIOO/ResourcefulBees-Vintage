package com.teamresourceful.resourcefulbees.centrifuge;

import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumHand;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.FluidTankProperties;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;

import javax.annotation.Nullable;

final class CentrifugeTanks implements IFluidHandler {
    static final int COUNT = 6;
    static final int CAPACITY = 32000;
    private final FluidTank[] tanks = new FluidTank[COUNT];

    CentrifugeTanks(Runnable changed) {
        for (int i = 0; i < tanks.length; i++) {
            FluidTank tank = new FluidTank(CAPACITY) {
                @Override protected void onContentsChanged() { changed.run(); }
            };
            tank.setCanFill(false);
            tanks[i] = tank;
        }
    }

    boolean allOccupied() {
        for (FluidTank tank : tanks) if (tank.getFluidAmount() == 0) return false;
        return true;
    }

    @Nullable FluidStack contents(int index) {
        FluidStack fluid = tanks[index].getFluid();
        return fluid == null ? null : fluid.copy();
    }

    boolean interactWithContainer(EntityPlayer player, EnumHand hand) {
        if (player.getHeldItem(hand).getItem() != Items.BUCKET) return HoneyTransfers.bucket(this, player, hand);

        // An empty bucket needs its full volume in one slot, not the aggregate pipe view.
        for (FluidTank tank : tanks) {
            if (tank.getFluidAmount() >= Fluid.BUCKET_VOLUME && HoneyTransfers.bucket(tank, player, hand)) return true;
        }
        return false;
    }

    void insertOutput(FluidStack stack) {
        int remaining = stack.amount;
        for (FluidTank tank : tanks) {
            if (remaining <= 0) return;
            remaining -= tank.fillInternal(new FluidStack(stack, remaining), true);
        }
    }

    void read(NBTTagCompound tag) {
        for (int i = 0; i < tanks.length; i++) {
            tanks[i].readFromNBT(LegacyFluidIds.migrateHoney(tag.getCompoundTag("tank" + i)));
            FluidStack contents = tanks[i].getFluid();
            if (contents != null) {
                if (contents.amount <= 0) tanks[i].setFluid(null);
                else contents.amount = Math.min(contents.amount, CAPACITY);
            }
        }
    }

    NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        for (int i = 0; i < tanks.length; i++) tag.setTag("tank" + i, tanks[i].writeToNBT(new NBTTagCompound()));
        return tag;
    }

    @Override
    public IFluidTankProperties[] getTankProperties() {
        IFluidTankProperties[] properties = new IFluidTankProperties[tanks.length];
        for (int i = 0; i < tanks.length; i++) properties[i] = new FluidTankProperties(contents(i), CAPACITY, false, true);
        return properties;
    }

    @Override public int fill(FluidStack resource, boolean doFill) { return 0; }

    @Override
    @Nullable
    public FluidStack drain(FluidStack resource, boolean doDrain) {
        if (resource == null || resource.amount <= 0) return null;
        int amount = 0;
        for (FluidTank tank : tanks) {
            if (amount == resource.amount) break;
            if (!resource.isFluidEqual(tank.getFluid())) continue;
            FluidStack drained = tank.drain(resource.amount - amount, doDrain);
            if (drained != null) amount += drained.amount;
        }
        return amount == 0 ? null : new FluidStack(resource, amount);
    }

    @Override
    @Nullable
    public FluidStack drain(int maxDrain, boolean doDrain) {
        if (maxDrain <= 0) return null;
        for (FluidTank tank : tanks) {
            if (tank.getFluidAmount() != 0) return drain(new FluidStack(tank.getFluid(), maxDrain), doDrain);
        }
        return null;
    }
}
