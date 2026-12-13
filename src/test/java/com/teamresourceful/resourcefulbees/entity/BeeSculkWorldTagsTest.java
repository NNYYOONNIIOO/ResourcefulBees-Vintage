package com.teamresourceful.resourcefulbees.entity;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.testing.WorldRecipeTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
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
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.Assert.*;

public class BeeSculkWorldTagsTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void actualReloadControlsBothCursorPathsAndRejectsAnInvalidGeneration() throws Throwable {
        // Same method boundary as BeeBoxReleaseTagTest; separate all static Forge/RB state from other JUnit tests.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("verify", Path.class).invoke(null, temp.getRoot().toPath());
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final BlockPos PAD = new BlockPos(8, 64, 8);
        private static final String ROOT = "minecraft:sculk_replaceable";
        private static Block[] ffdTerrain() {
            return new Block[] {FFDBlocks.ROOTED_DIRT, FFDBlocks.DEEPSLATE, FFDBlocks.TUFF,
                    FFDBlocks.CALCITE, FFDBlocks.SMOOTH_BASALT, FFDBlocks.BASALT, FFDBlocks.SOUL_SOIL, FFDBlocks.DRIPSTONE_BLOCK,
                    FFDBlocks.CRIMSON_NYLIUM, FFDBlocks.WARPED_NYLIUM, FFDBlocks.MUD, FFDBlocks.MUDDY_MANGROVE_ROOTS,
                    FFDBlocks.MOSS_BLOCK, FFDBlocks.BLACKSTONE};
        }

