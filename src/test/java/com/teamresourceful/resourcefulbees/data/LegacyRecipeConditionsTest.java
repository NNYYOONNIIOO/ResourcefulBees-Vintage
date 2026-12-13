package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.*;

public class LegacyRecipeConditionsTest {
    @Test public void stockConditionsFollowThePinnedCodecFieldNames() {
        assertTrue(enabled("[]"));
        assertTrue(enabled("[{\"type\":\"neoforge:always\"}]"));
        assertFalse(enabled("[{\"type\":\"neoforge:never\"}]"));
        assertTrue(enabled("[{\"type\":\"neoforge:and\",\"values\":["
                + "{\"type\":\"neoforge:mod_loaded\",\"modid\":\"loaded\"},"
                + "{\"type\":\"neoforge:not\",\"value\":{\"type\":\"neoforge:or\",\"values\":["
                + "{\"type\":\"neoforge:mod_loaded\",\"modid\":\"not_loaded\"},{\"type\":\"neoforge:never\"}]}}]}]"));
    }

    @Test public void rejectsUnsupportedOrMalformedEvenAfterAConditionReturnsFalse() {
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class,
                () -> enabled("[{\"type\":\"neoforge:never\"},{\"type\":\"pack:unsupported\"}]"));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("pack:unsupported"));
        assertThrows(IllegalArgumentException.class, () -> enabled("[{\"type\":\"neoforge:mod_loaded\",\"modid\":4}]"));
    }

    @Test public void selectsWrappedPayloadAndDoesNotMutateRawRecipe() {
        JsonObject recipe = json("{\"type\":\"another:decoy\",\"neoforge:conditions\":[{\"type\":\"neoforge:mod_loaded\","
                + "\"modid\":\"loaded\"}],\"neoforge:value\":{\"type\":\"resourcefulbees:centrifuge\",\"rotations\":7}}");
        assertSame(recipe.getAsJsonObject("neoforge:value"),
                LegacyRecipeConditions.select(recipe, "resourcefulbees:centrifuge", "loaded"::equals));
        assertNull(LegacyRecipeConditions.select(recipe, "resourcefulbees:solidification", id -> { throw new AssertionError(id); }));
        assertNull(LegacyRecipeConditions.select(recipe, "resourcefulbees:centrifuge", id -> false));
        assertTrue(recipe.has("neoforge:conditions"));
    }

    @Test public void emptyOrNullEnvelopeUsesThePinnedInlineRules() {
        JsonObject inline = json("{\"type\":\"resourcefulbees:centrifuge\",\"neoforge:conditions\":[],\"neoforge:value\":null}");
        JsonObject selected = LegacyRecipeConditions.select(inline, "resourcefulbees:centrifuge");
        assertFalse(selected.has("neoforge:conditions"));
        assertTrue(inline.has("neoforge:conditions"));
        JsonObject plain = json("{\"type\":\"resourcefulbees:centrifuge\",\"neoforge:conditions\":null,\"neoforge:value\":false}");
        assertSame(plain, LegacyRecipeConditions.select(plain, "resourcefulbees:centrifuge"));
    }

    @Test public void disabledFileDoesNotDecodeCarrierButStillDecodesTheConditionTree() {
        JsonObject disabled = json("{\"type\":[],\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}],\"neoforge:value\":false}");
        assertNull(LegacyRecipeConditions.select(disabled, "resourcefulbees:centrifuge"));
        JsonObject enabled = json("{\"neoforge:conditions\":[{\"type\":\"neoforge:always\"}],\"neoforge:value\":false}");
        IllegalArgumentException bad = assertThrows(IllegalArgumentException.class,
                () -> LegacyRecipeConditions.select(enabled, "resourcefulbees:centrifuge"));
        assertTrue(bad.getMessage(), bad.getMessage().contains("neoforge:value"));
        JsonObject unknown = json("{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"},{\"type\":\"pack:unsupported\"}]}");
        assertThrows(IllegalArgumentException.class, () -> LegacyRecipeConditions.select(unknown, "resourcefulbees:centrifuge"));
    }

    private static JsonObject json(String raw) { return new JsonParser().parse(raw).getAsJsonObject(); }

    private static boolean enabled(String conditions) {
        JsonObject recipe = new JsonObject();
        recipe.add("neoforge:conditions", new JsonParser().parse(conditions));
        return LegacyRecipeConditions.enabled(recipe, "loaded"::equals);
    }
}
