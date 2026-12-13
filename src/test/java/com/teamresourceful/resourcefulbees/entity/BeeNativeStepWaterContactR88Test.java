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
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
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

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Fixed-position native lip and open-fall fixtures, with real mapped Forge acceleration. */
public class BeeNativeStepWaterContactR88Test {
    private static final BlockPos ORIGIN = new BlockPos(8, 64, 8);
    private static final double KICK = 0.014D;
    private static final double MIXED_FEET = surface(6) - 0.002D;
    private static final double FALL_SURFACE = surface(0);
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void shallowCellBorrowsFromTheAirLipsLowerWaterBeforeTheCrossCellSum() {
        StepWorld world = steps(ORIGIN, false);
        TestBee bee = world.place(1D, MIXED_FEET);
        assertTrue(world.isAreaLoaded(ORIGIN.add(-1, -1, -1), ORIGIN.add(2, 1, 1), false));
        assertSame(Blocks.AIR, world.getBlockState(ORIGIN.north()).getBlock());
        EntityBee stock = world.stockAt(bee);
        // Forge really takes the lower-water branch: raw horizontal (1,-5), not the bare (1,0).
        Vec3d oldWest = new Vec3d(1D, 0D, -5D).normalize();
        Vec3d blockFlow = Blocks.FLOWING_WATER.modifyAcceleration(world, ORIGIN, stock, Vec3d.ZERO);
        assertVector(oldWest, blockFlow);
        assertTrue(stock.handleWaterMovement());
        assertMotion(stock, oldWest.addVector(1D, 0D, 0D).normalize().scale(KICK));

        world.queries = 0;
        seed(bee);
        Vec3d expected = steppedKick(3, surface(5) - MIXED_FEET);
        for (int i = 1; i <= 2; i++) {
            assertTrue(bee.handleWaterMovement());
            assertMotion(bee, new Vec3d(0.02D + i * expected.x, -0.03D, 0.04D + i * expected.z));
            assertTransition(world, bee, i);
        }
    }

    @Test public void aNativeSourceBelowTheLipAndAnEastWaterCapUseSeparateHeights() {
        StepWorld world = steps(ORIGIN, false);
        world.set(ORIGIN.north().down(), Blocks.WATER.getDefaultState());
        world.set(ORIGIN.east().up(), flow(4));
        TestBee bee = world.place(1D, MIXED_FEET);
        assertTrue(bee.getEntityBoundingBox().maxY - 0.001D < 65D);
        assertTrue(bee.handleWaterMovement());
        // West borrows from a source; the cap instead sets east contact depth to 65 - feet.
        assertMotion(bee, steppedKick(0, 1D));
    }

    @Test public void anOpenFallWeightsItsNeighborWithoutManufacturingAVerticalKick() {
        StepWorld world = openPair();
        TestBee bee = world.place(1D, MIXED_FEET);
        EntityBee stock = world.stockAt(bee);
        assertTrue(stock.handleWaterMovement());
        assertMotion(stock, new Vec3d(1D, 0D, -1D).normalize().scale(KICK));
        bee.motionY = -0.03D;
        assertTrue(bee.handleWaterMovement());
        Vec3d expected = kick(1D, -(surface(6) - MIXED_FEET));
        assertMotion(bee, new Vec3d(expected.x, -0.03D, expected.z));
    }

    @Test public void aWallFreeFallingLipRecoversMissedContactAndPointsAcrossTheStep() {
        StepWorld world = new StepWorld(ORIGIN, false);
        world.set(ORIGIN, flow(12));
        world.set(ORIGIN.east().down(), flow(4));
        TestBee bee = world.place(0.5D, FALL_SURFACE - 0.01D);
        assertTrue(legacyBox(bee).minY > 65D);
        assertFalse(world.stockAt(bee).handleWaterMovement());
        world.queries = 0;
        seed(bee);
        assertTrue(bee.handleWaterMovement());
        assertTransition(world, bee, 1);
        assertMotion(bee, new Vec3d(0.02D + KICK, -0.03D, 0.04D));
    }

