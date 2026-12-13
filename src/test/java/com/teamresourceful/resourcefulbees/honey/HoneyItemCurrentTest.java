package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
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
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.core.FFDGameplayHooks;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.*;

/** In-memory block views and individual motion phases; no Forge or Minecraft launcher. */
public final class HoneyItemCurrentTest {
    private static final BlockPos AT = new BlockPos(8, 64, 7);
    private static final double CURRENT = .0115D;
    private static final double EPS = 2E-9;
    private static final int TICKS = 14;
    private static int fixtureFluidId;

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void layerSlopeUsesTheOwnHeightOfAFedThinNeighbor() {
        for (BlockHoneyLiquid honey : new BlockHoneyLiquid[] {
                honey("ordinary", LegacyColor.WHITE, true, true, 1450),
                honey("rainbow", LegacyColor.RAINBOW, true, true, 1450),
                honey("custom_no_swim", LegacyColor.solid(0x783cca), false, true, 1560)}) {
            Grid world = stream(honey);
            assertEquals("Forge promotes the east neighbor to an effective source", Vec3d.ZERO, honey.getFlowVector(world, AT));
            assertFlow(world, item(world, .5, .5, .5), CURRENT, 0D);
            // Also require the corrected X/Z ratio, not just a fallback push toward east.
            world.put(AT.north(), level(honey, 0));
            assertFlow(world, item(world, .5, .5, .5), 2 * CURRENT / Math.sqrt(5), CURRENT / Math.sqrt(5));
        }
    }

    @Test public void keepsLegacySamplingAtEdgesForOtherActorsAndForExcludedGeometry() {
        BlockHoneyLiquid honey = honey("ordinary", LegacyColor.WHITE, true, true, 1450);
        Grid world = stream(honey);
        assertFlow(world, item(world, .5, .5, .04), 0D, 0D); // inset box spans two Z cells
        EntityXPOrb orb = new EntityXPOrb(world);
        orb.setPosition(AT.getX() + .5, AT.getY() + .5, AT.getZ() + .5);
        assertFlow(world, orb, 0D, 0D);
        assertFlow(world, item(world, .5, .70, .5), 0D, 0D); // honey block, but above surface

        EntityItem item = item(world, .5, .5, .5);
        HoneyCurrentHooks.applyHoneyCurrent(world, item.getEntityBoundingBox().grow(0, 1, 0), Material.WATER, item);
        assertEquals(0D, item.motionX, 0D); // not a normal contact query
        assertNoExtraFlow(world, item, Material.LAVA);
        EntityItem optedOut = new EntityItem(world) {
            @Override public boolean isPushedByWater() { return false; }
        };
        optedOut.setPosition(item.posX, item.posY, item.posZ);
        assertFlow(world, optedOut, 0D, 0D);
        world.borderLoaded = false;
        world.checkBorderReads = true;
        assertFlow(world, item(world, .5, .5, .5), 0D, 0D);
        Grid noPush = stream(honey("no_push", LegacyColor.WHITE, true, false, 1450));
        assertFlow(noPush, item(noPush, .5, .5, .5), 0D, 0D);

        // Each of these keeps Forge's old vector, not just its presence or absence.
        for (IBlockState barrier : new IBlockState[] {Blocks.STONE.getDefaultState(), Blocks.WATER.getDefaultState(),
                Blocks.LAVA.getDefaultState(), level(honey("other_honey", LegacyColor.RAINBOW, true, true, 1450), 3)}) {
            Grid mixed = stream(honey);
            mixed.put(AT.north(), barrier);
            assertLegacyFlow(mixed, honey);
        }
        Grid flatStream = stream(honey);
        flatStream.put(AT.east().up(), Blocks.AIR.getDefaultState());
        assertLegacyFlow(flatStream, honey);
        Grid step = stream(honey);
        step.put(AT.north().down(), level(honey, 0));
        assertLegacyFlow(step, honey);
        Grid fedSample = stream(honey);
        fedSample.put(AT.up(), level(honey, 0));
        assertLegacyFlow(fedSample, honey);
        BlockHoneyLiquid negative = honey("negative_density", LegacyColor.WHITE, true, true, -10);
        assertLegacyFlow(stream(negative), negative);
    }

