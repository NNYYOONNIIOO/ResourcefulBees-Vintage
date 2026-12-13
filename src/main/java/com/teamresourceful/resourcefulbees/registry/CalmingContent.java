package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BrewingRecipeRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntityIronGolem;
import net.minecraft.entity.monster.EntityPigZombie;
import net.minecraft.entity.monster.EntityPolarBear;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.lang.reflect.Field;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class CalmingContent {
    public static final Potion CALMING = new Calming();
    public static final ResourceLocation ICON = PortContent.id("textures/mob_effect/calming.png");
    public static final PotionType NORMAL = type("calming", 6000);
    public static final PotionType LONG = type("long_calming", 12000);
    public static final ResourceLocation HONEY_BOTTLES = RecipeItemTags.HONEY_BOTTLES;

    private CalmingContent() {}

    private static PotionType type(String id, int ticks) {
        return new PotionType(id, new PotionEffect(CALMING, ticks)).setRegistryName(PortContent.id(id));
    }

    @SubscribeEvent public static void effects(RegistryEvent.Register<Potion> event) { event.getRegistry().register(CALMING); }
    @SubscribeEvent public static void types(RegistryEvent.Register<PotionType> event) { event.getRegistry().registerAll(NORMAL, LONG); }

    private static final IBrewingRecipe CALMING_BREW = new IBrewingRecipe() {
        @Override public boolean isInput(ItemStack input) { return isBrewingInput(input); }

        @Override public boolean isIngredient(ItemStack ingredient) {
            return BrewingRecipeRuntime.admitsEffective(ingredient);
        }

        @Override public ItemStack getOutput(ItemStack input, ItemStack ingredient) {
            return CalmingRemainderHooks.brewingOutput(input, ingredient);
        }
    };

    public static void brewing() { BrewingRecipeRegistry.addRecipe(CALMING_BREW); }

    static boolean ownsBrewingRecipe(IBrewingRecipe recipe) { return recipe == CALMING_BREW; }

    public static boolean isBrewingInput(ItemStack input) {
        Item item = input.getItem();
        // The default input tag covers these four item forms; actual RB predicates do not test the carrier.
        return item == Items.POTIONITEM || item == Items.SPLASH_POTION || item == Items.LINGERING_POTION || item == Items.GLASS_BOTTLE;
    }

    public static ItemStack potionStack(PotionType type) { return potionStack(Items.POTIONITEM, type); }

    public static ItemStack potionStack(Item item, PotionType type) {
        return PotionUtils.addPotionToItemStack(new ItemStack(item), type);
    }

    private static void stopAnger(EntityLivingBase target) {
        if (target instanceof EntityBee) {
            EntityBee bee = (EntityBee) target;
            bee.setAnger(0);
            bee.setAngerTarget(null);
        } else if (target instanceof EntityWolf) {
            ((EntityWolf) target).setAngry(false);
        } else if (target instanceof EntityPigZombie) {
            LegacyPigAnger.clear((EntityPigZombie) target);
        } else if (!(target instanceof EntityEnderman || target instanceof EntityIronGolem || target instanceof EntityPolarBear)) {
            return;
        }
        EntityLiving mob = (EntityLiving) target;
        mob.setAttackTarget(null);
        mob.setRevengeTarget(null);
        mob.setLastAttackedEntity(null);
    }

    private static final class LegacyPigAnger {
        private static final Field LEVEL = ObfuscationReflectionHelper.findField(EntityPigZombie.class, "field_70837_d");
        private static final Field SOURCE = ObfuscationReflectionHelper.findField(EntityPigZombie.class, "field_175459_bn");
        private static final Field DELAY = ObfuscationReflectionHelper.findField(EntityPigZombie.class, "field_70838_e");

        private static void clear(EntityPigZombie pig) {
            try {
                LEVEL.setInt(pig, 0);
                SOURCE.set(pig, null);
                DELAY.setInt(pig, 0);
            } catch (IllegalAccessException e) { throw new IllegalStateException("Cannot clear the legacy pig zombie's persistent anger", e); }
        }
    }

    private static final class Calming extends Potion {
        private Calming() {
            super(false, 16763783);
            setBeneficial();
            setRegistryName(PortContent.id("calming"));
            setPotionName("effect.resourcefulbees.calming");
        }

        @Override public boolean isReady(int ticks, int strength) { return ticks % 5 == 0; }
        @Override public void performEffect(EntityLivingBase target, int amplifier) { if (!target.world.isRemote) stopAnger(target); }
        @Override @SideOnly(Side.CLIENT) public void renderInventoryEffect(PotionEffect effect, Gui gui, int x, int y, float z) { draw(x + 6, y + 7, 1F); }
        @Override @SideOnly(Side.CLIENT) public void renderHUDEffect(PotionEffect effect, Gui gui, int x, int y, float z, float alpha) { draw(x + 3, y + 3, alpha); }

        @SideOnly(Side.CLIENT) private static void draw(int x, int y, float alpha) {
            Minecraft.getMinecraft().getTextureManager().bindTexture(ICON);
            GlStateManager.color(1F, 1F, 1F, alpha);
            Gui.drawModalRectWithCustomSizedTexture(x, y, 0, 0, 18, 18, 18F, 18F);
        }
    }
}
