package com.teamresourceful.resourcefulbees.smoke.glass.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use dedicated-side FML transforms without starting the normal server. */
public final class HoneyGlassTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.glass.HoneyGlassProbe";
    }
}
