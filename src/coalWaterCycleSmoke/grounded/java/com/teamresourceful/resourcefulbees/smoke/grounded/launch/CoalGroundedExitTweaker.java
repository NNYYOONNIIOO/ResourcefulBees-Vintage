package com.teamresourceful.resourcefulbees.smoke.grounded.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class CoalGroundedExitTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.grounded.CoalGroundedExitProbe";
    }
}
