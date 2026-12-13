package com.teamresourceful.resourcefulbees.smoke.coral.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Dedicated-side FML transformation only; never delegates to the normal server main. */
public final class HoneyCoralTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.coral.HoneyCoralProbe";
    }
}
