package com.teamresourceful.resourcefulbees;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.translation.LanguageMap;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LegacyLanguageTest {
    @Test
    public void readsGeneratedEnglishWithTheForgeLanguageParser() throws IOException {
        Map<String, String> translations = load("en_us");
        assertEquals("Coal", translations.get("bee_type.resourcefulbees.coal_bee"));
        assertEquals("Coal Bee", translations.get("entity.resourcefulbees.coal_bee.name"));
        assertEquals("Coal Honeycomb", translations.get("item.resourcefulbees.coal_honeycomb.name"));
        assertEquals("Coal Honeycomb Block", translations.get("tile.resourcefulbees.coal_honeycomb_block.name"));
        assertEquals("Drain: ", translations.get("block.resourcefulbees.ender_beecon.drain"));
        assertTrue(translations.get("gui.resourcefulbees.missing_registry.description").contains("\n"));
    }

    @Test
    public void readsChineseAsUtf8() throws IOException {
        assertEquals("\u7164\u70ad\u871c\u8702", load("zh_cn").get("entity.resourcefulbees.coal_bee"));
    }

    @Test
    public void usesTheVintageNameInMetadataAndBothLanguages() throws IOException {
        String enName = "Resourceful Bees: Vintage";
        String zhName = "\u7f24\u7eb7\u871c\u8702\uff1a\u9648\u917f";
        Mod mod = ResourcefulBees.class.getAnnotation(Mod.class);
        assertEquals(enName, mod.name());
        assertEquals("resourcefulbees", mod.modid());
        try (InputStream stream = LegacyLanguageTest.class.getResourceAsStream("/mcmod.info")) {
            assertNotNull(stream);
            JsonObject metadata = new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonArray().get(0).getAsJsonObject();
            assertEquals(enName, metadata.get("name").getAsString());
            assertEquals(mod.modid(), metadata.get("modid").getAsString());
        }

        Map<String, String> english = load("en_us");
        Map<String, String> chinese = load("zh_cn");
        for (String key : new String[]{"mod.resourcefulbees.name", "advancements.resourcefulbees.root.title", "itemGroup.resourcefulbees"}) {
            assertEquals(key, enName, english.get(key));
            assertEquals(key, zhName, chinese.get(key));
        }
        String[] tabs = {"hives", "honey", "combs", "bees"};
        String[] enTabs = {"Hives", "Honey", "Combs", "Spawn Eggs"};
        String[] zhTabs = {"\u8702\u5de2", "\u8702\u871c", "\u871c\u813e", "\u5237\u602a\u86cb"};
        for (int i = 0; i < tabs.length; i++) {
            String key = "itemGroup.resourcefulbees." + tabs[i];
            assertEquals(key, enName + " - " + enTabs[i], english.get(key));
            assertEquals(key, zhName + " | " + zhTabs[i], chinese.get(key));
        }
        assertTrue(chinese.get("gui.resourcefulbees.missing_registry.title").startsWith(zhName));
        assertTrue(chinese.get("book.resourcefulbees.bee_category.desc").contains(zhName));
    }

    @Test
    public void preservesTheTemplateCommandTranslations() throws IOException {
        Map<String, String> english = load("en_us");
        Map<String, String> chinese = load("zh_cn");
        String prefix = "command.resourcefulbees.template.";
        assertEquals("Bee template printed to logs!", english.get(prefix + "bee"));
        assertEquals("Honeycomb template printed to logs!", english.get(prefix + "honeycomb"));
        assertEquals("Honey template printed to logs!", english.get(prefix + "honey"));
        assertEquals("Trait template printed to logs!", english.get(prefix + "trait"));
        for (String key : new String[]{"bee", "honeycomb", "honey", "trait", "error", "usage"}) {
            assertNotNull(prefix + key, chinese.get(prefix + key));
        }
        assertEquals("/resourcefulbees template (bee|honeycomb|honey|trait)", english.get(prefix + "usage"));
        assertNotNull(english.get(prefix + "error"));
        assertNotNull(english.get("command.resourcefulbees.usage"));
    }

    @Test
    public void generatesEnglishAndChineseNamesForColonyContentWithoutDroppingModernKeys() throws IOException {
        Map<String, String> english = load("en_us");
        Map<String, String> chinese = load("zh_cn");
        assertEquals("Beeswax", english.get("item.resourcefulbees.wax"));
        assertEquals("Beeswax", english.get("item.resourcefulbees.wax.name"));
        assertEquals("\u8702\u8721", chinese.get("item.resourcefulbees.wax.name"));
        assertEquals("Colony Controller", english.get("tile.resourcefulbees.colony_controller.name"));
        assertEquals("\u8702\u7fa4\u63a7\u5236\u5668", chinese.get("tile.resourcefulbees.colony_controller.name"));
        assertEquals("Colony Bee Upgrade", english.get("item.resourcefulbees.colony_bee_upgrade.name"));
        assertEquals("Colony Radius Upgrade", english.get("item.resourcefulbees.colony_radius_upgrade.name"));
        assertEquals("Colony Route Upgrade", english.get("item.resourcefulbees.colony_route_upgrade.name"));
        assertEquals("\u8702\u7fa4\u871c\u8702\u6570\u91cf\u5347\u7ea7", chinese.get("item.resourcefulbees.colony_bee_upgrade.name"));
        assertEquals("\u8702\u7fa4\u8303\u56f4\u5347\u7ea7", chinese.get("item.resourcefulbees.colony_radius_upgrade.name"));
        assertEquals("\u8702\u7fa4\u8def\u7ebf\u6570\u91cf\u5347\u7ea7", chinese.get("item.resourcefulbees.colony_route_upgrade.name"));
    }

    @Test
    public void includesChineseJeiNamesWithoutEnglishFallback() throws IOException {
        Map<String, String> chinese = load("zh_cn");
        for (String id : new String[]{"breeder", "centrifuge_crank", "flow_hive", "honey_generator", "solidification_chamber"}) {
            String key = "tile.resourcefulbees." + id + ".name";
            assertNotNull(key, chinese.get(key));
        }
        String category = "gui.resourcefulbees.jei.category.";
        for (String suffix : new String[]{"breeding", "bee_pollination_flowers", "centrifuge", "flowhive", "hive", "mutations",
                "solidification", "centrifuge.weight.empty", "centrifuge.chance.empty", "generator.energy", "generator.fill_rate"}) {
            assertNotNull(category + suffix, chinese.get(category + suffix));
        }
        assertEquals("\u4ea7\u7269\u6c60\u6982\u7387\uff1a%d", chinese.get(category + "centrifuge.chance"));
        assertEquals("\u6743\u91cd\uff1a%d", chinese.get(category + "centrifuge.weight"));
        assertEquals("\u6392\u6db2\u901f\u7387\uff1a%s mB/t", chinese.get(category + "generator.drain_rate"));
        assertNotNull(chinese.get("gui.resourcefulbees.jei.tooltip.show_nbt"));
    }

    @Test
    public void localizesBundledSeededSpeciesAndTheirIngredientKeys() throws IOException {
        Map<String, String> zh = load("zh_cn");
        assertEquals("\u4fe1\u4f7f\u8702", zh.get("entity.resourcefulbees.courier_bee.name"));
        assertEquals("Courier Bee", load("en_us").get("entity.resourcefulbees.courier_bee.name"));
        String[] ids = {"brown_mushroom", "red_mushroom", "crimson_fungus", "warped_fungus", "beeper", "starry", "yeti", "abbee"};
        String[] names = {"\u68d5\u8272\u8611\u83c7\u871c\u8702", "\u7ea2\u8272\u8611\u83c7\u871c\u8702", "\u7eef\u7ea2\u83cc\u871c\u8702", "\u8be1\u5f02\u83cc\u871c\u8702", "\u54d4\u54d4\u871c\u8702", "\u661f\u5149\u871c\u8702", "\u96ea\u602a\u871c\u8702", "AbBee\u871c\u8702"};
        for (int i = 0; i < ids.length; i++) {
            String bee = ids[i] + "_bee";
            assertEquals(names[i], zh.get("entity.resourcefulbees." + bee + ".name"));
            assertEquals(names[i] + "\u5237\u602a\u86cb", zh.get("item.resourcefulbees." + bee + "_spawn_egg.name"));
        }
        assertEquals("\u661f\u5149\u8702\u871c\u6876", zh.get("item.resourcefulbees.starry_honey_bucket.name"));
        assertEquals("\u6d41\u4f53\u5f69\u8679\u8702\u871c", zh.get("tile.resourcefulbees.rainbow_honey_fluid_block.name"));
        assertEquals("\u5f69\u8679\u8702\u871c", zh.get("fluid.resourcefulbees.rainbow_honey"));
        assertEquals("\u9057\u5931\u7684\u8702\u76d2", zh.get("item.resourcefulbees.bee_box_temp"));
        assertEquals("\u9057\u5931\u7684\u8702\u76d2", zh.get("tile.resourcefulbees.bee_box_temp.name"));
        assertEquals("4 \u7ea7\u8702\u573a", zh.get("tile.resourcefulbees.apiary.4.name"));
        assertEquals("2 \u7ea7\u8349\u65b9\u5757\u8702\u5de2", zh.get("tile.resourcefulbees.nest.grass.2.name"));
        assertEquals("\u6bcf\u6b21\u9001\u56de\u8702\u871c\u524d\u6700\u591a\u53ef\u7a81\u53d8 %s \u6b21\u3002", zh.get("gui.resourcefulbees.jei.mutation.limit"));
    }

    @Test
    public void bundledTraitDetailLabelsResolveInSimplifiedChinese() throws IOException {
        Map<String, String> chinese = load("zh_cn");
        Map<String, String> english = load("en_us");
        String prefix = "gui.resourcefulbees.beepedia.trait_detail.";
        String[][] labels = {
                {"damage_immunity.cactus", "\u4ed9\u4eba\u638c"}, {"damage_immunity.drown", "\u6eba\u6c34"},
                {"damage_immunity.hotfloor", "\u9ad8\u6e29\u5730\u9762"}, {"damage_immunity.infire", "\u63a5\u89e6\u706b\u7130"},
                {"damage_immunity.lava", "\u7194\u5ca9"}, {"damage_immunity.onfire", "\u7740\u706b"},
                {"damage_immunity.wither", "\u51cb\u96f6"}, {"damage_source.minecraft.generic", "\u901a\u7528\u4f24\u5bb3"},
                {"damage_source.minecraft.magic", "\u9b54\u6cd5\u4f24\u5bb3"}, {"damage_type.explosive", "\u7206\u70b8"},
                {"damage_type.out_of_world", "\u865a\u7a7a\u4f24\u5bb3"}, {"damage_type.set_on_fire", "\u70b9\u71c3"},
                {"particle.minecraft.flame", "\u706b\u7130"}, {"particle.minecraft.portal", "\u4f20\u9001\u95e8"}
        };
        for (String[] label : labels) {
            String key = prefix + label[0];
            assertEquals(key, label[1], chinese.get(key));
            assertFalse(key, english.containsKey(key));
        }
    }

    @Test
    public void registeredItemsResolveEnglishAndChinese() throws Throwable {
        // Forge registries and the active LanguageMap must not leak into other tests.
        URLClassLoader testLoader = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(testLoader.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(RegisteredNames.class.getName()).getMethod("check").invoke(null);
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                if (!(cause instanceof AssertionError)) throw cause;
                // Resolve the message before closing the loader that owns the assertion classes.
                AssertionError assertion = new AssertionError(cause.getMessage());
                assertion.setStackTrace(cause.getStackTrace());
                throw assertion;
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class RegisteredNames {
        public static void check() throws IOException {
            // The actual content registrations, without starting a client or loading a world.
            WaxTestRegistries.register();
            RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
            RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
            ColonyContent.blocks(blocks);
            HoneyPotContent.blocks(blocks);
            ShelfContent.blocks(blocks);
            ColonyContent.items(items);
            HoneyPotContent.items(items);
            ShelfContent.items(items);
            BeekeeperContent.items(items);

            Map<String, String> keys = new LinkedHashMap<>();
            for (Item item : WaxContent.items()) {
                String id = item.getRegistryName().getResourcePath();
                keys.put(id, nameKey(id.equals("wax") || id.equals("waxed_door") ? "item" : "tile", id));
            }
            for (String id : new String[]{"waxed_shelf", "colony_controller"}) keys.put(id, nameKey("tile", id));
            for (String id : new String[]{"beekeeper_helmet", "beekeeper_chestplate", "beekeeper_leggings", "beekeeper_boots",
                    "colony_radius_upgrade", "colony_route_upgrade", "colony_bee_upgrade"}) keys.put(id, nameKey("item", id));
            keys.put("honey_dipper", "item.resourcefulbees.honey_dipper"); // TextComponentTranslation does not append .name.

            Map<String, String> english = load("en_us");
            Map<String, String> chinese = load("zh_cn");
            checkName(english, chinese, "waxed_door", "Waxed Door", "\u8721\u6728\u95e8");
            checkName(english, chinese, "beekeeper_helmet", "Beekeeper Helmet", "\u517b\u8702\u4eba\u5934\u76d4");
            checkName(english, chinese, "beekeeper_chestplate", "Beekeeper Chestplate", "\u517b\u8702\u4eba\u80f8\u7532");
            checkName(english, chinese, "beekeeper_leggings", "Beekeeper Leggings", "\u517b\u8702\u4eba\u62a4\u817f");
            checkName(english, chinese, "beekeeper_boots", "Beekeeper Boots", "\u517b\u8702\u4eba\u9774\u5b50");
            assertEquals("\u8702\u871c\u68d2\u68d2", chinese.get("item.resourcefulbees.honey_dipper"));
            assertStackNames(keys, english);
            assertStackNames(keys, chinese);
            assertEquals("\u8721\u6728\u95e8", WaxContent.block("waxed_door").getLocalizedName());

            // Real files contain aliases with identical values. Give each expected lookup key a distinct value
            // to distinguish the door item key from the block key, the dipper's bare key from .name, etc.
            Map<String, String> probes = new HashMap<>();
            keys.values().forEach(key -> probes.put(key, "[" + key + "]"));
            probes.put("tile.resourcefulbees.waxed_door.name", "[placed door]");
            assertStackNames(keys, probes);
            // Vanilla BlockDoor.getLocalizedName() also rewrites the tile prefix to item.
            assertEquals(probes.get(keys.get("waxed_door")), WaxContent.block("waxed_door").getLocalizedName());
        }

        private static String nameKey(String type, String id) {
            return type + ".resourcefulbees." + id + ".name";
        }

        private static void checkName(Map<String, String> english, Map<String, String> chinese, String id, String en, String zh) {
            String key = nameKey("item", id);
            assertEquals(key, en, english.get(key));
            assertEquals(key, zh, chinese.get(key));
        }

        private static void assertStackNames(Map<String, String> keys, Map<String, String> translations) {
            LanguageMap.replaceWith(translations);
            keys.forEach((id, key) -> {
                String expected = translations.get(key);
                assertNotNull(key, expected);
                ResourceLocation registryName = new ResourceLocation("resourcefulbees", id);
                Item item = ForgeRegistries.ITEMS.getValue(registryName);
                assertNotNull(registryName.toString(), item);
                assertEquals(registryName, item.getRegistryName());
                assertEquals(key, expected, new ItemStack(item).getDisplayName());
            });
        }
    }

    private static Map<String, String> load(String locale) throws IOException {
        String path = "/assets/resourcefulbees/lang/" + locale + ".lang";
        Map<String, String> result = new HashMap<>();
        try (InputStream stream = LegacyLanguageTest.class.getResourceAsStream(path)) {
            assertNotNull(path, stream);
            assertNull("Forge should consume #PARSE_ESCAPES files", FMLCommonHandler.instance().loadLanguage(result, stream));
        }
        return result;
    }
}
