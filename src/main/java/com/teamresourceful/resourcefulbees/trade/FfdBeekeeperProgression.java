package com.teamresourceful.resourcefulbees.trade;

import net.minecraft.entity.IMerchant;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.MobEffects;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.village.MerchantRecipeList;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;

import java.util.Random;

/** FFD 1.7.1 handles sales for this Forge profession but auto-promotes only its supported careers. */
final class FfdBeekeeperProgression {
    private static final int[] MIN_XP = {0, 10, 70, 150, 250};
    private static final String CAREER_LEVEL = "field_175562_bw";
    private static final String BUYING_LIST = "field_70963_i";
    private static final String MODERN_TRADES = "farmers_future_delight:modern_trades";
    private static final String WAIT_FOR_SALE_AT_RANK = "resourcefulbees:beekeeper_sale_level";

    private FfdBeekeeperProgression() {}

    static boolean suppressForgeAdvance(IMerchant merchant, MerchantRecipeList recipes, int requestedRank) {
        if (!FFDConfig.modernVillagerSystem || merchant == null || merchant.getClass() != EntityVillager.class) return false;
        EntityVillager villager = (EntityVillager) merchant;
        if (villager.world.isRemote || FFDProfessionWorkstations.isProfessionUnassigned(villager)
                || !BeekeeperProfession.ID.equals(villager.getProfessionForge().getRegistryName())
                || recipes != currentOffers(villager)) return false;
        // FFD's external-career refill calls Forge populateBuyingList, which increments CareerLevel before
        // invoking this listing. Keep the last generated rank; only our XP path may append a higher tier.
        if (forgeRank(villager) == requestedRank) setForgeRank(villager, requestedRank - 1);
        return true;
    }

    static void tick(EntityVillager villager) {
        if (villager.isChild() || FFDProfessionWorkstations.isProfessionUnassigned(villager)) return;
        int current = forgeRank(villager);
        if (current < 1) return;
        if (current > BeekeeperTradeTable.LEVELS) {
            // There is no rank-six listing to undo the Forge increment on a master-level refill.
            current = BeekeeperTradeTable.LEVELS;
            setForgeRank(villager, current);
        }
        int target = unlockedRank(FFDVillagerRestocking.getExperience(villager));
        // Keep the legacy save-repair path, but don't spend a large paid XP grant all at once.
        if (villager.getEntityData().getInteger(WAIT_FOR_SALE_AT_RANK) == current) target = Math.min(current, target);
        reconcileRank(villager, current, target, false);
    }

    static boolean onPaidSale(EntityVillager villager) {
        int current = forgeRank(villager);
        int unlocked = unlockedRank(FFDVillagerRestocking.getExperience(villager));
        if (current < 1 || current >= unlocked) return false;
        int target = current + 1; // Villager.increaseMerchantCareer increments just one level per sale.
        if (!reconcileRank(villager, current, target, true)) return false;
        NBTTagCompound data = villager.getEntityData();
        if (target < unlocked) data.setInteger(WAIT_FOR_SALE_AT_RANK, target);
        else data.removeTag(WAIT_FOR_SALE_AT_RANK);
        return true;
    }

    private static boolean reconcileRank(EntityVillager villager, int current, int target, boolean paidSale) {
        int displayed = FFDVillagerRestocking.getLevel(villager);
        if (current >= target && displayed >= target) return false;
        // Don't initialize offers or switch a villager to our career here. Work on its persisted offers only.
        MerchantRecipeList recipes = currentOffers(villager);
        if (recipes == null || recipes.isEmpty()) return false;
        boolean promoted = current < target;
        if (promoted) {
            BeekeeperProfession.Career career = (BeekeeperProfession.Career) villager.getProfessionForge().getCareer(0);
            appendRanks(career, current, target, recipes, villager.getRNG(), BeekeeperProfession.worldOffers(villager));
            setForgeRank(villager, target);
        }
        if (displayed < target) {
            // Older saves may already contain tiers from the Forge fallback. Don't reroll them when their XP is earned.
            NBTTagCompound state = villager.getEntityData().getCompoundTag(MODERN_TRADES);
            state.setInteger("level", target);
        }
        if (promoted && (paidSale || displayed < target)) {
            // A real 26.3 promotion grants Regeneration I; synchronizing an old rank does not.
            villager.addPotionEffect(new PotionEffect(MobEffects.REGENERATION, 200, 0));
        }
        FFDVillagerRestocking.refreshPrices(villager);
        return promoted;
    }

    private static MerchantRecipeList currentOffers(EntityVillager villager) {
        return ObfuscationReflectionHelper.getPrivateValue(EntityVillager.class, villager, BUYING_LIST);
    }

    private static int forgeRank(EntityVillager villager) {
        return ObfuscationReflectionHelper.getPrivateValue(EntityVillager.class, villager, CAREER_LEVEL);
    }

    private static void setForgeRank(EntityVillager villager, int rank) {
        ObfuscationReflectionHelper.setPrivateValue(EntityVillager.class, villager, rank, CAREER_LEVEL);
    }

    static int unlockedRank(int xp) {
        int rank = 1;
        while (rank < MIN_XP.length && xp >= MIN_XP[rank]) rank++;
        return rank;
    }

    static void appendRanks(BeekeeperProfession.Career career, int current, int target, MerchantRecipeList recipes, Random rng) {
        appendRanks(career, current, target, recipes, rng, null);
    }

    private static void appendRanks(BeekeeperProfession.Career career, int current, int target,
                                    MerchantRecipeList recipes, Random rng, BeekeeperProfession.WorldOffers worldOffers) {
        for (int rank = current + 1; rank <= target; rank++) career.addOffers(rank, recipes, rng, worldOffers);
    }
}
