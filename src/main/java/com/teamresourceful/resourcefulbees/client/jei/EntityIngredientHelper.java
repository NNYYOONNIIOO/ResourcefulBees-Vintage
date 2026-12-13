package com.teamresourceful.resourcefulbees.client.jei;

import mezz.jei.api.ingredients.IIngredientHelper;
import net.minecraft.item.ItemStack;

import javax.annotation.Nullable;

final class EntityIngredientHelper implements IIngredientHelper<EntityIngredient> {
    @Override @Nullable
    public EntityIngredient getMatch(Iterable<EntityIngredient> ingredients, EntityIngredient focus) {
        for (EntityIngredient ingredient : ingredients) if (ingredient.equals(focus)) return ingredient;
        return null;
    }

    @Override public String getDisplayName(EntityIngredient ingredient) { return ingredient.displayName(); }
    @Override public String getUniqueId(EntityIngredient ingredient) { return getResourceId(ingredient); }
    @Override public String getWildcardId(EntityIngredient ingredient) { return getResourceId(ingredient); }
    @Override public String getModId(EntityIngredient ingredient) { return ingredient.id.getResourceDomain(); }
    @Override public String getResourceId(EntityIngredient ingredient) { return ingredient.id.toString(); }
    @Override public ItemStack getCheatItemStack(EntityIngredient ingredient) { return ItemStack.EMPTY; }
    @Override public EntityIngredient copyIngredient(EntityIngredient ingredient) { return ingredient; }
    @Override public String getErrorInfo(@Nullable EntityIngredient ingredient) { return String.valueOf(ingredient); }
}
