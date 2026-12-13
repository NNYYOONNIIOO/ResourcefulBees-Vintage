package com.teamresourceful.resourcefulbees.flowhive;

import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidActionResult;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockFlowHive extends BlockBeeHouse {
    public BlockFlowHive() { super(5F, 6F, -1); }
    @Override public MapColor getMapColor(IBlockState state, IBlockAccess world, BlockPos pos) { return MapColor.WOOD; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileFlowHive(); }
    @Override protected ItemStack drop(@Nullable TileEntity tile) { return new ItemStack(this); }
    @Override public boolean open(World world, BlockPos pos, EntityPlayer player) { return false; }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.flowhive.tooltip.info"));
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.flowhive.tooltip.harvest"));
        // Fixed 26.3 displays 16000mb here; the actual tank holds 32000 mB on both versions.
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.flowhive.tooltip.capacity"));
    }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                               EnumFacing side, float x, float y, float z) {
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileFlowHive)) return false;
        ItemStack held = player.getHeldItem(hand);
        if (world.isRemote) {
            return held.getItem() == Items.GLASS_BOTTLE || held.getItem() == Items.BUCKET
                    || FluidUtil.getFluidHandler(held) != null;
        }
        IFluidHandler tank = ((TileFlowHive) tile).tank();
        if (held.getItem() == Items.BUCKET) {
            FluidStack batch = tank.drain(Fluid.BUCKET_VOLUME, false);
            if (batch != null && batch.tag != null && !batch.tag.hasNoTags()
                    && (batch.getFluid() == FluidRegistry.WATER || batch.getFluid() == FluidRegistry.LAVA)) {
                return fillTaggedVanillaBucket(tank, batch, player, hand, held);
            }
            if (player.capabilities.isCreativeMode) return fillCreativeBucket(tank, player, held);
        }
        return HoneyTransfers.bucket(tank, player, hand) || HoneyTransfers.bottle(tank, player, hand);
    }

    private static boolean fillTaggedVanillaBucket(IFluidHandler tank, FluidStack batch, EntityPlayer player,
                                                   EnumHand hand, ItemStack held) {
        // Forge accepts tagged water/lava in its bucket wrapper but can return EMPTY after draining.
        // The fixed donor returns a plain vanilla bucket without changing the tag on the tank remainder.
        if (batch.amount != Fluid.BUCKET_VOLUME) return false;
        ItemStack filled = new ItemStack(batch.getFluid() == FluidRegistry.WATER ? Items.WATER_BUCKET : Items.LAVA_BUCKET);
        FluidStack drained = tank.drain(batch, true);
        if (drained == null || drained.amount != Fluid.BUCKET_VOLUME) return false;

        if (player.capabilities.isCreativeMode) {
            keepCreativeBucket(player, filled);
        } else if (held.getCount() == 1) {
            player.setHeldItem(hand, filled);
        } else {
            held.shrink(1);
            if (!player.inventory.addItemStackToInventory(filled)) player.dropItem(filled, false);
        }
        player.world.playSound(null, player.getPosition(), batch.getFluid().getFillSound(batch), SoundCategory.BLOCKS, 1F, 1F);
        return true;
    }

    private static boolean fillCreativeBucket(IFluidHandler tank, EntityPlayer player, ItemStack held) {
        // Forge's creative stow helper returns the original empty bucket, losing the filled result.
        FluidActionResult transfer = FluidUtil.tryFillContainer(held, tank, Fluid.BUCKET_VOLUME, player, true);
        ItemStack filled;
        if (transfer.isSuccess()) {
            filled = transfer.getResult();
        } else {
            // Mod honey uses a dedicated bucket rather than Forge's universal bucket.
            FluidStack full = tank.drain(Fluid.BUCKET_VOLUME, false);
            if (full == null || full.amount != Fluid.BUCKET_VOLUME) return false;
            HoneyContent.Variant honey = HoneyTransfers.variant(full.getFluid());
            if (honey == null || honey.bucket() == null || tank.drain(full, true) == null) return false;
            filled = new ItemStack(honey.bucket());
            player.world.playSound(null, player.getPosition(), SoundEvents.ITEM_BUCKET_FILL, SoundCategory.BLOCKS, 1F, 1F);
        }

        keepCreativeBucket(player, filled);
        return true;
    }

    private static void keepCreativeBucket(EntityPlayer player, ItemStack filled) {
        // 26.3 keeps the held stack, adds a missing result to main inventory, and never drops overflow.
        for (ItemStack stack : player.inventory.mainInventory) {
            if (ItemStack.areItemsEqual(stack, filled) && ItemStack.areItemStackTagsEqual(stack, filled)) return;
        }
        ItemHandlerHelper.insertItemStacked(new PlayerMainInvWrapper(player.inventory), filled, false);
    }
}
