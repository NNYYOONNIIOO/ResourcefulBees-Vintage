package com.teamresourceful.resourcefulbees.shelf;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.*;
import static com.teamresourceful.resourcefulbees.shelf.ShelfChain.Part.*;
import static org.junit.Assert.*;

public class WaxedShelfTest {
    private static final BlockPos POS = new BlockPos(15, 64, 8);
    private static BlockWaxedShelf shelf;

    @BeforeClass
    public static void register() {
        Bootstrap.register();
        ShelfContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        ShelfContent.items(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        shelf = ShelfContent.SHELF;
    }

    @Test
    public void realBlockAndItemUseThePinnedIdAndWoodProperties() {
        ShelfWorld world = new ShelfWorld(false);
        IBlockState state = shelf.getDefaultState();
        Item item = Item.getItemFromBlock(shelf);
        assertEquals("resourcefulbees:waxed_shelf", ShelfContent.ID.toString());
        assertSame(shelf, ForgeRegistries.BLOCKS.getValue(ShelfContent.ID));
        assertSame(shelf, ((ItemBlock) ForgeRegistries.ITEMS.getValue(ShelfContent.ID)).getBlock());
        assertSame(item, shelf.getItemDropped(state, world.rand, 0));
        assertEquals(0, shelf.damageDropped(state.withProperty(POWERED, true)));
        assertNull(item.getCreativeTab());
        assertEquals(2F, state.getBlockHardness(world, POS), 0F);
        assertEquals(3F, shelf.getExplosionResistance(world, POS, null, null), 0F);
        assertSame(MapColor.WOOD, state.getMapColor(world, POS));
        assertSame(SoundType.WOOD, shelf.getSoundType(state, world, POS, null));
        assertSame(TileWaxedShelf.class, shelf.createTileEntity(world, state).getClass());
    }

    @Test
    public void metadataPreservesEveryFacingPowerAndFfdWaterCombination() {
        assertSame(EnumFacing.NORTH, shelf.getDefaultState().getValue(FACING));
        for (int meta = 0; meta < 16; meta++) {
            IBlockState state = shelf.getStateFromMeta(meta);
            assertEquals(meta, shelf.getMetaFromState(state));
            assertSame(EnumFacing.getHorizontal(meta & 3), state.getValue(FACING));
            assertEquals((meta & 4) != 0, state.getValue(POWERED));
            assertEquals((meta & 8) != 0, WaterloggedBlockApi.isWaterlogged(state));
            assertEquals(meta ^ 8, shelf.getMetaFromState(WaterloggedBlockApi.withWaterlogged(state, (meta & 8) == 0)));
            assertEquals(meta, shelf.getMetaFromState(state.withProperty(SIDE_CHAIN_PART, CENTER)));
            assertSame(UNCONNECTED, state.getValue(SIDE_CHAIN_PART));
            assertFalse(new TileWaxedShelf().shouldRefresh(null, POS, state, shelf.getStateFromMeta(meta ^ 12)));
        }
        assertTrue(WaterloggedBlockApi.renderedBlocks().contains(shelf));
    }

    @Test
    public void placesTowardPlayerAndHitsTheThreePhysicalBoxesInEveryFacing() {
        ShelfWorld world = new ShelfWorld(false);
        world.powered.add(POS);
        for (EnumFacing front : EnumFacing.Plane.HORIZONTAL) {
            world.player.rotationYaw = front.getOpposite().getHorizontalAngle();
            IBlockState state = shelf.getStateForPlacement(world, POS, EnumFacing.UP, .5F, 1, .5F, 0, world.player);
            assertSame(front, state.getValue(FACING));
            assertTrue(state.getValue(POWERED));
            assertSame(front.rotateY(), state.withRotation(Rotation.CLOCKWISE_90).getValue(FACING));
            assertSame(Mirror.FRONT_BACK.mirror(front), state.withMirror(Mirror.FRONT_BACK).getValue(FACING));
            assertFalse(state.isFullCube());
            assertFalse(state.isOpaqueCube());
            List<AxisAlignedBB> collision = new ArrayList<>();
            shelf.addCollisionBoxToList(state, world, POS, new AxisAlignedBB(POS), collision, null, false);
            assertEquals(3, collision.size());
            Vec3d center = new Vec3d(POS).addVector(.5, .5, .5);
            Vec3d start = center.addVector(front.getFrontOffsetX(), 0, front.getFrontOffsetZ());
            Vec3d end = center.subtract(front.getFrontOffsetX(), 0, front.getFrontOffsetZ());
            RayTraceResult hit = shelf.collisionRayTrace(state, world, POS, start, end);
            assertNotNull(hit);
            assertSame(front, hit.sideHit);
            assertEquals(5 / 16D, center.distanceTo(hit.hitVec), 0D);
        }
    }

    @Test
    public void singleSlotSwapsWholeTaggedStacksFromTheFrontAndMainHandOnly() {
        ShelfWorld world = new ShelfWorld(false);
        TileWaxedShelf tile = world.place(POS, EnumFacing.NORTH);
        int updatesBefore = world.contentUpdates;
        ItemStack hand = tagged(Items.IRON_INGOT, 42);
        world.player.setHeldItem(EnumHand.MAIN_HAND, hand);
        assertFalse(world.click(POS, EnumHand.OFF_HAND, EnumFacing.NORTH, .9F, .5F));
        assertFalse(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.SOUTH, .9F, .5F));
        assertTrue(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.NORTH, .9F, .5F));
        assertTrue(world.player.getHeldItemMainhand().isEmpty());
        assertSame(hand, tile.stackAt(0));
        assertTrue(tile.stackAt(1).isEmpty());
        assertEquals(1, shelf.getComparatorInputOverride(world.getBlockState(POS), world, POS));
        assertEquals(1, world.comparatorUpdates);
        assertEquals(updatesBefore + 1, world.contentUpdates);

