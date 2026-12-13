package com.teamresourceful.resourcefulbees.advancement;

import com.google.gson.JsonObject;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.IConditionFactory;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.function.BooleanSupplier;

/** Skip unavailable recipe-book definitions before vanilla parses their trigger and reward. */
public final class RecipeBookRecipeExists implements IConditionFactory {
    @Override
    public BooleanSupplier parse(JsonContext context, JsonObject json) {
        ResourceLocation id = new ResourceLocation(JsonUtils.getString(json, "recipe"));
        return () -> {
            // Registry lookups can follow aliases; require the actual recipe ID first.
            if (!ForgeRegistries.RECIPES.getKeys().contains(id)) return false;
            IRecipe recipe = CraftingManager.getRecipe(id);
            return recipe != null && !recipe.isDynamic();
        };
    }
}
