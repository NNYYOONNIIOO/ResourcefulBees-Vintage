package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.client.LegacyBeekeeperModel;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.EnumHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

public final class ItemBeekeeperArmor extends ItemArmor {
    @Override public String getUnlocalizedNameInefficiently(ItemStack stack) {
        return getUnlocalizedName(stack);
    }

    private static final ArmorMaterial MATERIAL = EnumHelper.addArmorMaterial("RESOURCEFULBEES_BEEKEEPER", "resourcefulbees:beekeeper",
            15, new int[]{2, 5, 6, 2}, 15, SoundEvents.ITEM_ARMOR_EQUIP_LEATHER, 0F);
    public static final String TEXTURE = "resourcefulbees:textures/armor/beekeeper_suit.png";

    public ItemBeekeeperArmor(EntityEquipmentSlot slot) {
        super(MATERIAL, 0, slot);
        setCreativeTab(CreativeTabs.COMBAT);
    }

    @Override public boolean getIsRepairable(ItemStack piece, ItemStack material) {
        return WaxedToolContent.repairMaterial(material);
    }

    @Override public String getArmorTexture(ItemStack stack, Entity entity, EntityEquipmentSlot slot, String layer) { return TEXTURE; }

    @Override @SideOnly(Side.CLIENT)
    public ModelBiped getArmorModel(EntityLivingBase wearer, ItemStack stack, EntityEquipmentSlot slot, ModelBiped fallback) {
        return LegacyBeekeeperModel.forSlot(armorType);
    }
}
