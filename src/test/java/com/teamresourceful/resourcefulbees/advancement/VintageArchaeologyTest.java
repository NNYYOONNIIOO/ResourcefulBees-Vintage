package com.teamresourceful.resourcefulbees.advancement;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.core.FfdArchaeologyJeiTransformer;
import com.teamresourceful.resourcefulbees.registry.PotteryContent;
import com.teamresourceful.resourcefulbees.registry.TrailRuinsPotteryLoot;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.storage.loot.LootEntry;
import net.minecraft.world.storage.loot.LootEntryItem;
import net.minecraft.world.storage.loot.LootPool;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.RandomValueRange;
import net.minecraft.world.storage.loot.conditions.LootCondition;
import net.minecraft.world.storage.loot.functions.LootFunction;
import net.minecraftforge.event.LootTableLoadEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.apache.commons.io.IOUtils;
import org.junit.Test;
import xy177.farmersfuturedelight.common.worldgen.FFDArchaeology;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.*;

public final class VintageArchaeologyTest {
    @Test public void rareTrailRuinsDropBothSherdsAndFfdJeiShowsThem() throws Throwable {
        try (IsolatedForgeChecks checks = new IsolatedForgeChecks(Checks.class)) {
            checks.run("rareTrailRuinsDropBothSherdsAndFfdJeiShowsThem");
        }
    }

    public static final class Checks {
        public static void rareTrailRuinsDropBothSherdsAndFfdJeiShowsThem() throws Exception {
            LegacyAdvancementChecks.registerBaseContent(false);
            PotteryContent.register(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ResourceLocation rare = FFDArchaeology.TRAIL_RUINS_RARE_LOOT;
            LootEntry stock = new LootEntryItem(Items.STICK, 1, 0, new LootFunction[0], new LootCondition[0], "stock");
            LootPool pool = new LootPool(new LootEntry[]{stock}, new LootCondition[0], new RandomValueRange(1),
                    new RandomValueRange(0), "find");
            LootTable table = new LootTable(new LootPool[]{pool});
            TrailRuinsPotteryLoot.onLootTableLoad(new LootTableLoadEvent(FFDArchaeology.TRAIL_RUINS_COMMON_LOOT, table, null));
            assertNull(pool.getEntry(PotteryContent.BEE.getRegistryName().toString()));
            LootTableLoadEvent event = new LootTableLoadEvent(rare, table, null);
            TrailRuinsPotteryLoot.onLootTableLoad(event);
            TrailRuinsPotteryLoot.onLootTableLoad(event);
            assertSame(stock, pool.getEntry("stock"));
            for (Item sherd : new Item[]{PotteryContent.BEE, PotteryContent.HONEYCOMB}) {
                LootEntry entry = pool.getEntry(sherd.getRegistryName().toString());
                assertNotNull(entry);
                assertEquals(stock.getEffectiveWeight(0), entry.getEffectiveWeight(0));
                List<ItemStack> drops = new ArrayList<>();
                entry.addLoot(drops, new Random(1), null);
                assertEquals(1, drops.size());
                assertSame(sherd, drops.get(0).getItem());
            }

            String asset = "/assets/" + rare.getResourceDomain() + "/loot_tables/" + rare.getResourcePath() + ".json";
            // Seed item IDs from the pinned FFD asset; the real FFD reader can then preview every stock entry.
            Set<ResourceLocation> expected = new HashSet<>();
            try (InputStream in = FFDArchaeology.class.getResourceAsStream(asset)) {
                assertNotNull(in);
                for (JsonElement raw : new JsonParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries")) {
                    ResourceLocation id = new ResourceLocation(raw.getAsJsonObject().get("name").getAsString());
                    if (!ForgeRegistries.ITEMS.containsKey(id)) ForgeRegistries.ITEMS.register(new Item().setRegistryName(id));
                    expected.add(id);
                }
            }
            assertTrue(expected.add(PotteryContent.BEE.getRegistryName()));
            assertTrue(expected.add(PotteryContent.HONEYCOMB.getRegistryName()));
            Class<?> reader = new TransformedFfdReader(Checks.class.getClassLoader()).loadClass(TransformedFfdReader.TARGET);
            Method read = reader.getDeclaredMethod("read", ResourceLocation.class);
            read.setAccessible(true);
            List<?> rows = (List<?>) read.invoke(null, rare);
            assertEquals(expected.size(), rows.size());
            for (Object row : rows) {
                Field stack = row.getClass().getDeclaredField("stack");
                stack.setAccessible(true);
                ResourceLocation id = ((ItemStack) stack.get(row)).getItem().getRegistryName();
                assertTrue("Unexpected or duplicate JEI entry: " + id, expected.remove(id));
            }
            assertTrue(expected.toString(), expected.isEmpty());
        }
    }

    private static final class TransformedFfdReader extends ClassLoader {
        private static final String TARGET = "xy177.farmersfuturedelight.compat.jei.FFDJeiLootTable";

        TransformedFfdReader(ClassLoader parent) { super(parent); }

        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(TARGET) && !name.startsWith(TARGET + "$")) return super.loadClass(name, resolve);
            Class<?> result = findLoadedClass(name);
            if (result == null) {
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) throw new ClassNotFoundException(name);
                    byte[] bytes = IOUtils.toByteArray(in);
                    byte[] patched = new FfdArchaeologyJeiTransformer().transform(name, name, bytes);
                    if (name.equals(TARGET)) assertNotSame("The pinned FFD JEI reader must match the hook", bytes, patched);
                    result = defineClass(name, patched, 0, patched.length);
                } catch (IOException ex) {
                    throw new ClassNotFoundException(name, ex);
                }
            }
            if (resolve) resolveClass(result);
            return result;
        }
    }
}
