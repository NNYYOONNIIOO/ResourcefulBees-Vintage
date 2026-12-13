package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Enchantments;
import net.minecraft.init.MobEffects;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EntityDamageSource;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Random;

final class BeeTraitBehavior {
    private BeeTraitBehavior() {}

    static void sting(EntityResourcefulBee bee, EntityLivingBase target) {
        BeeTraits traits = bee.traits();
        if (!traits.hasTraits()) return;
        int difficulty;
        switch (bee.world.getDifficulty()) {
            case EASY: difficulty = 5; break;
            case NORMAL: difficulty = 10; break;
            case HARD: difficulty = 18; break;
            default: return;
        }
        for (BeeTraits.Damage type : traits.damageTypes) {
            if ("set_on_fire".equals(type.type)) igniteAfterSting(target, difficulty * (float) type.amplifier);
            // Zero cannot produce a meaningful explosion radius. The shipped explosive trait uses 4.
            if ("explosive".equals(type.type) && type.amplifier > 0) bee.explodeFromSting(difficulty / type.amplifier);
        }
        for (BeeTraits.Effect effect : traits.stingEffects) applyEffect(target, effect, difficulty * 20);
        if (BeeConfig.beesInflictPoison && bee.definition().combat().inflictsPoison && traits.canPoison()) {
            target.addPotionEffect(new PotionEffect(MobEffects.POISON, difficulty * 20));
        }
    }

    private static void igniteAfterSting(EntityLivingBase target, float seconds) {
        // 26.3 uses BURNING_TIME and a separate additive Fire Protection modifier per armor slot.
        // Legacy setFire only takes the largest enchantment, and multiplies in int seconds.
        double multiplier = 1D;
        for (EntityEquipmentSlot slot : EntityEquipmentSlot.values()) {
            if (slot.getSlotType() != EntityEquipmentSlot.Type.ARMOR) continue;
            int protection = EnchantmentHelper.getEnchantmentLevel(Enchantments.FIRE_PROTECTION, target.getItemStackFromSlot(slot));
            if (protection > 0) multiplier += -0.15F + (protection - 1) * -0.15F;
        }
        int ticks = MathHelper.ceil(MathHelper.floor(seconds * 20F) * Math.max(0D, multiplier));
        FireTicks.extend(target, ticks);
    }

    static void clientParticles(EntityResourcefulBee bee) {
        if (bee.ticksExisted % 40 != 0) return;
        Random random = bee.getRNG();
        for (ResourceLocation id : bee.traits().particles) {
            EnumParticleTypes particle = particle(id);
            if (particle == null) continue;
            for (int i = 0; i < 10; ++i) {
                bee.world.spawnParticle(particle, bee.posX + (random.nextDouble() - 0.5D) * bee.width,
                        bee.posY + random.nextDouble() * bee.height - 0.25D,
                        bee.posZ + (random.nextDouble() - 0.5D) * bee.width,
                        (random.nextDouble() - 0.5D) * 2D, -random.nextDouble(), (random.nextDouble() - 0.5D) * 2D);
            }
        }
    }

    private static EnumParticleTypes particle(ResourceLocation id) {
        if (!"minecraft".equals(id.getResourceDomain())) return null;
        switch (id.getResourcePath()) {
            case "flame": return EnumParticleTypes.FLAME;
            case "portal": return EnumParticleTypes.PORTAL;
            case "end_rod": return EnumParticleTypes.END_ROD;
            case "happy_villager": return EnumParticleTypes.VILLAGER_HAPPY;
            case "enchant": return EnumParticleTypes.ENCHANTMENT_TABLE;
            case "witch": return EnumParticleTypes.SPELL_WITCH;
            case "poof": return EnumParticleTypes.EXPLOSION_NORMAL;
            case "item_slime": return EnumParticleTypes.SLIME;
            case "crit": return EnumParticleTypes.CRIT;
            default: return EnumParticleTypes.getByName(id.getResourcePath());
        }
    }

    static void tickAuras(EntityResourcefulBee bee) {
        BeeTraits traits = bee.traits();
        int frequency = BeeConfig.auraFrequency;
        // The upstream expression is ((tick + id) % frequency * 20) == 0, NOT % (frequency * 20).
        if (traits.auras.isEmpty() || (bee.ticksExisted + bee.getEntityId()) % frequency != 0) return;
        WorldServer world = (WorldServer) bee.world;
        int range = traits.auraRange;
        List<EntityPlayerMP> players = world.getEntities(EntityPlayerMP.class,
                player -> player.interactionManager.survivalOrAdventure() && !bee.isOnSameTeam(player)
                        && bee.getDistanceSq(player) < range * range);
        for (BeeTraits.Aura aura : traits.auras) {
            if (aura.calmingDisabled && bee.isPotionActive(CalmingContent.CALMING)) continue;
            if (world.getDifficulty() == EnumDifficulty.PEACEFUL && !beneficial(aura)) continue;
            for (EntityPlayerMP player : players) {
                applyAura(player, aura, frequency * 20);
                spawnAuraParticles(world, player, aura.type);
            }
            spawnAuraParticles(world, bee, aura.type);
        }
    }

