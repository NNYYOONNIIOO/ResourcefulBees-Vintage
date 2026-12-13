package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.IBlockAccess;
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

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Fixed-position refresh on mapped Forge/FFD, with expectations from the fixed 26.3 water consumer. */
public class BeeCoveredWaterContactTest {
    private static final BlockPos ORIGIN = new BlockPos(8, 64, 8);
    private static final double KICK = 0.014D;
    private static final double SHALLOW_FEET = surface(64, 6) - 0.002D;
    private static final double TOP_FACE_FEET = surface(65, 7) - 0.001D;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void r85CoveredEastUsesTheReplayedKickAfterOneNativeWetTransition() {
        WaterWorld world = coveredPair(ORIGIN, false);
        TestBee bee = world.bee(1D, SHALLOW_FEET, 0.5D);
        assertTrue(bee.getEntityBoundingBox().maxY - 0.001D < 65D); // cap sets the surface, but is not sampled
        prepareWetTransition(bee);
        // From the fixed R85 replay of native FluidState.getHeight/getFlow and CurrentAccumulator.
        double dx = 0.013999972000084002D, dz = -2.7999944000102748E-5D;
        EntityBee stock = world.stockAt(bee);
        assertTrue(stock.handleWaterMovement());
        double diagonal = KICK / (double) (float) Math.sqrt(2D);
        assertMotion(stock, diagonal, 0D, -diagonal);
        world.queries = 0;
        for (int i = 1; i <= 2; i++) {
            assertTrue(bee.handleWaterMovement());
            assertMotion(bee, 0.02D + i * dx, -0.03D, 0.04D + i * dz);
            assertWetTransition(world, bee, i);
        }
    }

    @Test public void dryExposedColumnDoesNotContributeNextToFullCoveredWater() {
        WaterWorld world = coveredPair(ORIGIN, false);
        double feet = 64.36D;
        assertTrue(feet > surface(64, 5));
        TestBee bee = world.bee(1D, feet, 0.5D);
        assertTrue(bee.getEntityBoundingBox().maxY - 0.001D < 65D);
        assertTrue(bee.handleWaterMovement());
        assertTrue(bee.isInWater());
        assertEquals(1, world.queries);
        assertMotion(bee, KICK, 0D, 0D);
    }

