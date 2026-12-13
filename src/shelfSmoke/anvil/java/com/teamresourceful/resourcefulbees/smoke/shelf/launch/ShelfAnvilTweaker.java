package com.teamresourceful.resourcefulbees.smoke.shelf.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Load Forge and FFD on the dedicated side without starting the normal server entry point. */
public final class ShelfAnvilTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.shelf.ShelfAnvilProbe";
    }
}
