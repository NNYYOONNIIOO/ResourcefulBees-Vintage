package com.teamresourceful.resourcefulbees.smoke.motion.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Dedicated-side FML transformation only; never delegates to the normal server main. */
public final class HoneyMotionTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.motion.HoneyMotionProbe";
    }
}
