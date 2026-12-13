package com.teamresourceful.resourcefulbees.smoke.loosebeespawn.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Retain stock dedicated-side FML/coremods, but use the private probe entry point. */
public final class LooseBeeSpawnTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.loosebeespawn.LooseBeeSpawnMain";
    }
}
