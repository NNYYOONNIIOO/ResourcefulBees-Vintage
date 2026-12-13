package com.teamresourceful.resourcefulbees.beebox;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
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
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class BeeBoxPlacementTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void register() throws Throwable {
        // Keep the actual Forge block/item/Tile registries local to this suite.
        isolated = new URLClassLoader(((URLClassLoader) BeeBoxPlacementTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(BeeBoxPlacementTest.class.getName() + "$Checks");
        run("register", new Class<?>[0]);
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void blockEntityTagKeepsOldOccupantsAcrossPlacementAndReload() throws Throwable { run("restore"); }
    @Test public void theExistingPortableListTakesPrecedenceWithoutMerging() throws Throwable { run("portableWins"); }
    @Test public void unusablePortableDataDoesNotEraseLoadedOccupants() throws Throwable { run("unusablePortable"); }
    @Test public void emptyOrUnappliedTileDataDoesNotCreateOccupants() throws Throwable { run("noAppliedTileTag"); }

    private void run(String scenario) throws Throwable { run(scenario, new Class<?>[]{File.class}, temp.getRoot()); }

    private static void run(String method, Class<?>[] types, Object... args) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(method, types).invoke(null, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos DESTINATION = new BlockPos(12, 64, 12);
        private static final String SNAPSHOT = "r85_snapshot_origin";

        public static void register() {
            Bootstrap.register();
            BeeBoxContent.registerTile();
            BeeBoxContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            BeeBoxContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }

        public static void restore(File root) {
            try (MemoryWorld world = new MemoryWorld(root)) {
                NBTTagList residents = list(coal(), ffd());
                TileBeeBox old = load(world, oldSave(residents));
                assertResidents("The existing Tile format must still load", residents, old);
                assertNotEquals(DESTINATION, old.getPos());

                ItemStack stack = carried(BeeBoxContent.REUSABLE, save(old));
                TileBeeBox placed = world.place(stack, DESTINATION);
                assertEquals("Forge applied the nested Tile tag before the Bee Box callback", "old box",
                        placed.getTileData().getString(SNAPSHOT));
                assertEquals(DESTINATION, placed.getPos());
                assertResidents("Native BlockEntityTag occupants must survive item placement", residents, placed);

                TileBeeBox reloaded = load(world, save(placed));
                assertResidents("A fresh Tile must read back the same residents", residents, reloaded);
                assertEquals("old box", reloaded.getTileData().getString(SNAPSHOT));
                assertEquals(DESTINATION, reloaded.getPos());
            }
        }

        public static void portableWins(File root) {
            try (MemoryWorld world = new MemoryWorld(root)) {
                NBTTagList portable = list(coal());
                ItemStack stack = carried(BeeBoxContent.TEMPORARY, oldSave(list(ffd(), coal())));
                stack.setTagInfo("occupants", portable.copy());
                TileBeeBox placed = world.place(stack, DESTINATION);
                assertEquals("old box", placed.getTileData().getString(SNAPSHOT));
                assertResidents("Do not merge the native snapshot into a filled portable box", portable, placed);
            }
        }

        public static void unusablePortable(File root) {
            try (MemoryWorld world = new MemoryWorld(root)) {
                NBTTagList residents = list(ffd());
                NBTTagList malformedList = list(new NBTTagCompound());
                NBTBase[] noResidents = {new NBTTagList(), new NBTTagString("not a list"), malformedList};
                for (int i = 0; i < noResidents.length; i++) {
                    ItemStack stack = carried(BeeBoxContent.TEMPORARY, oldSave(residents));
                    stack.setTagInfo("occupants", noResidents[i]);
                    TileBeeBox placed = world.place(stack, DESTINATION.east(i));
                    assertResidents("A portable tag with no usable entries is not a clear command", residents, placed);
                }
            }
        }

        public static void noAppliedTileTag(File root) {
            try (MemoryWorld world = new MemoryWorld(root)) {
                TileBeeBox blank = world.place(new ItemStack(BeeBoxContent.REUSABLE), DESTINATION);
                assertFalse(save(blank).hasKey("occupants"));

                // ItemBlock.setTileEntityNBT skips the nested tag without a server. The mod must not parse it itself.
                world.hideServer = true;
                ItemStack stack = carried(BeeBoxContent.REUSABLE, oldSave(list(ffd())));
                TileBeeBox skipped = world.place(stack, DESTINATION.east());
                assertFalse(save(skipped).hasKey("occupants"));
                assertFalse(skipped.getTileData().hasKey(SNAPSHOT));
            }
        }

        // Read real legacy keys, not a production helper that might hide a storage-format regression.
        private static void assertResidents(String message, NBTTagList expected, TileBeeBox tile) {
            assertEquals(message, expected, save(tile).getTagList("occupants", Constants.NBT.TAG_COMPOUND));
        }

        private static NBTTagCompound oldSave(NBTTagList residents) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("id", "resourcefulbees:bee_box");
            tag.setInteger("x", 4);
            tag.setInteger("y", 63);
            tag.setInteger("z", 10);
            tag.setTag("occupants", residents.copy());
            NBTTagCompound data = new NBTTagCompound();
            data.setString(SNAPSHOT, "old box");
            tag.setTag("ForgeData", data);
            return tag;
        }

        private static NBTTagCompound coal() { return occupant("resourcefulbees:coal_bee", 1L, 45L); }
        private static NBTTagCompound ffd() { return occupant(FFDEntities.BEE_ID.toString(), 2L, 90L); }

        private static NBTTagCompound occupant(String type, long id, long time) {
            NBTTagCompound entity = new NBTTagCompound();
            entity.setUniqueId("UUID", new UUID(85L, id));
            entity.setString("CustomName", "R85 resident " + id);
            entity.setInteger("Age", -1200);
            NBTTagCompound data = new NBTTagCompound();
            data.setBoolean("ffdAgeLocked", id == 2L);
            entity.setTag("ForgeData", data);
            NBTTagCompound entry = new NBTTagCompound();
            entry.setString("EntityType", type);
            entry.setLong("InsertionTime", time);
            entry.setTag("EntityData", entity);
            return entry;
        }

        private static NBTTagList list(NBTTagCompound... entries) {
            NBTTagList list = new NBTTagList();
            for (NBTTagCompound entry : entries) list.appendTag(entry);
            return list;
        }

        private static ItemStack carried(BlockBeeBox block, NBTTagCompound tileTag) {
            ItemStack stack = new ItemStack(block);
            stack.setTagInfo("BlockEntityTag", tileTag);
            return stack;
        }

        private static NBTTagCompound save(TileEntity tile) { return tile.writeToNBT(new NBTTagCompound()); }

        private static TileBeeBox load(MemoryWorld world, NBTTagCompound data) {
            TileEntity tile = TileEntity.create(world, data);
            assertTrue("Expected the registered Bee Box Tile", tile instanceof TileBeeBox);
            return (TileBeeBox) tile;
        }

        /** In-memory block storage with no ticking; placement, NBT merging and Tile I/O are production methods. */
        private static final class MemoryWorld extends WorldServer implements AutoCloseable {
            private final Map<BlockPos, IBlockState> blocks = new HashMap<>();
            private final Map<BlockPos, TileEntity> tiles = new HashMap<>();
            private boolean hideServer;

            MemoryWorld(File path) {
                super(new UnstartedServer(path), new SaveHandlerMP() {
                    @Override public File getWorldDirectory() { return path; }
                }, new WorldInfo(new WorldSettings(85L, GameType.SURVIVAL, false, false, WorldType.FLAT), "beebox-placement"),
                        0, new Profiler());
            }

            TileBeeBox place(ItemStack source, BlockPos destination) {
                setBlockState(destination.down(), Blocks.STONE.getDefaultState(), 3);
                ItemStack stack = new ItemStack(source.writeToNBT(new NBTTagCompound()));
                assertFalse(stack.isEmpty());
                EntityPlayer player = new EntityPlayer(this, new GameProfile(new UUID(85L, 3L), "Bee Box Test")) {
                    @Override public boolean isSpectator() { return false; }
                    @Override public boolean isCreative() { return false; }
                };
                player.setHeldItem(EnumHand.MAIN_HAND, stack);
                assertEquals(EnumActionResult.SUCCESS, stack.getItem().onItemUse(player, this, destination.down(),
                        EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F));
                assertTrue(stack.isEmpty());
                assertSame(source.getItem(), Item.getItemFromBlock(getBlockState(destination).getBlock()));
                TileEntity tile = getTileEntity(destination);
                assertTrue(tile instanceof TileBeeBox);
                return (TileBeeBox) tile;
            }

            @Override public MinecraftServer getMinecraftServer() { return hideServer ? null : super.getMinecraftServer(); }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
            @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return true; }
            @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
            @Override public IBlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                if (getBlockState(pos) == state) return false;
                blocks.put(pos.toImmutable(), state);
                if (state.getBlock().hasTileEntity(state)) {
                    TileEntity tile = state.getBlock().createTileEntity(this, state);
                    tile.setWorld(this);
                    tile.setPos(pos);
                    tiles.put(pos.toImmutable(), tile);
                }
                return true;
            }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) {}
            @Override public void playSound(EntityPlayer player, double x, double y, double z, SoundEvent sound,
                                            SoundCategory category, float volume, float pitch) {}
            @Override public void close() { DimensionManager.setWorld(0, null, super.getMinecraftServer()); }
        }

        private static final class UnstartedServer extends MinecraftServer {
            UnstartedServer(File root) {
                super(root, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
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
            @Override public String shareToLAN(GameType type, boolean cheats) { throw new AssertionError("No network in JUnit"); }
        }
    }
}
