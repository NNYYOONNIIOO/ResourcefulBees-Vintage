package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.registries.IRegistryDelegate;

/** Called only after a native item-carrier entry matches its input item and reagent. */
public final class R94CalmingCarrierHooks {
    private static final ResourceLocation CALMING = new ResourceLocation(ResourcefulBees.MOD_ID, "calming");
    private static final ResourceLocation LONG_CALMING = new ResourceLocation(ResourcefulBees.MOD_ID, "long_calming");

    private R94CalmingCarrierHooks() {}

    public static boolean blocksStockCarrier(ItemStack input, ItemStack reagent, IRegistryDelegate<?> output) {
        Item ingredient = reagent.getItem();
        Item bottle = input.getItem();
        if (!(ingredient == Items.GUNPOWDER && bottle == Items.POTIONITEM && output.get() == Items.SPLASH_POTION)
                && !(ingredient == Items.DRAGON_BREATH && bottle == Items.SPLASH_POTION && output.get() == Items.LINGERING_POTION)) {
            return false;
        }
        // Check the live type ID without initializing CalmingContent from PotionHelper.
        ResourceLocation type = PotionUtils.getPotionFromItem(input).getRegistryName();
        return CALMING.equals(type) || LONG_CALMING.equals(type);
    }
}
