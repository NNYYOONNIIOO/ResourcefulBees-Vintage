package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityMinecartEmpty;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BeeAirRecoveryTest {
    private static final BlockPos SOURCE = new BlockPos(8, 64, 8);
    private static final BlockPos ABOVE_SOURCE = SOURCE.up();
    private static final double MODERN_SOURCE_SURFACE = SOURCE.getY() + (double) (8F / 9F);
    private static BeeDefinition definition;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        definition = BeeDefinition.decode(BundledDefaults.load(false, false), new ResourceLocation("test", "air"),
                new JsonParser().parse("{\"resourcefulbees:rendering/v1\":{\"texture\":\"test/coal\"}}").getAsJsonObject());
    }

    @Test public void airClimbsFromNegativeThenDecrementsAgainOnImmersion() {
        TestBee bee = new TestBee();
        bee.setAir(-6);
        bee.onEntityUpdate();
        assertEquals(-2, bee.getAir());
        bee.onEntityUpdate();
        assertEquals(2, bee.getAir());
        bee.wetEye = true;
        bee.onEntityUpdate();
        assertEquals(1, bee.getAir());
    }

    @Test public void serverBaseTickCapsRecoveryButExplicitSetterIsUnchanged() {
        TestBee bee = new TestBee();
        bee.setAir(298);
        bee.onEntityUpdate();
        assertEquals(300, bee.getAir());
        bee.onEntityUpdate();
        assertEquals(300, bee.getAir());
        bee.setAir(1);
        bee.setAir(300);
        assertEquals(300, bee.getAir());
    }

    @Test public void nativeFfdBeeStillResetsToFullInOneTick() {
        EntityBee bee = new EntityBee(new AirWorld());
        bee.setAir(-6);
        bee.onEntityUpdate();
        assertEquals(300, bee.getAir());
    }

    @Test public void openSourceEyesRecoverOnlyStrictlyAboveDonorSurface() {
        SourceWorld world = new SourceWorld(Blocks.WATER.getDefaultState(), Blocks.AIR.getDefaultState());
        assertSurfaceAir("one ULP below", resourceBee(world), Math.nextDown(MODERN_SOURCE_SURFACE), 289);
        assertSurfaceAir("equal is still submerged", resourceBee(world), MODERN_SOURCE_SURFACE, 289);
        assertSurfaceAir("one ULP above", resourceBee(world), Math.nextUp(MODERN_SOURCE_SURFACE), 294);

        // Both vanilla liquid block types can represent a LEVEL=0 source in Forge.
        SourceWorld dynamic = new SourceWorld(Blocks.FLOWING_WATER.getDefaultState()
                .withProperty(BlockLiquid.LEVEL, 0), Blocks.AIR.getDefaultState());
        assertSurfaceAir("dynamic source", resourceBee(dynamic), SOURCE.getY() + 0.94D, 294);
    }

    @Test public void keepsLegacyEyesForCappedAndNonSourceWater() {
        IBlockState source = Blocks.WATER.getDefaultState();
        IBlockState flowing = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 1);
        double eyeY = SOURCE.getY() + 0.94D;
        assertSurfaceAir("solid underside", resourceBee(new SourceWorld(source, Blocks.STONE.getDefaultState())), eyeY, 289);
        assertSurfaceAir("source above source", resourceBee(new SourceWorld(source, source)), eyeY, 289);
        assertSurfaceAir("flowing water above source", resourceBee(new SourceWorld(source, flowing)), eyeY, 289);
        assertSurfaceAir("plant in the top cell", resourceBee(new SourceWorld(source, Blocks.WATERLILY.getDefaultState())), eyeY, 289);
        // Legacy eye height treats falling water as full too; it must not take the source-only correction.
        IBlockState falling = flowing.withProperty(BlockLiquid.LEVEL, 8);
        assertSurfaceAir("falling water at eye", resourceBee(new SourceWorld(falling, Blocks.AIR.getDefaultState())), eyeY, 289);
    }

    @Test public void openSourceDoesNotChangeMountedOrNativeFfdBreathing() {
        SourceWorld world = new SourceWorld(Blocks.WATER.getDefaultState(), Blocks.AIR.getDefaultState());
        double eyeY = SOURCE.getY() + 0.94D;
        EntityResourcefulBee carrier = resourceBee(world);
        assertTrue("mount a living passenger", new EntityBee(world).startRiding(carrier, true));
        assertSurfaceAir("carrying a passenger", carrier, eyeY, 289);
        assertTrue("living passenger remains mounted", carrier.isBeingRidden());

        EntityResourcefulBee rider = resourceBee(world);
        // A living mount forces a wet-eye dismount and chunk update. A stock non-boat cart
        // keeps the rider mounted without replacing the eye query or the real base tick.
        assertTrue("ride a stock cart", rider.startRiding(new EntityMinecartEmpty(world), true));
        assertSurfaceAir("riding", rider, eyeY, 289);
        assertTrue("rider remains mounted", rider.isRiding());
        assertSurfaceAir("native FFD at the same eye Y", new EntityBee(world), eyeY, 289);
    }

    private static EntityResourcefulBee resourceBee(World world) {
        return new EntityResourcefulBee(world, definition) {};
    }

    private static void assertSurfaceAir(String label, EntityLivingBase bee, double eyeY, int expectedAir) {
        // Align by eye Y: the unmodified FFD adult has a different eye height.
        bee.setPosition(SOURCE.getX() + 0.5D, eyeY - (double) bee.getEyeHeight(), SOURCE.getZ() + 0.5D);
        assertEquals(label + ": exact fixture eye Y", eyeY, bee.posY + (double) bee.getEyeHeight(), 0D);
        assertTrue(label + ": stock eye query before the base tick", bee.isInsideOfMaterial(Material.WATER));
        bee.setAir(290);
        bee.onEntityUpdate();
        assertTrue(label + ": body still wet", bee.isInWater());
        assertEquals(label + ": air after the real base tick", expectedAir, bee.getAir());
        assertTrue(label + ": stock eye query after the base tick", bee.isInsideOfMaterial(Material.WATER));
    }

    private static final class TestBee extends EntityResourcefulBee {
        boolean wetEye;
        TestBee() { super(new AirWorld(), definition); }
        @Override public boolean isInsideOfMaterial(Material material) {
            return material == Material.WATER ? wetEye : super.isInsideOfMaterial(material);
        }
    }

    private static class AirWorld extends World {
        AirWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee-air"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }

    private static final class SourceWorld extends AirWorld {
        private final IBlockState source, above;

        SourceWorld(IBlockState source, IBlockState above) {
            this.source = source;
            this.above = above;
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (SOURCE.equals(pos)) return source;
            if (ABOVE_SOURCE.equals(pos)) return above;
            return super.getBlockState(pos);
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
    }
}
