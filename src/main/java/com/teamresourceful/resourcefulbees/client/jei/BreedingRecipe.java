package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.breeder.BeeJarIngredient;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import mezz.jei.api.ISubtypeRegistry;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class BreedingRecipe implements IRecipeWrapper {
    final BreedingView.Row row;

    private BreedingRecipe(BreedingView.Row row) { this.row = row; }

    static void registerSubtypes(ISubtypeRegistry registry) {
        registry.registerSubtypeInterpreter(BeeContainers.jar(), stack -> {
            ResourceLocation bee = BeeJarIngredient.jarSpecies(stack);
            return bee == null ? ISubtypeRegistry.ISubtypeInterpreter.NONE : bee.toString();
        });
    }

    static void addEntities(Set<EntityIngredient> entities) {
        for (ResourceLocation id : BeeJarIngredient.registeredBeeIds()) entities.add(new EntityIngredient(id));
    }

    /** Use the server's choices unchanged; the local registry only decides which bee models can render. */
    static List<BreedingRecipe> create(List<BreederDisplay> snapshot) {
        return BreedingView.rows(snapshot).stream().map(BreedingRecipe::new).collect(Collectors.toList());
    }

    @Override public void getIngredients(IIngredients ingredients) {
        ingredients.setInputLists(VanillaTypes.ITEM, Arrays.asList(jarSlot(row.first.displayJar), row.first.feed.stacks,
                jarSlot(row.second.displayJar), row.second.feed.stacks, row.optional.stacks));
        ingredients.setInputLists(JEICompat.ENTITY, Arrays.asList(entitySlot(row.first.displayEntity), entitySlot(row.second.displayEntity)));
        ingredients.setOutput(VanillaTypes.ITEM, row.child);
        if (row.childDisplayEntity != null) {
            ingredients.setOutput(JEICompat.ENTITY, new EntityIngredient(row.childDisplayEntity));
        }
    }

    private static List<ItemStack> jarSlot(ItemStack jar) {
        return jar.isEmpty() ? Collections.emptyList() : Collections.singletonList(jar);
    }

    private static List<EntityIngredient> entitySlot(@Nullable ResourceLocation id) {
        return id == null ? Collections.emptyList() : Collections.singletonList(new EntityIngredient(id));
    }
}
