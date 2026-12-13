package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.Map;
import java.util.Objects;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.*;

/** Real Forge damage calls on registered adults fed through the offline host's interaction. */
public final class DamageWitness {
    private DamageWitness() {}

    static void verify(WorldServer world, EntityPlayerMP player, Map<String, Hit> observations) {
        EntityResourcefulBee partial = fed(world, player, false);
        Hit first = hit(partial, DamageSource.GENERIC, 1F, true);
        record(observations, "partial_adult_hit", first, 0, 0, true);
        feed(player, partial, false, 1, 1);
        int beforeRetry = partial.hurtResistantTime;
        require(beforeRetry > partial.maxHurtResistantTime / 2, "Expected actual hurt cooldown");
        record(observations, "equal_hit_during_cooldown", hit(partial, DamageSource.GENERIC, 1F, false), 1, 0, false);
        record(observations, "stronger_hit_during_cooldown", hit(partial, DamageSource.GENERIC, 2F, true), 0, 0, true);

        record(observations, "active_love_hit", hit(fed(world, player, true), DamageSource.GENERIC, 1F, true), 0, 0, true);
        EntityResourcefulBee absorbed = fed(world, player, true);
        absorbed.setAbsorptionAmount(2F);
        record(observations, "absorbed_hit", hit(absorbed, DamageSource.GENERIC, 1F, true), 0, 0, false);
        require(absorbed.getAbsorptionAmount() == 1F, "Absorbed hit was not resolved");

        EntityResourcefulBee invulnerable = fed(world, player, true);
        invulnerable.setEntityInvulnerable(true);
        record(observations, "invulnerable", hit(invulnerable, DamageSource.GENERIC, 1F, false), 12, 600, false);
        EntityResourcefulBee nether = fed(world, player, true);
        require(nether.isEntityInvulnerable(DamageSource.IN_FIRE), "Expected Wither's nether trait fire immunity");
        record(observations, "trait_fire_immunity", hit(nether, DamageSource.IN_FIRE, 1F, false), 12, 600, false);
        EntityResourcefulBee fireproof = fed(world, player, false);
        feed(player, fireproof, false, 1, 4);
        fireproof.addPotionEffect(new PotionEffect(MobEffects.FIRE_RESISTANCE, 100));
        require(fireproof.isInLove() && !fireproof.isEntityInvulnerable(DamageSource.IN_FIRE)
                && fireproof.isPotionActive(MobEffects.FIRE_RESISTANCE), "Expected potion-only fire resistance");
        record(observations, "fire_resistance", hit(fireproof, DamageSource.IN_FIRE, 1F, false), 4, 600, false);

        EntityResourcefulBee attackCanceled = fed(world, player, true);
        EntityResourcefulBee hurtCanceled = fed(world, player, true);
        CancelDamage listener = new CancelDamage(attackCanceled, hurtCanceled);
        MinecraftForge.EVENT_BUS.register(listener);
        try {
            record(observations, "canceled_attack", hit(attackCanceled, DamageSource.GENERIC, 1F, false), 12, 600, false);
            record(observations, "canceled_hurt", hit(hurtCanceled, DamageSource.GENERIC, 1F, true), 12, 600, false);
            require(listener.attacks == 1 && listener.hurts == 1, "Did not exercise both Forge cancellation stages");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
    }

    private static void record(Map<String, Hit> observations, String name, Hit sample, int feeds, int love,
                               boolean losesHealth) {
        observations.put(name, sample);
        require(sample.after.feedCount == feeds && sample.after.inLove == love
                        && Objects.equals(sample.after.loveCause, sample.before.loveCause)
                        && (losesHealth ? sample.healthAfter < sample.healthBefore : sample.healthAfter == sample.healthBefore),
                name + ": feed=" + sample.after.feedCount + ", love=" + sample.after.inLove
                        + ", health=" + sample.healthAfter + " (before=" + sample.healthBefore + ")");
    }

    private static Hit hit(EntityResourcefulBee bee, DamageSource damage, float amount, boolean accepted) {
        Bee before = Bee.live(bee);
        float health = bee.getHealth();
        boolean result = bee.attackEntityFrom(damage, amount);
        require(result == accepted, "Unexpected Forge damage return: " + result + " for " + damage.getDamageType());
        return new Hit(before, Bee.live(bee), health, bee.getHealth(), result);
    }

    private static EntityResourcefulBee fed(WorldServer world, EntityPlayerMP player, boolean wither) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(wither ? WITHER : COAL), world);
        require(entity instanceof EntityResourcefulBee, "Missing stock species for damage controls");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        // The normal player interaction and damage routing do not require a tracked specimen.
        // Keep these short-lived test objects out of the saved brood and its AIs.
        bee.setPosition(player.posX, player.posY, player.posZ + 1D);
        feed(player, bee, wither, wither ? 12 : 3, wither ? 12 : 3);
        Bee sample = Bee.live(bee);
        require(sample.age == 0 && sample.inLove == (wither ? 600 : 0)
                        && (wither ? player.getUniqueID().toString().equals(sample.loveCause) : sample.loveCause == null),
                "Wrong damage control feeding or attribution");
        return bee;
    }

    private static void feed(EntityPlayerMP player, EntityResourcefulBee bee, boolean wither, int times, int expected) {
        ItemStack held = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, wither ? new ItemStack(Items.ROTTEN_FLESH)
                    : new ItemStack(Blocks.RED_FLOWER, 1, 0));
            for (int i = 0; i < times; i++) {
                require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "Could not feed damage control");
            }
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
        }
        require(bee.getFeedCount() == expected, "Wrong initial feed count in damage control");
    }

    static final class Hit {
        final Bee before, after;
        final float healthBefore, healthAfter;
        final boolean accepted;

        Hit(Bee before, Bee after, float healthBefore, float healthAfter, boolean accepted) {
            this.before = before;
            this.after = after;
            this.healthBefore = healthBefore;
            this.healthAfter = healthAfter;
            this.accepted = accepted;
        }
    }

    public static final class CancelDamage {
        private final EntityResourcefulBee attack, hurt;
        private int attacks, hurts;

        private CancelDamage(EntityResourcefulBee attack, EntityResourcefulBee hurt) {
            this.attack = attack;
            this.hurt = hurt;
        }

        @SubscribeEvent public void cancelAttack(LivingAttackEvent e) {
            if (e.getEntityLiving() == attack) { attacks++; e.setCanceled(true); }
        }

        @SubscribeEvent public void cancelHurt(LivingHurtEvent e) {
            if (e.getEntityLiving() == hurt) { hurts++; e.setCanceled(true); }
        }
    }
}
