package com.teamresourceful.resourcefulbees.item;

import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;

/** The food equivalent of LegacyNamedItem, preserving ItemFood mechanics. */
public class LegacyNamedFood extends ItemFood {
    public LegacyNamedFood(int hunger, float saturation, boolean wolfFood) {
        super(hunger, saturation, wolfFood);
    }

    @Override public final String getUnlocalizedNameInefficiently(ItemStack stack) {
        return getUnlocalizedName(stack);
    }
}
