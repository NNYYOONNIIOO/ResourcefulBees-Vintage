package com.teamresourceful.resourcefulbees.testing;

import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.init.Bootstrap;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;

/** Installs the production wax registry once for any test that needs its items. */
public final class WaxTestRegistries {
    private WaxTestRegistries() {}

    public static void register() {
        Bootstrap.register();
        if (WaxContent.block("wax_block") == null) {
            WaxContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            WaxContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            CraftingHelper.init();
        }
    }
}
