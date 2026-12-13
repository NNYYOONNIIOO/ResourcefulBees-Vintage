package com.teamresourceful.resourcefulbees.shelf;

import com.mojang.authlib.GameProfile;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.FACING;
import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.POWERED;
import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.SIDE_CHAIN_PART;
import static com.teamresourceful.resourcefulbees.shelf.ShelfChain.Part.*;
import static org.junit.Assert.*;

@RunWith(Parameterized.class)
public class WaxedShelfPowerOrderR88Test {
    // The row crosses a chunk edge on either axis, with a negative Z origin.
    private static final BlockPos CENTER_POS = new BlockPos(15, 64, -16);
    private static BlockWaxedShelf shelf;
    private final EnumFacing front;
    private final EnumFacing viewerRight;

    @Parameterized.Parameters(name = "front={0}, viewer right={1}")
    public static Object[][] facings() {
        return new Object[][] {
                {EnumFacing.NORTH, EnumFacing.WEST}, {EnumFacing.EAST, EnumFacing.NORTH},
                {EnumFacing.SOUTH, EnumFacing.EAST}, {EnumFacing.WEST, EnumFacing.SOUTH}
        };
    }

    public WaxedShelfPowerOrderR88Test(EnumFacing front, EnumFacing viewerRight) {
        this.front = front;
        this.viewerRight = viewerRight;
    }

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        shelf = new BlockWaxedShelf();
    }

    @Test public void poweredPlacementKeepsItsEarlierLeftChainWhenTheGapPowers() {
        ShelfWorld world = new ShelfWorld();
        BlockPos farLeft = CENTER_POS.offset(viewerRight, -2);
        BlockPos newLeft = CENTER_POS.offset(viewerRight, -1);
        BlockPos right = CENTER_POS.offset(viewerRight);
        BlockPos farRight = CENTER_POS.offset(viewerRight, 2);
        TileWaxedShelf leftTile = world.place(farLeft, front);
        TileWaxedShelf centerTile = world.place(CENTER_POS, front);
        TileWaxedShelf rightTile = world.place(right, front);
        TileWaxedShelf farRightTile = world.place(farRight, front);
        world.runPlacementTicks();

        ItemStack[] leftStock = stock(world, leftTile, Items.GOLD_INGOT);
        ItemStack[] centerStock = stock(world, centerTile, Items.IRON_INGOT);
        ItemStack[] rightStock = stock(world, rightTile, Items.DIAMOND);
        world.addSignal(farLeft);
        world.addSignal(right);
        world.addSignal(farRight);
        assertEquals(Arrays.asList(UNCONNECTED, UNCONNECTED, LEFT, RIGHT), world.roles(farLeft, CENTER_POS, right, farRight));
        assertFalse(world.getBlockState(CENTER_POS).getValue(POWERED));

        BlockPos[] row = {farLeft, newLeft, CENTER_POS, right, farRight};
        world.addSignal(newLeft);
        TileWaxedShelf newTile = world.place(newLeft, front);
        assertTrue("placement samples the existing signal", world.getBlockState(newLeft).getValue(POWERED));
        assertFalse(world.getBlockState(CENTER_POS).getValue(POWERED));
        List<ShelfChain.Part> afterPlacement = world.roles(row);
        world.addSignal(CENTER_POS); // Independent signal, before the new shelf's scheduled block tick.
        assertTrue(world.getBlockState(CENTER_POS).getValue(POWERED));

        List<ShelfChain.Part> afterSignal = world.roles(row);
        world.runPlacementTicks();
        // 26.3 onPlace forms the left pair first. The next signal chooses that pair over the right pair.
        List<ShelfChain.Part> expected = Arrays.asList(LEFT, CENTER, RIGHT, LEFT, RIGHT);
        assertEquals("chain after placement, after signal, and after the scheduled tick",
                Arrays.asList(Arrays.asList(LEFT, RIGHT, UNCONNECTED, LEFT, RIGHT), expected, expected),
                Arrays.asList(afterPlacement, afterSignal, world.roles(row)));

        ItemStack[] hotbar = new ItemStack[9];
        for (int i = 0; i < hotbar.length; i++) {
            hotbar[i] = new ItemStack(Items.REDSTONE, i + 1);
            world.player.inventory.setInventorySlotContents(i, hotbar[i]);
        }
        assertTrue(clickFront(world, CENTER_POS, 0.5));
        for (int slot = 0; slot < 3; slot++) {
            assertSame(leftStock[slot], world.player.inventory.getStackInSlot(slot));
            assertTrue(world.player.inventory.getStackInSlot(3 + slot).isEmpty());
            assertSame(centerStock[slot], world.player.inventory.getStackInSlot(6 + slot));
            assertSame(hotbar[slot], leftTile.stackAt(slot));
            assertSame(hotbar[3 + slot], newTile.stackAt(slot));
            assertSame(hotbar[6 + slot], centerTile.stackAt(slot));
            assertSame(rightStock[slot], rightTile.stackAt(slot));
            assertTrue(farRightTile.stackAt(slot).isEmpty());
        }
    }

    private ItemStack[] stock(ShelfWorld world, TileWaxedShelf tile, Item item) {
        ItemStack[] stacks = new ItemStack[3];
        for (int slot = 0; slot < stacks.length; slot++) {
            stacks[slot] = new ItemStack(item, slot + 1);
            world.player.setHeldItem(EnumHand.MAIN_HAND, stacks[slot]);
            assertTrue(clickFront(world, tile.getPos(), (slot + 0.5) / stacks.length));
            assertSame("viewer-relative slot " + slot, stacks[slot], tile.stackAt(slot));
            assertTrue(world.player.getHeldItemMainhand().isEmpty());
        }
        return stacks;
    }

    private boolean clickFront(ShelfWorld world, BlockPos pos, double column) {
        Vec3d target = new Vec3d(pos).addVector(0.5 + viewerRight.getFrontOffsetX() * (column - 0.5), 0.5,
                0.5 + viewerRight.getFrontOffsetZ() * (column - 0.5));
        Vec3d start = target.addVector(front.getFrontOffsetX() * 2, 0, front.getFrontOffsetZ() * 2);
        Vec3d end = target.addVector(-front.getFrontOffsetX(), 0, -front.getFrontOffsetZ());
        IBlockState state = world.getBlockState(pos);
        RayTraceResult hit = shelf.collisionRayTrace(state, world, pos, start, end);
        assertNotNull(hit);
        assertEquals(pos, hit.getBlockPos());
        assertSame(front, hit.sideHit);
        // At y=8/16 the 26.3 ray hits the backing, recessed 5/16 from the block center.
        Vec3d backing = target.addVector(-front.getFrontOffsetX() * 5 / 16.0, 0, -front.getFrontOffsetZ() * 5 / 16.0);
        assertEquals(0.0, hit.hitVec.squareDistanceTo(backing), 1.0E-12);
        Vec3d local = hit.hitVec.subtract(pos.getX(), pos.getY(), pos.getZ());
        return shelf.onBlockActivated(world, pos, state, world.player, EnumHand.MAIN_HAND, hit.sideHit,
                (float) local.x, (float) local.y, (float) local.z);
    }

    /** In-memory storage and manual ticks; use Forge's real signal queries and neighbor dispatch. */
    private static final class ShelfWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final Map<BlockPos, TileWaxedShelf> tiles = new HashMap<>();
        private final List<BlockPos> placementTicks = new ArrayList<>();
        private final EntityPlayer player;

        private ShelfWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "Shelf test"),
                    new WorldProviderSurface(), new Profiler(), false);
            player = new EntityPlayer(this, new GameProfile(new UUID(0L, 1L), "ShelfTest")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
            };
        }

        private TileWaxedShelf place(BlockPos pos, EnumFacing front) {
            player.rotationYaw = front.getOpposite().getHorizontalAngle();
            IBlockState placed = shelf.getStateForPlacement(this, pos, EnumFacing.UP, 0.5F, 1F, 0.5F, 0, player);
            IBlockState replaced = getBlockState(pos);
            // Forge adds container blocks during capture, then notifies neighbors on successful item placement.
            captureBlockSnapshots = true;
            try {
                assertTrue(setBlockState(pos, placed, 11));
            } finally {
                captureBlockSnapshots = false;
            }
            TileWaxedShelf tile = tiles.get(pos);
            assertNull("chain must not be initialized during snapshot capture", tile.part());
            markAndNotifyBlock(pos, null, replaced, placed, 11);
            assertSame(front, getBlockState(pos).getValue(FACING));
            return tile;
        }

        private void addSignal(BlockPos pos) {
            assertTrue(setBlockState(pos.down(), Blocks.REDSTONE_BLOCK.getDefaultState(), 3));
        }

        private List<ShelfChain.Part> roles(BlockPos... positions) {
            List<ShelfChain.Part> result = new ArrayList<>(positions.length);
            for (BlockPos pos : positions) {
                result.add(shelf.getActualState(getBlockState(pos), this, pos).getValue(SIDE_CHAIN_PART));
            }
            return result;
        }

        private void runPlacementTicks() {
            for (BlockPos pos : placementTicks) shelf.updateTick(this, pos, getBlockState(pos), rand);
            placementTicks.clear();
        }

        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            IBlockState old = getBlockState(pos);
            if (old == state) return false;
            states.put(pos, state);
            if (state.getBlock() == shelf && old.getBlock() != shelf) {
                shelf.onBlockAdded(this, pos, state);
                TileWaxedShelf tile = (TileWaxedShelf) shelf.createTileEntity(this, state);
                tile.setWorld(this);
                tile.setPos(pos);
                tiles.put(pos, tile);
            }
            if (!captureBlockSnapshots) markAndNotifyBlock(pos, null, old, state, flags);
            return true;
        }

        @Override public void scheduleUpdate(BlockPos pos, Block block, int delay) {
            assertSame(shelf, block);
            assertEquals(1, delay);
            placementTicks.add(pos);
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public BlockPos getSpawnPoint() { return CENTER_POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
