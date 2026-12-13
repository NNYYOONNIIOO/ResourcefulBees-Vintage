package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Uses the mapped Forge water query on native states, without advancing a world tick. */
public class BeeShallowWaterCurrentTest {
    private static final BlockPos CENTER = new BlockPos(8, 64, 8);
    private static final double SURFACE = CENTER.getY() + (double) (2F / 9F);
    private static final double SHALLOW_FEET = SURFACE - 0.002D;
    private static final double DONOR_CUTOFF_SQUARED = 1.0E-5F;
    private static final double NATIVE_KICK = 0.014D;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void continuousShallowImmersionStaysWetWithoutFourEastwardKicks() {
        FlowWorld world = stream(EnumFacing.EAST);
        TestBee bee = place(new TestBee(world), CENTER, SHALLOW_FEET);
        bee.motionX = 0.02D;
        bee.motionY = -0.03D;
        bee.motionZ = 0.04D;
        for (int i = 0; i < 4; i++) {
            assertTrue(bee.handleWaterMovement());
            assertTrue(bee.isInWater());
            assertTrue("the water pass must not change the general push predicate", bee.isPushedByWater());
        }
        assertEquals("one native contact query per refresh", 4, world.waterQueries);
        assertEquals("the continuous eastward stream must not add to incoming motionX here", 0.02D, bee.motionX, 0D);
        assertEquals(-0.03D, bee.motionY, 0D);
        assertEquals(0.04D, bee.motionZ, 0D);
    }

    @Test public void northwardKickReturnsAcrossTheFloatPromotedCutoff() {
        // At this Y, adjacent representable feet straddle sqrt((double)1e-5F).
        double boundaryFeet = SURFACE - Math.sqrt(DONOR_CUTOFF_SQUARED);
        double shallower = Math.nextUp(boundaryFeet), deeper = Math.nextDown(boundaryFeet);
        double shallowDepth = SURFACE - shallower, deepDepth = SURFACE - deeper;
        assertTrue(shallower + 0.001D < SURFACE);
        assertTrue(shallowDepth * shallowDepth < DONOR_CUTOFF_SQUARED);
        assertTrue(deepDepth * deepDepth > DONOR_CUTOFF_SQUARED);

        TestBee shallow = place(new TestBee(stream(EnumFacing.NORTH)), CENTER, shallower);
        TestBee deep = place(new TestBee(stream(EnumFacing.NORTH)), CENTER, deeper);
        assertTrue(shallow.handleWaterMovement());
        assertTrue(deep.handleWaterMovement());
        assertMotion(deep, 0D, -NATIVE_KICK);
        assertMotion(shallow, 0D, 0D);
    }

    @Test public void shallowContactStillSplashesOnceAndClearsFallDistanceAndFire() {
        TestBee bee = place(new TestBee(stream(EnumFacing.EAST)), CENTER, SHALLOW_FEET);
        bee.enableSplash();
        bee.fallDistance = 3F;
        bee.setFire(2);
        assertTrue(bee.isBurning());
        assertTrue(bee.handleWaterMovement());
        assertTrue(bee.isInWater());
        assertFalse(bee.isBurning());
        assertEquals(0F, bee.fallDistance, 0F);
        assertEquals(1, bee.splashes);
        assertTrue(bee.handleWaterMovement());
        assertEquals(1, bee.splashes);
        assertMotion(bee, 0D, 0D);
    }

