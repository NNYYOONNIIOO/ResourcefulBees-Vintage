package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.util.List;

import static com.teamresourceful.resourcefulbees.data.BeeDefinition.Layer.Effect.ENCHANTED;
import static com.teamresourceful.resourcefulbees.data.BeeDefinition.Layer.Effect.GLOW;
import static com.teamresourceful.resourcefulbees.data.BeeDefinition.Layer.Effect.NONE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class BeeLayerEffectDefinitionTest {
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "layer_effect_test_bee");
    private static final String RENDERING = "resourcefulbees:rendering/v1";
    private static final String FIRST = "{\"texture\":\"custom/first\",\"layerEffect\":\"glow\"}";
    private static final String LAST = "{\"texture\":\"custom/last\",\"layerEffect\":1,\"isPollen\":true,\"pulseFrequency\":5,\"bone\":\"left_wing\"}";

    @Test
    public void decodesCaseInsensitiveNamesAndKeepsTheAuthoredLayer() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        BeeDefinition.Layer glow = layer(defaults, "\"glow\"");
        assertEquals(GLOW, glow.effect());
        assertEquals("custom/bee_emissive", glow.texture());
        assertTrue(glow.pollen());
        assertEquals(ENCHANTED, layer(defaults, "\"eNcHaNtEd\"").effect());
        assertEquals(GLOW, layer(defaults, "\"GLOW\"").effect());
    }

    @Test
    public void readsJsonNumbersAsUpstreamOrdinals() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        assertEquals(NONE, layer(defaults, "0").effect());
        assertEquals(ENCHANTED, layer(defaults, "1").effect());
        assertEquals(GLOW, layer(defaults, "2").effect());
        // EnumCodec uses Codec.INT, not a separate JSON integer grammar.
        assertEquals(GLOW, layer(defaults, "2.9").effect());
    }

    @Test
    public void defaultsMissingAndNullEffectsToNone() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        assertEquals(NONE, layer(defaults, null).effect());
        assertEquals(NONE, layer(defaults, "null").effect());
    }

    @Test
    public void invalidEffectsDiscardTheWholeGroupInsteadOfCoercingOrRejectingTheBee() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (String value : new String[]{"\"2\"", "\" GLOW \"", "\"sparkle\"", "true", "-1", "3", "[2]", "[\"GLOW\"]"}) {
            String invalid = "{\"layerEffect\":" + value + "}";
            assertBaseWithoutLayers(defaults, "[" + FIRST + "," + invalid + "," + LAST + "]");
        }
    }

    @Test
    public void absentNullNonArrayAndNonObjectEntriesHaveNoLayers() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        assertTrue(BeeDefinition.decode(defaults, BEE, new JsonObject()).layers().isEmpty());
        for (String input : new String[]{null, "null", "{}", "\"layers\"", "7", "true", "[]"}) {
            assertBaseWithoutLayers(defaults, input);
        }
        for (String entry : new String[]{"null", "[]", "\"body\"", "3", "true"}) {
            assertBaseWithoutLayers(defaults, "[" + entry + "," + FIRST + "]");
            assertBaseWithoutLayers(defaults, "[" + FIRST + "," + entry + "]");
        }
    }

    @Test
    public void invalidLayerFieldsDiscardValidSiblingsBeforeAndAfterThem() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (String fields : new String[]{
                "\"texture\":\"other:bee\"", "\"texture\":\"Custom/Bee\"", "\"texture\":[\"custom/bee\"]", "\"texture\":2",
                "\"color\":[\"rainbow\"]", "\"color\":false", "\"isPollen\":\"true\"", "\"isPollen\":1",
                "\"pulseFrequency\":0", "\"pulseFrequency\":4.99", "\"pulseFrequency\":100.01", "\"pulseFrequency\":\"10\"", "\"pulseFrequency\":1e400",
                "\"bone\":[\"body\"]", "\"bone\":4"}) {
            assertBaseWithoutLayers(defaults, "[" + FIRST + ",{ " + fields + " }," + LAST + "]");
        }
    }

    @Test
    public void validLayersKeepAuthoredOrderAndMissingOrNullFieldsDefaultInPlace() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        String nulls = "{\"texture\":null,\"color\":null,\"layerEffect\":null,\"isPollen\":null,\"pulseFrequency\":null,\"bone\":null}";
        String highPulse = "{\"texture\":\"\",\"pulseFrequency\":100,\"bone\":\"\"}";
        List<BeeDefinition.Layer> layers = decodeLayers(defaults, "[" + FIRST + "," + nulls + "," + LAST + "," + highPulse + "]").layers();
        assertEquals(4, layers.size());
        assertEquals("custom/first", layers.get(0).texture());
        assertEquals(GLOW, layers.get(0).effect());
        assertEquals(0.0F, layers.get(0).pulseFrequency(), 0.0F);
        BeeDefinition.Layer defaultLayer = layers.get(1);
        assertEquals("missing_texture", defaultLayer.texture());
        assertEquals(0xffffff, defaultLayer.color().rgb());
        assertEquals(NONE, defaultLayer.effect());
        assertFalse(defaultLayer.pollen());
        assertEquals(0.0F, defaultLayer.pulseFrequency(), 0.0F);
        assertEquals("body", defaultLayer.bone());
        assertEquals("custom/last", layers.get(2).texture());
        assertEquals(ENCHANTED, layers.get(2).effect());
        assertTrue(layers.get(2).pollen());
        assertEquals(5.0F, layers.get(2).pulseFrequency(), 0.0F);
        assertEquals("left_wing", layers.get(2).bone());
        assertEquals("", layers.get(3).texture());
        assertEquals(100.0F, layers.get(3).pulseFrequency(), 0.0F);
        assertEquals("", layers.get(3).bone());
        assertThrows(UnsupportedOperationException.class, () -> layers.add(defaultLayer));
    }

    @Test
    public void repeatedLayersKeepTheirFirstPositionAfterFieldDecoding() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        String first = "{\"texture\":\"custom/start\",\"color\":\"#112233\",\"layerEffect\":\"glow\","
                + "\"isPollen\":true,\"pulseFrequency\":17.5,\"bone\":\"wing\"}";
        String equivalent = "{\"texture\":\"custom/start\",\"color\":1122867,\"layerEffect\":2.9,"
                + "\"isPollen\":true,\"pulseFrequency\":17.50000001,\"bone\":\"wing\",\"ignored\":true}";
        List<BeeDefinition.Layer> layers = decodeLayers(defaults,
                "[" + first + "," + FIRST + "," + equivalent + "," + LAST + "," + FIRST + "," + first + "]").layers();
        assertTextures(layers, "custom/start", "custom/first", "custom/last");
        assertEquals(GLOW, layers.get(0).effect());
        assertEquals(17.5F, layers.get(0).pulseFrequency(), 0.0F);
        assertEquals("wing", layers.get(0).bone());
        assertTrue(layers.get(0).pollen());
        assertThrows(UnsupportedOperationException.class, () -> layers.remove(0));
        assertBaseWithoutLayers(defaults, "[" + first + "," + equivalent + ",{\"pulseFrequency\":0}," + LAST + "]");
    }

    @Test
    public void textureEqualityIncludesTheAngryIdentifier() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        String explicit = "{\"texture\":\"missing_texture\"}";
        // The default and authored values have the same normal identifier, but only the latter appends _angry.
        assertTextures(decodeLayers(defaults, "[{}," + FIRST + ",{\"texture\":null}," + explicit + "," + explicit + ",{}]").layers(),
                "missing_texture", "custom/first", "missing_texture");
    }

    @Test
    public void namedAndDefaultColorsAreNotJustTheirVisibleRgb() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        List<BeeDefinition.Layer> cyan = decodeLayers(defaults, "[{\"color\":\"AQUA\"}," + FIRST
                + ",{\"color\":\"aqua\"},{\"color\":\"cyan\"},{\"color\":\"#00ffff\"},{\"color\":65535},"
                + "{\"color\":{\"r\":0,\"g\":255,\"b\":255,\"a\":0}}]").layers();
        assertTextures(cyan, "missing_texture", "custom/first", "missing_texture", "missing_texture");
        for (int i : new int[]{0, 2, 3}) assertEquals(0x00ffff, cyan.get(i).color().rgb());

        List<BeeDefinition.Layer> white = decodeLayers(defaults, "[{\"color\":\"not-a-color\"}," + FIRST
                + ",{},{\"color\":null},{\"color\":\"#not-hex\"},{\"color\":\"#ffffff\"},{\"color\":16777215},"
                + "{\"color\":\"WHITE\"},{\"color\":{}},{\"color\":\"#ffffffff\"}]").layers();
        assertTextures(white, "missing_texture", "custom/first", "missing_texture", "missing_texture", "missing_texture");
        for (BeeDefinition.Layer layer : white) assertEquals(0xffffff, layer.color().rgb());

        List<BeeDefinition.Layer> rainbow = decodeLayers(defaults, "[{\"color\":\"rainbow\"}," + FIRST
                + ",{\"color\":\"RAINBOW\"},{\"color\":\"red\"},{\"color\":\"#ff0000\"},{\"color\":16711680}]").layers();
        assertTextures(rainbow, "missing_texture", "custom/first", "missing_texture", "missing_texture");
        assertTrue(rainbow.get(0).color().animated());
        assertFalse(rainbow.get(2).color().animated());
        assertFalse(rainbow.get(3).color().animated());
    }

    @Test
    public void packedAlphaParticipatesInEqualityWithoutChangingTheRenderedRgb() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        List<BeeDefinition.Layer> layers = decodeLayers(defaults, "[{\"color\":{\"r\":18,\"g\":52,\"b\":86}}," + FIRST
                + ",{\"color\":\"#ff123456\"},{\"color\":{\"r\":18,\"g\":52,\"b\":86,\"a\":0}},{\"color\":1193046},"
                + "{\"color\":{\"r\":18,\"g\":52,\"b\":86,\"a\":127}},{\"color\":\"0x7f123456\"}]").layers();
        assertTextures(layers, "missing_texture", "custom/first", "missing_texture", "missing_texture");
        for (int i : new int[]{0, 2, 3}) assertEquals(0x123456, layers.get(i).color().rgb());

        // Color.equals compares the packed value, not the source components. Components are shifted without masks.
        List<BeeDefinition.Layer> spilled = decodeLayers(defaults, "[{\"color\":{\"r\":256,\"g\":0,\"b\":0,\"a\":0}},"
                + FIRST + ",{\"color\":16777216},{\"color\":0}]").layers();
        assertTextures(spilled, "missing_texture", "custom/first", "missing_texture");
        assertEquals(0, spilled.get(0).color().rgb());
        assertEquals(0, spilled.get(2).color().rgb());
    }

    @Test
    public void allDecodedRecordFieldsParticipateInLayerEquality() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        assertTextures(decodeLayers(defaults, "[{}, {\"isPollen\":true}, {\"layerEffect\":2},"
                + "{\"pulseFrequency\":5}, {\"bone\":\"wing\"}, {\"texture\":\"wing\"},"
                + "{\"layerEffect\":\"NONE\",\"bone\":\"body\",\"isPollen\":false}]").layers(),
                "missing_texture", "missing_texture", "missing_texture", "missing_texture", "missing_texture", "wing");
    }

    @Test
    public void successfulUpstreamColorFormsDoNotInvalidateAGroup() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        String[] values = {"\"not-a-color\"", "\"#abc\"", "\"0x12345678\"", "\"RebeccaPurple\"", "42.9", "{\"r\":1,\"g\":true,\"b\":2,\"a\":0}", "\"RAINBOW\""};
        int[] fixed = {0xffffff, 0x000abc, 0x345678, 0x663399, 0x00002a, 0x01ff02};
        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            List<BeeDefinition.Layer> layers = decodeLayers(defaults, "[" + FIRST + ",{\"color\":" + value + "}," + LAST + "]").layers();
            assertEquals(value, 3, layers.size());
            if (i < fixed.length) assertEquals(value, fixed[i], layers.get(1).color().rgb());
            else assertTrue(value, layers.get(1).color().animated());
        }
    }

    @Test
    public void eggAndJarTintsUseTheSameColorCodecAsLayers() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        String[] fields = {"", "\"colors\":null", "\"colors\":{}", "\"colors\":{\"spawnEgg\":null,\"jarColor\":null}",
                "\"colors\":{\"spawnEgg\":\"not-a-color\",\"jarColor\":\"#abc\"}",
                "\"colors\":{\"spawnEgg\":\"RebeccaPurple\",\"jarColor\":1122867}",
                "\"colors\":{\"spawnEgg\":{\"r\":4,\"g\":5,\"b\":6,\"a\":7},\"jarColor\":\"0x12345678\"}"};
        int[] egg = {0xffffff, 0xffffff, 0xffffff, 0xffffff, 0xffffff, 0x663399, 0x040506};
        int[] jar = {0xffffff, 0xffffff, 0xffffff, 0xffffff, 0x000abc, 0x112233, 0x345678};
        for (int i = 0; i < fields.length; i++) {
            BeeDefinition bee = decodeRendering(defaults, fields[i]);
            assertEquals(fields[i], egg[i], bee.eggColor());
            assertEquals(fields[i], jar[i], bee.jarColor().rgb());
        }
        BeeDefinition rainbow = decodeRendering(defaults, "\"colors\":{\"spawnEgg\":\"#123456\",\"jarColor\":\"RAINBOW\"}");
        assertEquals(0x123456, rainbow.eggColor());
        assertTrue(rainbow.jarColor().animated());
        assertEquals(0xff0000, rainbow.jarColor().rgbAt(0));
        assertEquals(0x00fe01, rainbow.jarColor().rgbAt(255));
    }

    @Test
    public void optionalBaseRenderFieldsFollowTheFixedCodecs() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        BeeDefinition omitted = decodeRendering(defaults, "");
        BeeDefinition nullable = decodeRendering(defaults, "\"texture\":null,\"model\":null,\"animation\":null,\"sizeModifier\":null");
        for (BeeDefinition data : new BeeDefinition[]{omitted, nullable}) {
            assertEquals(new ResourceLocation("resourcefulbees", "base"), data.model());
            assertEquals(new ResourceLocation("resourcefulbees", "bee"), data.animation());
            assertEquals("missing_texture", data.texture());
            assertEquals(1.0F, data.sizeModifier(), 0.0F);
        }
        BeeDefinition custom = decodeRendering(defaults,
                "\"texture\":\"custom/worker\",\"model\":\"x:odd/worker\",\"animation\":\"bee\",\"sizeModifier\":1.75");
        assertEquals(new ResourceLocation("x", "odd/worker"), custom.model());
        assertEquals(new ResourceLocation("minecraft", "bee"), custom.animation());
        assertEquals("custom/worker", custom.texture());
        assertEquals(1.75F, custom.sizeModifier(), 0.0F);
        assertEquals("", decodeRendering(defaults, "\"texture\":\"\"").texture());
        assertEquals(0.5F, decodeRendering(defaults, "\"sizeModifier\":0.49999999").sizeModifier(), 0.0F);
        BeeDefinition emptyIds = decodeRendering(defaults, "\"model\":\":foo\",\"animation\":\"m:\"");
        assertEquals(new ResourceLocation("minecraft", "foo"), emptyIds.model());
        assertEquals(new ResourceLocation("m", ""), emptyIds.animation());
        assertEquals(new ResourceLocation("minecraft", ""), decodeRendering(defaults, "\"model\":\":\"").model());
    }

    @Test
    public void invalidBaseRenderScalarsAndPathsAreNotCoerced() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (String fields : new String[]{"\"model\":\"resourcefulbees:Base\"", "\"model\":42", "\"animation\":true",
                "\"animation\":\"x:y:z\"", "\"texture\":\"minecraft:bee\"", "\"texture\":\"Bee\"", "\"texture\":true",
                "\"texture\":[\"bee\"]", "\"sizeModifier\":\"1.5\"", "\"sizeModifier\":2.01"}) {
            IllegalArgumentException error = assertThrows(fields, IllegalArgumentException.class, () -> decodeRendering(defaults, fields));
            assertTrue(error.getMessage(), error.getMessage().contains(BEE.toString()));
        }
    }

    private static BeeDefinition decodeRendering(BundledDefaults defaults, String fields) {
        JsonObject raw = new JsonParser().parse("{\"" + RENDERING + "\":{" + fields + "}}").getAsJsonObject();
        return BeeDefinition.decode(defaults, BEE, raw);
    }

    @Test
    public void invalidNonLayerFieldsStillRejectTheDefinitionWithItsId() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (String field : new String[]{
                "\"sizeModifier\":2.1", "\"texture\":{}", "\"model\":[]", "\"animation\":{}",
                "\"colors\":{\"spawnEgg\":[]}", "\"colors\":{\"jarColor\":true}", "\"colors\":[]"}) {
            JsonObject raw = new JsonParser().parse("{\"" + RENDERING + "\":{" + field + ",\"layers\":[null]}}").getAsJsonObject();
            IllegalArgumentException error = assertThrows(field, IllegalArgumentException.class, () -> BeeDefinition.decode(defaults, BEE, raw));
            assertTrue(error.getMessage(), error.getMessage().contains(BEE.toString()));
        }
        for (String raw : new String[]{"{\"" + RENDERING + "\":[]}",
                "{\"resourcefulbees:core/v1\":{\"maxTimeInHive\":1},\"" + RENDERING + "\":{\"layers\":[null]}}"}) {
            IllegalArgumentException error = assertThrows(raw, IllegalArgumentException.class,
                    () -> BeeDefinition.decode(defaults, BEE, new JsonParser().parse(raw).getAsJsonObject()));
            assertTrue(error.getMessage(), error.getMessage().contains(BEE.toString()));
        }
    }

    private static void assertTextures(List<BeeDefinition.Layer> layers, String... textures) {
        assertEquals(textures.length, layers.size());
        for (int i = 0; i < textures.length; i++) assertEquals(textures[i], layers.get(i).texture());
    }

    private static void assertBaseWithoutLayers(BundledDefaults defaults, String input) {
        BeeDefinition bee = decodeLayers(defaults, input);
        assertTrue(input, bee.layers().isEmpty());
        assertEquals(BEE, bee.id());
        assertEquals("custom/bee", bee.texture());
        assertEquals(new ResourceLocation("resourcefulbees:other"), bee.model());
        assertEquals(new ResourceLocation("resourcefulbees:other_anim"), bee.animation());
        assertEquals(1.5F, bee.sizeModifier(), 0.0F);
        assertEquals(0xabcdef, bee.eggColor());
        assertEquals(0x112233, bee.jarColor().rgb());
    }

    private static BeeDefinition decodeLayers(BundledDefaults defaults, String layersJson) {
        String fields = "\"texture\":\"custom/bee\",\"model\":\"resourcefulbees:other\",\"animation\":\"resourcefulbees:other_anim\"," +
                "\"sizeModifier\":1.5,\"colors\":{\"spawnEgg\":\"#ABCDEF\",\"jarColor\":\"#112233\"}";
        if (layersJson != null) fields += ",\"layers\":" + layersJson;
        JsonObject raw = new JsonParser().parse("{\"" + RENDERING + "\":{" + fields + "}}").getAsJsonObject();
        return BeeDefinition.decode(defaults, BEE, raw);
    }

    private static BeeDefinition.Layer layer(BundledDefaults defaults, String effectJson) {
        String fields = "\"texture\":\"custom/bee_emissive\",\"isPollen\":true";
        if (effectJson != null) fields += ",\"layerEffect\":" + effectJson;
        List<BeeDefinition.Layer> layers = decodeLayers(defaults, "[{" + fields + "}]").layers();
        assertEquals(1, layers.size());
        return layers.get(0);
    }
}
