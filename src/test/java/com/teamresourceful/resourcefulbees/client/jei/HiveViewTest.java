package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

/** Tests with the production recipe decoder and station registrars, independent of JEI's optional runtime. */
public class HiveViewTest {
    @Test public void projectsAllDecodedTierOutputsFromTheExplicitSnapshot() throws Throwable {
        try (URLClassLoader loader = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader old = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                loader.loadClass(Checks.class.getName()).getMethod("verify").invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(old);
            }
        }
    }

    public static final class Checks {
        public static void verify() throws Exception {
            Bootstrap.register();
            BundledDefaults defaults = BundledDefaults.load(false, false);
            Field bundled = ResourcefulBees.class.getDeclaredField("bundledDefaults");
            bundled.setAccessible(true);
            bundled.set(null, defaults);
            BeeContent.load(defaults);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            PortContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            PortContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ApiaryContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ApiaryContent.items(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            PortContent.loadCombVariations(defaults);
            // FFD's creative tabs require LaunchWrapper. Use its actual IDs and bee type in this bootstrap;
            // the separate client probe subsequently verifies the actual installed FFD item instance.
            Item honeycomb = registerFfdItem("honeycomb");
            registerFfdItem("honeycomb_block");
            ResourceLocation nativeBee = FFDEntities.BEE_ID;
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(nativeBee));
            ResourceLocation coal = PortContent.COAL_BEE;
            HiveView.Stations stations = HiveView.Stations.registered();

            String tag = "view_test:bees";
            Map<ResourceLocation, JsonObject> resources = new LinkedHashMap<>();
            resources.put(new ResourceLocation("view_test:zzz_later"), rule("\"resourcefulbees:coal_bee\"",
                    "\"resourcefulbees:t2\":\"minecraft:diamond\"", "\"resourcefulbees:t1\":\"minecraft:emerald\""));
            resources.put(new ResourceLocation("view_test:aaa_first"), rule("\"#" + tag + "\"",
                    "\"resourcefulbees:t1\":{\"id\":\"minecraft:paper\",\"count\":2}",
                    "\"resourcefulbees:t3\":{\"id\":\"minecraft:iron_ingot\",\"count\":7}"));
            HiveRecipes.Prepared injected = HiveRecipes.prepare(resources, Collections.singletonMap(new ResourceLocation(tag),
                    Arrays.asList(coal, nativeBee)));
            HiveRecipes.publish(injected);

            List<HiveView.Row> rows = HiveView.rows(HiveRecipes.prepare(Collections.emptyMap()).displays(), stations);
            List<HiveView.Row> nativeRows = forBee(rows, nativeBee);
            assertEquals(8, nativeRows.size());
            for (int i = 0; i < 4; i++) {
                HiveView.Row row = nativeRows.get(i);
                assertFalse(row.apiary);
                assertSame(honeycomb, row.output.getItem());
                assertEquals(1, row.output.getCount());
                assertEquals(NestMaterial.values().length, row.stations.size());
                assertTrue(row.stations.containsAll(stations.nests(HiveTier.values()[i])));
            }
            // Upstream's display includes all four apiary recipes even though their native bee cannot enter.
            assertTrue(nativeRows.get(4).apiary);
            assertSame(honeycomb, nativeRows.get(4).output.getItem());
            assertEquals(8, nativeRows.get(4).output.getCount());
            assertEquals(stations.apiary(ApiaryTier.ONE), nativeRows.get(4).stations);
            List<HiveView.Row> coalRows = forBee(rows, coal);
            assertEquals(8, coalRows.size());
            assertSame(PortContent.coalComb(), coalRows.get(0).output.getItem());
            assertEquals(1, coalRows.get(0).output.getCount());
            assertTrue(coalRows.get(6).apiary);
            assertSame(Item.getItemFromBlock(PortContent.coalCombBlock()), coalRows.get(6).output.getItem());
            assertEquals(4, coalRows.get(6).output.getCount());
            assertEquals(stations.apiary(ApiaryTier.THREE), coalRows.get(6).stations);
            assertEquals(NestMaterial.values().length + 4, stations.catalysts().size());
            assertTrue(stations.catalysts().containsAll(stations.nests(HiveTier.ONE)));
            assertTrue(Collections.disjoint(stations.catalysts(), stations.nests(HiveTier.TWO)));

            List<HiveView.Row> projected = HiveView.rows(injected.displays(), stations);
            List<HiveView.Row> customCoal = forBee(projected, coal);
            assertEquals(12, customCoal.size()); // Displays include the two pack recipes and the default eight rows.
            assertSame(Items.PAPER, customCoal.get(0).output.getItem());
            assertEquals(2, customCoal.get(0).output.getCount());
            assertSame(Items.IRON_INGOT, customCoal.get(1).output.getItem());
            assertEquals(7, customCoal.get(1).output.getCount());
            assertEquals(stations.apiary(ApiaryTier.THREE), customCoal.get(1).stations);
            List<HiveView.Row> customNative = forBee(projected, nativeBee);
            assertEquals(10, customNative.size());
            assertFalse(customNative.get(0).apiary);
            assertSame(Items.PAPER, customNative.get(0).output.getItem());
            assertTrue(customNative.get(1).apiary);
            assertSame(Items.IRON_INGOT, customNative.get(1).output.getItem());
            assertTrue(customCoal.stream().anyMatch(row -> row.output.getItem() == Items.DIAMOND));
            customCoal.get(1).output.setCount(1);
            assertEquals(7, forBee(HiveView.rows(injected.displays(), stations), coal).get(1).output.getCount());
            assertSame(injected, HiveRecipes.current());
        }

        private static List<HiveView.Row> forBee(List<HiveView.Row> rows, ResourceLocation bee) {
            return rows.stream().filter(row -> row.bee.equals(bee)).collect(Collectors.toList());
        }

        private static JsonObject rule(String bees, String nests, String apiaries) {
            return new JsonParser().parse("{\"type\":\"resourcefulbees:hive\",\"bees\":" + bees
                    + ",\"hiveCombs\":{" + nests + "},\"apiaryCombs\":{" + apiaries + "}}").getAsJsonObject();
        }

        private static Item registerFfdItem(String path) {
            Item item = new Item().setRegistryName(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, path));
            ForgeRegistries.ITEMS.register(item);
            return item;
        }
    }
}
