package com.teamresourceful.resourcefulbees.smoke.r89forge.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use the normal Forge server-side transformers; replace only the launch target. */
public final class R89ForgeTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.r89forge.ForgeLaneMain";
    }
}
