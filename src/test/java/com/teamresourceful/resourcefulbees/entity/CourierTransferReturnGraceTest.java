package com.teamresourceful.resourcefulbees.entity;

import com.google.common.base.Predicate;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.logistics.BlockColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ServerCommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.stats.StatisticsManagerServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Test;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class CourierTransferReturnGraceTest {
    @Test public void transferringANewlyReleasedCourierKeepsTheRemainingReturnGrace() throws Throwable {
        // The native selector scans new goals every 3 updates; 100 - 22 is a whole number of scans.
        verifyTransfer(22);
    }

    @Test public void transferringAfterGraceExpiresDoesNotStartANewGrace() throws Throwable {
        verifyTransfer(100);
    }

    private static void verifyTransfer(int ticksSinceRelease) throws Throwable {
        // Keep the Forge registry and dimension bookkeeping isolated from the other suites.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        URLClassLoader worker = (URLClassLoader) CourierTransferReturnGraceTest.class.getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(worker.getURLs(), null)) {
            thread.setContextClassLoader(isolated);
            isolated.loadClass(Checks.class.getName()).getMethod("run", int.class).invoke(null, ticksSinceRelease);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos OLD_HOME = new BlockPos(6, 64, 6);
        private static final BlockPos ENTRANCE = OLD_HOME.east();
        private static final BlockPos NEW_HOME = ENTRANCE.east();
        private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");
        private static final int OCCUPATION = 150, GRACE = 100;

        public static void run(int elapsed) throws IOException {
            Bootstrap.register();
            ColonyContent.registerTile();
            BeeContent.load(BundledDefaults.load(false, false));
            BeeContent.forEachType((id, discriminator, type) -> {
                if (SPECIES.equals(id)) ForgeRegistries.ENTITIES.register(new EntityEntry(type, "courier_bee").setRegistryName(id));
            });
            DimensionManager.init();
            UnstartedServer server = new UnstartedServer();
            MemoryWorld world = new MemoryWorld(server);
            try {
                verify(world, server, elapsed);
            } finally {
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static void verify(MemoryWorld world, UnstartedServer server, int elapsed) {
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 1), "CourierTest"),
                    new PlayerInteractionManager(world)) {
                @Override public void sendMessage(ITextComponent message) { }
            };
            player.setPosition(ENTRANCE.getX() + .5, ENTRANCE.getY(), ENTRANCE.getZ() - 1.5);
            ItemHoneyDipper dipper = new ItemHoneyDipper();
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(dipper));
            EntityResourcefulBee initial = (EntityResourcefulBee) EntityList.createEntityByIDFromName(SPECIES, world);
            assertNotNull(initial);
            assertTrue(initial.hasCourierAbility());
            initial.setUniqueId(new UUID(0, 8801));
            initial.setPosition(ENTRANCE.getX() + .5, ENTRANCE.getY() + .5, ENTRANCE.getZ() + .5);
            world.bee = initial;
            UUID id = initial.getUniqueID();
            useDipper(player, dipper, world, OLD_HOME, EnumFacing.EAST);
            homeTasks(initial).onUpdateTasks();
            assertTrue(initial.isDead);
            assertEquals(1, world.oldHome.couriers().storedCount());

            for (int i = 0; i < OCCUPATION; ++i) {
                world.advance();
                world.oldHome.update();
            }
            EntityResourcefulBee released = world.bee;
            assertNotSame(initial, released);
            assertTrue(released.isEntityAlive());
            assertEquals(id, released.getUniqueID());
            assertEquals(0, world.oldHome.couriers().storedCount());
            assertEquals(ENTRANCE, world.newHome.couriers().entrance(world));
            assertTrue(released.getDistanceSqToCenter(ENTRANCE) <= 1D); // No relocation after actual release.
            long releasedAt = world.getTotalWorldTime();
            for (int i = 0; i < elapsed; ++i) world.tickCourier();
            assertEquals(elapsed == GRACE, released.courier().canReturn());

            useDipper(player, dipper, world, NEW_HOME, EnumFacing.WEST);
            assertFalse(world.oldHome.couriers().contains(id));
            assertTrue(world.newHome.couriers().contains(id));
            assertTrue(released.courier().belongsTo(world.newHome));
            assertNull(released.courier().trip().routeId());
            assertFalse(released.courier().trip().hasCargo());
            assertTrue("The new entrance is open and the controller would otherwise accept it",
                    world.newHome.couriers().canStore(released));

            EntityAITasks home = homeTasks(released);
            boolean canReturnAfterTransfer = released.courier().canReturn();
            home.onUpdateTasks();
            int storedAfterTransfer = world.newHome.couriers().storedCount();
            System.out.printf("R88_COURIER_GRACE after_transfer elapsed=%d can_return=%s active=%s stored_new=%d%n",
                    elapsed, canReturnAfterTransfer, released.isEntityAlive(), storedAfterTransfer);
            assertEquals("Stored by the new controller on the first return AI scan", elapsed == GRACE ? 1 : 0, storedAfterTransfer);
            for (int i = elapsed + 1; i <= GRACE; ++i) {
                world.tickCourier();
                assertEquals("Return eligibility at age " + i, i == GRACE, released.courier().canReturn());
                home.onUpdateTasks();
                assertEquals("Stored by the new controller at age " + i, i == GRACE ? 1 : 0, world.newHome.couriers().storedCount());
            }
            assertTrue(released.isDead);
            assertEquals(GRACE, world.getTotalWorldTime() - releasedAt);
            System.out.printf("R88_COURIER_GRACE stored_new=1 elapsed=%d original_clock=true%n", GRACE);
        }

        private static void useDipper(EntityPlayerMP player, ItemHoneyDipper dipper, MemoryWorld world, BlockPos pos, EnumFacing side) {
            ItemStack held = player.getHeldItemMainhand();
            assertTrue(dipper.itemInteractionForEntity(held, player, world.bee, EnumHand.MAIN_HAND));
            assertEquals(world.bee.getUniqueID(), ItemHoneyDipper.selectedId(held));
            assertEquals(EnumActionResult.SUCCESS, dipper.onItemUseFirst(player, world, pos, side, .5F, .5F, .5F, EnumHand.MAIN_HAND));
            assertNull(ItemHoneyDipper.selectedId(held));
        }

        // Use the actual registered home goal with Forge's selector; unrelated pollination and motion aren't stepped.
        private static EntityAITasks homeTasks(EntityResourcefulBee bee) {
            EntityAITasks tasks = new EntityAITasks(new Profiler());
            tasks.addTask(4, bee.tasks.taskEntries.stream().map(entry -> entry.action)
                    .filter(CourierHomeGoal.class::isInstance).findFirst().get());
            return tasks;
        }

        private static final class MemoryWorld extends WorldServer {
            final TileColonyController oldHome, newHome;
            EntityResourcefulBee bee;

            MemoryWorld(UnstartedServer server) {
                super(server, new SaveHandlerMP(), new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false,
                        WorldType.FLAT), "courier-transfer-return-grace"), 0, new Profiler());
                mapStorage = new MapStorage(null);
                getWorldInfo().setWorldTotalTime(400);
                oldHome = controller(OLD_HOME);
                newHome = controller(NEW_HOME);
            }

            private TileColonyController controller(BlockPos pos) {
                TileColonyController tile = new TileColonyController();
                tile.setPos(pos);
                tile.setWorld(this);
                return tile;
            }

            void advance() { getWorldInfo().setWorldTotalTime(getTotalWorldTime() + 1); }
            void tickCourier() { advance(); bee.courier().tick(bee); }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override public File getChunkSaveLocation() {
                // Forge probes <chunk-save>/data; the Java 8 archive is a file, not a writable save directory.
                File noSave = new File(System.getProperty("java.home"), "lib/rt.jar");
                if (!noSave.isFile()) throw new AssertionError("Expected Java 8");
                return noSave;
            }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return OLD_HOME; }
            @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return (pos.getX() >> 4) == 0 && (pos.getZ() >> 4) == 0; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
            @Override public IBlockState getBlockState(BlockPos pos) {
                if (!OLD_HOME.equals(pos) && !NEW_HOME.equals(pos)) return Blocks.AIR.getDefaultState();
                return ColonyContent.CONTROLLER.getDefaultState().withProperty(BlockColonyController.FACING,
                        OLD_HOME.equals(pos) ? EnumFacing.EAST : EnumFacing.WEST);
            }
            @Nullable @Override public TileEntity getTileEntity(BlockPos pos) {
                return OLD_HOME.equals(pos) ? oldHome : NEW_HOME.equals(pos) ? newHome : null;
            }
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB box,
                                                                           @Nullable Predicate<? super T> filter) {
                if (!activeBee() || !type.isInstance(bee) || !box.intersects(bee.getEntityBoundingBox())) return Collections.emptyList();
                T entity = type.cast(bee);
                return filter == null || filter.apply(entity) ? Collections.singletonList(entity) : Collections.emptyList();
            }
            private boolean activeBee() { return bee != null && bee.isEntityAlive(); }
            @Nullable @Override public Entity getEntityFromUuid(UUID id) { return activeBee() && bee.getUniqueID().equals(id) ? bee : null; }
            @Override public boolean spawnEntity(Entity entity) {
                assertFalse(activeBee());
                assertTrue(entity instanceof EntityResourcefulBee);
                bee = (EntityResourcefulBee) entity;
                return true;
            }
            @Override public void playSound(@Nullable EntityPlayer player, BlockPos pos, SoundEvent sound,
                                            SoundCategory category, float volume, float pitch) { }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        }

        private static final class UnstartedServer extends MinecraftServer {
            UnstartedServer() {
                super(new File("."), Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
                setPlayerList(new PlayerList(this) {
                    @Override public StatisticsManagerServer getPlayerStatsFile(EntityPlayer player) { return null; }
                    @Override public PlayerAdvancements getPlayerAdvancements(EntityPlayerMP player) { return null; }
                });
            }
            @Override public ServerCommandManager createCommandManager() { return null; }
            @Override public boolean init() { throw new AssertionError("Do not start a server"); }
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
            @Override public String shareToLAN(GameType mode, boolean commands) { throw new AssertionError("No network"); }
        }
    }
}
