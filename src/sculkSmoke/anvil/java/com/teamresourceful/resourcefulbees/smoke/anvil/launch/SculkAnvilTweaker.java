package com.teamresourceful.resourcefulbees.smoke.anvil.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Keep normal dedicated-side Forge/coremod loading, but don't launch MinecraftServer.main. */
public final class SculkAnvilTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.anvil.SculkAnvilProbe";
    }
}
