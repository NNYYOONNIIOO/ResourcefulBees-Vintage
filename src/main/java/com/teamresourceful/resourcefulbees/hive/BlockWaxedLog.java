package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.util.EnumFacing;

public final class BlockWaxedLog extends BlockRotatedPillar {
    public BlockWaxedLog() {
        super(Material.WOOD, MapColor.WOOD);
        setDefaultState(blockState.getBaseState().withProperty(AXIS, EnumFacing.Axis.Y));
        setSoundType(SoundType.WOOD);
        setHarvestLevel("axe", 0);
    }
}
