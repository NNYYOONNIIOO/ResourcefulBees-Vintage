package com.teamresourceful.resourcefulbees.item;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/** Modern and legacy lang keys coexist; use the stable key until Item appends its .name suffix. */
public class LegacyNamedItem extends Item {
    @Override public final String getUnlocalizedNameInefficiently(ItemStack stack) {
        // Vanilla would translate the bare key first, then look up e.g. "Beeswax.name".
        return getUnlocalizedName(stack);
    }
}
