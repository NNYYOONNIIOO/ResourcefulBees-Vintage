package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.beebox.BeeBoxOccupants;
import com.teamresourceful.resourcefulbees.beebox.BlockBeeBox;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.List;

public final class ItemBeeBox extends ItemBlock {
    private final boolean temporary;

    public ItemBeeBox(BlockBeeBox block, boolean temporary) {
        super(block);
        this.temporary = temporary;
        setMaxStackSize(1);
    }

    // The source names these in the item namespace, even though they place blocks.
    @Override public String getUnlocalizedName() { return temporary ? "item.resourcefulbees.bee_box_temp" : "item.resourcefulbees.bee_box"; }
    @Override public String getUnlocalizedName(ItemStack stack) { return getUnlocalizedName(); }
    @Override public String getItemStackDisplayName(ItemStack stack) {
        return new TextComponentTranslation(getUnlocalizedName()).getUnformattedText();
    }

    @Override public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer player, EntityLivingBase target, EnumHand hand) {
        if (temporary || !(target instanceof EntityBee) || !target.isEntityAlive()
                || BeeBoxOccupants.read(stack).tagCount() >= BeeBoxOccupants.CAPACITY) return false;
        if (target.world.isRemote) return true;
        if (!BeeBoxOccupants.capture(stack, (EntityBee) target)) return false;
        // EntityPlayer hands items a copy in creative; persist the filled box in the actual hand.
        player.setHeldItem(hand, stack);
        player.swingArm(hand);
        target.setDead();
        return true;
    }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        NBTTagList occupants = BeeBoxOccupants.read(stack);
        if (temporary && occupants.hasNoTags()) return;
        tooltip.add(TextFormatting.YELLOW + I18n.format("item.resourcefulbees.information.bee_box.bees"));
        if (occupants.hasNoTags()) tooltip.add(TextFormatting.GOLD + I18n.format("item.resourcefulbees.information.bee_box.no_bees"));
        for (int i = 0; i < occupants.tagCount(); i++) {
            ResourceLocation id = new ResourceLocation(occupants.getCompoundTagAt(i).getString("EntityType"));
            String entityName = EntityList.getTranslationName(id);
            String key = "entity." + PortContent.translationPath(id) + ".name";
            if (!I18n.hasKey(key) && entityName != null) key = "entity." + entityName + ".name";
            tooltip.add(TextFormatting.GRAY + I18n.format("item.resourcefulbees.bee_box.entity_name", I18n.format(key)));
        }
    }
}
