package com.teamresourceful.resourcefulbees.testing;

import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/** Installs the brewing registry entries before an isolated world test prepares the bundled recipes. */
public final class WorldRecipeTestRegistries {
    private WorldRecipeTestRegistries() {}

    public static void registerCalming() {
        // The isolated fixture bypasses FML's production registry event subscribers.
        CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
        CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
    }
}
