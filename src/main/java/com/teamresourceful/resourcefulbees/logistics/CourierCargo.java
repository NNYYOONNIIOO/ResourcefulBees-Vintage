package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;

/** A single payload, disjoint from either endpoint's storage. */
final class CourierCargo {
    private final ItemStack items;
    @Nullable private final FluidStack fluid;
    private final int energy;

    CourierCargo(ItemStack items, @Nullable FluidStack fluid, int energy) {
        this.items = items.copy();
        this.fluid = fluid == null || fluid.amount <= 0 ? null : fluid.copy();
        this.energy = Math.max(0, energy);
    }

    static CourierCargo recovery(CourierTransfer.Result result) {
        return new CourierCargo(result.recoverItems(), result.recoverFluid(), result.recoverEnergy());
    }

    ItemStack items() { return items.copy(); }
    @Nullable FluidStack fluid() { return fluid == null ? null : fluid.copy(); }
    int energy() { return energy; }
    int amount() { return !items.isEmpty() ? items.getCount() : fluid != null ? fluid.amount : energy; }

    NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        if (!items.isEmpty()) {
            // ItemStack's 1.12 Count is a byte. A Forge handler can return a larger stack.
            ItemStack identity = items.copy();
            identity.setCount(1);
            tag.setTag("Item", identity.writeToNBT(new NBTTagCompound()));
            tag.setInteger("Amount", items.getCount());
        } else if (fluid != null) {
            tag.setTag("Fluid", fluid.writeToNBT(new NBTTagCompound()));
        } else if (energy > 0) {
            tag.setInteger("Energy", energy);
        }
        return tag;
    }

    static CourierCargo read(NBTTagCompound tag, CourierRoute.Resource resource) {
        ItemStack items = ItemStack.EMPTY;
        FluidStack fluid = null;
        int energy = 0;
        switch (resource) {
            case ITEM:
                items = new ItemStack(tag.getCompoundTag("Item"));
                if (!items.isEmpty()) items.setCount(Math.max(0, tag.getInteger("Amount")));
                break;
            case FLUID:
                fluid = FluidStack.loadFluidStackFromNBT(LegacyFluidIds.migrateHoney(tag.getCompoundTag("Fluid")));
                break;
            case ENERGY:
                energy = tag.getInteger("Energy");
                break;
            default: throw new AssertionError(resource);
        }
        return new CourierCargo(items, fluid, energy);
    }
}
