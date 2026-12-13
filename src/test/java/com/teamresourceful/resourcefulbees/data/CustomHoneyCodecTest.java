package com.teamresourceful.resourcefulbees.data;

import net.minecraft.item.EnumRarity;
import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class CustomHoneyCodecTest {
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "r81_codec");
    private static final ResourceLocation STILL = new ResourceLocation("resourcefulbees", "block/honey/custom_honey_still");
    private static final ResourceLocation FLOWING = new ResourceLocation("resourcefulbees", "block/honey/custom_honey_flow");
    private static final String BOTTLE = "\"resourcefulbees:bottle/v1\":";
    private static final String SOLID = "\"resourcefulbees:block/v1\":";
    private static final String FLUID = "\"resourcefulbees:fluid/v1\":";
    private static final String SPEED = "{\"effect\":\"speed\",\"duration\":42,\"strength\":2,\"chance\":0.25}";
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void decodesColorsAndBottleRarityInTheirRealWireForms() throws IOException {
        HoneyDefinition honey = load(BOTTLE + "{\"color\":{\"r\":17,\"g\":34,\"b\":51,\"a\":68},\"rarity\":2.75},"
                + SOLID + "{\"color\":1122867},"
                + FLUID + "{\"rendering\":{\"color\":\"AqUa\"}}");
        assertEquals(0x112233, honey.bottle.tint.rgb());
        assertEquals(EnumRarity.RARE, honey.bottle.rarity);
        assertEquals(0x112233, honey.solid.tint.rgb());
        assertEquals(0x00FFFF, honey.liquid.tint.rgb());
        assertTrue(load(BOTTLE + "{\"color\":\"RaInBoW\"}").bottle.tint.animated());
        assertEquals(EnumRarity.EPIC, load(BOTTLE + "{\"rarity\":\"ePiC\"}").bottle.rarity);
        for (String color : Arrays.asList("true", "[\"aqua\"]", "\"not_a_color\"", "null")) {
            HoneyDefinition defaults = load(BOTTLE + "{\"color\":" + color + ",\"rarity\":\"2\"},"
                    + SOLID + "{\"color\":" + color + ",\"jumpFactor\":0.65}");
            assertEquals(color, 0xFFFFFF, defaults.bottle.tint.rgb());
            assertEquals(EnumRarity.COMMON, defaults.bottle.rarity);
            assertEquals(0xFFFFFF, defaults.solid.tint.rgb());
            assertEquals(0.65F, defaults.solid.jump, 0F);
        }
    }

    @Test public void takesTypedPartialDefaultsWithoutCoercingOptionalFields() throws IOException {
        HoneyDefinition honey = load(BOTTLE + "{\"rarity\":5,\"food\":{\"hunger\":\"5\",\"saturation\":[0.5],"
                + "\"canAlwaysEat\":\"true\",\"consumeSeconds\":1.37,\"effects\":[" + SPEED + "]}},"
                + SOLID + "{\"jumpFactor\":true,\"speedFactor\":0.6},"
                + FLUID + "{\"attributes\":{\"density\":\"1555\",\"viscosity\":1555.8,\"temperature\":null,\"lightLevel\":16,"
                + "\"motionScale\":0.023,\"fallDistanceModifier\":[0],\"canHydrate\":\"true\",\"canPushEntities\":true}} ");
        assertEquals(1, honey.bottle.hunger);
        assertEquals(1F, honey.bottle.saturation, 0F);
        assertFalse(honey.bottle.alwaysEdible);
        assertEquals(1.37F, honey.bottle.consumeSeconds, 0F);
        assertEquals(27, honey.bottle.consumeTicks);
        assertEquals(1, honey.bottle.effects.size());
        assertEquals(EnumRarity.COMMON, honey.bottle.rarity);
        assertEquals(0.5F, honey.solid.jump, 0F);
        assertEquals(0.6F, honey.solid.speed, 0F);
        assertEquals(1000, honey.liquid.density);
        assertEquals(1555, honey.liquid.viscosity);
        assertEquals(300, honey.liquid.temperature);
        assertEquals(1, honey.liquid.light);
        assertEquals(0.023, honey.liquid.motionScale, 0D);
        assertEquals(0.5F, honey.liquid.fallDistanceModifier, 0F);
        assertFalse(honey.liquid.canHydrate);
        assertTrue(honey.liquid.canPush);
        assertEquals(15, load(BOTTLE + "{}," + FLUID + "{\"attributes\":{\"lightLevel\":15.75}}").liquid.light);
        assertEquals(0, load(BOTTLE + "{}," + FLUID + "{\"attributes\":{\"lightLevel\":0}}").liquid.light);
    }

    @Test public void requiresBottleObjectButDropsNonObjectOptionalForms() throws IOException {
        for (String malformed : Arrays.asList("null", "false", "[]", "\"honey\"", "1")) {
            assertThrows(malformed, IllegalArgumentException.class, () -> load(BOTTLE + malformed));
            HoneyDefinition honey = load(BOTTLE + "{\"food\":" + malformed + "}," + SOLID + malformed + "," + FLUID + malformed);
            assertEquals(malformed, 1, honey.bottle.hunger);
            assertEquals(40, honey.bottle.consumeTicks);
            assertNull(honey.solid);
            assertNull(honey.liquid);
            HoneyDefinition other = load(BOTTLE + "{}," + FLUID + "{\"attributes\":" + malformed + ",\"rendering\":" + malformed + "}");
            assertEquals(1000, other.liquid.density);
            assertEquals(STILL, other.liquid.stillTexture);
        }
    }

    @Test public void malformedTopLevelSectionsKeepOnlyTheDecodedPrefix() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> load(SOLID + "false," + BOTTLE + "{}"));
        HoneyDefinition forward = load(BOTTLE + "{}," + SOLID + "false," + FLUID + "{}");
        assertNull(forward.solid);
        assertNull(forward.liquid);
        HoneyDefinition reversed = load(FLUID + "{\"attributes\":{\"density\":1234}}," + BOTTLE + "{}," + SOLID + "false");
        assertNull(reversed.solid);
        assertEquals(1234, reversed.liquid.density);
        assertNotNull(load(BOTTLE + "{},\"example:unknown/v1\":{}," + FLUID + "{}").liquid);
        assertNull(load(BOTTLE + "{},\"example:unknown/v1\":1," + FLUID + "{}").liquid);
        assertNull(load(BOTTLE + "{},\"example:Unknown/v1\":{}," + FLUID + "{}").liquid);
    }

    @Test public void renderingWithoutItsRequiredColorFallsBackAsAUnit() throws IOException {
        for (String color : Arrays.asList("", ",\"color\":null", ",\"color\":[]", ",\"color\":true")) {
            HoneyDefinition.Liquid liquid = load(BOTTLE + "{}," + FLUID + "{\"rendering\":{\"still\":\"a:custom/still\","
                    + "\"flowing\":\"a:custom/flow\"" + color + "},\"attributes\":{\"density\":1400}}").liquid;
            assertEquals(color, STILL, liquid.stillTexture);
            assertEquals(FLOWING, liquid.flowTexture);
            assertEquals(0xFFFFFF, liquid.tint.rgb());
            assertEquals(1400, liquid.density);
        }
        HoneyDefinition.Liquid custom = load(BOTTLE + "{}," + FLUID + "{\"rendering\":{\"color\":\"unknown\","
                + "\"still\":\"a:custom/still\",\"flowing\":\"a:Custom/flow\"}}").liquid;
        assertEquals(0xFFFFFF, custom.tint.rgb());
        assertEquals(new ResourceLocation("a", "custom/still"), custom.stillTexture);
        assertEquals(FLOWING, custom.flowTexture);
    }

    @Test public void malformedBottleEffectDiscardsTheWholeListNotTheFood() throws IOException {
        for (String invalid : Arrays.asList("null", "{}", "{\"effect\":4}", "{\"effect\":[\"speed\"]}",
                "{\"effect\":\"minecraft:Speed\"}", "{\"effect\":\"#minecraft:speed\"}", "{\"effect\":\"minecraft:x:y\"}",
                "{\"effect\":\"speed\",\"duration\":\"10\"}", "{\"effect\":\"speed\",\"strength\":[2]}",
                "{\"effect\":\"speed\",\"chance\":false}")) {
            HoneyDefinition.Bottle food = load(BOTTLE + "{\"food\":{\"hunger\":5,\"canAlwaysEat\":true,\"effects\":["
                    + SPEED + "," + invalid + "," + SPEED + "]}}").bottle;
            assertTrue(invalid, food.effects.isEmpty());
            assertEquals(5, food.hunger);
            assertTrue(food.alwaysEdible);
        }
        for (String list : Arrays.asList("null", "{}", "false", "\"[]\"", "5")) {
            assertTrue(list, load(BOTTLE + "{\"food\":{\"effects\":" + list + "}}").bottle.effects.isEmpty());
        }
    }

    @Test public void validBottleEntriesRetainOrderDuplicatesDefaultsAndLazyIds() throws IOException {
        HoneyDefinition.Bottle bottle = load(BOTTLE + "{\"food\":{\"effects\":[" + SPEED + ","
                + "{\"effect\":\"a:not_installed\",\"duration\":null,\"strength\":null,\"chance\":null},"
                + SPEED + ", {\"effect\":\":glowing\",\"duration\":-1.75,\"strength\":2.75,\"chance\":1.75}]}}").bottle;
        assertEquals(4, bottle.effects.size());
        assertEffect(bottle.effects.get(0), "minecraft", "speed", 42, 2, 0.25F);
        assertEffect(bottle.effects.get(1), "a", "not_installed", 300, 0, 1F);
        assertEffect(bottle.effects.get(2), "minecraft", "speed", 42, 2, 0.25F);
        assertEffect(bottle.effects.get(3), "minecraft", "glowing", -1, 2, 1.75F);
        assertThrows(UnsupportedOperationException.class, bottle.effects::clear);
    }

    @Test public void fluidEffectsKeepDistinctCostsAndDeduplicateExactDecodedPairs() throws IOException {
        HoneyDefinition.Liquid liquid = load(BOTTLE + "{}," + FLUID + "{\"attributes\":{\"density\":1234},\"effects\":["
                + "{\"effect\":\"speed\",\"drainAmount\":3.5},null,{\"effect\":\"speed\",\"drainAmount\":\"15\"},"
                + "{\"effect\":\"minecraft:Speed\",\"drainAmount\":8},{\"effect\":\"weakness\"},"
                + "{\"effect\":\"glowing\",\"drainAmount\":2},{\"effect\":\":speed\",\"drainAmount\":6},"
                + "{\"effect\":\"minecraft:speed\",\"drainAmount\":3.5000000001},{\"effect\":\"speed\",\"drainAmount\":6.0}]}").liquid;
        List<HoneyDefinition.BeeconCost> pairs = new ArrayList<>(liquid.beeconCosts);
        assertEquals(3, pairs.size());
        assertCost(pairs.get(0), "speed", 3.5F);
        assertCost(pairs.get(1), "glowing", 2F);
        assertCost(pairs.get(2), "speed", 6F);
        assertEquals(1234, liquid.density);
        assertThrows(UnsupportedOperationException.class, liquid.beeconCosts::clear);
        assertTrue(load(BOTTLE + "{}," + FLUID + "{\"effects\":\"bad list\"}").liquid.beeconCosts.isEmpty());
    }

    @Test public void fluidRatesCompareDecodedFloatValuesWithoutNormalizingSignedZero() throws IOException {
        HoneyDefinition.Liquid liquid = load(BOTTLE + "{}," + FLUID + "{\"effects\":["
                + "{\"effect\":\"speed\",\"drainAmount\":0.0},{\"effect\":\"speed\",\"drainAmount\":-0.0},"
                + "{\"effect\":\"minecraft:speed\",\"drainAmount\":0.0}]}").liquid;
        List<HoneyDefinition.BeeconCost> pairs = new ArrayList<>(liquid.beeconCosts);
        assertEquals(2, pairs.size());
        assertCost(pairs.get(0), "speed", 0F);
        assertCost(pairs.get(1), "speed", -0F);
    }

    private static void assertCost(HoneyDefinition.BeeconCost pair, String path, float drainAmount) {
        assertEquals(new ResourceLocation("minecraft", path), pair.effect);
        assertEquals(Float.floatToIntBits(drainAmount), Float.floatToIntBits(pair.drainAmount));
    }

    private static void assertEffect(HoneyDefinition.Effect effect, String domain, String path, int duration, int strength, float chance) {
        assertEquals(new ResourceLocation(domain, path), effect.id);
        assertEquals(duration, effect.duration);
        assertEquals(strength, effect.strength);
        assertEquals(chance, effect.chance, 0F);
    }

    private HoneyDefinition load(String sections) throws IOException {
        Path config = temp.newFolder().toPath();
        Path honey = Files.createDirectories(config.resolve("honey")).resolve("r81_codec.json");
        Files.write(honey, ("{" + sections + "}").getBytes(StandardCharsets.UTF_8));
        return HoneyDefinition.load(BundledDefaults.loadStartup(config, false, false, false), HONEY);
    }
}