    @Test public void pushPredicateIsRestoredEvenWhenTheNativeQueryThrows() {
        FlowWorld world = stream(EnumFacing.EAST);
        TestBee bee = place(new TestBee(world), CENTER, SHALLOW_FEET);
        world.waterFailure = new IllegalStateException("native water query failed");
        assertSame(world.waterFailure, assertThrows(IllegalStateException.class, bee::handleWaterMovement));
        assertTrue(bee.isPushedByWater());
        world.waterFailure = null;
        place(bee, CENTER, SURFACE - 0.01D);
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, NATIVE_KICK, 0D);
    }

    @Test public void nativeFfdAndRemoteRbKeepTheShallowKick() {
        EntityBee ffd = place(new EntityBee(stream(EnumFacing.EAST)), CENTER, SHALLOW_FEET);
        TestBee remote = place(new TestBee(new FlowWorld(CENTER, EnumFacing.EAST, true)), CENTER, SHALLOW_FEET);
        assertTrue(ffd.handleWaterMovement());
        assertTrue(remote.handleWaterMovement());
        assertMotion(ffd, NATIVE_KICK, 0D);
        assertMotion(remote, NATIVE_KICK, 0D);
    }

    @Test public void crossingIntoASecondFlowColumnStaysOnTheNativePath() {
        FlowWorld world = stream(EnumFacing.EAST);
        TestBee rb = new TestBee(world);
        rb.setPosition(CENTER.getX() + 0.82D, SHALLOW_FEET, CENTER.getZ() + 0.5D);
        EntityBee ffd = new EntityBee(world);
        ffd.setPosition(rb.posX, rb.posY, rb.posZ);
        assertTrue(ffd.handleWaterMovement());
        assertTrue(rb.handleWaterMovement());
        assertMotion(ffd, NATIVE_KICK, 0D);
        assertMotion(rb, ffd.motionX, ffd.motionZ);
    }

    @Test public void ffdStoredWaterAndLavaVetoTheShallowOverride() {
        FlowWorld world = stream(EnumFacing.EAST);
        world.storedLayerChunk = new Chunk(world, 0, 0) {
            @Override public IBlockState getBlockState(BlockPos pos) { return world.getBlockState(pos); }
        };
        // The exact native flow is unchanged; use the actual FFD storage API for the extra layer.
        for (IBlockState stored : new IBlockState[] { flow(3), Blocks.LAVA.getDefaultState() }) {
            FFDStoredFluidStates.put(world.storedLayerChunk, CENTER, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, CENTER));
                TestBee bee = place(new TestBee(world), CENTER, SHALLOW_FEET);
                assertTrue(bee.handleWaterMovement());
                assertMotion(bee, NATIVE_KICK, 0D);
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, CENTER));
            } finally {
                FFDStoredFluidStates.remove(world, CENTER);
            }
        }
    }

    @Test public void unknownWesternHaloDoesNotEnableTheShallowOverride() {
        BlockPos edge = new BlockPos(16, CENTER.getY(), CENTER.getZ());
        FlowWorld world = new FlowWorld(edge, EnumFacing.EAST, false);
        TestBee bee = place(new TestBee(world), edge, SHALLOW_FEET);
        // The target column and its ceil(max) are in chunk 1; donor's western halo is not.
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, NATIVE_KICK, 0D);
    }

    private static FlowWorld stream(EnumFacing downstream) {
        return new FlowWorld(CENTER, downstream, false);
    }

    private static <T extends EntityBee> T place(T bee, BlockPos pos, double feet) {
        bee.setPosition(pos.getX() + 0.5D, feet, pos.getZ() + 0.5D);
        return bee;
    }

    private static void assertMotion(EntityBee bee, double x, double z) {
        assertEquals("motionX", x, bee.motionX, 1.0E-12D);
        assertEquals("motionY", 0D, bee.motionY, 1.0E-12D);
        assertEquals("motionZ", z, bee.motionZ, 1.0E-12D);
    }

    private static IBlockState flow(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static final class TestBee extends EntityResourcefulBee {
        private int splashes;

        private TestBee(World world) { super(world, coal); }
        void enableSplash() { firstUpdate = false; }
        @Override protected void doWaterSplashEffect() { splashes++; }
    }

    private static final class FlowWorld extends World {
        private final BlockPos middle, downstream, upstream;
        private int waterQueries;
        private RuntimeException waterFailure;
        private Chunk storedLayerChunk;

        private FlowWorld(BlockPos center, EnumFacing direction, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "shallow-water"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            middle = center;
            upstream = center.offset(direction.getOpposite());
            downstream = center.offset(direction);
        }

        @Override public boolean handleMaterialAcceleration(AxisAlignedBB bounds, Material material, Entity entity) {
            if (material == Material.WATER) {
                waterQueries++;
                if (waterFailure != null) throw waterFailure;
            }
            return super.handleMaterialAcceleration(bounds, material, entity);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (middle.equals(pos)) return flow(6);
            if (upstream.equals(pos)) return flow(5);
            if (downstream.equals(pos)) return flow(7);
            return (pos.getY() == middle.getY() - 1 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) {
            if (storedLayerChunk == null || !middle.equals(pos)) throw new AssertionError("unexpected chunk request: " + pos);
            return storedLayerChunk;
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return x == (middle.getX() >> 4) && z == (middle.getZ() >> 4);
        }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
