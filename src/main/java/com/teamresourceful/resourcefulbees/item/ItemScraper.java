package com.teamresourceful.resourcefulbees.item;

import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import javax.annotation.Nullable;
import java.util.List;

public final class ItemScraper extends LegacyNamedItem {
    public ItemScraper() { setMaxStackSize(1); }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flag) {
        tooltip.add(TextFormatting.GOLD + new TextComponentTranslation("block.resourcefulbees.scraper.tooltip.info").getUnformattedText());
        tooltip.add(TextFormatting.GOLD + new TextComponentTranslation("block.resourcefulbees.scraper.tooltip.info.2").getUnformattedText());
    }
}
