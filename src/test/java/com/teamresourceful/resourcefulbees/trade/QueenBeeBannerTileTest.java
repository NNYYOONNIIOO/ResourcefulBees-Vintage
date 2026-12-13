package com.teamresourceful.resourcefulbees.trade;

import com.mojang.authlib.GameProfile;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.Explosion;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.*;

public class QueenBeeBannerTileTest {
    private static final BlockPos POS = new BlockPos(5, 65, 5);
    private static final String LOC_NAME = "item.resourcefulbees.queen_bee_banner";

    @BeforeClass
    public static void register() {
        Bootstrap.register();
        QueenBeeBannerTile.registerTile(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
    }

    @Test
    public void standingHarvestPreservesBothNamesAndPatterns() throws Exception {
        ItemStack banner = tradeStack().setStackDisplayName("My Apiary Banner");
        Fixture fixture = new Fixture(EnumFacing.UP);
        // When the clicked block is replaceable, the snapshot position is the clicked position.
        assertTrue(fixture.world.setBlockState(POS, Blocks.TALLGRASS.getDefaultState(), 2));
        assertEquals(EnumActionResult.SUCCESS, fixture.place(banner.copy(), POS, false));
        TileEntity tile = fixture.world.getTileEntity(POS);
        assertTrue(tile instanceof QueenBeeBannerTile);
        fixture.world.updateEntities();
        assertEquals(Collections.singletonList(tile), fixture.world.loadedTileEntityList);

        IBlockState state = fixture.world.getBlockState(POS);
        int rotation = state.getValue(BlockStandingSign.ROTATION);
        assertTrue(fixture.world.setBlockState(POS, state.withProperty(BlockStandingSign.ROTATION, (rotation + 1) % 16), 2));
        assertSame(tile, fixture.world.getTileEntity(POS));
        ItemStack drop = fixture.harvest();
        assertTrue(ItemStack.areItemStacksEqual(banner, drop));
        assertEquals("My Apiary Banner", drop.getDisplayName());
        drop.clearCustomName();
        assertFalse(drop.hasDisplayName());
        assertEquals(LOC_NAME, drop.getSubCompound("display").getString("LocName"));
    }

    @Test
    public void reloadedStandingAndWallBannersDropExactlyOnceWhenSupportDisappears() throws Exception {
        ItemStack banner = tradeStack();
        for (EnumFacing face : new EnumFacing[]{EnumFacing.UP, EnumFacing.EAST}) {
            Fixture writer = new Fixture(face);
            writer.place(banner.copy());
            IBlockState state = writer.world.getBlockState(POS);
            assertSame(face == EnumFacing.UP ? Blocks.STANDING_BANNER : Blocks.WALL_BANNER, state.getBlock());
            NBTTagCompound saved = writer.world.getTileEntity(POS).writeToNBT(new NBTTagCompound());
            assertEquals("resourcefulbees:queen_bee_banner", saved.getString("id"));

            Fixture reader = new Fixture(face);
            assertTrue(reader.world.setBlockState(POS, state, 2));
            reader.world.removeTileEntity(POS);
            TileEntity tile = TileEntity.create(reader.world, saved.copy());
            assertTrue(tile instanceof QueenBeeBannerTile);
            reader.world.getChunkFromBlockCoords(POS).addTileEntity(tile);
            assertTrue(reader.world.setBlockToAir(reader.support));
            assertTrue(ItemStack.areItemStacksEqual(banner, reader.onlyDrop()));
        }
    }

    @Test
    public void noPlayerRemovalUsesStockDropRules() throws Exception {
        ItemStack banner = tradeStack();
        Fixture destroy = new Fixture(EnumFacing.EAST);
        destroy.place(banner.copy());
        assertTrue(destroy.world.destroyBlock(POS, true));
        assertTrue(ItemStack.areItemStacksEqual(banner, destroy.onlyDrop()));

        Fixture blast = new Fixture(EnumFacing.UP);
        blast.place(banner.copy());
        new Explosion(blast.world, null, POS.getX(), POS.getY(), POS.getZ(), 1.0F, false, true,
                Collections.singletonList(POS)).doExplosionB(false);
        assertTrue(ItemStack.areItemStacksEqual(banner, blast.onlyDrop()));

        Fixture noDrop = new Fixture(EnumFacing.UP);
        noDrop.place(banner.copy());
        assertTrue(noDrop.world.destroyBlock(POS, false));
        assertNull(noDrop.world.getTileEntity(POS));
        assertTrue(noDrop.world.drops.isEmpty());
    }

    @Test
    public void vanillaAndLegacyNamesUseTheVanillaTile() throws Exception {
        ItemStack unmarked = tradeStack();
        unmarked.removeSubCompound("display");
        ItemStack legacy = unmarked.copy().setStackDisplayName("\u00a7r\u00a76Queen Bee Banner");
        ItemStack foreignKey = unmarked.copy().setTranslatableName("item.othermod.banner");
        for (ItemStack input : new ItemStack[]{unmarked, legacy, foreignKey}) {
            Fixture fixture = new Fixture(EnumFacing.UP);
            fixture.place(input.copy());
            assertEquals(TileEntityBanner.class, fixture.world.getTileEntity(POS).getClass());
            ItemStack expected = input == foreignKey ? unmarked : input;
            assertTrue(ItemStack.areItemStacksEqual(expected, fixture.harvest()));
        }
    }

    @Test
    public void aLatePlacementVetoRestoresTheWorldAndTheLastItem() throws Exception {
        Fixture fixture = new Fixture(EnumFacing.UP);
        IBlockState replaced = Blocks.TALLGRASS.getDefaultState();
        assertTrue(fixture.world.setBlockState(POS, replaced, 2));
        ItemStack banner = tradeStack();
        ItemStack held = banner.copy();
        assertEquals(EnumActionResult.FAIL, fixture.place(held, POS, true));
        assertSame(replaced, fixture.world.getBlockState(POS));
        assertTrue(ItemStack.areItemStacksEqual(banner, held));
        assertNull(fixture.world.getTileEntity(POS));
        fixture.world.updateEntities();
        assertTrue(fixture.world.loadedTileEntityList.isEmpty());
        assertTrue(fixture.world.drops.isEmpty());
    }

    @Test
    public void markedChunkTagsKeepPlainAndCtrlPickNamesAndPatterns() throws Exception {
        for (EnumFacing face : new EnumFacing[]{EnumFacing.UP, EnumFacing.EAST}) {
            Fixture writer = new Fixture(face);
            ItemStack named = tradeStack();
            if (face == EnumFacing.UP) named.setStackDisplayName("My Apiary Banner");
            writer.place(named.copy());
            TestWorld client = new TestWorld(true);
            receiveChunk(client, new SPacketChunkData(writer.world.getChunkFromBlockCoords(POS), 65535));
            assertSame(writer.world.getBlockState(POS), client.getBlockState(POS));
            TileEntity tile = client.getTileEntity(POS);
            assertTrue(tile instanceof QueenBeeBannerTile);
            client.updateEntities();
            assertEquals(Collections.singletonList(tile), client.loadedTileEntityList);
            assertTrue(ItemStack.areItemStacksEqual(named, pick(client)));

            ItemStack ctrl = ctrlPick(client);
            NBTTagCompound blockEntity = ctrl.getSubCompound("BlockEntityTag");
            assertEquals("minecraft:banner", blockEntity.getString("id"));
            assertEquals(named.getSubCompound("BlockEntityTag").getTag("Patterns"), blockEntity.getTag("Patterns"));
            NBTTagCompound display = ctrl.getSubCompound("display");
            assertEquals(LOC_NAME, display.getString("LocName"));
            assertEquals("(+NBT)", display.getTagList("Lore", 8).getStringTagAt(0));
            assertEquals(named.getDisplayName(), ctrl.getDisplayName());
            ItemStack copied = ctrl.copy();
            assertEquals(NBTTagCompound.class, copied.getTagCompound().getClass());
            assertTrue(ItemStack.areItemStacksEqual(ctrl, copied));
        }
    }

    @Test
    public void lateBannerUpdateRequiresPositionAndStateAndAnOrdinaryUpdateClearsTheMarker() throws Exception {
        Fixture writer = new Fixture(EnumFacing.EAST);
        ItemStack named = tradeStack().setStackDisplayName("Previous Queen Banner");
        writer.place(named.copy());
        SPacketUpdateTileEntity marked = writer.world.getTileEntity(POS).getUpdatePacket();
        TestWorld client = new TestWorld(true);
        QueenBeeBannerClientPick.afterUpdate(client, marked);
        assertTrue(client.chunks.isEmpty());
        client.setBlockState(POS, Blocks.STONE.getDefaultState(), 2);
        QueenBeeBannerClientPick.afterUpdate(client, marked);
        assertNull(client.getTileEntity(POS));
        client.setBlockState(POS, writer.world.getBlockState(POS), 2);
        QueenBeeBannerClientPick.afterUpdate(client, new SPacketUpdateTileEntity(POS.east(), 6, marked.getNbtCompound()));
        assertEquals(TileEntityBanner.class, client.getTileEntity(POS).getClass());

        client.getTileEntity(POS).readFromNBT(marked.getNbtCompound());
        QueenBeeBannerClientPick.afterUpdate(client, marked);
        assertTrue(ItemStack.areItemStacksEqual(named, pick(client)));

        ItemStack ordinary = named.copy();
        ordinary.removeSubCompound("display");
        TileEntityBanner vanilla = new TileEntityBanner();
        vanilla.setPos(POS);
        vanilla.setItemValues(ordinary, false);
        SPacketUpdateTileEntity unmarked = vanilla.getUpdatePacket();
        // A coalesced same-state replacement can send only different tile data to the same client tile.
        client.getTileEntity(POS).readFromNBT(unmarked.getNbtCompound());
        QueenBeeBannerClientPick.afterUpdate(client, unmarked);
        assertTrue(ItemStack.areItemStacksEqual(ordinary, pick(client)));
        assertEquals(1, ctrlPick(client).getSubCompound("display").getSize()); // Only vanilla lore.

        TileEntity foreign = new TileEntityBanner() {};
        client.setTileEntity(POS, foreign);
        QueenBeeBannerClientPick.afterUpdate(client, marked);
        assertSame(foreign, client.getTileEntity(POS));
    }

    @Test
    public void legacyAndOrdinaryChunkTagsAreNotPromotedEvenWithIdenticalPatterns() throws Exception {
        ItemStack ordinary = tradeStack();
        ordinary.removeSubCompound("display");
        ItemStack oldName = ordinary.copy().setStackDisplayName("\u00a7r\u00a76Queen Bee Banner");
        for (ItemStack original : new ItemStack[]{ordinary, oldName}) {
            Fixture writer = new Fixture(EnumFacing.EAST);
            writer.place(original.copy());
            TestWorld client = new TestWorld(true);
            receiveChunk(client, new SPacketChunkData(writer.world.getChunkFromBlockCoords(POS), 65535));
            assertEquals(TileEntityBanner.class, client.getTileEntity(POS).getClass());
            assertTrue(ItemStack.areItemStacksEqual(original, pick(client)));
            assertEquals(1, ctrlPick(client).getSubCompound("display").getSize());
        }
    }

    private static void receiveChunk(TestWorld client, SPacketChunkData packet) {
        // The stock client applies section data, then reads into the ordinary banner tile.
        PacketBuffer data = packet.getReadBuffer();
        try {
            client.getChunkFromChunkCoords(packet.getChunkX(), packet.getChunkZ())
                    .read(data, packet.getExtractedSize(), packet.isFullChunk());
        } finally {
            data.release();
        }
        for (NBTTagCompound tag : packet.getTileEntityTags()) {
            BlockPos pos = new BlockPos(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z"));
            client.getTileEntity(pos).handleUpdateTag(tag);
        }
        QueenBeeBannerClientPick.afterChunk(client, packet);
    }

    private static ItemStack pick(World world) {
        IBlockState state = world.getBlockState(POS);
        return state.getBlock().getPickBlock(state, null, world, POS, null);
    }

    private static ItemStack ctrlPick(World world) {
        // Minecraft.storeTEInStack's two writes, without instantiating the LWJGL client.
        ItemStack picked = pick(world);
        picked.setTagInfo("BlockEntityTag", world.getTileEntity(POS).writeToNBT(new NBTTagCompound()));
        NBTTagList lore = new NBTTagList();
        lore.appendTag(new NBTTagString("(+NBT)"));
        NBTTagCompound display = new NBTTagCompound();
        display.setTag("Lore", lore);
        picked.setTagInfo("display", display);
        return picked;
    }

    private static ItemStack tradeStack() {
        BeekeeperTradeTable table = BeekeeperTradeTable.load();
        BeekeeperTradeTable.Trade trade = table.level(5).trades.stream()
                .filter(candidate -> candidate.id.equals("resourcefulbees:beekeeper/5/queen_bee_banner"))
                .findFirst().get();
        LegacyTradeOffers offers = LegacyTradeOffers.bind(table,
                id -> id.equals(LegacyTradeOffers.CURRENCY) ? Items.APPLE : Item.REGISTRY.getObject(id),
                id -> false, (id, reason) -> {});
        ItemStack banner = offers.offer(trade, new Random(0), false).getItemToSell();
        assertEquals(LOC_NAME, banner.getSubCompound("display").getString("LocName"));
        return banner;
    }

    private static final class Fixture {
        final TestWorld world = new TestWorld();
        final EntityPlayer player = new EntityPlayer(world, new GameProfile(new UUID(0, 1), "BannerTest")) {
            @Override public boolean isCreative() { return false; }
            @Override public boolean isSpectator() { return false; }
        };
        final BlockPos support;
        final EnumFacing face;
        final EnumHand hand;

        Fixture(EnumFacing face) {
            this.face = face;
            hand = face == EnumFacing.UP ? EnumHand.MAIN_HAND : EnumHand.OFF_HAND;
            support = POS.offset(face.getOpposite());
            world.setBlockState(support, Blocks.STONE.getDefaultState(), 2);
        }

        void place(ItemStack stack) throws Exception {
            assertEquals(EnumActionResult.SUCCESS, place(stack, support, false));
            assertTrue(stack.isEmpty());
        }

        EnumActionResult place(ItemStack stack, BlockPos clicked, boolean veto) throws Exception {
            player.setHeldItem(hand, stack);
            // Plain JUnit lacks Forge's event class transformer. Observe the real placement event.
            Field bus = EventBus.class.getDeclaredField("busID");
            bus.setAccessible(true);
            int id = bus.getInt(MinecraftForge.EVENT_BUS);
            Field canceled = Event.class.getDeclaredField("isCanceled");
            canceled.setAccessible(true);
            ListenerList list = new Event().getListenerList();
            IEventListener listener = event -> {
                if (!(event instanceof BlockEvent.PlaceEvent)) return;
                BlockEvent.PlaceEvent place = (BlockEvent.PlaceEvent) event;
                if (place.getPlayer() != player) return;
                assertEquals(POS, place.getPos());
                assertSame(hand, place.getHand());
                assertSame(stack, player.getHeldItem(hand));
                assertEquals(1, stack.getCount());
                QueenBeeBannerTile.onPlace(place);
                if (veto) {
                    assertTrue(world.getTileEntity(POS) instanceof QueenBeeBannerTile);
                    try {
                        canceled.setBoolean(event, true);
                    } catch (IllegalAccessException e) {
                        throw new AssertionError(e);
                    }
                }
            };
            list.register(id, EventPriority.LOWEST, listener);
            try {
                return stack.onItemUse(player, world, clicked, hand, face, 0.5F, 0.5F, 0.5F);
            } finally {
                list.unregister(id, listener);
            }
        }

        ItemStack harvest() {
            IBlockState state = world.getBlockState(POS);
            TileEntity tile = world.getTileEntity(POS);
            // PlayerInteractionManager captures the tile before calling the block's removal and harvest methods.
            assertTrue(state.getBlock().removedByPlayer(state, world, POS, player, true));
            state.getBlock().harvestBlock(world, player, POS, state, tile, ItemStack.EMPTY);
            return onlyDrop();
        }

        ItemStack onlyDrop() {
            assertSame(Blocks.AIR, world.getBlockState(POS).getBlock());
            assertNull(world.getTileEntity(POS));
            assertEquals(1, world.drops.size());
            return world.drops.get(0).getItem();
        }
    }

    private static final class TestWorld extends World {
        final List<EntityItem> drops = new ArrayList<>();
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();

        TestWorld() { this(false); }

        TestWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "banner-test"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(new ChunkPos(x, z), pos -> {
                Chunk chunk = new Chunk(this, pos.x, pos.z);
                chunk.onLoad();
                return chunk;
            });
        }

        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public boolean checkLight(BlockPos pos) { return true; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return chunks.containsKey(new ChunkPos(x, z)); }
        @Override public boolean spawnEntity(Entity entity) { return drops.add((EntityItem) entity); }
    }
}
