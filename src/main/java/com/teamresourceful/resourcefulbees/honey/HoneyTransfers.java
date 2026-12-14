package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import javax.annotation.Nullable;

/** Container interactions for the machines. One bottle always represents 250 mB. */
public final class HoneyTransfers {
    public static final int BOTTLE = 250;

    private HoneyTransfers() {}

    @Nullable
    public static HoneyContent.Variant variant(@Nullable Fluid fluid) {
        if (fluid == null) return null;
        for (HoneyContent.Variant honey : HoneyContent.variants()) if (honey.fluid() == fluid) return honey;
        return null;
    }

    private static ItemStack bottle(HoneyContent.Variant honey) {
        return honey.definition == null ? FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE) : new ItemStack(honey.bottle());
    }

    public static boolean bucket(IFluidHandler tank, EntityPlayer player, EnumHand hand) {
        // Prefer the dedicated recipe item over Forge's generic NBT bucket.
        if (player.getHeldItem(hand).getItem() != Items.BUCKET) return FluidUtil.interactWithFluidHandler(player, hand, tank);
        FluidStack simulated = tank.drain(Fluid.BUCKET_VOLUME, false);
        if (simulated == null || simulated.amount != Fluid.BUCKET_VOLUME) return false;
        HoneyContent.Variant honey = variant(simulated.getFluid());
        if (honey == null || simulated.tag != null) return FluidUtil.interactWithFluidHandler(player, hand, tank);
        if (tank.drain(simulated, true) == null) return false;
        if (!player.capabilities.isCreativeMode) give(player, hand, new ItemStack(honey.bucket()));
        play(player, SoundEvents.ITEM_BUCKET_FILL);
        return true;
    }

    public static boolean bottle(IFluidHandler tank, EntityPlayer player, EnumHand hand) {
        Item item = player.getHeldItem(hand).getItem();
        if (item == Items.GLASS_BOTTLE) {
            FluidStack simulated = tank.drain(BOTTLE, false);
            if (simulated == null || simulated.amount != BOTTLE) return false;
            HoneyContent.Variant honey = variant(simulated.getFluid());
            if (honey == null) return false;
            ItemStack filled = bottle(honey);
            if (filled.isEmpty() || tank.drain(simulated, true) == null) return false;
            give(player, hand, filled);
            play(player, SoundEvents.ITEM_BOTTLE_FILL);
            return true;
        }
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (honey.fluid() == null) continue;
            ItemStack filled = bottle(honey);
            if (filled.isEmpty() || item != filled.getItem()) continue;
            FluidStack fluid = new FluidStack(honey.fluid(), BOTTLE);
            if (tank.fill(fluid, false) != BOTTLE) return false;
            tank.fill(fluid, true);
            give(player, hand, new ItemStack(Items.GLASS_BOTTLE));
            play(player, SoundEvents.ITEM_BOTTLE_EMPTY);
            return true;
        }
        return false;
    }

    private static void give(EntityPlayer player, EnumHand hand, ItemStack result) {
        ItemStack held = player.getHeldItem(hand);
        if (!player.capabilities.isCreativeMode) {
            held.shrink(1);
            if (held.isEmpty()) {
                player.setHeldItem(hand, result);
                return;
            }
        }
        if (!player.inventory.addItemStackToInventory(result)) player.dropItem(result, false);
    }

    private static void play(EntityPlayer player, SoundEvent sound) {
        player.world.playSound(null, player.getPosition(), sound, SoundCategory.BLOCKS, 1F, 1F);
    }
}
