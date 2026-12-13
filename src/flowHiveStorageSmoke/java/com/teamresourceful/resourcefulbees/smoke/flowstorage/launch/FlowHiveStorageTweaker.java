package com.teamresourceful.resourcefulbees.smoke.flowstorage.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Load the real server-side mods without entering DedicatedServer.init(). */
public final class FlowHiveStorageTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.flowstorage.FlowHiveStorageProbe";
    }
}
