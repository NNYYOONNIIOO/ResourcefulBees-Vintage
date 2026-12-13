package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import javax.annotation.Nullable;
import java.util.UUID;

public final class ItemHoneyDipper extends Item {
    private static final String SELECTED = "DipperBee";
    private static final String MESSAGE = "items.resourcefulbees.honey_dipper.";

    public ItemHoneyDipper() { setMaxStackSize(1); }

    @Override public String getItemStackDisplayName(ItemStack stack) {
        return new TextComponentTranslation("item.resourcefulbees.honey_dipper").getUnformattedText();
    }

    @Override public boolean doesSneakBypassUse(ItemStack stack, IBlockAccess world, BlockPos pos, EntityPlayer player) {
        return world.getBlockState(pos).getBlock() instanceof BlockHoneyPot;
    }

    @Override public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer player, EntityLivingBase target, EnumHand hand) {
        if (!target.isEntityAlive() || !(player.world instanceof WorldServer) || player.world != target.world) return false;
        EntityBee selected = getSelected((WorldServer) player.world, stack);
        if (selected instanceof EntityResourcefulBee && ((EntityResourcefulBee) selected).trySetDipperEntityFlower(target)) {
            clearBee(stack);
            player.setHeldItem(hand, stack); // Forge passes a creative copy.
            player.sendMessage(beeMessage("flower_set", selected, target.getPosition()));
            return true;
        }
        if (!(target instanceof EntityBee) || selected != null) return false;
        DipperLogistics.clear(stack);
        NBTTagCompound tag = stack.hasTagCompound() ? stack.getTagCompound() : new NBTTagCompound();
        tag.setUniqueId(SELECTED, target.getUniqueID());
        stack.setTagCompound(tag);
        player.setHeldItem(hand, stack); // Forge passes a creative copy.
        player.sendMessage(beeMessage("bee_set", target, null));
        return true;
    }

    @Override public EnumActionResult onItemUseFirst(EntityPlayer player, World world, BlockPos pos, EnumFacing face,
                                                     float x, float y, float z, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (!world.isBlockLoaded(pos) || (!DipperLogistics.hasSelection(stack) && world.getBlockState(pos).getBlock() != ColonyContent.CONTROLLER)) {
            return EnumActionResult.PASS;
        }
        if (world.isRemote) return EnumActionResult.SUCCESS;
        return player instanceof EntityPlayerMP ? DipperLogistics.use((EntityPlayerMP) player, hand, new Endpoint(pos, face)) : EnumActionResult.FAIL;
    }

    @Override public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand, EnumFacing facing,
                                               float x, float y, float z) {
        EnumActionResult logistics = onItemUseFirst(player, world, pos, facing, x, y, z, hand);
        if (logistics != EnumActionResult.PASS || !(world instanceof WorldServer)) return logistics;
        ItemStack stack = player.getHeldItem(hand);
        EntityBee bee = getSelected((WorldServer) world, stack);
        if (bee == null) return EnumActionResult.FAIL;
        String message;
        if (bee instanceof EntityResourcefulBee ? ((EntityResourcefulBee) bee).isFlower(pos) : LegacyBeeIngredients.isVanillaFlower(world, pos)) {
            if (bee instanceof EntityResourcefulBee) ((EntityResourcefulBee) bee).setDipperFlower(pos);
            else {
                if (bee.isPollinating()) {
                    bee.setPollinating(false);
                    bee.getNavigator().clearPath();
                }
                bee.setFlowerPos(pos);
            }
            message = "flower_set";
        } else {
            TileEntity tile = world.getTileEntity(pos);
            boolean validBeeHouse = tile instanceof TileBeeHouse && bee instanceof EntityResourcefulBee;
            if (!validBeeHouse && !(tile instanceof TileResourcefulNest) && !(tile instanceof TileEntityBeehive)) return EnumActionResult.PASS;
            bee.setHivePos(pos);
            message = "hive_set";
        }
        clearBee(stack);
        player.sendMessage(beeMessage(message, bee, pos));
        return EnumActionResult.SUCCESS;
    }

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack held = player.getHeldItem(hand);
        if (!player.isSneaking()) return super.onItemRightClick(world, player, hand);
        if (!world.isRemote) {
            boolean hadBee = clearBee(held);
            boolean hadLogistics = DipperLogistics.clear(held);
            if (hadBee || hadLogistics) player.sendMessage(new TextComponentTranslation(MESSAGE + "cleared"));
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, held);
    }

    static TextComponentTranslation beeMessage(String action, Entity bee, @Nullable BlockPos pos) {
        ITextComponent name = beeName(bee);
        return pos == null ? new TextComponentTranslation(MESSAGE + action, name)
                : new TextComponentTranslation(MESSAGE + action, name, pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
    }

    private static ITextComponent beeName(Entity bee) {
        ITextComponent display = bee.getDisplayName();
        if (!(bee instanceof EntityResourcefulBee) && bee.getClass() != EntityBee.class) return display;
        if (bee.hasCustomName() || bee.getTeam() != null || !(display instanceof TextComponentString)
                || !display.getSiblings().isEmpty()) return display;
        // 1.12's display component already contains the server's translation. Use the same
        // registry key as Entity#getName, but let the receiving client resolve it.
        String name = EntityList.getEntityString(bee);
        return name == null ? display : new TextComponentTranslation("entity." + name + ".name").setStyle(display.getStyle());
    }

    @Nullable public static UUID selectedId(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag == null || !tag.hasUniqueId(SELECTED) ? null : tag.getUniqueId(SELECTED);
    }

    @Nullable private static EntityBee getSelected(WorldServer world, ItemStack stack) {
        UUID id = selectedId(stack);
        Entity entity = id == null ? null : world.getEntityFromUuid(id);
        return entity instanceof EntityBee && entity.isEntityAlive() ? (EntityBee) entity : null;
    }

    public static boolean clearBee(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null || !tag.hasUniqueId(SELECTED)) return false;
        tag.removeTag(SELECTED + "Most");
        tag.removeTag(SELECTED + "Least");
        if (tag.hasNoTags()) stack.setTagCompound(null);
        return true;
    }
}
