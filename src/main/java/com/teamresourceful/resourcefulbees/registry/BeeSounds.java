package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeSounds {
    private static final ResourceLocation POLLINATE_ID = PortContent.id("entity.bee.pollinate");
    public static final SoundEvent POLLINATE = new SoundEvent(POLLINATE_ID).setRegistryName(POLLINATE_ID);

    private BeeSounds() {}

    @SubscribeEvent
    public static void register(RegistryEvent.Register<SoundEvent> event) {
        event.getRegistry().register(POLLINATE);
    }
}
