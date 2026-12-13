package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumAction;
import net.minecraft.item.Item;
import net.minecraft.item.ItemAxe;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.CopperWeathering;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

/** 26.3's explicit log transform and the axe transforms generated from the waxables map. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class WaxAxeInteraction {
    private static final int TRANSFORM_FLAGS = 11;

    private WaxAxeInteraction() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onAxeUse(PlayerInteractEvent.RightClickBlock event) {
        Event.Result useItem = event.getUseItem();
        if (event.isCanceled() || useItem == Event.Result.DENY || event.getFace() == null) return;
        ItemStack axe = event.getItemStack();
        Item item = axe.getItem();
        if (!(item instanceof ItemAxe)) return;

        World world = event.getWorld();
        BlockPos pos = event.getPos();
        IBlockState source = world.getBlockState(pos);
        boolean stripLog = source.getBlock() == WaxContent.block("waxed_log");
        Block replacement = stripLog ? WaxContent.block("stripped_waxed_log") : WaxTransitions.unwaxedBlock(source.getBlock());
        if (replacement == null) return;

        EntityPlayer player = event.getEntityPlayer();
        EnumHand hand = event.getHand();
        if (player.isSpectator() || (useItem != Event.Result.ALLOW && player.getCooldownTracker().hasCooldown(item))) return;
        // Adventure checks CanPlaceOn against the clicked block, not its adjacent placement space.
        if (!player.capabilities.allowEdit && !axe.canPlaceOn(source.getBlock())) return;
        if (!world.isBlockModifiable(player, pos)) return;
        // The main hand yields to a blocking offhand item unless secondary use (sneak) is active.
        ItemStack offhand = player.getHeldItemOffhand();
        if (hand == EnumHand.MAIN_HAND && !player.isSneaking() && !offhand.isEmpty()
                && offhand.getItemUseAction() == EnumAction.BLOCK) return;

        EnumActionResult result = EnumActionResult.SUCCESS;
        if (!world.isRemote) {
            IBlockState target = replacement.getDefaultState();
            if (stripLog) {
                target = target.withProperty(BlockRotatedPillar.AXIS, source.getValue(BlockRotatedPillar.AXIS));
            } else if (replacement == Blocks.WOODEN_PRESSURE_PLATE && !replacement.canPlaceBlockAt(world, pos)) {
                // The modern neighbor pass yields air if the pressure plate cannot survive.
                target = Blocks.AIR.getDefaultState();
            }
            // No source properties are copied for wax-off. 1.12 stairs/fences resolve neighbor shape via actual state.
            result = replaceBlock(event, target);
            if (result == EnumActionResult.PASS) return;
            if (result == EnumActionResult.SUCCESS) {
                damageAxe(axe, player, hand);
                player.addStat(StatList.getObjectUseStats(item));
                // No predicted sound: broadcast once to everyone, including the initiating player.
                world.playSound(null, pos, stripLog ? FFDSounds.AXE_STRIP : FFDSounds.AXE_WAX_OFF,
                        SoundCategory.BLOCKS, 1.0F, 1.0F);
                if (!stripLog) {
                    if (WaterloggedBlockApi.hasUniversalWaterloggedProperty(source)
                            && source.getValue(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED)) {
                        // Also clear FFD's optional per-position fluid record; don't release water on wax-off.
                        WaterloggedBlockApi.recordContainedFluid(world, pos, null);
                    }
                    // Use the pinned FFD copper path's legacy effect, not the unsupported 26.3 event 3004.
                    CopperWeathering.spawnBlockParticles(world, pos, source);
                }
            }
        }
        event.setCancellationResult(result);
        event.setCanceled(true);
    }

    private static EnumActionResult replaceBlock(PlayerInteractEvent.RightClickBlock event, IBlockState target) {
        // RightClickBlock is before Forge's item-use snapshot handling. Preserve the usual placement veto.
        World world = event.getWorld();
        if (world.captureBlockSnapshots || world.restoringBlockSnapshots) return EnumActionResult.PASS;
        BlockPos pos = event.getPos();
        int start = world.capturedBlockSnapshots.size();
        world.captureBlockSnapshots = true;
        try {
            if (!world.setBlockState(pos, target, TRANSFORM_FLAGS)) return EnumActionResult.PASS;
        } finally {
            world.captureBlockSnapshots = false;
        }
        BlockSnapshot snapshot = world.capturedBlockSnapshots.remove(start);
        if (ForgeEventFactory.onPlayerBlockPlace(event.getEntityPlayer(), snapshot, event.getFace(), event.getHand()).isCanceled()) {
            world.restoringBlockSnapshots = true;
            try {
                snapshot.restore(true, false);
            } finally {
                world.restoringBlockSnapshots = false;
            }
            return EnumActionResult.FAIL;
        }
        world.markAndNotifyBlock(pos, null, snapshot.getReplacedBlock(), world.getBlockState(pos), snapshot.getFlag());
        return EnumActionResult.SUCCESS;
    }

    private static void damageAxe(ItemStack axe, EntityPlayer player, EnumHand hand) {
        if (player.capabilities.isCreativeMode || !axe.isItemStackDamageable()) return;
        ItemStack before = axe.copy();
        // Use vanilla's Unbreaking and durability criterion, but break at >= max as in 26.3, not > max.
        axe.attemptDamageItem(1, player.getRNG(), player instanceof EntityPlayerMP ? (EntityPlayerMP) player : null);
        int damage = axe.getItemDamage();
        if (damage > before.getItemDamage() && damage >= axe.getMaxDamage()) {
            player.renderBrokenItemStack(axe);
            player.addStat(StatList.getObjectBreakStats(before.getItem()));
            axe.setItemDamage(0);
            axe.shrink(1);
            if (axe.isEmpty()) ForgeEventFactory.onPlayerDestroyItem(player, before, hand);
        }
    }
}
