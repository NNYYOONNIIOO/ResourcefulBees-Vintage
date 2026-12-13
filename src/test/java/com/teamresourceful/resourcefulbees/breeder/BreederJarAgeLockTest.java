package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public final class BreederJarAgeLockTest {
    @Test public void machineJarsKeepLockedBabiesLockedAfterRelease() throws Throwable {
        check("machineJars");
    }

    @Test public void keepsLegacyLockAndDoesNotProjectNonBeeLocks() throws Throwable {
        check("legacyAndNonBee");
    }

    private static void check(String scenario) throws Throwable {
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) BreederJarAgeLockTest.class.getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod(scenario).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        public static void machineJars() throws Exception {
            BreederRecipesTest.Checks.register();
            Map<ResourceLocation, JsonObject> fixtures = new LinkedHashMap<>();
            fixtures.put(new ResourceLocation("rbr71breeder", "locked"), recipe("minecraft:paper", true));
            fixtures.put(new ResourceLocation("rbr71breeder", "unlocked"), recipe("minecraft:redstone", false));
            BreederRecipes.publish(BreederRecipes.prepare(fixtures));

            TestWorld world = new TestWorld();
            TileBreeder tile = new TileBreeder();
            tile.setWorld(world);
            tile.setPos(new BlockPos(0, 64, 0));
            for (int row = 0; row < TileBreeder.ROWS; row++) {
                int start = TileBreeder.start(row);
                tile.items().setStackInSlot(start, new ItemStack(Items.COAL));
                tile.items().setStackInSlot(start + 1, new ItemStack(row == 0 ? Items.PAPER : Items.REDSTONE, 2));
                tile.items().setStackInSlot(start + 2, new ItemStack(Items.CLAY_BALL));
                tile.items().setStackInSlot(start + 3, new ItemStack(Items.FLINT));
                tile.items().setStackInSlot(start + 4, new ItemStack(Items.PRISMARINE_SHARD));
            }
            for (int tick = 1; tick < 100; tick++) tile.update();
            for (int row = 0; row < TileBreeder.ROWS; row++) {
                assertEquals(99, tile.elapsed(row));
                assertTrue(tile.items().getStackInSlot(TileBreeder.OUTPUT_START + row).isEmpty());
            }
            tile.update();
            assertTrue(tile.items().getStackInSlot(TileBreeder.OUTPUT_START + 2).isEmpty());
            EntityBee locked = releasedChild(tile, world, 0);
            EntityBee unlocked = releasedChild(tile, world, 1);
            assertEquals(-80, locked.getGrowingAge()); // Jar release already respected the donor flag.
            assertEquals(-68, unlocked.getGrowingAge()); // 12 ticks elapsed in the unlocked jar.
            assertFalse(FFDAgeLock.isLocked(unlocked));
            FFDAgeLock.advanceAge(unlocked, unlocked.getGrowingAge() + 1);
            assertEquals(-67, unlocked.getGrowingAge());
            // The mapped offline World has no ASM transformation; use the exact FFD hook
            // that stock 9983436 injects into the ageable entity's living update.
            FFDAgeLock.advanceAge(locked, locked.getGrowingAge() + 1);
            assertEquals("FFD must still block growth after the child leaves its jar", -80, locked.getGrowingAge());
            assertTrue(FFDAgeLock.isLocked(locked));
        }

        public static void legacyAndNonBee() throws Exception {
            BreederRecipesTest.Checks.register();
            NBTTagCompound legacy = BreederJarEntityData.project(new JsonParser().parse(
                    "{\"id\":\"minecraft:bee\",\"AgeLocked\":false,\"ForgeData\":{\"ffdAgeLocked\":true}}"));
            assertTrue(legacy.getCompoundTag("ForgeData").getBoolean("ffdAgeLocked"));
            NBTTagCompound nonBee = BreederJarEntityData.project(new JsonParser().parse(
                    "{\"id\":\"minecraft:pig\",\"AgeLocked\":true}"));
            assertTrue(nonBee.getBoolean("AgeLocked"));
            assertFalse(nonBee.hasKey("ForgeData"));
        }

        private static EntityBee releasedChild(TileBreeder tile, World world, int row) {
            int start = TileBreeder.start(row);
            assertSame(Items.COAL, tile.items().getStackInSlot(start).getItem());
            assertSame(Items.CLAY_BALL, tile.items().getStackInSlot(start + 2).getItem());
            assertTrue(tile.items().getStackInSlot(start + 1).isEmpty());
            assertTrue(tile.items().getStackInSlot(start + 3).isEmpty());
            assertTrue(tile.items().getStackInSlot(start + 4).isEmpty());
            ItemStack jar = tile.items().getStackInSlot(TileBreeder.OUTPUT_START + row);
            assertSame(BeeContainers.jar(), jar.getItem());
            assertEquals(1, jar.getCount());
            assertEquals(new ResourceLocation("minecraft:pig"), ItemBeeJar.species(jar));
            NBTTagCompound occupant = jar.getTagCompound().getCompoundTag("JarBee");
            NBTTagCompound snapshot = occupant.getCompoundTag("EntityData");
            assertEquals(FFDEntities.BEE_ID.toString(), snapshot.getString("id"));
            assertEquals(row == 0, snapshot.getBoolean("AgeLocked"));
            assertEquals(100L, occupant.getLong("InsertionTime"));
            assertEquals(-80, snapshot.getInteger("Age"));
            EntityBee child = (EntityBee) BeeInContainer.release(FFDEntities.BEE_ID, snapshot, occupant.getLong("InsertionTime"), world);
            assertNotNull(child);
            assertEquals("keep", child.getEntityData().getString("rbtest_marker"));
            assertEquals(-80, snapshot.getInteger("Age")); // Do not advance the stored template.
            return child;
        }

        private static JsonObject recipe(String feed, boolean locked) {
            return new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"time\":100,\"optional\":\"minecraft:prismarine_shard\","
                    + "\"parent1\":{\"parent\":\"minecraft:coal\",\"feedItems\":\"" + feed + "\",\"feedAmount\":2},"
                    + "\"parent2\":{\"parent\":\"minecraft:clay_ball\",\"feedItems\":\"minecraft:flint\"},"
                    + "\"outputs\":[{\"child\":{\"id\":\"resourcefulbees:bee_jar\",\"components\":{\"resourcefulbees:jar_bee\":{"
                    + "\"entity_type\":\"minecraft:pig\",\"display_name\":\"Machine label\",\"color\":\"#edc343\",\"insertion_game_time\":100,"
                    + "\"entity_data\":{\"id\":\"minecraft:bee\",\"Age\":-80,\"AgeLocked\":" + locked
                    + ",\"NoAI\":1,\"ForgeData\":{\"rbtest_marker\":\"keep\"}}}}}}]}").getAsJsonObject();
        }

        private static final class TestWorld extends World {
            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.FLAT), "breeder-age-lock"),
                        new WorldProviderSurface(), new Profiler(), false);
                provider.setWorld(this);
                worldInfo.setWorldTotalTime(112L);
            }

            @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }
    }
}
