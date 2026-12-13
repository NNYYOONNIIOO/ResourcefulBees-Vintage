package com.teamresourceful.resourcefulbees.smoke.naturalnest.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Keep stock dedicated-side FML/coremod loading; never run MinecraftServer.main. */
public final class NaturalNestTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.naturalnest.NaturalNestProbe";
    }
}
