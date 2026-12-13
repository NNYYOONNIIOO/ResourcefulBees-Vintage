package com.teamresourceful.resourcefulbees.locator;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.worldgen.LocatorHabitats;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDBiomes;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.Collections;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public class LocatorHabitatsTest {
    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void savedNetherPaletteOverridesSeedAtTheSamplePoint() throws Throwable {
        URLClassLoader tests = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(tests.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("verify", File.class).invoke(null, scratch.getRoot());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        public static void verify(File directory) throws Exception {
            Bootstrap.register();
            // Plain JUnit skips the Forge tweaker that maps FFD's literal SRG reflection field.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            setField(remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setField(remapper, "fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setField(remapper, "methodNameMaps", ImmutableMap.of());
            setField(Loader.instance(), "namedMods", Collections.emptyMap());
            ForgeRegistries.BIOMES.registerAll(FFDBiomes.CRIMSON_FOREST, FFDBiomes.WARPED_FOREST,
                    FFDBiomes.SOUL_SAND_VALLEY, FFDBiomes.BASALT_DELTAS);

            UnstartedServer server = new UnstartedServer(directory);
            WorldServer world = new MemoryNether(server, directory);
            try {
                NetherGeneration.create(world, false, world.getSeed());
                NetherBiomeSource source = NetherGeneration.source(world);
                assertNotNull(source);
                BlockPos point = new BlockPos(-104, 112, 232);
                assertSame(FFDVerticalBiome.NETHER_WASTES, source.get(point.getX(), point.getY(), point.getZ()));
                assertSame(Biomes.HELL, LocatorHabitats.sample(world, point));

                Chunk chunk = new Chunk(world, point.getX() >> 4, point.getZ() >> 4);
                FFDVerticalBiomeManager.put(world, chunk.x, chunk.z, new NetherBiomeSource(21L).sampleChunk(chunk.x, chunk.z));
                NBTTagCompound saved = new NBTTagCompound();
                FFDVerticalBiomeManager.saveChunkData(new ChunkDataEvent.Save(chunk, saved));
                FFDVerticalBiomeManager.unloadChunk(new ChunkEvent.Unload(chunk));
                assertSame(Biomes.HELL, LocatorHabitats.sample(world, point));

                FFDVerticalBiomeManager.loadChunkData(new ChunkDataEvent.Load(chunk, saved));
                assertSame(FFDVerticalBiome.WARPED_FOREST, FFDVerticalBiomeManager.getBiome(world, point));
                assertSame("Use the restored vertical biome at the sample point", FFDBiomes.WARPED_FOREST,
                        LocatorHabitats.sample(world, point));
                FFDVerticalBiomeManager.unloadChunk(new ChunkEvent.Unload(chunk));
                assertSame(Biomes.HELL, LocatorHabitats.sample(world, point));
            } finally {
                FFDVerticalBiomeManager.unloadWorld(new WorldEvent.Unload(world));
                DimensionManager.setWorld(-1, null, server);
            }
        }

        private static void setField(Object owner, String name, Object value) throws ReflectiveOperationException {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        }
    }

    private static final class MemoryNether extends WorldServer {
        MemoryNether(MinecraftServer server, File directory) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return directory; }
            }, new WorldInfo(new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT), "locator"),
                    -1, new Profiler());
        }

        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File directory) {
            super(directory, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setPlayerList(new PlayerList(this) {});
        }

        @Override public boolean init() { throw new AssertionError("A unit test must not start Minecraft"); }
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