    @Test public void fourColumnsWithAnIntersectedCapAccumulateInXThenYThenZOrder() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        // Lower NW points north; lower SW and SE point east; NE is air.
        world.water(0, 0, 0, 6);
        world.water(0, 0, 1, 5);
        world.water(0, 0, 2, 6);
        world.water(1, 0, 1, 7);
        // Upper NW points south; the upper SW and SE have zero gradient. The
        // upper NW must not weight the SW lower cell retroactively.
        world.water(0, 1, 0, 7);
        world.water(0, 1, -1, 6);
        world.water(0, 1, 1, 7);
        world.water(0, 1, 2, 7);
        world.water(1, 1, 1, 7);
        double feet = 64.72D;
        TestBee bee = world.bee(1D, feet, 1D);
        AxisAlignedBB box = bee.getEntityBoundingBox().shrink(0.001D);
        assertTrue(box.minX < 9D && box.maxX > 9D && box.minZ < 9D && box.maxZ > 9D && box.maxY > 65D);
        double lower = 65D - feet, upper = surface(65, 7) - feet;
        assertTrue(upper < 0.4D && upper > lower);
        assertTrue(bee.handleWaterMovement());
        assertKick(bee, lower + upper, upper - lower);
    }

    @Test public void nativeSourceAboveTheBoxStillCoversItsLowerFlow() {
        WaterWorld world = coveredPair(ORIGIN, false);
        world.set(1, 1, 0, Blocks.WATER.getDefaultState());
        TestBee below = world.bee(1D, SHALLOW_FEET, 0.5D);
        assertTrue(below.handleWaterMovement());
        assertKick(below, 1D, -(surface(64, 6) - SHALLOW_FEET));
    }

    @Test public void intersectedNativeSourceSharesTheLowerWaterAccumulator() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        world.water(0, 0, 0, 6); // east
        world.water(-1, 0, 0, 5);
        world.water(1, 0, 0, 7);
        IBlockState source = Blocks.WATER.getDefaultState();
        world.set(0, 1, 0, source); // north; match the sources east and west to rule out steps
        world.set(-1, 1, 0, source);
        world.set(1, 1, 0, source);
        world.water(0, 1, -1, 7);
        TestBee intersecting = world.bee(0.5D, 64.75D, 0.5D);
        assertTrue(intersecting.handleWaterMovement());
        // Running depth is .25 for the lower eastward flow, >= .4 for the upper source.
        // Both holders share one water current, not two separately normalized kicks.
        assertKick(intersecting, 0.25D, -1D);
    }

    @Test public void aModernOnlyCoveredSheetSuppliesTheMissingWetTransitionAndKick() {
        WaterWorld world = coveredSheet();
        TestBee bee = world.bee(0.5D, 64.5D, 0.5D);
        assertTrue(bee.getEntityBoundingBox().maxY - 0.001D > 65D);
        EntityBee stock = world.stockAt(bee);
        assertFalse(stock.handleWaterMovement());
        assertMotion(stock, 0D, 0D, 0D);
        world.queries = 0;
        prepareWetTransition(bee);
        for (int i = 1; i <= 2; i++) {
            assertTrue(bee.handleWaterMovement());
            assertWetTransition(world, bee, i);
            assertMotion(bee, 0.02D + i * KICK, -0.03D, 0.04D);
        }
    }

    @Test public void atTheExposedTopFaceOfAStackContactCountsWithoutTheLowerCellKick() {
        WaterWorld world = thinTop();
        TestBee bee = world.smallBee(0.5D, TOP_FACE_FEET);
        AxisAlignedBB bounds = bee.getEntityBoundingBox();
        assertEquals(surface(65, 7), bounds.minY + 0.001D, 0D);
        assertTrue(bounds.grow(0D, -(double) 0.4F, 0D).shrink(0.001D).minY < 65D);
        assertTrue(bee.handleWaterMovement());
        assertTrue(bee.isInWater());
        assertEquals(1, world.queries);
        assertMotion(bee, 0D, 0D, 0D);
    }

    @Test public void oneUlpAboveTheTopFaceIsDryEvenWhenTheLegacyBoxSeesTheLowerStack() {
        WaterWorld world = thinTop();
        TestBee bee = world.smallBee(0.5D, TOP_FACE_FEET);
        EntityBee stock = world.stockAt(world.smallBee(0.5D, Math.nextUp(TOP_FACE_FEET)));
        assertTrue(stock.handleWaterMovement());
        world.queries = 0;
        assertTrue(bee.handleWaterMovement());
        bee.setPosition(bee.posX, Math.nextUp(TOP_FACE_FEET), bee.posZ);
        assertTrue(bee.getEntityBoundingBox().minY + 0.001D > surface(65, 7));
        prepareWetTransition(bee);
        assertFalse(bee.handleWaterMovement());
        assertFalse(bee.isInWater());
        assertEquals(1, world.queries); // no second native query or native hit once proved dry
        assertEquals(0, bee.splashes);
        assertTrue(bee.isBurning());
        assertEquals(3F, bee.fallDistance, 0F);
        assertMotion(bee, 0.02D, -0.03D, 0.04D);
    }

    @Test public void aLegacyOnlyMaterialHookStillRunsAndSuppliesItsNativeCurrent() {
        WaterWorld world = thinTop();
        TestBee bee = world.smallBee(1D, Math.nextUp(TOP_FACE_FEET));
        WaterHook hook = new WaterHook();
        world.set(1, 0, 0, hook.getDefaultState()); // row 64 is only in the inverted legacy box
        assertLegacy(world, bee);
        assertEquals(2, hook.hits); // native FFD bee and RB bee
        assertTrue(bee.motionZ > 0D);
    }

    @Test public void anUnknownStateInTheModernOnlyRowVetoesMissingContactRecovery() {
        WaterWorld world = coveredSheet();
        WaterHook hook = new WaterHook();
        world.set(1, 1, 0, hook.getDefaultState());
        TestBee bee = world.bee(1D, 64.5D, 0.5D);
        assertFalse(bee.handleWaterMovement());
        assertEquals(1, world.queries);
        assertEquals(0, hook.hits);
        assertMotion(bee, 0D, 0D, 0D);
    }

    @Test public void ffdStoredStatesVetoTheCapAndItsProofStencilWithoutBeingChanged() {
        WaterWorld world = coveredPair(ORIGIN, false);
        world.enableStorage();
        BlockPos east = ORIGIN.east();
        // Lower cell, cap outside the body, lateral cell, and the empty side's lower sample.
        BlockPos[] stencil = {east, east.up(), east.north(), east.north().down()};
        for (int i = 0; i < stencil.length; i++) {
            BlockPos pos = stencil[i];
            IBlockState stored = i % 2 == 0 ? water(3) : Blocks.LAVA.getDefaultState();
            FFDStoredFluidStates.put(world.storage, pos, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, pos));
                assertLegacy(world, world.bee(1D, SHALLOW_FEET, 0.5D));
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, pos));
            } finally {
                FFDStoredFluidStates.remove(world, pos);
            }
        }
    }

    @Test public void legacyOnlyFfdStorageVetoesTheDryDecisionForTheWholeBox() {
        WaterWorld world = thinTop();
        world.enableStorage();
        BlockPos oldOnly = ORIGIN.east();
        IBlockState stored = water(3);
        FFDStoredFluidStates.put(world.storage, oldOnly, stored);
        try {
            TestBee bee = world.smallBee(1D, Math.nextUp(TOP_FACE_FEET));
            assertTrue(WaterloggedBlockApi.isWaterlogged(world, oldOnly));
            assertLegacy(world, bee);
            assertTrue(bee.isInWater());
            assertSame(stored, WaterloggedBlockApi.getFluidState(world, oldOnly));
        } finally {
            FFDStoredFluidStates.remove(world, oldOnly);
        }
    }

    @Test public void theExistingUncoveredSourceRecoveryDoesNotAddANewCurrent() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        world.set(0, 1, 0, Blocks.WATER.getDefaultState());
        world.water(1, 1, 0, 5); // gradient outside the box, no cover
        TestBee bee = world.bee(0.5D, 64.5D, 0.5D);
        assertFalse(world.stockAt(bee).handleWaterMovement());
        world.queries = 0;
        prepareWetTransition(bee);
        assertTrue(bee.handleWaterMovement());
        assertWetTransition(world, bee, 1);
        assertMotion(bee, 0.02D, -0.03D, 0.04D);
    }

    @Test public void modernOnlyStillCoveredWaterRecoversContactWithZeroCurrent() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        world.water(0, 1, 0, 6);
        world.water(0, 2, 0, 4);
        TestBee bee = world.bee(0.5D, 64.5D, 0.5D);
        prepareWetTransition(bee);
        assertTrue(bee.handleWaterMovement());
        assertWetTransition(world, bee, 1);
        assertMotion(bee, 0.02D, -0.03D, 0.04D);
    }

    @Test public void aFallingCapOrAnUnprovedStepKeepsNativeAcceleration() {
        WaterWorld falling = coveredPair(ORIGIN, false);
        falling.water(1, 1, 0, 12);
        assertLegacy(falling, falling.bee(1D, SHALLOW_FEET, 0.5D));
        WaterWorld stepped = coveredPair(ORIGIN, false);
        stepped.set(1, -1, -1, Blocks.LAVA.getDefaultState());
        assertLegacy(stepped, stepped.bee(1D, SHALLOW_FEET, 0.5D));
    }

    @Test public void clientAndUnloadedHaloKeepNativeAcceleration() {
        WaterWorld client = coveredPair(ORIGIN, true);
        assertLegacy(client, client.bee(1D, SHALLOW_FEET, 0.5D));
        WaterWorld edge = coveredPair(new BlockPos(16, 64, 8), false);
        assertFalse(edge.isBlockLoaded(edge.origin.west(), false));
        TestBee bee = edge.bee(1D, SHALLOW_FEET, 0.5D);
        edge.readsBeforeQuery = 0;
        assertTrue(bee.handleWaterMovement());
        assertEquals(0, edge.readsBeforeQuery);
        assertLegacy(edge, edge.bee(1D, SHALLOW_FEET, 0.5D));
    }

    @Test public void failedNativeRefreshRestoresThePushPredicateBeforePropagating() {
        WaterWorld world = coveredPair(ORIGIN, false);
        TestBee bee = world.bee(1D, SHALLOW_FEET, 0.5D);
        bee.motionZ = 0.04D;
        world.failure = new IllegalStateException("native contact failed");
        assertSame(world.failure, assertThrows(IllegalStateException.class, bee::handleWaterMovement));
        assertEquals(1, world.queries);
        assertTrue(bee.isPushedByWater());
        assertMotion(bee, 0D, 0D, 0.04D);
    }

    @Test public void aNonPushableBeeCanRecoverTheMissingContactWithoutAddingCurrent() {
        WaterWorld world = coveredSheet();
        TestBee bee = world.bee(0.5D, 64.5D, 0.5D);
        bee.allowPush = false;
        prepareWetTransition(bee);
        assertTrue(bee.handleWaterMovement());
        assertWetTransition(world, bee, 1);
        assertFalse(bee.isPushedByWater());
        assertMotion(bee, 0.02D, -0.03D, 0.04D);
    }

    private static WaterWorld coveredPair(BlockPos origin, boolean remote) {
        WaterWorld world = new WaterWorld(origin, remote);
        world.water(0, 0, 0, 6); // north, shallow
        world.water(-1, 0, 0, 5);
        world.water(0, 0, -1, 7);
        world.water(1, 0, 0, 5); // east, covered, with the own height of level 5
        world.water(2, 0, 0, 7);
        world.water(1, 1, 0, 4);
        return world;
    }

    private static WaterWorld coveredSheet() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        world.water(0, 1, 0, 6);
        world.water(-1, 1, 0, 5);
        world.water(1, 1, 0, 7);
        world.water(0, 2, 0, 4);
        return world;
    }

    private static WaterWorld thinTop() {
        WaterWorld world = new WaterWorld(ORIGIN, false);
        world.water(0, 0, 0, 6);
        world.water(0, 1, 0, 7);
        world.water(-1, 1, 0, 6);
        return world;
    }

    private static double surface(int y, int level) { return y + (double) ((8 - level) / 9F); }

    private static IBlockState water(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static void prepareWetTransition(TestBee bee) {
        bee.enableSplash();
        bee.fallDistance = 3F;
        bee.setFire(2);
        assertTrue(bee.isBurning());
        bee.motionX = 0.02D;
        bee.motionY = -0.03D;
        bee.motionZ = 0.04D;
    }

    private static void assertWetTransition(WaterWorld world, TestBee bee, int queries) {
        assertTrue(bee.isInWater());
        assertEquals(queries, world.queries);
        assertEquals(1, bee.splashes);
        assertEquals(0.02D, bee.splashMotionX, 0D);
        assertFalse(bee.isBurning());
        assertEquals(0F, bee.fallDistance, 0F);
    }

    private static void assertLegacy(WaterWorld world, TestBee bee) {
        EntityBee stock = world.stockAt(bee);
        int queries = world.queries;
        assertEquals(stock.handleWaterMovement(), bee.handleWaterMovement());
        assertEquals(queries + 2, world.queries);
        assertEquals(stock.isInWater(), bee.isInWater());
        assertMotion(bee, stock.motionX, stock.motionY, stock.motionZ);
    }

    private static void assertKick(EntityBee bee, double sumX, double sumZ) {
        double length = Math.hypot(sumX, sumZ);
        assertMotion(bee, KICK * sumX / length, 0D, KICK * sumZ / length);
    }

    private static void assertMotion(EntityBee bee, double x, double y, double z) {
        assertEquals("motionX", x, bee.motionX, 1.0E-12D);
        assertEquals("motionY", y, bee.motionY, 1.0E-12D);
        assertEquals("motionZ", z, bee.motionZ, 1.0E-12D);
    }

    private static final class TestBee extends EntityResourcefulBee {
        boolean allowPush = true;
        int splashes;
        double splashMotionX;

        TestBee(World world) { super(world, coal); }
        void enableSplash() { firstUpdate = false; }
        void shrinkForTest() { setSize(0.35F, 0.2F); setScale(1F); }
        @Override public boolean isPushedByWater() { return allowPush && super.isPushedByWater(); }
        @Override protected void doWaterSplashEffect() { splashes++; splashMotionX = motionX; }
    }

    private static final class WaterHook extends Block {
        int hits;

        WaterHook() { super(Material.ROCK); }
        @Override public Boolean isEntityInsideMaterial(IBlockAccess world, BlockPos pos, IBlockState state,
                                                        Entity entity, double y, Material material, boolean testingHead) {
            return material == Material.WATER ? Boolean.TRUE : null;
        }
        @Override public Vec3d modifyAcceleration(World world, BlockPos pos, Entity entity, Vec3d flow) {
            hits++;
            return flow.addVector(0D, 0D, 2D);
        }
    }

    private static final class WaterWorld extends World {
        final BlockPos origin;
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        int queries, readsBeforeQuery;
        Chunk storage;
        RuntimeException failure;

        WaterWorld(BlockPos origin, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "covered-water"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            this.origin = origin;
        }

        void water(int x, int y, int z, int level) { set(x, y, z, BeeCoveredWaterContactTest.water(level)); }
        void set(int x, int y, int z, IBlockState state) { states.put(origin.add(x, y, z), state); }

        TestBee bee(double x, double feet, double z) {
            TestBee bee = new TestBee(this);
            bee.setPosition(origin.getX() + x, feet, origin.getZ() + z);
            return bee;
        }

        TestBee smallBee(double x, double feet) {
            TestBee bee = new TestBee(this);
            bee.shrinkForTest();
            bee.setPosition(origin.getX() + x, feet, origin.getZ() + 0.5D);
            return bee;
        }

        EntityBee stockAt(TestBee bee) {
            EntityBee stock = new EntityBee(this);
            stock.setPosition(bee.posX, bee.posY, bee.posZ);
            stock.setEntityBoundingBox(bee.getEntityBoundingBox());
            return stock;
        }

        @Override public boolean handleMaterialAcceleration(AxisAlignedBB box, Material material, Entity entity) {
            if (material == Material.WATER) {
                queries++;
                if (failure != null) throw failure;
            }
            return super.handleMaterialAcceleration(box, material, entity);
        }
        @Override public IBlockState getBlockState(BlockPos pos) {
            if (queries == 0) readsBeforeQuery++;
            IBlockState state = states.get(pos);
            return state != null ? state : (pos.getY() == origin.getY() - 1 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }
        void enableStorage() {
            storage = new Chunk(this, 0, 0) {
                @Override public IBlockState getBlockState(BlockPos pos) { return WaterWorld.this.getBlockState(pos); }
            };
        }
        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) {
            if (storage == null || !isBlockLoaded(pos, false)) throw new AssertionError("unexpected chunk request: " + pos);
            return storage;
        }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return x == (origin.getX() >> 4) && z == (origin.getZ() >> 4);
        }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