        public static void verify(Path root) throws Exception {
            bootstrap(Files.createDirectory(root.resolve("config")));
            UnstartedServer server = new UnstartedServer(root.toFile());
            MemoryWorld world = new MemoryWorld(server, Files.createDirectory(root.resolve("world")).toFile());
            Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
            try {
                assertNull(BeeTraitRuntime.serverSculkSubstrates());
                BeeTraitRuntime.start(server);
                Predicate<IBlockState> initial = BeeTraitRuntime.serverSculkSubstrates();
                assertNotNull(initial);
                verifyDonorDefaults(initial);

                IBlockState dirt = Blocks.DIRT.getDefaultState();
                IBlockState obsidian = Blocks.OBSIDIAN.getDefaultState();
                conversion(world, dirt, true, true);
                conversion(world, obsidian, false, false);
                movement(world, true, true);

                Path patch = pack(packs, "10-sculk");
                // Subtag replace; world aliases must also pass the pre-existing block-tag validation.
                tag(patch, "minecraft:base_stone_overworld", "{\"replace\":true,\"values\":[\"minecraft:granite\",\"minecraft:polished_granite\"]}");
                tag(patch, "test:exclude", "{\"values\":[\"minecraft:red_sand\",\"minecraft:red_terracotta\"]}");
                Path top = tag(patch, ROOT, "{\"values\":[\"minecraft:obsidian\",\"minecraft:cut_sandstone\","
                        + "{\"id\":\"minecraft:sulfur\",\"required\":false}],\"remove\":[\"minecraft:dirt\",\"#test:exclude\","
                        + "\"#minecraft:nylium\",\"minecraft:cinnabar\",\"#test:absent\"]}");
                assertSame("editing pack files is inert before reload", initial, BeeTraitRuntime.serverSculkSubstrates());
                movement(world, true, true);

                reload(server, true);
                Predicate<IBlockState> removed = BeeTraitRuntime.serverSculkSubstrates();
                assertNotSame(initial, removed);
                assertFalse(removed.test(Blocks.SAND.getStateFromMeta(1)));
                Path restoreRed = tag(pack(packs, "20-restore-red"), ROOT, "{\"values\":[\"minecraft:red_sand\"]}");
                reload(server, true);
                Predicate<IBlockState> modified = BeeTraitRuntime.serverSculkSubstrates();
                assertNotSame(removed, modified);
                assertFalse(removed.test(Blocks.SAND.getStateFromMeta(1)));
                assertTrue("the lower snapshot is immutable", initial.test(dirt));
                assertFalse(initial.test(obsidian));
                assertFalse("remove an ID inherited through two levels", modified.test(dirt));
                assertTrue(modified.test(Blocks.DIRT.getStateFromMeta(1))); // coarse dirt stays
                assertFalse(modified.test(FFDBlocks.CRIMSON_NYLIUM.getDefaultState()));
                assertFalse(modified.test(FFDBlocks.WARPED_NYLIUM.getDefaultState()));
                assertTrue(modified.test(Blocks.SAND.getStateFromMeta(0)));
                assertTrue("a higher layer can re-add the removed state", modified.test(Blocks.SAND.getStateFromMeta(1)));
                assertFalse(modified.test(Blocks.STAINED_HARDENED_CLAY.getStateFromMeta(14)));
                assertTrue(modified.test(Blocks.STAINED_HARDENED_CLAY.getStateFromMeta(6)));
                assertFalse(modified.test(Blocks.STONE.getDefaultState()));
                assertTrue(modified.test(Blocks.STONE.getStateFromMeta(1)));
                assertTrue(modified.test(Blocks.STONE.getStateFromMeta(2)));
                assertFalse(modified.test(Blocks.STONE.getStateFromMeta(3)));
                assertTrue(modified.test(Blocks.SANDSTONE.getStateFromMeta(0)));
                assertFalse(modified.test(Blocks.SANDSTONE.getStateFromMeta(1)));
                assertTrue(modified.test(Blocks.SANDSTONE.getStateFromMeta(2)));
                assertFalse(modified.test(Blocks.RED_SANDSTONE.getStateFromMeta(2)));
                assertTrue(modified.test(FFDBlocks.BASALT.getDefaultState()));
                conversion(world, dirt, false, true);
                conversion(world, obsidian, true, false);
                movement(world, false, true);

                // The previously valid changed generation, not bundled defaults, survives each failed reload.
                for (String missing : Arrays.asList("minecraft:cinnabar", "minecraft:sulfur", "minecraft:pale_moss_block", "#test:absent")) {
                    tag(patch, ROOT, "{\"replace\":true,\"values\":[\"" + missing + "\"]}");
                    reload(server, false);
                    assertTrue(server.message, server.message.contains(missing));
                    assertSame(modified, BeeTraitRuntime.serverSculkSubstrates());
                }
                // A remove is an operation on membership, not an escape from a required add.
                // Its failed preparation must still be atomic.
                tag(patch, ROOT, "{\"values\":[\"test:unregistered\"],\"remove\":[\"test:unregistered\"]}");
                reload(server, false);
                assertTrue(server.message, server.message.contains("test:unregistered"));
                assertSame(modified, BeeTraitRuntime.serverSculkSubstrates());
                movement(world, false, true);
                conversion(world, dirt, false, true);
                conversion(world, obsidian, true, false);

                Files.delete(restoreRed);
                tag(patch, ROOT, "{\"replace\":true,\"values\":[]}");
                reload(server, true);
                assertNotNull("published empty is not the uninitialized fallback", BeeTraitRuntime.serverSculkSubstrates());
                conversion(world, dirt, false, true);
                conversion(world, obsidian, false, false);
                assertFalse(BeeSculkCursor.isReplaceableSubstrate(Blocks.SANDSTONE.getDefaultState()));
                movement(world, false, true); // With no eligible support the fallback movement still runs.

                tag(patch, ROOT, "{\"replace\":true,\"values\":[\"minecraft:cut_red_sandstone\",\"farmers_future_delight:deepslate\"]}");
                reload(server, true);
                Predicate<IBlockState> replaced = BeeTraitRuntime.serverSculkSubstrates();
                assertFalse(replaced.test(Blocks.RED_SANDSTONE.getStateFromMeta(0)));
                assertFalse(replaced.test(Blocks.RED_SANDSTONE.getStateFromMeta(1)));
                assertTrue(replaced.test(Blocks.RED_SANDSTONE.getStateFromMeta(2)));
                assertFalse(replaced.test(Blocks.SANDSTONE.getStateFromMeta(2)));
                acceptVariants(replaced, FFDBlocks.DEEPSLATE);

                Files.delete(top);
                Files.delete(patch.resolve("data/minecraft/tags/block/base_stone_overworld.json"));
                reload(server, true);
                verifyDonorDefaults(BeeTraitRuntime.serverSculkSubstrates());
                movement(world, true, true);
                conversion(world, dirt, true, true);
            } finally {
                BeeTraitRuntime.stop();
                DimensionManager.setWorld(0, null, server);
            }
            assertNull(BeeTraitRuntime.serverSculkSubstrates());
        }

