package com.teamresourceful.resourcefulbees.creative;

import net.minecraft.block.Block;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class TileAcceleratorParityTest {
    private static final BlockPos CENTER = new BlockPos(8, 64, 8);
    private static final List<EnumFacing> ORDER = Arrays.asList(EnumFacing.DOWN, EnumFacing.UP,
            EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST);

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
    }

    @Test public void flowingWaterWaitsForItsScheduledTick() throws ReflectiveOperationException {
        FixtureWorld world = FixtureWorld.create();
        BlockPos water = CENTER.east();
        IBlockState flowing = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 8);
        world.blocks.put(water, flowing);
        world.blocks.put(water.up(), Blocks.WATER.getDefaultState());

        world.accelerator().update();
        assertSame("extra tick propagated water before its scheduled update", Blocks.AIR, world.getBlockState(water.down()).getBlock());
        assertSame(flowing, world.getBlockState(water));
        assertEquals("water is not eligible for the 1/40 draw", 0, world.random.acceleratorRolls);

        // Positive control: the same vanilla fixture really does flow if its regular block update runs.
        Blocks.FLOWING_WATER.updateTick(world, water, flowing, world.rand);
        assertSame(Blocks.FLOWING_WATER, world.getBlockState(water.down()).getBlock());
    }

    @Test public void flowingLavaCanIgniteButDoesNotAdvanceItsFlow() throws ReflectiveOperationException {
        FixtureWorld world = FixtureWorld.create();
        BlockPos lava = CENTER.east();
        BlockPos fuel = lava.north().west(); // The fixture rolls zero, so both X/Z offsets are -1.
        IBlockState flowing = Blocks.FLOWING_LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, 8);
        world.blocks.put(lava, flowing);
        world.blocks.put(lava.up(), Blocks.LAVA.getDefaultState());
        world.blocks.put(fuel, Blocks.PLANKS.getDefaultState());

        world.accelerator().update();
        assertSame("extra tick propagated lava before its scheduled update", Blocks.AIR, world.getBlockState(lava.down()).getBlock());
        assertSame(flowing, world.getBlockState(lava));
        assertEquals(1, world.random.acceleratorRolls);
        assertSame("random lava tick still ignites adjacent fuel", Blocks.FIRE, world.getBlockState(fuel.up()).getBlock());
    }

    @Test public void vanillaChestLidsAndEventsAreNotAcceleratedOnTheServer() throws ReflectiveOperationException {
        FixtureWorld world = FixtureWorld.create();
        TileEntityChest chest = new TileEntityChest();
        TileEntityChest trapped = new TileEntityChest(BlockChest.Type.TRAP);
        TileEntityEnderChest ender = new TileEntityEnderChest();
        class ExternalChestTile extends TileEntityChest {
            int calls;
            @Override public void update() { calls++; }
        }
        ExternalChestTile external = new ExternalChestTile();
        chest.lidAngle = trapped.lidAngle = ender.lidAngle = 1.0F;
        world.add(CENTER.north(), Blocks.CHEST, chest);
        world.add(CENTER.south(), Blocks.TRAPPED_CHEST, trapped);
        world.add(CENTER.east(), Blocks.ENDER_CHEST, ender);
        world.add(CENTER.west(), Blocks.CHEST, external);

        world.accelerator().update();
        assertEquals("extra chest event attempts / sounds", Arrays.asList(0, 0),
                Arrays.asList(world.enderChestEvents, world.sounds));
        assertEquals("a modded tile is not covered by the exact vanilla exclusion", 384, external.calls);
        assertEquals(1.0F, chest.lidAngle, 0F);
        assertEquals(1.0F, trapped.lidAngle, 0F);
        assertEquals(1.0F, ender.lidAngle, 0F);

        // The Accelerator does not disable native ticking on stock 1.12.2 chests.
        chest.update();
        trapped.update();
        ender.update();
        assertEquals(0.9F, chest.lidAngle, 0.0001F);
        assertEquals(0.9F, trapped.lidAngle, 0.0001F);
        assertEquals(0.9F, ender.lidAngle, 0.0001F);
    }

    @Test public void aNativeFurnaceStillReceives384ExtraTicks() throws ReflectiveOperationException {
        FixtureWorld world = FixtureWorld.create();
        TileEntityFurnace furnace = new TileEntityFurnace();
        furnace.setField(0, 500);
        world.add(CENTER.up(), Blocks.LIT_FURNACE, furnace);
        world.accelerator().update();
        assertEquals(116, furnace.getField(0));
    }

    @Test public void everyFaceUsesTheSameOrderOnEveryUpdateAndSkipsIneligibleTiles() throws ReflectiveOperationException {
        FixtureWorld world = FixtureWorld.create();
        TileAccelerator accelerator = world.accelerator();
        List<EnumFacing> visited = new ArrayList<>();
        Map<EnumFacing, Counter> counters = new HashMap<>();
        for (EnumFacing face : ORDER) {
            Counter counter = new Counter(face, visited);
            counters.put(face, counter);
            world.add(CENTER.offset(face), Blocks.DISPENSER, counter);
        }
        accelerator.update();
        assertEquals(ORDER, visited);
        for (Counter counter : counters.values()) assertEquals(384, counter.calls);

        visited.clear();
        world.unloaded = CENTER.up();
        counters.get(EnumFacing.NORTH).invalidate();
        counters.get(EnumFacing.DOWN).reject = true;
        world.add(CENTER.south(), Blocks.DISPENSER, new TileAccelerator());
        accelerator.update();
        assertEquals(Arrays.asList(EnumFacing.DOWN, EnumFacing.EAST, EnumFacing.WEST), visited);
        for (EnumFacing face : ORDER) {
            int expected = face == EnumFacing.DOWN ? 385 : face == EnumFacing.EAST || face == EnumFacing.WEST ? 768 : 384;
            assertEquals(face.toString(), expected, counters.get(face).calls);
        }
    }

    private static final class Counter extends TileEntity implements ITickable {
        private final EnumFacing face;
        private final List<EnumFacing> visited;
        private int calls;
        private boolean reject;

        private Counter(EnumFacing face, List<EnumFacing> visited) {
            this.face = face;
            this.visited = visited;
        }

        @Override public void update() {
            if (calls++ % 384 == 0) visited.add(face);
            if (reject) throw new IllegalStateException("unrelated test ticker");
        }
    }

    private static final class HitRandom extends Random {
        private int acceleratorRolls;

        @Override public int nextInt(int bound) {
            if (bound == 40) acceleratorRolls++;
            return 0;
        }
    }

    private static final class FixtureWorld extends WorldServer {
        private Map<BlockPos, IBlockState> blocks;
        private Map<BlockPos, TileEntity> tiles;
        private GameRules rules;
        private HitRandom random;
        private BlockPos unloaded;
        private int enderChestEvents;
        private int sounds;

        private FixtureWorld() { super(null, null, null, 0, null); }

        private static FixtureWorld create() throws ReflectiveOperationException {
            // Invoke the actual Forge block/tile callbacks without constructing a server or a save.
            Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            FixtureWorld world = (FixtureWorld) ((Unsafe) theUnsafe.get(null)).allocateInstance(FixtureWorld.class);
            world.blocks = new HashMap<>();
            world.tiles = new HashMap<>();
            world.rules = new GameRules();
            world.random = new HitRandom();
            setWorldField(world, "rand", world.random);
            setWorldField(world, "provider", new WorldProviderSurface());
            return world;
        }

        private static void setWorldField(World world, String name, Object value) throws ReflectiveOperationException {
            Field field = World.class.getField(name);
            field.setAccessible(true);
            field.set(world, value);
        }

        private TileAccelerator accelerator() {
            TileAccelerator accelerator = new TileAccelerator();
            accelerator.setWorld(this);
            accelerator.setPos(CENTER);
            return accelerator;
        }

        private void add(BlockPos pos, Block block, TileEntity tile) {
            blocks.put(pos, block.getDefaultState());
            tiles.put(pos, tile);
            tile.setWorld(this);
            tile.setPos(pos);
        }

        @Override public boolean isBlockLoaded(BlockPos pos) { return !pos.equals(unloaded); }
        @Override public boolean isAreaLoaded(BlockPos pos, int radius) { return true; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            assertTrue("read from an unloaded neighbor", isBlockLoaded(pos));
            return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            blocks.put(pos, state);
            return true;
        }
        @Override public void notifyNeighborsOfStateChange(BlockPos pos, Block block, boolean observers) {}
        @Override public void scheduleUpdate(BlockPos pos, Block block, int delay) {}
        @Override public GameRules getGameRules() { return rules; }
        @Override public void addBlockEvent(BlockPos pos, Block block, int id, int param) {
            if (block == Blocks.ENDER_CHEST && id == 1) enderChestEvents++;
        }
        @Override public void playSound(EntityPlayer player, double x, double y, double z, SoundEvent sound,
                                        SoundCategory category, float volume, float pitch) { sounds++; }
    }
}
