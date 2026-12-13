package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BeeSculkCursorTest {
    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
    }

    @Test public void sandstoneAndRedSandstoneOnlyAllowOrdinaryMetadataForBees() {
        for (BlockSandStone.EnumType type : BlockSandStone.EnumType.values()) {
            assertSandstone(Blocks.SANDSTONE.getDefaultState().withProperty(BlockSandStone.TYPE, type),
                    type == BlockSandStone.EnumType.DEFAULT);
        }
        for (BlockRedSandstone.EnumType type : BlockRedSandstone.EnumType.values()) {
            assertSandstone(Blocks.RED_SANDSTONE.getDefaultState().withProperty(BlockRedSandstone.TYPE, type),
                    type == BlockRedSandstone.EnumType.DEFAULT);
        }
    }

    @Test public void stoneKeepsTheNaturalVariantsOnly() {
        for (BlockStone.EnumType type : BlockStone.EnumType.values()) {
            IBlockState state = Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, type);
            assertEquals(state.toString(), type.isNatural(), BeeSculkCursor.isReplaceableSubstrate(state));
        }
    }

    private static void assertSandstone(IBlockState state, boolean eligible) {
        assertTrue("Pinned native cursor accepts " + state, SculkSpread.isReplaceableSubstrate(state));
        assertEquals(state.toString(), eligible, BeeSculkCursor.isReplaceableSubstrate(state));
    }
}