        private static void verifyDonorDefaults(Predicate<IBlockState> actual) {
            // Independent 49-ID projection control, using real Forge states, not a synthetic donor tag.
            List<Block> direct = Arrays.asList(Blocks.GRASS, Blocks.MYCELIUM, Blocks.HARDENED_CLAY, Blocks.NETHERRACK,
                    Blocks.GRAVEL, Blocks.SOUL_SAND, Blocks.CLAY, Blocks.END_STONE);
            Block[] ffd = ffdTerrain();
            int ids = direct.size() + ffd.length + 4 + 3 + 2 + 16 + 2;
            assertEquals(49, ids);
            for (Block block : direct) acceptVariants(actual, block);
            for (Block block : ffd) acceptVariants(actual, block);
            for (Block block : Arrays.asList(Blocks.DIRT, Blocks.SAND, Blocks.STAINED_HARDENED_CLAY)) acceptVariants(actual, block);
            for (IBlockState state : Blocks.STONE.getBlockState().getValidStates()) {
                assertEquals(state.toString(), state.getValue(BlockStone.VARIANT).isNatural(), actual.test(state));
            }
            for (IBlockState state : Blocks.SANDSTONE.getBlockState().getValidStates()) {
                assertEquals(state.toString(), state.getValue(BlockSandStone.TYPE) == BlockSandStone.EnumType.DEFAULT, actual.test(state));
            }
            for (IBlockState state : Blocks.RED_SANDSTONE.getBlockState().getValidStates()) {
                assertEquals(state.toString(), state.getValue(BlockRedSandstone.TYPE) == BlockRedSandstone.EnumType.DEFAULT, actual.test(state));
            }
            for (Block block : Arrays.asList(Blocks.AIR, Blocks.OBSIDIAN, Blocks.COBBLESTONE, FFDBlocks.SCULK)) {
                assertFalse(block.getRegistryName().toString(), actual.test(block.getDefaultState()));
            }
        }

        private static void acceptVariants(Predicate<IBlockState> actual, Block block) {
            for (IBlockState state : block.getBlockState().getValidStates()) assertTrue(state.toString(), actual.test(state));
        }

        private static void conversion(MemoryWorld world, IBlockState support, boolean beeConverts, boolean nativeConverts) {
            world.pad(support, false);
            BeeSculkCursor bee = new BeeSculkCursor(PAD, 100);
            bee.update(world, PAD);
            assertEquals(support.toString(), beeConverts ? FFDBlocks.SCULK.getDefaultState() : support, world.getBlockState(PAD.east()));
            if (beeConverts) assertEquals(99, bee.charge);
            world.pad(support, false);
            new SculkSpread.Cursor(PAD, 100).update(world, PAD);
            assertEquals(support.toString(), nativeConverts ? FFDBlocks.SCULK.getDefaultState() : support, world.getBlockState(PAD.east()));
        }

        private static void movement(MemoryWorld world, boolean beeEast, boolean nativeEast) {
            world.pad(Blocks.DIRT.getDefaultState(), true);
            BeeSculkCursor bee = new BeeSculkCursor(PAD, 100);
            bee.update(world, PAD);
            assertEquals(beeEast ? PAD.east() : PAD.west(), bee.pos);
            assertEquals(100, bee.charge);
            world.pad(Blocks.DIRT.getDefaultState(), true);
            SculkSpread.Cursor nativeCursor = new SculkSpread.Cursor(PAD, 100);
            nativeCursor.update(world, PAD);
            assertEquals(nativeEast ? PAD.east() : PAD.west(), nativeCursor.pos);
        }

