package com.teamresourceful.resourcefulbees.trade;

import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations.WorkstationMapping;
import xy177.farmersfuturedelight.common.registry.FFDVillagerProfessionRetention;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.util.Random;

/** The beekeeper differences at FFD's existing work and acquisition gates. */
public final class FfdBeekeeperWork {
    private static final String MODERN_TRADES = "farmers_future_delight:modern_trades";

    private FfdBeekeeperWork() {}

    static void resetWorkCheckOnLoad(EntityVillager villager) {
        if (!FFDConfig.modernVillagerSystem || !isBeekeeper(villager)) return;
        // 26.3 reconstructs WorkAtPoi.lastCheck with the brain. FFD saves this check
        // inside the trade state alongside the independently persisted restock budget.
        villager.getEntityData().getCompoundTag(MODERN_TRADES).removeTag("lastWorkCheck");
    }

    public static SoundEvent playWorkSound(SoundEvent original, EntityVillager villager) {
        if (!isBeekeeper(villager)) return original;
        // 26.3 Villager.playWorkSound calls LivingEntity.makeSound. Work only runs for adults.
        Random random = villager.getRNG();
        float pitch = (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F;
        villager.playSound(SoundEvents.ITEM_BOTTLE_FILL, 1.0F, pitch);
        return null; // Already emitted the work sound. FFD still runs the rest of use().
    }

    public static WorkstationMapping reachableMapping(WorkstationMapping mapping, EntityVillager villager, BlockPos position) {
        if (mapping == null || !BeekeeperProfession.ID.equals(mapping.getProfession())) return mapping;
        // In 1.12 the pathfinder can return null for a target at the starting node. A villager
        // already inside FFD's work radius does not need a navigation path to work here.
        if (villager.getDistanceSqToCenter(position) < 1.73D * 1.73D
                || FFDWorkstationLifecycle.findWorkstationPath(villager, position) != null) return mapping;
        // getOrChooseBinding writes a provisional binding before tryBind claims the site.
        if (FFDProfessionWorkstations.isProfessionUnassigned(villager)) FFDProfessionWorkstations.clearBinding(villager);
        return null;
    }

    public static boolean mustApproach(EntityVillager villager) {
        // FFD already uses the approach branch for unassigned villagers. Apply it to employed
        // beekeepers too, as AssignProfessionFromJobSite does even for employed villagers.
        return isBeekeeper(villager) || FFDVillagerProfessionRetention.isProtected(villager);
    }

    private static boolean isBeekeeper(EntityVillager villager) {
        VillagerProfession profession = villager.getProfessionForge();
        return profession != null && BeekeeperProfession.ID.equals(profession.getRegistryName());
    }
}
