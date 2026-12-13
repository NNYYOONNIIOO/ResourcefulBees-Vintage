package com.teamresourceful.resourcefulbees.beebox;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import io.netty.buffer.Unpooled;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.tutorial.Tutorial;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.CPacketCreativeInventoryAction;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.stats.RecipeBook;
import net.minecraft.stats.StatisticsManager;
import net.minecraft.stats.StatisticsManagerServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class BeeBoxCreativePickTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void register() throws Throwable {
        // Bootstrap vanilla/Forge and modify their registries only in this suite's class loader.
        isolated = new URLClassLoader(((URLClassLoader) BeeBoxCreativePickTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(BeeBoxCreativePickTest.class.getName() + "$Checks");
        run("register", new Class<?>[0]);
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void ctrlPickOfFilledReusableBoxCanBePlacedWithTheSameBees() throws Throwable { filled(false); }
    @Test public void ctrlPickOfFilledTemporaryBoxCanBePlacedWithTheSameBees() throws Throwable { filled(true); }
    @Test public void plainCreativePickOfFilledBoxDoesNotCopyData() throws Throwable { pick(false, true); }
    @Test public void ctrlPickOfEmptyBoxDoesNotInventBees() throws Throwable { pick(true, false); }
    @Test public void survivalPickOnlySelectsAnExistingItem() throws Throwable {
        run("survival", new Class<?>[]{File.class}, temp.getRoot());
    }

    private void filled(boolean temporary) throws Throwable {
        run("pick", new Class<?>[]{File.class, boolean.class, boolean.class, boolean.class},
                temp.getRoot(), temporary, true, true);
    }

    private void pick(boolean ctrl, boolean occupied) throws Throwable {
        run("pick", new Class<?>[]{File.class, boolean.class, boolean.class, boolean.class},
                temp.getRoot(), false, ctrl, occupied);
    }

    private static void run(String method, Class<?>[] signature, Object... args) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(method, signature).invoke(null, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos SOURCE = new BlockPos(8, 64, 9);
        private static final BlockPos DESTINATION = new BlockPos(10, 64, 9);
        private static final GameProfile PLAYER = new GameProfile(new UUID(0, 88), "BeeBoxPicker");
        private static final String TILE_TAG = "BlockEntityTag";
        private static final String MARKER = "r88_source_marker";

        public static void register() {
            Bootstrap.register();
            BeeBoxContent.registerTile();
            BeeBoxContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            BeeBoxContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }

        public static void pick(File root, boolean temporary, boolean ctrl, boolean occupied) throws Exception {
            BlockBeeBox block = temporary ? BeeBoxContent.TEMPORARY : BeeBoxContent.REUSABLE;
            try (Fixture fixture = new Fixture(root)) {
                NBTTagList residents = occupied ? residents() : new NBTTagList();
                TileBeeBox source = fixture.placeAndWatch(block, residents);
                assertEquals(residents, occupants(save(source)));
                // Change the server after the chunk tag was sent. Even unrelated Tile NBT must come from the server.
                source.getTileData().setString(MARKER, "authoritative");
                NBTTagCompound before = save(source);
                assertFalse(fixture.player.canUseCommandBlock());

                CPacketCreativeInventoryAction request = fixture.pick(ctrl);
                assertNotNull("Middle-click must send a real creative slot packet", request);
                assertEquals(36 + fixture.client.player.inventory.currentItem, request.getSlotId());
                assertSame(Item.getItemFromBlock(block), request.getStack().getItem());
                NBTTagCompound wireTag = request.getStack().getSubCompound(TILE_TAG);
                if (ctrl) {
                    assertNotNull(wireTag);
                    assertEquals(SOURCE, position(wireTag));
                    assertTrue("Forge only saw the client Tile, not the server residents", occupants(wireTag).hasNoTags());
                    assertFalse(wireTag.getCompoundTag("ForgeData").hasKey(MARKER));
                    NBTTagCompound display = request.getStack().getSubCompound("display");
                    assertNotNull(display);
                    assertEquals("(+NBT)", display.getTagList("Lore", NBT.TAG_STRING).getStringTagAt(0));
                } else {
                    assertNull(wireTag);
                }

                ItemStack picked = fixture.applyAndSync(request);
                assertSame(Item.getItemFromBlock(block), picked.getItem());
                assertEquals(1, picked.getCount());
                assertTrue("This is not a rewritten portable-drop stack", BeeBoxOccupants.read(picked).hasNoTags());
                NBTTagCompound serverTag = picked.getSubCompound(TILE_TAG);
                if (ctrl) {
                    NBTTagCompound expected = before.copy();
                    for (String axis : new String[]{"x", "y", "z"}) expected.removeTag(axis);
                    assertEquals("The server rewrites BlockEntityTag from the live source", expected, serverTag);
                } else {
                    assertNull("A plain pick must not get the server Tile data", serverTag);
                }

                ItemStack roundTripped = new ItemStack(picked.writeToNBT(new NBTTagCompound()));
                TileBeeBox placed = fixture.place(roundTripped, DESTINATION);
                NBTTagCompound restored = save(placed);
                assertEquals("Native placement must retain the picked occupants", ctrl ? residents : new NBTTagList(), occupants(restored));
                assertEquals(ctrl ? "authoritative" : "", restored.getCompoundTag("ForgeData").getString(MARKER));
                assertEquals(DESTINATION, position(restored));
                assertSame(source, fixture.world.getTileEntity(SOURCE));
                assertEquals("Creative pick copies; it does not clear or move the original", before, save(source));
            }
        }

        public static void survival(File root) throws Exception {
            try (Fixture fixture = new Fixture(root)) {
                BlockBeeBox block = BeeBoxContent.REUSABLE;
                TileBeeBox source = fixture.placeAndWatch(block, residents());
                CPacketCreativeInventoryAction inFlight = fixture.pick(true);
                assertNotNull(inFlight);
                fixture.mode(GameType.SURVIVAL);
                fixture.player.connection.processCreativeInventoryAction(inFlight);
                assertTrue(fixture.player.inventoryContainer.getSlot(inFlight.getSlotId()).getStack().isEmpty());

                fixture.client.player.inventory.clear();
                assertNull(fixture.pick(true));
                assertTrue(fixture.client.player.getHeldItemMainhand().isEmpty());
                fixture.client.player.inventory.setInventorySlotContents(2, new ItemStack(block));
                assertNull(fixture.pick(true));
                assertEquals(2, fixture.client.player.inventory.currentItem);
                assertNull(fixture.client.player.getHeldItemMainhand().getSubCompound(TILE_TAG));
                assertEquals(residents(), occupants(save(source)));
            }
        }

        private static NBTTagCompound save(TileEntity tile) { return tile.writeToNBT(new NBTTagCompound()); }
        private static NBTTagList occupants(NBTTagCompound tag) { return tag.getTagList("occupants", NBT.TAG_COMPOUND); }
        private static BlockPos position(NBTTagCompound tag) {
            assertTrue(tag.hasKey("x", NBT.TAG_INT) && tag.hasKey("y", NBT.TAG_INT) && tag.hasKey("z", NBT.TAG_INT));
            return new BlockPos(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z"));
        }

        private static NBTTagList residents() {
            NBTTagList result = new NBTTagList();
            result.appendTag(resident("resourcefulbees:coal_bee", 1));
            result.appendTag(resident(FFDEntities.BEE_ID.toString(), 2));
            return result;
        }

        private static NBTTagCompound resident(String type, int index) {
            NBTTagCompound entity = new NBTTagCompound();
            entity.setString("id", type);
            entity.setUniqueId("UUID", new UUID(88L, index));
            entity.setString("CustomName", "R88 bee " + index);
            entity.setInteger("Age", -200 * index);
            NBTTagCompound forgeData = new NBTTagCompound();
            forgeData.setInteger("r88_identity", index);
            entity.setTag("ForgeData", forgeData);
            NBTTagCompound entry = new NBTTagCompound();
            entry.setString("EntityType", type);
            entry.setLong("InsertionTime", 6_400L + 80L * index);
            entry.setTag("EntityData", entity);
            return entry;
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field result = owner.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        }

        private static <P extends Packet<?>> P roundTrip(P outbound, P inbound) throws IOException {
            PacketBuffer wire = new PacketBuffer(Unpooled.buffer());
            try {
                outbound.writePacketData(wire);
                inbound.readPacketData(wire);
                assertEquals(0, wire.readableBytes());
                return inbound;
            } finally {
                wire.release();
            }
        }

        private static final class Fixture implements AutoCloseable {
            final MemoryServer server;
            final MemoryWorld world;
            final EntityPlayerMP player;
            final Minecraft client;
            final SnapshotWorld watched;
            final NetHandlerPlayClient clientHandler;
            CPacketCreativeInventoryAction request;
            SPacketSetSlot reply;

            Fixture(File root) throws Exception {
                server = new MemoryServer(root);
                world = new MemoryWorld(server, root);
                player = new EntityPlayerMP(server, world, PLAYER, new PlayerInteractionManager(world));
                new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
                    @Override public void sendPacket(Packet<?> packet) {
                        if (packet instanceof SPacketSetSlot) reply = (SPacketSetSlot) packet;
                    }
                };
                player.inventoryContainer.addListener(player);

                // Only supply the state used by the real click/slot handlers; never construct or start a GUI.
                Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
                client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
                field(Minecraft.class, "instance").set(null, client);
                field(Minecraft.class, "mcThread").set(client, Thread.currentThread());
                field(Minecraft.class, "tutorial").set(client, new Tutorial(client));
                clientHandler = new NetHandlerPlayClient(client, null, null, PLAYER) {
                    @Override public void sendPacket(Packet<?> packet) {
                        assertTrue(packet instanceof CPacketCreativeInventoryAction);
                        assertNull(request);
                        request = (CPacketCreativeInventoryAction) packet;
                    }
                };
                watched = new SnapshotWorld(clientHandler);
                client.world = watched;
                client.player = new EntityPlayerSP(client, watched, clientHandler, new StatisticsManager(), new RecipeBook());
                client.playerController = new PlayerControllerMP(client, clientHandler);
                client.objectMouseOver = new RayTraceResult(new Vec3d(8.5, 64.5, 9.5), EnumFacing.UP, SOURCE);
                mode(GameType.CREATIVE);
            }

            void mode(GameType mode) {
                player.interactionManager.setGameType(mode);
                client.playerController.setGameType(mode);
            }

            TileBeeBox placeAndWatch(BlockBeeBox block, NBTTagList residents) {
                ItemStack startingStack = new ItemStack(block);
                NBTTagCompound tag = new NBTTagCompound();
                BeeBoxOccupants.write(tag, residents);
                if (!tag.hasNoTags()) startingStack.setTagCompound(tag);
                TileBeeBox source = place(startingStack, SOURCE);
                watched.state = world.getBlockState(SOURCE);
                watched.tile = new TileBeeBox();
                watched.tile.setWorld(watched);
                watched.tile.setPos(SOURCE);
                watched.tile.handleUpdateTag(source.getUpdateTag());
                return source;
            }

            TileBeeBox place(ItemStack stack, BlockPos pos) {
                world.setBlockState(pos.down(), Blocks.STONE.getDefaultState(), 3);
                Item item = stack.getItem();
                player.setHeldItem(EnumHand.MAIN_HAND, stack);
                assertEquals(EnumActionResult.SUCCESS, item.onItemUse(player, world, pos.down(),
                        EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F));
                assertSame(item, Item.getItemFromBlock(world.getBlockState(pos).getBlock()));
                return (TileBeeBox) world.getTileEntity(pos);
            }

            CPacketCreativeInventoryAction pick(boolean ctrl) throws Exception {
                request = null;
                // Inject a key state into LWJGL's Java buffer, not a new implementation of ForgeHooks.
                Field created = field(Keyboard.class, "created");
                ByteBuffer keys = (ByteBuffer) field(Keyboard.class, "keyDownBuffer").get(null);
                int modifier = Minecraft.IS_RUNNING_ON_MAC ? Keyboard.KEY_LMETA : Keyboard.KEY_LCONTROL;
                byte previousKey = keys.get(modifier);
                boolean previousCreated = created.getBoolean(null);
                try {
                    created.setBoolean(null, true);
                    keys.put(modifier, ctrl ? (byte) 1 : (byte) 0);
                    Method click = Minecraft.class.getDeclaredMethod("middleClickMouse");
                    click.setAccessible(true);
                    click.invoke(client);
                } finally {
                    keys.put(modifier, previousKey);
                    created.setBoolean(null, previousCreated);
                }
                return request == null ? null : roundTrip(request, new CPacketCreativeInventoryAction());
            }

            ItemStack applyAndSync(CPacketCreativeInventoryAction incoming) throws IOException {
                reply = null;
                player.connection.processCreativeInventoryAction(incoming);
                player.inventoryContainer.detectAndSendChanges();
                assertNotNull("The inventory container must send the authoritative slot back", reply);
                assertEquals(incoming.getSlotId(), reply.getSlot());
                clientHandler.handleSetSlot(roundTrip(reply, new SPacketSetSlot()));
                ItemStack held = client.player.getHeldItemMainhand();
                assertTrue(ItemStack.areItemStacksEqual(player.inventoryContainer.getSlot(incoming.getSlotId()).getStack(), held));
                return held;
            }

            @Override public void close() throws ReflectiveOperationException {
                field(Minecraft.class, "instance").set(null, null);
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static final class SnapshotWorld extends WorldClient {
            IBlockState state;
            TileBeeBox tile;

            SnapshotWorld(NetHandlerPlayClient handler) {
                super(handler, settings(), 0, EnumDifficulty.NORMAL, new Profiler());
            }

            @Override public IBlockState getBlockState(BlockPos pos) {
                return SOURCE.equals(pos) && state != null ? state : Blocks.AIR.getDefaultState();
            }
            @Override public TileEntity getTileEntity(BlockPos pos) { return SOURCE.equals(pos) ? tile : null; }
        }

        private static WorldSettings settings() { return new WorldSettings(88L, GameType.CREATIVE, false, false, WorldType.FLAT); }

        private static final class MemoryWorld extends WorldServer {
            private final Map<BlockPos, IBlockState> states = new HashMap<>();
            private final Map<BlockPos, TileEntity> tiles = new HashMap<>();

            MemoryWorld(MemoryServer server, File root) {
                super(server, new SaveHandlerMP() {
                    @Override public File getWorldDirectory() { return root; }
                }, new WorldInfo(settings(), "beebox-pick-unit-test"), 0, new Profiler());
            }

            @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
            @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return true; }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return pos; }
            @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                if (getBlockState(pos) == state) return false;
                states.put(pos.toImmutable(), state);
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
        }

        private static final class MemoryServer extends MinecraftServer {
            MemoryServer(File root) {
                super(root, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
                setPlayerList(new PlayerList(this) {
                    @Override public StatisticsManagerServer getPlayerStatsFile(EntityPlayer player) { return null; }
                    @Override public PlayerAdvancements getPlayerAdvancements(EntityPlayerMP player) { return null; }
                });
            }

            @Override public boolean isCallingFromMinecraftThread() { return true; }
            @Override public boolean init() { throw new AssertionError("A unit test must not start Minecraft"); }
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
            @Override public String shareToLAN(GameType type, boolean cheats) { throw new AssertionError("No network in JUnit"); }
        }
    }
}
