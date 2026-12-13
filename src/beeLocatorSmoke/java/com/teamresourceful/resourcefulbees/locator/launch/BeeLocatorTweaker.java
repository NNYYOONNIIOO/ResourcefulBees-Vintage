package com.teamresourceful.resourcefulbees.locator.launch;

import net.minecraftforge.fml.common.launcher.FMLServerTweaker;

/** Start FML on the dedicated side, but route launch to the disposable probe, not the server main. */
public final class BeeLocatorTweaker extends FMLServerTweaker {
    @Override public String getLaunchTarget() {
        return "com.teamresourceful.resourcefulbees.locator.BeeLocatorProbe";
    }
}