        private static Path pack(Path packs, String id) throws IOException {
            Path pack = Files.createDirectories(packs.resolve(id));
            write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Sculk tag JUnit\",\"pack_format\":3}}");
            return pack;
        }

        private static Path tag(Path pack, String id, String contents) throws IOException {
            ResourceLocation name = new ResourceLocation(id);
            Path file = pack.resolve("data/" + name.getResourceDomain() + "/tags/block/" + name.getResourcePath() + ".json");
            write(file, contents);
            return file;
        }

        private static void write(Path file, String contents) throws IOException {
            Files.createDirectories(file.getParent());
            Files.write(file, contents.getBytes(StandardCharsets.UTF_8));
        }

        private static void reload(UnstartedServer server, boolean accepted) {
            // Standalone JUnit has no FML @Cancelable transformer. No snapshot is injected by this fixture.
            CommandEvent event = new CommandEvent(new CommandReload(), server, new String[0]) {
                @Override public boolean isCancelable() { return true; }
            };
            BeeTraitRuntime.reload(event);
            assertEquals(!accepted, event.isCanceled());
        }

        private static void bootstrap(Path config) throws Exception {
            // Production reload also stages traits and recipes; reuse the headless registry pattern from BeeBoxReleaseTagTest.
            Bootstrap.register();
            WorldRecipeTestRegistries.registerCalming();
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            set(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            set(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            set(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            set(Loader.class, Loader.instance(), "namedMods", Collections.emptyMap());
            set(Loader.class, Loader.instance(), "canonicalConfigDir", config.toFile());
            for (Block block : ffdTerrain()) ForgeRegistries.BLOCKS.register(block);
            ForgeRegistries.BLOCKS.register(FFDBlocks.SCULK);
            ForgeRegistries.BLOCKS.registerAll(FFDBlocks.SCULK_VEINS);
            BundledDefaults defaults = BundledDefaults.load(false, false);
            set(ResourcefulBees.class, null, "bundledDefaults", defaults);
            BeeContent.load(defaults);
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEYCOMB_BLOCK);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
        }

        private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }
    }

    /** Dry, explicitly loaded pad with real block/vein states; no chunks, world init, tracking or ticking. */
    private static final class MemoryWorld extends WorldServer {
        private final Map<BlockPos, IBlockState> blocks = new HashMap<>();
        private final Set<BlockPos> loaded = new HashSet<>();

        MemoryWorld(MinecraftServer server, File save) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return save; }
            }, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "sculk-tags"), 0, new Profiler());
        }

        void pad(IBlockState east, boolean movement) {
            BlockPos p = Checks.PAD;
            blocks.clear();
            loaded.clear();
            loaded.addAll(Arrays.asList(p, p.east(), p.west()));
            rand.setSeed(1L); // East is visited first with the unmodified motion-only seed.
            if (movement) {
                loaded.addAll(Arrays.asList(p.east().down(), p.west().down()));
                blocks.put(p.east().down(), east);
                blocks.put(p.west().down(), Blocks.OBSIDIAN.getDefaultState());
                IBlockState vein = BlockSculkVein.stateFor(BlockSculkVein.bit(EnumFacing.DOWN), false);
                blocks.put(p.east(), vein);
                blocks.put(p.west(), vein);
            } else {
                blocks.put(p, BlockSculkVein.stateFor(BlockSculkVein.bit(EnumFacing.EAST), false));
                blocks.put(p.east(), east);
            }
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            assertTrue("unloaded write " + pos, loaded.contains(pos));
            return blocks.put(pos.toImmutable(), state) != state;
        }
        @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return loaded.contains(pos); }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent event, SoundCategory category, float vol, float pitch) {}
        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class UnstartedServer extends MinecraftServer {
        String message = "";

        UnstartedServer(File path) {
            super(path, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setPlayerList(new PlayerList(this) {});
        }
        @Override public void sendMessage(ITextComponent text) { message = text.getUnformattedText(); }
        @Override public boolean init() { throw new AssertionError("JUnit must not start Minecraft"); }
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
