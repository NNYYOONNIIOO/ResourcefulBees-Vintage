package com.teamresourceful.resourcefulbees.smoke.openworldbee.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Keep stock dedicated-side FML and official FFD loading, without starting a normal server. */
public final class OpenWorldBeeTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.openworldbee.OpenWorldBeeProbe";
    }
}