    private static boolean beneficial(BeeTraits.Aura aura) {
        if (aura.type == BeeTraits.Aura.Type.POTION) {
            Potion effect = potion(aura.potion.id);
            return !effect.isBadEffect() && effect != MobEffects.GLOWING;
        }
        return aura.type == BeeTraits.Aura.Type.HEALING || aura.type == BeeTraits.Aura.Type.EXPERIENCE;
    }

    private static void applyAura(EntityPlayerMP player, BeeTraits.Aura aura, int interval) {
        switch (aura.type) {
            case POTION: applyEffect(player, aura.potion, interval); break;
            case BURNING: FireTicks.set(player, interval); break;
            case HEALING: player.heal(aura.modifier); break;
            case DAMAGING: player.attackEntityFrom(source(aura, player), aura.damageStrength); break;
            case EXPERIENCE:
            case EXPERIENCE_DRAIN:
                player.addExperience(aura.modifier);
                SoundEvent sound = aura.type == BeeTraits.Aura.Type.EXPERIENCE
                        ? SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP : FFDSounds.GRINDSTONE_USE;
                Random random = player.getRNG();
                player.playSound(sound, 0.1F, (random.nextFloat() - random.nextFloat()) * 0.35F + 0.9F);
                break;
            default: throw new AssertionError(aura.type);
        }
    }

    private static DamageSource source(BeeTraits.Aura aura, EntityPlayerMP player) {
        DamageSource base;
        switch (aura.damageSource.toString()) {
            case "minecraft:in_fire": base = DamageSource.IN_FIRE; break;
            case "minecraft:on_fire": base = DamageSource.ON_FIRE; break;
            case "minecraft:hot_floor": base = DamageSource.HOT_FLOOR; break;
            case "minecraft:lava": base = DamageSource.LAVA; break;
            case "minecraft:drown": base = DamageSource.DROWN; break;
            case "minecraft:cactus": base = DamageSource.CACTUS; break;
            case "minecraft:magic": base = DamageSource.MAGIC; break;
            case "minecraft:wither": base = DamageSource.WITHER; break;
            case "minecraft:fall": base = DamageSource.FALL; break;
            case "minecraft:out_of_world": base = DamageSource.OUT_OF_WORLD; break;
            case "minecraft:starve": base = DamageSource.STARVE; break;
            case "minecraft:in_wall": base = DamageSource.IN_WALL; break;
            case "minecraft:fly_into_wall": base = DamageSource.FLY_INTO_WALL; break;
            default: base = DamageSource.GENERIC;
        }
        if (!aura.damageHasEntity) return base;
        DamageSource associated = new EntityDamageSource(base.getDamageType(), player);
        if (base.isUnblockable()) associated.setDamageBypassesArmor();
        if (base.isDamageAbsolute()) associated.setDamageIsAbsolute();
        if (base.isFireDamage()) associated.setFireDamage();
        if (base.isMagicDamage()) associated.setMagicDamage();
        if (base.canHarmInCreative()) associated.setDamageAllowedInCreativeMode();
        return associated;
    }

    private static void spawnAuraParticles(WorldServer world, EntityLivingBase center, BeeTraits.Aura.Type type) {
        EnumParticleTypes particle;
        switch (type) {
            case BURNING: particle = EnumParticleTypes.FLAME; break;
            case POTION: particle = EnumParticleTypes.SPELL_WITCH; break;
            case HEALING: particle = EnumParticleTypes.VILLAGER_HAPPY; break;
            case EXPERIENCE: particle = EnumParticleTypes.ENCHANTMENT_TABLE; break;
            case DAMAGING: particle = EnumParticleTypes.CRIT; break;
            default: particle = EnumParticleTypes.EXPLOSION_NORMAL;
        }
        float power = particle == EnumParticleTypes.ENCHANTMENT_TABLE ? 1F : particle == EnumParticleTypes.CRIT ? 0.5F : 0.1F;
        world.spawnParticle(particle, center.posX, center.posY + center.height + 0.1D, center.posZ, 5,
                world.rand.nextGaussian() * 0.1D, world.rand.nextGaussian() * 0.1D, world.rand.nextGaussian() * 0.1D, power);
    }

    private static void applyEffect(EntityLivingBase target, BeeTraits.Effect effect, int duration) {
        target.addPotionEffect(new PotionEffect(potion(effect.id), duration, effect.strength));
    }

    private static Potion potion(ResourceLocation id) {
        Potion potion = Potion.REGISTRY.getObject(id);
        return potion != null ? potion : MobEffects.LUCK;
    }

    /** 1.12's setFire only extends the current fire, while the aura replaces the exact tick count. */
    private static final class FireTicks {
        private static final Field FIRE = ReflectionHelper.findField(Entity.class, new String[]{"fire", "field_190534_ay"});

        private static void extend(Entity entity, int ticks) {
            try {
                if (FIRE.getInt(entity) < ticks) FIRE.setInt(entity, ticks);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot extend sting burn time", e);
            }
        }

        private static void set(Entity entity, int ticks) {
            try { FIRE.setInt(entity, ticks); }
            catch (IllegalAccessException e) { throw new IllegalStateException("Cannot apply exact aura burn time", e); }
        }
    }
}
