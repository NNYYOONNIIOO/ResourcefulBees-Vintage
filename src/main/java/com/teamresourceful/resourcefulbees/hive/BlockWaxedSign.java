package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Random;

/** Legacy sign states and text storage, with both forms dropping the standing sign's item. */
public final class BlockWaxedSign {
    private BlockWaxedSign() {}

    public static final class Standing extends BlockStandingSign {
        public Standing() { setSoundType(SoundType.WOOD); }

        @Override
        public boolean canPlaceBlockAt(World world, BlockPos pos) {
            return world.getBlockState(pos.down()).getMaterial().isSolid() && super.canPlaceBlockAt(world, pos);
        }

        @Override public Tile createNewTileEntity(World world, int meta) { return new Tile(); }
        @Override public Item getItemDropped(IBlockState state, Random random, int fortune) { return Item.getItemFromBlock(this); }
        @Override public ItemStack getItem(World world, BlockPos pos, IBlockState state) { return new ItemStack(this); }
        // A particle-only model leaves the board to the sign renderer and allows FFD's fluid quads.
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.MODEL; }
    }

    public static final class Wall extends BlockWallSign {
        private final Standing standing;

        public Wall(Standing standing) {
            this.standing = standing;
            setSoundType(SoundType.WOOD);
        }

        @Override
        public boolean canPlaceBlockOnSide(World world, BlockPos pos, EnumFacing side) {
            return side.getAxis().isHorizontal() && world.getBlockState(pos.offset(side.getOpposite())).getMaterial().isSolid()
                    && super.canPlaceBlockOnSide(world, pos, side);
        }

        @Override public Tile createNewTileEntity(World world, int meta) { return new Tile(); }
        @Override public Item getItemDropped(IBlockState state, Random random, int fortune) { return Item.getItemFromBlock(standing); }
        @Override public ItemStack getItem(World world, BlockPos pos, IBlockState state) { return new ItemStack(standing); }
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.MODEL; }
    }

    // A distinct tile type scopes the renderer without changing vanilla sign packets or other mods' signs.
    public static final class Tile extends TileEntitySign {}
}
