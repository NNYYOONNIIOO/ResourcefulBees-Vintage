package com.teamresourceful.resourcefulbees.smoke.openworldend.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class EndScoutTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.openworldend.EndScoutProbe";
    }
}
