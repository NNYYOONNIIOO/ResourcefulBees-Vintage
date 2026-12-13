package com.teamresourceful.resourcefulbees.smoke.advancement.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Load FML and the release mods, not MinecraftServer.main. */
public final class AdvancementSmokeTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.advancement.AdvancementSmokeProbe";
    }
}
