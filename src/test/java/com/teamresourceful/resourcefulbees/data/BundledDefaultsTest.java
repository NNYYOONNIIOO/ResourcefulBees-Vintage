package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind.BEE;
import static com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind.HONEY;
import static com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind.HONEYCOMB;
import static com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind.TRAIT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class BundledDefaultsTest {
    @Test
    public void readsAllBuiltInDefinitionCategoriesAndOriginalSections() throws IOException {
        BundledDefaults catalog = BundledDefaults.load();
        assertEquals(25, catalog.ids(BEE).size());
        assertEquals(1, catalog.ids(HONEY).size());
        assertEquals(17, catalog.ids(HONEYCOMB).size());
        assertEquals(15, catalog.ids(TRAIT).size());
        JsonObject coal = get(catalog, BEE, "coal_bee");
        JsonObject coalCore = coal.getAsJsonObject("resourcefulbees:core/v1");
        assertEquals(600, coalCore.get("maxTimeInHive").getAsInt());
        assertEquals("minecraft:coal_block", coalCore.getAsJsonArray("flower").get(0).getAsString());
        assertEquals("resourcefulbees:ore", coal.getAsJsonObject("resourcefulbees:rendering/v1").get("model").getAsString());
        assertEquals("resourcefulbees:courier", get(catalog, BEE, "courier_bee")
                .getAsJsonObject("resourcefulbees:trait/v1").getAsJsonArray("traits").get(0).getAsString());
        assertEquals("rainbow", get(catalog, BEE, "rgbee_bee").getAsJsonObject("resourcefulbees:rendering/v1")
                .getAsJsonObject("colors").get("jarColor").getAsString());
        assertEquals("#minecraft:mushroom_grow_block", get(catalog, BEE, "crimson_fungus_bee")
                .getAsJsonObject("resourcefulbees:core/v1").get("flower").getAsString());
        assertEquals("rainbow", get(catalog, HONEY, "rainbow")
                .getAsJsonObject("resourcefulbees:bottle/v1").get("color").getAsString());
        assertFalse(catalog.definition(BEE, id("missing_bee")).isPresent());
    }

    @Test
    public void exposesDetachedDefinitions() throws IOException {
        BundledDefaults catalog = BundledDefaults.load();
        get(catalog, BEE, "coal_bee").remove("resourcefulbees:core/v1");
        assertTrue(get(catalog, BEE, "coal_bee").has("resourcefulbees:core/v1"));
    }

    @Test
    public void reportsBothFilesForDuplicateNormalizedIds() {
        IOException invalid = assertThrows(IOException.class, () -> BundledDefaults.load(path -> {
            if (path.endsWith("defaults.index")) {
                return bytes("default_bees/Coal.json\ndefault_bees/example/coal.json\n");
            }
            return bytes("{}");
        }));
        assertTrue(invalid.getMessage().contains("resourcefulbees:coal_bee"));
        assertTrue(invalid.getMessage().contains("default_bees/Coal.json"));
        assertTrue(invalid.getMessage().contains("default_bees/example/coal.json"));
    }

    @Test
    public void reportsTheInvalidInputPath() {
        IOException invalid = assertThrows(IOException.class, () -> BundledDefaults.load(path ->
                bytes(path.endsWith("defaults.index") ? "default_bees/Coal.json\n" : "{ \"broken\": ")));
        assertTrue(invalid.getMessage().contains("default_bees/Coal.json"));
    }

    private static ByteArrayInputStream bytes(String payload) {
        return new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject get(BundledDefaults catalog, BundledDefaults.Kind kind, String key) {
        return catalog.definition(kind, id(key)).get();
    }

    private static ResourceLocation id(String key) {
        return new ResourceLocation("resourcefulbees", key);
    }
}
