package com.teamresourceful.resourcefulbees.beebox;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.testing.WorldRecipeTestRegistries;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BeeBoxReleaseTagTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void currentWorldTagControlsReleaseWithoutDiscardingRejectedEntries() throws Throwable {
        // Same JVM; isolate Forge registries, dimension state and the published tag from other tests.
        try (URLClassLoader isolated = new URLClassLoader(
                ((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("verify", Path.class)
                        .invoke(null, temp.getRoot().toPath());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
        private static final BlockPos POS = new BlockPos(8, 64, 8);

        public static void verify(Path root) throws Exception {
            Bootstrap.register();
            WorldRecipeTestRegistries.registerCalming();
            // Plain JUnit skips Forge's tweaker; supply the snapshot mapping for FFD's literal SRG field.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            setField(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setField(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps",
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setField(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            // As with other isolated Forge tests, there are no discovered optional mods.
            setField(Loader.class, Loader.instance(), "namedMods", Collections.emptyMap());
            BundledDefaults defaults = BundledDefaults.load(false, false);
            setField(ResourcefulBees.class, null, "bundledDefaults", defaults);
            BeeContent.load(defaults);
            // The real reload also prepares recipes; register the required honey fluids, hive outputs and jar.
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEYCOMB_BLOCK);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
            BeeBoxContent.registerTile();
            setField(Loader.class, Loader.instance(), "canonicalConfigDir", Files.createDirectory(root.resolve("config")).toFile());

            UnstartedServer server = new UnstartedServer(root.toFile());
            Path worldPath = Files.createDirectory(root.resolve("world"));
            MemoryWorld world = new MemoryWorld(server, worldPath.toFile());
            try {
                BeeTraitRuntime.start(server);
                Set<ResourceLocation> original = BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS);
                assertTrue(original.contains(COAL));
                assertTrue(original.contains(FFDEntities.BEE_ID));

                TileBeeBox box = new TileBeeBox();
                box.setWorld(world);
                box.setPos(POS);
                Entity coal = EntityList.createEntityByIDFromName(COAL, world);
                Entity nativeBee = EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, world);
                assertTrue(coal instanceof EntityBee);
                assertTrue(nativeBee instanceof EntityBee);
                assertTrue(box.storeBee((EntityBee) coal));
                assertTrue(box.storeBee((EntityBee) nativeBee));
                NBTTagCompound coalEntry = entries(box).getCompoundTagAt(0);

                Path pack = worldPath.resolve("datapacks/box-test");
                Path tag = pack.resolve("data/minecraft/tags/entity_type/beehive_inhabitors.json");
                Files.createDirectories(tag.getParent());
                Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Bee Box test\",\"pack_format\":3}}"
                        .getBytes(StandardCharsets.UTF_8));
                Files.write(tag, "{\"replace\":true,\"values\":[\"minecraft:bee\"]}".getBytes(StandardCharsets.UTF_8));
                reload(server);
                assertEquals(Collections.singleton(FFDEntities.BEE_ID),
                        BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS));

                box.summon();
                assertEquals("Only the FFD counterpart of minecraft:bee may be released",
                        Collections.singleton(nativeBee.getUniqueID()), world.released.keySet());
                assertEquals(1, box.beeCount());
                assertEquals(coalEntry, entries(box).getCompoundTagAt(0));

                Files.delete(tag);
                reload(server);
                assertEquals(original, BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS));
                // This tile still exists in the fixture; standing harvest does not offer a retry.
                box.summon();
                assertEquals(2, world.released.size());
                assertEquals(COAL, EntityList.getKey(world.released.get(coal.getUniqueID())));
                assertEquals(0, box.beeCount());
            } finally {
                BeeTraitRuntime.stop();
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static NBTTagList entries(TileBeeBox box) {
            return BeeBoxOccupants.read(box.writeToNBT(new NBTTagCompound()));
        }

        private static void reload(UnstartedServer server) {
            CommandEvent event = new CommandEvent(new CommandReload(), server, new String[0]);
            BeeTraitRuntime.reload(event);
            assertFalse("The real resource reload handler rejected this fixture pack", event.isCanceled());
        }

        private static void setField(Class<?> owner, Object instance, String name, Object value) throws Exception {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(instance, value);
        }
    }

    /** No chunk loader, ticking, network connection or entity tracking: observe the real release at its spawn boundary. */
    private static final class MemoryWorld extends WorldServer {
        final Map<UUID, Entity> released = new HashMap<>();

        MemoryWorld(MinecraftServer server, File save) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return save; }
            }, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee-box"),
                    0, new Profiler());
        }

        @Override public Entity getEntityFromUuid(UUID uuid) { return released.get(uuid); }
        @Override public boolean spawnEntity(Entity entity) { return released.putIfAbsent(entity.getUniqueID(), entity) == null; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        // Forge probes this directory while building per-world MapStorage, even without a chunk loader.
        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    /** Supplies the world and empty player list expected by the reload handler, but never starts Forge. */
    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File path) {
            super(path, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setPlayerList(new PlayerList(this) {});
        }
        @Override public boolean init() { throw new AssertionError("A unit test must not start Minecraft"); }
        @Override public boolean isCallingFromMinecraftThread() { return true; }
        @Override public boolean canStructuresSpawn() { return false; }
        @Override public GameType getGameType() { return GameType.SURVIVAL; }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public boolean isHardcore() { return false; }
        @Override public int getOpPermissionLevel() { return 0; }
        @Override public boolean shouldBroadcastRconToOps() { return false; }
        @Override public boolean shouldBroadcastConsoleToOps() { return false; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean shouldUseNativeTransport() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public String shareToLAN(GameType type, boolean cheats) { throw new UnsupportedOperationException(); }
    }
}
