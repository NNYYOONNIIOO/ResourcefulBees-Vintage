package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class CentrifugeRecipeTest {
    @Test
    public void catalogKeepsCountsTimingAndSeparateOutputPools() throws Exception {
        List<CentrifugeRecipe> recipes = CentrifugeRecipe.loadBundled(200, 10);
        assertEquals(36, recipes.size());
        CentrifugeRecipe coal = byInput(recipes, "coal_honeycomb");
        assertEquals(1, coal.inputAmount);
        assertEquals(200, coal.time);
        assertEquals(2, coal.rotations);
        assertEquals(10, coal.energyPerTick);
        assertEquals(6, coal.itemTemplates().size());
        List<CentrifugeRecipe.Output> products = coal.rollItems(sequence(0.49, 0.02, 0.5));
        assertEquals(1, products.size());
        assertEquals("minecraft:coal", products.get(0).id.toString());
        assertEquals(8, products.get(0).amount);
        products = coal.rollItems(sequence(0.5, 0.49, 0.99));
        assertEquals("minecraft:charcoal", products.get(0).id.toString());
        assertEquals(2, products.get(0).amount);
        assertEquals(100, coal.rollFluids(sequence(0.99, 0.99)).get(0).amount);
        assertEquals(6, byInput(recipes, "coal_honeycomb_block").rotations);
        assertEquals(2, byInput(recipes, "diamond_honeycomb").inputAmount);
        assertEquals(2, byInput(recipes, "emerald_honeycomb_block").inputAmount);
        assertEquals(3, byInput(recipes, "netherite_honeycomb_block").inputAmount);
        assertEquals(12, byInput(recipes, "netherite_honeycomb_block").rotations);
    }

    @Test
    public void onlyFirstThreePoolsAreRolledAndExplicitRotationsOverrideTime() {
        String pool = "{\"pool\":[{\"item\":{\"id\":\"minecraft:coal\"}}]}";
        String json = "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"resourcefulbees:coal_honeycomb\","
                + "\"rotations\":9,\"itemOutputs\":[" + String.join(",", pool, pool, pool, pool) + "]}";
        CentrifugeRecipe recipe = CentrifugeRecipe.decode(new ResourceLocation("resourcefulbees", "test"),
                new JsonParser().parse(json).getAsJsonObject(), 140, 12);
        assertEquals(9, recipe.rotations);
        assertEquals(140, recipe.time);
        assertEquals(12, recipe.energyPerTick);
        assertEquals(4, recipe.itemTemplates().size());
        assertEquals(3, recipe.rollItems(sequence(0, 0, 0, 0, 0, 0)).size());
    }

    private static CentrifugeRecipe byInput(List<CentrifugeRecipe> recipes, String path) {
        return recipes.stream().filter(recipe -> recipe.ingredient.getResourcePath().equals(path)).findFirst().get();
    }

    private static Random sequence(double... samples) {
        return new Random() {
            private int i;
            @Override public double nextDouble() { return samples[i++]; }
        };
    }
}
