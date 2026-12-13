package com.teamresourceful.resourcefulbees.centrifuge;

import com.teamresourceful.resourcefulbees.data.LegacyItemIds;

import net.minecraft.entity.EntityList;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityCat;

import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class CatnipCentrifugeTest {
    private static final ResourceLocation MODERN_EGG = new ResourceLocation("minecraft:cat_spawn_egg");
    private static final ResourceLocation FFD_CAT = new ResourceLocation("farmers_future_delight:cat");

    @Test
    public void catEggFallbackTargetsTheRealFfdCatAndNeverTheOcelot() {
        Bootstrap.register();
        assertTrue(LegacyItemIds.resolveItem(MODERN_EGG).isEmpty());
        // Match the pinned entry from FFDRegistryEvents; don't run its unrelated bootstrap.
        ForgeRegistries.ENTITIES.register(EntityEntryBuilder.<EntityCat>create().entity(EntityCat.class)
                .id(FFD_CAT, 14).name("cat").tracker(80, 3, true).egg(0x3B3834, 0xD6C6A8).build());
        assertTrue(EntityList.ENTITY_EGGS.containsKey(FFD_CAT));
        ItemStack egg = LegacyItemIds.resolveItem(MODERN_EGG);
        assertSame(Items.SPAWN_EGG, egg.getItem());
        assertEquals(FFD_CAT, ItemMonsterPlacer.getNamedIdFrom(egg));
    }

    @Test
    public void keepsBothBundledRecipesExact() throws Exception {
        List<CentrifugeRecipe> all = CentrifugeRecipe.loadBundled(200, 10);
        check(all, "catnip_honeycomb", 250, 1, 250, 0.1, 0.01);
        check(all, "catnip_honeycomb_block", 700, 2, 1000, 0.2, 0.05);
    }

    private static void check(List<CentrifugeRecipe> all, String input, int ticks, int eggs, int volume,
                              double itemChance, double fluidChance) {
        ResourceLocation ingredient = new ResourceLocation("resourcefulbees", input);
        CentrifugeRecipe recipe = all.stream().filter(r -> r.ingredient.equals(ingredient)).findFirst().get();
        assertEquals(ticks, recipe.time);
        assertEquals(1, recipe.inputAmount);
        assertEquals(1, recipe.itemTemplates().size());
        assertEquals(MODERN_EGG, recipe.itemTemplates().get(0).id);
        assertEquals(eggs, recipe.itemTemplates().get(0).amount);
        assertEquals(1, recipe.fluidTemplates().size());
        assertEquals(new ResourceLocation("resourcefulbees:catnip_honey_fluid_source"), recipe.fluidTemplates().get(0).id);
        assertEquals(volume, recipe.fluidTemplates().get(0).amount);
        assertEquals(1, recipe.rollItems(fixed(Math.nextDown(itemChance))).size());
        assertTrue(recipe.rollItems(fixed(itemChance)).isEmpty());
        assertEquals(1, recipe.rollFluids(fixed(Math.nextDown(fluidChance))).size());
        assertTrue(recipe.rollFluids(fixed(fluidChance)).isEmpty());
    }

    private static Random fixed(double value) {
        return new Random() {
            @Override public double nextDouble() { return value; }
        };
    }
}
