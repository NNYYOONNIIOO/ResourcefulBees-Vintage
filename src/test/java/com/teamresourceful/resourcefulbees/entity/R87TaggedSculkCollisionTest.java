package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.testing.WorldRecipeTestRegistries;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.registries.GameData;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class R87TaggedSculkCollisionTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void taggedBottomStairsLiftTheTreadButNotTheRiserOrSpectator() throws Throwable {
        verify(true, false);
    }

    @Test public void taggedTopStairsLiftToTheTopOfTheAddedHalfNotTheOldCeiling() throws Throwable {
        verify(true, true);
    }

    @Test public void aNativeStairWithoutTheWorldTagRemainsUnconverted() throws Throwable {
        verify(false, false);
    }

    private void verify(boolean tagged, boolean top) throws Throwable {
        // Isolate FFD's registrations and the published Resourceful Bees snapshot.
        try (URLClassLoader isolated = new URLClassLoader(((URLClassLoader) getClass().getClassLoader()).getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("verify", Path.class, boolean.class, boolean.class)
                        .invoke(null, temp.getRoot().toPath(), tagged, top);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Checks {
        private static final BlockPos FLOWER = new BlockPos(-9, 64, -8);
        private static final BlockPos SUPPORT = FLOWER.up().east();
        private static final ResourceLocation STAIRS = new ResourceLocation("minecraft:oak_stairs");

        public static void verify(Path root, boolean tagged, boolean top) throws Exception {
            R86BeeSculkConversionTest.Checks.bootstrap();
            WorldRecipeTestRegistries.registerCalming();
            BundledDefaults defaults = BundledDefaults.load(false, false);
            ReflectionHelper.setPrivateValue(ResourcefulBees.class, null, defaults, "bundledDefaults");
            ReflectionHelper.setPrivateValue(Loader.class, Loader.instance(), Files.createDirectory(root.resolve("config")).toFile(),
                    "canonicalConfigDir");
            // The production tag transaction also stages bundled machine recipes and traits.
            BeeContent.load(defaults);
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEYCOMB_BLOCK);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
            BeeDefinition definition = BeeDefinition.decode(defaults, new ResourceLocation("test:r87_sculk"),
                    new JsonParser().parse("{\"resourcefulbees:core/v1\":{\"flower\":[\"minecraft:obsidian\"]},"
                            + "\"resourcefulbees:rendering/v1\":{\"texture\":\"test/sculk\"},"
                            + "\"resourcefulbees:trait/v1\":{\"sculkCharge\":10,\"traits\":[\"resourcefulbees:sculk\"]}}")
                            .getAsJsonObject());
            assertSame(Blocks.OAK_STAIRS, ForgeRegistries.BLOCKS.getValue(STAIRS));
            IBlockState stair = Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.WEST)
                    .withProperty(BlockStairs.HALF, top ? BlockStairs.EnumHalf.TOP : BlockStairs.EnumHalf.BOTTOM);
            TagHost host = new TagHost(root.toFile());
            try {
                BeeTraitRuntime.start(host);
                assertNotNull(BeeTraitRuntime.serverSculkSubstrates());
                assertFalse(BeeTraitRuntime.serverSculkSubstrates().test(stair));
                if (tagged) {
                    Path pack = root.resolve("datapacks/r87");
                    Path json = pack.resolve("data/minecraft/tags/block/sculk_replaceable.json");
                    Files.createDirectories(json.getParent());
                    Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"R87 stairs\"}}"
                            .getBytes(StandardCharsets.UTF_8));
                    Files.write(json, "{\"replace\":true,\"values\":[\"minecraft:oak_stairs\"]}".getBytes(StandardCharsets.UTF_8));
                    BeeTraitRuntime.start(host);
                    assertTrue(BeeTraitRuntime.serverSculkSubstrates().test(stair));
                    assertFalse(BeeTraitRuntime.serverSculkSubstrates().test(Blocks.OBSIDIAN.getDefaultState()));
                }
                runPollination(definition, stair, tagged, top);
            } finally {
                BeeTraitRuntime.stop();
            }
        }

        private static void runPollination(BeeDefinition definition, IBlockState stair, boolean tagged, boolean top) {
            GrowthWorld world = new GrowthWorld();
            assertTrue(world.setBlockState(FLOWER, Blocks.OBSIDIAN.getDefaultState()));
            assertTrue(world.setBlockState(SUPPORT, stair));
            assertTrue(BlockSculkVein.hasSupport(world, FLOWER.up(), EnumFacing.EAST));
            List<AxisAlignedBB> old = new ArrayList<>();
            stair.addCollisionBoxToList(world, SUPPORT, new AxisAlignedBB(SUPPORT), old, null, false);
            assertEquals("native straight stair has two collision boxes", 2, old.size());
            assertEquals("R86's envelope is nevertheless a full cube", new AxisAlignedBB(BlockPos.ORIGIN),
                    stair.getCollisionBoundingBox(world, SUPPORT));

            double addedFloor = top ? 0D : 0.5D;
            double addedTop = addedFloor + 0.5D;
            double firstY = addedFloor + (top ? 0.125D : 0D);
            double secondY = addedFloor + 0.25D;
            ProbeItem first = item(world, "first", 0.75D, firstY, 0.375D);
            ProbeItem second = item(world, "second", 0.875D, secondY, 0.75D);
            ProbeItem oldRiser = item(world, "old riser", 0.25D, firstY, 0.5D);
            ProbeItem clear = item(world, "already clear", 0.75D, addedTop, 0.5D);
            EntityPlayer spectator = new EntityPlayer(world, new GameProfile(new UUID(0L, 1L), "spectator")) {
                @Override public boolean isSpectator() { return true; }
                @Override public boolean isCreative() { return false; }
            };
            spectator.setPosition(SUPPORT.getX() + 0.75D, SUPPORT.getY() + firstY, SUPPORT.getZ() + 0.5D);
            assertTrue(world.spawnEntity(spectator));

            EntityResourcefulBee bee = new EntityResourcefulBee(world, definition) {};
            bee.enablePersistence();
            bee.setNoGravity(true);
            bee.setFlowerPos(FLOWER); // The cached flower isolates consumption from autonomous search.
            bee.setPollinationCooldown(0);
            bee.getRNG().setSeed(42L);
            world.rand.setSeed(2L);
            hold(bee);
            assertTrue(bee.isFlower(FLOWER));
            assertFalse(bee.hasNectar());
            assertTrue(world.spawnEntity(bee));
            boolean hovered = false;
            for (int i = 0; i < 1220 && !bee.hasNectar(); i++) {
                hold(bee);
                world.updateEntity(bee);
                hovered |= bee.isPollinating();
                if (!bee.hasNectar()) assertSame(stair, world.getBlockState(SUPPORT));
            }
            assertTrue("a real goal must hover, stop and grant nectar", hovered && !bee.isPollinating() && bee.hasNectar());
            assertEquals(FLOWER, bee.getFlowerPos());

            assertSame(tagged ? FFDBlocks.SCULK.getDefaultState() : stair, world.getBlockState(SUPPORT));
            assertPosition(oldRiser, 0.25D, firstY, 0.5D);
            assertPosition(clear, 0.75D, addedTop, 0.5D);
            assertPosition(spectator, 0.75D, firstY, 0.5D);
            assertPosition(first, 0.75D, tagged ? addedTop : firstY, 0.375D);
            assertPosition(second, 0.875D, tagged ? addedTop : secondY, 0.75D);
            if (tagged) {
                assertEquals(new AxisAlignedBB(0.5D, addedFloor, 0D, 1D, addedTop, 1D).offset(SUPPORT), world.queried);
                assertEquals(Arrays.asList(first, second), world.candidates);
                assertEquals(Arrays.asList("write", "query", "first", "second", "sound"), world.order);
            } else assertTrue(world.order.isEmpty());
        }

        private static void hold(EntityResourcefulBee bee) {
            bee.setPosition(FLOWER.getX() + 0.5D, FLOWER.getY() + 1.5D, FLOWER.getZ() + 0.5D);
            bee.motionX = bee.motionY = bee.motionZ = 0D;
        }

        private static ProbeItem item(GrowthWorld world, String name, double x, double y, double z) {
            ProbeItem item = new ProbeItem(world, name, SUPPORT.getX() + x, SUPPORT.getY() + y, SUPPORT.getZ() + z);
            assertTrue(world.spawnEntity(item));
            return item;
        }

        private static void assertPosition(Entity entity, double x, double y, double z) {
            assertEquals(SUPPORT.getX() + x, entity.posX, 0D);
            assertEquals(SUPPORT.getY() + y, entity.getEntityBoundingBox().minY, 0D);
            assertEquals(SUPPORT.getY() + y, entity.posY, 0D);
            assertEquals(SUPPORT.getZ() + z, entity.posZ, 0D);
        }

        private static final class ProbeItem extends EntityItem {
            private final GrowthWorld room;
            private final String name;

            ProbeItem(GrowthWorld room, String name, double x, double y, double z) {
                super(room, x, y, z, new ItemStack(Items.STICK));
                this.room = room;
                this.name = name;
            }

            @Override public void setPositionAndUpdate(double x, double y, double z) {
                room.order.add(name);
                super.setPositionAndUpdate(x, y, z);
            }
        }

        /** Real Forge storage, lookup, and entity ticks; the spies delegate to World. */
        private static final class GrowthWorld extends World {
            private final Map<Long, Chunk> chunks = new HashMap<>();
            private final List<String> order = new ArrayList<>();
            private AxisAlignedBB queried;
            private List<Entity> candidates;
            private boolean afterWrite, heardSpread;

            GrowthWorld() {
                super(null, info(), new WorldProviderSurface(), new Profiler(), false);
                provider.setWorld(this);
            }

            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                boolean result = super.setBlockState(pos, state, flags);
                if (result && SUPPORT.equals(pos) && state.getBlock() == FFDBlocks.SCULK) {
                    order.add("write");
                    afterWrite = true;
                }
                return result;
            }

            @Override public List<Entity> getEntitiesWithinAABBExcludingEntity(Entity excluded, AxisAlignedBB bounds) {
                List<Entity> entities = super.getEntitiesWithinAABBExcludingEntity(excluded, bounds);
                if (afterWrite && !heardSpread) {
                    assertNull(excluded);
                    order.add("query");
                    queried = bounds;
                    candidates = new ArrayList<>(entities);
                }
                return entities;
            }

            @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category,
                                            float volume, float pitch) {
                if (SUPPORT.equals(pos) && sound == FFDSounds.SCULK_SPREAD) {
                    order.add("sound");
                    heardSpread = true;
                }
                super.playSound(player, pos, sound, category, volume, pitch);
            }

            @Override public Chunk getChunkFromChunkCoords(int x, int z) {
                return chunks.computeIfAbsent(ChunkPos.asLong(x, z), key -> new Chunk(this, x, z));
            }

            @Override public boolean checkLight(BlockPos pos) { return true; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
            @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        }

        private static WorldInfo info() {
            return new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r87-sculk");
        }

        /** Only supplies the world datapack path to the production resource loader; never starts or ticks. */
        private static final class TagHost extends MinecraftServer {
            private final WorldServer dataWorld;

            TagHost(File root) {
                super(root, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
                setPlayerList(new PlayerList(this) {});
                dataWorld = new WorldServer(this, new SaveHandlerMP() {
                    @Override public File getWorldDirectory() { return root; }
                }, info(), 0, new Profiler()) {
                    @Override protected IChunkProvider createChunkProvider() { return null; }
                    @Override public File getChunkSaveLocation() { return root; }
                };
            }

            @Override public WorldServer getWorld(int dimension) { return dimension == 0 ? dataWorld : null; }
            @Override public boolean init() { throw new AssertionError("The JUnit fixture must not start Minecraft"); }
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
}
