package com.teamresourceful.resourcefulbees.client;

import net.minecraft.util.ResourceLocation;

/** Detail navigation is independent of the sidebar's catalog category. */
interface BeepediaNavigator {
    void openTrait(ResourceLocation id);
}
