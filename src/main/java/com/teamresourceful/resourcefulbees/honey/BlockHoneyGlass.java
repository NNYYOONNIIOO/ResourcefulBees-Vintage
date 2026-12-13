package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.BlockGlass;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.List;

/** Fixed 26.3 honey glass: collision depends on the entity, but the outline is always a cube. */
public final class BlockHoneyGlass extends BlockGlass {
    private final boolean beesPass;

    public BlockHoneyGlass(boolean beesPass) {
        super(Material.GLASS, false);
        this.beesPass = beesPass;
        setHardness(0.3F);
        setSoundType(SoundType.GLASS);
    }

    @Override
    public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB query,
                                      List<AxisAlignedBB> boxes, @Nullable Entity entity, boolean actualState) {
        if (!allowsPassage(entity)) addCollisionBoxToList(pos, query, boxes, FULL_BLOCK_AABB);
    }

    public boolean allowsPassage(@Nullable Entity entity) {
        return beesPass ? entity instanceof EntityBee : entity instanceof EntityPlayer;
    }

    @Override public PathNodeType getAiPathNodeType(IBlockState state, IBlockAccess world, BlockPos pos, @Nullable EntityLiving entity) {
        return beesPass && entity instanceof EntityBee ? PathNodeType.OPEN : PathNodeType.BLOCKED;
    }

    // Modern sturdy faces come from the full support shape, independently of occlusion.
    @Override public boolean isSideSolid(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) { return true; }

    // The reference ships no loot table for either variant, including no Silk Touch drop.
    @Override protected boolean canSilkHarvest() { return false; }

    @Override @SideOnly(Side.CLIENT) public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.TRANSLUCENT; }
}
