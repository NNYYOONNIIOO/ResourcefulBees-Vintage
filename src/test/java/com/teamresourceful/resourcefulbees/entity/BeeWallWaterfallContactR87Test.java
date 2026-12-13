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

/** The same loaded native-wall fixtures use the pinned 26.3 expectations and the real mapped Forge refresh. */
public class BeeWallWaterfallContactR87Test {
    private static final BlockPos BASE = new BlockPos(8, 64, 8);
    private static final double KICK = 0.014D;
    private static final double FALL_FACE = 64D + (double) (8F / 9F);
    private static final double SHALLOW_FACE = 64D + (double) (2F / 9F);
    private static final double MIXED_FEET = SHALLOW_FACE - 0.002D;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void sameRowStoneWallWeightsTheShallowCrossCellFlowBeforeOneThreeAxisKick() {
        FallsWorld world = mixed(BASE, false, 0);
        TestBee bee = world.bee(1D, MIXED_FEET, false);
        assertTrue(world.isAreaLoaded(BASE.add(-1, -1, -1), BASE.add(2, 1, 1), false));
        EntityBee stock = world.stock(bee);
        assertTrue(stock.handleWaterMovement());
        // Both legacy vectors are counted with unit weight, including the legacy wall's -6 term.
        Vec3d legacyFall = new Vec3d(1D, -6D, 0D).normalize();
        Vec3d legacyKick = legacyFall.addVector(0D, 0D, -1D).normalize().scale(KICK);
        assertMotion(stock, legacyKick.x, legacyKick.y, legacyKick.z);

        world.queries = 0;
        prepareTransition(bee);
        Vec3d kick = mixedKick();
        for (int i = 1; i <= 2; i++) {
            assertTrue(bee.handleWaterMovement());
            assertMotion(bee, 0.02D + i * kick.x, -0.03D + i * kick.y, 0.04D + i * kick.z);
            assertWetTransition(world, bee, i);
        }
    }

    @Test public void aStoneFaceOnlyOneRowAboveTheSideTurnsTheFallDown() {
        FallsWorld world = mixed(BASE, false, 1);
        assertSame(Blocks.AIR, world.getBlockState(BASE.east().north()).getBlock());
        assertSame(stone(), world.getBlockState(BASE.east().north().up()));
        TestBee bee = world.bee(1D, MIXED_FEET, false);
        assertTrue(bee.handleWaterMovement());
        Vec3d kick = mixedKick();
        assertMotion(bee, kick.x, kick.y, kick.z);
    }

