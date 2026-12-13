package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeFamilies;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAIPanic;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;
import java.util.Random;

final class BeeBreedGoal extends EntityAIBase {
    private static final double SEARCH_RANGE = 8.0D;
    // In 26.3 this non-every-tick goal first attempts at adjustedTickDelay(60), but may run for 60 goal updates.
    private static final int FIRST_ATTEMPT = 30;
    private static final int MAX_UPDATES = 60;
    private final EntityResourcefulBee bee;
    @Nullable
    private EntityResourcefulBee mate;
    private int updates;
    private boolean skipTick;

    BeeBreedGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(3);
    }

    @Override
    public boolean shouldExecute() {
        mate = null;
        if (!bee.isInLove()) return false;
        EntityResourcefulBee closest = null;
        double distance = Double.MAX_VALUE;
        // The pinned build uses one Java class for every species. Vanilla picks the nearest eligible
        // bee first, and the mod then checks that pair; an incompatible nearer bee can block it.
        for (EntityResourcefulBee candidate : bee.world.getEntitiesWithinAABB(EntityResourcefulBee.class,
                bee.getEntityBoundingBox().grow(SEARCH_RANGE), other -> other.isEntityAlive() && bee.canMateWith(other))) {
            double squared = bee.getDistanceSq(candidate);
            double range = partnerRange(candidate);
            if (squared < distance && squared <= range * range && !isPanicking(candidate)) {
                closest = candidate;
                distance = squared;
            }
        }
        if (closest == null || !BeeContent.families().canBreed(closest.definition().id(), bee.definition().id())) {
            return false;
        }
        mate = closest;
        return true;
    }

    private static double partnerRange(EntityResourcefulBee candidate) {
        // Non-combat targeting ignores line of sight, not the candidate's visibility.
        double visibility = candidate.isSneaking() ? 0.8D : 1.0D;
        if (candidate.isInvisible()) {
            int occupied = 0;
            int slots = 0;
            for (ItemStack stack : candidate.getArmorInventoryList()) {
                if (!stack.isEmpty()) occupied++;
                slots++;
            }
            float coverage = slots == 0 ? 0F : (float) occupied / slots;
            visibility *= 0.7D * Math.max(0.1F, coverage);
        }
        return Math.max(2.0D, SEARCH_RANGE * visibility);
    }

    private static boolean isPanicking(EntityResourcefulBee candidate) {
        // Neither base bee registers a panic goal. If one is added, match an actively running
        // panic goal, not a hurt timer or an anger target.
        for (EntityAITasks.EntityAITaskEntry entry : candidate.tasks.taskEntries) {
            if (entry.using && entry.action instanceof EntityAIPanic) return true;
        }
        return false;
    }

    @Override
    public boolean shouldContinueExecuting() {
        // The modern selector only checks continuation on this goal's update ticks. Do not
        // recheck the initiator's love state, target visibility, distance or family here.
        return mate != null && (skipTick || (mate.isEntityAlive() && mate.isInLove()
                && updates < MAX_UPDATES && !isPanicking(mate)));
    }

    @Override
    public void startExecuting() {
        updates = 0;
        skipTick = false;
    }

    @Override
    public void resetTask() { mate = null; }

    @Override
    public void updateTask() {
        if (mate == null) return;
        // Forge calls active goals every tick. Run the courtship work on alternate ticks,
        // starting immediately when this selector acquires the mate.
        skipTick = !skipTick;
        if (!skipTick) return;
        bee.getLookHelper().setLookPositionWithEntity(mate, 10F, bee.getVerticalFaceSpeed());
        bee.getNavigator().tryMoveToEntityLiving(mate, 1.0D);
        if (++updates >= FIRST_ATTEMPT && bee.getDistanceSq(mate) < 9.0D) breed(mate);
    }

    private void breed(EntityResourcefulBee other) {
        BeeFamilies.Offspring family = BeeContent.families().choose(other.definition().id(), bee.definition().id()).orElse(null);
        if (family == null) return;
        EntityAgeable selected = bee.createSelectedChild(family.definition());
        if (selected == null) return;
        BabyEntitySpawnEvent event = new BabyEntitySpawnEvent(bee, other, selected);
        if (MinecraftForge.EVENT_BUS.post(event)) {
            resetParents(other);
            return;
        }
        EntityAgeable child = event.getChild();
        if (child == null) return;
        EntityPlayerMP player = bee.getLoveCause() == null ? other.getLoveCause() : bee.getLoveCause();
        if (player != null) {
            player.addStat(StatList.ANIMALS_BRED);
            CriteriaTriggers.BRED_ANIMALS.trigger(player, bee, other, child);
        }
        resetParents(other);
        if (family.hatches(bee.world.rand)) {
            child.enablePersistence();
            child.setGrowingAge(family.definition().childGrowthDelay());
            BeeMovementCollision.place(child, bee);
            // The hatch succeeded even if a later entity-join hook denies the child.
            // The upstream goal still sends the heart status and applies its mob-loot XP rule.
            bee.world.spawnEntity(child);
            bee.world.setEntityState(bee, (byte) 18);
            if (bee.world.getGameRules().getBoolean("doMobLoot")) {
                bee.world.spawnEntity(new EntityXPOrb(bee.world, bee.posX, bee.posY, bee.posZ, 1 + bee.getRNG().nextInt(7)));
            }
        } else {
            bee.playSound(FFDSounds.BEE_HURT, 2F, 1F);
            if (bee.world instanceof WorldServer) {
                WorldServer level = (WorldServer) bee.world;
                // Match the donor: world RNG for velocity, the initiating bee RNG for position.
                Random positionRandom = bee.getRNG();
                for (int i = 0; i < 5; i++) {
                    double dx = level.rand.nextGaussian() * 0.02D;
                    double dy = level.rand.nextGaussian() * 0.02D;
                    double dz = level.rand.nextGaussian() * 0.02D;
                    double x = bee.posX + (positionRandom.nextDouble() * 2.0D - 1.0D) * bee.width;
                    double y = bee.posY + positionRandom.nextDouble() * bee.height;
                    double z = bee.posZ + (positionRandom.nextDouble() * 2.0D - 1.0D) * bee.width;
                    level.spawnParticle(EnumParticleTypes.VILLAGER_ANGRY, x, y, z, 50, dx, dy, dz, 0.1D);
                }
            }
        }
    }

    private void resetParents(EntityResourcefulBee other) {
        bee.setGrowingAge(bee.definition().breedDelay());
        other.setGrowingAge(other.definition().breedDelay());
        bee.resetInLove();
        other.resetInLove();
    }
}
