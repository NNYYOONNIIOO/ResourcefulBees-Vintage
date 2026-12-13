package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

public final class NetherCensusTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.openworldnether.NetherCensusProbe";
    }
}
