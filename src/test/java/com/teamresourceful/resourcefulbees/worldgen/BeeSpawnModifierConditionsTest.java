package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.function.Predicate;

import static org.junit.Assert.*;

public class BeeSpawnModifierConditionsTest {
    @Test public void nestedLogicUsesTheLiteralTargetModId() {
        JsonObject modifier = withConditions(
                "{\"type\":\"neoforge:and\",\"values\":["
                        + "{\"type\":\"neoforge:or\",\"values\":["
                        + "{\"type\":\"neoforge:never\"},"
                        + "{\"type\":\"neoforge:mod_loaded\",\"modid\":\"farmers_future_delight\"}]},"
                        + "{\"type\":\"neoforge:not\",\"value\":{\"type\":\"neoforge:mod_loaded\",\"modid\":\"other_mod\"}}]}");
        Predicate<String> ffd = "farmers_future_delight"::equals;
        assertSame(modifier, BeeSpawnModifierConditions.select(modifier, ffd));
        assertNull(BeeSpawnModifierConditions.select(modifier, id -> false));
        assertNull(BeeSpawnModifierConditions.select(modifier, id -> true));
    }

    @Test public void emptyAndAndOrHaveTheFixedCodecIdentities() {
        assertNotNull(BeeSpawnModifierConditions.select(withConditions("{\"type\":\"neoforge:and\",\"values\":[]}"), id -> false));
        assertNull(BeeSpawnModifierConditions.select(withConditions("{\"type\":\"neoforge:or\",\"values\":[]}"), id -> false));
    }

    private static JsonObject withConditions(String conditions) {
        return new JsonParser().parse("{\"neoforge:conditions\":[" + conditions + "]}").getAsJsonObject();
    }
}
