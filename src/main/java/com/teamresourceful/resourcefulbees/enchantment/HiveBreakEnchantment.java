package com.teamresourceful.resourcefulbees.enchantment;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentData;
import net.minecraft.enchantment.EnumEnchantmentType;
import net.minecraft.init.Enchantments;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemAxe;
import net.minecraft.item.ItemEnchantedBook;
import net.minecraft.item.ItemHoe;
import net.minecraft.item.ItemPickaxe;
import net.minecraft.item.ItemShears;
import net.minecraft.item.ItemSpade;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HiveBreakEnchantment extends Enchantment {
    public static final ResourceLocation ID = PortContent.id("hive_break");

    private HiveBreakEnchantment() {
        super(Rarity.RARE, EnumEnchantmentType.DIGGER, new EntityEquipmentSlot[]{EntityEquipmentSlot.MAINHAND});
        setRegistryName(ID);
        setName(PortContent.translationPath(ID));
    }

    @SubscribeEvent
    public static void register(RegistryEvent.Register<Enchantment> event) {
        event.getRegistry().register(new HiveBreakEnchantment());
    }

    @Override public int getMaxLevel() { return 10; }
    @Override public int getMinEnchantability(int level) { return 15 + 10 * (level - 1); }
    @Override public int getMaxEnchantability(int level) { return 65 + 10 * (level - 1); }

    @Override
    public boolean canApply(ItemStack stack) {
        Item item = stack.getItem();
        return item instanceof ItemPickaxe || item instanceof ItemAxe || item instanceof ItemSpade
                || item instanceof ItemHoe || item instanceof ItemShears;
    }

    // The fixed 26.3 data does not put Hive Break in the enchanting-table pool, even for books.
    @Override public boolean canApplyAtEnchantingTable(ItemStack stack) { return false; }
    @Override public boolean isAllowedOnBooks() { return false; }

    @Override
    protected boolean canApplyTogether(Enchantment other) {
        return other != Enchantments.SILK_TOUCH && other != Enchantments.FORTUNE && super.canApplyTogether(other);
    }

    /** One fresh vanilla enchanted book with a stored level. Available after registry setup. */
    public static ItemStack book(int level) {
        Enchantment enchantment = ForgeRegistries.ENCHANTMENTS.getValue(ID);
        if (!(enchantment instanceof HiveBreakEnchantment)) throw new IllegalStateException("Hive Break not registered");
        if (level < enchantment.getMinLevel() || level > enchantment.getMaxLevel()) {
            throw new IllegalArgumentException("Invalid Hive Break level: " + level);
        }
        return ItemEnchantedBook.getEnchantedItemStack(new EnchantmentData(enchantment, level));
    }
}
