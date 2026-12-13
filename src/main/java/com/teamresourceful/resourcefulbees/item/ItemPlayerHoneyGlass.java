package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyGlass;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** The player-pass variant has an empty shape in a player placement context, not in generic queries. */
public final class ItemPlayerHoneyGlass extends ItemBlock {
    public ItemPlayerHoneyGlass(BlockHoneyGlass block) { super(block); }

    @Override public boolean canPlaceBlockOnSide(World world, BlockPos pos, EnumFacing face, EntityPlayer player, ItemStack stack) {
        if (world.getBlockState(pos).getBlock() == Blocks.SNOW_LAYER && Blocks.SNOW_LAYER.isReplaceable(world, pos)) {
            face = EnumFacing.UP;
        } else if (!world.getBlockState(pos).getBlock().isReplaceable(world, pos)) {
            pos = pos.offset(face);
        }
        return world.mayPlace(block, pos, ((BlockHoneyGlass) block).allowsPassage(player), face, player);
    }

    @Override public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos clicked, EnumHand hand,
                                                 EnumFacing face, float hitX, float hitY, float hitZ) {
        BlockPos target = world.getBlockState(clicked).getBlock().isReplaceable(world, clicked) ? clicked : clicked.offset(face);
        ItemStack held = player.getHeldItem(hand);
        if (held.isEmpty() || !player.canPlayerEdit(target, face, held) || !world.mayPlace(block, target, true, face, player)) {
            return EnumActionResult.FAIL;
        }
        IBlockState state = block.getStateForPlacement(world, target, face, hitX, hitY, hitZ, getMetadata(held.getMetadata()), player, hand);
        if (placeBlockAt(held, player, world, target, face, hitX, hitY, hitZ, state)) {
            IBlockState placed = world.getBlockState(target);
            SoundType sound = placed.getBlock().getSoundType(placed, world, target, player);
            world.playSound(player, target, sound.getPlaceSound(), SoundCategory.BLOCKS, (sound.getVolume() + 1) * 0.5F, sound.getPitch() * 0.8F);
            held.shrink(1);
        }
        // As with ItemBlock, Forge's outer placement transaction handles vetoes/rollback.
        return EnumActionResult.SUCCESS;
    }
}
