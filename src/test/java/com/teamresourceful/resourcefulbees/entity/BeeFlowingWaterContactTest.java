package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.fluid.FFDStoredFluidStates;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Mapped Forge refresh and current with native block states, not a world tick fixture. */
public class BeeFlowingWaterContactTest {
    private static final BlockPos FLOW = new BlockPos(8, 64, 8);
    private static final double SURFACE = FLOW.getY() + (double) (2F / 9F);
    private static final double ABOVE = SURFACE + 0.01D;
    private static final double BELOW = SURFACE - 0.01D;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void aboveExposedFlowIsDry() {
        EntityBee bee = place(coalBee(stream(EnumFacing.EAST)), FLOW, ABOVE);
        bee.fallDistance = 3F;
        boolean wet = bee.handleWaterMovement();
        assertFalse("above the exposed flow (motionX=" + bee.motionX + ")", wet);
        assertFalse(bee.isInWater());
        assertEquals(3F, bee.fallDistance, 0F);
        assertMotion(bee, 0D, 0D);
    }

    @Test public void leavingAnEastwardStreamDoesNotGetASecondKick() {
        EntityBee bee = place(coalBee(stream(EnumFacing.EAST)), FLOW, BELOW);
        assertTrue(bee.handleWaterMovement());
        assertTrue(bee.isInWater());
        assertMotion(bee, 0.014D, 0D);

        place(bee, FLOW, ABOVE);
        boolean wet = bee.handleWaterMovement();
        assertMotion(bee, 0.014D, 0D);
        assertFalse(wet);
        assertFalse(bee.isInWater());
    }

    @Test public void belowSurfaceStillGetsOneNorthwardKick() {
        EntityBee bee = place(coalBee(stream(EnumFacing.NORTH)), FLOW, BELOW);
        assertTrue(bee.handleWaterMovement());
        assertTrue(bee.isInWater());
        assertMotion(bee, 0D, -0.014D);
    }

