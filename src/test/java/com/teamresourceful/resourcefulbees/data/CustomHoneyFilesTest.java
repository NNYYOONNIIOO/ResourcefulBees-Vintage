package com.teamresourceful.resourcefulbees.data;

import net.minecraft.item.EnumRarity;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.io.IOUtils;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class CustomHoneyFilesTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private static final String BOTTLE = "\"resourcefulbees:bottle/v1\":{\"rarity\":\"rare\",\"food\":{\"hunger\":5}}";
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees", "rainbow");

    @Test public void copiesExactDefaultsAndStopsOverwritingWhenDisabled() throws IOException {
        Path config = tmp.newFolder().toPath();
        BundledDefaults data = BundledDefaults.loadStartup(config, true, false, false);
        Path rainbow = config.resolve("honey/Rainbow.json");
        try (InputStream original = BundledDefaults.class.getResourceAsStream("/resourcefulbees-port/defaults/default_honey/Rainbow.json")) {
            assertArrayEquals(IOUtils.toByteArray(original), Files.readAllBytes(rainbow));
        }
        assertNotNull(HoneyDefinition.load(data, RAINBOW).liquid);
        Files.write(rainbow, bytes("{" + BOTTLE + "}"));
        HoneyDefinition edited = HoneyDefinition.load(BundledDefaults.loadStartup(config, false, false, false), RAINBOW);
        assertEquals(5, edited.bottle.hunger);
        assertEquals(EnumRarity.RARE, edited.bottle.rarity);
        assertNull(edited.liquid);
        assertNull(edited.solid);
        assertEquals(0.4F, edited.displayedSolid().speed, 0F);
        assertEquals(0.5F, edited.displayedSolid().jump, 0F);
        assertEquals(0.014, edited.displayedLiquid().motionScale, 0D);
        assertFalse(edited.displayedLiquid().canHydrate);
        Files.delete(rainbow);
        assertFalse(BundledDefaults.loadStartup(config, false, false, false).ids(BundledDefaults.Kind.HONEY).contains(RAINBOW));
    }

    @Test public void loadsLooseAndZipBeforeExternalAndRequiresBottle() throws IOException {
        Path config = tmp.newFolder().toPath();
        Path loose = config.resolve("honey/Tea Leaf.json");
        Files.createDirectories(loose.getParent());
        Files.write(loose, bytes("{" + BOTTLE + ",\"resourcefulbees:block/v1\":{}}"));
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(config.resolve("honey/pack.zip")))) {
            out.putNextEntry(new ZipEntry("nested/Tea Leaf.json"));
            out.write(bytes("{" + BOTTLE + "}"));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("nested/Only Fluid.json"));
            out.write(bytes("{\"resourcefulbees:fluid/v1\":{}}"));
            out.closeEntry();
        }
        Path mod = tmp.newFolder().toPath();
        Path external = mod.resolve("data/beekeeper_pack/resourcefulbees/honey/Forest/Tea Leaf.json");
        Files.createDirectories(external.getParent());
        Files.write(external, bytes("{" + BOTTLE + ",\"resourcefulbees:fluid/v1\":{\"attributes\":{\"density\":1234}}}"));
        BundledDefaults data = BundledDefaults.loadStartup(config, false, false, false, Collections.singletonList(mod));
        assertEquals(3, data.ids(BundledDefaults.Kind.HONEY).size());
        HoneyDefinition local = HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "tea_leaf"));
        assertNotNull(local.solid);
        assertNull(local.liquid);
        HoneyDefinition foreign = HoneyDefinition.load(data, new ResourceLocation("beekeeper_pack", "forest/tea_leaf"));
        assertEquals(1234, foreign.liquid.density);
        assertNull(foreign.solid);
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "only_fluid")));
        assertTrue(missing.getCause().getMessage().contains("bottle/v1"));
    }

    @Test public void farmlandHydrationIsOptIn() throws IOException {
        Path config = tmp.newFolder().toPath();
        Path honey = Files.createDirectories(config.resolve("honey"));
        String fluid = "{" + BOTTLE + ",\"resourcefulbees:fluid/v1\":";
        Files.write(honey.resolve("Wet.json"), bytes(fluid + "{\"attributes\":{\"canHydrate\":true}}}"));
        Files.write(honey.resolve("Dry.json"), bytes(fluid + "{\"attributes\":{\"canHydrate\":false}}}"));
        Files.write(honey.resolve("Default.json"), bytes(fluid + "{}}"));
        Files.write(honey.resolve("Default Attributes.json"), bytes(fluid + "{\"attributes\":{}}}"));
        BundledDefaults data = BundledDefaults.loadStartup(config, false, false, false);
        assertTrue(HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "wet")).liquid.canHydrate);
        assertFalse(HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "dry")).liquid.canHydrate);
        assertFalse(HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "default")).liquid.canHydrate);
        assertFalse(HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "default_attributes")).liquid.canHydrate);
    }

    @Test public void retainsHoneyOverviewValuesWithoutRoundingTheConfiguredSecondsToTicks() throws IOException {
        Path config = tmp.newFolder().toPath();
        Path honey = Files.createDirectories(config.resolve("honey"));
        Files.write(honey.resolve("Custom Values.json"), bytes("{\"resourcefulbees:bottle/v1\":{\"food\":{\"consumeSeconds\":1.37}},"
                + "\"resourcefulbees:fluid/v1\":{\"attributes\":{\"motionScale\":0.01234567890123,\"fallDistanceModifier\":0.25}}}"));
        Files.write(honey.resolve("Default Values.json"), bytes("{" + BOTTLE + ",\"resourcefulbees:fluid/v1\":{}}"));
        BundledDefaults data = BundledDefaults.loadStartup(config, false, false, false);
        HoneyDefinition custom = HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "custom_values"));
        assertEquals(1.37F, custom.bottle.consumeSeconds, 0F);
        assertEquals(27, custom.bottle.consumeTicks);
        assertEquals(0.01234567890123, custom.liquid.motionScale, 0D);
        assertEquals(0.25F, custom.liquid.fallDistanceModifier, 0F);
        HoneyDefinition defaults = HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "default_values"));
        assertEquals(2F, defaults.bottle.consumeSeconds, 0F);
        assertEquals(40, defaults.bottle.consumeTicks);
        assertEquals(0.014, defaults.liquid.motionScale, 0D);
        assertEquals(0.5F, defaults.liquid.fallDistanceModifier, 0F);
    }

    @Test public void keepsAllThreeBundledHoneyConfigurationsIntact() throws IOException {
        BundledDefaults data = BundledDefaults.load(true, true);
        assertEquals(3, data.ids(BundledDefaults.Kind.HONEY).size());
        HoneyDefinition rainbow = HoneyDefinition.load(data, RAINBOW);
        assertTrue(rainbow.bottle.tint.animated());
        assertTrue(rainbow.solid.tint.animated());
        assertTrue(rainbow.liquid.tint.animated());
        assertEquals(3, rainbow.bottle.hunger);
        assertEquals(0.25F, rainbow.bottle.saturation, 0F);
        assertEquals(1, rainbow.bottle.effects.size());
        assertEquals(new ResourceLocation("minecraft", "glowing"), rainbow.bottle.effects.get(0).id);
        assertEquals(2400, rainbow.bottle.effects.get(0).duration);
        assertEquals(6, rainbow.liquid.beeconCosts.size());
        ResourceLocation strength = new ResourceLocation("minecraft", "strength");
        assertTrue(rainbow.liquid.beeconCosts.stream().anyMatch(pair -> strength.equals(pair.effect) && pair.drainAmount == 87F));
        HoneyDefinition catnip = HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "catnip"));
        assertEquals(8, catnip.bottle.hunger);
        assertEquals(3, catnip.bottle.effects.size());
        assertEquals(0xBD5331, catnip.liquid.tint.rgb());
        assertEquals(new ResourceLocation("resourcefulbees", "block/honey/custom_honey_still"), catnip.liquid.stillTexture);
        HoneyDefinition starry = HoneyDefinition.load(data, new ResourceLocation("resourcefulbees", "starry"));
        assertEquals(20, starry.bottle.hunger);
        assertEquals(EnumRarity.EPIC, starry.bottle.rarity);
        assertEquals(0xFFA500, starry.bottle.tint.rgb());
        assertEquals(0xFFA500, starry.solid.tint.rgb());
        assertEquals(0xFFA500, starry.liquid.tint.rgb());
    }

    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
