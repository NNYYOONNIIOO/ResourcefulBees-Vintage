package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.block.CopperWeathering;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.util.function.Supplier;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class ItemWax extends LegacyNamedItem {
    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                     EnumFacing side, float x, float y, float z) {
        IBlockState source = world.getBlockState(pos);
        IBlockState waxed = WaxTransitions.waxedState(source);
        if (waxed == null) return CopperWeathering.tryWax(player, world, pos, hand, side);
        Block block = source.getBlock();
        // Upstream WaxItem does not play a wax-on sound. Keep the pre-existing 1.12 plank path as-is.
        boolean legacyPlankSound = block == Blocks.PLANKS || block == WaxContent.block("waxed_planks")
                || block == WaxContent.block("trimmed_waxed_planks");
        return applyWax(player, world, pos, hand, side, waxed, legacyPlankSound);
    }

    @SubscribeEvent
    public static void onHoneycombUse(PlayerInteractEvent.RightClickBlock event) {
        waxWithHoneycomb(event, () -> FFDItems.effectiveStack(FFDItems.HONEYCOMB));
    }

    // Resolve the ordinary honeycomb provider only on a waxable target, not on every block click.
    static void waxWithHoneycomb(PlayerInteractEvent.RightClickBlock event, Supplier<ItemStack> ordinaryHoneycomb) {
        if (event.isCanceled() || event.getUseItem() == Event.Result.DENY
                || event.getFace() == null || event.getItemStack().isEmpty()) return;
        IBlockState waxed = WaxTransitions.waxedState(event.getWorld().getBlockState(event.getPos()));
        if (waxed == null) return;
        ItemStack honeycomb = ordinaryHoneycomb.get();
        if (honeycomb.isEmpty() || !ItemStack.areItemsEqual(event.getItemStack(), honeycomb)) return;
        EnumActionResult result = applyWax(event.getEntityPlayer(), event.getWorld(), event.getPos(),
                event.getHand(), event.getFace(), waxed, true);
        event.setCancellationResult(result);
        event.setCanceled(true);
    }

    private static EnumActionResult applyWax(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                             EnumFacing side, IBlockState waxed, boolean playSound) {
        ItemStack stack = player.getHeldItem(hand);
        if (!player.canPlayerEdit(pos, side, stack)) return EnumActionResult.FAIL;
        if (!world.isRemote) {
            if (!world.setBlockState(pos, waxed, 11)) return EnumActionResult.FAIL;
            if (playSound) world.playSound(null, pos, FFDSounds.HONEYCOMB_WAX_ON, SoundCategory.BLOCKS, 1.0F, 1.0F);
            CopperWeathering.spawnWaxOnParticles(world, pos);
            player.addStat(StatList.getObjectUseStats(stack.getItem()));
            if (!player.capabilities.isCreativeMode) stack.shrink(1);
        }
        return EnumActionResult.SUCCESS;
    }
}
