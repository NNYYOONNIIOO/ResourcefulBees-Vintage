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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Two real native water cells and the mapped Forge contact query, with no movement tick. */
public class BeeCrossCellWaterCurrentTest {
    private static final BlockPos FIRST = new BlockPos(8, 64, 8);
    private static final double SHALLOW_FEET = surface(6) - 0.002D;
    private static final double KICK = 0.014D;
    private static final double CUTOFF = 1.0E-5F;
    // Legacy Vec3d uses a float sqrt when normalizing the unweighted diagonal.
    private static final double LEGACY_DIAGONAL = KICK / (double) (float) Math.sqrt(2D);
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void laterDeeperCellBreaksTheLegacyCancellationWithoutDoublePushing() {
        FlowWorld world = opposing(false);
        TestBee bee = world.place(SHALLOW_FEET);
        bee.enableSplash();
        bee.fallDistance = 3F;
        bee.setFire(2);
        bee.motionX = 0.02D;
        bee.motionY = -0.03D;
        bee.motionZ = 0.04D;
        assertTrue(bee.isBurning());
        for (int i = 1; i <= 2; i++) {
            assertTrue(bee.handleWaterMovement());
            assertTrue(bee.isInWater());
            assertTrue(bee.isPushedByWater());
            assertEquals(i, world.waterQueries);
            assertEquals(1, bee.splashes);
            assertEquals(0.04D, bee.splashMotionZ, 0D);
            assertEquals(0F, bee.fallDistance, 0F);
            assertFalse(bee.isBurning());
            assertMotion(bee, 0.02D, -0.03D, 0.04D + i * KICK);
        }
    }

    @Test public void orthogonalCurrentsUseTheTwoWeightsBeforeNormalization() {
        assertMixedImpulse(5, surface(5) - SHALLOW_FEET);
    }

    @Test public void depthAtOrAboveFourTenthsUsesUnitWeight() {
        assertTrue(surface(2) - SHALLOW_FEET >= 0.4D);
        assertMixedImpulse(2, 1D);
    }