    @Test public void keepsNativeWaterLavaAirAndFfdContainedWater() {
        for (Material material : new Material[] {Material.WATER, Material.LAVA, Material.AIR}) {
            Grid world = new Grid();
            if (material == Material.WATER) {
                world.put(AT, Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 2));
                world.put(AT.east(), Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 4));
            } else if (material == Material.LAVA) {
                world.put(AT, Blocks.FLOWING_LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, 2));
                world.put(AT.east(), Blocks.FLOWING_LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, 4));
            }
            EntityItem item = item(world, .5, .2, .5);
            AxisAlignedBB box = item.getEntityBoundingBox();
            Material query = material == Material.AIR ? Material.WATER : material;
            assertEquals(material != Material.AIR, world.handleMaterialAcceleration(box, query, item));
            if (material == Material.WATER) assertEquals(.014D, item.motionX, 0D);
            assertNoExtraFlow(world, item, material);
            if (material != Material.WATER) assertNoExtraFlow(world, item, Material.WATER);
        }

        // The same FFD property/predicate/acceleration helpers used by transformed World,
        // without launching FML or needing a transformer to attach the property to vanilla stairs.
        BlockStairs stairs = new BlockStairs(Blocks.PLANKS.getDefaultState()) {
            @Override protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, FACING, HALF, SHAPE, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED);
            }
        };
        IBlockState wetStairs = WaterloggedBlockApi.withWaterlogged(stairs.getDefaultState(), true);
        assertNotNull(wetStairs);
        Grid world = new Grid();
        world.put(AT, wetStairs);
        world.put(AT.east(), Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 4));
        world.put(AT.west(), level(honey("neighbor", LegacyColor.WHITE, true, true, 1450), 0));
        EntityItem item = item(world, .5, .2, .5);
        assertSame(FluidRegistry.WATER, WaterloggedBlockApi.getContainedFluid(world, AT));
        assertEquals(Boolean.TRUE, FFDGameplayHooks.isEntityInsideWaterloggedMaterial(null, wetStairs, world, AT, Material.WATER));
        Vec3d nativeFlow = FFDGameplayHooks.modifyWaterloggedAcceleration(stairs, world, AT, item, Vec3d.ZERO, Material.WATER);
        item.motionX = nativeFlow.normalize().scale(.014D).x;
        assertEquals(.014D, item.motionX, 0D);
        assertNoExtraFlow(world, item, Material.WATER);
    }

    @Test public void laterTickMatchesTheOwnHeightReference() {
        double x = .84D, y = .50D, vx = .02D, vy = 0D;
        for (Step step : trajectory()) {
            // Both sample positions have eastward flow in 26.3: A sees thinner B, and the
            // opposite gradients at B both point east when C contributes its own 4/9 height.
            double dx = (vx + CURRENT) * .99F;
            double dy = vy + .0005F;
            x += dx;
            y += dy;
            vx = dx * .15F * .98F + CURRENT;
            vy = dy * .98F;
            assertArrayEquals("tick " + step.tick, new double[] {x, y, dx, vx, vy}, step.motion, EPS);
        }
    }

    /** The same fixture as the unit assertion, with machine-readable rows for before/after comparison. */
    public static void main(String[] args) {
        bootstrap();
        for (Step step : trajectory()) {
            double[] m = step.motion;
            System.out.printf(Locale.ROOT, "trace %02d %.12f %.12f %.12f %.12f %.12f%n", step.tick, m[0], m[1], m[2], m[3], m[4]);
        }
    }

    private static Step[] trajectory() {
        Grid world = stream(honey("ordinary", LegacyColor.WHITE, true, true, 1450));
        // Start in the west source. Its complete first sample agrees with the archived flat-stream result.
        EntityItem item = item(world, -.16D, .50D, .5D);
        item.motionX = .02D;
        Step[] result = new Step[TICKS];
        for (int tick = 1; tick <= result.length; tick++) {
            apply(world, item);
            assertTrue("submerged at tick " + tick, HoneyItemHooks.suppressGravity(false, item));
            double dx = item.motionX;
            item.setPosition(item.posX + dx, item.posY + item.motionY, item.posZ + item.motionZ);
            HoneyHorizontalHooks.afterMove(item);
            item.motionX *= .98F;
            item.motionY *= .98F;
            item.motionZ *= .98F;
            apply(world, item);
            result[tick - 1] = new Step(tick, item.posX - AT.getX() + 1D, item.posY - AT.getY(), dx, item.motionX, item.motionY);
        }
        return result;
    }

    private static final class Step {
        final int tick;
        final double[] motion;
        Step(int tick, double... motion) { this.tick = tick; this.motion = motion; }
    }

    private static void apply(Grid world, Entity actor) {
        HoneyCurrentHooks.applyHoneyCurrent(world, actor.getEntityBoundingBox(), Material.WATER, actor);
    }

    private static void assertFlow(Grid world, Entity actor, double x, double z) {
        apply(world, actor);
        assertEquals(x, actor.motionX, EPS);
        assertEquals(0D, actor.motionY, EPS);
        assertEquals(z, actor.motionZ, EPS);
    }

    private static void assertLegacyFlow(Grid world, BlockHoneyLiquid honey) {
        EntityItem item = item(world, .5, .5, .5);
        Vec3d expected = honey.getFlowVector(world, AT).scale(CURRENT);
        apply(world, item);
        assertArrayEquals(new double[] {expected.x, expected.y, expected.z},
                new double[] {item.motionX, item.motionY, item.motionZ}, EPS);
    }

    private static void assertNoExtraFlow(Grid world, EntityItem item, Material material) {
        double[] before = {item.motionX, item.motionY, item.motionZ};
        HoneyCurrentHooks.applyHoneyCurrent(world, item.getEntityBoundingBox(), material, item);
        assertArrayEquals(before, new double[] {item.motionX, item.motionY, item.motionZ}, 0D);
    }

    private static BlockHoneyLiquid honey(String name, LegacyColor color, boolean swim, boolean push, int density) {
        ResourceLocation texture = new ResourceLocation("test", "honey");
        Fluid fluid = new Fluid("rb_item_current_" + name + "_" + fixtureFluidId++, texture, texture).setDensity(density);
        assertTrue(FluidRegistry.registerFluid(fluid));
        return new BlockHoneyLiquid(fluid, color, false, swim, true, push, false, false, false);
    }

    private static Grid stream(BlockHoneyLiquid honey) {
        Grid world = new Grid();
        world.put(AT.west(), level(honey, 0));
        world.put(AT, level(honey, 2));
        world.put(AT.east(), level(honey, 4));
        world.put(AT.east().up(), level(honey, 0));
        return world;
    }

    private static IBlockState level(BlockHoneyLiquid honey, int level) {
        return honey.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, level);
    }

    private static EntityItem item(Grid world, double x, double y, double z) {
        EntityItem item = new EntityItem(world);
        item.setPosition(AT.getX() + x, AT.getY() + y, AT.getZ() + z);
        item.setItem(new ItemStack(Items.IRON_INGOT));
        return item;
    }

    private static final class Grid extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        boolean borderLoaded = true;
        boolean checkBorderReads;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "honey-item-unit"), new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        void put(BlockPos pos, IBlockState state) { states.put(pos, state); }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (checkBorderReads && !AT.equals(pos) && !AT.up().equals(pos)) throw new AssertionError("Unchecked side read: " + pos);
            return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunk provider in unit test"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return borderLoaded; }
    }
}
