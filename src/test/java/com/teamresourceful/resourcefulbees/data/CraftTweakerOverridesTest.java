package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CraftTweakerOverridesTest {
    private Path root;

    @Before
    public void setUp() throws IOException {
        root = Paths.get("build", "test-scratch", "crafttweaker-overrides", getClass().getSimpleName() + "-" + System.nanoTime());
        Files.createDirectories(root);
    }

    @After
    public void tearDown() throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted((left, right) -> right.compareTo(left)).forEach(path -> {
            try { Files.deleteIfExists(path); }
            catch (IOException failure) { throw new RuntimeException(failure); }
        });
    }

    @Test
    public void definitionAddAndRemoveUsesPersistentOverlay() throws Exception {
        ResourceLocation id = new ResourceLocation("resourcefulbees:crt_test_bee");
        JsonObject value = new JsonObject();
        value.addProperty("marker", "added");
        CraftTweakerDefinitionOverrides.add(root, BundledDefaults.Kind.BEE, id, value);

        Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> definitions = emptyDefinitions();
        CraftTweakerDefinitionOverrides.apply(root, definitions);
        assertEquals("added", definitions.get(BundledDefaults.Kind.BEE).get(id).get("marker").getAsString());

        CraftTweakerDefinitionOverrides.remove(root, BundledDefaults.Kind.BEE, id);
        definitions = emptyDefinitions();
        CraftTweakerDefinitionOverrides.apply(root, definitions);
        assertFalse(definitions.get(BundledDefaults.Kind.BEE).containsKey(id));
    }

    @Test
    public void startupCatalogReadsDefinitionOverlayAndTombstone() throws Exception {
        ResourceLocation added = new ResourceLocation("custom:crt_startup_bee");
        JsonObject value = new JsonObject();
        value.addProperty("resourcefulbees:core/v1", "fixture");
        CraftTweakerDefinitionOverrides.add(root, BundledDefaults.Kind.BEE, added, value);

        BundledDefaults loaded = BundledDefaults.loadStartup(root, false, false, false);
        assertTrue(loaded.ids(BundledDefaults.Kind.BEE).contains(added));
        assertEquals("fixture", loaded.definition(BundledDefaults.Kind.BEE, added).get()
                .get("resourcefulbees:core/v1").getAsString());

        ResourceLocation removed = new ResourceLocation("resourcefulbees:coal_bee");
        CraftTweakerDefinitionOverrides.remove(root, BundledDefaults.Kind.BEE, removed);
        loaded = BundledDefaults.loadStartup(root, false, false, false);
        assertFalse(loaded.ids(BundledDefaults.Kind.BEE).contains(removed));
    }

    @Test
    public void recipeAddAndRemoveOverridesRuntimeMap() throws Exception {
        CraftTweakerRecipeOverrides.configure(root);
        ResourceLocation id = new ResourceLocation("resourcefulbees:crt_test_recipe");
        JsonObject recipe = new JsonObject();
        recipe.addProperty("type", "resourcefulbees:centrifuge");
        CraftTweakerRecipeOverrides.add(id, recipe);

        Map<ResourceLocation, LegacyDataPacks.Resource> added = CraftTweakerRecipeOverrides.apply(new LinkedHashMap<>());
        assertTrue(added.containsKey(id));
        assertEquals("resourcefulbees:centrifuge", added.get(id).object().get("type").getAsString());

        CraftTweakerRecipeOverrides.remove(id);
        Map<ResourceLocation, LegacyDataPacks.Resource> removed = CraftTweakerRecipeOverrides.apply(added);
        assertFalse(removed.containsKey(id));
    }

    private static Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> emptyDefinitions() {
        Map<BundledDefaults.Kind, Map<ResourceLocation, JsonObject>> result = new EnumMap<>(BundledDefaults.Kind.class);
        for (BundledDefaults.Kind kind : BundledDefaults.Kind.values()) result.put(kind, new LinkedHashMap<>());
        return result;
    }
}
