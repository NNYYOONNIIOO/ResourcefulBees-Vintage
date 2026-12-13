package com.teamresourceful.resourcefulbees.data;

import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HoneycombDefinitionTest {
    @Rule public final TemporaryFolder fixture = new TemporaryFolder();

    @Test
    public void everyBundledCombHasModelsAndBothCraftingDirections() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.HONEYCOMB)) {
            HoneycombDefinition comb = HoneycombDefinition.load(defaults, id);
            for (ResourceLocation object : new ResourceLocation[]{comb.itemId(), comb.blockId()}) {
                assertResource(object, "models/item/");
                assertResource(object, "recipes/crafting/");
            }
            assertResource(comb.blockId(), "blockstates/");
        }
    }

    @Test
    public void rainbowKeepsResourcefulLibColorSteps() {
        LegacyColor tint = LegacyColor.parse("RAINBOW");
        assertTrue(tint.animated());
        assertEquals(0xFF0000, tint.rgbAt(0));
        assertEquals(0x01FE00, tint.rgbAt(254));
        assertEquals(0x00FE01, tint.rgbAt(255));
        assertEquals(0x0001FE, tint.rgbAt(508));
        assertEquals(0x0100FE, tint.rgbAt(509));
        assertEquals(0xFE0001, tint.rgbAt(762));
        assertEquals(tint.rgbAt(0), tint.rgbAt(763));
    }

    private static void assertResource(ResourceLocation id, String directory) throws Exception {
        String location = "/assets/" + id.getResourceDomain() + "/" + directory + id.getResourcePath() + ".json";
        try (java.io.InputStream data = HoneycombDefinitionTest.class.getResourceAsStream(location)) {
            assertNotNull(location, data);
        }
    }

    @Test
    public void registeredCombColorsUseTheUpstreamCodecWithItsFieldFallback() throws Exception {
        String[] colors = {null, "null", "[]", "true", "\"unknown\"", "\"#abc\"", "\"DarkBlue\"", "1122867",
                "{\"a\":7,\"r\":4,\"g\":5,\"b\":6}", "\"RaInBoW\""};
        int[] rgb = {0xffffff, 0xffffff, 0xffffff, 0xffffff, 0xffffff, 0x000abc, 0x00008b, 0x112233, 0x040506};
        Path config = fixture.newFolder("config").toPath();
        Path honeycombs = Files.createDirectories(config.resolve("honeycombs"));
        for (int i = 0; i < colors.length; i++) {
            String json = "{\"honeycomb\":{\"edible\":false,\"enchanted\":true";
            if (colors[i] != null) json += ",\"color\":" + colors[i];
            Files.write(honeycombs.resolve("test_" + i + ".json"), (json + "}}").getBytes(StandardCharsets.UTF_8));
        }
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        for (int i = 0; i < colors.length; i++) {
            HoneycombDefinition comb = HoneycombDefinition.load(defaults, new ResourceLocation("resourcefulbees", "test_" + i));
            assertNotNull(comb);
            assertFalse(comb.edible());
            assertTrue(comb.enchanted());
            assertNotNull(comb.blockId());
            if (i < rgb.length) assertEquals(colors[i], rgb[i], comb.tint().rgb());
            else assertTrue(comb.tint().animated());
        }
    }

    @Test
    public void combFlagsUseIndependentCodecFallbacksRatherThanCoercion() throws Exception {
        String[] authored = {"null", "0", "\"false\"", "\"true\"", "{}", "[true]", "false", "true"};
        Path config = fixture.newFolder("flag-config").toPath();
        Path honeycombs = Files.createDirectories(config.resolve("honeycombs"));
        for (int i = 0; i < authored.length; ++i) {
            String value = authored[i];
            String json = "{\"honeycomb\":{\"color\":\"#010203\",\"edible\":" + value
                    + ",\"block\":" + value + ",\"enchanted\":" + value + "}}";
            Files.write(honeycombs.resolve("flag_" + i + ".json"), json.getBytes(StandardCharsets.UTF_8));
        }
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        for (int i = 0; i < authored.length; ++i) {
            HoneycombDefinition comb = HoneycombDefinition.load(defaults, new ResourceLocation("resourcefulbees", "flag_" + i));
            assertNotNull(comb);
            assertEquals(authored[i], !"false".equals(authored[i]), comb.edible());
            assertEquals(authored[i], !"false".equals(authored[i]), comb.blockId() != null);
            assertEquals(authored[i], "true".equals(authored[i]), comb.enchanted());
            assertEquals(0x010203, comb.tint().rgb());
        }
    }

    @Test
    public void decodesTheUpstreamCoalVariation() throws Exception {
        HoneycombDefinition coal = HoneycombDefinition.load(BundledDefaults.load(), new ResourceLocation("resourcefulbees:coal"));
        assertEquals(new ResourceLocation("resourcefulbees:coal_honeycomb"), coal.itemId());
        assertEquals(new ResourceLocation("resourcefulbees:coal_honeycomb_block"), coal.blockId());
        assertEquals(0x303030, coal.tint().rgb());
        assertTrue(coal.edible());
    }
}
