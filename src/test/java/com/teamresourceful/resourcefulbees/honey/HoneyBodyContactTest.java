package com.teamresourceful.resourcefulbees.honey;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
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
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.UUID;

import static org.junit.Assert.*;

/** Exercises the actual Forge water flag update, not only the honey block callback. */
public class HoneyBodyContactTest {
    private static final BlockPos AT = new BlockPos(6, 64, 6);
    private static final float LEVEL_FOUR_SURFACE = 4F / 9F;
    private static BlockHoneyLiquid honey, nonSwimmable;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        honey = honey("rb_body_test_honey", true);
        nonSwimmable = honey("rb_body_test_no_swim", false);
    }

    @Test public void playerAboveUncoveredLevelFourFlowRemainsDry() {
        Grid grid = new Grid(levelFour(honey));
        EntityPlayer player = grid.player();
        grid.place(player, .5D);
        assertDry(player);
    }

    @Test public void pigAboveUncoveredLevelFourFlowRemainsDry() {
        Grid grid = new Grid(levelFour(honey));
        EntityPig pig = new EntityPig(grid);
        grid.place(pig, .5D);
        assertDry(pig);
    }

    @Test public void insetBottomAtTheTrueSurfaceEntersButOneDoubleHigherDoesNot() {
        Grid grid = new Grid(levelFour(honey));
        EntityPlayer player = grid.player();
        double top = AT.getY() + (double) LEVEL_FOUR_SURFACE;
        double touching = top - .001D;
        grid.place(player, touching - AT.getY());
        assertEquals(top, player.getEntityBoundingBox().minY + .001D, 0D);
        assertWet(player);

        grid.place(player, Math.nextUp(touching) - AT.getY());
        assertTrue(player.getEntityBoundingBox().minY + .001D > top);
        assertDry(player);
    }

    @Test public void sourceHoneyAndNativeWaterStillSetTheNativeFlag() {
        for (IBlockState state : new IBlockState[] {honey.getDefaultState(), Blocks.WATER.getDefaultState()}) {
            Grid grid = new Grid(state);
            EntityPlayer player = grid.player();
            grid.place(player, .5D);
            assertWet(player);
        }
    }

    @Test public void swimDisabledStillDoesNotSetTheLegacyWaterFlag() {
        Grid grid = new Grid(levelFour(nonSwimmable));
        EntityPlayer player = grid.player();
        grid.place(player, .3D);
        assertDry(player);
    }

    @Test public void ffdBeeStillUsesTheSeparateLegacyWetPath() {
        Grid grid = new Grid(levelFour(honey));
        EntityBee bee = new EntityBee(grid);
        grid.place(bee, .5D);
        assertWet(bee);
    }

    @Test public void boatPassengersRemainExcludedFromTheNativeQuery() {
        Grid grid = new Grid(honey.getDefaultState());
        EntityPlayer player = grid.player();
        grid.place(player, .3D);
        assertTrue(player.startRiding(new EntityBoat(grid), true));
        assertDry(player);
    }

    @Test public void itemFullBoxPathStillUsesTheLiquidSurface() {
        Grid grid = new Grid(levelFour(honey));
        EntityItem item = new EntityItem(grid, AT.getX() + .5D, AT.getY() + .3D, AT.getZ() + .5D,
                new ItemStack(Items.IRON_INGOT));
        // EntityItem's own update sets the flag without the living wet side effects.
        assertTrue(item.handleWaterMovement());
        assertTrue(item.isInWater());
        grid.place(item, .5D);
        assertFalse(item.handleWaterMovement());
        assertFalse(item.isInWater());
    }

    private static void assertWet(Entity entity) {
        entity.fallDistance = 4F;
        entity.setFire(5);
        assertTrue(entity.handleWaterMovement());
        assertTrue(entity.isInWater());
        assertEquals(0F, entity.fallDistance, 0F);
        assertFalse(entity.isBurning());
    }

    private static void assertDry(Entity entity) {
        entity.fallDistance = 4F;
        entity.setFire(5);
        assertFalse(entity.handleWaterMovement());
        assertFalse(entity.isInWater());
        assertEquals(4F, entity.fallDistance, 0F);
        assertTrue(entity.isBurning());
    }

    private static IBlockState levelFour(BlockHoneyLiquid block) {
        return block.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 4);
    }

    private static BlockHoneyLiquid honey(String name, boolean swim) {
        ResourceLocation texture = new ResourceLocation("resourcefulbees", "honey_body_unit");
        Fluid fluid = new Fluid(name, texture, texture).setDensity(1450);
        assertTrue(FluidRegistry.registerFluid(fluid));
        return new BlockHoneyLiquid(fluid, LegacyColor.WHITE, false, swim, true, true, true, true, false);
    }

    private static final class Grid extends World {
        private final IBlockState liquid;

        Grid(IBlockState liquid) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "honey-body-unit"), new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            this.liquid = liquid;
        }

        EntityPlayer player() {
            return new EntityPlayer(this, new GameProfile(new UUID(0L, 1L), "HoneyBody")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
            };
        }

        void place(Entity entity, double offset) {
            entity.setPosition(AT.getX() + .5D, AT.getY() + offset, AT.getZ() + .5D);
        }

        @Override public BlockPos getSpawnPoint() { return AT; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return AT.equals(pos) ? liquid : Blocks.AIR.getDefaultState();
        }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunks in the grid"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