    @Test public void earlierDeeperCellCarriesItsDepthIntoTheLaterShallowCell() {
        // Flip the same north/south pair west-to-east. The donor sees deep first, then
        // shallow. Both contributions now use the deep running maximum and cancel.
        TestBee bee = opposing(true).place(SHALLOW_FEET);
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, 0D, 0D, 0D);
    }

    @Test public void sumAcrossZStraddlesThePromotedFloatCutoffBeforeNormalizing() {
        double boundaryFeet = surface(6) - Math.sqrt(CUTOFF) * 0.5D;
        double shallower = Math.nextUp(boundaryFeet), deeper = Math.nextDown(boundaryFeet);
        double shallowSum = 2D * (surface(6) - shallower), deepSum = 2D * (surface(6) - deeper);
        assertTrue(shallower + 0.001D < surface(6));
        assertTrue(shallowSum * shallowSum < CUTOFF);
        assertTrue(deepSum * deepSum > CUTOFF && deepSum * deepSum < 1.0E-5D);
        // Both cells point east. The sum crosses the threshold even though neither
        // contribution (nor their mean) does. Both positions are wet on both ends.
        FlowWorld world = coFlowing();
        TestBee deep = world.place(deeper), shallow = world.place(shallower);
        assertTrue(deep.handleWaterMovement());
        assertMotion(deep, KICK, 0D, 0D);
        assertTrue(shallow.handleWaterMovement());
        assertTrue(shallow.isInWater());
        assertMotion(shallow, 0D, 0D, 0D);
    }

    @Test public void nativeFfdBeeAndTheClientRetainTheUnweightedKick() {
        FlowWorld world = mixed(FIRST, 5, false);
        assertLegacyMotion(mixed(FIRST, 5, true), SHALLOW_FEET);
        EntityBee ffd = world.stockAt(world.place(SHALLOW_FEET));
        assertTrue(ffd.handleWaterMovement());
        assertMotion(ffd, LEGACY_DIAGONAL, 0D, -LEGACY_DIAGONAL);
    }

    @Test public void unsupportedFlowLayoutsKeepNativeBehavior() {
        assertLegacyMotion(mixed(FIRST, 5, false), surface(6) + 0.01D);
        FlowWorld falling = mixed(FIRST, 5, false);
        falling.states.put(FIRST.east(), flow(9));
        falling.states.put(FIRST.east().up(), Blocks.GLASS.getDefaultState());
        assertLegacyMotion(falling, SHALLOW_FEET);
        FlowWorld stepped = mixed(FIRST, 5, false);
        stepped.states.put(FIRST.east().north().down(), Blocks.LAVA.getDefaultState());
        assertLegacyMotion(stepped, SHALLOW_FEET);
        FlowWorld source = mixed(FIRST, 5, false);
        source.states.put(FIRST.east(), Blocks.WATER.getDefaultState());
        assertLegacyMotion(source, SHALLOW_FEET);
    }

    @Test public void unloadedDonorHaloKeepsNativeBehavior() {
        // Both scanned columns (and ceil(max)) are in chunk 1; x=15 is in chunk 0.
        FlowWorld world = mixed(new BlockPos(16, FIRST.getY(), FIRST.getZ()), 5, false);
        assertFalse(world.isBlockLoaded(world.first.west(), false));
        assertLegacyMotion(world, SHALLOW_FEET);
    }

    @Test public void anFfdLayerOnACapOrInTheLateralStencilVetoesTheReplacement() {
        FlowWorld world = mixed(FIRST, 5, false);
        world.storage = new Chunk(world, 0, 0) {
            @Override public IBlockState getBlockState(BlockPos pos) { return world.getBlockState(pos); }
        };
        BlockPos[] positions = {FIRST.east().up(), FIRST.north(), FIRST.east().north().down()};
        for (BlockPos pos : positions) {
            IBlockState stored = pos.equals(FIRST.north()) ? Blocks.LAVA.getDefaultState() : flow(3);
            FFDStoredFluidStates.put(world.storage, pos, stored);
            try {
                assertTrue(WaterloggedBlockApi.isWaterlogged(world, pos));
                assertLegacyMotion(world, SHALLOW_FEET);
                assertSame(stored, WaterloggedBlockApi.getFluidState(world, pos));
            } finally {
                FFDStoredFluidStates.remove(world, pos);
            }
        }
    }

    @Test public void nativeQueryFailureRestoresPushPredicateWithoutAddingAnImpulse() {
        FlowWorld world = mixed(FIRST, 5, false);
        TestBee bee = world.place(SHALLOW_FEET);
        bee.motionZ = 0.05D;
        world.waterFailure = new IllegalStateException("native water query failed");
        assertSame(world.waterFailure, assertThrows(IllegalStateException.class, bee::handleWaterMovement));
        assertEquals(1, world.waterQueries);
        assertTrue(bee.isPushedByWater());
        assertMotion(bee, 0D, 0D, 0.05D);
    }

    @Test public void nonPushableBeeRetainsIncomingVelocity() {
        FlowWorld world = mixed(FIRST, 5, false);
        TestBee bee = world.place(SHALLOW_FEET);
        bee.allowPush = false;
        bee.motionZ = 0.05D;
        assertTrue(bee.handleWaterMovement());
        assertEquals(1, world.waterQueries);
        assertMotion(bee, 0D, 0D, 0.05D);
    }

    private static void assertMixedImpulse(int deepLevel, double deepWeight) {
        TestBee bee = mixed(FIRST, deepLevel, false).place(SHALLOW_FEET);
        double shallowWeight = surface(6) - SHALLOW_FEET;
        double length = Math.hypot(deepWeight, shallowWeight);
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, KICK * deepWeight / length, 0D, -KICK * shallowWeight / length);
    }

    private static void assertLegacyMotion(FlowWorld world, double feet) {
        TestBee bee = world.place(feet);
        EntityBee ffd = world.stockAt(bee);
        assertTrue(ffd.handleWaterMovement());
        assertTrue(bee.handleWaterMovement());
        assertMotion(bee, ffd.motionX, ffd.motionY, ffd.motionZ);
    }

    private static void assertMotion(EntityBee bee, double x, double y, double z) {
        assertEquals("motionX", x, bee.motionX, 1.0E-12D);
        assertEquals("motionY", y, bee.motionY, 1.0E-12D);
        assertEquals("motionZ", z, bee.motionZ, 1.0E-12D);
    }

    private static FlowWorld opposing(boolean mirror) {
        // West LEVEL=6 -> north; east LEVEL=5 -> south. The exterior east/west
        // levels cancel exactly the two interior X gradients. Mirror swaps scan order.
        FlowWorld world = new FlowWorld(FIRST, true, false);
        world.flow(mirror ? 1 : 0, 0, 6);
        world.flow(mirror ? 0 : 1, 0, 5);
        world.flow(mirror ? 2 : -1, 0, 5);
        world.flow(mirror ? -1 : 2, 0, 6);
        world.flow(mirror ? 1 : 0, -1, 7);
        world.flow(mirror ? 0 : 1, 1, 6);
        return world;
    }

    private static FlowWorld mixed(BlockPos first, int deepLevel, boolean remote) {
        // West LEVEL=6 -> north; east -> east (no Z gradient at the east cell).
        FlowWorld world = new FlowWorld(first, true, remote);
        world.flow(0, 0, 6);
        world.flow(1, 0, deepLevel);
        world.flow(-1, 0, deepLevel);
        world.flow(0, -1, 7);
        world.flow(2, 0, 7);
        return world;
    }

    private static FlowWorld coFlowing() {
        FlowWorld world = new FlowWorld(FIRST, false, false);
        for (int z = 0; z <= 1; z++) {
            world.flow(-1, z, 5);
            world.flow(0, z, 6);
            world.flow(1, z, 7);
        }
        return world;
    }

    private static double surface(int level) {
        return FIRST.getY() + (double) ((8 - level) / 9F);
    }

    private static IBlockState flow(int level) {
        return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
    }

    private static final class TestBee extends EntityResourcefulBee {
        boolean allowPush = true;
        int splashes;
        double splashMotionZ;

        TestBee(World world) { super(world, coal); }
        void enableSplash() { firstUpdate = false; }
        @Override public boolean isPushedByWater() { return allowPush && super.isPushedByWater(); }
        @Override protected void doWaterSplashEffect() { splashes++; splashMotionZ = motionZ; }
    }

    private static final class FlowWorld extends World {
        final BlockPos first;
        final boolean acrossX;
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        int waterQueries;
        RuntimeException waterFailure;
        Chunk storage;

        FlowWorld(BlockPos first, boolean acrossX, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "cross-cell-water"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            this.first = first;
            this.acrossX = acrossX;
        }

        void flow(int x, int z, int level) { states.put(first.add(x, 0, z), BeeCrossCellWaterCurrentTest.flow(level)); }

        TestBee place(double feet) {
            TestBee bee = new TestBee(this);
            bee.setPosition(first.getX() + (acrossX ? 1D : 0.5D), feet, first.getZ() + (acrossX ? 0.5D : 1D));
            AxisAlignedBB box = bee.getEntityBoundingBox().shrink(0.001D);
            assertEquals(first.getX(), Math.floor(box.minX), 0D);
            assertEquals(first.getX() + (acrossX ? 2 : 1), Math.ceil(box.maxX), 0D);
            assertEquals(first.getZ(), Math.floor(box.minZ), 0D);
            assertEquals(first.getZ() + (acrossX ? 1 : 2), Math.ceil(box.maxZ), 0D);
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
                waterQueries++;
                if (waterFailure != null) throw waterFailure;
            }
            return super.handleMaterialAcceleration(box, material, entity);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            IBlockState state = states.get(pos);
            return state != null ? state : (pos.getY() == first.getY() - 1 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override public Chunk getChunkFromBlockCoords(BlockPos pos) {
            if (storage == null || !isBlockLoaded(pos, false)) throw new AssertionError("unexpected chunk request: " + pos);
            return storage;
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return x == (first.getX() >> 4) && z == (first.getZ() >> 4);
        }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
