package com.teamresourceful.resourcefulbees.smoke.nextforge.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class NextForgeTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.nextforge.NextForgeScout";
    }
}
