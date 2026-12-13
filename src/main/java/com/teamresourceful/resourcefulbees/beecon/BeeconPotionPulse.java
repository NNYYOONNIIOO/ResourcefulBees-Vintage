package com.teamresourceful.resourcefulbees.beecon;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.play.server.SPacketRemoveEntityEffect;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.entity.living.PotionEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.function.BiConsumer;

/** Marks a Beecon application so unrelated potion combinations keep their normal Forge behavior. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeconPotionPulse extends PotionEffect {
    private static final String DEFERRED_TAG = "resourcefulbees:beecon_deferred_effects";
    private static final String POTION_TAG = "Potion";
    private static final String DURATION_TAG = "Duration";
    private static final String AMPLIFIER_TAG = "Amplifier";
    private static final String AMBIENT_TAG = "Ambient";
    private static final String PARTICLES_TAG = "ShowParticles";

    BeeconPotionPulse(Potion potion) {
        super(potion, 120, 0, false, false);
    }

    void applyTo(EntityLivingBase target) {
        PotionEffect current = target.getActivePotionEffect(getPotion());
        if (current != null && current.getClass() == PotionEffect.class
                && current.getAmplifier() > getAmplifier()) {
            if (getDuration() > current.getDuration()) defer(target, this);
            if (current.getIsAmbient() == getIsAmbient()
                    && current.doesShowParticles() == doesShowParticles()) {
                // The hidden timer may refresh without a visible change or Forge effect event.
                return;
            }
        }
        target.addPotionEffect(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeCombine(PotionEvent.PotionAddedEvent event) {
        beforeCombine(event, BeeconPotionPulse::sendClientReset);
    }

    static void beforeCombine(PotionEvent.PotionAddedEvent event,
                              BiConsumer<EntityLivingBase, SPacketRemoveEntityEffect> resetSender) {
        PotionEffect pulse = event.getPotionEffect();
        if (!(pulse instanceof BeeconPotionPulse)) return;
        PotionEffect current = event.getOldPotionEffect();
        EntityLivingBase target = event.getEntityLiving();
        if (current != null && current.getClass() == PotionEffect.class
                && pulse.getAmplifier() < current.getAmplifier()
                && pulse.getDuration() > current.getDuration()) {
            defer(target, pulse);
        }
        SPacketRemoveEntityEffect reset = createClientResetPacket(target, current, pulse);
        if (reset == null) return;

        // A client merge may retain old flags. Remove its effect before the normal update packet
        // recreates it from the server's corrected flags.
        resetSender.accept(target, reset);

        // Keep the old strength and duration; the native merge below still decides both.
        current.combine(new PotionEffect(pulse.getPotion(), current.getDuration(), current.getAmplifier(),
                pulse.getIsAmbient(), pulse.doesShowParticles()));
    }

    @SubscribeEvent
    public static void tickDeferred(LivingUpdateEvent event) {
        EntityLivingBase entity = event.getEntityLiving();
        if (entity.world.isRemote) return;

        NBTTagCompound entityData = entity.getEntityData();
        if (!entityData.hasKey(DEFERRED_TAG, 9)) return;
        NBTTagList effects = entityData.getTagList(DEFERRED_TAG, 10);
        for (int index = effects.tagCount() - 1; index >= 0; index--) {
            NBTTagCompound stored = effects.getCompoundTagAt(index);
            Potion potion = potion(stored);
            int duration = stored.getInteger(DURATION_TAG) - 1;
            if (potion == null || duration <= 0) {
                effects.removeTag(index);
                continue;
            }

            stored.setInteger(DURATION_TAG, duration);
            PotionEffect current = entity.getActivePotionEffect(potion);
            int amplifier = stored.getInteger(AMPLIFIER_TAG);
            if (current != null && current.getAmplifier() > amplifier) continue;
            if (current != null && current.getAmplifier() == amplifier
                    && current.getDuration() >= duration) {
                effects.removeTag(index);
                continue;
            }

            effects.removeTag(index);
            // LivingUpdateEvent runs before this tick's native potion countdown.
            entity.addPotionEffect(new PotionEffect(potion, duration + 1, amplifier,
                    stored.getBoolean(AMBIENT_TAG), stored.getBoolean(PARTICLES_TAG)));
        }

        if (effects.tagCount() == 0) entityData.removeTag(DEFERRED_TAG);
    }

    @SubscribeEvent
    public static void clearDeferredOnRemoval(PotionEvent.PotionRemoveEvent event) {
        clearDeferred(event.getEntityLiving(), event.getPotion());
    }

    private static void defer(EntityLivingBase entity, PotionEffect pulse) {
        ResourceLocation id = pulse.getPotion().getRegistryName();
        if (entity.world.isRemote || id == null) return;

        NBTTagCompound entityData = entity.getEntityData();
        NBTTagList effects = entityData.getTagList(DEFERRED_TAG, 10);
        for (int index = 0; index < effects.tagCount(); index++) {
            NBTTagCompound stored = effects.getCompoundTagAt(index);
            if (!id.toString().equals(stored.getString(POTION_TAG))) continue;
            int storedAmplifier = stored.getInteger(AMPLIFIER_TAG);
            if (pulse.getAmplifier() > storedAmplifier
                    || (pulse.getAmplifier() == storedAmplifier
                    && pulse.getDuration() > stored.getInteger(DURATION_TAG))) {
                writeDeferred(stored, id, pulse);
            }
            entityData.setTag(DEFERRED_TAG, effects);
            return;
        }

        NBTTagCompound stored = new NBTTagCompound();
        writeDeferred(stored, id, pulse);
        effects.appendTag(stored);
        entityData.setTag(DEFERRED_TAG, effects);
    }

    private static void writeDeferred(NBTTagCompound stored, ResourceLocation id, PotionEffect effect) {
        stored.setString(POTION_TAG, id.toString());
        stored.setInteger(DURATION_TAG, effect.getDuration());
        stored.setInteger(AMPLIFIER_TAG, effect.getAmplifier());
        stored.setBoolean(AMBIENT_TAG, effect.getIsAmbient());
        stored.setBoolean(PARTICLES_TAG, effect.doesShowParticles());
    }

    private static void clearDeferred(EntityLivingBase entity, Potion potion) {
        if (entity.world.isRemote || potion == null) return;
        ResourceLocation id = potion.getRegistryName();
        if (id == null) return;

        NBTTagCompound entityData = entity.getEntityData();
        if (!entityData.hasKey(DEFERRED_TAG, 9)) return;
        NBTTagList effects = entityData.getTagList(DEFERRED_TAG, 10);
        for (int index = effects.tagCount() - 1; index >= 0; index--) {
            if (id.toString().equals(effects.getCompoundTagAt(index).getString(POTION_TAG))) {
                effects.removeTag(index);
            }
        }
        if (effects.tagCount() == 0) entityData.removeTag(DEFERRED_TAG);
        else entityData.setTag(DEFERRED_TAG, effects);
    }

    private static Potion potion(NBTTagCompound stored) {
        try {
            return Potion.REGISTRY.getObject(new ResourceLocation(stored.getString(POTION_TAG)));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static void sendClientReset(EntityLivingBase target, SPacketRemoveEntityEffect reset) {
        if (target.world instanceof WorldServer) {
            ((WorldServer) target.world).getEntityTracker().sendToTrackingAndSelf(target, reset);
        }
    }

    static SPacketRemoveEntityEffect createClientResetPacket(EntityLivingBase target, PotionEffect current,
                                                              PotionEffect pulse) {
        return needsClientReset(current, pulse)
                ? new SPacketRemoveEntityEffect(target.getEntityId(), pulse.getPotion())
                : null;
    }

    static boolean needsClientReset(PotionEffect current, PotionEffect pulse) {
        return current != null && current.getPotion() == pulse.getPotion()
                && (current.getIsAmbient() != pulse.getIsAmbient()
                || current.doesShowParticles() != pulse.doesShowParticles());
    }
}
