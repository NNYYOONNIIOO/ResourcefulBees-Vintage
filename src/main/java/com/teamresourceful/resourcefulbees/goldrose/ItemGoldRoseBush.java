package com.teamresourceful.resourcefulbees.goldrose;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** A legacy two-block item: both writes participate in Forge's normal item placement snapshots. */
final class ItemGoldRoseBush extends ItemBlock {
    private final BlockGoldRoseBush bush;

    ItemGoldRoseBush(BlockGoldRoseBush bush) {
        super(bush);
        this.bush = bush;
    }

    @Override
    public boolean placeBlockAt(ItemStack stack, EntityPlayer player, World world, BlockPos pos, EnumFacing side,
                                float hitX, float hitY, float hitZ, IBlockState state) {
        if (!bush.canPlaceBlockAt(world, pos)) return false;
        BlockPos upper = pos.up();
        IBlockState replaced = world.getBlockState(upper);
        // The lower write notifies neighbors. If the upper still contains e.g. tall grass, its
        // removal would notify the lower before the pair has formed and uproot the new bush.
        if (!world.setBlockState(upper, bush.upperState(), 2 | 16)) return false;
        if (super.placeBlockAt(stack, player, world, pos, side, hitX, hitY, hitZ, state)) return true;
        world.setBlockState(upper, replaced, 2 | 16);
        return false;
    }
}
