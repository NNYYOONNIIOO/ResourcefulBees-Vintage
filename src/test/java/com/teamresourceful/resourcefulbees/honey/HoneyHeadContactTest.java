package com.teamresourceful.resourcefulbees.honey;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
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
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class HoneyHeadContactTest {
    // A large coordinate also exercises the float height added to a double world coordinate.
    private static final BlockPos AT = new BlockPos(2, 191, -3);

    private static BlockHoneyLiquid source, otherHoney, noDrownHoney;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        source = block("rb_head_test_source", true);
        otherHoney = block("rb_head_test_other", true);
        noDrownHoney = block("rb_head_test_no_drown", false);
    }

    @Test public void eyesAboveAnExposedSourceAreDry() {
        assertFalse("eyes +0.95 above an exposed source", new Grid().eyesWetAt(.95D));
    }

    @Test public void eyesAtOrBelowTheExposedSourceSurfaceAreWet() {
        Grid grid = new Grid();
        assertTrue("eyes below the source surface", grid.eyesWetAt(.80D));
        assertTrue("26.3 includes equality at the source surface", grid.eyesWetAt(8F / 9F));
        assertFalse("just above the source surface", grid.eyesWetAt(Math.nextUp(AT.getY() + (double) (8F / 9F)) - AT.getY()));
    }

    @Test public void sameHoneyAboveOrASturdyRoofFillsTheHeadSpace() {
        Grid grid = new Grid();
        grid.put(AT.up(), source.getDefaultState());
        assertTrue("same honey above", grid.eyesWetAt(.95D));
        grid.put(AT.up(), Blocks.STONE.getDefaultState());
        assertTrue("sturdy DOWN face over a source", grid.eyesWetAt(.95D));
    }

    @Test public void aDifferentHoneyOrNonSturdyRoofDoesNotFillTheHeadSpace() {
        Grid grid = new Grid();
        grid.put(AT.up(), otherHoney.getDefaultState());
        assertFalse("different honey above", grid.eyesWetAt(.95D));
        grid.put(AT.up(), Blocks.WEB.getDefaultState());
        assertFalse("no sturdy DOWN face", grid.eyesWetAt(.95D));
    }

    @Test public void aSturdyRoofDoesNotFillFlowingHoney() {
        Grid grid = new Grid();
        grid.put(AT, source.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 4));
        grid.put(AT.up(), Blocks.STONE.getDefaultState());
        assertTrue("eyes below level 4 honey", grid.eyesWetAt(.40D));
        assertFalse("eyes above level 4 honey under a roof", grid.eyesWetAt(.50D));
    }

    @Test public void nonDrowningHoneyAndVanillaWaterRetainTheirOwnHeadResults() {
        Grid grid = new Grid();
        grid.put(AT, noDrownHoney.getDefaultState());
        grid.put(AT.up(), Blocks.STONE.getDefaultState());
        assertFalse("canDrownIn=false", grid.eyesWetAt(.80D));
        grid.put(AT, Blocks.WATER.getDefaultState());
        assertTrue("native Forge source water", grid.eyesWetAt(.95D));
        assertFalse("not a lava query", grid.player.isInsideOfMaterial(Material.LAVA));
    }

    private static BlockHoneyLiquid block(String name, boolean drown) {
        ResourceLocation texture = new ResourceLocation("resourcefulbees", "honey_head_unit");
        Fluid fluid = new Fluid(name, texture, texture);
        assertTrue("register distinct unit fluid " + name, FluidRegistry.registerFluid(fluid));
        return new BlockHoneyLiquid(fluid, LegacyColor.WHITE, false, true, drown, false, false, false, false);
    }

    private static final class Grid extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final EntityPlayer player;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "honey-head-unit"), new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            put(AT, source.getDefaultState());
            player = new EntityPlayer(this, new GameProfile(new UUID(0L, 1L), "HoneyHead")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
            };
        }

        boolean eyesWetAt(double height) {
            player.setPosition(AT.getX() + .5D, AT.getY() + height - player.getEyeHeight(), AT.getZ() + .5D);
            return player.isInsideOfMaterial(Material.WATER);
        }

        void put(BlockPos pos, IBlockState state) { states.put(pos, state); }
        @Override public BlockPos getSpawnPoint() { return AT; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunks in the grid"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
