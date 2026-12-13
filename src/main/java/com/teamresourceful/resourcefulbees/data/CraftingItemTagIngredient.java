package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntComparators;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.util.RecipeItemHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.IIngredientFactory;
import net.minecraftforge.common.crafting.JsonContext;

import javax.annotation.Nullable;

/** A registry-stable ingredient backed by the current logical side's accepted item tag. */
public final class CraftingItemTagIngredient extends Ingredient {
    private final ResourceLocation tag;

    private CraftingItemTagIngredient(ResourceLocation tag) {
        super(0);
        this.tag = tag;
    }

    @Override public boolean apply(@Nullable ItemStack stack) {
        return stack != null && RecipeItemTags.matchesEffective(tag, stack);
    }

    // Force Forge's shapeless RecipeMatcher to use apply(), including subtype and identity NBT checks.
    @Override public boolean isSimple() { return false; }

    @Override public ItemStack[] getMatchingStacks() {
        return RecipeItemTags.displayEffective(tag).toArray(new ItemStack[0]);
    }

    @Override public IntList getValidItemStacksPacked() {
        // Forge 1.12's inherited cache comes from the constructor stacks, not getMatchingStacks().
        // Build from the selected side on each call so same-JVM previews and server placement cannot cross-contaminate.
        ItemStack[] stacks = getMatchingStacks();
        IntList result = new IntArrayList(stacks.length);
        for (ItemStack stack : stacks) result.add(RecipeItemHelper.pack(stack));
        result.sort(IntComparators.NATURAL_COMPARATOR);
        return result;
    }

    public static final class Factory implements IIngredientFactory {
        @Override public Ingredient parse(JsonContext context, JsonObject json) {
            String name = JsonUtils.getString(json, "tag");
            ResourceLocation id;
            try {
                id = BeeTraits.modernId(name);
            } catch (IllegalArgumentException invalid) {
                throw new JsonSyntaxException("Invalid workbench item tag: " + name, invalid);
            }
            if (!id.toString().equals(name) || !RecipeItemTags.usedByWorkbench(id)) {
                throw new JsonSyntaxException("Unsupported workbench item tag: " + name);
            }
            return new CraftingItemTagIngredient(id);
        }
    }
}
