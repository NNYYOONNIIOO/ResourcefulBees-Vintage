package com.teamresourceful.resourcefulbees.logistics;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ServerCommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.stats.StatisticsManagerServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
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
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.Test;
import org.objectweb.asm.Type;

import javax.annotation.Nullable;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class DipperLogisticsPendingEditTest {
    @Test public void canArmWhilePendingAndRetryExactlyOnceAfterTheFirstEditApplies() throws Throwable {
        // Keep Forge capability injection and DimensionManager state local to this test.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        URLClassLoader worker = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(worker.getURLs(), null)) {
            thread.setContextClassLoader(isolated);
            isolated.loadClass(Checks.class.getName()).getMethod("run").invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final String SELECTION = "DipperLogistics";
        private static final BlockPos HOME = new BlockPos(6, 64, 6);
        private static final Endpoint FROM = new Endpoint(HOME.east(2), EnumFacing.WEST);
        private static final Endpoint TO = new Endpoint(HOME.east(4), EnumFacing.UP);
        private static final Endpoint NEW_FROM = new Endpoint(HOME.north(2), EnumFacing.EAST);
        private static final Endpoint NEW_TO = new Endpoint(HOME.north(4), EnumFacing.DOWN);

        public static void run() {
            Bootstrap.register();
            ASMDataTable data = new ASMDataTable();
            data.addASMData(null, CapabilityInject.class.getName(), CapabilityItemHandler.class.getName(),
                    "ITEM_HANDLER_CAPABILITY", Collections.<String, Object>singletonMap("value", Type.getType(IItemHandler.class)));
            CapabilityManager.INSTANCE.injectCapabilities(data);
            CapabilityItemHandler.register();
            assertNotNull(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY);
            DimensionManager.init();

            FixtureServer server = new FixtureServer();
            FixtureWorld world = new FixtureWorld(server);
            try {
                verifyEditSequence(server, world);
            } finally {
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static void verifyEditSequence(FixtureServer server, FixtureWorld world) {
            FixturePlayer player = new FixturePlayer(server, world);
            ItemHoneyDipper dipper = new ItemHoneyDipper();
            ItemStack held = new ItemStack(dipper);
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            TileColonyController colony = new TileColonyController();
            colony.setPos(HOME);
            colony.setWorld(world);
            world.tiles.put(HOME, colony);
            world.tiles.put(NEW_FROM.pos, new ItemPort(NEW_FROM.side));
            world.tiles.put(NEW_TO.pos, new ItemPort(NEW_TO.side));
            UUID id = new UUID(0, 7);
            assertTrue(colony.addRoute(new CourierRoute(id, CourierRoute.Resource.ITEM, FROM, TO, true, 0,
                    CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE)));

            assertTrue(DipperLogistics.beginEdit(player, colony, id, true));
            assertEquals(EnumActionResult.SUCCESS, click(dipper, player, world, NEW_FROM));
            assertFalse(DipperLogistics.hasSelection(held));
            assertTrue(colony.isPending(id));
            long firstQueued = colony.routeRevision();

            assertTrue("A pending source edit must not block arming the destination edit",
                    DipperLogistics.beginEdit(player, colony, id, false));
            assertTrue(DipperLogistics.hasSelection(held));
            NBTTagCompound armed = held.getTagCompound().getCompoundTag(SELECTION).copy();
            assertEquals(id, armed.getUniqueId("EditRoute"));
            assertTrue(armed.hasKey("EditSource"));
            assertFalse(armed.getBoolean("EditSource"));
            assertEquals(firstQueued, colony.routeRevision());

            assertEquals(EnumActionResult.FAIL, click(dipper, player, world, NEW_TO));
            assertEquals(armed, held.getTagCompound().getCompoundTag(SELECTION));
            assertTrue(colony.isPending(id));
            assertEquals(firstQueued, colony.routeRevision());
            assertEquals(FROM, colony.routes().get(id).source);
            assertEquals(TO, colony.routes().get(id).destination);

            colony.update();
            assertFalse(colony.isPending(id));
            assertEquals(NEW_FROM, colony.routes().get(id).source);
            assertEquals(TO, colony.routes().get(id).destination);
            assertEquals(armed, held.getTagCompound().getCompoundTag(SELECTION));
            long firstApplied = colony.routeRevision();
            assertEquals(firstQueued + 1, firstApplied);

            assertEquals(EnumActionResult.SUCCESS, click(dipper, player, world, NEW_TO));
            assertFalse(DipperLogistics.hasSelection(held));
            assertTrue(colony.isPending(id));
            assertEquals(firstApplied + 1, colony.routeRevision());
            assertEquals(EnumActionResult.PASS, click(dipper, player, world, NEW_TO));
            assertEquals(firstApplied + 1, colony.routeRevision());
            colony.update();
            assertFalse(colony.isPending(id));
            assertEquals(NEW_FROM, colony.routes().get(id).source);
            assertEquals(NEW_TO, colony.routes().get(id).destination);
            assertEquals(EnumActionResult.PASS, click(dipper, player, world, NEW_TO));
            assertEquals(firstApplied + 2, colony.routeRevision());
            assertEquals(Arrays.asList("edit_source_selected", "edit_endpoint_queued", "edit_destination_selected",
                    "edit_endpoint_rejected", "edit_endpoint_queued"), player.messages);
        }

        private static EnumActionResult click(ItemHoneyDipper dipper, EntityPlayerMP player, WorldServer world, Endpoint target) {
            return dipper.onItemUseFirst(player, world, target.pos, target.side, .5F, .5F, .5F, EnumHand.MAIN_HAND);
        }

        private static final class FixtureServer extends MinecraftServer {
            FixtureServer() {
                super(new File("."), Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
                setPlayerList(new PlayerList(this) {
                    @Override public StatisticsManagerServer getPlayerStatsFile(EntityPlayer player) { return null; }
                    @Override public PlayerAdvancements getPlayerAdvancements(EntityPlayerMP player) { return null; }
                });
            }
            @Override public ServerCommandManager createCommandManager() { return null; }
            @Override public boolean init() { throw new AssertionError("Do not start the test server"); }
            @Override public boolean canStructuresSpawn() { return false; }
            @Override public GameType getGameType() { return GameType.CREATIVE; }
            @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
            @Override public boolean isHardcore() { return false; }
            @Override public int getOpPermissionLevel() { return 0; }
            @Override public boolean shouldBroadcastRconToOps() { return false; }
            @Override public boolean shouldBroadcastConsoleToOps() { return false; }
            @Override public boolean isDedicatedServer() { return false; }
            @Override public boolean shouldUseNativeTransport() { return false; }
            @Override public boolean isCommandBlockEnabled() { return false; }
            @Override public String shareToLAN(GameType mode, boolean commands) { throw new AssertionError("No network in this test"); }
        }

        private static final class FixtureWorld extends WorldServer {
            final Map<BlockPos, TileEntity> tiles = new HashMap<>();

            FixtureWorld(FixtureServer server) {
                super(server, new SaveHandlerMP(), new WorldInfo(new WorldSettings(0, GameType.CREATIVE, false, false,
                        WorldType.FLAT), "pending-dipper-unit"), 0, new Profiler());
                mapStorage = new MapStorage(null);
            }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override public File getChunkSaveLocation() {
                // Forge probes <chunk-save>/data during construction. A regular file prevents any save directory.
                File noSave = new File(System.getProperty("java.home"), "lib/rt.jar");
                if (!noSave.isFile()) throw new AssertionError("The fixture needs the pinned Java 8 runtime");
                return noSave;
            }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return HOME; }
            @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return true; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
            @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
            @Override public IBlockState getBlockState(BlockPos pos) {
                return HOME.equals(pos) ? ColonyContent.CONTROLLER.getDefaultState() : Blocks.AIR.getDefaultState();
            }
            @Override public List<AxisAlignedBB> getCollisionBoxes(@Nullable Entity entity, AxisAlignedBB bounds) { return Collections.emptyList(); }
            @Override public long getTotalWorldTime() { return 1; } // Avoid unrelated periodic scans/transfers.
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) {}
        }

        private static final class FixturePlayer extends EntityPlayerMP {
            final List<String> messages = new ArrayList<>();

            FixturePlayer(FixtureServer server, FixtureWorld world) {
                super(server, world, new GameProfile(new UUID(0, 1), "DipperTest"), new PlayerInteractionManager(world));
            }
            @Override public void sendMessage(ITextComponent message) {
                String key = ((TextComponentTranslation) message).getKey();
                String prefix = "items.resourcefulbees.honey_dipper.";
                assertTrue(key, key.startsWith(prefix));
                messages.add(key.substring(prefix.length()));
            }
        }

        private static final class ItemPort extends TileEntity {
            final EnumFacing face;
            final IItemHandler inventory = new ItemStackHandler(1);

            ItemPort(EnumFacing face) { this.face = face; }
            @Override public <T> T getCapability(Capability<T> cap, @Nullable EnumFacing side) {
                return cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY && side == face
                        ? CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(inventory) : null;
            }
        }
    }
}
