package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.Collections;

import static org.junit.Assert.*;

public class BeeBreedingDefaultsTest {
    private static final String BREEDING = "resourcefulbees:breeding/v1";
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "breeding_defaults_test");
    private static final ResourceLocation POPPY = new ResourceLocation("minecraft", "poppy");
    private static BundledDefaults defaults;

    @BeforeClass
    public static void loadDefinitions() throws IOException {
        defaults = BundledDefaults.load(true, true);
    }

    @Test
    public void usesSerializerFallbackWhenBreedingSectionIsOmitted() {
        assertDefaults(BeeDefinition.decode(defaults, BEE, new JsonObject()), 0, 0, 0);
    }

    @Test
    public void usesFieldDefaultsWhenBreedingSectionIsPresentButEmpty() {
        assertDefaults(decodeBreeding("{}"), 1, 6000, -24000);
    }

    @Test
    public void usesSerializerFallbackForBundledDevAndSupporterBeesWithoutBreeding() {
        for (String species : new String[] {"kitten_bee", "oreo_bee", "starry_bee", "yeti_bee", "abbee_bee"}) {
            ResourceLocation id = new ResourceLocation("resourcefulbees", species);
            assertFalse(species, defaults.definition(BundledDefaults.Kind.BEE, id).get().has(BREEDING));
            assertDefaults(BeeDefinition.load(defaults, id), 0, 0, 0);
        }
    }

    @Test
    public void keepsExplicitFeedAndAllowsZeroDelaysWithinTheSection() {
        BeeDefinition bee = decodeBreeding("{\"feedItems\":\"minecraft:lava_bucket\",\"feedReturnItem\":\"minecraft:bucket\","
                + "\"feedAmount\":2,\"breedDelay\":0,\"childGrowthDelay\":0}");
        assertEquals(Collections.singleton(new ResourceLocation("minecraft", "lava_bucket")), bee.feedItems().ids());
        assertEquals(new ResourceLocation("minecraft", "bucket"), bee.feedReturnItem().get().itemId());
        assertEquals(2, bee.feedAmount());
        assertEquals(0, bee.breedDelay());
        assertEquals(0, bee.childGrowthDelay());
    }

    @Test
    public void treatsNullReturnAsAbsentAndLeavesAnUnavailableDeclarationUnbound() {
        assertFalse(decodeBreeding("{\"feedReturnItem\":null}").feedReturnItem().isPresent());
        BeeDefinition bee = decodeBreeding("{\"feedReturnItem\":{\"id\":\"addon:absent\",\"count\":7}}");
        assertEquals(new ResourceLocation("addon", "absent"), bee.feedReturnItem().get().itemId());
        assertEquals(7, bee.feedReturnItem().get().toJson().get("count").getAsInt());
    }

    @Test
    public void normalizesTemplateCountsLikeThePinnedCodecAndKeepsAnIndependentPatch() {
        for (String count : new String[] {"2.75", "4294967298"}) {
            BeeDefinition bee = decodeBreeding("{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"count\":" + count + "}}");
            assertEquals(2, bee.feedReturnItem().get().toJson().get("count").getAsInt());
        }
        BeeDefinition withDefault = decodeBreeding("{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"count\":null}}");
        assertFalse(withDefault.feedReturnItem().get().toJson().has("count"));

        JsonObject raw = new JsonParser().parse("{\"" + BREEDING + "\":{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"count\":99,"
                + "\"components\":{\"minecraft:custom_data\":{\"independent\":true}}}}}").getAsJsonObject();
        JsonObject original = raw.getAsJsonObject(BREEDING).getAsJsonObject("feedReturnItem");
        BeeDefinition bee = BeeDefinition.decode(defaults, BEE, raw);
        JsonObject copy = bee.feedReturnItem().get().toJson();
        original.getAsJsonObject("components").remove("minecraft:custom_data");
        copy.getAsJsonObject("components").remove("minecraft:custom_data");
        JsonObject serialized = bee.feedReturnItem().get().toJson();
        assertEquals(99, serialized.get("count").getAsInt());
        assertTrue(serialized.getAsJsonObject("components").getAsJsonObject("minecraft:custom_data").get("independent").getAsBoolean());
    }

    @Test
    public void rejectsMalformedSectionsAndInvalidExplicitValuesRatherThanUsingTheFallback() {
        for (String value : new String[] {"null", "[]", "0", "{\"feedAmount\":0}", "{\"feedAmount\":-1}",
                "{\"feedAmount\":null}", "{\"breedDelay\":-1}", "{\"childGrowthDelay\":1}",
                "{\"feedReturnItem\":false}", "{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"count\":0}}",
                "{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"count\":100}}",
                "{\"feedReturnItem\":{\"id\":\"minecraft:bucket\",\"components\":[]}}"}) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> decodeBreeding(value));
            assertTrue(error.getMessage(), error.getMessage().contains(BEE.toString()));
        }
    }

    @Test
    public void familyCodecDefaultsOptionalNullButRetainsNumericZeroAndDuplicateDeclarations() {
        assertDefaults(decodeBreeding("{\"families\":null}"), 1, 6000, -24000);
        assertDefaults(decodeBreeding("{\"families\":[]}"), 1, 6000, -24000);
        String base = "{\"parent1\":\"resourcefulbees:coal_bee\",\"parent2\":\"resourcefulbees:skeleton_bee\"";
        BeeDefinition.Family absent = decodeFamily(base + "}");
        BeeDefinition.Family absentNull = decodeFamily(base + ",\"weight\":null,\"chance\":null}");
        for (BeeDefinition.Family family : new BeeDefinition.Family[]{absent, absentNull}) {
            assertEquals(10.0D, family.weight(), 0.0D);
            assertEquals(1.0D, family.chance(), 0.0D);
        }
        BeeDefinition.Family zero = decodeFamily(base + ",\"weight\":0,\"chance\":0}");
        assertEquals(0.0D, zero.weight(), 0.0D);
        assertEquals(0.0D, zero.chance(), 0.0D);
        assertEquals(2, decodeBreeding("{\"families\":[" + base + "}," + base + "}]}").families().size());
    }

    @Test
    public void familyCodecRejectsNumericCoercionAndSignedNegativeZero() {
        String base = "{\"parent1\":\"resourcefulbees:coal_bee\",\"parent2\":\"resourcefulbees:skeleton_bee\"";
        for (String key : new String[]{"weight", "chance"}) {
            for (String raw : new String[]{"false", "true", "\"0.5\"", "[]", "[0.5]", "{}", "-0.0", "-0.5", "1e309"}) {
                assertThrows(key + ": " + raw, IllegalArgumentException.class,
                        () -> decodeFamily(base + ",\"" + key + "\":" + raw + "}"));
            }
        }
        assertEquals(1.5D, decodeFamily(base + ",\"weight\":1.5}").weight(), 0.0D);
        assertThrows(IllegalArgumentException.class, () -> decodeFamily(base + ",\"chance\":1.5}"));
        assertThrows(IllegalArgumentException.class, () -> decodeBreeding("{\"families\":{}}"));
        assertThrows(IllegalArgumentException.class, () -> decodeBreeding("{\"families\":[null]}"));
    }

    @Test
    public void familyCodecUsesRawIdentifierGrammarNotTheLegacyLowercasingConstructor() {
        String base = "{\"parent2\":\"resourcefulbees:skeleton_bee\"";
        assertThrows(IllegalArgumentException.class, () -> decodeFamily(base + "}"));
        for (String raw : new String[]{"null", "true", "123", "[\"rb:a\"]", "\"#rb:flowers\"", "\"RB:Coal_Bee\"", "\"rb:a:b\"", "\" abc\""}) {
            assertThrows(raw, IllegalArgumentException.class, () -> decodeFamily(base + ",\"parent1\":" + raw + "}"));
        }
        for (String[] value : new String[][]{{"coal_bee", "minecraft", "coal_bee"},
                {":coal_bee", "minecraft", "coal_bee"}, {"", "minecraft", ""},
                {"b:coal_bee", "b", "coal_bee"}, {"rb:", "rb", ""}, {"rb:a/b", "rb", "a/b"}}) {
            assertEquals(new ResourceLocation(value[1], value[2]), decodeFamily(base + ",\"parent1\":\"" + value[0] + "\"}").first());
        }
    }

    private static BeeDefinition.Family decodeFamily(String raw) {
        return decodeBreeding("{\"families\":[" + raw + "]}").families().get(0);
    }

    private static BeeDefinition decodeBreeding(String value) {
        JsonObject raw = new JsonParser().parse("{\"" + BREEDING + "\":" + value + "}").getAsJsonObject();
        return BeeDefinition.decode(defaults, BEE, raw);
    }

    private static void assertDefaults(BeeDefinition bee, int feedAmount, int breedDelay, int childGrowthDelay) {
        String id = bee.id().toString();
        assertEquals(id, Collections.singleton(POPPY), bee.feedItems().ids());
        assertFalse(id, bee.feedItems().tag().isPresent());
        assertFalse(id, bee.feedReturnItem().isPresent());
        assertTrue(id, bee.families().isEmpty());
        assertEquals(id, feedAmount, bee.feedAmount());
        assertEquals(id, breedDelay, bee.breedDelay());
        assertEquals(id, childGrowthDelay, bee.childGrowthDelay());
    }
}
