package com.teamresourceful.resourcefulbees.entity;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.network.FMLEmbeddedChannel;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.network.FFDNetwork;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class R86BeeSculkConversionTest {
    @Test public void pollinatedSoulSandConversionClearsTheNewCollisionOnly() throws Throwable { verify("soulSand"); }
    @Test public void pollinatedFfdMudConversionClearsTheSameCollisionStrip() throws Throwable { verify("mud"); }
    @Test public void aFullHeightSubstrateDoesNotDisplaceABodyInItsOldCollision() throws Throwable { verify("fullHeight"); }
    @Test public void aRefusedSculkWriteDoesNotDisplaceAnEntity() throws Throwable { verify("refused"); }

    private void verify(String test) throws Throwable {
        // Do not leak bootstrapped FFD blocks, the network channel, or Forge's mapping into other tests.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                Class<?> checks = isolated.loadClass(Checks.class.getName());
                checks.getMethod("bootstrap").invoke(null);
                checks.getMethod(test).invoke(null);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final BlockPos FLOWER = new BlockPos(8, 64, 8);
        private static final BlockPos EDIT = FLOWER.up().east();
        private static BeeDefinition definition;

        public static void bootstrap() throws IOException {
            Bootstrap.register();
            // Mapped JUnit has no launch tweaker for FFD's literal SRG creative-tab lookup.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            Object oldClasses = ReflectionHelper.getPrivateValue(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap");
            try {
                ReflectionHelper.setPrivateValue(FMLDeobfuscatingRemapper.class, remapper, ImmutableBiMap.of(tabs, tabs), "classNameBiMap");
                ReflectionHelper.setPrivateValue(FMLDeobfuscatingRemapper.class, remapper,
                        ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")), "fieldNameMaps");
                ForgeRegistries.BLOCKS.registerAll(FFDBlocks.SCULK_VEINS);
                ForgeRegistries.BLOCKS.registerAll(FFDBlocks.SCULK, FFDBlocks.MUD);
            } finally {
                ReflectionHelper.setPrivateValue(FMLDeobfuscatingRemapper.class, remapper, oldClasses, "classNameBiMap");
            }
            ReflectionHelper.setPrivateValue(Loader.class, Loader.instance(), Collections.emptyMap(), "namedMods");
            // The mapped enum includes BUKKIT although the offline FML registry only initializes two sides.
            EnumMap<Side, Map<String, FMLEmbeddedChannel>> channels = ReflectionHelper.getPrivateValue(
                    NetworkRegistry.class, NetworkRegistry.INSTANCE, "channels");
            for (Side side : Side.values()) channels.computeIfAbsent(side, ignored -> new HashMap<>());
            FFDNetwork.init();
            // There is no running server/player list; terminate the visual packet at the embedded channel.
            NetworkRegistry.INSTANCE.getChannel("ffd_biomes", Side.SERVER).pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    promise.setSuccess();
                }
            });
            definition = BeeDefinition.decode(BundledDefaults.load(false, false), new ResourceLocation("test:sculk_conversion"),
                    new JsonParser().parse("{\"resourcefulbees:core/v1\":{\"flower\":[\"minecraft:obsidian\"]},"
                            + "\"resourcefulbees:rendering/v1\":{\"texture\":\"test/sculk\"},"
                            + "\"resourcefulbees:trait/v1\":{\"sculkCharge\":10,\"traits\":[\"resourcefulbees:sculk\"]}}")
                            .getAsJsonObject());
        }

        public static void soulSand() {
            convertsLowSupport(Blocks.SOUL_SAND);
        }

        public static void mud() {
            convertsLowSupport(FFDBlocks.MUD);
        }

        public static void fullHeight() {
            GrowthWorld world = growthRoom(Blocks.STONE);
            EntityArmorStand insideOldShape = stand(world, 0.5D, 0.875D);
            pollinate(world, Blocks.STONE);
            assertSame(FFDBlocks.SCULK, world.getBlockState(EDIT).getBlock());
            assertFeet(insideOldShape, 0.5D, 0.875D);
        }

        public static void refused() {
            GrowthWorld world = growthRoom(Blocks.SOUL_SAND);
            EntityArmorStand standing = stand(world, 0.5D, 0.875D);
            world.refuseConversion = true;
            pollinate(world, Blocks.SOUL_SAND);
            assertTrue(world.attemptedConversion);
            assertSame(Blocks.SOUL_SAND, world.getBlockState(EDIT).getBlock());
            assertFeet(standing, 0.5D, 0.875D);
        }

        private static void convertsLowSupport(Block block) {
            GrowthWorld world = growthRoom(block);
            assertEquals(0.875D, world.getBlockState(EDIT).getCollisionBoundingBox(world, EDIT).maxY, 0D);
            EntityArmorStand standing = stand(world, 0.5D, 0.875D);
            EntityArmorStand overhanging = stand(world, 1.125D, 0.9375D);
            EntityArmorStand clearAbove = stand(world, 0.5D, 1D);
            EntityArmorStand beside = stand(world, 1.25D, 0.875D);

            pollinate(world, block);

            IBlockState sculk = world.getBlockState(EDIT);
            assertSame(FFDBlocks.SCULK, sculk.getBlock());
            assertEquals(1D, sculk.getCollisionBoundingBox(world, EDIT).maxY, 0D);
            assertFeet(standing, 0.5D, 1D);
            assertFeet(overhanging, 1.125D, 1D);
            assertFeet(clearAbove, 0.5D, 1D);
            assertFeet(beside, 1.25D, 0.875D);
        }

        private static GrowthWorld growthRoom(Block support) {
            GrowthWorld world = new GrowthWorld();
            assertTrue(world.setBlockState(FLOWER, Blocks.OBSIDIAN.getDefaultState()));
            assertTrue(world.setBlockState(EDIT, support.getDefaultState()));
            assertTrue(BlockSculkVein.hasSupport(world, FLOWER.up(), EnumFacing.EAST));
            return world;
        }

        private static void pollinate(GrowthWorld world, Block before) {
            EntityResourcefulBee bee = new EntityResourcefulBee(world, definition) {};
            bee.enablePersistence();
            bee.setNoGravity(true);
            bee.setFlowerPos(FLOWER); // Use an existing, valid address; target selection is not under test.
            bee.setPollinationCooldown(0);
            holdAtFlower(bee);
            bee.getRNG().setSeed(42L);
            world.rand.setSeed(2L);
            assertTrue(bee.isFlower(FLOWER));
            assertFalse(bee.hasNectar());
            assertTrue(world.spawnEntity(bee));

            boolean hovered = false;
            for (int i = 0; i < 1220 && !bee.hasNectar(); i++) {
                holdAtFlower(bee);
                world.updateEntity(bee); // Native goal selection, completion, then the bee's production mob tick.
                hovered |= bee.isPollinating();
                if (!bee.hasNectar()) assertSame("changed before pollination", before, world.getBlockState(EDIT).getBlock());
            }
            assertTrue("the registered pollination task must actually hover", hovered);
            assertTrue("pollination must grant nectar", bee.hasNectar());
            assertFalse(bee.isPollinating());
            assertEquals(FLOWER, bee.getFlowerPos());
        }

        private static void holdAtFlower(EntityResourcefulBee bee) {
            bee.setPosition(FLOWER.getX() + 0.5D, FLOWER.getY() + 1.5D, FLOWER.getZ() + 0.5D);
            bee.motionX = bee.motionY = bee.motionZ = 0D;
        }

        private static EntityArmorStand stand(GrowthWorld world, double x, double y) {
            EntityArmorStand stand = new EntityArmorStand(world, EDIT.getX() + x, EDIT.getY() + y, EDIT.getZ() + 0.5D);
            assertTrue(world.spawnEntity(stand));
            return stand;
        }

        private static void assertFeet(EntityArmorStand stand, double x, double y) {
            assertEquals(EDIT.getX() + x, stand.posX, 0D);
            assertEquals(EDIT.getZ() + 0.5D, stand.posZ, 0D);
            assertEquals(EDIT.getY() + y, stand.posY, 0D);
            assertEquals(EDIT.getY() + y, stand.getEntityBoundingBox().minY, 0D);
        }

        /** Forge World/Chunk state, entity lookup and ticks, without a server, save or game loop. */
        private static final class GrowthWorld extends World {
            private final Map<Long, Chunk> chunks = new HashMap<>();
            private boolean refuseConversion;
            private boolean attemptedConversion;

            GrowthWorld() {
                super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r86-sculk"),
                        new WorldProviderSurface(), new Profiler(), false);
                provider.setWorld(this);
            }

            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                if (EDIT.equals(pos) && state.getBlock() == FFDBlocks.SCULK) {
                    attemptedConversion = true;
                    if (refuseConversion) return false;
                }
                return super.setBlockState(pos, state, flags);
            }

            @Override public Chunk getChunkFromChunkCoords(int x, int z) {
                return chunks.computeIfAbsent(ChunkPos.asLong(x, z), key -> new Chunk(this, x, z));
            }

            @Override public boolean checkLight(BlockPos pos) { return true; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
            @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        }
    }
}
