package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.FlowHiveDisplay;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

final class FlowHiveRecipe implements IRecipeWrapper {
    final EntityIngredient bee;
    private final FlowHiveDisplay display;

    private FlowHiveRecipe(EntityIngredient bee, FlowHiveDisplay display) {
        this.bee = bee;
        this.display = display;
    }

    static List<FlowHiveRecipe> create(Collection<FlowHiveDisplay> displays) {
        List<FlowHiveRecipe> recipes = new ArrayList<>();
        for (FlowHiveDisplay display : displays) {
            for (ResourceLocation id : display.bees) {
                EntityEntry entity = ForgeRegistries.ENTITIES.getValue(id);
                if (entity != null && EntityLivingBase.class.isAssignableFrom(entity.getEntityClass())) {
                    recipes.add(new FlowHiveRecipe(new EntityIngredient(id), display));
                }
            }
        }
        return recipes;
    }

    int fluidAmount() { return display.output().amount; }
    FluidStack output() { return display.output(); }

    @Override public void getIngredients(IIngredients ingredients) {
        ingredients.setInput(JEICompat.ENTITY, bee);
        ingredients.setInput(VanillaTypes.ITEM, FlowHiveCategory.hive());
        ingredients.setOutput(VanillaTypes.FLUID, output());
    }
}