    @Test public void staticFlowUsesTheInsetFeetAndKeepsEqualityWet() {
        FlowWorld world = new FlowWorld(FLOW, EnumFacing.EAST, 1, false);
        world.center = Blocks.WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 1);
        double surface = FLOW.getY() + (double) (7F / 9F);
        double feet = surface - 0.001D;
        assertEquals(surface, feet + 0.001D, 0D);
        EntityBee bee = place(coalBee(world), FLOW, feet);
        assertTrue(bee.handleWaterMovement());
        place(bee, FLOW, Math.nextUp(feet));
        assertFalse(bee.handleWaterMovement());
        assertFalse(bee.isInWater());
    }

    @Test public void nativeFfdAndClientStillGetTheLegacyKickAboveFlow() {
        EntityBee nativeBee = place(new EntityBee(stream(EnumFacing.EAST)), FLOW, ABOVE);
        assertTrue(nativeBee.handleWaterMovement());
        assertTrue(nativeBee.isInWater());
        assertMotion(nativeBee, 0.014D, 0D);

        EntityBee clientBee = place(coalBee(new FlowWorld(FLOW, EnumFacing.EAST, 6, true)), FLOW, ABOVE);
        assertTrue(clientBee.handleWaterMovement());
        assertTrue(clientBee.isInWater());
        assertMotion(clientBee, 0.014D, 0D);
    }

    @Test public void stackedFallingAndNonAirCappedFlowsStillMatchNativeMotion() {
        FlowWorld stacked = stream(EnumFacing.EAST);
        stacked.cap = flow(2);
        assertLegacyAt(stacked, FLOW.getX() + 0.5D);

        FlowWorld falling = stream(EnumFacing.EAST);
        falling.center = flow(14);
        assertLegacyAt(falling, FLOW.getX() + 0.5D);

        FlowWorld capped = stream(EnumFacing.EAST);
        capped.cap = Blocks.STONE.getDefaultState();
        assertLegacyAt(capped, FLOW.getX() + 0.5D);
    }

    @Test public void ffdStoredLayersVetoTheNativeOnlyDryCheck() {
        FlowWorld world = stream(EnumFacing.EAST);
        world.storedLayerChunk = new Chunk(world, 0, 0) {
            @Override public IBlockState getBlockState(BlockPos pos) { return world.getBlockState(pos); }
        };
        // Keep the underlying native block. Simulate FFD's separate stored-state layer,
        // not a new waterlogged block or a replacement flow solver.
        for (IBlockState stored : new IBlockState[] { flow(3), Blocks.LAVA.getDefaultState() }) {
            FFDStoredFluidStates.put(world.storedLayerChunk, FLOW, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, FLOW));
                assertLegacyAt(world, FLOW.getX() + 0.5D);
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, FLOW));
            } finally {
                FFDStoredFluidStates.remove(world, FLOW);
            }
        }
    }

    @Test public void aFootprintCrossingTheNextFlowColumnKeepsTheLegacyPath() {
        assertLegacyAt(stream(EnumFacing.EAST), FLOW.getX() + 0.82D);
    }

    @Test public void unloadedCeilChunkDoesNotTriggerStateReads() {
        BlockPos edge = new BlockPos(15, FLOW.getY(), FLOW.getZ());
        FlowWorld world = new FlowWorld(edge, EnumFacing.EAST, 6, false);
        EntityBee bee = place(coalBee(world), edge, ABOVE);
        world.stateReads = 0;
        assertFalse(bee.handleWaterMovement());
        assertEquals(0, world.stateReads);
        assertMotion(bee, 0D, 0D);
    }

    private static FlowWorld stream(EnumFacing downstream) {
        return new FlowWorld(FLOW, downstream, 6, false);
    }

    private static EntityResourcefulBee coalBee(World world) {
        return new EntityResourcefulBee(world, coal) {};
    }

    private static EntityBee place(EntityBee bee, BlockPos pos, double y) {
        bee.setPosition(pos.getX() + 0.5D, y, pos.getZ() + 0.5D);
        return bee;
    }

    private static void assertLegacyAt(FlowWorld world, double x) {
        EntityBee nativeBee = new EntityBee(world);
        EntityBee rb = coalBee(world);
        nativeBee.setPosition(x, ABOVE, FLOW.getZ() + 0.5D);
        rb.setPosition(x, ABOVE, FLOW.getZ() + 0.5D);
        assertTrue(nativeBee.handleWaterMovement());
        assertTrue(rb.handleWaterMovement());
        assertTrue(rb.isInWater());
        assertEquals(nativeBee.motionX, rb.motionX, 0D);
        assertEquals(nativeBee.motionY, rb.motionY, 0D);
        assertEquals(nativeBee.motionZ, rb.motionZ, 0D);
    }

    private static void assertMotion(EntityBee bee, double x, double z) {
        assertEquals("motionX", x, bee.motionX, 1.0E-12D);
        assertEquals("motionY", 0D, bee.motionY, 1.0E-12D);
        assertEquals("motionZ", z, bee.motionZ, 1.0E-12D);
    }

    private static IBlockState flow(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static final class FlowWorld extends World {
        private final BlockPos centerPos, lowerPos, higherPos, capPos;
        private final int level;
        private IBlockState center;
        private IBlockState cap = Blocks.AIR.getDefaultState();
        private int stateReads;
        private Chunk storedLayerChunk;

        private FlowWorld(BlockPos pos, EnumFacing downstream, int level, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee-flow"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            this.level = level;
            center = flow(level);
            centerPos = pos;
            lowerPos = pos.offset(downstream);
            higherPos = pos.offset(downstream.getOpposite());
            capPos = pos.up();
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            stateReads++;
            if (centerPos.equals(pos)) return center;
            if (lowerPos.equals(pos)) return flow(level + 1);
            if (higherPos.equals(pos)) return flow(level - 1);
            if (capPos.equals(pos)) return cap;
            return (pos.getY() == centerPos.getY() - 1 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) {
            if (storedLayerChunk == null || !centerPos.equals(pos)) throw new AssertionError("unexpected chunk request: " + pos);
            return storedLayerChunk;
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
