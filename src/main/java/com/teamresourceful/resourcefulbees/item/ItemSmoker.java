package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.List;

public final class ItemSmoker extends LegacyNamedItem {
    public ItemSmoker() {
        setMaxStackSize(1);
        setMaxDamage(PortConfig.smokerDurability);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flag) {
        tooltip.add(TextFormatting.GOLD + new TextComponentTranslation("item.resourcefulbees.smoker.tooltip").getUnformattedText());
        tooltip.add(TextFormatting.GOLD + new TextComponentTranslation("item.resourcefulbees.smoker.tooltip.1").getUnformattedText());
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand, EnumFacing face,
                                      float hitX, float hitY, float hitZ) {
        ItemStack stack = player.getHeldItem(hand);
        if (!world.isRemote && stack.getItemDamage() < stack.getMaxDamage()) {
            TileEntity tile = world.getTileEntity(pos);
            if (tile instanceof TileResourcefulNest) ((TileResourcefulNest) tile).smokeHive();
        }
        return EnumActionResult.PASS;
    }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        if (world instanceof WorldServer) {
            player.getHeldItem(hand).damageItem(1, player);
            Vec3d look = player.getLookVec();
            Vec3d center = player.getPositionVector().add(look);
            AxisAlignedBB area = new AxisAlignedBB(center.x, center.y, center.z, center.x, center.y, center.z).grow(2.5D);
            for (EntityBee bee : world.getEntitiesWithinAABB(EntityBee.class, area, bee -> bee.getAnger() > 0)) {
                bee.setAnger(0);
                bee.setAngerTarget(null);
                bee.setRevengeTarget(null);
                bee.setAttackTarget(null);
            }
            PortNetwork.smoker((WorldServer) world, player.posX + look.x * 2.0D,
                    player.posY + look.y * 2.0D + 1.3D, player.posZ + look.z * 2.0D);
        }
        return super.onItemRightClick(world, player, hand);
    }
}
