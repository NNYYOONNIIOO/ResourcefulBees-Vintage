package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;

public final class CraftingItemTagAssetsTest {
    @Test public void bundledWorkbenchRecipesKeepTheirUpstreamItemTags() throws IOException {
        assertTag("waxed_planks", "W", "c:wax");
        assertTag("crafting/bee_locator", "W", "c:wax");
        assertTag("crafting/basic_centrifuge", "H", "c:honeycombs");
        assertTag("flow_hive", "W", "c:wax");
        assertTag("t4_nest_upgrade", "S", "c:storage_blocks/wax");
        assertTag("t4_nest_upgrade", "M", "c:storage_blocks/honeycombs");
        assertTag("honey_pot", "C", "c:honeycombs");
        assertTag("honey_pot", "H", "c:honey_bottles");
        assertTag("honey_generator", "B", "c:buckets/honey");
        assertTag("honey_glass", "H", "c:honey_blocks");
    }

    private static void assertTag(String file, String key, String id) throws IOException {
        JsonObject recipe = LegacyDataPacks.bundled("/assets/resourcefulbees/recipes/" + file + ".json").object();
        JsonObject ingredient = recipe.getAsJsonObject("key").getAsJsonObject(key);
        assertEquals(file + " / " + key, "resourcefulbees:item_tag", ingredient.get("type").getAsString());
        assertEquals(file + " / " + key, id, ingredient.get("tag").getAsString());
    }
}
