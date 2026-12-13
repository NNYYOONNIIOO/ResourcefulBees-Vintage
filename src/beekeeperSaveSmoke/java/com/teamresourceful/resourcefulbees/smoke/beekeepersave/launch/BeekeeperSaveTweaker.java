package com.teamresourceful.resourcefulbees.smoke.beekeepersave.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Keep only the tweaker in LaunchWrapper's package exclusion, not the SRG probe. */
public final class BeekeeperSaveTweaker extends FMLServerTweaker {
    @Override
    public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe";
    }
}