    @Test public void aSourceCapFillsTheFallButDoesNotBecomeItsOwnGradientHeight() {
        FallsWorld world = new FallsWorld(BASE, false);
        world.set(BASE, water(15));
        world.set(BASE.east(), stone());
        world.set(BASE.west(), source()); // same own height as the fall, not its covered surface
        world.set(BASE.north(), water(7));
        world.set(BASE.south(), water(6)); // the lower net horizontal is north
        for (BlockPos cap : new BlockPos[] {BASE.up(), BASE.west().up(), BASE.north().up(), BASE.south().up()}) {
            world.set(cap, source()); // upper center is still; the east side is air over stone
        }
        double feet = 64.95D;
        assertTrue(feet > FALL_FACE && feet + 0.001D < 65D);
        TestBee bee = world.bee(0.5D, feet, false);
        assertTrue(legacyBox(bee).minY > 65D);
        EntityBee stock = world.stock(bee);
        assertTrue(stock.handleWaterMovement());
        assertMotion(stock, 0D, 0D, 0D);
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, 0D, (-6D / Math.sqrt(37D)) * KICK, (-1D / Math.sqrt(37D)) * KICK);
    }

    @Test public void everyFallingLevelIsWetAtTheExposedFaceAndDryOneUlpHigher() {
        double faceFeet = FALL_FACE - 0.001D;
        assertEquals(FALL_FACE, faceFeet + 0.001D, 0D);
        assertTrue(Math.nextUp(faceFeet) + 0.001D > FALL_FACE);
        for (int level = 8; level <= 15; level++) {
            FallsWorld world = single(level);
            TestBee bee = world.bee(0.5D, faceFeet, false);
            assertTrue(legacyBox(bee).minY > 65D);
            assertFalse(world.stock(bee).handleWaterMovement());
            world.queries = 0;
            assertTrue("falling level " + level, bee.handleWaterMovement());
            assertTrue(bee.isInWater());
            assertMotion(bee, 0D, 0D, 0D);
            bee.setPosition(bee.posX, Math.nextUp(faceFeet), bee.posZ);
            assertFalse(bee.handleWaterMovement());
            assertFalse(bee.isInWater());
            assertEquals(1, world.queries);
        }
    }

    @Test public void wallCurrentUsesThePromotedFloatCutoffBeforeNormalizing() {
        FallsWorld world = single(14);
        double cutoff = 1.0E-5F;
        double pivot = FALL_FACE - Math.sqrt(cutoff);
        double shallowFeet = Math.nextUp(pivot), deepFeet = Math.nextDown(pivot);
        double shallow = FALL_FACE - shallowFeet, deep = FALL_FACE - deepFeet;
        assertTrue(shallowFeet + 0.001D < FALL_FACE);
        assertTrue(shallow * shallow < cutoff);
        assertTrue(deep * deep > cutoff && deep * deep < 1.0E-5D);
        TestBee deepBee = world.bee(0.5D, deepFeet, false);
        EntityBee stock = world.stock(deepBee);
        assertFalse(stock.handleWaterMovement());
        assertTrue(deepBee.handleWaterMovement());
        assertMotion(deepBee, 0D, -KICK, 0D);
        TestBee shallowBee = world.bee(0.5D, shallowFeet, false);
        assertTrue(shallowBee.handleWaterMovement());
        assertMotion(shallowBee, 0D, 0D, 0D);
    }

    @Test public void theLegacyChildBoxCanSeeAWallFallThatIsActuallyDry() {
        FallsWorld world = single(8);
        double feet = Math.nextUp(FALL_FACE - 0.001D);
        TestBee child = world.bee(0.5D, feet, true);
        assertTrue(child.isChild());
        assertTrue(legacyBox(child).minY < 65D);
        EntityBee stock = world.stock(child);
        assertTrue(stock.handleWaterMovement());
        assertMotion(stock, 0D, -KICK, 0D);
        world.queries = 0;
        child.inWaterBeforeTest();
        prepareTransition(child);
        assertFalse(child.handleWaterMovement());
        assertFalse(child.isInWater());
        assertEquals(0, world.queries);
        assertEquals(0, child.splashes);
        assertTrue(child.isBurning());
        assertEquals(3F, child.fallDistance, 0F);
        assertMotion(child, 0.02D, -0.03D, 0.04D);
    }

    @Test public void aNonPushableBeeStillRecoversMissedWaterfallContact() {
        FallsWorld world = single(8);
        TestBee bee = world.bee(0.5D, FALL_FACE - 0.01D, false);
        assertTrue(legacyBox(bee).minY > 65D);
        bee.pushable = false;
        prepareTransition(bee);
        assertTrue(bee.handleWaterMovement());
        assertWetTransition(world, bee, 1);
        assertFalse(bee.isPushedByWater());
        assertMotion(bee, 0.02D, -0.03D, 0.04D);
    }

    @Test public void unknownFaceAndBlockedDropRemainOnTheLegacyPath() {
        FallsWorld open = mixed(BASE, false, 0);
        open.states.remove(BASE.east().north());
        open.set(BASE.east().north().up(), Blocks.GLASS.getDefaultState());
        assertLegacy(open, open.bee(1D, MIXED_FEET, false));
        FallsWorld stepped = mixed(BASE, false, 0);
        stepped.set(BASE.east().south(), stone());
        stepped.set(BASE.east().south().down(), water(3));
        assertLegacy(stepped, stepped.bee(1D, MIXED_FEET, false));
    }

    @Test public void ffdStorageInTheFallOrWallStencilVetoesReplacement() {
        FallsWorld world = mixed(BASE, false, 0);
        world.enableStorage();
        BlockPos fall = BASE.east();
        BlockPos[] positions = {fall, fall.up(), fall.north(), fall.south().up(), fall.south().down()};
        for (int i = 0; i < positions.length; i++) {
            BlockPos pos = positions[i];
            IBlockState stored = i % 2 == 0 ? water(3) : Blocks.LAVA.getDefaultState();
            FFDStoredFluidStates.put(world.storage, pos, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, pos));
                assertLegacy(world, world.bee(1D, MIXED_FEET, false));
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, pos));
            } finally {
                FFDStoredFluidStates.remove(world, pos);
            }
        }
    }

    @Test public void anUnknownUpperWallStateOrLegacyMaterialHookKeepsForgeInCharge() {
        FallsWorld unknown = mixed(BASE, false, 0);
        unknown.set(BASE.east().south().up(), Blocks.GLASS.getDefaultState());
        assertLegacy(unknown, unknown.bee(1D, MIXED_FEET, false));
        FallsWorld hooked = mixed(BASE, false, 0);
        WaterHook hook = new WaterHook();
        hooked.set(BASE, hook.getDefaultState());
        assertLegacy(hooked, hooked.bee(1D, MIXED_FEET, false));
        assertEquals(2, hook.hits);
    }

    @Test public void clientAndUnloadedHaloDoNotTryTheReplacement() {
        FallsWorld client = mixed(BASE, true, 0);
        assertLegacy(client, client.bee(1D, MIXED_FEET, false));
        FallsWorld edge = mixed(new BlockPos(16, 64, 8), false, 0);
        assertFalse(edge.isBlockLoaded(edge.origin.west(), false));
        TestBee bee = edge.bee(1D, MIXED_FEET, false);
        edge.readsBeforeQuery = 0;
        assertTrue(bee.handleWaterMovement());
        assertEquals(0, edge.readsBeforeQuery);
        assertLegacy(edge, edge.bee(1D, MIXED_FEET, false));
    }

    @Test public void failedNativeRefreshCannotApplyTheVerticalKickOrLeaveItSuppressed() {
        FallsWorld world = mixed(BASE, false, 0);
        TestBee bee = world.bee(1D, MIXED_FEET, false);
        bee.motionY = -0.03D;
        world.failure = new IllegalStateException("native water refresh failed");
        assertSame(world.failure, assertThrows(IllegalStateException.class, bee::handleWaterMovement));
        assertTrue(bee.isPushedByWater());
        assertEquals(1, world.queries);
        assertMotion(bee, 0D, -0.03D, 0D);
    }

    private static FallsWorld mixed(BlockPos origin, boolean remote, int wallY) {
        FallsWorld world = new FallsWorld(origin, remote);
        world.set(origin, water(6));
        world.set(origin.west(), source()); // balances the falling east neighbor's own height
        world.set(origin.north(), water(7)); // west contributes north
        world.set(origin.east(), water(12));
        world.set(origin.east(2), water(7)); // east contributes east before wall turns the flow down
        world.set(origin.east().north().up(wallY), stone());
        return world;
    }

    private static FallsWorld single(int level) {
        FallsWorld world = new FallsWorld(BASE, false);
        world.set(BASE, water(level));
        world.set(BASE.north(), stone());
        return world;
    }

    private static Vec3d mixedKick() {
        // Fixed 26.3 bytecode: source and LEVEL>=8 share own height 8F/9F; a wall
        // turns the east unit vector into normalize(1,-6,0). Only the north cell
        // is shallow in scan order, so normalize the sum (1/sqrt(37), -6/sqrt(37), -depth).
        double depth = SHALLOW_FACE - MIXED_FEET;
        double scale = KICK / Math.sqrt(1D + depth * depth);
        return new Vec3d(scale / Math.sqrt(37D), -6D * scale / Math.sqrt(37D), -depth * scale);
    }

    private static IBlockState stone() { return Blocks.STONE.getDefaultState(); }

    private static IBlockState source() { return Blocks.WATER.getDefaultState(); }

    private static IBlockState water(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static AxisAlignedBB legacyBox(EntityBee bee) {
        return bee.getEntityBoundingBox().grow(0D, -(double) 0.4F, 0D).shrink(0.001D);
    }

    private static void prepareTransition(TestBee bee) {
        bee.enableSplash();
        bee.setFire(2);
        assertTrue(bee.isBurning());
        bee.fallDistance = 3F;
        bee.motionX = 0.02D;
        bee.motionY = -0.03D;
        bee.motionZ = 0.04D;
    }

    private static void assertWetTransition(FallsWorld world, TestBee bee, int queries) {
        assertTrue(bee.isInWater());
        assertEquals(queries, world.queries);
        assertEquals(1, bee.splashes);
        assertEquals(-0.03D, bee.splashMotionY, 0D);
        assertFalse(bee.isBurning());
        assertEquals(0F, bee.fallDistance, 0F);
    }

    private static void assertLegacy(FallsWorld world, TestBee bee) {
        EntityBee stock = world.stock(bee);
        int queries = world.queries;
        assertTrue(stock.handleWaterMovement());
        assertTrue(bee.handleWaterMovement());
        assertEquals(queries + 2, world.queries);
        assertMotion(bee, stock.motionX, stock.motionY, stock.motionZ);
    }

    private static void assertMotion(EntityBee bee, double x, double y, double z) {
        assertEquals("motionY", y, bee.motionY, 1.0E-12D);
        assertEquals("motionX", x, bee.motionX, 1.0E-12D);
        assertEquals("motionZ", z, bee.motionZ, 1.0E-12D);
    }

    private static final class TestBee extends EntityResourcefulBee {
        boolean pushable = true;
        int splashes;
        double splashMotionY;

        TestBee(World world) { super(world, coal); }
        void enableSplash() { firstUpdate = false; }
        void inWaterBeforeTest() { inWater = true; }
        @Override public boolean isPushedByWater() { return pushable && super.isPushedByWater(); }
        @Override protected void doWaterSplashEffect() { splashes++; splashMotionY = motionY; }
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

    private static final class FallsWorld extends World {
        final BlockPos origin;
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        int queries, readsBeforeQuery;
        Chunk storage;
        RuntimeException failure;

        FallsWorld(BlockPos origin, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "wall-waterfall"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            this.origin = origin;
        }

        void set(BlockPos pos, IBlockState state) { states.put(pos, state); }

        TestBee bee(double x, double feet, boolean child) {
            TestBee bee = new TestBee(this);
            if (child) bee.setGrowingAge(-24000);
            bee.setPosition(origin.getX() + x, feet, origin.getZ() + 0.5D);
            return bee;
        }

        EntityBee stock(TestBee bee) {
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
            return state != null ? state : (pos.getY() == origin.getY() - 1 ? stone() : Blocks.AIR.getDefaultState());
        }
        void enableStorage() {
            storage = new Chunk(this, origin.getX() >> 4, origin.getZ() >> 4) {
                @Override public IBlockState getBlockState(BlockPos pos) { return FallsWorld.this.getBlockState(pos); }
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
