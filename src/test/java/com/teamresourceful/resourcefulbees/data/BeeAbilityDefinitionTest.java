package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition.Type;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class BeeAbilityDefinitionTest {
    private static final ResourceLocation INSTANCE_ID = new ResourceLocation("p", "bees/pollination");

    @Test
    public void builtinDefinitionsMatchAllEightUpstreamDefaults() {
        assertEquals(8, BeeAbilityDefinition.builtins().size());
        assertEquals(8, Type.values().length);

        BeeAbilityDefinition teleport = builtin("teleport", Type.TELEPORT, "ender_pearl");
        assertEquals(150, teleport.cooldown());
        assertEquals(8.0D, teleport.range(), 0.0D);

        BeeAbilityDefinition slimy = builtin("slimy", Type.SLIMY, "slime_ball");
        assertEquals(8, slimy.particleCount());
        assertEquals(0.5F, slimy.particleSpread(), 0.0F);
        assertEquals(0.4F, slimy.soundVolume(), 0.0F);

        BeeAbilityDefinition flammable = builtin("flammable", Type.FLAMMABLE, "blaze_powder");
        assertEquals(150, flammable.cooldown());
        assertEquals(3, flammable.duration());

        BeeAbilityDefinition angry = builtin("angry", Type.ANGRY, "iron_axe");
        assertEquals(20.0D, angry.targetRange(), 0.0D);
        assertEquals(1000, angry.angerDuration());

        assertTrue(builtin("sculk", Type.SCULK, "sculk_catalyst").parameters().isEmpty());
        assertTrue(builtin("spider", Type.SPIDER, "cobweb").parameters().isEmpty());

        BeeAbilityDefinition clingy = builtin("clingy", Type.CLINGY, "lead");
        assertEquals(12.0D, clingy.followRange(), 0.0D);
        assertEquals(1.0D, clingy.speedModifier(), 0.0D);
        assertEquals(2.0D, clingy.stopDistance(), 0.0D);
        assertEquals(3.0D, clingy.startDistance(), 0.0D);

        BeeAbilityDefinition courier = builtin("courier", Type.COURIER, "chest");
        assertEquals(16, courier.itemTransferLimit());
        assertEquals(1000, courier.fluidTransferLimit());
        assertEquals(1000, courier.energyTransferLimit());
    }

    @Test
    public void missingAndNullOptionalFieldsUseTheSameDefaults() {
        for (BeeAbilityDefinition builtin : BeeAbilityDefinition.builtins().values()) {
            JsonObject raw = new JsonObject();
            raw.addProperty("type", builtin.type().id().toString());
            assertMatchesDefaults(builtin, BeeAbilityDefinition.decode(INSTANCE_ID, raw));
            raw.add("displayItem", JsonNull.INSTANCE);
            for (String field : builtin.parameters().keySet()) {
                raw.add(field, JsonNull.INSTANCE);
            }
            assertMatchesDefaults(builtin, BeeAbilityDefinition.decode(INSTANCE_ID, raw));
        }
    }

    @Test
    public void decodesInclusiveBoundsAcrossNumericTypes() {
        BeeAbilityDefinition teleport = decode("teleport", "\"cooldown\":72000,\"range\":1.0");
        assertEquals(72000, teleport.cooldown());
        assertEquals(1.0D, teleport.range(), 0.0D);
        assertEquals(64.0D, decode("teleport", "\"range\":64.0").range(), 0.0D);

        BeeAbilityDefinition slimy = decode("slimy", "\"particleCount\":256,\"particleSpread\":16.0,\"soundVolume\":0");
        assertEquals(256, slimy.particleCount());
        assertEquals(16.0F, slimy.particleSpread(), 0.0F);
        assertEquals(0.0F, slimy.soundVolume(), 0.0F);
        assertEquals(4.0F, decode("slimy", "\"soundVolume\":4").soundVolume(), 0.0F);

        BeeAbilityDefinition flammable = decode("flammable", "\"cooldown\":1,\"duration\":3600");
        assertEquals(1, flammable.cooldown());
        assertEquals(3600, flammable.duration());

        BeeAbilityDefinition angry = decode("angry", "\"targetRange\":256.0,\"angerDuration\":1");
        assertEquals(256.0D, angry.targetRange(), 0.0D);
        assertEquals(1, angry.angerDuration());
        assertEquals(0.0D, decode("angry", "\"targetRange\":0").targetRange(), 0.0D);

        BeeAbilityDefinition courier = decode("courier", "\"itemTransferLimit\":64,\"fluidTransferLimit\":1000000,\"energyTransferLimit\":1");
        assertEquals(64, courier.itemTransferLimit());
        assertEquals(1_000_000, courier.fluidTransferLimit());
        assertEquals(1, courier.energyTransferLimit());
        assertEquals(1_000_000, decode("courier", "\"energyTransferLimit\":1000000").energyTransferLimit());
    }

    @Test
    public void rejectsOutOfRangeValuesInsteadOfUsingTheOptionalDefault() {
        assertFieldError("teleport", "cooldown", "72001", "outside of range");
        assertFieldError("teleport", "range", "0.999", "outside of range");
        assertFieldError("slimy", "particleCount", "-1", "outside of range");
        assertFieldError("slimy", "particleSpread", "16.001", "outside of range");
        assertFieldError("slimy", "soundVolume", "4.001", "outside of range");
        assertFieldError("flammable", "duration", "3601", "outside of range");
        assertFieldError("angry", "targetRange", "256.01", "outside of range");
        assertFieldError("angry", "angerDuration", "0", "outside of range");
        assertFieldError("clingy", "followRange", "64.001", "outside of range");
        assertFieldError("clingy", "speedModifier", "0.099", "outside of range");
        assertFieldError("clingy", "stopDistance", "16.01", "outside of range");
        assertFieldError("clingy", "startDistance", "0.499", "outside of range");
        assertFieldError("courier", "itemTransferLimit", "65", "outside of range");
        assertFieldError("courier", "fluidTransferLimit", "1000001", "outside of range");
        assertFieldError("courier", "energyTransferLimit", "0", "outside of range");
    }

    @Test
    public void clingyValidatesBothDistanceRelationsAfterApplyingDefaults() {
        BeeAbilityDefinition tight = decode("clingy",
                "\"followRange\":1.0,\"startDistance\":1.0,\"stopDistance\":0.5,\"speedModifier\":4.0");
        assertEquals(1.0D, tight.followRange(), 0.0D);
        assertEquals(1.0D, tight.startDistance(), 0.0D);
        assertEquals(0.5D, tight.stopDistance(), 0.0D);
        assertEquals(4.0D, tight.speedModifier(), 0.0D);
        BeeAbilityDefinition wide = decode("clingy",
                "\"followRange\":64.0,\"startDistance\":32.0,\"stopDistance\":16.0,\"speedModifier\":0.1");
        assertEquals(32.0D, wide.startDistance(), 0.0D);
        assertEquals(16.0D, wide.stopDistance(), 0.0D);
        assertEquals(0.1D, wide.speedModifier(), 0.0D);
        assertFieldError("clingy", "stopDistance", "3.0", "stopDistance must be less than startDistance");
        assertFieldError("clingy", "startDistance", "13.0", "startDistance must be less than or equal to followRange");
        assertFieldError("clingy", "followRange", "2.5", "startDistance must be less than or equal to followRange");
    }

    @Test
    public void numberCodecNarrowsBeforeCheckingTheRange() {
        assertEquals(7, decode("teleport", "\"cooldown\":7.99").cooldown());
        assertEquals(72000, decode("teleport", "\"cooldown\":72000.99").cooldown());
        assertEquals(10, decode("teleport", "\"cooldown\":1e1").cooldown());
        assertEquals(0, decode("slimy", "\"particleCount\":-0.9").particleCount());
        assertFieldError("teleport", "cooldown", "0.999", "value 0 outside of range");
        assertEquals(16.0F, decode("slimy", "\"particleSpread\":16.0000001").particleSpread(), 0.0F);
        assertFieldError("slimy", "particleSpread", "-0.0", "value -0.0 outside of range");
        assertFieldError("angry", "targetRange", "-0.0", "value -0.0 outside of range");
    }

    @Test
    public void integerCodecUsesTheActualGsonNumberRatherThanConvertingThroughDouble() {
        assertEquals(1, decode("teleport", "\"cooldown\":4294967297").cooldown());
        assertEquals(1, decode("teleport", "\"cooldown\":4294967297.9").cooldown());
        assertFieldError("teleport", "cooldown", "2147483648", "value -2147483648 outside of range");
        assertFieldError("teleport", "cooldown", "1e9999999999", "Invalid number");

        JsonObject raw = raw("teleport", "");
        raw.addProperty("cooldown", 4294967297L);
        assertEquals(1, BeeAbilityDefinition.decode(INSTANCE_ID, raw).cooldown());
        raw.addProperty("cooldown", 4294967297.9D);
        assertError(raw, "cooldown", "value 2147483647 outside of range");
    }

    @Test
    public void rejectsWrongJsonKindsAndNonFiniteFloatOrDoubleValues() {
        for (String token : new String[]{"\"7\"", "true", "[7]", "{}"}) {
            assertFieldError("teleport", "cooldown", token, "JSON number");
        }
        assertFieldError("teleport", "range", "\"8.0\"", "JSON number");
        assertFieldError("slimy", "soundVolume", "true", "JSON number");
        assertFieldError("teleport", "range", "1e309", "Infinity outside of range");
        JsonObject raw = raw("slimy", "");
        raw.addProperty("particleSpread", Float.NaN);
        assertError(raw, "particleSpread", "NaN outside of range");
    }

    @Test
    public void requiresAKnownFullyNamespacedTypeAndAValidItemIdString() {
        assertError(new JsonObject(), "type", "ID string");
        for (String token : new String[]{"null", "true", "1", "[]", "{}"}) {
            assertError(parse("{\"type\":" + token + "}"), "type", "ID string");
        }
        assertError(parse("{\"type\":\"teleport\"}"), "Unknown trait ability type", "minecraft:teleport");
        assertError(parse("{\"type\":\"other:teleport\"}"), "Unknown trait ability type", "other:teleport");
        assertError(parse("{\"type\":\"ResourcefulBees:teleport\"}"), "type", "Invalid resource ID");
        for (String token : new String[]{"true", "1", "[\"book\"]", "{}"}) {
            assertFieldError("spider", "displayItem", token, "ID string");
        }
        for (String token : new String[]{"\"Pack:book\"", "\"pack:Book\"", "\"a:b:c\"", "\"pack:\"", "\" pack:book\""}) {
            assertFieldError("spider", "displayItem", token, "Invalid resource ID");
        }
    }

    @Test
    public void retainsExternalInstanceAndItemIdsAndIgnoresUnrelatedFields() {
        JsonObject raw = raw("teleport", "\"displayItem\":\"q:icons/unregistered-teleport\",\"cooldown\":7,\"particleCount\":{ },\"extra\":true");
        BeeAbilityDefinition external = BeeAbilityDefinition.decode(INSTANCE_ID, raw);
        raw.addProperty("cooldown", 50);
        raw.addProperty("displayItem", "book");
        assertEquals(INSTANCE_ID, external.id());
        assertEquals(new ResourceLocation("resourcefulbees", "teleport"), external.type().id());
        assertEquals(new ResourceLocation("q", "icons/unregistered-teleport"), external.displayItem());
        assertEquals(7, external.cooldown());
        assertEquals(8.0D, external.range(), 0.0D);
        assertEquals(2, external.parameters().size());
        assertEquals(new ResourceLocation("minecraft", "book"), BeeAbilityDefinition.decode(INSTANCE_ID, raw).displayItem());
    }

    @Test
    public void exposesOnlyImmutableMapsAndTypeSpecificProperties() {
        Map<ResourceLocation, BeeAbilityDefinition> builtins = BeeAbilityDefinition.builtins();
        ResourceLocation teleportId = new ResourceLocation("resourcefulbees", "teleport");
        assertThrows(UnsupportedOperationException.class, () -> builtins.remove(teleportId));
        BeeAbilityDefinition teleport = builtins.get(teleportId);
        assertThrows(UnsupportedOperationException.class, () -> teleport.parameters().put("cooldown", 1));
        assertThrows(IllegalStateException.class, teleport::particleSpread);
    }

    private static BeeAbilityDefinition builtin(String path, Type type, String displayItem) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", path);
        BeeAbilityDefinition definition = BeeAbilityDefinition.builtins().get(id);
        assertEquals(id, definition.id());
        assertEquals(type, definition.type());
        assertEquals(id, type.id());
        assertEquals(new ResourceLocation("minecraft", displayItem), definition.displayItem());
        return definition;
    }

    private static void assertMatchesDefaults(BeeAbilityDefinition builtin, BeeAbilityDefinition decoded) {
        assertEquals(INSTANCE_ID, decoded.id());
        assertEquals(builtin.type(), decoded.type());
        assertEquals(builtin.displayItem(), decoded.displayItem());
        assertEquals(builtin.parameters(), decoded.parameters());
    }

    private static BeeAbilityDefinition decode(String type, String fields) {
        return BeeAbilityDefinition.decode(INSTANCE_ID, raw(type, fields));
    }

    private static JsonObject raw(String type, String fields) {
        return parse("{\"type\":\"resourcefulbees:" + type + "\"" + (fields.isEmpty() ? "" : "," + fields) + "}");
    }

    private static JsonObject parse(String json) {
        return new JsonParser().parse(json).getAsJsonObject();
    }

    private static void assertFieldError(String type, String field, String rawValue, String message) {
        assertError(raw(type, "\"" + field + "\":" + rawValue), field, message);
    }

    private static void assertError(JsonObject raw, String... parts) {
        String message = assertThrows(IllegalArgumentException.class, () -> BeeAbilityDefinition.decode(INSTANCE_ID, raw)).getMessage();
        assertTrue(message, message.contains(INSTANCE_ID.toString()));
        for (String part : parts) {
            assertTrue(message, message.contains(part));
        }
    }
}
