package com.teamresourceful.resourcefulbees.trade;

import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.village.MerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDModernVillagerTrades;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;

/** Called only after FFD accepted a sale and wrote merchant XP. Native FFD careers retain their own reward. */
public final class FfdBeekeeperSaleHooks {
    private FfdBeekeeperSaleHooks() {}

    public static boolean rewardsExperience(MerchantRecipe offer, EntityVillager villager) {
        boolean reward = offer.getRewardsExp();
        if (!reward && handles(villager)) {
            // 26.3 rolls the base reward even if the offer suppresses the orb, before drawing offers for the next rank.
            villager.getRNG().nextInt(4);
            FfdBeekeeperProgression.onPaidSale(villager);
        }
        return reward;
    }

    public static int withPromotionBonus(int reward, EntityVillager villager) {
        return handles(villager) && FfdBeekeeperProgression.onPaidSale(villager) ? reward + 5 : reward;
    }

    private static boolean handles(EntityVillager villager) {
        return !villager.world.isRemote && villager.getClass() == EntityVillager.class && !villager.isChild()
                && BeekeeperProfession.ID.equals(villager.getProfessionForge().getRegistryName())
                && !FFDProfessionWorkstations.isProfessionUnassigned(villager)
                && !FFDModernVillagerTrades.canManage(villager);
    }
}
