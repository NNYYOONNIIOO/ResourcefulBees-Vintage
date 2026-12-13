package com.teamresourceful.resourcefulbees.smoke.resolveharvest.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Load FML and the installed coremods without starting MinecraftServer.main. */
public final class ResolveHarvestTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.ResolveHarvestProbe";
    }
}