        world.player.capabilities.isCreativeMode = true;
        ItemStack creative = tagged(Items.GOLD_INGOT, 18);
        world.player.setHeldItem(EnumHand.MAIN_HAND, creative);
        assertTrue(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.NORTH, .1F, .5F));
        assertSame(creative, tile.stackAt(2));
        assertStack(creative, world.player.getHeldItemMainhand());
        assertNotSame(creative, world.player.getHeldItemMainhand());
        assertEquals(5, shelf.getComparatorInputOverride(world.getBlockState(POS), world, POS));

        assertTrue(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.NORTH, .9F, .5F));
        assertStack(creative, tile.stackAt(0));
        assertSame(hand, world.player.getHeldItemMainhand());
        world.player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        assertFalse(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.NORTH, .5F, .5F));
        assertTrue(world.click(POS, EnumHand.MAIN_HAND, EnumFacing.NORTH, .9F, .5F));
        assertTrue(tile.stackAt(0).isEmpty());
        assertStack(creative, world.player.getHeldItemMainhand());
        assertEquals(4, shelf.getComparatorInputOverride(world.getBlockState(POS), world, POS));
    }

    @Test
    public void slotCoordinatesFollowTheViewerNotTheWorldAxis() {
        float[] positions = {.1F, .5F, .9F};
        for (int slot = 0; slot < positions.length; slot++) {
            float c = positions[slot];
            assertEquals(slot, hitSlot(EnumFacing.NORTH, EnumFacing.NORTH, 1 - c, .8F));
            assertEquals(slot, hitSlot(EnumFacing.SOUTH, EnumFacing.SOUTH, c, .8F));
            assertEquals(slot, hitSlot(EnumFacing.WEST, EnumFacing.WEST, .8F, c));
            assertEquals(slot, hitSlot(EnumFacing.EAST, EnumFacing.EAST, .8F, 1 - c));
        }
        assertEquals(-1, hitSlot(EnumFacing.SOUTH, EnumFacing.UP, .5F, .5F));
    }

    @Test
    public void powersChainsInFacingOrderWithTheThreeShelfCapAndLeftPriority() {
        ShelfWorld world = new ShelfWorld(false);
        for (int i = 0; i < 5; i++) world.place(POS.west(i), EnumFacing.NORTH);
        world.place(POS.east(), EnumFacing.WEST);
        for (int i : new int[] {0, 1, 3, 4, 2, -1}) world.power(POS.west(i), true);
        assertRoles(world, LEFT, CENTER, RIGHT, LEFT, RIGHT);
        assertSame(UNCONNECTED, world.role(POS.east()));
        world.power(POS.west(), false);
        assertRoles(world, UNCONNECTED, UNCONNECTED, UNCONNECTED, LEFT, RIGHT);
        world.power(POS.west(2), false);
        world.power(POS.west(2), true);
        assertRoles(world, UNCONNECTED, UNCONNECTED, LEFT, CENTER, RIGHT);
        world.remove(POS.west(3));
        assertSame(UNCONNECTED, world.role(POS.west(2)));
        assertSame(UNCONNECTED, world.role(POS.west(4)));
    }

    @Test
    public void oneTwoAndThreePoweredShelvesExchangeOnlyTheRightmostHotbarSlots() {
        for (int length = 1; length <= 3; length++) {
            ShelfWorld world = new ShelfWorld(false);
            TileWaxedShelf[] tiles = new TileWaxedShelf[length];
            ItemStack[] hotbar = new ItemStack[9];
            ItemStack[] stored = new ItemStack[length * 3];
            int start = 9 - stored.length;
            for (int i = 0; i < 9; i++) {
                hotbar[i] = tagged(Items.DIAMOND, i + 1);
                world.player.inventory.setInventorySlotContents(i, hotbar[i]);
            }
            for (int i = 0; i < length; i++) {
                BlockPos pos = POS.west(i);
                world.powered.add(pos);
                tiles[i] = world.place(pos, EnumFacing.NORTH);
                for (int j = 0; j < 3; j++) {
                    stored[i * 3 + j] = tagged(Items.REDSTONE, 12 + i * 3 + j);
                    tiles[i].swap(j, stored[i * 3 + j]);
                }
            }
            assertTrue(world.click(POS.west(length - 1), EnumHand.MAIN_HAND, EnumFacing.NORTH, .5F, .5F));
            for (int i = 0; i < start; i++) assertSame(hotbar[i], world.player.inventory.getStackInSlot(i));
            for (int i = 0; i < stored.length; i++) {
                assertSame(stored[i], world.player.inventory.getStackInSlot(start + i));
                assertSame(hotbar[start + i], tiles[i / 3].stackAt(i % 3));
            }
            assertEquals(length, world.comparatorUpdates);
        }
    }

    @Test
    public void storageAndConnectedAppearanceRoundTripThroughDiskAndTilePacket() {
        ShelfWorld server = new ShelfWorld(false);
        TileWaxedShelf tile = server.place(POS, EnumFacing.SOUTH);
        server.place(POS.east(), EnumFacing.SOUTH);
        server.power(POS, true);
        server.power(POS.east(), true);
        ItemStack first = tagged(Items.APPLE, 32);
        ItemStack last = tagged(Items.DIAMOND_SWORD, 1);
        last.setItemDamage(19);
        tile.swap(0, first);
        tile.swap(2, last);
        NBTTagCompound data = tile.writeToNBT(new NBTTagCompound());
        assertEquals(ShelfContent.ID.toString(), data.getString("id"));
        data.setBoolean("align_items_to_bottom", true);
        TileWaxedShelf reloaded = (TileWaxedShelf) TileEntity.create(server, data);
        assertNotNull(reloaded);
        assertSame(LEFT, reloaded.part());
        assertTrue(reloaded.alignToBottom());
        assertStack(first, reloaded.stackAt(0));
        assertTrue(reloaded.stackAt(1).isEmpty());
        assertStack(last, reloaded.stackAt(2));

        ShelfWorld client = new ShelfWorld(true);
        TileWaxedShelf receiver = client.place(POS, EnumFacing.SOUTH);
        client.states.put(POS, server.getBlockState(POS));
        receiver.onDataPacket(null, reloaded.getUpdatePacket());
        assertStack(first, receiver.stackAt(0));
        assertStack(last, receiver.stackAt(2));
        assertEquals(1, client.renderUpdates);
        assertSame(LEFT, shelf.getActualState(client.getBlockState(POS), client, POS).getValue(SIDE_CHAIN_PART));
        assertTrue(client.click(POS, EnumHand.MAIN_HAND, EnumFacing.SOUTH, .5F, .5F));
        assertStack(first, receiver.stackAt(0));
        assertTrue(client.player.getHeldItemMainhand().isEmpty());
    }

    @Test
    public void breakingDropsEveryRealStackOnceAndClearsTheTile() {
        ShelfWorld world = new ShelfWorld(false);
        TileWaxedShelf tile = world.place(POS, EnumFacing.NORTH);
        ItemStack first = tagged(Items.APPLE, 61);
        ItemStack last = tagged(Items.DIAMOND, 7);
        tile.swap(0, first.copy());
        tile.swap(2, last.copy());
        IBlockState state = world.getBlockState(POS);
        world.remove(POS);
        assertNull(world.getTileEntity(POS));
        shelf.breakBlock(world, POS, state);
        Map<Item, Integer> totals = new HashMap<>();
        for (ItemStack drop : world.drops) {
            assertTrue(ItemStack.areItemStackTagsEqual(drop.getItem() == first.getItem() ? first : last, drop));
            totals.merge(drop.getItem(), drop.getCount(), Integer::sum);
        }
        assertEquals(2, totals.size());
        assertEquals(61, (int) totals.get(first.getItem()));
        assertEquals(7, (int) totals.get(last.getItem()));
        assertEquals(0, shelf.getComparatorInputOverride(state, world, POS));
    }

    private static void assertRoles(ShelfWorld world, ShelfChain.Part... expected) {
        for (int i = 0; i < expected.length; i++) assertSame("shelf " + i, expected[i], world.role(POS.west(i)));
    }

    private static ItemStack tagged(Item item, int count) {
        ItemStack stack = new ItemStack(item, count);
        stack.setStackDisplayName("Stack " + count);
        return stack;
    }

    private static void assertStack(ItemStack expected, ItemStack actual) {
        assertTrue(expected + " != " + actual, ItemStack.areItemStacksEqual(expected, actual));
    }

    private static final class ShelfWorld extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final Map<BlockPos, TileWaxedShelf> tiles = new HashMap<>();
        final Set<BlockPos> powered = new HashSet<>();
        final List<ItemStack> drops = new ArrayList<>();
        final EntityPlayer player;
        int comparatorUpdates;
        int contentUpdates;
        int renderUpdates;
        int scheduled;

        ShelfWorld(boolean remote) {
            super(null, null, new WorldProviderSurface(), new Profiler(), remote);
            player = new EntityPlayer(this, new GameProfile(UUID.randomUUID(), "ShelfTest")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return capabilities.isCreativeMode; }
            };
        }

        TileWaxedShelf place(BlockPos pos, EnumFacing front) {
            IBlockState state = shelf.getDefaultState().withProperty(FACING, front).withProperty(POWERED, powered.contains(pos));
            setBlockState(pos, state, 3);
            shelf.onBlockAdded(this, pos, state);
            TileWaxedShelf tile = (TileWaxedShelf) shelf.createTileEntity(this, state);
            tile.setPos(pos);
            tile.setWorld(this);
            tiles.put(pos, tile);
            if (!isRemote) {
                assertEquals(1, scheduled);
                shelf.updateTick(this, pos, state, rand);
            }
            return tile;
        }

        void power(BlockPos pos, boolean on) {
            if (on) powered.add(pos); else powered.remove(pos);
            shelf.neighborChanged(getBlockState(pos), this, pos, Blocks.REDSTONE_BLOCK, pos.down());
        }

        void remove(BlockPos pos) {
            IBlockState state = states.remove(pos);
            shelf.breakBlock(this, pos, state);
        }

        ShelfChain.Part role(BlockPos pos) {
            return shelf.getActualState(getBlockState(pos), this, pos).getValue(SIDE_CHAIN_PART);
        }

        boolean click(BlockPos pos, EnumHand hand, EnumFacing face, float x, float z) {
            return shelf.onBlockActivated(this, pos, getBlockState(pos), player, hand, face, x, .5F, z);
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public void removeTileEntity(BlockPos pos) { tiles.remove(pos); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) { states.put(pos, state); return true; }
        @Override public void scheduleUpdate(BlockPos pos, Block block, int delay) { scheduled = delay; }
        @Override public boolean isBlockPowered(BlockPos pos) { return powered.contains(pos); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { comparatorUpdates++; }
        @Override public void notifyBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState, int flags) { contentUpdates++; }
        @Override public void markBlockRangeForRenderUpdate(BlockPos from, BlockPos to) { renderUpdates++; }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) { }
        @Override public boolean spawnEntity(Entity entity) { drops.add(((EntityItem) entity).getItem().copy()); return true; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
