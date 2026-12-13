package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.EntityAreaEffectCloud;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.MobEffects;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class BeeCombatChecks {
    private BeeCombatChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        EnumDifficulty old = world.getDifficulty();
        try {
            world.getWorldInfo().setDifficulty(EnumDifficulty.EASY);
            EntityResourcefulBee coal = bee(world, pos, "coal_bee");
            EntityPig pig = pig(world, pos.south());
            require(coal.getMaxHealth() == 10 && coal.getHealth() == 10
                    && coal.getEntityAttribute(SharedMonsterAttributes.FLYING_SPEED).getBaseValue() == 0.6D
                    && coal.getEntityAttribute(SharedMonsterAttributes.ARMOR_TOUGHNESS).getBaseValue() == 0D, "Bee combat attributes did not load defaults");
            coal.setBeeAttacker(pig, 600);
            require(coal.attackEntityAsMob(pig) && pig.getHealth() == pig.getMaxHealth() - 1F && coal.hasStung()
                    && coal.getAnger() == 0 && coal.getAngerTarget() == null && coal.getAttackTarget() == null
                    && !pig.isPotionActive(MobEffects.POISON), "Traitless coal bee used FFD poison, or did not clear anger/remove stinger");

            EntityPig poisoned = pig(world, pos.south());
            require(bee(world, pos, "ender_bee").attackEntityAsMob(poisoned), "Ender bee did not land a basic hit");
            effect(poisoned, MobEffects.POISON, 100, 0);
            world.getWorldInfo().setDifficulty(EnumDifficulty.NORMAL);
            EntityPig tired = pig(world, pos.south());
            require(bee(world, pos, "pigman_bee").attackEntityAsMob(tired) && !tired.isPotionActive(MobEffects.POISON), "Pigman bee should replace poison");
            effect(tired, MobEffects.MINING_FATIGUE, 200, 0);
            world.getWorldInfo().setDifficulty(EnumDifficulty.HARD);
            EntityPig hungry = pig(world, pos.south());
            require(bee(world, pos, "zombee_bee").attackEntityAsMob(hungry), "Zombee basic hit failed");
            effect(hungry, MobEffects.HUNGER, 360, 1);
            EntityResourcefulBee wither = bee(world, pos, "wither_bee");
            EntityPig withered = pig(world, pos.south());
            require(wither.attackEntityAsMob(withered), "Wither bee basic hit failed");
            effect(withered, MobEffects.WITHER, 360, 1);
            require(!wither.attackEntityFrom(DamageSource.LAVA, 3F) && !wither.attackEntityFrom(DamageSource.WITHER, 1F)
                    && !wither.attackEntityFrom(new DamageSource("sweetBerryBush"), 1F), "Wither/Nether/berry-bush immunity missing");
            wither.addPotionEffect(new PotionEffect(MobEffects.WITHER, 200));
            require(wither.isPotionActive(MobEffects.WITHER), "Changed the source's OR in potion applicability");
            EntityResourcefulBee icy = bee(world, pos, "icy_bee");
            require(!icy.attackEntityFrom(DamageSource.DROWN, 1F), "Icy bee cannot swim");
            EntityResourcefulBee waterBreathing = bee(world, pos, "coal_bee");
            waterBreathing.addPotionEffect(new PotionEffect(MobEffects.WATER_BREATHING, 120));
            require(!waterBreathing.attackEntityFrom(DamageSource.DROWN, 1F), "Water Breathing did not prevent bee drowning");
            world.getWorldInfo().setDifficulty(EnumDifficulty.PEACEFUL);
            EntityPig peaceful = pig(world, pos.south());
            require(bee(world, pos, "wither_bee").attackEntityAsMob(peaceful) && !peaceful.isPotionActive(MobEffects.WITHER)
                    && peaceful.getHealth() < peaceful.getMaxHealth(), "Peaceful must gate effects, not the base hit");
            verifyAuraAndConfig(world, player);
            world.getWorldInfo().setDifficulty(EnumDifficulty.NORMAL);
            verifyExplosion(world, pos.up(5));
            verifySwarm(world, pos.up(12));
        } finally {
            world.getWorldInfo().setDifficulty(old);
        }
        FMLLog.log.info("[coal smoke] Verified bee attributes, all difficulty gates, poison/trait effects, immunity, swarm alarm, Beeper cloud and aura cadence");
    }

    private static void verifyAuraAndConfig(WorldServer world, EntityPlayerMP player) {
        GameType mode = player.interactionManager.getGameType();
        float health = player.getHealth();
        boolean dies = BeeConfig.beesDieFromSting;
        boolean poison = BeeConfig.beesInflictPoison;
        try {
            BeeConfig.beesDieFromSting = false;
            BeeConfig.beesInflictPoison = false;
            TestBee healer = new TestBee(world, custom());
            healer.setPosition(player.posX, player.posY + 1D, player.posZ);
            require(healer.getHealth() == 18F && healer.getMaxHealth() == 18F && !healer.setBeeAttacker(player, 400),
                    "Custom attributes/passive mode did not apply");
            require(!healer.attackEntityFrom(DamageSource.CACTUS, 1F) && !healer.isEntityInvulnerable(DamageSource.OUT_OF_WORLD),
                    "Invulnerable species must allow a bypass damage source");
            EntityPig target = pig(world, player.getPosition());
            require(healer.attackEntityAsMob(target) && target.getHealth() == target.getMaxHealth() - 3F && !healer.hasStung(),
                    "Custom damage value or global stinger control failed");
            world.getWorldInfo().setDifficulty(EnumDifficulty.EASY);
            EntityPig nonPoisoned = pig(world, player.getPosition());
            require(healer.attackEntityAsMob(nonPoisoned) && !nonPoisoned.isPotionActive(MobEffects.POISON), "Global poison toggle was ignored");
            world.getWorldInfo().setDifficulty(EnumDifficulty.PEACEFUL);
            int frequency = BeeConfig.auraFrequency;
            healer.setEntityId(2 * frequency);
            healer.ticksExisted = frequency;
            player.setGameType(GameType.CREATIVE);
            player.setHealth(12F);
            healer.pulse();
            require(player.getHealth() == 12F, "Aura affected a creative player");
            player.setGameType(GameType.ADVENTURE);
            healer.ticksExisted--;
            healer.pulse();
            require(player.getHealth() == 12F, "Aura fired out of phase");
            healer.ticksExisted++;
            healer.pulse();
            require(player.getHealth() == 14F, "Source healing aura must apply to adventure players even on Peaceful");
            healer.setPosition(player.posX + 12D, player.posY, player.posZ);
            healer.pulse();
            require(player.getHealth() == 14F, "Aura affected a player outside its radius");
        } finally {
            player.setGameType(mode);
            player.setHealth(health);
            BeeConfig.beesDieFromSting = dies;
            BeeConfig.beesInflictPoison = poison;
        }
    }

    private static BeeDefinition custom() {
        try {
            BundledDefaults defaults = BundledDefaults.load();
            JsonObject json = defaults.definition(BundledDefaults.Kind.BEE, PortContent.id("coal_bee")).get();
            JsonObject traits = new JsonObject();
            JsonArray ids = new JsonArray();
            ids.add("resourcefulbees:healer");
            traits.add("traits", ids);
            json.add("resourcefulbees:trait/v1", traits);
            JsonObject combat = new JsonObject();
            JsonObject attributes = new JsonObject();
            attributes.addProperty("minecraft:max_health", 18);
            attributes.addProperty("minecraft:attack_damage", 3);
            combat.add("attributes", attributes);
            combat.addProperty("isPassive", true);
            combat.addProperty("isInvulnerable", true);
            json.add("resourcefulbees:combat/v1", combat);
            // A synthetic definition must not pick up the live registered coal bee's profile.
            return BeeDefinition.decode(defaults, PortContent.id("combat_smoke_healer"), json);
        } catch (IOException e) {
            throw new IllegalStateException("Could not load base bee definitions", e);
        }
    }

    private static void verifySwarm(WorldServer world, BlockPos pos) {
        EntityResourcefulBee threatened = bee(world, pos, "coal_bee");
        EntityResourcefulBee ally = bee(world, pos.west(2), "iron_bee");
        EntityBee nativeBee = new EntityBee(world);
        nativeBee.setPosition(pos.getX() + 3.5D, pos.getY(), pos.getZ() + 0.5D);
        EntityPig aggressor = pig(world, pos.south(2));
        require(world.spawnEntity(ally) && world.spawnEntity(nativeBee), "Could not spawn the mixed swarm fixture");
        try {
            boolean hit = threatened.attackEntityFrom(DamageSource.causeMobDamage(aggressor), 1F);
            require(hit
                    && threatened.getAttackTarget() == aggressor && ally.getAttackTarget() == aggressor
                    && nativeBee.getAttackTarget() == aggressor && threatened.getAnger() >= 400 && threatened.getAnger() <= 780,
                    "Bee damage did not alarm the visible mixed swarm: hit=" + hit + ", los=" + threatened.canEntityBeSeen(aggressor) + ", source=" + threatened.getAttackTarget() + ", anger=" + threatened.getAnger() + ", custom=" + ally.getAttackTarget() + ", native=" + nativeBee.getAttackTarget() + ", query=" + world.getEntitiesWithinAABB(EntityBee.class, new AxisAlignedBB(pos).grow(48, 10, 48)).size());
        } finally {
            ally.setDead();
            nativeBee.setDead();
        }
    }

    private static void verifyExplosion(WorldServer world, BlockPos pos) {
        EntityResourcefulBee beeper = bee(world, pos, "beeper_bee");
        beeper.addPotionEffect(new PotionEffect(MobEffects.SPEED, 200, 1));
        EntityPig pig = pig(world, pos.east());
        require(beeper.attackEntityAsMob(pig) && beeper.isDead && !pig.isPotionActive(MobEffects.POISON), "Beeper did not discard on sting");
        List<EntityAreaEffectCloud> clouds = world.getEntitiesWithinAABB(EntityAreaEffectCloud.class, new AxisAlignedBB(pos).grow(2D));
        require(clouds.size() == 1 && clouds.get(0).getRadius() == 2.5F && clouds.get(0).writeToNBT(new NBTTagCompound()).getInteger("WaitTime") == 10
                && clouds.get(0).getDuration() == 300, "Beeper did not spawn the source lingering cloud");
        clouds.get(0).setDead();
    }

    private static void effect(EntityPig target, Potion potion, int duration, int amplifier) {
        PotionEffect effect = target.getActivePotionEffect(potion);
        require(effect != null && effect.getDuration() == duration && effect.getAmplifier() == amplifier,
                "Wrong sting effect: " + potion.getRegistryName() + ": " + effect);
    }

    private static EntityResourcefulBee bee(WorldServer world, BlockPos pos, String id) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id(id), world);
        require(bee != null, "Missing bee " + id);
        bee.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        return bee;
    }

    private static EntityPig pig(WorldServer world, BlockPos pos) {
        EntityPig pig = new EntityPig(world);
        pig.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        return pig;
    }

    private static final class TestBee extends EntityResourcefulBee {
        TestBee(WorldServer world, BeeDefinition definition) { super(world, definition); }
        void pulse() { updateAITasks(); }
    }
}
