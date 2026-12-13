package com.teamresourceful.resourcefulbees.enchantment;

import com.teamresourceful.resourcefulbees.core.HiveBreakPoolTransformer;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.storage.loot.LootContext;
import net.minecraft.world.storage.loot.LootEntry;
import net.minecraft.world.storage.loot.LootEntryItem;
import net.minecraft.world.storage.loot.LootEntryTable;
import net.minecraft.world.storage.loot.LootPool;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.LootTableManager;
import net.minecraft.world.storage.loot.RandomValueRange;
import net.minecraft.world.storage.loot.conditions.LootCondition;
import net.minecraft.world.storage.loot.functions.EnchantRandomly;
import net.minecraft.world.storage.loot.functions.LootFunction;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;
import xy177.farmersfuturedelight.core.FFDHeightTransformer;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HiveBreakNestedLootTest {
    @Test public void nestedTablesExcludeImplicitHiveBreakButAllowExplicitHiveBreak() throws Throwable {
        assertTrue("the native FFD-only nested draw must exercise Hive Break", nestedImplicitHits(false) > 0);
        assertEquals("the port must filter the same nested draw", 0, nestedImplicitHits(true));
    }

    private int nestedImplicitHits(boolean portFilter) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        URLClassLoader urls = (URLClassLoader) getClass().getClassLoader();
        try (LaunchClassLoader isolated = new LaunchClassLoader(urls.getURLs())) {
            thread.setContextClassLoader(isolated);
            isolated.registerTransformer(FfdLootOnly.class.getName());
            if (portFilter) isolated.registerTransformer(HiveBreakPoolTransformer.class.getName());
            return (int) isolated.loadClass(Checks.class.getName()).getMethod("implicitHits").invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    /** Apply FFD's actual loot patch without initializing any unrelated coremod target in this fixture. */
    public static final class FfdLootOnly implements IClassTransformer {
        @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
            return "net.minecraft.world.storage.loot.functions.EnchantRandomly".equals(transformedName)
                    ? new FFDHeightTransformer().transform(name, transformedName, bytes) : bytes;
        }
    }

    public static final class Checks {
        private static final LootCondition[] NO_CONDITIONS = new LootCondition[0];
        private static final ResourceLocation CHILD = new ResourceLocation("rb_test", "child");
        private static final ResourceLocation LEAF = new ResourceLocation("rb_test", "leaf");

        public static int implicitHits() {
            Bootstrap.register();
            HiveBreakEnchantment.register(new RegistryEvent.Register<>(GameData.ENCHANTMENTS, ForgeRegistries.ENCHANTMENTS));
            Enchantment hiveBreak = ForgeRegistries.ENCHANTMENTS.getValue(HiveBreakEnchantment.ID);
            assertTrue(hiveBreak instanceof HiveBreakEnchantment);
            assertEquals(128, sampleNested(hiveBreak, Collections.singletonList(hiveBreak)));
            return sampleNested(hiveBreak, Collections.emptyList());
        }

        private static int sampleNested(Enchantment hiveBreak, List<Enchantment> explicit) {
            LootFunction enchant = new EnchantRandomly(NO_CONDITIONS, explicit);
            LootTable leaf = table(new LootEntryItem(Items.BOOK, 1, 0, new LootFunction[] {enchant}, NO_CONDITIONS, "book"));
            LootTable child = table(new LootEntryTable(LEAF, 1, 0, NO_CONDITIONS, "leaf"));
            LootTable root = table(new LootEntryTable(CHILD, 1, 0, NO_CONDITIONS, "child"));
            LootTableManager tables = new LootTableManager(null) {
                @Override public LootTable getLootTableFromLocation(ResourceLocation id) {
                    if (CHILD.equals(id)) return child;
                    if (LEAF.equals(id)) return leaf;
                    return LootTable.EMPTY_LOOT_TABLE;
                }
            };
            LootContext context = new LootContext(0, null, tables, null, null, null);
            int hits = 0;
            for (int seed = 0; seed < 128; seed++) {
                List<ItemStack> loot = root.generateLootForPools(new Random(seed), context);
                assertEquals(1, loot.size());
                assertEquals(Items.ENCHANTED_BOOK, loot.get(0).getItem());
                if (EnchantmentHelper.getEnchantments(loot.get(0)).containsKey(hiveBreak)) hits++;
            }
            return hits;
        }

        private static LootTable table(LootEntry entry) {
            return new LootTable(new LootPool[] {new LootPool(new LootEntry[] {entry}, NO_CONDITIONS,
                    new RandomValueRange(1), new RandomValueRange(0), "main")});
        }
    }
}
