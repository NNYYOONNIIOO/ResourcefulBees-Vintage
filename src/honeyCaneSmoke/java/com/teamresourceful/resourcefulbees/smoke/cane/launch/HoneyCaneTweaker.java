package com.teamresourceful.resourcefulbees.smoke.cane.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use dedicated-side FML transforms without starting the normal server. */
public final class HoneyCaneTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.cane."
                + (Boolean.getBoolean("resourcefulbees.honeyCaneSmoke.timing") ? "HoneyCaneTimingProbe" : "HoneyCaneProbe");
    }
}
