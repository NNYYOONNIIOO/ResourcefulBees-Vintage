package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

/** The display row for one bound bee, recipe, house kind and tier. Not used to select a production rule. */
public final class HiveDisplay {
    public final ResourceLocation recipe;
    public final ResourceLocation bee;
    public final boolean apiary;
    public final int tier;
    private final ItemStack output;

    public HiveDisplay(ResourceLocation recipe, ResourceLocation bee, boolean apiary, int tier, ItemStack output) {
        if (tier < 1 || tier > 4 || output.isEmpty()) throw new IllegalArgumentException("Invalid hive output row: " + recipe);
        this.recipe = recipe;
        this.bee = bee;
        this.apiary = apiary;
        this.tier = tier;
        this.output = output.copy();
    }

    public ItemStack output() { return output.copy(); }
}
