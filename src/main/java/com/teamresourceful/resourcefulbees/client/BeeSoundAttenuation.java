package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeSounds;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundManager;
import net.minecraftforge.client.event.sound.SoundEvent.SoundSourceEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import paulscode.sound.SoundSystem;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class BeeSoundAttenuation {
    private BeeSoundAttenuation() {}

    @SubscribeEvent
    public static void apply(SoundSourceEvent event) {
        ISound sound = event.getSound();
        if (!BeeSounds.POLLINATE.getSoundName().equals(sound.getSoundLocation())
                || sound.getAttenuationType() != ISound.AttenuationType.LINEAR) return;
        // Forge's 1.12 parser ignores attenuation_distance. Only change the mod's alias;
        // FFD's original bee sound remains untouched. This runs before Forge queues play().
        SoundSystem system = ObfuscationReflectionHelper.getPrivateValue(SoundManager.class, event.getManager(), "field_148620_e");
        if (system != null) system.setDistOrRoll(event.getUuid(), 12F * Math.max(1F, sound.getVolume()));
    }
}
