package com.teamresourceful.resourcefulbees.smoke.concrete.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use dedicated-side FML transforms without starting the normal server. */
public final class HoneyConcreteTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.concrete.HoneyConcreteProbe";
    }
}
