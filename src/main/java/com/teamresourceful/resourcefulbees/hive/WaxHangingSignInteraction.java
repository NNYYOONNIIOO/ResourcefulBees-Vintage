package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.item.ItemWaxedHangingSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBucket;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.FFDCompat;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.block.BlockHangingSign;
import xy177.farmersfuturedelight.common.item.ItemHangingSign;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class WaxHangingSignInteraction {
    enum Applicator { WAX, GLOW, INK, DYE }

    private WaxHangingSignInteraction() {}

    static boolean shouldPass(ItemStack held, boolean chainFace) {
        Item item = held.getItem();
        return item instanceof ItemBucket || chainFace && (item instanceof ItemWaxedHangingSign || item instanceof ItemHangingSign);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void useHangingSign(PlayerInteractEvent.RightClickBlock event) {
        World world = event.getWorld();
        BlockPos pos = event.getPos();
        IBlockState state = world.getBlockState(pos);
        ItemStack held = event.getItemStack();
        if (state.getBlock() instanceof BlockHangingSign && held.getItem() instanceof ItemWaxedHangingSign) {
            // FFD's own onBlockActivated recognizes only its final ItemHangingSign class.
            BlockHangingSign nativeSign = (BlockHangingSign) state.getBlock();
            EnumFacing face = event.getFace();
            if (face != null && (nativeSign.isWall() ? face.getAxis() != nativeSign.facing(state).getAxis() : face == EnumFacing.DOWN)) {
                event.setUseBlock(Event.Result.DENY);
            }
            return;
        }
        if (!(state.getBlock() instanceof BlockWaxedHangingSign)) return;
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof BlockWaxedHangingSign.Tile)) return;

        Applicator applicator = applicator(held);
        EnumDyeColor dye = applicator == Applicator.DYE ? dyeColor(held) : null;
        if (applicator == Applicator.DYE && dye == null) return;

        // FFD's generic sign event would always use the front for a foreign hanging block.
        // Intercept just these two blocks and use the same stored text, but the actual side.
        boolean denied = event.getUseBlock() == Event.Result.DENY || event.getUseItem() == Event.Result.DENY;
        event.setCanceled(true);
        event.setCancellationResult(EnumActionResult.SUCCESS);
        EntityPlayer player = event.getEntityPlayer();
        if (world.isRemote || denied
                || !player.capabilities.allowEdit || !player.canPlayerEdit(pos, event.getFace(), held)
                || !world.isBlockModifiable(player, pos)) return;
        BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) tile;
        boolean back = ((BlockWaxedHangingSign) state.getBlock()).isBackSide(state, pos, player.posX, player.posZ);
        SoundEvent sound = apply(sign, back, applicator, dye);
        if (sound != null) {
            world.notifyBlockUpdate(pos, state, state, 3);
            world.playSound(null, pos, sound, SoundCategory.BLOCKS, 1F, 1F);
            if (!player.capabilities.isCreativeMode && sound != FFDSounds.SIGN_WAXED_INTERACT_FAIL) held.shrink(1);
        }
    }

    private static Applicator applicator(ItemStack held) {
        if (FFDCompat.isCompatibleHoneycomb(held)) return Applicator.WAX;
        if (FFDCompat.isCompatibleGlowInkSac(held)) return Applicator.GLOW;
        if (held.getItem() == Items.DYE && held.getMetadata() == EnumDyeColor.BLACK.getDyeDamage()) return Applicator.INK;
        return Applicator.DYE;
    }

    static SoundEvent apply(BlockWaxedHangingSign.Tile sign, boolean back, Applicator applicator, EnumDyeColor dye) {
        if (FFDSignText.isWaxed(sign)) return FFDSounds.SIGN_WAXED_INTERACT_FAIL;
        if (applicator == Applicator.WAX) return FFDSignText.setWaxed(sign, true) ? FFDSounds.HONEYCOMB_WAX_ON : null;
        ITextComponent[] lines = back ? FFDSignText.getBackText(sign) : sign.signText;
        for (ITextComponent line : lines) {
            if (line == null || line.getUnformattedText().isEmpty()) continue;
            switch (applicator) {
                case GLOW: return FFDSignText.setGlowing(sign, true, back) ? FFDSounds.GLOW_INK_SAC_USE : null;
                case INK: return FFDSignText.setGlowing(sign, false, back) ? FFDSounds.INK_SAC_USE : null;
                case DYE: return FFDSignText.applyDye(sign, dye, back) ? FFDSounds.DYE_USE : null;
                default: break;
            }
        }
        return null;
    }

    private static EnumDyeColor dyeColor(ItemStack held) {
        if (held.isEmpty()) return null;
        Item item = held.getItem();
        if (item == FFDItems.BLACK_DYE) return EnumDyeColor.BLACK;
        if (item == FFDItems.BLUE_DYE) return EnumDyeColor.BLUE;
        if (item == FFDItems.BROWN_DYE) return EnumDyeColor.BROWN;
        if (item == FFDItems.WHITE_DYE) return EnumDyeColor.WHITE;
        if (item != Items.DYE || held.getMetadata() < 0 || held.getMetadata() > 15) return null;
        EnumDyeColor color = EnumDyeColor.byDyeDamage(held.getMetadata());
        return !FFDConfig.legacyDyeCompatibility && (color == EnumDyeColor.BLUE || color == EnumDyeColor.BROWN
                || color == EnumDyeColor.WHITE) ? null : color;
    }
}
