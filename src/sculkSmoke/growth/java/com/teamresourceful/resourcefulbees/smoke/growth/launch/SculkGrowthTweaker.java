package com.teamresourceful.resourcefulbees.smoke.growth.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Dedicated Forge/coremod loading, without invoking normal MinecraftServer startup. */
public final class SculkGrowthTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.growth.SculkGrowthProbe";
    }
}
