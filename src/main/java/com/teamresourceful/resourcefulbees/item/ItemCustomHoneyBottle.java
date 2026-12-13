package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.EnumAction;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.stats.StatList;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

public final class ItemCustomHoneyBottle extends LegacyNamedFood {
    private final HoneyDefinition.Bottle data;

    public ItemCustomHoneyBottle(HoneyDefinition.Bottle data) {
        super(data.hunger, data.saturation, false);
        this.data = data;
        setMaxStackSize(16);
        setContainerItem(Items.GLASS_BOTTLE); // Upstream craftRemainder, not a consuming-item remainder.
        if (data.alwaysEdible) setAlwaysEdible();
    }

    @Override
    public EnumRarity getRarity(ItemStack stack) { return data.rarity; }

    @Override
    public int getMaxItemUseDuration(ItemStack stack) { return data.consumeTicks; }

    @Override
    public EnumAction getItemUseAction(ItemStack stack) { return EnumAction.DRINK; }

    @Override
    public ItemStack onItemUseFinish(ItemStack stack, World world, EntityLivingBase drinker) {
        drinker.playSound(FFDSounds.HONEY_BOTTLE_DRINK, 1F, 1F);
        EntityPlayer player = drinker instanceof EntityPlayer ? (EntityPlayer) drinker : null;
        if (player != null) {
            player.addStat(StatList.getObjectUseStats(this));
            if (player instanceof EntityPlayerMP) CriteriaTriggers.CONSUME_ITEM.trigger((EntityPlayerMP) player, stack);
            player.getFoodStats().addStats(this, stack);
        }
        if (!world.isRemote) {
            // 26.3 runs each declared consume effect after the food listener, using the drinker's RNG.
            for (HoneyDefinition.Effect effect : data.effects) {
                Potion potion = Potion.REGISTRY.getObject(effect.id);
                if (potion == null || drinker.getRNG().nextFloat() >= effect.chance) continue;
                drinker.addPotionEffect(new PotionEffect(potion, effect.duration, effect.strength));
            }
        }
        if (player == null || !player.capabilities.isCreativeMode) stack.shrink(1);
        return stack;
    }
}
