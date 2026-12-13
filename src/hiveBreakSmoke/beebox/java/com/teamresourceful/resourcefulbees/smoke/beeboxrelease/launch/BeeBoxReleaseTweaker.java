package com.teamresourceful.resourcefulbees.smoke.beeboxrelease.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Stock dedicated-side FML/coremods, with no normal server init or network listener. */
public final class BeeBoxReleaseTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.beeboxrelease.BeeBoxReleaseProbe";
    }
}
