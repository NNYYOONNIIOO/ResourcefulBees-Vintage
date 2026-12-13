package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import static org.junit.Assert.*;

public class BeekeeperVillagePoolTest {
    private static final ResourceLocation PLAINS = new ResourceLocation("farmers_future_delight", "village/plains/houses");

    @Test public void appendsExactlyOnceWithTheUpstreamWeightAndProjection() {
        JsonObject pool = pool("{\"weight\":3,\"element\":{\"element_type\":\"minecraft:empty_pool_element\"}}");
        JsonArray rows = pool.getAsJsonArray("elements");
        assertSame(pool, BeekeeperVillagePool.append(pool, PLAINS));
        assertEquals(2, rows.size());
        assertEquals("minecraft:empty", pool.get("fallback").getAsString());
        assertEquals(3, rows.get(0).getAsJsonObject().get("weight").getAsInt());
        JsonObject house = rows.get(1).getAsJsonObject(), element = house.getAsJsonObject("element");
        assertEquals(8, house.get("weight").getAsInt());
        assertEquals(BeekeeperVillagePool.HOUSE, element.get("location").getAsString());
        assertEquals("minecraft:legacy_single_pool_element", element.get("element_type").getAsString());
        assertEquals("minecraft:empty", element.get("processors").getAsString());
        assertEquals("rigid", element.get("projection").getAsString());
        BeekeeperVillagePool.append(pool, PLAINS);
        assertEquals(2, rows.size());
    }

    @Test public void leavesOtherPoolsAndExplicitWorldHouseWeightsAlone() {
        JsonObject other = pool("");
        for (String location : new String[]{"village/desert/houses", "village/plains/zombie/houses", "village/plains/streets"}) {
            BeekeeperVillagePool.append(other, new ResourceLocation("farmers_future_delight", location));
        }
        assertEquals(0, other.getAsJsonArray("elements").size());
        JsonObject explicit = pool("{\"weight\":2,\"element\":{\"location\":\"" + BeekeeperVillagePool.HOUSE + "\"}}");
        BeekeeperVillagePool.append(explicit, PLAINS);
        assertEquals(1, explicit.getAsJsonArray("elements").size());
        assertEquals(2, explicit.getAsJsonArray("elements").get(0).getAsJsonObject().get("weight").getAsInt());
    }

    @Test public void preservesOversizedAndMalformedPoolsForFfdValidation() {
        JsonObject malformed = pool("{\"weight\":\"not-a-number\",\"element\":{}}");
        BeekeeperVillagePool.append(malformed, PLAINS);
        assertEquals(1, malformed.getAsJsonArray("elements").size());
        JsonObject large = pool("");
        JsonArray rows = large.getAsJsonArray("elements");
        JsonObject heavy = new JsonParser().parse("{\"weight\":150,\"element\":{}}").getAsJsonObject();
        for (int i = 0; i < 55; i++) rows.add(heavy);
        BeekeeperVillagePool.append(large, PLAINS);
        assertEquals(55, rows.size());
    }

    private static JsonObject pool(String contents) {
        return new JsonParser().parse("{\"fallback\":\"minecraft:empty\",\"elements\":[" + contents + "]}").getAsJsonObject();
    }
}
