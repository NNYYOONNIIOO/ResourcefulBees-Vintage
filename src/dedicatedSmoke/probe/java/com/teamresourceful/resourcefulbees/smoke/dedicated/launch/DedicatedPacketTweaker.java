package com.teamresourceful.resourcefulbees.smoke.dedicated.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Dedicated FML and coremods, but no MinecraftServer.main(), DedicatedServer.init() or EULA. */
public final class DedicatedPacketTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.dedicated.DedicatedPacketProbe";
    }
}
