package com.teamresourceful.resourcefulbees.smoke.watercycle.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Loads the released mods on the dedicated side without starting a listening server. */
public final class CoalWaterCycleTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.watercycle.CoalWaterCycleProbe";
    }
}
