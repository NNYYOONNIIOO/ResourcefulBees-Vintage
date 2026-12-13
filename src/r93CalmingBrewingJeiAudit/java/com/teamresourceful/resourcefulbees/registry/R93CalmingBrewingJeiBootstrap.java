package com.teamresourceful.resourcefulbees.registry;

import net.minecraft.item.ItemStack;

/** Reuse the prior fixture's real mapped FFD and Forge bootstrap. */
public final class R93CalmingBrewingJeiBootstrap {
    private R93CalmingBrewingJeiBootstrap() {}

    public static ItemStack bootstrap() {
        ItemStack honey = R92CalmingBrewingForgeFixture.bootstrap();
        R92CalmingBrewingForgeFixture.registerCalming();
        return honey;
    }
}
