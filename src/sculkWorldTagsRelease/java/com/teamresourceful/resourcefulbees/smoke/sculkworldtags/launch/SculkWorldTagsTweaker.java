package com.teamresourceful.resourcefulbees.smoke.sculkworldtags.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Use stock LaunchWrapper/Forge and stop before normal dedicated-server startup. */
public final class SculkWorldTagsTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.entity.SculkWorldTagsProbe";
    }
}
