package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.item.LegacyNamedFood;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.registries.IForgeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The two fixed variations that produce food instead of registering comb items or blocks. */
public final class SpecialBeeFoodContent {
    private static final List<Item> ITEMS = new ArrayList<>();

    private SpecialBeeFoodContent() {}

    static void register(BundledDefaults defaults, IForgeRegistry<Item> registry) {
        // Upstream ModItems registers both regardless of the flags. Its creative tab
        // exposes both only when enableDevBees is true, even for AbBee's milkshake.
        register(defaults, registry, "oreo_cookie", new SpecialFood(8, 2F,
                new PotionEffect(MobEffects.REGENERATION, 600, 1),
                new PotionEffect(MobEffects.ABSORPTION, 2400, 3),
                new PotionEffect(MobEffects.SATURATION, 2400, 1),
                new PotionEffect(MobEffects.LUCK, 600, 1),
                new PotionEffect(MobEffects.FIRE_RESISTANCE, 6000, 1),
                new PotionEffect(MobEffects.RESISTANCE, 6000, 1),
                new PotionEffect(MobEffects.WATER_BREATHING, 6000, 1),
                new PotionEffect(MobEffects.NIGHT_VISION, 1200, 1)));
        register(defaults, registry, "strawbeerry_milkshake", new SpecialFood(6, 1.5F,
                new PotionEffect(MobEffects.REGENERATION, 1200, 1),
                new PotionEffect(MobEffects.LUCK, 1200, 1),
                new PotionEffect(MobEffects.JUMP_BOOST, 1200, 1)));
    }

    private static void register(BundledDefaults defaults, IForgeRegistry<Item> registry, String path, ItemFood item) {
        ResourceLocation id = PortContent.id(path);
        item.setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id));
        if (defaults.devBeesEnabled()) item.setCreativeTab(CreativeTabs.FOOD);
        registry.register(item);
        ITEMS.add(item);
    }

    public static List<Item> items() { return Collections.unmodifiableList(ITEMS); }

    private static final class SpecialFood extends LegacyNamedFood {
        private final PotionEffect[] effects;

        private SpecialFood(int hunger, float saturation, PotionEffect... effects) {
            // 26.3 FoodProperties' constructor takes absolute saturation. 1.12
            // FoodStats multiplies its modifier by twice the hunger value.
            super(hunger, saturation / (2F * hunger), false);
            this.effects = effects;
            setAlwaysEdible();
        }

        @Override public EnumRarity getRarity(ItemStack stack) { return EnumRarity.EPIC; }

        @Override
        protected void onFoodEaten(ItemStack stack, World world, EntityPlayer eater) {
            if (!world.isRemote) {
                for (PotionEffect effect : effects) eater.addPotionEffect(new PotionEffect(effect));
            }
        }
    }
}
