package com.teamresourceful.resourcefulbees.item;

import net.minecraft.block.Block;
import net.minecraft.init.Items;
import net.minecraft.item.ItemBucket;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.FluidTankProperties;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fluids.capability.templates.FluidHandlerItemStackSimple;

import javax.annotation.Nullable;

public final class ItemHoneyBucket extends ItemBucket {
    @Override public String getUnlocalizedNameInefficiently(ItemStack stack) {
        return getUnlocalizedName(stack);
    }

    private final Fluid fluid;

    public ItemHoneyBucket(Block block, Fluid fluid) {
        super(block);
        this.fluid = fluid;
        // The registered 26.3 honey buckets have no crafting remainder. Placement and fluid draining still return an empty bucket.
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable NBTTagCompound nbt) {
        if (!containsFluid(stack)) return null;
        return new FluidHandlerItemStackSimple(stack, Fluid.BUCKET_VOLUME) {
            @Override
            public FluidStack getFluid() { return container.getItem() == ItemHoneyBucket.this ? new FluidStack(fluid, capacity) : null; }

            @Override
            public boolean canFillFluidType(FluidStack fluid) { return false; }

            @Override
            public IFluidTankProperties[] getTankProperties() {
                FluidStack contents = getFluid();
                return new IFluidTankProperties[]{new FluidTankProperties(contents, capacity, false, contents != null)};
            }

            @Override
            protected void setContainerToEmpty() {
                // The fluid is encoded by the item ID, not by the template's Fluid NBT tag.
                container = new ItemStack(Items.BUCKET);
            }
        };
    }

    private boolean containsFluid(ItemStack stack) { return stack.getItem() == this; }
}
