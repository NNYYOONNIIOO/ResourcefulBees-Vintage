package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import static org.junit.Assert.*;

public class CompactCentrifugeTest {
    private static CentrifugeRecipe read(String items, String fluids) {
        JsonObject json = new JsonParser().parse("{type:'resourcefulbees:centrifuge',ingredient:'minecraft:stone',"
                + "itemOutputs:[{chance:0.85,pool:" + items + "}],fluidOutputs:[{pool:" + fluids + "}]}").getAsJsonObject();
        return CentrifugeRecipe.decode(new ResourceLocation("test:compact"), json, 200, 20);
    }

    @Test public void singleEntryDefaultsAndFluidAmount() {
        CentrifugeRecipe recipe = read("[['mekanism:ingot:0',9]]", "[{id:'resourcefulbees:honey_fluid_source',amount:900}]");
        assertEquals("mekanism:ingot/meta/0", recipe.itemTemplates().get(0).id.toString());
        assertEquals(9, recipe.itemTemplates().get(0).amount);
        assertEquals(1, recipe.itemTemplates().get(0).weight, 0);
        assertEquals(0.85, recipe.itemPools().get(0).chance, 0);
        assertEquals(900, recipe.fluidTemplates().get(0).amount);
    }

    @Test public void weightedEntriesMatchWrappedRecipes() {
        CentrifugeRecipe compact = read("[['minecraft:coal',2,3],['minecraft:dye:4',1,7]]", "[['minecraft:water',100]]");
        CentrifugeRecipe old = read("[{item:{id:'minecraft:coal',count:2},weight:3},{item:'minecraft:dye/meta/4',weight:7}]",
                "[{fluid:{id:'minecraft:water',amount:100}}]");
        for (int i = 0; i < 2; i++) {
            CentrifugeRecipe.Output a = old.itemTemplates().get(i), b = compact.itemTemplates().get(i);
            assertEquals(a.id, b.id);
            assertEquals(a.amount, b.amount);
            assertEquals(a.weight, b.weight, 0);
        }
        assertEquals(old.fluidTemplates().get(0).amount, compact.fluidTemplates().get(0).amount);
    }

    @Test public void malformedEntriesFail() {
        for (String items : new String[]{"[['a:b',1],['a:c',2]]", "[['a:b:32767',1]]", "[['a:b:-1',1]]",
                "[['a:b',0]]", "[['a:b',1.5]]", "[['a:b',2,0]]", "[['a:b',1,2,3]]"}) {
            assertThrows(IllegalArgumentException.class, () -> read(items, "[['minecraft:water',100]]"));
        }
    }
}
