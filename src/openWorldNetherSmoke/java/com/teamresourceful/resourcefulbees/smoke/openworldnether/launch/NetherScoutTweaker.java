package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use the native dedicated FML/coremod path without launching a normal server. */
public final class NetherScoutTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.openworldnether.NetherScoutProbe";
    }
}