    @Test public void anOpenStillFallCanBeWetWithNoImpulseAndDryJustAboveItsFace() {
        StepWorld world = new StepWorld(ORIGIN, false);
        world.set(ORIGIN, flow(15));
        TestBee bee = world.place(0.5D, FALL_SURFACE - 0.01D);
        seed(bee);
        assertTrue(bee.handleWaterMovement());
        assertTransition(world, bee, 1);
        assertMotion(bee, new Vec3d(0.02D, -0.03D, 0.04D));

        double onFace = FALL_SURFACE - 0.001D;
        bee.setPosition(bee.posX, onFace, bee.posZ);
        assertEquals(FALL_SURFACE, bee.getEntityBoundingBox().minY + 0.001D, 0D);
        assertTrue(bee.handleWaterMovement());
        assertTransition(world, bee, 2);
        bee.setPosition(bee.posX, Math.nextUp(onFace), bee.posZ);
        assertTrue(bee.getEntityBoundingBox().minY + 0.001D > FALL_SURFACE);
        assertFalse(bee.handleWaterMovement());
        assertFalse(bee.isInWater());
        assertEquals(2, world.queries);
        assertMotion(bee, new Vec3d(0.02D, -0.03D, 0.04D));
    }

    @Test public void storedFluidOnTheOpenSideOrBelowVetoesTheWholeStepProof() {
        StepWorld world = steps(ORIGIN, false);
        world.enableStorage();
        BlockPos air = ORIGIN.north(), lower = air.down();
        for (BlockPos pos : new BlockPos[] {air, lower}) {
            IBlockState stored = pos.equals(air) ? Blocks.LAVA.getDefaultState() : flow(7);
            FFDStoredFluidStates.put(world.storage, pos, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, pos));
                assertLegacyWet(world);
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, pos));
            } finally {
                FFDStoredFluidStates.remove(world, pos);
            }
        }
    }

    @Test public void aBlockedOpeningOrUnknownLowerStateIsNotAProvenAirStep() {
        StepWorld blocked = steps(ORIGIN, false);
        blocked.set(ORIGIN.north(), Blocks.STONE.getDefaultState());
        assertLegacyWet(blocked);
        StepWorld mixed = openPair();
        mixed.set(ORIGIN.east().north().down(), Blocks.LAVA.getDefaultState());
        assertLegacyWet(mixed);
    }

    @Test public void anUnknownUpperFaceVetoesTheOpenFallEvenIfItsCurrentWouldBeHorizontal() {
        StepWorld world = openPair();
        world.set(ORIGIN.east().north().up(), Blocks.GLASS.getDefaultState());
        assertLegacyWet(world);
    }

    @Test public void aClientOrAnUnloadedHaloStillRunsTheLegacyQuery() {
        assertLegacyWet(steps(ORIGIN, true));
        StepWorld edge = steps(new BlockPos(16, 64, 8), false);
        assertFalse(edge.isBlockLoaded(edge.origin.west(), false));
        TestBee bee = edge.place(1D, MIXED_FEET);
        edge.readsBeforeQuery = 0;
        assertTrue(bee.handleWaterMovement());
        assertEquals(0, edge.readsBeforeQuery);
        assertLegacyWet(edge);
    }

    private static StepWorld steps(BlockPos origin, boolean remote) {
        StepWorld world = new StepWorld(origin, remote);
        world.set(origin, flow(6));
        world.set(origin.east(), flow(5));
        world.set(origin.west(), flow(4));
        world.set(origin.east(2), flow(7));
        world.set(origin.north().down(), flow(3));
        return world;
    }

    private static StepWorld openPair() {
        StepWorld world = new StepWorld(ORIGIN, false);
        world.set(ORIGIN, flow(6));
        world.set(ORIGIN.east(), flow(12));
        world.set(ORIGIN.west(), Blocks.WATER.getDefaultState());
        world.set(ORIGIN.north(), flow(7));
        world.set(ORIGIN.east(2), flow(7));
        return world;
    }

    private static Vec3d steppedKick(int lowerLevel, double eastWeight) {
        // Fixed FlowingFluid.getFlow has two float subtractions in the drop arm.
        float own = 2F / 9F, lower = (8 - lowerLevel) / 9F;
        double dx = (double) (own - 3F / 9F) - (double) (own - 4F / 9F);
        double dz = -(double) (own - (lower - 8F / 9F));
        double length = Math.sqrt(dx * dx + dz * dz), shallow = surface(6) - MIXED_FEET;
        return kick(eastWeight + (dx / length) * shallow, (dz / length) * shallow);
    }

    private static Vec3d kick(double x, double z) {
        double length = Math.sqrt(x * x + z * z);
        return new Vec3d(x / length * KICK, 0D, z / length * KICK);
    }

    private static IBlockState flow(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static double surface(int level) { return 64D + (double) ((8 - level) / 9F); }

    private static AxisAlignedBB legacyBox(EntityBee bee) {
        return bee.getEntityBoundingBox().grow(0D, -(double) 0.4F, 0D).shrink(0.001D);
    }

    private static void seed(TestBee bee) {
        bee.enableSplash();
        bee.setFire(2);
        assertTrue(bee.isBurning());
        bee.fallDistance = 3F;
        bee.motionX = 0.02D;
        bee.motionY = -0.03D;
        bee.motionZ = 0.04D;
    }

    private static void assertTransition(StepWorld world, TestBee bee, int queries) {
        assertTrue(bee.isInWater());
        assertEquals(queries, world.queries);
        assertEquals(1, bee.splashes);
        assertEquals(0.02D, bee.splashMotionX, 0D);
        assertFalse(bee.isBurning());
        assertEquals(0F, bee.fallDistance, 0F);
    }

    private static void assertLegacyWet(StepWorld world) {
        TestBee bee = world.place(1D, MIXED_FEET);
        EntityBee stock = world.stockAt(bee);
        int queries = world.queries;
        assertTrue(stock.handleWaterMovement());
        assertTrue(bee.handleWaterMovement());
        assertEquals(queries + 2, world.queries);
        assertMotion(bee, new Vec3d(stock.motionX, stock.motionY, stock.motionZ));
    }

    private static void assertMotion(EntityBee bee, Vec3d expected) {
        assertVector(expected, new Vec3d(bee.motionX, bee.motionY, bee.motionZ));
    }

    private static void assertVector(Vec3d expected, Vec3d actual) {
        assertEquals("x", expected.x, actual.x, 1.0E-12D);
        assertEquals("y", expected.y, actual.y, 1.0E-12D);
        assertEquals("z", expected.z, actual.z, 1.0E-12D);
    }

    private static final class TestBee extends EntityResourcefulBee {
        int splashes;
        double splashMotionX;

        TestBee(World world) { super(world, coal); }
        void enableSplash() { firstUpdate = false; }
        @Override protected void doWaterSplashEffect() { splashes++; splashMotionX = motionX; }
    }

    private static final class StepWorld extends World {
        final BlockPos origin;
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        int queries, readsBeforeQuery;
        Chunk storage;

        StepWorld(BlockPos origin, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "step-water"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            this.origin = origin;
        }

        void set(BlockPos pos, IBlockState state) { states.put(pos, state); }

        TestBee place(double x, double feet) {
            TestBee bee = new TestBee(this);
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
            if (material == Material.WATER) queries++;
            return super.handleMaterialAcceleration(box, material, entity);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (queries == 0) readsBeforeQuery++;
            IBlockState state = states.get(pos);
            return state != null ? state : (pos.getY() == origin.getY() - 1 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        void enableStorage() {
            storage = new Chunk(this, origin.getX() >> 4, origin.getZ() >> 4) {
                @Override public IBlockState getBlockState(BlockPos pos) { return StepWorld.this.getBlockState(pos); }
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
