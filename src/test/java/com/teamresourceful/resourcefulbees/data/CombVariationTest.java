package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class CombVariationTest {
    @Rule public final TemporaryFolder fixture = new TemporaryFolder();

    @Test public void retainsOriginalBytesAndDefaultCoalOutputs() throws IOException {
        Path config = fixture.newFolder("config").toPath();
        BundledDefaults defaults = BundledDefaults.loadStartup(config, true, false, false);
        try (InputStream resource = getClass().getResourceAsStream("/resourcefulbees-port/defaults/default_honeycombs/Coal.json")) {
            assertArrayEquals(org.apache.commons.io.IOUtils.toByteArray(resource), Files.readAllBytes(config.resolve("honeycombs/Coal.json")));
        }
        CombVariation coal = CombVariation.load(defaults, rb("coal")).get(0);
        assertEquals(new ResourceLocation("minecraft", "coal"), coal.id());
        for (HiveTier tier : HiveTier.values()) check(coal.hive(tier), rb("coal_honeycomb"), 1);
        for (ApiaryTier tier : ApiaryTier.values()) {
            check(coal.apiary(tier), rb(tier.outputsBlock() ? "coal_honeycomb_block" : "coal_honeycomb"), tier.quantity());
        }
    }

    @Test public void registersByFileAndKeepsOutputNamesIndependentAndNamespaced() throws IOException {
        Path config = fixture.newFolder("config").toPath();
        Path mod = fixture.newFolder("mod").toPath();
        Path file = mod.resolve("data/comb_pack/resourcefulbees/honeycombs/vein/Forge Dust.json");
        Files.createDirectories(file.getParent());
        String json = "{\"honeycomb\":{\"block\":false,\"enchanted\":true},\"variations\":["
                + "{\"identifier\":\"comb_pack:vein/orchard\",\"defaultComb\":{\"id\":\"comb_pack:vein/forge_dust_honeycomb\",\"count\":9},"
                + "\"hiveCombs\":{\"resourcefulbees:t2\":{\"id\":\"minecraft:coal\",\"count\":3}},"
                + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"minecraft:gold_ingot\",\"count\":7}}}]}";
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
        BundledDefaults data = BundledDefaults.loadStartup(config, false, false, false, Collections.singletonList(mod));
        ResourceLocation definition = new ResourceLocation("comb_pack", "vein/forge_dust");
        HoneycombDefinition comb = HoneycombDefinition.load(data, definition);
        assertNotNull(comb);
        assertTrue(comb.edible());
        assertTrue(comb.enchanted());
        assertNull(comb.blockId());
        ResourceLocation item = new ResourceLocation("comb_pack", "vein/forge_dust_honeycomb");
        assertEquals(item, comb.itemId());
        List<CombVariation> variants = CombVariation.load(data, definition);
        assertEquals(1, variants.size());
        CombVariation orchard = variants.get(0);
        assertEquals(new ResourceLocation("comb_pack", "vein/orchard"), orchard.id());
        check(orchard.hive(HiveTier.ONE), item, 1);
        check(orchard.hive(HiveTier.TWO), new ResourceLocation("minecraft:coal"), 3);
        check(orchard.hive(HiveTier.FOUR), new ResourceLocation("minecraft:coal"), 3);
        check(orchard.apiary(ApiaryTier.ONE), item, ApiaryTier.ONE.quantity());
        check(orchard.apiary(ApiaryTier.TWO), item, ApiaryTier.ONE.quantity());
        check(orchard.apiary(ApiaryTier.THREE), new ResourceLocation("minecraft:gold_ingot"), 7);
        check(orchard.apiary(ApiaryTier.FOUR), new ResourceLocation("minecraft:gold_ingot"), 7);
    }

    @Test public void keepsPackagedFoodVariationsWithoutRegisteringCombItems() throws IOException {
        BundledDefaults defaults = BundledDefaults.load(true, true);
        for (String name : new String[] {"oreo", "abbee"}) {
            assertNull(HoneycombDefinition.load(defaults, rb(name)));
            CombVariation food = CombVariation.load(defaults, rb(name)).get(0);
            for (ApiaryTier tier : ApiaryTier.values()) assertEquals(tier.number(), food.apiary(tier).count);
        }
    }

    @Test public void explicitNamespacesDoNotCollideWithTheModernDefault() throws IOException {
        Path config = fixture.newFolder("key-test").toPath();
        Path combs = Files.createDirectories(config.resolve("honeycombs"));
        String fallback = "\"defaultComb\":\"minecraft:coal\",\"defaultCombBlock\":\"minecraft:coal_block\"";
        String raw = "{\"variations\":[{\"identifier\":\"coal\"," + fallback
                + "},{\"identifier\":\"resourcefulbees:coal\"," + fallback + "}]}";
        Files.write(combs.resolve("Pair.json"), raw.getBytes(StandardCharsets.UTF_8));
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        List<CombVariation> variants = CombVariation.load(defaults, rb("pair"));
        assertEquals(new ResourceLocation("minecraft", "coal"), variants.get(0).id());
        assertEquals(rb("coal"), variants.get(1).id());
    }

    private static ResourceLocation rb(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static void check(CombVariation.Output actual, ResourceLocation id, int count) {
        assertNotNull(actual);
        assertEquals(id, actual.item);
        assertEquals(count, actual.count);
    }
}
